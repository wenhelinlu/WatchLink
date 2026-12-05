package io.github.watchlink.alarm.probe;

/**
 * Scoped host package identities and process names for live alarm and calendar reminders.
 *
 * <p>{@link #packageName} is resolved once at class-init from {@link RomFamily#current()}, so every
 * existing {@code profile.packageName} call site automatically follows the ROM the module is
 * running on. Huawei Health is the only target that is identical across ROMs; the rest are the
 * vendor skins of the same conceptual host.</p>
 *
 * <p>Hosts that have no equivalent on a given ROM report {@link #supported()} false and resolve to
 * a placeholder package that is never installed. Scope grants therefore never contain them, and
 * their adapters fail closed instead of resolving another app's symbols.</p>
 */
public enum TargetProfile {
    /** System clock / alarm app. ColorOS {@code com.coloros.alarmclock}, HyperOS {@code com.android.deskclock}. */
    CLOCK("com.coloros.alarmclock", "com.android.deskclock"),
    /** System calendar. ColorOS {@code com.coloros.calendar}, HyperOS {@code com.android.calendar}. */
    CALENDAR("com.coloros.calendar", "com.android.calendar"),
    /** Huawei Health. Identical on every ROM; this is the watch transport, not a vendor host. */
    HEALTH("com.huawei.health", "com.huawei.health"),
    /** Wi-Fi credential source. ColorOS {@code com.oplus.wirelesssettings}, HyperOS {@code com.android.settings}. */
    WIRELESS_SETTINGS("com.oplus.wirelesssettings", "com.android.settings"),
    /**
     * ColorOS Pantanal fluid-cloud card service. HyperOS renders the equivalent (超级岛 / 焦点通知)
     * inside SystemUI from notification extras, which WatchLink already reads through the Huawei
     * Health notification listener, so no separate scope exists or is required there.
     */
    UMS("com.oplus.pantanal.ums", null),
    /**
     * ColorOS device space. HyperOS 融合设备中心 lives in {@code com.milink.service} but exposes no
     * third-party card contract, so the feature is unavailable rather than half-implemented.
     */
    MY_DEVICES("com.heytap.mydevices", null);

    public final String packageName;
    /** Every package this capability may live at, regardless of the detected ROM. */
    private final java.util.List<String> allPackages;
    /** True when this host exists on the current ROM and its adapter may be installed. */
    private final boolean supported;

    TargetProfile(String colorOsPackage, String hyperOsPackage) {
        RomFamily rom = RomFamily.current();
        String resolved;
        if (rom == RomFamily.HYPEROS) {
            resolved = hyperOsPackage;
        } else if (rom == RomFamily.COLOROS) {
            resolved = colorOsPackage;
        } else {
            // Unknown ROM: keep the ColorOS binding so existing behaviour and diagnostics are
            // unchanged, but mark the host unsupported so no adapter is armed blindly.
            resolved = colorOsPackage;
        }
        this.supported = resolved != null;
        this.packageName = resolved != null ? resolved : "io.github.watchlink.absent." + name().toLowerCase(java.util.Locale.ROOT);
        java.util.List<String> known = new java.util.ArrayList<>(2);
        if (colorOsPackage != null) known.add(colorOsPackage);
        if (hyperOsPackage != null && !hyperOsPackage.equals(colorOsPackage)) known.add(hyperOsPackage);
        this.allPackages = java.util.List.copyOf(known);
    }

    /** False when the current ROM has no equivalent host for this capability. */
    public boolean supported() {
        return supported;
    }

    /**
     * Authenticates an injected host by package membership and installed UID.
     *
     * <p>Membership is checked against every known package for this capability rather than only
     * the ROM-resolved one: the security property that matters is "this is a real host package
     * and its UID matches what is installed", not which vendor skin the detector guessed.</p>
     */
    public boolean matchesIdentity(String pkg, int uid, int installedUid) {
        return pkg != null && allPackages.contains(pkg) && uid >= 0 && uid == installedUid;
    }

    /** True when {@code pkg} is any package this capability can live at. */
    public boolean ownsPackage(String pkg) {
        return pkg != null && allPackages.contains(pkg);
    }

    /** Every package this capability may live at, in declaration order. */
    public java.util.List<String> allPackages() {
        return allPackages;
    }

    /**
     * Resolves the owning profile for an injected package.
     *
     * <p>Matches <em>any</em> known package for the capability, not only the ROM-resolved one.
     * This matters because a host process can fail to resolve the vendor property it needs (for
     * example when hidden-API reflection behaves differently inside that process), in which case
     * the resolved package would be the other ROM's and the host would silently never install.
     * Callers that need the ROM-correct identity still compare {@link #packageName}.</p>
     */
    public static TargetProfile fromPackage(String packageName) {
        if (packageName == null) return null;
        for (TargetProfile profile : values()) {
            if (profile.allPackages.contains(packageName)) return profile;
        }
        return null;
    }

    /** The package this process actually belongs to, for hosts that may be the other ROM's build. */
    public static String actualPackageFor(TargetProfile profile, String processName) {
        if (profile == null || processName == null) return null;
        int colon = processName.indexOf(':');
        String base = colon > 0 ? processName.substring(0, colon) : processName;
        return profile.allPackages.contains(base) ? base : profile.packageName;
    }

    public boolean isAlertSource() {
        return this == CLOCK || this == CALENDAR;
    }

    /**
     * Clock, Calendar, WirelessSettings, and UMS run in main processes; Health handles reminders in
     * :PhoneService. Matched against every known package so a host process whose ROM detection
     * failed still identifies its own process — otherwise the gate rejects it silently.
     */
    public boolean isReminderProcess(String processName) {
        if (processName == null) return false;
        if (this == HEALTH) return ownsProcess(processName, ":PhoneService");
        return allPackages.contains(processName);
    }

    /** Huawei Health hosts NotificationPushListener in :DaemonService for Channel A promoted live notifications. */
    public boolean isHealthDaemonProcess(String processName) {
        return this == HEALTH && ownsProcess(processName, ":DaemonService");
    }

    /** ColorOS MyDevices renders DeviceCardHomeActivity and HomeCardView inside :cards. */
    public boolean isMyDevicesCardsProcess(String processName) {
        return this == MY_DEVICES && ownsProcess(processName, ":cards");
    }

    private boolean ownsProcess(String processName, String suffix) {
        if (processName == null) return false;
        for (String pkg : allPackages) {
            if ((pkg + suffix).equals(processName)) return true;
        }
        return false;
    }
}
