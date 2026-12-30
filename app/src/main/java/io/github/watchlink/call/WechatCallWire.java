package io.github.watchlink.call;

import android.app.BroadcastOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import androidx.annotation.RequiresApi;
import io.github.watchlink.BuildConfig;
import io.github.watchlink.validation.DailyAlarmWire;

/**
 * Authenticated IPC for the WeChat voice-call bridge.
 *
 * <p>Health :DaemonService observes WeChat's call-category notification and wakes the owner app
 * through an explicit component broadcast. The owner app reports a self-managed Telecom call and
 * forwards watch answer/reject/hangup commands to the module receiver installed inside WeChat's
 * main process. Both directions use the module's signature permission or verify the OS-reported
 * sender UID/package; neither accepts unauthenticated commands.</p>
 */
public final class WechatCallWire {
    public static final String WECHAT_PACKAGE = "com.tencent.mm";
    public static final String HEALTH_PACKAGE = "com.huawei.health";
    public static final String PERMISSION = BuildConfig.APPLICATION_ID + ".permission.CONTROL_RINGING";

    public static final String ACTION_COMMAND = BuildConfig.APPLICATION_ID + ".action.WECHAT_CALL_COMMAND_V1";
    public static final String ACTION_EVENT = BuildConfig.APPLICATION_ID + ".action.WECHAT_CALL_EVENT_V1";
    public static final String ACTION_HEALTH_CALL_META = BuildConfig.APPLICATION_ID + ".action.WECHAT_CALL_META_V1";

    public static final String EXTRA_STATE = "state";
    public static final String EXTRA_COMMAND = "cmd";
    public static final String EXTRA_CALLER = "caller";
    public static final String EXTRA_NUMBER = "number";
    public static final String STATE_RINGING = "RINGING";
    public static final String STATE_ANSWERED = "ANSWERED";
    public static final String STATE_ENDED = "ENDED";

    public static final String CMD_ACCEPT = "ACCEPT";
    public static final String CMD_REJECT = "REJECT";
    public static final String CMD_HANGUP = "HANGUP";

    public static final long EVENT_MAX_AGE_MS = 15_000L;

    private WechatCallWire() {}

    /** Called from the Health daemon process when the aggregate WeChat call presence changes. */
    @RequiresApi(34)
    public static void sendEvent(Context healthProcess, String state, String callerName) {
        if (!STATE_RINGING.equals(state) && !STATE_ENDED.equals(state)) return;
        Intent message = new Intent(ACTION_EVENT);
        message.setComponent(new ComponentName(BuildConfig.APPLICATION_ID, WechatCallEventReceiver.class.getName()));
        message.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        message.putExtra(EXTRA_STATE, state)
                .putExtra("at", System.currentTimeMillis())
                .putExtra("elapsed", SystemClock.elapsedRealtime());
        String caller = WechatCallPolicy.sanitize(callerName);
        if (caller != null) message.putExtra(EXTRA_CALLER, caller);
        DailyAlarmWire.send(healthProcess, message);
    }

    /** Called from the owner app after Telecom reports a watch/HFP answer, reject, or hangup. */
    @RequiresApi(34)
    public static boolean sendCommand(Context app, String command) {
        if (!CMD_ACCEPT.equals(command) && !CMD_REJECT.equals(command) && !CMD_HANGUP.equals(command)) {
            return false;
        }
        Intent message = new Intent(ACTION_COMMAND)
                .setPackage(WECHAT_PACKAGE)
                .putExtra(EXTRA_COMMAND, command)
                .putExtra("at", System.currentTimeMillis())
                .putExtra("elapsed", SystemClock.elapsedRealtime());
        // Share the module owner's real UID/package so the receiver inside WeChat can authenticate
        // even if a custom ROM ignores the requested signature broadcast permission.
        app.sendBroadcast(message, null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
        return true;
    }

    /** Called from the owner app to mirror Telecom call metadata to Health :PhoneService. */
    @RequiresApi(34)
    public static boolean sendHealthCallMeta(Context app, String state, String callerName, String phoneNumber) {
        if (app == null || (!STATE_RINGING.equals(state) && !STATE_ANSWERED.equals(state)
                && !STATE_ENDED.equals(state))) {
            return false;
        }
        try {
            Intent message = new Intent(ACTION_HEALTH_CALL_META)
                    .setPackage(HEALTH_PACKAGE)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                    .putExtra(EXTRA_STATE, state)
                    .putExtra("at", System.currentTimeMillis())
                    .putExtra("elapsed", SystemClock.elapsedRealtime());
            String caller = WechatCallPolicy.sanitize(callerName);
            if (caller != null) message.putExtra(EXTRA_CALLER, caller);
            String number = WechatCallPolicy.sanitize(phoneNumber);
            if (number != null) message.putExtra(EXTRA_NUMBER, number);
            app.sendBroadcast(message, null,
                    BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    public static boolean isFreshEvent(Intent intent) {
        if (intent == null) return false;
        return DailyAlarmWire.inWindow(intent.getLongExtra("at", 0),
                intent.getLongExtra("elapsed", -1), EVENT_MAX_AGE_MS);
    }

    /** Verifies that a broadcast arrived from the currently installed Huawei Health UID. */
    public static boolean trustedHealthSender(Context context, int senderUid, String senderPackage) {
        if (Build.VERSION.SDK_INT < 34 || context == null
                || senderUid < 0 || !HEALTH_PACKAGE.equals(senderPackage)) return false;
        try {
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(HEALTH_PACKAGE, 0);
            return info != null && info.uid == senderUid;
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

}
