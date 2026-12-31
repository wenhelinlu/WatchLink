package io.github.watchlink.call;

import org.junit.Test;
import static org.junit.Assert.*;

public final class HealthCallMetaTrackerTest {
    @Test public void doesNotEmitEndedWhenNeverActive() {
        HealthCallMetaTracker tracker = new HealthCallMetaTracker();
        assertFalse(tracker.isActive());
        assertFalse(tracker.consumeEndedIfActive());
        assertFalse(tracker.isActive());
    }

    @Test public void ringingEmitsEndedExactlyOnce() {
        HealthCallMetaTracker tracker = new HealthCallMetaTracker();
        tracker.markRingingSent();
        assertTrue(tracker.isActive());
        assertTrue(tracker.consumeEndedIfActive());
        assertFalse(tracker.isActive());
        assertFalse(tracker.consumeEndedIfActive());
    }

    @Test public void answeredEmitsEndedExactlyOnce() {
        HealthCallMetaTracker tracker = new HealthCallMetaTracker();
        tracker.markRingingSent();
        tracker.markAnsweredSent();
        assertTrue(tracker.isActive());
        assertTrue(tracker.consumeEndedIfActive());
        assertFalse(tracker.isActive());
        assertFalse(tracker.consumeEndedIfActive());
    }

    @Test public void trackerResetsCleanlyForConsecutiveCalls() {
        HealthCallMetaTracker tracker = new HealthCallMetaTracker();
        tracker.markRingingSent();
        assertTrue(tracker.consumeEndedIfActive());
        assertFalse(tracker.consumeEndedIfActive());

        tracker.markRingingSent();
        assertTrue(tracker.isActive());
        assertTrue(tracker.consumeEndedIfActive());
        assertFalse(tracker.consumeEndedIfActive());
    }
}
