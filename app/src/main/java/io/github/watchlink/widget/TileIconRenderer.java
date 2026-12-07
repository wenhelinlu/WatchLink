package io.github.watchlink.widget;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import androidx.annotation.NonNull;

/**
 * Draws the battery level into a tile icon.
 *
 * <p>A Quick Settings tile has no custom layout: {@code setIcon} is the only surface the launcher
 * reliably paints, and on HyperOS the label is not rendered on the compact tile at all. So the
 * number has to live in the icon itself.</p>
 *
 * <p>Pure Android graphics with no dependencies, kept free of {@link android.service.quicksettings.TileService}
 * state so it can be unit-tested on the JVM by inspecting the produced bitmap.</p>
 */
public final class TileIconRenderer {
    /** Icon edge in dp; matches the density the system expects for a QS icon. */
    static final int SIZE_DP = 24;

    /** Above this many digits the font shrinks so three-digit values still fit. */
    private static final int WIDE_AT = 3;

    private TileIconRenderer() {}

    /**
     * Renders {@code level} centred in a transparent square of {@code sizePx}.
     *
     * @param level  0..100, or negative to draw "--" (no reading yet)
     * @param tint   fill colour, already resolved from the low-battery rule
     */
    static Bitmap renderLevel(int level, int tint, int sizePx) {
        Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(tint);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setSubpixelText(true);

        String text = levelText(level);
        // Three digits are ~30% wider than two, so they need a smaller size to stay inside the icon.
        float fraction = text.length() >= WIDE_AT ? 0.34f : 0.42f;
        paint.setTextSize(sizePx * fraction);
        fitToWidth(paint, text, sizePx * 0.96f);

        // Centre on the font's own vertical metrics rather than the baseline, otherwise digits sit
        // high because ascent/descent are asymmetric.
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float baseline = sizePx / 2f - (metrics.ascent + metrics.descent) / 2f;
        canvas.drawText(text, sizePx / 2f, baseline, paint);
        return bitmap;
    }

    /** The text drawn inside the icon; "--" before any measurement. */
    static String levelText(int level) {
        return level < 0 ? "--" : String.valueOf(Math.max(0, Math.min(100, level)));
    }

    /**
     * Renders with a small in-memory cache.
     *
     * <p>The tile repaints on every panel expand, and each repaint would otherwise allocate a new
     * bitmap and re-run text layout. Keying on (level, tint, size) makes repeat opens free while
     * still picking up a changed reading. Callers must not mutate the returned bitmap; the same
     * instance is handed back for identical requests.</p>
     */
    static Bitmap renderLevelCached(int level, int tint, int sizePx) {
        String key = level + "/" + tint + "/" + sizePx;
        Entry cached = CACHE.get();
        if (cached != null && key.equals(cached.key())) return cached.bitmap();
        Bitmap fresh = renderLevel(level, tint, sizePx);
        CACHE.set(new Entry(key, fresh));
        return fresh;
    }

    private record Entry(String key, Bitmap bitmap) {}

    /** Single-slot cache: consecutive repaints use the same key, so one entry is enough. */
    private static final ThreadLocal<Entry> CACHE = new ThreadLocal<>();

    /** Shrinks the paint until {@code text} fits {@code maxWidth}, so nothing is clipped. */
    private static void fitToWidth(Paint paint, String text, float maxWidth) {
        for (int attempt = 0; attempt < 8; attempt++) {
            if (paint.measureText(text) <= maxWidth) return;
            paint.setTextSize(paint.getTextSize() * 0.92f);
        }
    }

    /** Builds the icon the tile will show, reusing the cached bitmap for repeat repaints. */
    static Icon iconFor(int level, int tint, int sizePx) {
        if (sizePx <= 0) {
            // A degenerate size would make createBitmap throw; a 1px transparent bitmap keeps the
            // tile valid instead of crashing the system's tile host.
            return Icon.createWithBitmap(
                    Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888));
        }
        return Icon.createWithBitmap(renderLevelCached(level, tint, sizePx));
    }

    /** Colour for a level, so the icon and the ring cannot disagree. */
    static int tintFor(int level, int okColor, int lowColor) {
        return WatchBatteryWidget.isLowBattery(level) ? lowColor : okColor;
    }
}
