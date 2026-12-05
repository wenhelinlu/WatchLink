package io.github.watchlink.alarm.probe;

import android.os.Build;

/**
 * The Android vendor skin WatchLink is running on. WatchLink historically targeted ColorOS
 * (OnePlus / OPPO / realme); Xiaomi HyperOS needs a completely different host ABI for the same
 * features, so every host binding is resolved through this enum instead of a hardcoded package.
 *
 * <p>Detection runs in whatever process the module is loaded into (owner UI or a hooked host), so
 * it may only use values that are readable everywhere: {@link Build} fields and system properties.
 * No Context, no PackageManager, no reflection into other apps.</p>
 */
public final class RomFamily {
    /** No Android OEM skin WatchLink has adapters for. Host features degrade to disabled. */
    public static final RomFamily UNKNOWN = new RomFamily("UNKNOWN", 0);
    /** OnePlus / OPPO / realme. Verified on ColorOS 17. */
    public static final RomFamily COLOROS = new RomFamily("COLOROS", 1);
    /** Xiaomi / Redmi / POCO. Verified on HyperOS 4 (Android 17). */
    public static final RomFamily HYPEROS = new RomFamily("HYPEROS", 2);

    public final String label;
    private final int rank;

    private RomFamily(String label, int rank) {
        this.label = label;
        this.rank = rank;
    }

    public boolean isColorOs() { return this == COLOROS; }

    public boolean isHyperOs() { return this == HYPEROS; }

    /**
     * Resolves once per process. HyperOS exposes {@code ro.mi.os.version.code} (HyperOS 1+); MIUI
     * exposes {@code ro.miui.ui.version.name}. ColorOS exposes {@code ro.build.version.oplusrom}
     * (and the legacy {@code ro.build.version.opporom}). Build fields are checked last so a device
     * that hides every property still resolves correctly.
     */
    public static RomFamily current() {
        RomFamily cached = resolved;
        if (cached != null) return cached;
        RomFamily detected = detect();
        resolved = detected;
        return detected;
    }

    private static volatile RomFamily resolved;

    /** Test seam: forces a detection result without touching the real device. */
    static RomFamily pureDetect(String miOsVersionCode, String miuiVersion, String oplusRom,
                                String oppoRom, String fingerprint, String manufacturer) {
        if (notEmpty(miOsVersionCode) || notEmpty(miuiVersion)) return HYPEROS;
        if (notEmpty(oplusRom) || notEmpty(oppoRom)) return COLOROS;
        if (containsIgnoreCase(fingerprint, "hyperos") || containsIgnoreCase(fingerprint, "miui")) return HYPEROS;
        if (containsIgnoreCase(fingerprint, "coloros") || containsIgnoreCase(fingerprint, "oplus")
                || containsIgnoreCase(fingerprint, "oneplus")) return COLOROS;
        if (containsIgnoreCase(manufacturer, "xiaomi") || containsIgnoreCase(manufacturer, "redmi")
                || containsIgnoreCase(manufacturer, "poco")) return HYPEROS;
        if (containsIgnoreCase(manufacturer, "oneplus") || containsIgnoreCase(manufacturer, "oppo")
                || containsIgnoreCase(manufacturer, "realme")) return COLOROS;
        return UNKNOWN;
    }

    private static RomFamily detect() {
        return pureDetect(systemProperty("ro.mi.os.version.code"),
                systemProperty("ro.miui.ui.version.name"),
                systemProperty("ro.build.version.oplusrom"),
                systemProperty("ro.build.version.opporom"),
                Build.FINGERPRINT, Build.MANUFACTURER);
    }

    private static String systemProperty(String key) {
        try {
            // android.os.SystemProperties is hidden but present on every shipped Android.
            Class<?> type = Class.forName("android.os.SystemProperties");
            Object value = type.getMethod("get", String.class).invoke(null, key);
            return value instanceof String text ? text : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private static boolean notEmpty(String value) {
        return value != null && !value.isEmpty() && !"unknown".equalsIgnoreCase(value);
    }

    private static boolean containsIgnoreCase(String value, String needle) {
        return value != null && value.toLowerCase(java.util.Locale.ROOT).contains(needle);
    }

    @Override public String toString() { return label; }

    /** Diagnostics only: reports every input the detector considered. */
    public static String describeForDiagnostics() {
        return current().label
                + " fingerprint=" + Build.FINGERPRINT
                + " manufacturer=" + Build.MANUFACTURER
                + " miOsCode=" + systemProperty("ro.mi.os.version.code")
                + " miui=" + systemProperty("ro.miui.ui.version.name")
                + " oplusRom=" + systemProperty("ro.build.version.oplusrom");
    }
}
