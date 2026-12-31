package io.github.watchlink.xposed;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import androidx.annotation.RequiresApi;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.validation.ClockActionWire.Command;
import io.github.watchlink.validation.ClockHostKind;
import io.github.watchlink.validation.HuaweiReminderService;
import io.github.watchlink.validation.PhoneRingWire;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Clock adapter for Xiaomi's Clock ({@code com.android.deskclock}) on HyperOS 2/3/4.
 *
 * <p>Mirrors the {@link ClockLiveActions} surface that {@link ClockDailyAlarms} depends on, so the
 * delivery pipeline, watch-action round trip, ledger and diagnostics are shared verbatim with the
 * ColorOS build. What differs is the native contract:</p>
 *
 * <ul>
 *   <li><b>Ring</b> — every {@code AlarmService#handleAlarm(Alarm, ...)} invocation, captured
 *       around the call so a re-entrant snooze re-fire is a new occurrence.</li>
 *   <li><b>Live oracle</b> — {@code AlarmService.getCurrentAlarm()} returning the same instance.
 *       HyperOS exposes no separate per-instance "fired" state to read, so instance identity is the
 *       authoritative check.</li>
 *   <li><b>Watch actions</b> — {@code AlarmHelper.dismissAlarm(Context, Alarm)} and
 *       {@code AlarmHelper.snoozeAlarm(Context, Alarm)}. HyperOS 4 inlines the full dismiss flow in
 *       {@code dismissAlarm}; snooze pins {@code snooze_duration} for the duration of the call so
 *       the phone and watch intervals agree.</li>
 * </ul>
 *
 * <p>Everything fails closed: if a symbol is missing the adapter installs nothing and the delivery
 * pipeline reports {@code REMINDER_CLOCK_ACTIONS_UNAVAILABLE} exactly as it does for an
 * unrecognised ColorOS build.</p>
 */
@RequiresApi(34)
final class HyperOsClockBridge implements ClockDailyAlarms.ClockDeliveryTarget {
    /** Ring occurrence identity: Xiaomi keeps the parent alarm and its pending instance ids. */
    static final class Ring {
        final long parent;
        final long schedule;
        final long time;
        final int snoozes;
        final Object instance;
        volatile PhoneRingWire.Event verifiedStart;

        Ring(long parent, long schedule, long time, int snoozes, Object instance) {
            this.parent = parent;
            this.schedule = schedule;
            this.time = time;
            this.snoozes = snoozes;
            this.instance = instance;
        }
    }

    private final HyperOsClockSymbols symbols;
    private final HyperOsDelivery pipeline;
    private volatile Ring current;
    private volatile Object currentInstance;
    private volatile boolean closed;
    private volatile boolean controlsEnabled;
    /** Set once the delivery ledger exists; rings before that are held on {@code current}. */
    private volatile boolean deliveryReady;

    interface HyperOsDelivery {
        void occurrence(PhoneRingWire.Event event);
        void actionResult(Command command, String status);
        boolean allows(Command command);
    }

    HyperOsClockBridge(HyperOsClockSymbols symbols, HyperOsDelivery pipeline) {
        this.symbols = symbols;
        this.pipeline = pipeline;
    }

    /** Mirrors {@code ClockLiveActions.registerVerified}: arm delivery once the contract is proven. */
    void registerVerified(Context app, boolean contractVerified) {
        controlsEnabled = contractVerified;
    }

    void close() {
        closed = true;
        controlsEnabled = false;
        current = null;
        currentInstance = null;
    }

    boolean hasActiveRing() { return current != null; }

    @Override public boolean actionsResolved() { return symbols.dismissActionsVerified(); }

    /** True when the native snooze transition also resolved; reported separately for diagnostics. */
    boolean snoozeResolved() { return symbols.snoozeActionsVerified(); }

    String symbolSource() { return "REFLECT"; }

    // ------------------------------------------------------------------ ring capture

    /**
     * Called around {@code AlarmService#handleAlarm}: the instance is bound before the native call
     * so the live oracle and the label read see the same object, and the occurrence is published
     * only after the call returns without throwing.
     */
    void entered(Object instance, long at, long elapsed) {
        currentInstance = instance;
        if (closed) return;
        Ring ring = readOccurrence(instance);
        current = ring;
        if (ring == null) {
            ProbeLog.info("HYPEROS_CLOCK_OCCURRENCE_UNAVAILABLE");
            return;
        }
        String key;
        try {
            key = PhoneRingWire.occurrenceFor(ClockHostKind.HYPEROS_CLOCK.tag(),
                    ring.parent, ring.schedule, ring.time, ring.snoozes);
        } catch (Exception invalid) {
            ProbeLog.failure("HYPEROS_CLOCK_OCCURRENCE_INVALID", invalid);
            return;
        }
        PhoneRingWire.Event event = new PhoneRingWire.Event(key, true, at, elapsed, snoozeMinutes());
        Ring published = ring;
        published.verifiedStart = event;
        // Binding always succeeds here; forwarding only happens once the ledger is ready. The event
        // stays on `current`, so flushPending() replays a ring that fired mid-install.
        if (deliveryReady) pipeline.occurrence(event);
    }

    /** Mi Clock's snooze-interval preference key, in minutes, stored as a String. */
    private static final String SNOOZE_DURATION = "snooze_duration";
    private static final String ACTION_ALERT_UI_DISMISS = "com.android.deskclock.ALERT_UI_DISMISS";

    /**
     * Snooze delay advertised to Huawei Health.
     *
     * <p>Mi Clock has no per-alarm snooze column, but the value is not cosmetic: it becomes the
     * {@code snooze_delay} attribute of the native 8/9 OPEN request and it is part of the request
     * identifier. Sending 0 omits {@code snooze_delay} entirely, which makes Health treat the
     * request as a plain notification instead of a strong reminder — the watch then shows nothing
     * even though the frame was delivered.</p>
     *
     * <p>The same value is also forced onto the clock's own {@code snooze_duration} for the
     * duration of a watch-initiated snooze, so the interval the watch displays and the interval the
     * phone actually uses are the same number.</p>
     */
    private static int snoozeMinutes() {
        return HuaweiReminderService.SNOOZE_MINUTES;
    }

    void destroyed() {
        currentInstance = null;
        nativeTerminalFor(current);
    }

    /** Clears the bound ring and closes its watch card. Idempotent. */
    private void nativeTerminalFor(Ring ring) {
        if (ring == null || !clearIfCurrent(ring)) return;
        try {
            String key = PhoneRingWire.occurrenceFor(ClockHostKind.HYPEROS_CLOCK.tag(),
                    ring.parent, ring.schedule, ring.time, ring.snoozes);
            pipeline.occurrence(new PhoneRingWire.Event(key, false,
                    System.currentTimeMillis(), SystemClock.elapsedRealtime(), snoozeMinutes()));
        } catch (Exception ignored) { /* Nothing to close. */ }
    }

    private synchronized boolean clearIfCurrent(Ring ring) {
        if (current != ring) return false;
        current = null;
        return true;
    }

    private Ring readOccurrence(Object instance) {
        if (instance == null) return null;
        try {
            // Mi Clock's Alarm exposes public fields and has no getId()/getTime() getters.
            long parent = symbols.alarmId().getInt(instance);
            long time = symbols.alarmTime().getLong(instance);
            if (parent <= 0 || time <= 0) return null;
            // Xiaomi has no separate occurrence row for the common case: the alarm row itself is
            // disabled and its `time` advanced when it fires, so the alarm id is the schedule id.
            return new Ring(parent, parent, time, 0, instance);
        } catch (IllegalAccessException | RuntimeException | LinkageError unavailable) {
            ProbeLog.failure("HYPEROS_CLOCK_OCCURRENCE_READ_FAILED", unavailable);
            return null;
        }
    }

    // ------------------------------------------------------------------ live oracle

    @Override public boolean boundCurrent(PhoneRingWire.Event event) {
        Ring ring = current;
        return ring != null && event.equals(ring.verifiedStart);
    }

    @Override public boolean verifiedCurrent(PhoneRingWire.Event event) {
        Ring ring = current;
        if (ring == null || !event.equals(ring.verifiedStart)) return false;
        return stillRinging(ring);
    }

    /** Confirms the service still reports this exact instance as its current alarm.
     *
     * <p>Deliberately does <b>not</b> consult the provider: Xiaomi disables the alarm row (or
     * advances its {@code time}) the moment it fires, so an {@code enabled} check would report
     * "not ringing" for a genuinely ringing alarm.</p>
     */
    private boolean stillRinging(Ring ring) {
        try {
            Object live = symbols.currentAlarm().invoke(null);
            return live == ring.instance;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    /** Reads only the parent label; never logs or persists it. */
    @Override public String displayTitle(PhoneRingWire.Event event) {
        Ring ring = current;
        if (ring == null || !event.equals(ring.verifiedStart)) return null;
        Field label = symbols.alarmLabel();
        if (label == null) return null;
        try {
            Object value = label.get(ring.instance);
            return value instanceof String text ? text : null;
        } catch (IllegalAccessException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    // ------------------------------------------------------------------ watch actions

    @Override public void watchAction(Context app, Command command) {
        try {
            Ring ring = current;
            if (!controlsEnabled || ring == null || ring.verifiedStart == null
                    || !command.key().equals(ring.verifiedStart.key())
                    || !command.fresh(System.currentTimeMillis(), SystemClock.elapsedRealtime())) {
                ProbeLog.info("HYPEROS_CLOCK_ACTION_BINDING_UNAVAILABLE");
                pipeline.actionResult(command, "REJECTED");
                return;
            }
            boolean snooze = "SNOOZE".equals(command.action());
            Method action = snooze ? symbols.snoozeAlarm() : symbols.dismissAlarm();
            if (action == null) {
                ProbeLog.info("HYPEROS_CLOCK_ACTION_UNSUPPORTED operation=" + command.action());
                pipeline.actionResult(command, "REJECTED");
                return;
            }
            Object live = symbols.currentAlarm().invoke(null);
            if (live != ring.instance || !stillRinging(ring)) {
                pipeline.actionResult(command, "REJECTED");
                return;
            }
            // Mi Clock's own snooze: re-arms the alarm exactly as the on-screen "延后" button does.
            //
            // snoozeAlarm completes the re-arm (saveSnoozeAlert + setNextAlert + AlarmManager
            // registration) and only then may throw from a non-essential tail step such as
            // setWakeAlarm on devices without shutdown-alarm support. The transition has already
            // happened at that point, so an exception must not be reported as a failed action —
            // that is why the native effect is asserted before deciding the result.
            try {
                if (snooze) snoozeWithFixedInterval(app, action, ring.instance);
                else action.invoke(null, app, ring.instance);
            } catch (java.lang.reflect.InvocationTargetException tail) {
                if (!snooze || !snoozeApplied(ring)) throw tail;
                ProbeLog.info("HYPEROS_CLOCK_SNOOZE_TAIL_IGNORED");
            }
            finishAlertUi(app);
            ProbeLog.info("HYPEROS_CLOCK_ACTION_APPLIED operation=" + command.action());
            pipeline.actionResult(command, "APPLIED");
            // Both transitions end this ring. A snooze re-fires later through handleAlarm and is
            // captured as a fresh occurrence, so the binding must not be reused.
            current = null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            ProbeLog.failure("HYPEROS_CLOCK_ACTION_FAILED", unavailable);
            pipeline.actionResult(command, "REJECTED");
        }
    }

    /**
     * Closes Xiaomi Clock's {@code AlarmAlertFullScreenActivity} after a watch-initiated dismiss
     * or snooze. {@code AlarmHelper.dismissAlarm}/{@code snoozeAlarm} stop audio/vibration and
     * update scheduling, while Mi Clock's own callers invoke {@code notifyToFinishAlertUI(Context)}
     * separately to dismiss the full-screen lock UI.
     */
    private void finishAlertUi(Context app) {
        if (app == null) return;
        Method notifyFinish = symbols.notifyToFinishAlertUI();
        if (notifyFinish != null) {
            try {
                notifyFinish.invoke(null, app);
                return;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Fall through to the direct package-scoped broadcast used by AlarmAlertFullScreenActivity.
            }
        }
        try {
            Intent dismissUi = new Intent(ACTION_ALERT_UI_DISMISS).setPackage(app.getPackageName());
            app.sendBroadcast(dismissUi);
        } catch (RuntimeException ignored) {
            // Best-effort UI cleanup; the alarm transition itself already succeeded.
        }
    }

    /**
     * Secondary confirmation for a native (phone-side) dismissal: when the alarm stops on the
     * phone the watch card must close too.
     */
    void nativeTerminal() {
        nativeTerminalFor(current);
    }

    /**
     * Runs {@code AlarmHelper.snoozeAlarm} with a fixed interval instead of the user's own
     * setting.
     *
     * <p>Mi Clock reads the interval inside {@code snoozeAlarm} from
     * {@code Util.getSnoozeMinutes(Context)}, which is
     * {@code FBEUtil.getDefaultSharedPreferences(ctx).getString("snooze_duration", "10")} — a
     * <b>String</b> in minutes. There is no parameter to override it, so the only faithful way to
     * pin the interval is to write that key for the duration of the call and restore it
     * immediately afterwards, including on failure. The value is restored synchronously before the
     * alarm re-fires, so the user's own setting is never observably changed.</p>
     */
    private void snoozeWithFixedInterval(Context app, Method action, Object instance)
            throws ReflectiveOperationException {
        String target = String.valueOf(snoozeMinutes());
        SharedPreferences prefs = defaultPreferences(app);
        String previous = prefs == null ? null : prefs.getString(SNOOZE_DURATION, null);
        if (prefs == null || target.equals(previous)) {
            action.invoke(null, app, instance);
            return;
        }
        prefs.edit().putString(SNOOZE_DURATION, target).commit();
        try {
            action.invoke(null, app, instance);
        } finally {
            if (previous == null) prefs.edit().remove(SNOOZE_DURATION).commit();
            else prefs.edit().putString(SNOOZE_DURATION, previous).commit();
        }
    }

    /** {@code FBEUtil.getDefaultSharedPreferences(Context)} — device-protected, so no unlock needed. */
    private static SharedPreferences defaultPreferences(Context app) {
        try {
            ClassLoader loader = app.getClassLoader();
            Class<?> fbe = Class.forName("com.android.deskclock.util.FBEUtil", false, loader);
            Object prefs = fbe.getMethod("getDefaultSharedPreferences", Context.class).invoke(null, app);
            return prefs instanceof SharedPreferences shared ? shared : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    /** Confirms a snooze actually re-armed the alarm, so a failure thrown from a non-essential tail
     * of {@code snoozeAlarm} is not mistaken for a failed action.
     *
     * <p>{@code snoozeAlarm} re-arms through {@code saveSnoozeAlert} + {@code setNextAlert} and
     * only afterwards may throw from {@code setWakeAlarm} on devices without shutdown-alarm
     * support. At that point the AlarmManager entry already exists, so the authoritative check is
     * the clock's own scheduling state: the instance {@code time} moved forward, or the service no
     * longer treats this instance as the ringing alarm.</p>
     */
    private boolean snoozeApplied(Ring ring) {
        try {
            long time = symbols.alarmTime().getLong(ring.instance);
            if (time > ring.time) return true;
        } catch (IllegalAccessException | RuntimeException | LinkageError unavailable) {
            /* Fall through to the oracle check. */
        }
        try {
            Object live = symbols.currentAlarm().invoke(null);
            return live != ring.instance;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    /** Installs the hooks. Returns false when the host does not match this contract. */
    boolean install(AlarmObserverInstaller installer) {
        try {
            Class<?> service = installer.target(HyperOsClockSymbols.SERVICE);
            // Xiaomi keeps the whole ring inside handleAlarm, including the re-fire after a snooze.
            // The binding is captured here, synchronously, and the occurrence is published only
            // once the delivery ledger exists (see flushPending) — otherwise a ring that arrives
            // while the adapter is still installing would be silently dropped.
            for (Method ring : symbols.ringEntry()) {
                installer.observeAround("hyperos.clock.ring", ring,
                        chain -> {
                            entered(chain.getArg(0), System.currentTimeMillis(), SystemClock.elapsedRealtime());
                            return null;
                        },
                        (chain, token, result) -> { /* occurrence is published from flushPending */ });
            }
            Method destroy = installer.method(service, "onDestroy", void.class, false);
            installer.observe("hyperos.clock.destroy", destroy, (chain, result) -> destroyed());
            ProbeLog.info("HYPEROS_CLOCK_ADAPTER_READY " + symbols.describe());
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            close();
            ProbeLog.failure("HYPEROS_CLOCK_ADAPTER_UNAVAILABLE", unavailable);
            return false;
        }
    }

    /**
     * Publishes a ring that was captured before the delivery ledger was ready.
     *
     * <p>Hooks are armed synchronously during {@code onPackageReady} but the ledger is built on a
     * worker thread afterwards, so an alarm that fires in that window would be bound and then
     * never forwarded. Replaying it here makes the very first ring after boot work.</p>
     */
    void flushPending() {
        deliveryReady = true;
        Ring ring = current;
        if (ring == null || ring.verifiedStart == null) return;
        PhoneRingWire.Event event = ring.verifiedStart;
        if (!PhoneRingWire.fresh(event.at(), event.elapsed(),
                System.currentTimeMillis(), SystemClock.elapsedRealtime())) {
            ProbeLog.info("HYPEROS_CLOCK_PENDING_EXPIRED");
            return;
        }
        ProbeLog.info("HYPEROS_CLOCK_PENDING_REPLAY");
        pipeline.occurrence(event);
    }
}
