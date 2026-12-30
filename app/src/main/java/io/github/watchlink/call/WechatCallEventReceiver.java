package io.github.watchlink.call;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import io.github.watchlink.alarm.probe.ProbeLog;

/**
 * Owner-app entry point for WeChat call presence from Health :DaemonService. The manifest receiver
 * is exported so a cold owner process can be woken, but it only accepts a fresh broadcast whose
 * OS-reported sender UID and package match the installed Huawei Health app.
 */
public final class WechatCallEventReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null || Build.VERSION.SDK_INT < 34
                || !WechatCallWire.ACTION_EVENT.equals(intent.getAction())) return;
        if (!WechatCallWire.trustedHealthSender(context, getSentFromUid(), getSentFromPackage())) {
            ProbeLog.info("WECHAT_CALL_APP_REJECTED reason=PERMISSION_DENIED");
            return;
        }
        if (!WechatCallWire.isFreshEvent(intent)) {
            ProbeLog.info("WECHAT_CALL_APP_REJECTED reason=EXPIRED");
            return;
        }
        String state = intent.getStringExtra(WechatCallWire.EXTRA_STATE);
        if (WechatCallWire.STATE_RINGING.equals(state)) {
            ProbeLog.info("WECHAT_CALL_APP_STATE state=RINGING");
            String caller = WechatCallPolicy.sanitize(intent.getStringExtra(WechatCallWire.EXTRA_CALLER));
            WatchLinkCallHub.startIncoming(context.getApplicationContext(), caller);
        } else if (WechatCallWire.STATE_ENDED.equals(state)) {
            ProbeLog.info("WECHAT_CALL_APP_STATE state=ENDED");
            WatchLinkCallHub.onWechatEnded(context.getApplicationContext());
        }
    }
}
