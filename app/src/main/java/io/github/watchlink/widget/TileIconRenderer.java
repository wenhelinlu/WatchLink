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
    /**
     * Icon edge in dp used for the bitmap.
     *
     * <p>The system advertises a 24dp icon slot, but HyperOS paints it inside a much larger circle
     * (roughly 66dp at 480dpi) and upscales whatever we hand it. Rendering at the advertised slot
     * produced soft, undersized digits. A 3x oversample keeps the glyph crisp through that upscale;
     * the bitmap is tiny either way (a few dozen KB at most), so the cost is irrelevant.</p>
     */
    static final int SIZE_DP = 72;

    /** Above this many digits the font shrinks so three-digit values still fit. */
    private static final int WIDE_AT = 3;

    /** Fraction of the bitmap height used by two digits; near the edge without touching it. */
    private static final float TEXT_FRACTION_NARROW = 0.78f;

    /** Three digits are wider, so they need a smaller share of the height to fit the width. */
    private static final float TEXT_FRACTION_WIDE = 0.58f;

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
        float fraction = text.length() >= WIDE_AT ? TEXT_FRACTION_WIDE : TEXT_FRACTION_NARROW;
        paint.setTextSize(sizePx * fraction);
        fitToWidth(paint, text, sizePx * 0.98f);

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
