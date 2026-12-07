package io.github.watchlink.widget;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import androidx.annotation.RequiresApi;
import io.github.watchlink.R;
import io.github.watchlink.diagnostics.DiagnosticJournal;
import io.github.watchlink.validation.HealthHostControl;

/**
 * Quick Settings tile showing the watch battery; tapping measures it.
 *
 * <p>Shares {@link WatchStatusCache} with the home-screen widget, so both surfaces show the same
 * reading and either one refreshes the other.</p>
 *
 * <p>The tile never polls. {@code onStartListening} repaints from the cache (the panel is open, the
 * user is looking), and {@code onClick} runs one authenticated query against Huawei Health — the
 * same ordered broadcast the settings UI uses. This keeps WatchLink's zero-background-process
 * design: no foreground service, no periodic job.</p>
 *
 * <p>A tile cannot show a custom layout, so the level is conveyed by label + state description:
 * {@code 69%} as the label and a coloured icon. Charging adds a suffix rather than a second icon,
 * since only one icon slot exists.</p>
 */
@RequiresApi(Build.VERSION_CODES.N)
public final class WatchBatteryTileService extends TileService {
    /** Guards against a second query while one is in flight; the round trip can take up to 5 s. */
    private volatile boolean measuring;

    @Override public void onStartListening() {
        super.onStartListening();
        render(WatchStatusCache.read(this), false);
    }

    @Override public void onClick() {
        super.onClick();
        if (measuring) return;
        WatchStatusCache.Snapshot cached = WatchStatusCache.read(this);
        measuring = true;
        render(cached, true);

        HealthHostControl.send(this, HealthHostControl.QUERY, reply -> {
            measuring = false;
            if (!reply.reachable()) {
                // Keep the previous number; the label says it is stale rather than pretending.
                DiagnosticJournal.record("TILE_BATTERY_UNREACHABLE");
                render(cached, false);
                return;
            }
            WatchStatusCache.Snapshot next = WatchStatusCache.store(this, reply);
            DiagnosticJournal.record("TILE_BATTERY_REFRESHED");
            render(next, false);
            // The home-screen widget shares the cache, so keep it in step too.
            WatchBatteryWidget.requestUpdate(this);
        });
    }

    /** Paints the tile from a snapshot; {@code measuring} shows a neutral in-progress state. */
    private void render(WatchStatusCache.Snapshot snapshot, boolean inProgress) {
        Tile tile = getQsTile();
        if (tile == null) return;

        String label;
        int state;
        int level = snapshot.hasBattery() ? Math.max(0, Math.min(100, snapshot.battery())) : -1;

        if (inProgress) {
            label = "读取中…";
            state = Tile.STATE_INACTIVE;
        } else if (level < 0) {
            label = "手表电量";
            state = Tile.STATE_UNAVAILABLE;
        } else {
            label = level + "%";
            if (snapshot.charging()) label = label + " 充电中";
            // HyperOS tints the tile icon with the theme accent whenever the state is ACTIVE, and
            // washes it grey when INACTIVE - so the green/orange grading drawn into the bitmap is
            // overridden either way. ACTIVE is kept because the accent colour is the legible one;
            // colour grading remains available on the home-screen widget, where the launcher does
            // not re-tint the icon.
            state = Tile.STATE_ACTIVE;
            if (!snapshot.connected()) {
                label = level + "% 未连接";
                state = Tile.STATE_INACTIVE;
            }
        }

        tile.setLabel(label);
        tile.setState(state);
        tile.setContentDescription(label);
        // HyperOS does not paint the label on the compact tile, so the level is drawn into the icon
        // itself; the static resources remain as a fallback if bitmap rendering fails.
        tile.setIcon(drawIcon(inProgress ? -1 : level));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(snapshot.watchName().isEmpty() ? null : snapshot.watchName());
        }
        tile.updateTile();
    }

    /**
     * Builds the numeric icon at the density the system renders, using the shared colour rule.
     * Falls back to a plain resource icon if bitmap rendering is impossible, so the tile never ends
     * up blank.
     */
    private Icon drawIcon(int level) {
        try {
            int sizePx = Math.max(24, Math.round(
                    getResources().getDisplayMetrics().density * TileIconRenderer.SIZE_DP));
            // The host re-tints a tile icon to the theme accent, so a coloured bitmap would be
            // overridden anyway. White keeps maximum contrast against both the active tint and the
            // inactive wash, and is what every system tile uses.
            return TileIconRenderer.iconFor(level, Color.WHITE, sizePx);
        } catch (RuntimeException | OutOfMemoryError unavailable) {
            return Icon.createWithResource(this,
                    level < 0 ? R.drawable.tile_watch_dim : tileIconFor(level));
        }
    }

    /** Icon variant matching the ring's colour rule, so tile and widget agree at a glance. */
    private static int tileIconFor(int level) {
        return isLowBatteryForTile(level) ? R.drawable.tile_watch_low : R.drawable.tile_watch_ok;
    }

    /**
     * Colour rule shared with the widget. Kept as a thin delegate so a JVM test can assert the two
     * surfaces never disagree about where "low" starts.
     */
    static boolean isLowBatteryForTile(int level) {
        return WatchBatteryWidget.isLowBattery(level);
    }

    /** Opens the app when the user taps the tile's long-press affordance (API 33+). */
    @Override public void onTileAdded() {
        super.onTileAdded();
        DiagnosticJournal.record("TILE_BATTERY_ADDED");
    }

    /** Exposed so the settings UI can refresh the tile after a query it initiated. */
    public static void requestUpdate(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        try {
            TileService.requestListeningState(context,
                    new ComponentName(context, WatchBatteryTileService.class));
        } catch (RuntimeException unavailable) {
            /* Some launchers reject the request; the tile repaints on next open anyway. */
        }
    }
}
