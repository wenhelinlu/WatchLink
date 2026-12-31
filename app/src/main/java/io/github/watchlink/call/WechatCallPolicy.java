package io.github.watchlink.call;

/** Pure classification and caller-name extraction for WeChat call notifications. */
public final class WechatCallPolicy {
    private static final String CALL_CATEGORY = "call";
    private static final String REMINDER_CHANNEL = "reminder_channel_id";
    private static final String VOIP_CHANNEL_PREFIX = "voip_";
    private static final String VOIP_ACTIVITY_PREFIX = "com.tencent.mm.plugin.voip.ui.";
    // Notification.FLAG_ONGOING_EVENT (android.app.Notification).
    private static final int FLAG_ONGOING_EVENT = 0x00000002;
    // Mirror Android AudioAttributes / MediaRecorder.AudioSource constants for pure-JVM testing.
    static final int USAGE_VOICE_COMMUNICATION = 2;
    static final int CONTENT_TYPE_UNKNOWN = 0;
    static final int CONTENT_TYPE_SPEECH = 1;
    static final int AUDIO_SOURCE_VOICE_COMMUNICATION = 7;
    private static final int MAX_CALLER_CHARS = 64;

    private WechatCallPolicy() {}

    /**
     * A reliable incoming-call trigger: WeChat's category=call VoIP notification or any
     * voip_* channel notification. This is what distinguishes an incoming call from an outgoing
     * call's ongoing reminder notification.
     */
    public static boolean isIncomingCallNotification(String packageName, String category,
                                                     String channelId, boolean sameUser) {
        if (!sameUser || !WechatCallWire.WECHAT_PACKAGE.equals(packageName)) return false;
        if (CALL_CATEGORY.equals(category)) return true;
        return channelId != null && channelId.startsWith(VOIP_CHANNEL_PREFIX);
    }

    /**
     * The persistent call notification that WeChat keeps while a voice/video call is live. An
     * outgoing call also posts this kind of reminder notification, so it only counts when the
     * bridge has already seen a matching incoming trigger.
     */
    public static boolean isCallCarrierNotification(String packageName, String channelId, int flags,
                                                    boolean sameUser) {
        return sameUser && WechatCallWire.WECHAT_PACKAGE.equals(packageName)
                && channelId != null && REMINDER_CHANNEL.equals(channelId)
                && (flags & FLAG_ONGOING_EVENT) != 0;
    }

    /** Extract a bounded display name from WeChat's call notification title/text. */
    public static String callerName(String title, String text) {
        String safeTitle = nonGenericName(title);
        if (safeTitle != null) {
            return safeTitle;
        }
        String safeText = sanitize(text);
        if (safeText != null) {
            int at = safeText.indexOf("邀请你");
            if (at > 0) return sanitize(safeText.substring(0, at));
        }
        return null;
    }

    /** Extract a bounded display name with CallStyle person and conversation fallbacks. */
    public static String callerName(String title, String text, String personName, String conversationTitle) {
        String primary = callerName(title, text);
        if (primary != null) return primary;
        String person = nonGenericName(personName);
        if (person != null) return person;
        return nonGenericName(conversationTitle);
    }

    private static String nonGenericName(String value) {
        String safe = sanitize(value);
        if (safe == null || "微信".equals(safe) || "WeChat".equalsIgnoreCase(safe)) {
            return null;
        }
        return safe;
    }

    /** Strips control characters and bounds display text before it reaches Telecom extras. */
    public static String sanitize(String value) {
        if (value == null) return null;
        StringBuilder clean = new StringBuilder(Math.min(value.length(), MAX_CALLER_CHARS));
        for (int i = 0; i < value.length() && clean.length() < MAX_CALLER_CHARS; i++) {
            char c = value.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t') {
                if (clean.length() > 0 && clean.charAt(clean.length() - 1) != ' ') clean.append(' ');
            } else if (c >= 0x20 && c != 0x7f) {
                clean.append(c);
            }
        }
        String result = clean.toString().trim();
        return result.isEmpty() ? null : result;
    }

    /** Matches WeChat's full-screen VoIP call UI activities (e.g. VideoActivity). */
    public static boolean isVoipActivityName(String className) {
        return className != null
                && className.startsWith(VOIP_ACTIVITY_PREFIX)
                && className.endsWith("Activity");
    }

    /** Suppresses lock-screen VoIP UI only when the watch accepted while the phone was locked/asleep. */
    public static boolean shouldSuppressOnWatchAccept(boolean keyguardLocked, boolean interactive) {
        return keyguardLocked || !interactive;
    }

    /** Checks whether an activity transition still falls inside the armed watch-accept window. */
    public static boolean isWithinSuppressWindow(long nowElapsed, long untilElapsed) {
        return untilElapsed > 0L && nowElapsed <= untilElapsed;
    }

    /**
     * Evaluates whether lock-screen VoIP UI suppression is currently active: the watch-accept
     * window must still be open and the phone must still be locked or non-interactive.
     */
    public static boolean isLockSuppressionActive(long nowElapsed, long untilElapsed,
                                                  boolean keyguardLocked, boolean interactive) {
        return isWithinSuppressWindow(nowElapsed, untilElapsed)
                && shouldSuppressOnWatchAccept(keyguardLocked, interactive);
    }

    /** Matches active voice-call playback (excludes ringtones, media, and hangup sonification). */
    public static boolean isActiveVoiceCallPlayback(int usage, int contentType) {
        return usage == USAGE_VOICE_COMMUNICATION
                && (contentType == CONTENT_TYPE_SPEECH || contentType == CONTENT_TYPE_UNKNOWN);
    }

    /** Matches active voice-call microphone recording. */
    public static boolean isActiveVoiceCallRecording(int audioSource) {
        return audioSource == AUDIO_SOURCE_VOICE_COMMUNICATION;
    }

    /** Only tear down a mirrored watch call on phone audio when it is still ringing locally. */
    public static boolean shouldTearDownRingingOnPhoneAudio(boolean hasConnection,
                                                            boolean locallyEnding,
                                                            boolean ringing) {
        return hasConnection && !locallyEnding && ringing;
    }
}
