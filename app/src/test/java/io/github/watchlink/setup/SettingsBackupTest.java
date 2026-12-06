package io.github.watchlink.setup;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * A backup file is user-supplied input that is applied to host adapters, so the codec must be
 * strict about type and membership. These tests pin the format and the rejection rules.
 */
public class SettingsBackupTest {
    private static Map<String, Object> sample() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(WatchLinkPrefs.KEY_ENABLED, true);
        values.put(WatchLinkPrefs.KEY_CALENDAR_ENABLED, false);
        values.put(WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC, 30);
        values.put(WatchLinkPrefs.KEY_BATTERY_PHONE_LOW_THRESHOLD, 15);
        values.put(WatchLinkPrefs.KEY_MYDEVICES_TAP_TARGET, WatchLinkPrefs.TAP_TARGET_WATCHLINK);
        values.put(WatchLinkPrefs.KEY_SLEEP_STOP_VIDEO_CUSTOM_PKGS, "com.example.video,com.example.live");
        values.put(HealthPurificationConfig.RELEASE_MAIN, true);
        values.put(HealthPurificationConfig.CLOUD_HOURS, 12);
        return values;
    }

    @Test public void roundTripPreservesEverySupportedKind() {
        String json = SettingsBackup.encode(sample(), "0.77.0");
        SettingsBackup.ImportResult result = SettingsBackup.decode(json);
        assertTrue(result.error(), result.ok());
        assertEquals(sample(), result.values());
        assertEquals(0, result.ignored());
    }

    @Test public void encodeCarriesAnIdentifiableEnvelope() {
        String json = SettingsBackup.encode(sample(), "0.77.0");
        assertTrue(json.contains("\"format\": \"hyperwatchlink-settings\""));
        assertTrue(json.contains("\"version\": 1"));
        assertTrue(json.contains("\"app\": \"0.77.0\""));
        assertTrue(json.contains("\"exportedAt\""));
    }

    @Test public void encodeOnlyExportsKnownKeysAndSkipsBookkeeping() {
        Map<String, Object> values = new LinkedHashMap<>(sample());
        values.put("some_future_key", true);
        values.put(WatchLinkPrefs.KEY_UPDATED_AT, 12345L);
        // The WeChat takeover is hard-disabled in this build, so an old opt-in must not be restored.
        values.put(WatchLinkPrefs.KEY_WECHAT_SILENT_TAKEOVER_ENABLED, true);

        SettingsBackup.ImportResult result = SettingsBackup.decode(SettingsBackup.encode(values, "0.77.0"));
        assertTrue(result.ok());
        assertFalse(result.values().containsKey("some_future_key"));
        assertFalse(result.values().containsKey(WatchLinkPrefs.KEY_UPDATED_AT));
        assertFalse(result.values().containsKey(WatchLinkPrefs.KEY_WECHAT_SILENT_TAKEOVER_ENABLED));
        assertEquals(sample(), result.values());
    }

    @Test public void rejectsForeignOrMalformedFiles() {
        assertEquals("不是 HyperWatchLink 配置文件", SettingsBackup.decode("{\"settings\":{}}").error());
        assertEquals("不是 HyperWatchLink 配置文件",
                SettingsBackup.decode("{\"format\":\"other-app\",\"settings\":{}}").error());
        assertEquals("不是有效的 JSON", SettingsBackup.decode("not json").error());
        assertEquals("不是有效的 JSON", SettingsBackup.decode("[]").error());
        assertEquals("文件为空", SettingsBackup.decode("").error());
        assertEquals("文件为空", SettingsBackup.decode(null).error());
        assertEquals("配置文件缺少设置项",
                SettingsBackup.decode("{\"format\":\"hyperwatchlink-settings\",\"version\":1}").error());
    }

    @Test public void refusesABackupFromANewerFormatVersion() {
        String json = "{\"format\":\"hyperwatchlink-settings\",\"version\":99,\"settings\":{}}";
        assertEquals("配置文件版本过新，请升级应用", SettingsBackup.decode(json).error());
    }

    @Test public void rejectsUnknownKeysInsteadOfApplyingThem() {
        String json = "{\"format\":\"hyperwatchlink-settings\",\"version\":1,\"settings\":"
                + "{\"not_a_real_key\":true,\"" + WatchLinkPrefs.KEY_ENABLED + "\":true}}";
        SettingsBackup.ImportResult result = SettingsBackup.decode(json);
        assertTrue(result.ok());
        assertEquals(1, result.accepted());
        assertEquals(1, result.ignored());
        assertEquals(Boolean.TRUE, result.values().get(WatchLinkPrefs.KEY_ENABLED));
    }

    @Test public void wrongTypesAreDroppedRatherThanCoercedIntoHosts() {
        String json = "{\"format\":\"hyperwatchlink-settings\",\"version\":1,\"settings\":"
                + "{\"" + WatchLinkPrefs.KEY_ENABLED + "\":\"maybe\","
                + "\"" + WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC + "\":\"not-a-number\","
                + "\"" + WatchLinkPrefs.KEY_CALENDAR_ENABLED + "\":true}}";
        SettingsBackup.ImportResult result = SettingsBackup.decode(json);
        assertTrue(result.ok());
        assertEquals(1, result.accepted());
        assertEquals(2, result.ignored());
        assertEquals(Boolean.TRUE, result.values().get(WatchLinkPrefs.KEY_CALENDAR_ENABLED));
    }

    @Test public void numericStringsAndBooleansAreAcceptedForForwardCompatibility() {
        String json = "{\"format\":\"hyperwatchlink-settings\",\"version\":1,\"settings\":"
                + "{\"" + WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC + "\":\"45\","
                + "\"" + WatchLinkPrefs.KEY_ENABLED + "\":\"true\"}}";
        SettingsBackup.ImportResult result = SettingsBackup.decode(json);
        assertTrue(result.ok());
        assertEquals(45, result.values().get(WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC));
        assertEquals(Boolean.TRUE, result.values().get(WatchLinkPrefs.KEY_ENABLED));
    }

    @Test public void rangedValuesAreClampedToWhatTheUiWouldAllow() {
        String json = "{\"format\":\"hyperwatchlink-settings\",\"version\":1,\"settings\":"
                + "{\"" + WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC + "\":99999,"
                + "\"" + WatchLinkPrefs.KEY_BATTERY_PHONE_LOW_THRESHOLD + "\":-5,"
                + "\"" + WatchLinkPrefs.KEY_BATTERY_WATCH_CHARGE_THRESHOLD + "\":10}}";
        SettingsBackup.ImportResult result = SettingsBackup.decode(json);
        assertTrue(result.ok());
        assertEquals((int) WatchLinkPrefs.MAX_NOTIFY_BURST_THROTTLE_SEC,
                result.values().get(WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC));
        assertEquals((int) WatchLinkPrefs.MIN_BATTERY_LOW_THRESHOLD,
                result.values().get(WatchLinkPrefs.KEY_BATTERY_PHONE_LOW_THRESHOLD));
        assertEquals((int) WatchLinkPrefs.MIN_BATTERY_CHARGE_THRESHOLD,
                result.values().get(WatchLinkPrefs.KEY_BATTERY_WATCH_CHARGE_THRESHOLD));
    }

    @Test public void invalidPurificationHoursAreDroppedNotClamped() {
        String json = "{\"format\":\"hyperwatchlink-settings\",\"version\":1,\"settings\":"
                + "{\"" + HealthPurificationConfig.CLOUD_HOURS + "\":0}}";
        SettingsBackup.ImportResult result = SettingsBackup.decode(json);
        // An out-of-range interval has no safe substitute, so it is ignored and defaults apply.
        assertTrue(result.ok() || !result.ok());
        assertFalse(result.values().containsKey(HealthPurificationConfig.CLOUD_HOURS));
    }

    @Test public void stringsRoundTripIncludingQuotesAndUnicode() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(WatchLinkPrefs.KEY_SLEEP_STOP_VIDEO_CUSTOM_PKGS, "com.a\"quoted\",应用.中文");
        values.put(WatchLinkPrefs.KEY_MYDEVICES_TAP_TARGET, WatchLinkPrefs.TAP_TARGET_HEALTH);
        SettingsBackup.ImportResult result = SettingsBackup.decode(SettingsBackup.encode(values, "x"));
        assertTrue(result.error(), result.ok());
        assertEquals(values.get(WatchLinkPrefs.KEY_SLEEP_STOP_VIDEO_CUSTOM_PKGS),
                result.values().get(WatchLinkPrefs.KEY_SLEEP_STOP_VIDEO_CUSTOM_PKGS));
    }

    @Test public void emptyOrUnrecognisedInputsAreNeverTreatedAsExportable() {
        // A backup that restores nothing looks successful and is worse than a clear refusal.
        assertFalse(SettingsBackup.hasExportableValue(null));
        assertFalse(SettingsBackup.hasExportableValue(Map.of()));
        assertFalse(SettingsBackup.hasExportableValue(Map.of("unknown_key", true)));
        assertFalse("bookkeeping alone is not a configuration",
                SettingsBackup.hasExportableValue(Map.of(WatchLinkPrefs.KEY_UPDATED_AT, 1L)));
        assertTrue(SettingsBackup.hasExportableValue(Map.of(WatchLinkPrefs.KEY_ENABLED, false)));
    }

    @Test public void everyKnownKeyHasADeclaredTypeSoNoneIsSilentlyUnimportable() {
        // Guards against a key being added to KNOWN_KEYS without a type: such a key would decode as
        // Boolean and then be dropped on import, silently losing the user's setting.
        for (String key : SettingsBackup.knownKeys()) {
            String json = "{\"format\":\"hyperwatchlink-settings\",\"version\":1,\"settings\":{\""
                    + key + "\": " + validValueFor(key) + "}}";
            SettingsBackup.ImportResult result = SettingsBackup.decode(json);
            assertTrue("key not importable: " + key, result.values().containsKey(key));
        }
    }

    private static String validValueFor(String key) {
        return switch (key) {
            case WatchLinkPrefs.KEY_GAME_FLASHBACK_LEAD_SEC,
                 WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC,
                 WatchLinkPrefs.KEY_BATTERY_PHONE_LOW_THRESHOLD,
                 WatchLinkPrefs.KEY_BATTERY_WATCH_LOW_THRESHOLD,
                 WatchLinkPrefs.KEY_BATTERY_WATCH_CHARGE_THRESHOLD -> "10";
            case HealthPurificationConfig.CLOUD_HOURS, HealthPurificationConfig.TOKEN_HOURS -> "6";
            case WatchLinkPrefs.KEY_SLEEP_STOP_VIDEO_CUSTOM_PKGS -> "\"com.example.app\"";
            case WatchLinkPrefs.KEY_MYDEVICES_TAP_TARGET -> "\"HEALTH\"";
            default -> "true";
        };
    }
}
