package io.github.watchlink.setup;

import io.github.watchlink.live.SimpleJson;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java codec for WatchLink's settings backup file.
 *
 * <p>All configuration lives in one LSPosed RemotePreferences group as Boolean / Integer / String
 * values, so a backup is just that map plus a small envelope. Being pure Java means the format is
 * covered by JVM unit tests rather than only exercised on a device.</p>
 *
 * <p>Import is deliberately strict about <b>what</b> it accepts and lenient about <b>what it
 * ignores</b>: only known keys with the expected type are applied, so a backup taken from a newer
 * build (or a hand-edited file) can never inject an unknown preference or crash a host adapter that
 * reads a key with a different type.</p>
 */
public final class SettingsBackup {
    /** Marks the file so a wrong file picked in a file dialog is rejected with a clear message. */
    public static final String FORMAT = "hyperwatchlink-settings";
    public static final int VERSION = 1;
    private static final String FIELD_FORMAT = "format";
    private static final String FIELD_VERSION = "version";
    private static final String FIELD_APP = "app";
    private static final String FIELD_EXPORTED_AT = "exportedAt";
    private static final String FIELD_SETTINGS = "settings";

    /** Result of decoding an import; {@code error} is null on success. */
    public record ImportResult(Map<String, Object> values, int accepted, int ignored, String error) {
        public boolean ok() { return error == null; }

        static ImportResult failed(String error) {
            return new ImportResult(Map.of(), 0, 0, error);
        }
    }

    /** Serializes the known subset of {@code source} into a stable, human-readable JSON document. */
    public static String encode(Map<String, ?> source, String appVersion) {
        Map<String, Object> settings = new LinkedHashMap<>();
        for (String key : knownKeys()) {
            Object value = source.get(key);
            if (value instanceof Boolean || value instanceof Integer || value instanceof String) {
                settings.put(key, value);
            }
        }
        StringBuilder out = new StringBuilder(512);
        out.append('{');
        out.append("\"format\": ");
        SimpleJson.appendQuoted(out, FORMAT);
        out.append(", \"version\": ").append(VERSION);
        out.append(", \"app\": ");
        SimpleJson.appendQuoted(out, appVersion == null ? "" : appVersion);
        out.append(", \"exportedAt\": ").append(System.currentTimeMillis());
        out.append(", \"settings\": {");
        boolean first = true;
        for (Map.Entry<String, Object> entry : settings.entrySet()) {
            if (!first) out.append(", ");
            first = false;
            SimpleJson.appendQuoted(out, entry.getKey());
            out.append(": ");
            Object value = entry.getValue();
            if (value instanceof Boolean flag) out.append(flag);
            else if (value instanceof Integer number) out.append(number);
            else SimpleJson.appendQuoted(out, (String) value);
        }
        out.append("}}");
        return out.toString();
    }

    /**
     * Decodes a backup. Values are returned only for keys this build understands, with the type the
     * key is declared to use; anything else is counted as ignored rather than applied.
     */
    public static ImportResult decode(String raw) {
        if (raw == null || raw.isBlank()) return ImportResult.failed("文件为空");
        if (raw.length() > 256 * 1024) return ImportResult.failed("文件过大");
        Map<String, Object> root;
        try {
            root = SimpleJson.parseObject(raw);
        } catch (RuntimeException malformed) {
            return ImportResult.failed("不是有效的 JSON");
        }
        if (root == null) return ImportResult.failed("不是有效的 JSON");

        Object format = root.get(FIELD_FORMAT);
        if (!FORMAT.equals(format)) return ImportResult.failed("不是 HyperWatchLink 配置文件");
        Object version = root.get(FIELD_VERSION);
        if (!(version instanceof Number number) || number.intValue() > VERSION) {
            return ImportResult.failed("配置文件版本过新，请升级应用");
        }

        Object settingsRaw = root.get(FIELD_SETTINGS);
        if (!(settingsRaw instanceof Map<?, ?> settings)) return ImportResult.failed("配置文件缺少设置项");

        Map<String, Object> accepted = new LinkedHashMap<>();
        int ignored = 0;
        for (Map.Entry<?, ?> entry : settings.entrySet()) {
            if (!(entry.getKey() instanceof String key)) { ignored++; continue; }
            Object coerced = coerce(key, entry.getValue());
            if (coerced == null) { ignored++; continue; }
            accepted.put(key, coerced);
        }
        if (accepted.isEmpty() && ignored > 0) {
            return ImportResult.failed("没有可识别的设置项");
        }
        return new ImportResult(Map.copyOf(accepted), accepted.size(), ignored, null);
    }

    /**
     * Enforces the declared type of a known key. Returns null when the key is unknown or the value
     * cannot be represented. {@code updated_at} is excluded: it is bookkeeping, not configuration.
     */
    private static Object coerce(String key, Object value) {
        if (!knownKeys().contains(key)) return null;
        if (key.equals(WatchLinkPrefs.KEY_UPDATED_AT)) return null;
        Class<?> expected = expectedType(key);
        if (expected == Boolean.class) {
            if (value instanceof Boolean flag) return flag;
            if (value instanceof String text) {
                if ("true".equalsIgnoreCase(text)) return Boolean.TRUE;
                if ("false".equalsIgnoreCase(text)) return Boolean.FALSE;
            }
            return null;
        }
        if (expected == Integer.class) {
            if (value instanceof Integer number) return clamp(key, number);
            if (value instanceof Number number) return clamp(key, number.intValue());
            if (value instanceof String text && text.trim().matches("-?[0-9]{1,9}")) {
                return clamp(key, Integer.parseInt(text.trim()));
            }
            return null;
        }
        return value instanceof String text ? text : null;
    }

    /** Reuses the same clamping the UI enforces, so an import cannot produce out-of-range settings. */
    private static Integer clamp(String key, int value) {
        return switch (key) {
            case WatchLinkPrefs.KEY_GAME_FLASHBACK_LEAD_SEC -> WatchLinkPrefs.clampGameFlashbackLeadSec(value);
            case WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC -> WatchLinkPrefs.clampNotifyBurstThrottleSec(value);
            case WatchLinkPrefs.KEY_BATTERY_PHONE_LOW_THRESHOLD,
                 WatchLinkPrefs.KEY_BATTERY_WATCH_LOW_THRESHOLD -> WatchLinkPrefs.clampBatteryLowThreshold(value);
            case WatchLinkPrefs.KEY_BATTERY_WATCH_CHARGE_THRESHOLD -> WatchLinkPrefs.clampBatteryChargeThreshold(value);
            case HealthPurificationConfig.CLOUD_HOURS, HealthPurificationConfig.TOKEN_HOURS ->
                    HealthPurificationConfig.validHours(value) ? value : null;
            default -> value;
        };
    }

    /** Every key that may be backed up, derived from the same lists the app itself uses. */
    public static Set<String> knownKeys() {
        return KNOWN_KEYS;
    }

    /** True when {@code source} holds at least one key this build would actually export. */
    public static boolean hasExportableValue(Map<String, ?> source) {
        if (source == null) return false;
        for (String key : KNOWN_KEYS) {
            if (key.equals(WatchLinkPrefs.KEY_UPDATED_AT)) continue;
            Object value = source.get(key);
            if (value instanceof Boolean || value instanceof Integer || value instanceof String) return true;
        }
        return false;
    }

    private static final Set<String> KNOWN_KEYS = buildKnownKeys();

    private static Set<String> buildKnownKeys() {
        List<String> keys = new ArrayList<>(List.of(
                WatchLinkPrefs.KEY_ENABLED,
                WatchLinkPrefs.KEY_CALENDAR_ENABLED,
                WatchLinkPrefs.KEY_WIFI_AUTO_SYNC_ENABLED,
                WatchLinkPrefs.KEY_LIVE_WINDOW_ENABLED,
                WatchLinkPrefs.KEY_GAME_FLASHBACK_ENABLED,
                WatchLinkPrefs.KEY_GAME_FLASHBACK_LEAD_SEC,
                WatchLinkPrefs.KEY_TIMER_ENABLED,
                WatchLinkPrefs.KEY_TIMER_LIVE,
                WatchLinkPrefs.KEY_TIMER_RESTART,
                WatchLinkPrefs.KEY_NOTIFY_MUTE_DND_ENABLED,
                WatchLinkPrefs.KEY_NOTIFY_SILENT_PUSH_ENABLED,
                WatchLinkPrefs.KEY_NOTIFY_SILENT_FOCUS_ENABLED,
                WatchLinkPrefs.KEY_NOTIFY_SILENT_GAME_ENABLED,
                WatchLinkPrefs.KEY_NOTIFY_REMOVAL_SYNC_ENABLED,
                WatchLinkPrefs.KEY_NOTIFY_DISCONNECT_STAGE_ENABLED,
                WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_ENABLED,
                WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC,
                WatchLinkPrefs.KEY_BATTERY_PHONE_FULL_WATCH_ENABLED,
                WatchLinkPrefs.KEY_BATTERY_PHONE_LOW_WATCH_ENABLED,
                WatchLinkPrefs.KEY_BATTERY_PHONE_LOW_THRESHOLD,
                WatchLinkPrefs.KEY_BATTERY_WATCH_FULL_PHONE_ENABLED,
                WatchLinkPrefs.KEY_BATTERY_WATCH_LOW_PHONE_ENABLED,
                WatchLinkPrefs.KEY_BATTERY_WATCH_LOW_THRESHOLD,
                WatchLinkPrefs.KEY_BATTERY_WATCH_CHARGE_THRESHOLD,
                WatchLinkPrefs.KEY_SLEEP_AUTO_DND_ENABLED,
                WatchLinkPrefs.KEY_WAKE_EXIT_DND_ENABLED,
                WatchLinkPrefs.KEY_SLEEP_PAUSE_MEDIA_ENABLED,
                WatchLinkPrefs.KEY_SLEEP_STOP_VIDEO_ENABLED,
                WatchLinkPrefs.KEY_SLEEP_STOP_VIDEO_CUSTOM_PKGS,
                WatchLinkPrefs.KEY_MYDEVICES_CARD_ENABLED,
                WatchLinkPrefs.KEY_MYDEVICES_TAP_TARGET,
                WatchLinkPrefs.KEY_RAW_COMMAND_DEBUG));
        keys.addAll(HealthPurificationConfig.SWITCH_KEYS);
        keys.addAll(List.of(HealthPurificationConfig.CLOUD_HOURS, HealthPurificationConfig.TOKEN_HOURS));
        // wechat_silent_takeover_enabled is intentionally omitted: the feature is hard-disabled in
        // this build, so restoring an old opt-in would be misleading.
        return Set.copyOf(keys);
    }

    /** Declared type per key, used to reject mismatched values instead of crashing a host. */
    private static Class<?> expectedType(String key) {
        return switch (key) {
            case WatchLinkPrefs.KEY_GAME_FLASHBACK_LEAD_SEC,
                 WatchLinkPrefs.KEY_NOTIFY_BURST_THROTTLE_SEC,
                 WatchLinkPrefs.KEY_BATTERY_PHONE_LOW_THRESHOLD,
                 WatchLinkPrefs.KEY_BATTERY_WATCH_LOW_THRESHOLD,
                 WatchLinkPrefs.KEY_BATTERY_WATCH_CHARGE_THRESHOLD,
                 HealthPurificationConfig.CLOUD_HOURS,
                 HealthPurificationConfig.TOKEN_HOURS -> Integer.class;
            case WatchLinkPrefs.KEY_SLEEP_STOP_VIDEO_CUSTOM_PKGS,
                 WatchLinkPrefs.KEY_MYDEVICES_TAP_TARGET -> String.class;
            default -> Boolean.class;
        };
    }

    private SettingsBackup() {}
}
