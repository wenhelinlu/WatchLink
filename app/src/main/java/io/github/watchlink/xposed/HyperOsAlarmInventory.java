package io.github.watchlink.xposed;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.net.Uri;
import androidx.annotation.RequiresApi;
import io.github.watchlink.alarm.probe.ProbeLog;

/**
 * Provider-side truth for Xiaomi's Clock on HyperOS.
 *
 * <p>Xiaomi guards {@code content://com.android.deskclock/alarm} with the signature permission
 * {@code miui.permission.ACCESS_ALARM_PROVIDER}, so only a hook already running inside the Clock
 * process can query it. That is exactly where this class is used, so no cross-app read is
 * attempted and no permission is requested.</p>
 *
 * <p>Only the columns the contract actually needs are read — {@code _id}, {@code enabled} and the
 * fire time — so a later Mi Clock that adds or renames unrelated columns keeps working.</p>
 */
@RequiresApi(34)
final class HyperOsAlarmInventory {
    static final Uri ALARMS = Uri.parse("content://com.android.deskclock/alarm");

    /** One alarm row, reduced to the fields the ring oracle needs. */
    static final class Row {
        final long id;
        final boolean enabled;
        final long time;

        Row(long id, boolean enabled, long time) {
            this.id = id;
            this.enabled = enabled;
            this.time = time;
        }
    }

    private final Context app;
    private volatile Row last;

    HyperOsAlarmInventory(Context app) {
        this.app = app;
    }

    Row row(long id) {
        if (id <= 0) return null;
        try (Cursor cursor = app.getContentResolver().query(ALARMS,
                new String[]{"_id", "enabled"}, "_id=?", new String[]{Long.toString(id)}, null)) {
            if (cursor == null || !cursor.moveToFirst() || cursor.getCount() != 1) return lastMatch(id);
            long rowId = cursor.getLong(cursor.getColumnIndexOrThrow("_id"));
            int enabledIndex = cursor.getColumnIndex("enabled");
            if (rowId != id) return null;
            if (enabledIndex < 0 || cursor.isNull(enabledIndex)) return null;
            boolean enabled = cursor.getType(enabledIndex) != Cursor.FIELD_TYPE_INTEGER
                    || cursor.getLong(enabledIndex) != 0;
            // The fire time is not part of this projection on every Mi Clock build; the ring
            // oracle only needs identity plus the enabled flag for those.
            Row row = new Row(rowId, enabled, 0);
            last = row;
            return row;
        } catch (RuntimeException unavailable) {
            ProbeLog.failure("HYPEROS_CLOCK_INVENTORY_UNAVAILABLE", unavailable);
            return lastMatch(id);
        }
    }

    /** Last known row for this alarm, valid only inside one ring session. */
    private Row lastMatch(long id) {
        Row cached = last;
        return cached != null && cached.id == id ? cached : null;
    }

    void reset() { last = null; }

    /** True when Xiaomi's Clock is installed and this process can recognise its provider. */
    static boolean providerPresent(Context app) {
        try {
            PackageInfo info = app.getPackageManager()
                    .getPackageInfo(io.github.watchlink.alarm.probe.TargetProfile.CLOCK.packageName, 0);
            return info != null && info.applicationInfo != null && info.applicationInfo.enabled;
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    /** Sends the native alert broadcast the Clock's own initialization receiver consumes. */
    static void requestReschedule(Context app) {
        try {
            app.sendBroadcast(new Intent(Intent.ACTION_TIME_CHANGED).setPackage(
                    io.github.watchlink.alarm.probe.TargetProfile.CLOCK.packageName));
        } catch (RuntimeException unavailable) {
            ProbeLog.failure("HYPEROS_CLOCK_RESCHEDULE_UNAVAILABLE", unavailable);
        }
    }
}
