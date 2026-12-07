package io.github.watchlink.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;
import androidx.annotation.NonNull;
import io.github.watchlink.MainActivity;
import io.github.watchlink.R;
import io.github.watchlink.diagnostics.DiagnosticJournal;
import io.github.watchlink.validation.HealthHostControl;

/**
 * Home-screen widget showing the paired Huawei watch's battery.
 *
 * <p>WatchLink runs no background process by design, and the battery lives inside Huawei Health's
 * {@code :PhoneService}. The widget therefore shows the last known reading plus the time it was
 * taken, and refreshes only when the user taps it: one authenticated ordered broadcast to Health,
 * the same path the settings UI uses. Nothing polls, nothing stays resident.</p>
 */
public final class WatchBatteryWidget extends AppWidgetProvider {
    /** Same action for the tile and for explicit programmatic refreshes. */
    public static final String ACTION_REFRESH = "io.github.watchlink.widget.REFRESH";

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        render(context, manager, ids, WatchStatusCache.read(context));
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (ACTION_REFRESH.equals(intent.getAction())) {
            refresh(context);
            return;
        }
        super.onReceive(context, intent);
    }

    /**
     * Runs one authenticated query and repaints every widget instance. Renders a "measuring" state
     * first so the tap feels immediate, since the round trip can take up to the 5 s host timeout.
     */
    static void refresh(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, WatchBatteryWidget.class));
        if (ids.length == 0) return;

        WatchStatusCache.Snapshot current = WatchStatusCache.read(context);
        render(context, manager, ids, current, true);

        HealthHostControl.send(context, HealthHostControl.QUERY, reply -> {
            WatchStatusCache.Snapshot next;
            if (reply.reachable()) {
                next = WatchStatusCache.store(context, reply);
                DiagnosticJournal.record("WIDGET_BATTERY_REFRESHED");
            } else {
                // Keep the cached value but surface that this attempt failed.
                next = current;
                DiagnosticJournal.record("WIDGET_BATTERY_UNREACHABLE");
            }
            render(context, manager,
                    manager.getAppWidgetIds(new ComponentName(context, WatchBatteryWidget.class)), next);
        });
    }

    private static void render(Context context, AppWidgetManager manager, int[] ids,
                               WatchStatusCache.Snapshot snapshot) {
        render(context, manager, ids, snapshot, false);
    }

    private static void render(Context context, AppWidgetManager manager, int[] ids,
                               WatchStatusCache.Snapshot snapshot, boolean measuring) {
        for (int id : ids) {
            manager.updateAppWidget(id, buildViews(context, snapshot, measuring));
        }
    }

    /**
     * Percentage at or below which the ring turns orange. Chosen to match the app's default
     * low-battery threshold so the widget and the notification agree on what "low" means.
     */
    static final int LOW_BATTERY_PERCENT = 20;

    /** Ring images are pre-generated in 5% buckets; the widget picks the nearest one. */
    private static final int[] RING_BUCKETS = {
            0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100
    };

    private static final int[] RING_RES = {
            R.drawable.ring_000, R.drawable.ring_005, R.drawable.ring_010, R.drawable.ring_015,
            R.drawable.ring_020, R.drawable.ring_025, R.drawable.ring_030, R.drawable.ring_035,
            R.drawable.ring_040, R.drawable.ring_045, R.drawable.ring_050, R.drawable.ring_055,
            R.drawable.ring_060, R.drawable.ring_065, R.drawable.ring_070, R.drawable.ring_075,
            R.drawable.ring_080, R.drawable.ring_085, R.drawable.ring_090, R.drawable.ring_095,
            R.drawable.ring_100
    };

    /**
     * Index of the pre-generated ring nearest {@code level}, clamped to 0..100.
     *
     * <p>Pure so the bucketing is covered by a JVM test: an off-by-one here would silently show the
     * wrong gauge, which is exactly the kind of defect a screenshot would not reveal.</p>
     */
    static int ringBucketIndex(int level) {
        int clamped = Math.max(0, Math.min(100, level));
        int best = 0;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < RING_BUCKETS.length; i++) {
            int distance = Math.abs(RING_BUCKETS[i] - clamped);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return best;
    }

    /** Nearest pre-generated ring for a level, clamped to 0..100. */
    static int ringResourceFor(int level) {
        return RING_RES[ringBucketIndex(level)];
    }

    /** True when the ring should use the low-battery colour for this level. */
    static boolean isLowBattery(int level) {
        return level <= LOW_BATTERY_PERCENT;
    }

    /** Composes the widget's RemoteViews from a cached or freshly measured snapshot. */
    static RemoteViews buildViews(Context context, WatchStatusCache.Snapshot snapshot, boolean measuring) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_watch_battery);

        String batteryText;
        String caption;
        boolean showCharging = false;
        int level = 0;
        boolean hasReading = false;

        if (measuring) {
            batteryText = "--";
            caption = "读取中…";
        } else if (!snapshot.connected()) {
            batteryText = snapshot.hasBattery() ? String.valueOf(snapshot.battery()) : "--";
            caption = snapshot.hasBattery()
                    ? "手表未连接\n" + WatchStatusCache.timeLabel(snapshot.measuredAt())
                    : "点按读取手表电量";
            level = snapshot.hasBattery() ? Math.max(0, Math.min(100, snapshot.battery())) : 0;
            hasReading = snapshot.hasBattery();
        } else if (snapshot.hasBattery()) {
            // Bare number inside the ring; the ring's sweep already conveys "percent".
            batteryText = String.valueOf(snapshot.battery());
            showCharging = snapshot.charging();
            level = Math.max(0, Math.min(100, snapshot.battery()));
            hasReading = true;
            String time = WatchStatusCache.timeLabel(snapshot.measuredAt());
            caption = showCharging ? "充电中" + (time.isEmpty() ? "" : "\n" + time)
                    : (time.isEmpty() ? "点按刷新" : "更新于 " + time);
        } else {
            batteryText = "--";
            caption = "点按读取手表电量";
        }

        views.setTextViewText(R.id.widget_battery, batteryText);
        views.setTextViewText(R.id.widget_caption, caption);
        views.setTextViewText(R.id.widget_name, snapshot.watchName());
        // The ring bakes its own colour: green above the threshold, orange at or below it. Without a
        // reading the track-only ring is shown so the gauge never claims a level it did not measure.
        views.setImageViewResource(R.id.widget_ring, hasReading ? ringResourceFor(level) : R.drawable.ring_000);

        // Body refreshes; the header opens the app so the widget doubles as a launcher.
        views.setOnClickPendingIntent(R.id.widget_root, refreshIntent(context));
        views.setOnClickPendingIntent(R.id.widget_watch_icon, openAppIntent(context));
        views.setOnClickPendingIntent(R.id.widget_name, openAppIntent(context));
        return views;
    }

    private static PendingIntent refreshIntent(Context context) {
        Intent intent = new Intent(context, WatchBatteryWidget.class).setAction(ACTION_REFRESH);
        return PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent openAppIntent(Context context) {
        Intent intent = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, 1, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Repaints every instance when the cache changed elsewhere (e.g. the app queried Health). */
    public static void requestUpdate(@NonNull Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, WatchBatteryWidget.class));
        if (ids.length == 0) return;
        render(context, manager, ids, WatchStatusCache.read(context));
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager,
                                                    int id, Bundle newOptions) {
        manager.updateAppWidget(id, buildViews(context, WatchStatusCache.read(context), false));
    }
}
