package io.github.watchlink.alarm.probe;

import org.junit.Test;
import static org.junit.Assert.*;

public class TargetProfileTest {
    @Test public void authenticatesExactScopedPackageAndCurrentInstalledUid() {
        for (TargetProfile profile : TargetProfile.values()) {
            assertTrue(profile.matchesIdentity(profile.packageName, 42, 42));
            assertTrue(profile.matchesIdentity(profile.packageName, 51, 51));
            assertFalse(profile.matchesIdentity(profile.packageName, 51, 42));
            assertFalse(profile.matchesIdentity(profile.packageName, 42, 51));
            assertFalse(profile.matchesIdentity(profile.packageName, -1, -1));
            assertFalse(profile.matchesIdentity("other.app", 42, 42));
            assertFalse(profile.matchesIdentity(profile.packageName + ".clone", 42, 42));
            assertFalse(profile.matchesIdentity(null, 42, 42));
        }
    }

    @Test public void unknownSenderHasNoTargetProfile() {
        assertNull(TargetProfile.fromPackage(null));
        assertNull(TargetProfile.fromPackage("com.android.systemui"));
        assertNull(TargetProfile.fromPackage("com.huawei.health.evil"));
    }

    /**
     * A host process can fail to read the vendor property that ROM detection needs, so the
     * injected package may be the other skin's build. Resolution and authentication must therefore
     * accept every known package for a capability — otherwise the host installs nothing and the
     * module looks dead with no diagnostics.
     */
    @Test public void everyKnownRomPackageResolvesToItsCapability() {
        assertEquals(TargetProfile.CLOCK, TargetProfile.fromPackage("com.coloros.alarmclock"));
        assertEquals(TargetProfile.CLOCK, TargetProfile.fromPackage("com.android.deskclock"));
        assertEquals(TargetProfile.CALENDAR, TargetProfile.fromPackage("com.coloros.calendar"));
        assertEquals(TargetProfile.CALENDAR, TargetProfile.fromPackage("com.android.calendar"));
        assertEquals(TargetProfile.WIRELESS_SETTINGS, TargetProfile.fromPackage("com.oplus.wirelesssettings"));
        assertEquals(TargetProfile.WIRELESS_SETTINGS, TargetProfile.fromPackage("com.android.settings"));
        assertEquals(TargetProfile.HEALTH, TargetProfile.fromPackage("com.huawei.health"));
    }

    @Test public void ownsPackageCoversBothBuildsButNotForeignPackages() {
        assertTrue(TargetProfile.CLOCK.ownsPackage("com.coloros.alarmclock"));
        assertTrue(TargetProfile.CLOCK.ownsPackage("com.android.deskclock"));
        assertFalse(TargetProfile.CLOCK.ownsPackage("com.android.calendar"));
        assertFalse(TargetProfile.CLOCK.ownsPackage("com.android.deskclock.clone"));
        assertFalse(TargetProfile.CLOCK.ownsPackage(null));
        // The ROM-resolved package must always be part of the accepted set.
        for (TargetProfile profile : TargetProfile.values()) {
            assertTrue(profile.name(), profile.ownsPackage(profile.packageName));
            assertFalse(profile.name(), profile.allPackages().isEmpty());
        }
    }

    @Test public void identityAuthenticationAcceptsEitherBuildWithMatchingUid() {
        for (TargetProfile profile : TargetProfile.values()) {
            for (String pkg : profile.allPackages()) {
                assertTrue(pkg, profile.matchesIdentity(pkg, 42, 42));
                assertFalse(pkg, profile.matchesIdentity(pkg, 42, 51));
                assertFalse(pkg, profile.matchesIdentity(pkg, -1, -1));
            }
        }
        // A host package belonging to a different capability never authenticates.
        assertFalse(TargetProfile.CLOCK.matchesIdentity("com.android.calendar", 42, 42));
        assertFalse(TargetProfile.CLOCK.matchesIdentity(null, 42, 42));
        assertFalse(TargetProfile.CLOCK.matchesIdentity("com.android.deskclock.evil", 42, 42));
    }

    @Test public void processMatchingCoversBothBuildsAndRejectsForeignProcesses() {
        // A host whose ROM detection failed must still recognise its own process, otherwise the
        // install gate rejects it silently and the host looks dead.
        assertTrue(TargetProfile.CLOCK.isReminderProcess("com.android.deskclock"));
        assertTrue(TargetProfile.CLOCK.isReminderProcess("com.coloros.alarmclock"));
        assertFalse(TargetProfile.CLOCK.isReminderProcess("com.android.deskclock:remote"));
        assertFalse(TargetProfile.CLOCK.isReminderProcess(null));

        assertTrue(TargetProfile.HEALTH.isReminderProcess("com.huawei.health:PhoneService"));
        assertFalse(TargetProfile.HEALTH.isReminderProcess("com.huawei.health"));
        assertTrue(TargetProfile.HEALTH.isHealthDaemonProcess("com.huawei.health:DaemonService"));
        assertFalse(TargetProfile.HEALTH.isHealthDaemonProcess("com.huawei.health:DaemonService2"));
        assertFalse(TargetProfile.HEALTH.isHealthDaemonProcess(null));
        assertFalse(TargetProfile.CALENDAR.isReminderProcess("com.android.calendar:hlog"));
    }

    @Test public void actualPackageForPrefersTheInjectedHostOverTheRomGuess() {
        assertEquals("com.android.deskclock",
                TargetProfile.actualPackageFor(TargetProfile.CLOCK, "com.android.deskclock"));
        assertEquals("com.android.deskclock",
                TargetProfile.actualPackageFor(TargetProfile.CLOCK, "com.android.deskclock:remote"));
        assertEquals(TargetProfile.CLOCK.packageName,
                TargetProfile.actualPackageFor(TargetProfile.CLOCK, "com.huawei.health"));
        assertNull(TargetProfile.actualPackageFor(null, "com.android.deskclock"));
        assertNull(TargetProfile.actualPackageFor(TargetProfile.CLOCK, null));
    }

    @Test public void remindersUseOnlyClockMainCalendarMainAndHealthPhoneService() {
        TargetProfile clock = TargetProfile.CLOCK;
        TargetProfile calendar = TargetProfile.CALENDAR;
        TargetProfile health = TargetProfile.HEALTH;
        TargetProfile wireless = TargetProfile.WIRELESS_SETTINGS;
        TargetProfile ums = TargetProfile.UMS;
        TargetProfile myDevices = TargetProfile.MY_DEVICES;
        assertTrue(clock.isAlertSource());
        assertTrue(calendar.isAlertSource());
        assertFalse(health.isAlertSource());
        assertFalse(wireless.isAlertSource());
        assertFalse(ums.isAlertSource());
        assertFalse(myDevices.isAlertSource());
        assertTrue(clock.isReminderProcess(clock.packageName));
        assertTrue(calendar.isReminderProcess(calendar.packageName));
        assertFalse(calendar.isReminderProcess(calendar.packageName + ":hlog"));
        assertTrue(wireless.isReminderProcess(wireless.packageName));
        assertFalse(wireless.isReminderProcess(wireless.packageName + ":tzupdate"));
        assertTrue(ums.isReminderProcess(ums.packageName));
        assertFalse(ums.isReminderProcess(ums.packageName + ":remote"));
        assertTrue(myDevices.isReminderProcess(myDevices.packageName));
        assertFalse(myDevices.isReminderProcess(myDevices.packageName + ":remote"));
        assertTrue(health.isReminderProcess(health.packageName + ":PhoneService"));
        assertTrue(health.isHealthDaemonProcess(health.packageName + ":DaemonService"));
        assertFalse(health.isHealthDaemonProcess(health.packageName + ":PhoneService"));
        assertFalse(ums.isHealthDaemonProcess(ums.packageName + ":DaemonService"));
        assertFalse(health.isReminderProcess(health.packageName));
        assertFalse(clock.isReminderProcess(clock.packageName + ":PhoneService"));
        assertFalse(health.isReminderProcess(clock.packageName + ":PhoneService"));
        assertFalse(health.isReminderProcess(health.packageName + ":PhoneServiceHelper"));
        assertFalse(clock.isReminderProcess(null));
    }
}
