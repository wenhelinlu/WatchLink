package io.github.watchlink.validation;

/** Clock-host ABI variant driving the shared reminder delivery pipeline. Never persisted. */
public enum ClockHostKind {
    /** OnePlus / OPPO Clock: occurrence objects, AlarmStateManager transitions, native UUIDs. */
    COLOROS_CLOCK,
    /** Xiaomi Clock: `AlarmService#handleAlarm`, static `AlarmHelper` transitions, integer alarm ids. */
    HYPEROS_CLOCK;

    /** Stable tag used in occurrence identities so a ROM switch can never reuse an old key. */
    public String tag() {
        return this == HYPEROS_CLOCK ? "hyperos" : "coloros";
    }
}
