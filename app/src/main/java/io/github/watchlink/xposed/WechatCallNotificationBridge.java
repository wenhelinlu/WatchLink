package io.github.watchlink.xposed;

import android.app.Notification;
import android.content.Context;
import android.os.Process;
import android.service.notification.StatusBarNotification;
import androidx.annotation.RequiresApi;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.call.WechatCallPolicy;
import io.github.watchlink.call.WechatCallWire;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Observes WeChat call notifications inside Health :DaemonService and turns their aggregate
 * presence into debounced owner-app broadcasts.
 *
 * <p>WeChat 8.0.69 posts a brief category=call VoIP notification (id 41, ~233 ms), then replaces
 * it with a persistent ONGOING reminder-channel notification (id 40) for the rest of the call.
 * Outgoing calls post only the reminder notification, so that notification only counts after an
 * incoming trigger has been seen.</p>
 */
@RequiresApi(34)
final class WechatCallNotificationBridge {
    private static final long DEBOUNCE_MS = 450L;

    private final Context app;
    private final ScheduledThreadPoolExecutor worker;
    private final Object lock = new Object();
    private final Set<String> callKeys = new HashSet<>();
    private long generation;
    private boolean emittedPresent;
    private boolean incomingHint;
    private boolean closed;
    private String latestCaller;

    WechatCallNotificationBridge(Context app, ScheduledThreadPoolExecutor worker) {
        this.app = app;
        this.worker = worker;
    }

    /**
     * @return true when this notification belongs to a WeChat incoming call session and was
     * consumed by the call bridge (the Health native watch prompt must then be skipped).
     */
    boolean onPosted(StatusBarNotification sbn) {
        if (sbn == null) return false;
        Notification notification = sbn.getNotification();
        String category = notification == null ? null : notification.category;
        String channelId = notification == null ? null : notification.getChannelId();
        int flags = notification == null ? 0 : notification.flags;
        boolean sameUser = Process.myUserHandle().equals(sbn.getUser());
        String pkg = sbn.getPackageName();
        boolean trigger = WechatCallPolicy.isIncomingCallNotification(pkg, category, channelId, sameUser);
        boolean carrier = WechatCallPolicy.isCallCarrierNotification(pkg, channelId, flags, sameUser);
        if (!trigger && !carrier) return false;

        String title = null;
        String text = null;
        String personName = null;
        String conversationTitle = null;
        if (notification != null && notification.extras != null) {
            CharSequence rawTitle = notification.extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence rawText = notification.extras.getCharSequence(Notification.EXTRA_TEXT);
            title = rawTitle == null ? null : rawTitle.toString();
            text = rawText == null ? null : rawText.toString();
            try {
                android.app.Person person = notification.extras.getParcelable(
                        Notification.EXTRA_CALL_PERSON, android.app.Person.class);
                if (person != null && person.getName() != null) {
                    personName = person.getName().toString();
                }
            } catch (RuntimeException ignored) {}
            CharSequence rawConv = notification.extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
            conversationTitle = rawConv == null ? null : rawConv.toString();
        }
        synchronized (lock) {
            if (closed) return false;
            if (carrier && !incomingHint) return false;
            if (trigger) incomingHint = true;
            String caller = WechatCallPolicy.callerName(title, text, personName, conversationTitle);
            if (caller != null) latestCaller = caller;
            if (sbn.getKey() != null && callKeys.add(sbn.getKey())) scheduleLocked();
            return true;
        }
    }

    void onRemoved(StatusBarNotification sbn) {
        if (sbn == null || !WechatCallWire.WECHAT_PACKAGE.equals(sbn.getPackageName())) return;
        synchronized (lock) {
            if (closed || sbn.getKey() == null) return;
            if (callKeys.remove(sbn.getKey())) scheduleLocked();
        }
    }

    private void scheduleLocked() {
        long expected = ++generation;
        try {
            worker.schedule(() -> publish(expected), DEBOUNCE_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // Daemon is shutting down.
        }
    }

    private void publish(long expected) {
        boolean present;
        String caller;
        synchronized (lock) {
            if (closed || expected != generation) return;
            present = !callKeys.isEmpty();
            if (present == emittedPresent) {
                if (!present) {
                    incomingHint = false;
                    latestCaller = null;
                }
                return;
            }
            emittedPresent = present;
            caller = present ? latestCaller : null;
            if (!present) {
                incomingHint = false;
                latestCaller = null;
            }
        }
        String state = present ? WechatCallWire.STATE_RINGING : WechatCallWire.STATE_ENDED;
        try {
            WechatCallWire.sendEvent(app, state, caller);
            ProbeLog.info("WECHAT_CALL_DETECTED state=" + state + " source=DAEMON"
                    + (present ? " caller=" + (caller != null) : ""));
        } catch (RuntimeException error) {
            ProbeLog.failure("WECHAT_CALL_SEND_FAILED", error);
        }
    }

    void close() {
        synchronized (lock) {
            closed = true;
            generation++;
            callKeys.clear();
            incomingHint = false;
            latestCaller = null;
        }
    }
}
