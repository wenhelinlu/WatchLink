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

    /** Composes the widget's RemoteViews from a cached or freshly measured snapshot. */
    static RemoteViews buildViews(Context context, WatchStatusCache.Snapshot snapshot, boolean measuring) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_watch_battery);

        String batteryText;
        String caption;
        boolean showCharging = false;
        int level = 0;

        if (measuring) {
            batteryText = "--";
            caption = "读取中…";
        } else if (!snapshot.connected()) {
            batteryText = snapshot.hasBattery() ? snapshot.battery() + "%" : "--";
            caption = snapshot.hasBattery()
                    ? "未连接\n" + WatchStatusCache.timeLabel(snapshot.measuredAt())
                    : "点按读取";
            level = snapshot.hasBattery() ? Math.max(0, Math.min(100, snapshot.battery())) : 0;
        } else if (snapshot.hasBattery()) {
            batteryText = snapshot.battery() + "%";
            showCharging = snapshot.charging();
            level = Math.max(0, Math.min(100, snapshot.battery()));
            String time = WatchStatusCache.timeLabel(snapshot.measuredAt());
            // Two short lines fit the narrow caption column; a single long line would clip.
            caption = showCharging ? "充电中\n" + time
                    : (time.isEmpty() ? "点按刷新" : "更新于\n" + time);
        } else {
            batteryText = "--";
            caption = "点按读取";
        }

        views.setTextViewText(R.id.widget_battery, batteryText);
        views.setTextViewText(R.id.widget_caption, caption);
        views.setTextViewText(R.id.widget_name, snapshot.watchName());
        views.setViewVisibility(R.id.widget_charging, showCharging ? View.VISIBLE : View.GONE);
        views.setProgressBar(R.id.widget_level, 100, level, false);
        // Hide the gauge entirely until there is a real number; an empty bar reads as 0%.
        views.setViewVisibility(R.id.widget_level, level > 0 ? View.VISIBLE : View.INVISIBLE);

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
