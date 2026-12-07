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

    /**
     * Ring radius as a fraction of the icon edge.
     *
     * <p>0.46 leaves a small margin from the icon bounds: the host draws the tile inside a circular
     * mask, so a ring that touched the corners would be clipped into a broken arc. Raising this
     * value enlarges the watch outline; the digits are shrunk to stay inside it via
     * {@link #fitInsideRing}.</p>
     */
    static final float RING_RADIUS_FRACTION = 0.50f;

    private TileIconRenderer() {}

    /**
     * Renders {@code level} centred in a transparent square of {@code sizePx}.
     *
     * <p>Deliberately digits-only. A watch glyph was tried both beside the number and as a faint
     * watermark behind it, and neither survived contact with the host: HyperOS re-tints the whole
     * icon to the theme accent, which flattens a low-alpha outline into the same colour as the
     * digits, and placing a glyph beside the number forces the text ~40% smaller. The tile keeps
     * the largest legible number instead; the device name is available on the detail view.</p>
     *
     * @param level  0..100, or negative to draw "--" (no reading yet)
     * @param tint   fill colour, already resolved from the low-battery rule
     */
    static Bitmap renderLevel(int level, int tint, int sizePx) {
        Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        drawWatchRing(canvas, tint, sizePx);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(tint);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setSubpixelText(true);

        String text = levelText(level);
        float fraction = text.length() >= WIDE_AT ? TEXT_FRACTION_WIDE : TEXT_FRACTION_NARROW;
        paint.setTextSize(sizePx * fraction);
        fitInsideRing(paint, text, sizePx);

        // Centre on the font's own vertical metrics rather than the baseline, otherwise digits sit
        // high because ascent/descent are asymmetric.
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float baseline = sizePx / 2f - (metrics.ascent + metrics.descent) / 2f;
        canvas.drawText(text, sizePx / 2f, baseline, paint);
        return bitmap;
    }

    /**
     * Faint watch outline: a ring plus crown, drawn as a thin stroke behind the digits.
     *
     * <p>Radii are fractions of the icon so the shape scales with {@link #SIZE_DP}. The ring nearly
     * fills the square, which is what makes it read as a watch face behind the number rather than a
     * badge stuck beside it.</p>
     *
     * <p>Colour cannot separate ring from digits — the host re-tints the whole icon — so weight
     * does: a thin low-alpha stroke under bold digits stays discernible after the re-tint.</p>
     */
    private static void drawWatchRing(Canvas canvas, int tint, int sizePx) {
        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setColor(tint & 0x59FFFFFF);
        stroke.setStrokeWidth(sizePx * 0.05f);
        stroke.setStrokeCap(Paint.Cap.ROUND);

        float centre = sizePx / 2f;
        float bodyRadius = sizePx * RING_RADIUS_FRACTION;
        canvas.drawCircle(centre, centre, bodyRadius, stroke);

        // Crown on the right, kept inside the icon bounds so the host's circular mask cannot clip it.
        canvas.drawLine(centre + bodyRadius - sizePx * 0.01f, centre,
                centre + bodyRadius + sizePx * 0.07f, centre, stroke);
    }

    /**
     * Shrinks the text until its bounding box corners fit inside the ring.
     *
     * <p>Width alone is not enough: a tall string can fit horizontally while its corners still
     * cross the stroke, which reads as a rendering bug. The corner test is the diagonal.</p>
     */
    private static void fitInsideRing(Paint paint, String text, int sizePx) {
        float innerRadius = sizePx * RING_RADIUS_FRACTION - sizePx * 0.05f;
        for (int attempt = 0; attempt < 12; attempt++) {
            float halfWidth = paint.measureText(text) / 2f;
            Paint.FontMetrics metrics = paint.getFontMetrics();
            float halfHeight = Math.max(Math.abs(metrics.ascent), Math.abs(metrics.descent));
            if ((float) Math.hypot(halfWidth, halfHeight) <= innerRadius) return;
            paint.setTextSize(paint.getTextSize() * 0.92f);
        }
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
