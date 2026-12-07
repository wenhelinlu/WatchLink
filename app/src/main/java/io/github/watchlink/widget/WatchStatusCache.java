package io.github.watchlink.widget;

import android.content.Context;
import android.content.SharedPreferences;
import io.github.watchlink.BuildConfig;
import io.github.watchlink.validation.HealthHostControl;
import java.text.DateFormat;
import java.util.Date;

/**
 * Last known watch status, persisted so the widget has something truthful to show before its first
 * refresh — and after a reboot.
 *
 * <p>WatchLink deliberately runs no background process, so the widget cannot poll on its own. It
 * renders this cached snapshot until the user taps refresh, which runs one authenticated query
 * against Huawei Health and overwrites the cache. The snapshot therefore always carries the time it
 * was taken, and the UI shows it, so a stale percentage is never mistaken for a live one.</p>
 */
public final class WatchStatusCache {
    private static final String PREFS = BuildConfig.APPLICATION_ID + ".widget_status_v1";
    private static final String KEY_BATTERY = "battery";
    private static final String KEY_CHARGING = "charging";
    private static final String KEY_CONNECTED = "connected";
    private static final String KEY_NAME = "name";
    private static final String KEY_AT = "at";

    /** Immutable view of the cache; {@code battery < 0} means "never measured". */
    public record Snapshot(boolean connected, String watchName, int battery, boolean charging, long measuredAt) {
        public boolean hasBattery() { return battery >= 0; }

        static Snapshot empty() { return new Snapshot(false, "", -1, false, 0L); }
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static Snapshot read(Context context) {
        SharedPreferences prefs = prefs(context);
        return new Snapshot(
                prefs.getBoolean(KEY_CONNECTED, false),
                prefs.getString(KEY_NAME, ""),
                prefs.getInt(KEY_BATTERY, -1),
                prefs.getBoolean(KEY_CHARGING, false),
                prefs.getLong(KEY_AT, 0L));
    }

    /**
     * Persists a host reply. Only a connected watch with a real percentage is stored as a reading;
     * a disconnected or unmeasured reply still updates the connection flag so the widget can say so
     * instead of showing a number that no longer exists.
     */
    public static Snapshot store(Context context, HealthHostControl.Reply reply) {
        Snapshot previous = read(context);
        boolean connected = reply.watchConnected();
        int battery = reply.watchBattery();
        if (connected && battery >= 0) {
            Snapshot next = new Snapshot(true, reply.watchName(), battery,
                    reply.watchCharging(), reply.watchBatteryAt() > 0
                            ? reply.watchBatteryAt() : System.currentTimeMillis());
            prefs(context).edit()
                    .putBoolean(KEY_CONNECTED, true)
                    .putString(KEY_NAME, next.watchName())
                    .putInt(KEY_BATTERY, next.battery())
                    .putBoolean(KEY_CHARGING, next.charging())
                    .putLong(KEY_AT, next.measuredAt())
                    .apply();
            return next;
        }
        if (!connected) {
            // Keep the last percentage for reference but mark it as not currently connected.
            Snapshot next = new Snapshot(false, previous.watchName(), previous.battery(),
                    previous.charging(), previous.measuredAt());
            prefs(context).edit().putBoolean(KEY_CONNECTED, false).apply();
            return next;
        }
        // Connected but the host has no reading yet: keep what we had, do not invent a value.
        return previous;
    }

    /** Short local time for the "measured at" caption, e.g. 14:32. */
    public static String timeLabel(long at) {
        if (at <= 0) return "";
        return DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(at));
    }

    private WatchStatusCache() {}
}
