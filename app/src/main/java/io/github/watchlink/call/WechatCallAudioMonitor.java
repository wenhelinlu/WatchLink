package io.github.watchlink.call;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.AudioRecordingConfiguration;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.RequiresApi;
import java.util.List;
import java.util.function.Consumer;

/**
 * Monitors active voice-call audio playback/recording via public {@link AudioManager} APIs so
 * a ringing self-managed watch call can be torn down immediately when the user answers WeChat on
 * the phone. Fail-open: any unavailable API simply disables phone-answer detection.
 */
@RequiresApi(34)
final class WechatCallAudioMonitor {
    private final Context appContext;
    private final AudioManager audioManager;
    private final Handler mainHandler;
    private AudioManager.AudioPlaybackCallback playbackCallback;
    private AudioManager.AudioRecordingCallback recordingCallback;

    WechatCallAudioMonitor(Context context) {
        Context app = context.getApplicationContext();
        this.appContext = app != null ? app : context;
        this.audioManager = this.appContext.getSystemService(AudioManager.class);
        this.mainHandler = new Handler(Looper.getMainLooper());
    }

    static boolean isVoiceCallAudioActive(Context context) {
        if (context == null) return false;
        try {
            AudioManager am = context.getSystemService(AudioManager.class);
            if (am == null) return false;
            if (hasActiveVoiceCallPlayback(am.getActivePlaybackConfigurations())) return true;
            if (hasActiveVoiceCallRecording(am.getActiveRecordingConfigurations())) return true;
        } catch (RuntimeException | LinkageError ignored) {
            // Fail-open when audio queries are unavailable.
        }
        return false;
    }

    private static boolean hasActiveVoiceCallPlayback(List<AudioPlaybackConfiguration> configs) {
        if (configs == null) return false;
        for (AudioPlaybackConfiguration cfg : configs) {
            if (cfg == null) continue;
            AudioAttributes attrs = cfg.getAudioAttributes();
            if (attrs != null && WechatCallPolicy.isActiveVoiceCallPlayback(
                    attrs.getUsage(), attrs.getContentType())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasActiveVoiceCallRecording(List<AudioRecordingConfiguration> configs) {
        if (configs == null) return false;
        for (AudioRecordingConfiguration cfg : configs) {
            if (cfg != null && WechatCallPolicy.isActiveVoiceCallRecording(
                    cfg.getClientAudioSource())) {
                return true;
            }
        }
        return false;
    }

    void start(Consumer<String> onVoiceCallAudioActive) {
        if (audioManager == null || onVoiceCallAudioActive == null) return;
        stop();
        try {
            AudioManager.AudioPlaybackCallback pCb = new AudioManager.AudioPlaybackCallback() {
                @Override
                public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                    if (hasActiveVoiceCallPlayback(configs)) {
                        onVoiceCallAudioActive.accept("playback");
                    }
                }
            };
            AudioManager.AudioRecordingCallback rCb = new AudioManager.AudioRecordingCallback() {
                @Override
                public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
                    if (hasActiveVoiceCallRecording(configs)) {
                        onVoiceCallAudioActive.accept("recording");
                    }
                }
            };
            audioManager.registerAudioPlaybackCallback(pCb, mainHandler);
            playbackCallback = pCb;
            audioManager.registerAudioRecordingCallback(rCb, mainHandler);
            recordingCallback = rCb;
            if (isVoiceCallAudioActive(appContext)) {
                onVoiceCallAudioActive.accept("snapshot");
            }
        } catch (RuntimeException | LinkageError ignored) {
            stop();
        }
    }

    void stop() {
        if (audioManager == null) return;
        AudioManager.AudioPlaybackCallback pCb = playbackCallback;
        playbackCallback = null;
        if (pCb != null) {
            try { audioManager.unregisterAudioPlaybackCallback(pCb); }
            catch (RuntimeException ignored) {}
        }
        AudioManager.AudioRecordingCallback rCb = recordingCallback;
        recordingCallback = null;
        if (rCb != null) {
            try { audioManager.unregisterAudioRecordingCallback(rCb); }
            catch (RuntimeException ignored) {}
        }
    }
}
