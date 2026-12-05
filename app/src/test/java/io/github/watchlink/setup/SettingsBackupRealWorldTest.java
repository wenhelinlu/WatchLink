package io.github.watchlink.setup;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * End-to-end check of the backup file on a realistic, fully populated configuration: the exact
 * shape a user would export after configuring every feature. Guards the case that matters most —
 * restoring a backup taken before switching applicationId, where a single dropped key would leave
 * a feature silently defaulted.
 */
public class SettingsBackupRealWorldTest {
    private static Map<String, Object> fullyConfigured() {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put(WatchLinkPrefs.KEY_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_CALENDAR_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_TIMER_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_TIMER_LIVE, true);
        v.put(WatchLinkPrefs.KEY_TIMER_RESTART, false);
        v.put(WatchLinkPrefs.KEY_LIVE_WINDOW_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_GAME_FLASHBACK_ENABLED, false);
        v.put(WatchLinkPrefs.KEY_GAME_FLASHBACK_LEAD_SEC, 8);
        v.put(WatchLinkPrefs.KEY_NOTIFY_MUTE_DND_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_NOTIFY_SILENT_PUSH_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_NOTIFY_SILENT_FOCUS_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_NOTIFY_SILENT_GAME_ENABLED, false);
        v.put(WatchLinkPrefs.KEY_NOTIFY_REMOVAL_SYNC_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_NOTIFY_DISCONNECT_STAGE_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC, 15);
        v.put(WatchLinkPrefs.KEY_BATTERY_PHONE_FULL_WATCH_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_BATTERY_PHONE_LOW_WATCH_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_BATTERY_PHONE_LOW_THRESHOLD, 25);
        v.put(WatchLinkPrefs.KEY_BATTERY_WATCH_FULL_PHONE_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_BATTERY_WATCH_LOW_PHONE_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_BATTERY_WATCH_LOW_THRESHOLD, 15);
        v.put(WatchLinkPrefs.KEY_BATTERY_WATCH_CHARGE_THRESHOLD, 90);
        v.put(WatchLinkPrefs.KEY_SLEEP_AUTO_DND_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_WAKE_EXIT_DND_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_SLEEP_PAUSE_MEDIA_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_SLEEP_STOP_VIDEO_ENABLED, false);
        v.put(WatchLinkPrefs.KEY_SLEEP_STOP_VIDEO_CUSTOM_PKGS, "com.ss.android.ugc.aweme");
        v.put(WatchLinkPrefs.KEY_WIFI_AUTO_SYNC_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_MYDEVICES_CARD_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_MYDEVICES_TAP_TARGET, WatchLinkPrefs.TAP_TARGET_HEALTH);
        v.put(WatchLinkPrefs.KEY_RAW_COMMAND_DEBUG, false);
        v.put(HealthPurificationConfig.RELEASE_MAIN, true);
        v.put(HealthPurificationConfig.DISABLE_MONITORS, true);
        v.put(HealthPurificationConfig.DISABLE_TELEMETRY, false);
        v.put(HealthPurificationConfig.THROTTLE_PERIODIC, true);
        v.put(HealthPurificationConfig.TRIM_STARTUP_SDKS, false);
        v.put(HealthPurificationConfig.RELEASE_ON_TASK_REMOVED, true);
        v.put(HealthPurificationConfig.CLOUD_HOURS, 12);
        v.put(HealthPurificationConfig.TOKEN_HOURS, 3);
        return v;
    }

    @Test public void aFullyConfiguredProfileSurvivesExportAndImportUnchanged() {
        Map<String, Object> original = fullyConfigured();
        SettingsBackup.ImportResult result =
                SettingsBackup.decode(SettingsBackup.encode(original, "0.77.0"));
        assertTrue(result.error(), result.ok());
        assertEquals("every configured key must be restored", original, result.values());
        assertEquals(0, result.ignored());
    }

    @Test public void noKnownKeyIsLostByTheCodec() {
        // Every key the app can write must be exportable; otherwise a restore silently resets it.
        Map<String, Object> all = fullyConfigured();
        for (String key : SettingsBackup.knownKeys()) {
            assertTrue("missing from realistic profile: " + key, all.containsKey(key));
        }
        // The profile holds exactly the backable keys plus the deliberately excluded one.
        assertFalse(SettingsBackup.knownKeys().contains(WatchLinkPrefs.KEY_WECHAT_SILENT_TAKEOVER_ENABLED));
    }

    @Test public void anOlderBackupRestoresWithoutInventingNewKeys() {
        // A file written by an earlier build that only knew a few keys.
        String old = "{\"format\":\"hyperwatchlink-settings\",\"version\":1,\"settings\":"
                + "{\"daily_reminder_enabled\":true,\"notify_burst_throttle_sec\":20}}";
        SettingsBackup.ImportResult result = SettingsBackup.decode(old);
        assertTrue(result.ok());
        assertEquals(2, result.accepted());
        assertEquals(Boolean.TRUE, result.values().get(WatchLinkPrefs.KEY_ENABLED));
        assertEquals(20, result.values().get(WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC));
        // Keys absent from the file must not appear in the applied set at all, so the current
        // values stay untouched instead of being reset to a default.
        assertFalse(result.values().containsKey(WatchLinkPrefs.KEY_CALENDAR_ENABLED));
    }

    @Test public void reservedAndDisabledKeysNeverTravel() {
        Map<String, Object> v = new LinkedHashMap<>(fullyConfigured());
        v.put(WatchLinkPrefs.KEY_WECHAT_SILENT_TAKEOVER_ENABLED, true);
        v.put(WatchLinkPrefs.KEY_UPDATED_AT, 1700000000000L);
        SettingsBackup.ImportResult r = SettingsBackup.decode(SettingsBackup.encode(v, "x"));
        assertTrue(r.ok());
        assertFalse(r.values().containsKey(WatchLinkPrefs.KEY_WECHAT_SILENT_TAKEOVER_ENABLED));
        assertFalse(r.values().containsKey(WatchLinkPrefs.KEY_UPDATED_AT));
    }
}
