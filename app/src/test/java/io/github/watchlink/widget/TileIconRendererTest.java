package io.github.watchlink.widget;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Pure part of the tile icon: what text appears and which colour it uses.
 *
 * <p>The actual Canvas work is not covered here on purpose. The project ships only plain JUnit, and
 * pulling in Robolectric just to render a 72px bitmap would add a large test dependency for little
 * value; the visual result is verified on-device instead. What <em>is</em> pinned here is the logic
 * that can be wrong silently: the placeholder rule, the clamping, and the shared colour threshold.
 */
public class TileIconRendererTest {
    @Test public void levelTextClampsAndUsesPlaceholderBeforeMeasurement() {
        assertEquals("--", TileIconRenderer.levelText(-1));
        assertEquals("--", TileIconRenderer.levelText(-99));
        assertEquals("0", TileIconRenderer.levelText(0));
        assertEquals("69", TileIconRenderer.levelText(69));
        assertEquals("100", TileIconRenderer.levelText(100));
        // Out-of-range readings must not overflow the icon with extra digits.
        assertEquals("100", TileIconRenderer.levelText(150));
    }

    @Test public void threeDigitValuesAreRecognisedAsWide() {
        // The renderer shrinks the font for these; the boundary must match what it tests.
        assertEquals(3, TileIconRenderer.levelText(100).length());
        assertEquals(2, TileIconRenderer.levelText(99).length());
        assertEquals(1, TileIconRenderer.levelText(5).length());
        // The placeholder is two characters wide, so it must not pick the shrunken font path.
        assertEquals(2, TileIconRenderer.levelText(-1).length());
    }

    @Test public void colourFollowsTheSameThresholdAsTheWidget() {
        int ok = 0xFF38C172;
        int low = 0xFFF5A524;
        assertEquals(ok, TileIconRenderer.tintFor(69, ok, low));
        assertEquals(ok, TileIconRenderer.tintFor(21, ok, low));
        assertEquals(low, TileIconRenderer.tintFor(20, ok, low));
        assertEquals(low, TileIconRenderer.tintFor(5, ok, low));
        // Cross-check against the widget rule so the two surfaces cannot diverge.
        for (int level = 0; level <= 100; level++) {
            assertEquals("level " + level,
                    WatchBatteryWidget.isLowBattery(level),
                    TileIconRenderer.tintFor(level, ok, low) == low);
        }
    }
}
