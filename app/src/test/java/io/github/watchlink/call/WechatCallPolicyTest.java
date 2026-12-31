package io.github.watchlink.call;

import org.junit.Test;
import static org.junit.Assert.*;

public final class WechatCallPolicyTest {
    @Test public void incomingTriggerIsSeparateFromPersistentCarrierAndOutgoingCalls() {
        assertTrue(WechatCallPolicy.isIncomingCallNotification(
                "com.tencent.mm", "call", null, true));
        assertTrue(WechatCallPolicy.isIncomingCallNotification("com.tencent.mm", null,
                "voip_norify_channel_silent1774327337056", true));
        assertFalse(WechatCallPolicy.isIncomingCallNotification("com.tencent.mm", null,
                "reminder_channel_id", true));
        assertFalse(WechatCallPolicy.isIncomingCallNotification("com.tencent.mm", "msg",
                "message_channel_id", true));
        assertFalse(WechatCallPolicy.isIncomingCallNotification("com.other.app", "call", null, true));
        assertFalse(WechatCallPolicy.isIncomingCallNotification("com.tencent.mm", "call", null, false));

        assertTrue(WechatCallPolicy.isCallCarrierNotification(
                "com.tencent.mm", "reminder_channel_id", 0x2 | 0x40, true));
        assertFalse(WechatCallPolicy.isCallCarrierNotification(
                "com.tencent.mm", "reminder_channel_id", 0, true));
        assertFalse(WechatCallPolicy.isCallCarrierNotification(
                "com.other.app", "reminder_channel_id", 0x2, true));
        assertFalse(WechatCallPolicy.isCallCarrierNotification(
                "com.tencent.mm", "message_channel_id", 0x2, true));
    }

    @Test public void callerNameIsExtractedFromCallNotificationTitleOrInvitationText() {
        // While ringing, the persistent reminder notification carries the nickname as title.
        assertEquals("测试联系人", WechatCallPolicy.callerName("测试联系人", "语音通话中"));
        // The brief category=call notification has title "微信" and an invitation sentence.
        assertEquals("测试联系人", WechatCallPolicy.callerName("微信", "测试联系人邀请你语音通话"));
        assertEquals("测试联系人", WechatCallPolicy.callerName("微信", "测试联系人邀请你视频通话"));
        assertEquals("测试群", WechatCallPolicy.callerName("微信", "测试群邀请你语音通话"));
        assertNull(WechatCallPolicy.callerName("微信", "语音通话中"));
        assertNull(WechatCallPolicy.callerName("WeChat", null));
        assertNull(WechatCallPolicy.callerName(null, null));
    }

    @Test public void callerNameIsBoundedAndControlCharactersAreStripped() {
        assertEquals("a b", WechatCallPolicy.callerName(" a\nb\u0000 ", "ignored"));
        String longName = "x".repeat(200);
        String safe = WechatCallPolicy.callerName(longName, null);
        assertNotNull(safe);
        assertEquals(64, safe.length());
        assertNull(WechatCallPolicy.callerName(" \n\t ", null));
    }

    @Test public void callerNameFallsBackToCallStylePersonAndConversationTitle() {
        assertEquals("张三", WechatCallPolicy.callerName("微信", "语音通话中", "张三", "群聊"));
        assertEquals("张三", WechatCallPolicy.callerName(null, null, "张三", "忽略"));
        assertEquals("群聊名称", WechatCallPolicy.callerName("微信", "语音通话中", "WeChat", "群聊名称"));
        assertEquals("李四", WechatCallPolicy.callerName("李四", "语音通话中", "张三", "群聊名称"));
        assertNull(WechatCallPolicy.callerName("微信", "语音通话中", "微信", "WeChat"));
    }

    @Test public void lockGuardMatchesOnlyWechatVoipActivitiesAndLockedAcceptWindows() {
        assertTrue(WechatCallPolicy.isVoipActivityName("com.tencent.mm.plugin.voip.ui.VideoActivity"));
        assertFalse(WechatCallPolicy.isVoipActivityName("com.tencent.mm.ui.LauncherUI"));
        assertFalse(WechatCallPolicy.isVoipActivityName("com.tencent.mm.plugin.voip.ui.Helper"));
        assertFalse(WechatCallPolicy.isVoipActivityName(null));

        assertTrue(WechatCallPolicy.shouldSuppressOnWatchAccept(true, true));
        assertTrue(WechatCallPolicy.shouldSuppressOnWatchAccept(true, false));
        assertTrue(WechatCallPolicy.shouldSuppressOnWatchAccept(false, false));
        assertFalse(WechatCallPolicy.shouldSuppressOnWatchAccept(false, true));

        assertTrue(WechatCallPolicy.isWithinSuppressWindow(100L, 100L));
        assertTrue(WechatCallPolicy.isWithinSuppressWindow(99L, 100L));
        assertFalse(WechatCallPolicy.isWithinSuppressWindow(101L, 100L));
        assertFalse(WechatCallPolicy.isWithinSuppressWindow(100L, 0L));

        assertTrue(WechatCallPolicy.isLockSuppressionActive(100L, 200L, true, true));
        assertTrue(WechatCallPolicy.isLockSuppressionActive(100L, 200L, true, false));
        // Screen off without keyguard lock must stay active during the armed window.
        assertTrue(WechatCallPolicy.isLockSuppressionActive(100L, 200L, false, false));
        // Unlocking (unlocked + interactive) immediately disables suppression.
        assertFalse(WechatCallPolicy.isLockSuppressionActive(100L, 200L, false, true));
        assertFalse(WechatCallPolicy.isLockSuppressionActive(201L, 200L, true, false));
        assertFalse(WechatCallPolicy.isLockSuppressionActive(100L, 0L, true, false));
    }

    @Test public void phoneAnswerAudioDetectionMatchesOnlyActiveVoiceCommunication() {
        assertTrue(WechatCallPolicy.isActiveVoiceCallPlayback(
                WechatCallPolicy.USAGE_VOICE_COMMUNICATION, WechatCallPolicy.CONTENT_TYPE_SPEECH));
        assertTrue(WechatCallPolicy.isActiveVoiceCallPlayback(
                WechatCallPolicy.USAGE_VOICE_COMMUNICATION, WechatCallPolicy.CONTENT_TYPE_UNKNOWN));
        // Ringtone (usage=6), media (usage=1), and hangup sonification (contentType=4) must not trigger.
        assertFalse(WechatCallPolicy.isActiveVoiceCallPlayback(6, 4));
        assertFalse(WechatCallPolicy.isActiveVoiceCallPlayback(1, 2));
        assertFalse(WechatCallPolicy.isActiveVoiceCallPlayback(
                WechatCallPolicy.USAGE_VOICE_COMMUNICATION, 4));

        assertTrue(WechatCallPolicy.isActiveVoiceCallRecording(
                WechatCallPolicy.AUDIO_SOURCE_VOICE_COMMUNICATION));
        assertFalse(WechatCallPolicy.isActiveVoiceCallRecording(1)); // MIC
        assertFalse(WechatCallPolicy.isActiveVoiceCallRecording(6)); // VOICE_RECOGNITION
        assertFalse(WechatCallPolicy.isActiveVoiceCallRecording(8)); // REMOTE_SUBMIX
        assertFalse(WechatCallPolicy.isActiveVoiceCallRecording(-1));
    }

    @Test public void phoneAudioTearDownAppliesOnlyToLiveRingingConnection() {
        assertTrue(WechatCallPolicy.shouldTearDownRingingOnPhoneAudio(true, false, true));
        assertFalse(WechatCallPolicy.shouldTearDownRingingOnPhoneAudio(false, false, true));
        assertFalse(WechatCallPolicy.shouldTearDownRingingOnPhoneAudio(true, true, true));
        assertFalse(WechatCallPolicy.shouldTearDownRingingOnPhoneAudio(true, false, false));
    }
}
