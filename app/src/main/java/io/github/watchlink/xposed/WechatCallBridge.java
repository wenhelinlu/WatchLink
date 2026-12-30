package io.github.watchlink.xposed;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.util.Log;
import androidx.annotation.RequiresApi;
import io.github.watchlink.BuildConfig;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.call.WechatCallWire;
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
 * <p>The receiver is exported only to callers holding the module's signature permission and also
 * verifies the OS-supplied sender UID/package against the installed owner module.</p>
 */
@RequiresApi(34)
final class WechatCallBridge {
    private static final String EVENT_CLASS = "com.tencent.mm.autogen.events.ShortcutVoipControllerEvent";

    private final Context host;
    private final ClassLoader loader;
    private final int ownerUid;
    private Constructor<?> eventConstructor;
    private Field eventPayload;
    private Field operation;
    private Method publish;
    private Field shortcutReady;
    private BroadcastReceiver receiver;
    private volatile boolean installed;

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
                    try {
                        shortcutReady.setBoolean(null, true);
                        Object event = eventConstructor.newInstance();
                        Object payload = eventPayload.get(event);
                        operation.setInt(payload, operationValue);
                        Object accepted = publish.invoke(event);
                        ProbeLog.info("WECHAT_CALL_COMMAND cmd=" + command + " result=PUBLISHED");
                        Log.i("WatchLink", "WECHAT_CALL_COMMAND cmd=" + command + " published=" + accepted);
                    } catch (InvocationTargetException error) {
                        ProbeLog.failure("WECHAT_CALL_COMMAND_FAILED", error);
                        Log.w("WatchLink", "WECHAT_CALL_COMMAND_FAILED cmd=" + command, error);
                    } catch (ReflectiveOperationException | RuntimeException error) {
                        ProbeLog.failure("WECHAT_CALL_COMMAND_FAILED", error);
                        Log.w("WatchLink", "WECHAT_CALL_COMMAND_FAILED cmd=" + command, error);
                    }
                }
            };
            IntentFilter filter = new IntentFilter(WechatCallWire.ACTION_COMMAND);
            host.registerReceiver(candidate, filter, WechatCallWire.PERMISSION, null,
                    Context.RECEIVER_EXPORTED);
            receiver = candidate;
            installed = true;
            ProbeLog.info("WECHAT_CALL_BRIDGE_READY");
            Log.i("WatchLink", "WECHAT_CALL_BRIDGE_READY");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            installed = false;
            ProbeLog.failure("WECHAT_CALL_BRIDGE_UNAVAILABLE", error);
            Log.w("WatchLink", "WECHAT_CALL_BRIDGE_UNAVAILABLE", error);
        }
    }

    private static int operationFor(String command) {
        if (WechatCallWire.CMD_ACCEPT.equals(command)) return 1;
        if (WechatCallWire.CMD_REJECT.equals(command) || WechatCallWire.CMD_HANGUP.equals(command)) return 2;
        return 0;
    }

    void close() {
        installed = false;
        BroadcastReceiver old = receiver;
        receiver = null;
        if (old != null) {
            try { host.unregisterReceiver(old); } catch (RuntimeException ignored) {}
        }
    }
}
