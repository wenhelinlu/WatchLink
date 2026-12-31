package io.github.watchlink.xposed;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Window;
import android.view.WindowManager;
import androidx.annotation.RequiresApi;
import io.github.watchlink.BuildConfig;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.call.WechatCallPolicy;
import io.github.watchlink.call.WechatCallWire;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Installed inside WeChat's main process (WeChat 8.0.69 / 3022, classes13.dex).
 *
 * <p>WeChat's own Bluetooth quick-answer receiver publishes
 * {@code com.tencent.mm.autogen.events.ShortcutVoipControllerEvent} whose public payload
 * {@code g.a} is 1 for ANSWER_CALL and 2 for HANGUP_CALL. {@code NewVoipMgr$14} listens on
 * WeChat's event bus and routes operation 1 to {@code d0.g0()} (accept) and operation 2 to
 * {@code d0.y0/j0/s0()} (reject or hang up according to current VoIP state). Re-publishing that
 * same event from inside WeChat reuses its supported Bluetooth quick-answer path without touching
 * its UI or audio stack.</p>
 *
 * <p>When the watch answers while the phone is locked or asleep, this bridge also arms a short
 * lock-screen touch guard using public Android Activity/Window APIs so WeChat's VoIP screen does
 * not stay exposed above the lock screen.</p>
 *
 * <p>The receiver is exported only to callers holding the module's signature permission and also
 * verifies the OS-supplied sender UID/package against the installed owner module.</p>
 */
@RequiresApi(34)
final class WechatCallBridge {
    private static final String EVENT_CLASS = "com.tencent.mm.autogen.events.ShortcutVoipControllerEvent";
    private static final long LOCK_SUPPRESS_WINDOW_MS = 6_000L;
    private static final long MOVE_BACK_DELAY_MS = 250L;
    private static final long EXISTING_ACTIVITY_MOVE_BACK_DELAY_MS = 400L;

    private final Context host;
    private final ClassLoader loader;
    private final int ownerUid;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Constructor<?> eventConstructor;
    private Field eventPayload;
    private Field operation;
    private Method publish;
    private Field shortcutReady;
    private BroadcastReceiver receiver;
    private Application.ActivityLifecycleCallbacks lifecycleCallbacks;
    private volatile boolean installed;
    private volatile long suppressLockUiUntilElapsed;
    private volatile WeakReference<Activity> currentVoipActivity = new WeakReference<>(null);
    private volatile WeakReference<Activity> keepScreenOnClearedActivity = new WeakReference<>(null);
    private Runnable pendingMoveBack;

    WechatCallBridge(ClassLoader loader, Context host, int ownerUid) {
        this.loader = loader;
        this.host = host;
        this.ownerUid = ownerUid;
    }

    void install() {
        if (installed) return;
        try {
            Class<?> eventClass = Class.forName(EVENT_CLASS, false, loader);
            eventConstructor = eventClass.getConstructor();
            eventPayload = eventClass.getField("g");
            Object samplePayload = eventPayload.get(eventConstructor.newInstance());
            if (samplePayload == null) throw new NoSuchFieldException("ShortcutVoipControllerEvent.g");
            operation = samplePayload.getClass().getField("a");
            if (operation.getType() != int.class) throw new NoSuchFieldException("payload.a is not int");
            publish = eventClass.getMethod("e");
            if (publish.getReturnType() != boolean.class) throw new NoSuchMethodException("IEvent.e return");
            // NewVoipMgr$14 requires this public static volatile flag (WeChat's own
            // IPCSyncInvokeTask_AnswerVoIP/HangupVoIP sets it to true immediately before
            // publishing the same event). Without it the listener logs
            // "current has not broadcast coming message, not allow to response accept/reject"
            // and silently ignores the shortcut event.
            Class<?> shortcutState = Class.forName("tm4.f", false, loader);
            shortcutReady = shortcutState.getField("f");
            if (shortcutReady.getType() != boolean.class
                    || !Modifier.isStatic(shortcutReady.getModifiers())) {
                throw new NoSuchFieldException("tm4.f.f is not a static boolean");
            }

            BroadcastReceiver candidate = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (!installed || intent == null
                            || !WechatCallWire.ACTION_COMMAND.equals(intent.getAction())) return;
                    if (getSentFromUid() != ownerUid
                            || !BuildConfig.APPLICATION_ID.equals(getSentFromPackage())) {
                        ProbeLog.info("WECHAT_CALL_BRIDGE_REJECTED reason=PERMISSION_DENIED");
                        return;
                    }
                    String command = intent.getStringExtra(WechatCallWire.EXTRA_COMMAND);
                    int operationValue = operationFor(command);
                    if (operationValue == 0) {
                        ProbeLog.info("WECHAT_CALL_BRIDGE_REJECTED reason=MALFORMED");
                        return;
                    }
                    boolean accept = WechatCallWire.CMD_ACCEPT.equals(command);
                    boolean armed = false;
                    if (accept) {
                        armed = armLockSuppressionIfLocked();
                    } else {
                        disarmLockSuppression();
                    }
                    try {
                        shortcutReady.setBoolean(null, true);
                        Object event = eventConstructor.newInstance();
                        Object payload = eventPayload.get(event);
                        operation.setInt(payload, operationValue);
                        Object accepted = publish.invoke(event);
                        if (armed) {
                            scheduleMoveTaskToBack(null, EXISTING_ACTIVITY_MOVE_BACK_DELAY_MS);
                        }
                        ProbeLog.info("WECHAT_CALL_COMMAND cmd=" + command + " result=PUBLISHED");
                        Log.i("WatchLink", "WECHAT_CALL_COMMAND cmd=" + command + " published=" + accepted);
                    } catch (InvocationTargetException error) {
                        if (armed) disarmLockSuppression();
                        ProbeLog.failure("WECHAT_CALL_COMMAND_FAILED", error);
                        Log.w("WatchLink", "WECHAT_CALL_COMMAND_FAILED cmd=" + command, error);
                    } catch (ReflectiveOperationException | RuntimeException error) {
                        if (armed) disarmLockSuppression();
                        ProbeLog.failure("WECHAT_CALL_COMMAND_FAILED", error);
                        Log.w("WatchLink", "WECHAT_CALL_COMMAND_FAILED cmd=" + command, error);
                    }
                }
            };
            IntentFilter filter = new IntentFilter(WechatCallWire.ACTION_COMMAND);
            host.registerReceiver(candidate, filter, WechatCallWire.PERMISSION, null,
                    Context.RECEIVER_EXPORTED);
            receiver = candidate;
            if (host instanceof Application app) {
                Application.ActivityLifecycleCallbacks callbacks = new Application.ActivityLifecycleCallbacks() {
                    @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                        trackVoipActivity(activity);
                    }

                    @Override public void onActivityPostCreated(Activity activity, Bundle savedInstanceState) {
                        if (isVoipActivity(activity)) {
                            suppressVoipActivity(activity, false);
                        }
                    }

                    @Override public void onActivityStarted(Activity activity) {
                        trackVoipActivity(activity);
                    }

                    @Override public void onActivityResumed(Activity activity) {
                        trackVoipActivity(activity);
                    }

                    @Override public void onActivityPostResumed(Activity activity) {
                        if (isVoipActivity(activity)) {
                            if (isLockSuppressionActive()) {
                                suppressVoipActivity(activity, false);
                                scheduleMoveTaskToBack(activity, MOVE_BACK_DELAY_MS);
                            } else {
                                restoreKeepScreenOnIfUnlocked(activity);
                            }
                        }
                    }

                    @Override public void onActivityPaused(Activity activity) {}

                    @Override public void onActivityStopped(Activity activity) {}

                    @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) {}

                    @Override public void onActivityDestroyed(Activity activity) {
                        if (activity != null && currentVoipActivity.get() == activity) {
                            currentVoipActivity = new WeakReference<>(null);
                        }
                        if (activity != null && keepScreenOnClearedActivity.get() == activity) {
                            keepScreenOnClearedActivity = new WeakReference<>(null);
                        }
                    }
                };
                app.registerActivityLifecycleCallbacks(callbacks);
                lifecycleCallbacks = callbacks;
            }
            installed = true;
            ProbeLog.info("WECHAT_CALL_BRIDGE_READY");
            Log.i("WatchLink", "WECHAT_CALL_BRIDGE_READY");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            installed = false;
            ProbeLog.failure("WECHAT_CALL_BRIDGE_UNAVAILABLE", error);
            Log.w("WatchLink", "WECHAT_CALL_BRIDGE_UNAVAILABLE", error);
        }
    }

    private void trackVoipActivity(Activity activity) {
        if (isVoipActivity(activity)) {
            currentVoipActivity = new WeakReference<>(activity);
        }
    }

    private static boolean isVoipActivity(Activity activity) {
        return activity != null && WechatCallPolicy.isVoipActivityName(activity.getClass().getName());
    }

    private boolean isLockOrAsleep() {
        KeyguardManager km = host.getSystemService(KeyguardManager.class);
        PowerManager pm = host.getSystemService(PowerManager.class);
        boolean keyguardLocked = km != null && km.isKeyguardLocked();
        boolean interactive = pm == null || pm.isInteractive();
        return WechatCallPolicy.shouldSuppressOnWatchAccept(keyguardLocked, interactive);
    }

    private boolean armLockSuppressionIfLocked() {
        if (isLockOrAsleep()) {
            suppressLockUiUntilElapsed = SystemClock.elapsedRealtime() + LOCK_SUPPRESS_WINDOW_MS;
            return true;
        }
        disarmLockSuppression();
        return false;
    }

    private void disarmLockSuppression() {
        suppressLockUiUntilElapsed = 0L;
        mainHandler.post(() -> {
            if (pendingMoveBack != null) {
                mainHandler.removeCallbacks(pendingMoveBack);
                pendingMoveBack = null;
            }
        });
    }

    private boolean isLockSuppressionActive() {
        KeyguardManager km = host.getSystemService(KeyguardManager.class);
        PowerManager pm = host.getSystemService(PowerManager.class);
        boolean keyguardLocked = km != null && km.isKeyguardLocked();
        boolean interactive = pm == null || pm.isInteractive();
        return WechatCallPolicy.isLockSuppressionActive(
                SystemClock.elapsedRealtime(), suppressLockUiUntilElapsed, keyguardLocked, interactive);
    }

    private void scheduleMoveTaskToBack(Activity target, long delayMs) {
        WeakReference<Activity> ref = target == null ? null : new WeakReference<>(target);
        mainHandler.post(() -> {
            if (pendingMoveBack != null) {
                mainHandler.removeCallbacks(pendingMoveBack);
            }
            Runnable task = () -> {
                pendingMoveBack = null;
                Activity act = ref != null ? ref.get() : currentVoipActivity.get();
                suppressVoipActivity(act, true);
            };
            pendingMoveBack = task;
            mainHandler.postDelayed(task, delayMs);
        });
    }

    @SuppressWarnings("deprecation")
    private void suppressVoipActivity(Activity activity, boolean moveToBack) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || !isLockSuppressionActive()) {
            return;
        }
        try {
            activity.setTurnScreenOn(false);
            activity.setShowWhenLocked(false);
            Window window = activity.getWindow();
            if (window != null) {
                if ((window.getAttributes().flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0) {
                    keepScreenOnClearedActivity = new WeakReference<>(activity);
                }
                window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
            }
            if (moveToBack) {
                boolean moved = activity.moveTaskToBack(true);
                if (moved) {
                    suppressLockUiUntilElapsed = 0L;
                }
                ProbeLog.info("WECHAT_CALL_LOCK_GUARD result=" + (moved ? "APPLIED" : "FAILED"));
            }
        } catch (RuntimeException error) {
            ProbeLog.failure("WECHAT_CALL_LOCK_GUARD_FAILED", error);
        }
    }

    private void restoreKeepScreenOnIfUnlocked(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || keepScreenOnClearedActivity.get() != activity || isLockOrAsleep()) {
            return;
        }
        keepScreenOnClearedActivity = new WeakReference<>(null);
        try {
            Window window = activity.getWindow();
            if (window != null) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        } catch (RuntimeException ignored) {
            // Best-effort restoration when returning to the call UI after unlocking.
        }
    }

    private static int operationFor(String command) {
        if (WechatCallWire.CMD_ACCEPT.equals(command)) return 1;
        if (WechatCallWire.CMD_REJECT.equals(command) || WechatCallWire.CMD_HANGUP.equals(command)) return 2;
        return 0;
    }

    void close() {
        installed = false;
        disarmLockSuppression();
        currentVoipActivity = new WeakReference<>(null);
        keepScreenOnClearedActivity = new WeakReference<>(null);
        Application.ActivityLifecycleCallbacks callbacks = lifecycleCallbacks;
        lifecycleCallbacks = null;
        if (callbacks != null && host instanceof Application app) {
            try { app.unregisterActivityLifecycleCallbacks(callbacks); } catch (RuntimeException ignored) {}
        }
        BroadcastReceiver old = receiver;
        receiver = null;
        if (old != null) {
            try { host.unregisterReceiver(old); } catch (RuntimeException ignored) {}
        }
    }
}
