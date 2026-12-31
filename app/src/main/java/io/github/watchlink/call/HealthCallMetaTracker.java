package io.github.watchlink.call;

/**
 * Pure-Java state tracker ensuring Health call metadata receives a single {@code STATE_ENDED}
 * cleanup after {@code STATE_RINGING} or {@code STATE_ANSWERED}, even when Telecom clears or
 * fails to create the {@code Connection}.
 */
final class HealthCallMetaTracker {
    private boolean active;

    synchronized void markRingingSent() {
        active = true;
    }

    synchronized void markAnsweredSent() {
        active = true;
    }

    /** Returns {@code true} once if a RINGING/ANSWERED state needs a matching ENDED cleanup. */
    synchronized boolean consumeEndedIfActive() {
        if (!active) return false;
        active = false;
        return true;
    }

    synchronized boolean isActive() {
        return active;
    }
}
