package io.github.watchlink.widget;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Bucketing and colour threshold for the ring gauge.
 *
 * <p>These are the two rules a screenshot cannot verify: which pre-generated arc is shown for a
 * given percentage, and where the green/orange boundary sits. Both are pure so they run on the JVM.
 */
public class WatchBatteryRingTest {
    @Test public void exactBucketsMapToThemselves() {
        int[] buckets = {0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100};
        for (int i = 0; i < buckets.length; i++) {
            assertEquals("bucket for " + buckets[i], i, WatchBatteryWidget.ringBucketIndex(buckets[i]));
        }
    }

    @Test public void betweenBucketsRoundsToTheNearest() {
        assertEquals(WatchBatteryWidget.ringBucketIndex(70), WatchBatteryWidget.ringBucketIndex(70));
        // 69 is one below the 70 bucket and one above 65, so it must land on one of them, not drift.
        int for69 = WatchBatteryWidget.ringBucketIndex(69);
        assertTrue(for69 == 13 || for69 == 14);
        // 68 is closer to 70 than to 65.
        assertEquals(WatchBatteryWidget.ringBucketIndex(70), WatchBatteryWidget.ringBucketIndex(68));
        // 67 is closer to 65.
        assertEquals(WatchBatteryWidget.ringBucketIndex(65), WatchBatteryWidget.ringBucketIndex(67));
        assertEquals(WatchBatteryWidget.ringBucketIndex(2), WatchBatteryWidget.ringBucketIndex(1));
        assertEquals(WatchBatteryWidget.ringBucketIndex(98), WatchBatteryWidget.ringBucketIndex(99));
    }

    @Test public void outOfRangeLevelsClampToTheEnds() {
        assertEquals(WatchBatteryWidget.ringBucketIndex(0), WatchBatteryWidget.ringBucketIndex(-40));
        assertEquals(WatchBatteryWidget.ringBucketIndex(100), WatchBatteryWidget.ringBucketIndex(250));
        assertEquals(0, WatchBatteryWidget.ringBucketIndex(-1));
        assertEquals(20, WatchBatteryWidget.ringBucketIndex(1000));
    }

    @Test public void lowBatteryThresholdIsInclusiveAtTwenty() {
        // Above the threshold: normal colour.
        assertFalse(WatchBatteryWidget.isLowBattery(21));
        assertFalse(WatchBatteryWidget.isLowBattery(50));
        assertFalse(WatchBatteryWidget.isLowBattery(100));
        // At and below: orange, matching the app's default low-battery reminder threshold.
        assertTrue(WatchBatteryWidget.isLowBattery(20));
        assertTrue(WatchBatteryWidget.isLowBattery(15));
        assertTrue(WatchBatteryWidget.isLowBattery(0));
        assertEquals(20, WatchBatteryWidget.LOW_BATTERY_PERCENT);
    }

    /**
     * The tile and the widget must agree on the colour boundary, otherwise the same reading looks
     * green in one surface and orange in the other. Both route through isLowBattery, so this pins
     * the shared rule rather than duplicating it.
     */
    @Test public void widgetAndTileShareOneColourRule() {
        for (int level = 0; level <= 100; level++) {
            assertEquals("level " + level,
                    WatchBatteryWidget.isLowBattery(level),
                    WatchBatteryTileService.isLowBatteryForTile(level));
        }
    }
}
