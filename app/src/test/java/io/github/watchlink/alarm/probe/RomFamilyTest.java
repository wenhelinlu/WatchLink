package io.github.watchlink.alarm.probe;

import org.junit.Test;
import static org.junit.Assert.*;

/** ROM detection must be pure and total: every input combination resolves, never throws. */
public class RomFamilyTest {
    @Test public void hyperOsIsDetectedFromItsOwnPropertiesBeforeAnyFingerprintSuffix() {
        assertEquals(RomFamily.HYPEROS, RomFamily.pureDetect("4", "OS4", null, null, "unknown", "unknown"));
        assertEquals(RomFamily.HYPEROS, RomFamily.pureDetect(null, "V140", null, null, "unknown", "unknown"));
    }

    @Test public void colorOsIsDetectedFromOplusRomProperties() {
        assertEquals(RomFamily.COLOROS, RomFamily.pureDetect(null, null, "V17.0.1", null, "unknown", "unknown"));
        assertEquals(RomFamily.COLOROS, RomFamily.pureDetect(null, null, null, "V12", "unknown", "unknown"));
    }

    @Test public void fingerprintAndManufacturerAreUsedWhenPropertiesAreHidden() {
        assertEquals(RomFamily.HYPEROS,
                RomFamily.pureDetect(null, null, null, null, "xiaomi/hyperos_4.0/device:17/AP1A/1:user", "Xiaomi"));
        assertEquals(RomFamily.COLOROS,
                RomFamily.pureDetect(null, null, null, null, "oneplus/coloros/device:17/AP1A/1:user", "OnePlus"));
        assertEquals(RomFamily.HYPEROS, RomFamily.pureDetect(null, null, null, null, "unknown", "Redmi"));
        assertEquals(RomFamily.COLOROS, RomFamily.pureDetect(null, null, null, null, "unknown", "realme"));
    }

    @Test public void unknownRomsStayUnknownInsteadOfDefaultingToOneVendor() {
        assertEquals(RomFamily.UNKNOWN,
                RomFamily.pureDetect(null, null, null, null, "google/pixel/device:17/AP1A/1:user", "Google"));
        assertEquals(RomFamily.UNKNOWN, RomFamily.pureDetect(null, null, null, null, null, null));
        assertEquals(RomFamily.UNKNOWN, RomFamily.pureDetect("", "", "", "", "", ""));
    }

    @Test public void emptyAndPlaceholderPropertiesNeverRegisterAsAVendor() {
        assertEquals(RomFamily.UNKNOWN, RomFamily.pureDetect("unknown", "unknown", "unknown", "unknown",
                "unknown", "unknown"));
    }

    @Test public void detectionIsCachedPerProcess() {
        assertSame(RomFamily.current(), RomFamily.current());
        assertNotNull(RomFamily.describeForDiagnostics());
    }

    @Test public void labelsAreStableForDiagnosticsAndUiLogic() {
        assertEquals("HYPEROS", RomFamily.HYPEROS.toString());
        assertEquals("COLOROS", RomFamily.COLOROS.toString());
        assertTrue(RomFamily.HYPEROS.isHyperOs());
        assertFalse(RomFamily.HYPEROS.isColorOs());
        assertTrue(RomFamily.COLOROS.isColorOs());
        assertFalse(RomFamily.UNKNOWN.isHyperOs());
        assertFalse(RomFamily.UNKNOWN.isColorOs());
    }
}
