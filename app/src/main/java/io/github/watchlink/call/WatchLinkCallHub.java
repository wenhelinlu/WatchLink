package io.github.watchlink.call;

import android.content.ComponentName;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.telecom.Connection;
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.util.Log;
import androidx.annotation.RequiresApi;
import io.github.watchlink.alarm.probe.ProbeLog;

/**
 * Self-managed Telecom phone account and call lifecycle for WeChat voice calls.
 *
 * <p>Telecom exposes the incoming call over Bluetooth HFP to the watch. Watch answer/reject/hangup
 * callbacks are mapped to WeChat's ShortcutVoipControllerEvent through {@link WechatCallWire}.
 * Incoming presence itself comes from Health's notification observer in {@code WatchLinkCallIngress}.</p>
 */
@RequiresApi(34)
public final class WatchLinkCallHub {
    static final String TAG = "WatchLinkCall";
    private static final String ACCOUNT_ID = "watchlink-wechat";
    private static final String LEGACY_ACCOUNT_ID = "watchlink-wechat-poc";
    private static final String ACCOUNT_LABEL = "微信语音";
    private static final String CALLER_NAME = "微信语音";
    private static final String CALL_ADDRESS = "00000000";

    private static final HealthCallMetaTracker healthMeta = new HealthCallMetaTracker();
    private static volatile WatchLinkCallService.PendingConnection current;
    private static volatile String pendingCaller;
    private static boolean incomingPending;
    private static boolean canceledBeforeBind;
    private static WechatCallAudioMonitor audioMonitor;

    private WatchLinkCallHub() {}

    static PhoneAccountHandle handle(Context context) {
        return handle(context, ACCOUNT_ID);
    }

    private static PhoneAccountHandle handle(Context context, String id) {
        return new PhoneAccountHandle(new ComponentName(context, WatchLinkCallService.class), id);
    }

    private static void stopAudioMonitorLocked() {
        if (audioMonitor != null) {
            audioMonitor.stop();
            audioMonitor = null;
        }
    }

    static synchronized void attachIncomingConnection(Context context,
                                                      WatchLinkCallService.PendingConnection connection) {
        incomingPending = false;
        if (canceledBeforeBind || WechatCallAudioMonitor.isVoiceCallAudioActive(context)) {
            boolean wasCanceled = canceledBeforeBind;
            canceledBeforeBind = false;
            stopAudioMonitorLocked();
            connection.endLocally(DisconnectCause.ANSWERED_ELSEWHERE);
            sendHealthEndedIfActive(context);
            if (!wasCanceled) {
                ProbeLog.info("WECHAT_CALL_TELECOM cmd=ENDED result=PHONE_ANSWERED");
            }
            return;
        }
        current = connection;
    }

    static String requestedCaller() {
        return pendingCaller;
    }

    private static void sendHealthEndedIfActive(Context context) {
        if (healthMeta.consumeEndedIfActive()) {
            WechatCallWire.sendHealthCallMeta(context, WechatCallWire.STATE_ENDED, null, CALL_ADDRESS);
        }
    }

    static synchronized void clear(WatchLinkCallService.PendingConnection connection) {
        if (current == connection) {
            current = null;
            stopAudioMonitorLocked();
        }
    }

    private static boolean registerLocked(Context context) {
        try {
            TelecomManager tm = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) {
                ProbeLog.info("WECHAT_CALL_TELECOM_FAILED type=IllegalStateException");
                return false;
            }
            PhoneAccount account = PhoneAccount.builder(handle(context), ACCOUNT_LABEL)
                    .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                    .setHighlightColor(0xFF07C160)
                    .build();
            tm.registerPhoneAccount(account);
            // The POC build used a different handle id; remove it so Telecom never shows two entries.
            try { tm.unregisterPhoneAccount(handle(context, LEGACY_ACCOUNT_ID)); }
            catch (RuntimeException ignored) {}
            ProbeLog.info("WECHAT_CALL_TELECOM cmd=REGISTER result=READY");
            return true;
        } catch (RuntimeException | LinkageError error) {
            ProbeLog.failure("WECHAT_CALL_TELECOM_FAILED", error);
            return false;
        }
    }

    public static synchronized String register(Context context) {
        return registerLocked(context) ? "registered" : "register failed";
    }

    /** Starts one self-managed incoming call. Duplicate WeChat posts are ignored by the caller. */
    public static synchronized String startIncoming(Context context) {
        return startIncoming(context, null);
    }

    /** Starts one self-managed incoming call with the WeChat caller display name when available. */
    public static synchronized String startIncoming(Context context, String callerName) {
        if (current != null) {
            ProbeLog.info("WECHAT_CALL_TELECOM cmd=INCOMING result=ALREADY_ACTIVE");
            return "already active";
        }
        Context appContext = context.getApplicationContext();
        if (WechatCallAudioMonitor.isVoiceCallAudioActive(appContext)) {
            Log.i(TAG, "skip incoming: voice call audio already active");
            ProbeLog.info("WECHAT_CALL_TELECOM cmd=INCOMING result=PHONE_ANSWERED");
            return "phone answered";
        }
        if (!registerLocked(context)) return "register failed";
        try {
            TelecomManager tm = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
            Bundle extras = new Bundle();
            extras.putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS,
                    Uri.fromParts("tel", CALL_ADDRESS, null));
            Bundle details = new Bundle();
            String caller = WechatCallPolicy.sanitize(callerName);
            if (caller == null) caller = CALLER_NAME;
            pendingCaller = caller;
            details.putString("caller", caller);
            extras.putBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS, details);
            tm.addNewIncomingCall(handle(context), extras);
            if (WechatCallWire.sendHealthCallMeta(context, WechatCallWire.STATE_RINGING, caller, CALL_ADDRESS)) {
                healthMeta.markRingingSent();
            }
            incomingPending = true;
            canceledBeforeBind = false;
            stopAudioMonitorLocked();
            WechatCallAudioMonitor monitor = new WechatCallAudioMonitor(appContext);
            audioMonitor = monitor;
            monitor.start(source -> onPhoneCallAudioActive(appContext, source));
            ProbeLog.info("WECHAT_CALL_TELECOM cmd=INCOMING result=SUBMITTED");
            return "incoming submitted";
        } catch (RuntimeException | LinkageError error) {
            incomingPending = false;
            canceledBeforeBind = false;
            stopAudioMonitorLocked();
            ProbeLog.failure("WECHAT_CALL_TELECOM_FAILED", error);
            return "incoming failed";
        }
    }

    /** Called when active voice-call audio appears while the watch call is still ringing. */
    static synchronized void onPhoneCallAudioActive(Context context, String source) {
        WatchLinkCallService.PendingConnection connection = current;
        if (connection == null) {
            if (incomingPending) {
                canceledBeforeBind = true;
                stopAudioMonitorLocked();
                sendHealthEndedIfActive(context);
                ProbeLog.info("WECHAT_CALL_TELECOM cmd=ENDED result=PHONE_ANSWERED");
            } else {
                stopAudioMonitorLocked();
            }
            return;
        }
        if (!WechatCallPolicy.shouldTearDownRingingOnPhoneAudio(
                true, connection.isLocallyEnding(), connection.getState() == Connection.STATE_RINGING)) {
            stopAudioMonitorLocked();
            return;
        }
        Log.i(TAG, "phone answered detected via " + source + "; tearing down ringing watch call");
        stopAudioMonitorLocked();
        connection.endLocally(DisconnectCause.ANSWERED_ELSEWHERE);
        sendHealthEndedIfActive(context);
        ProbeLog.info("WECHAT_CALL_TELECOM cmd=ENDED result=PHONE_ANSWERED");
    }

    /** Called when the watch/HFP/system accepts the self-managed call. */
    static synchronized void onConnectionAnswered(Context context,
                                                  WatchLinkCallService.PendingConnection connection) {
        if (current != connection || connection.isLocallyEnding()) return;
        stopAudioMonitorLocked();
        incomingPending = false;
        canceledBeforeBind = false;
        boolean sent = WechatCallWire.sendCommand(context, WechatCallWire.CMD_ACCEPT);
        if (WechatCallWire.sendHealthCallMeta(context, WechatCallWire.STATE_ANSWERED, null, CALL_ADDRESS)) {
            healthMeta.markAnsweredSent();
        }
        ProbeLog.info("WECHAT_CALL_TELECOM cmd=ACCEPT result=" + (sent ? "SENT" : "FAILED"));
    }

    /** Called when the watch/HFP/system rejects a ringing call. */
    static synchronized void onConnectionRejected(Context context,
                                                  WatchLinkCallService.PendingConnection connection) {
        if (current != connection || connection.isLocallyEnding()) return;
        stopAudioMonitorLocked();
        incomingPending = false;
        canceledBeforeBind = false;
        boolean sent = WechatCallWire.sendCommand(context, WechatCallWire.CMD_REJECT);
        sendHealthEndedIfActive(context);
        ProbeLog.info("WECHAT_CALL_TELECOM cmd=REJECT result=" + (sent ? "SENT" : "FAILED"));
    }

    /** Called when the watch/HFP/system hangs up an active call. */
    static synchronized void onConnectionDisconnected(Context context,
                                                      WatchLinkCallService.PendingConnection connection) {
        if (current != connection || connection.isLocallyEnding()) return;
        stopAudioMonitorLocked();
        incomingPending = false;
        canceledBeforeBind = false;
        boolean sent = WechatCallWire.sendCommand(context, WechatCallWire.CMD_HANGUP);
        sendHealthEndedIfActive(context);
        ProbeLog.info("WECHAT_CALL_TELECOM cmd=HANGUP result=" + (sent ? "SENT" : "FAILED"));
    }

    /** Called when Telecom aborts the ringing self-managed connection before accept/reject. */
    static synchronized void onConnectionAborted(Context context,
                                                 WatchLinkCallService.PendingConnection connection) {
        if (current == connection) current = null;
        stopAudioMonitorLocked();
        incomingPending = false;
        canceledBeforeBind = false;
        sendHealthEndedIfActive(context);
    }

    /** Called when Telecom fails to create the incoming self-managed connection. */
    static synchronized void onIncomingConnectionFailed(Context context) {
        stopAudioMonitorLocked();
        incomingPending = false;
        canceledBeforeBind = false;
        sendHealthEndedIfActive(context);
    }

    /** WeChat's call notification disappeared; tear down the mirror call locally, no echo back. */
    public static synchronized void onWechatEnded(Context context) {
        stopAudioMonitorLocked();
        WatchLinkCallService.PendingConnection connection = current;
        if (connection == null || connection.isLocallyEnding()) {
            if (connection == null && incomingPending) {
                canceledBeforeBind = true;
            }
            incomingPending = false;
            sendHealthEndedIfActive(context);
            ProbeLog.info("WECHAT_CALL_TELECOM cmd=ENDED result=NO_ACTIVE_CALL");
            return;
        }
        incomingPending = false;
        canceledBeforeBind = false;
        int cause = connection.getState() == Connection.STATE_RINGING
                ? DisconnectCause.CANCELED : DisconnectCause.LOCAL;
        connection.endLocally(cause);
        sendHealthEndedIfActive(context);
        ProbeLog.info("WECHAT_CALL_TELECOM cmd=ENDED result=DISCONNECTED");
    }

    public static synchronized String unregister(Context context) {
        try {
            TelecomManager tm = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
            if (tm != null) {
                tm.unregisterPhoneAccount(handle(context));
                tm.unregisterPhoneAccount(handle(context, LEGACY_ACCOUNT_ID));
            }
            return "unregistered";
        } catch (RuntimeException error) {
            return "unregister failed: " + error;
        }
    }
}
