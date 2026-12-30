package io.github.watchlink.xposed;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.SystemClock;
import androidx.annotation.RequiresApi;
import io.github.watchlink.BuildConfig;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.call.WechatCallPolicy;
import io.github.watchlink.call.WechatCallWire;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;

/**
 * Mirrors WeChat voice-call metadata from the owner app's self-managed Telecom call into Huawei
 * Health's native {@code NotifySendData} ({@code Service 2}, {@code msgType = 1 / 13 / 12}) path
 * inside {@code :PhoneService}.
 *
 * <p>HUAWEI WATCH 5 renders the caller's display name on its HFP incoming-call screen from the
 * companion BLE/SPP call-state packet (just like iOS ANCS or Health's {@code PhoneListManager}),
 * not from HFP {@code +CLIP} alpha text alone. Self-managed Telecom calls never fire
 * {@code TelephonyManager.CALL_STATE_RINGING}, so this bridge supplies the matching packet.</p>
 */
@RequiresApi(34)
final class HealthWechatCallBridge {
    private static final String DEVICE_COMMAND_CLASS = "com.huawei.datatype.DeviceCommand";
    private static final String MSG_TEXT_CLASS = "com.huawei.hwcommonmodel.datatypes.MsgText";
    private static final String PHONE_LIST_MANAGER_CLASS =
            "com.huawei.hwdevice.phoneprocess.mgr.telephony.PhoneListManager";
    private static final String DEFAULT_LABEL = "微信语音";
    private static final String CALLER_BADGE = "\uD83D\uDCAC"; // 💬
    private static final long ACTIVE_CALL_WINDOW_MS = 60_000L;
    private static final int MSG_TYPE_INCOMING = 1;
    private static final int MSG_TYPE_IDLE = 12;
    private static final int MSG_TYPE_OFFHOOK = 13;
    private static final int TEXT_TYPE_NAME = 1;
    private static final int TEXT_TYPE_NUMBER = 7;
    private static final int SEND_COMMAND_TYPE_CALL = 3;

    private final Context app;
    private final int ownerUid;
    private final ScheduledThreadPoolExecutor worker;

    private Constructor<?> msgTextCtor;
    private Method getInstance;
    private Method buildCommand;
    private Method sendCommand;
    private Method extendIncoming;
    private BroadcastReceiver receiver;
    private volatile boolean installed;
    private volatile boolean wechatCallActive;
    private volatile long wechatCallActiveUntilElapsed;

    HealthWechatCallBridge(Context app, int ownerUid, ScheduledThreadPoolExecutor worker) {
        this.app = app;
        this.ownerUid = ownerUid;
        this.worker = worker;
    }

    void install(AlarmObserverInstaller installer, HealthSymbolResolver.Symbols symbols) {
        if (symbols == null || symbols.notifySendDataClass() == null
                || symbols.notifySendDataClass().isEmpty()) {
            ProbeLog.info("WECHAT_CALL_META_UNAVAILABLE");
            return;
        }
        try {
            Class<?> notifySendDataCls = installer.target(symbols.notifySendDataClass());
            Class<?> deviceCommandCls = installer.target(DEVICE_COMMAND_CLASS);
            Class<?> msgTextCls = installer.target(MSG_TEXT_CLASS);

            msgTextCtor = msgTextCls.getConstructor(int.class, String.class);
            getInstance = uniqueMethod(notifySendDataCls, true, notifySendDataCls, Context.class);
            buildCommand = uniqueMethod(notifySendDataCls, false, deviceCommandCls,
                    int.class, boolean.class, List.class, List.class, String.class);
            sendCommand = uniqueMethod(notifySendDataCls, false, boolean.class,
                    deviceCommandCls, int.class);
            extendIncoming = uniqueMethod(notifySendDataCls, false, deviceCommandCls,
                    deviceCommandCls);

            if (getInstance == null || buildCommand == null || sendCommand == null) {
                ProbeLog.info("WECHAT_CALL_META_UNAVAILABLE");
                return;
            }
            getInstance.setAccessible(true);
            buildCommand.setAccessible(true);
            sendCommand.setAccessible(true);
            if (extendIncoming != null) extendIncoming.setAccessible(true);

            BroadcastReceiver candidate = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (!installed || intent == null
                            || !WechatCallWire.ACTION_HEALTH_CALL_META.equals(intent.getAction())) {
                        return;
                    }
                    if (getSentFromUid() != ownerUid
                            || !BuildConfig.APPLICATION_ID.equals(getSentFromPackage())
                            || !WechatCallWire.isFreshEvent(intent)) {
                        return;
                    }
                    String state = intent.getStringExtra(WechatCallWire.EXTRA_STATE);
                    String caller = WechatCallPolicy.sanitize(intent.getStringExtra(WechatCallWire.EXTRA_CALLER));
                    String number = WechatCallPolicy.sanitize(intent.getStringExtra(WechatCallWire.EXTRA_NUMBER));
                    PendingResult pending = goAsync();
                    try {
                        worker.execute(() -> {
                            try {
                                dispatch(state, caller, number);
                            } finally {
                                pending.finish();
                            }
                        });
                    } catch (RuntimeException shuttingDown) {
                        pending.finish();
                    }
                }
            };
            app.registerReceiver(candidate,
                    new IntentFilter(WechatCallWire.ACTION_HEALTH_CALL_META),
                    Context.RECEIVER_EXPORTED);
            receiver = candidate;
            installed = true;
            installEmptyRingSuppressor(installer);
            ProbeLog.info("WECHAT_CALL_META_READY");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            installed = false;
            ProbeLog.failure("WECHAT_CALL_META_UNAVAILABLE", unavailable);
        }
    }

    /**
     * Prevents PhoneListManager from overwriting our WeChat caller name with an empty
     * incoming-call packet when TelephonyManager fires state=RINGING with incomingNumber=null
     * for the self-managed call. Fail-open: never disables the metadata bridge or real phone calls.
     */
    private void installEmptyRingSuppressor(AlarmObserverInstaller installer) {
        try {
            Class<?> phoneListManager = installer.target(PHONE_LIST_MANAGER_CLASS);
            Method handleLinkLayer = uniqueMethod(phoneListManager, false, void.class,
                    String.class, String.class, String.class, String.class, boolean.class);
            if (handleLinkLayer == null) return;
            handleLinkLayer.setAccessible(true);
            installer.intercept("health.wechat.call.suppress_empty_ring", handleLinkLayer, chain -> {
                if (installed && wechatCallActive
                        && SystemClock.elapsedRealtime() <= wechatCallActiveUntilElapsed) {
                    Object rawNumber = chain.getArg(0);
                    boolean outgoing = Boolean.TRUE.equals(chain.getArg(4));
                    if (!outgoing && (rawNumber == null || (rawNumber instanceof String s && s.isEmpty()))) {
                        return null;
                    }
                }
                return chain.proceed();
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Optional safeguard; do not break WECHAT_CALL_META_READY.
        }
    }

    private void dispatch(String state, String caller, String number) {
        if (!installed || state == null) return;
        if (WechatCallWire.STATE_RINGING.equals(state)) {
            wechatCallActive = true;
            wechatCallActiveUntilElapsed = SystemClock.elapsedRealtime() + ACTIVE_CALL_WINDOW_MS;
        } else if (WechatCallWire.STATE_ANSWERED.equals(state) || WechatCallWire.STATE_ENDED.equals(state)) {
            wechatCallActive = false;
            wechatCallActiveUntilElapsed = 0L;
        }
        try {
            Object nsd = getInstance.invoke(null, app);
            if (nsd == null) {
                ProbeLog.info("WECHAT_CALL_META state=" + state + " result=FAILED");
                return;
            }
            if (WechatCallWire.STATE_RINGING.equals(state)) {
                List<Object> textList = new ArrayList<>(2);
                String display = WechatCallPolicy.sanitize(caller);
                String headline = (display == null || DEFAULT_LABEL.equals(display))
                        ? DEFAULT_LABEL
                        : (display + " " + CALLER_BADGE);
                // Empirically verified on WATCH 5:
                // 1. textType=5 and textType=6 override textType=1 on line 1, so only 1 and 7 are sent.
                // 2. textType=7 must match Telecom HFP's CALL_ADDRESS ("00000000") verbatim, or WATCH 5
                //    drops the BLE caller name when HFP connects ~1s later.
                textList.add(msgTextCtor.newInstance(TEXT_TYPE_NAME, headline));
                if (number != null) {
                    textList.add(msgTextCtor.newInstance(TEXT_TYPE_NUMBER, number));
                }
                // Keep packageName null on msgType=1: passing "com.tencent.mm" (TLV 17) does not show a
                // WeChat icon on WATCH 5 and prevents msgType=12 (packageName=null) from stopping vibration.
                Object cmd = buildCommand.invoke(nsd, MSG_TYPE_INCOMING, true,
                        new ArrayList<>(), textList, null);
                if (extendIncoming != null && cmd != null) {
                    try {
                        Object extended = extendIncoming.invoke(nsd, cmd);
                        if (extended != null) cmd = extended;
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                        // Keep the base incoming-call command if extension fails.
                    }
                }
                boolean sent = cmd != null && Boolean.TRUE.equals(sendCommand.invoke(nsd, cmd, SEND_COMMAND_TYPE_CALL));
                ProbeLog.info("WECHAT_CALL_META state=RINGING result=" + (sent ? "SENT" : "FAILED"));
            } else if (WechatCallWire.STATE_ANSWERED.equals(state)) {
                sendState(nsd, MSG_TYPE_OFFHOOK, WechatCallWire.STATE_ANSWERED);
            } else if (WechatCallWire.STATE_ENDED.equals(state)) {
                sendState(nsd, MSG_TYPE_IDLE, WechatCallWire.STATE_ENDED);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) {
            ProbeLog.failure("WECHAT_CALL_META_FAILED", failed);
        }
    }

    private void sendState(Object nsd, int msgType, String stateLabel) throws ReflectiveOperationException {
        List<Object> textList = new ArrayList<>(1);
        textList.add(msgTextCtor.newInstance(TEXT_TYPE_NAME, ""));
        Object cmd = buildCommand.invoke(nsd, msgType, false, new ArrayList<>(), textList, null);
        boolean sent = cmd != null && Boolean.TRUE.equals(sendCommand.invoke(nsd, cmd, SEND_COMMAND_TYPE_CALL));
        ProbeLog.info("WECHAT_CALL_META state=" + stateLabel + " result=" + (sent ? "SENT" : "FAILED"));
    }

    private static Method uniqueMethod(Class<?> owner, boolean expectStatic, Class<?> returnType,
                                       Class<?>... paramTypes) {
        Method found = null;
        for (Method method : owner.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) continue;
            if (Modifier.isStatic(method.getModifiers()) != expectStatic) continue;
            if (method.getReturnType() != returnType) continue;
            Class<?>[] actual = method.getParameterTypes();
            if (actual.length != paramTypes.length) continue;
            boolean match = true;
            for (int i = 0; i < actual.length; i++) {
                if (actual[i] != paramTypes[i]) {
                    match = false;
                    break;
                }
            }
            if (!match) continue;
            if (found != null) return null;
            found = method;
        }
        return found;
    }

    void close() {
        installed = false;
        wechatCallActive = false;
        wechatCallActiveUntilElapsed = 0L;
        BroadcastReceiver old = receiver;
        receiver = null;
        if (old != null) {
            try { app.unregisterReceiver(old); } catch (RuntimeException ignored) {}
        }
    }
}
