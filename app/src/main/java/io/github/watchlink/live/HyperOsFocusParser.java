package io.github.watchlink.live;

import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java reader for Xiaomi HyperOS 焦点通知 / 超级岛 payloads.
 *
 * <p>HyperOS has no ColorOS-equivalent card service: an app attaches its live-activity state to an
 * <em>ordinary notification</em> as the string extra {@code miui.focus.param}, plus per-image
 * {@code miui.focus.pic_*} extras. Because it is a plain extra, WatchLink reads it from the Huawei
 * Health notification-listener process with no SystemUI hook, no Xiaomi signature and no extra
 * scope — which is strictly less privileged than the ColorOS UMS path it replaces.</p>
 *
 * <p>Only the officially documented keys are touched. The payload is capped by HyperOS at 3072
 * bytes, so a hostile or malformed value can never hand unbounded work to the watch path.</p>
 *
 * <p>Reference: Xiaomi HyperOS developer docs, 岛通知开发指南 (pId=2131) and 常见 Q&amp;A (pId=2146).</p>
 */
public final class HyperOsFocusParser {
    /** The single documented carrier of the focus payload. */
    public static final String EXTRA_FOCUS_PARAM = "miui.focus.param";
    /** Custom-RemoteViews variant; carries a different (non-JSON) schema and is not a live card. */
    public static final String EXTRA_FOCUS_PARAM_CUSTOM = "miui.focus.param.custom";
    /** Media-player island variant. */
    public static final String EXTRA_FOCUS_PARAM_MEDIA = "miui.focus.param.media";
    /** Xiaomi's own hard cap on the payload, measured on {@link #EXTRA_FOCUS_PARAM}. */
    public static final int MAX_PAYLOAD_BYTES = 3072;

    /** Scene hints taken from the documented {@code business} field, mapped to watch card types. */
    private static final String[][] BUSINESS_HINTS = {
            {"takeout", LiveWindowPayload.EVENT_PICK_UP},
            {"delivery", LiveWindowPayload.EVENT_PICK_UP},
            {"express", LiveWindowPayload.EVENT_PICK_UP},
            {"parcel", LiveWindowPayload.EVENT_PICK_UP},
            {"taxi", LiveWindowPayload.EVENT_QUEUE},
            {"flight", LiveWindowPayload.EVENT_QUEUE},
            {"train", LiveWindowPayload.EVENT_QUEUE},
            {"movie", LiveWindowPayload.EVENT_QUEUE},
            {"queue", LiveWindowPayload.EVENT_QUEUE},
            {"download", LiveWindowPayload.EVENT_QUEUE},
    };

    private HyperOsFocusParser() {}

    /** True when this value looks like a HyperOS focus payload object. */
    public static boolean isFocusPayload(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > MAX_PAYLOAD_BYTES * 4) return false;
        int index = 0;
        while (index < raw.length() && Character.isWhitespace(raw.charAt(index))) index++;
        return index < raw.length() && raw.charAt(index) == '{';
    }

    /** True for package identities that must never produce a watch live card. */
    public static boolean isExcludedPackage(String pkg) {
        if (pkg == null) return true;
        String lower = pkg.trim().toLowerCase(Locale.ROOT);
        return lower.equals(PantanalFluidParser.SOFTWARE_STORE)
                || lower.equals("com.xiaomi.market")
                || lower.equals("com.android.deskclock")
                || lower.equals("com.coloros.alarmclock")
                || lower.equals("com.huawei.health")
                // Never echo our own notification back as a watch card. Taken from BuildConfig so a
                // renamed applicationId cannot silently stop excluding this module.
                || lower.equals(io.github.watchlink.BuildConfig.APPLICATION_ID.toLowerCase(Locale.ROOT));
    }

    /**
     * Converts a {@code miui.focus.param} value into a watch payload, or {@code null} when the
     * payload has no usable title/content. Text is read from the documented {@code param_v2}
     * {@code baseInfo} block, falling back to the legacy top-level {@code title}/{@code content}
     * overrides that older HyperOS builds still emit.
     */
    public static LiveWindowPayload parse(String stableKey, String packageName, String appLabel,
                                          String raw, int notificationFlags) {
        if (!isFocusPayload(raw) || isExcludedPackage(packageName)) return null;
        Map<String, Object> root = SimpleJson.parseObject(raw);
        if (root == null) return null;

        Map<String, Object> v2 = child(root, "param_v2");
        Map<String, Object> base = child(v2, "baseInfo");

        // A cancelled island is an explicit close, not an update.
        if (bool(root, "cancel") || bool(v2, "cancel")) {
            return closeOf(stableKey, packageName, notificationFlags);
        }

        String title = firstNonEmpty(
                string(base, "title"),
                string(root, "title"),
                string(v2, "aodTitle"));
        String content = firstNonEmpty(
                string(base, "content"),
                string(root, "content"),
                string(base, "frontTitle"));
        if (title == null && content == null) return null;

        String business = safe(string(v2, "business"));
        String display = title == null ? appLabelOrSafe(appLabel, content) : title;
        int progress = integer(v2, "progress", -1);
        String eventType = eventTypeFor(business, display, content);

        return new LiveWindowPayload(
                LiveWindowPayload.SOURCE_DAEMON,
                stableKey,
                packageName,
                display,
                content == null ? "" : content,
                display,
                content == null ? "" : content,
                eventType,
                progress,
                LiveWindowPayload.OP_CREATE);
    }

    /** Explicit close card for a focus payload that was removed or marked cancelled. */
    public static LiveWindowPayload closeOf(String stableKey, String packageName, int notificationFlags) {
        return new LiveWindowPayload(LiveWindowPayload.SOURCE_DAEMON, stableKey, packageName,
                "", "", "", "", LiveWindowPayload.EVENT_QUEUE, -1, LiveWindowPayload.OP_CLOSE);
    }

    /**
     * Maps HyperOS's documented {@code business} token to a watch card event type. Unknown tokens
     * fall back to a queue-style card, which is the safe neutral presentation.
     */
    private static String eventTypeFor(String business, String title, String content) {
        String haystack = (business + " " + safe(title) + " " + safe(content)).toLowerCase(Locale.ROOT);
        for (String[] hint : BUSINESS_HINTS) {
            if (haystack.contains(hint[0])) return hint[1];
        }
        return LiveWindowPayload.EVENT_QUEUE;
    }

    private static String appLabelOrSafe(String appLabel, String fallback) {
        return appLabel != null && !appLabel.isBlank() ? appLabel.trim() : safe(fallback);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> child(Map<String, Object> owner, String key) {
        if (owner == null) return null;
        Object value = owner.get(key);
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }

    private static String string(Map<String, Object> owner, String key) {
        if (owner == null) return null;
        Object value = owner.get(key);
        if (value instanceof String text && !text.isBlank()) return text.trim();
        return null;
    }

    private static int integer(Map<String, Object> owner, String key, int fallback) {
        if (owner == null) return fallback;
        Object value = owner.get(key);
        if (value instanceof Number number) return number.intValue();
        return fallback;
    }

    private static boolean bool(Map<String, Object> owner, String key) {
        if (owner == null) return false;
        Object value = owner.get(key);
        if (value instanceof Boolean flag) return flag;
        return value instanceof String text && "true".equalsIgnoreCase(text.trim());
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value.trim();
        }
        return null;
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
