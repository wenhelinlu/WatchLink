package io.github.watchlink.xposed;

import io.github.watchlink.alarm.probe.ProbeLog;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Structural contract for Xiaomi's Clock ({@code com.android.deskclock}) on HyperOS 2/3/4.
 *
 * <p>Verified against the shipped APK of Mi Clock 18.28.0 (versionCode 1306002800) pulled from the
 * device, not inferred from other modules. Two details differ from every published hook example
 * and are the reason a getter-based contract silently resolves to nothing:</p>
 *
 * <ul>
 *   <li>{@code AlarmService#handleAlarm(Alarm, boolean)} is <b>private</b>. A contract that only
 *       accepts public methods finds no ring entry point at all.</li>
 *   <li>{@code com.android.deskclock.Alarm} exposes <b>public fields only</b> —
 *       {@code id}, {@code time}, {@code label}, {@code enabled} — and has <em>no</em> getters for
 *       them. Reading the alarm therefore means field access, never reflection on {@code getId()}.</li>
 * </ul>
 *
 * <p>Because the classes are unobfuscated the contract is resolved directly against the live host
 * {@link ClassLoader}; no DEX scan and no symbol cache are needed.</p>
 */
final class HyperOsClockSymbols {
    static final String SCHEMA = "hyperos-clock-v2";

    static final String SERVICE = "com.android.deskclock.alarm.alert.AlarmService";
    static final String APP = "com.android.deskclock.DeskClockApp";
    static final String HELPER = "com.android.deskclock.util.AlarmHelper";
    static final String ALARM = "com.android.deskclock.Alarm";
    static final String PROVIDER = "com.android.deskclock.AlarmProvider";
    static final String ALERT_UI = "com.android.deskclock.alarm.alert.AlarmAlertFullScreenActivity";

    /** Every {@code AlarmService#handleAlarm} overload taking the alarm model; each fires a ring. */
    private final List<Method> ringEntry;
    /** static AlarmService#getCurrentAlarm() — the authoritative "still ringing" oracle. */
    private final Method currentAlarm;
    /** AlarmHelper#dismissAlarm(Context, Alarm) — the verified OS4 dismiss path. */
    private final Method dismissAlarm;
    /** AlarmHelper#snoozeAlarm(Context, Alarm) — the verified OS4 snooze path. */
    private final Method snoozeAlarm;
    /** AlarmHelper#enableAlarm(Context, int, boolean) — used to verify terminal readback. */
    private final Method enableAlarm;
    /** AlarmHelper#setNextAlert(Context) — re-arms scheduling after a watch-side dismissal. */
    private final Method setNextAlert;
    /** AlarmHelper#getAlarmTimeForSnooze(Context, Alarm) — the re-armed trigger time. */
    private final Method alarmTimeForSnooze;
    /** Optional AlarmHelper#notifyToFinishAlertUI(Context) — dismisses AlarmAlertFullScreenActivity. */
    private final Method notifyToFinishAlertUI;
    /** Public fields on the Alarm model. Verified present on 18.28.0. */
    private final Field alarmId, alarmTime, alarmLabel, alarmEnabled, alarmSkipTime;

    private HyperOsClockSymbols(List<Method> ringEntry, Method currentAlarm, Method dismissAlarm,
                                Method snoozeAlarm,
                                Method enableAlarm, Method setNextAlert,
                                Method alarmTimeForSnooze,
                                Method notifyToFinishAlertUI,
                                Field alarmId, Field alarmTime, Field alarmLabel, Field alarmEnabled,
                                Field alarmSkipTime) {
        this.ringEntry = ringEntry;
        this.currentAlarm = currentAlarm;
        this.dismissAlarm = dismissAlarm;
        this.snoozeAlarm = snoozeAlarm;
        this.enableAlarm = enableAlarm;
        this.setNextAlert = setNextAlert;
        this.alarmTimeForSnooze = alarmTimeForSnooze;
        this.notifyToFinishAlertUI = notifyToFinishAlertUI;
        this.alarmId = alarmId;
        this.alarmTime = alarmTime;
        this.alarmLabel = alarmLabel;
        this.alarmEnabled = alarmEnabled;
        this.alarmSkipTime = alarmSkipTime;
    }

    List<Method> ringEntry() { return ringEntry; }
    Method currentAlarm() { return currentAlarm; }
    Method dismissAlarm() { return dismissAlarm; }
    Method snoozeAlarm() { return snoozeAlarm; }
    Method enableAlarm() { return enableAlarm; }
    Method setNextAlert() { return setNextAlert; }
    Method alarmTimeForSnooze() { return alarmTimeForSnooze; }
    Method notifyToFinishAlertUI() { return notifyToFinishAlertUI; }
    Field alarmId() { return alarmId; }
    Field alarmTime() { return alarmTime; }
    Field alarmLabel() { return alarmLabel; }
    Field alarmEnabled() { return alarmEnabled; }
    /** {@code skipTime} — set when the user skipped one occurrence; 0 when not skipped. */
    Field alarmSkipTime() { return alarmSkipTime; }

    boolean complete() {
        return !ringEntry.isEmpty() && currentAlarm != null
                && alarmId != null && alarmTime != null;
    }

    /** True when a watch-initiated DISMISS can be driven natively and then read back. */
    boolean dismissActionsVerified() {
        return complete() && dismissAlarm != null;
    }

    /** True when a watch-initiated SNOOZE can be driven natively. */
    boolean snoozeActionsVerified() {
        return complete() && snoozeAlarm != null;
    }

    /**
     * Resolves against the already-loaded host classes. Returns {@code null} when this is not
     * Xiaomi's Clock, so the caller can fall back instead of half-installing.
     */
    static HyperOsClockSymbols resolve(ClassLoader loader) {
        if (loader == null) return null;
        try {
            Class<?> service = load(loader, SERVICE);
            Class<?> helper = load(loader, HELPER);
            Class<?> alarm = load(loader, ALARM);
            if (!android.app.Service.class.isAssignableFrom(service)) return null;

            List<Method> rings = new ArrayList<>();
            for (Method method : service.getDeclaredMethods()) {
                // Private is expected here: Xiaomi keeps handleAlarm internal and reaches it via
                // synthetic accessors. Only the shape matters, not the visibility.
                if (!"handleAlarm".equals(method.getName()) || method.getReturnType() != void.class) continue;
                if (method.isSynthetic() || Modifier.isStatic(method.getModifiers())) continue;
                Class<?>[] parameters = method.getParameterTypes();
                if (parameters.length < 1 || parameters[0] != alarm) continue;
                method.setAccessible(true);
                rings.add(method);
            }
            if (rings.isEmpty()) return null;

            Method current = staticNoArg(service, alarm);
            Method dismiss = staticMethod(helper, "dismissAlarm", void.class, android.content.Context.class, alarm);
            Method snooze = staticMethod(helper, "snoozeAlarm", void.class, android.content.Context.class, alarm);
            Method enable = staticMethod(helper, "enableAlarm", void.class, android.content.Context.class, int.class, boolean.class);
            Method nextAlert = staticMethod(helper, "setNextAlert", void.class, android.content.Context.class);
            Method snoozeTime = staticMethod(helper, "getAlarmTimeForSnooze", long.class,
                    android.content.Context.class, alarm);
            Method finishAlertUi = staticMethod(helper, "notifyToFinishAlertUI", void.class,
                    android.content.Context.class);

            Field id = publicField(alarm, "id", int.class);
            Field time = publicField(alarm, "time", long.class);
            Field label = publicField(alarm, "label", String.class);
            Field enabled = publicField(alarm, "enabled", boolean.class);
            Field skipTime = publicField(alarm, "skipTime", long.class);
            if (id == null || time == null) return null;

            return new HyperOsClockSymbols(rings, current, dismiss, snooze, enable, nextAlert,
                    snoozeTime, finishAlertUi, id, time, label, enabled, skipTime);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            ProbeLog.failure("HYPEROS_CLOCK_SYMBOLS_UNAVAILABLE", unavailable);
            return null;
        }
    }

    private static Class<?> load(ClassLoader loader, String name) throws ClassNotFoundException {
        Class<?> type = Class.forName(name, false, loader);
        if (type.getClassLoader() != loader) throw new ClassNotFoundException("HyperOS clock defining loader");
        return type;
    }

    /** {@code static <Alarm> getCurrentAlarm()} or any static no-arg returning the alarm model. */
    private static Method staticNoArg(Class<?> owner, Class<?> returns) {
        for (Method method : owner.getDeclaredMethods()) {
            if (!Modifier.isStatic(method.getModifiers()) || method.getParameterTypes().length != 0) continue;
            if (method.getReturnType() != returns) continue;
            if ("getCurrentAlarm".equals(method.getName())) {
                method.setAccessible(true);
                return method;
            }
        }
        return null;
    }

    private static Method staticMethod(Class<?> owner, String name, Class<?> returns, Class<?>... args) {
        try {
            Method method = owner.getDeclaredMethod(name, args);
            if (method.getReturnType() != returns || !Modifier.isStatic(method.getModifiers())) return null;
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException | RuntimeException unavailable) {
            return null;
        }
    }

    /** Alarm fields are public on Mi Clock; visibility is verified rather than assumed. */
    private static Field publicField(Class<?> owner, String name, Class<?> type) {
        try {
            Field field = owner.getDeclaredField(name);
            if (field.getType() != type || !Modifier.isPublic(field.getModifiers())) return null;
            return field;
        } catch (NoSuchFieldException | RuntimeException absent) {
            return null;
        }
    }

    /** Diagnostics only: reports which optional capabilities resolved, never any alarm content. */
    String describe() {
        return "ring=" + !ringEntry.isEmpty()
                + " current=" + (currentAlarm != null)
                + " dismiss=" + (dismissAlarm != null)
                + " snooze=" + (snoozeAlarm != null)
                + " nextAlert=" + (setNextAlert != null)
                + " label=" + (alarmLabel != null);
    }
}
