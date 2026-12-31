package io.github.watchlink.call;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.telecom.CallAudioState;
import android.telecom.Connection;
import android.telecom.ConnectionRequest;
import android.telecom.ConnectionService;
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import androidx.annotation.RequiresApi;
import android.util.Log;

/** Self-managed VoIP ConnectionService exposed to Telecom and the watch's Bluetooth HFP link. */
@RequiresApi(34)
public final class WatchLinkCallService extends ConnectionService {
    static final String TAG = "WatchLinkCall";
    private static final String ACCOUNT_LABEL = "微信语音";

    @Override
    public Connection onCreateIncomingConnection(PhoneAccountHandle connectionManagerPhoneAccount,
                                                 ConnectionRequest request) {
        Log.i(TAG, "onCreateIncomingConnection request=" + request);
        final PendingConnection connection = new PendingConnection(this);
        connection.setConnectionProperties(Connection.PROPERTY_SELF_MANAGED);
        connection.setAudioModeIsVoip(true);
        Uri address = request == null ? null : request.getAddress();
        if (address == null) address = Uri.fromParts("tel", "00000000", null);
        connection.setAddress(address, TelecomManager.PRESENTATION_ALLOWED);
        String caller = null;
        if (request != null && request.getExtras() != null) {
            Bundle requestExtras = request.getExtras();
            // Telecom nests the caller's EXTRA_INCOMING_CALL_EXTRAS bundle inside the
            // ConnectionRequest extras on Android 17; accept both shapes.
            Bundle details = requestExtras.getBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS);
            if (details != null) caller = WechatCallPolicy.sanitize(details.getString("caller"));
            if (caller == null) caller = WechatCallPolicy.sanitize(requestExtras.getString("caller"));
        }
        if (caller == null) caller = WechatCallPolicy.sanitize(WatchLinkCallHub.requestedCaller());
        boolean callerFromWeChat = caller != null;
        Log.i(TAG, "CONN callerFromWeChat=" + callerFromWeChat);
        if (caller == null) caller = ACCOUNT_LABEL;
        connection.setCallerDisplayName(caller, TelecomManager.PRESENTATION_ALLOWED);
        connection.setInitializing();
        connection.setInitialized();
        connection.setRinging();
        WatchLinkCallHub.attachIncomingConnection(this, connection);
        return connection;
    }

    @Override
    public void onCreateIncomingConnectionFailed(PhoneAccountHandle connectionManagerPhoneAccount,
                                               ConnectionRequest request) {
        Log.w(TAG, "onCreateIncomingConnectionFailed request=" + request);
        WatchLinkCallHub.onIncomingConnectionFailed(this);
    }

    /** Self-managed incoming connection; watch/HFP answer/reject/hangup drive both Telecom and WeChat. */
    static final class PendingConnection extends Connection {
        private final Context appContext;
        private volatile boolean locallyEnding;

        PendingConnection(Context context) {
            appContext = context.getApplicationContext();
        }

        boolean isLocallyEnding() {
            return locallyEnding;
        }

        @Override public void onShowIncomingCallUi() {
            Log.i(TAG, "CONN onShowIncomingCallUi state=" + getState());
            // Some builds expect the app to drive the ringing state for self-managed calls.
            try { if (getState() == Connection.STATE_INITIALIZING || getState() == Connection.STATE_NEW) setRinging(); }
            catch (RuntimeException error) { Log.w(TAG, "setRinging failed", error); }
        }

        @Override public void onAnswer() {
            Log.i(TAG, "CONN onAnswer (from watch/HFP/system)");
            setActive();
            WatchLinkCallHub.onConnectionAnswered(appContext, this);
        }

        @Override public void onReject() {
            Log.i(TAG, "CONN onReject (from watch/HFP/system)");
            WatchLinkCallHub.onConnectionRejected(appContext, this);
            disconnectQuietly(DisconnectCause.REJECTED);
        }

        @Override public void onDisconnect() {
            Log.i(TAG, "CONN onDisconnect (from watch/HFP/system)");
            if (!locallyEnding) WatchLinkCallHub.onConnectionDisconnected(appContext, this);
            disconnectQuietly(DisconnectCause.LOCAL);
        }

        @Override public void onStateChanged(int state) {
            Log.i(TAG, "CONN onStateChanged=" + state);
        }

        @Override public void onCallAudioStateChanged(CallAudioState state) {
            Log.i(TAG, "CONN onCallAudioStateChanged=" + state);
        }

        @Override public void onHold() {
            Log.i(TAG, "CONN onHold");
        }

        @Override public void onUnhold() {
            Log.i(TAG, "CONN onUnhold");
        }

        @Override public void onAbort() {
            Log.i(TAG, "CONN onAbort state=" + getState());
            endLocally(DisconnectCause.CANCELED);
            WatchLinkCallHub.onConnectionAborted(appContext, this);
        }

        void disconnectQuietly(int cause) {
            if (locallyEnding) return;
            locallyEnding = true;
            Log.i(TAG, "CONN disconnectQuietly cause=" + cause + " state=" + getState());
            setDisconnected(new DisconnectCause(cause));
            destroy();
            WatchLinkCallHub.clear(this);
        }

        /** Called when WeChat's side already ended the call; never echo a hangup back to WeChat. */
        void endLocally(int cause) {
            disconnectQuietly(cause);
        }
    }
}
