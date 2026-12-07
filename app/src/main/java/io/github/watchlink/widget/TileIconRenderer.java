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

    /**
     * Starting font size as a fraction of the icon edge, before {@link #fitInsideIcon} settles the
     * final value. An over-estimate is harmless — the solver shrinks it — but it must not be so
     * small that the solver never has to act.
     */
    private static final float TEXT_FRACTION_NARROW = 1.1f;

    /** Three digits are wider, so they start smaller; the solver still has the final say. */
    private static final float TEXT_FRACTION_WIDE = 0.85f;

    private TileIconRenderer() {}

    /** Corner glyph radius as a fraction of the icon edge; small enough to leave the digits room. */
    private static final float CORNER_MARK_RADIUS = 0.115f;

    /** Inset of the corner glyph's centre from the icon edge, as a fraction. */
    private static final float CORNER_MARK_INSET = 0.135f;

    /** How far the digits shift left of centre to clear the corner glyph. */
    private static final float CORNER_MARK_SHIFT = 0.05f;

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

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(tint);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setSubpixelText(true);
        // Tighten inter-character spacing: the default bold face carries side bearings between
        // digits that cost usable width, and width is what limits the glyph height here.
        paint.setLetterSpacing(-0.06f);

        String text = levelText(level);
        float fraction = text.length() >= WIDE_AT ? TEXT_FRACTION_WIDE : TEXT_FRACTION_NARROW;
        paint.setTextSize(sizePx * fraction);
        fitInsideIcon(paint, text, sizePx);

        // Nudge the digits up-left so the corner glyph does not sit on top of the last character.
        float textCentreX = sizePx * (0.5f - CORNER_MARK_SHIFT);
        float textCentreY = sizePx * 0.455f;

        // Centre on the glyphs' actual ink box, not the font box. Digits have no descender, so the
        // font ascent/descent would push them visibly upward.
        Rect ink = new Rect();
        paint.getTextBounds(text, 0, text.length(), ink);
        float baseline = textCentreY - (ink.top + ink.bottom) / 2f;
        canvas.drawText(text, textCentreX, baseline, paint);
        drawCornerWatch(canvas, tint, sizePx);
        return bitmap;
    }

    /**
     * Tiny watch glyph in the bottom-right corner.
     *
     * <p>Drawn as a corner mark rather than a full-size ring: a ring large enough to be recognisable
     * would either force the digits ~40% smaller or overlap them, and both were tried and rejected
     * on-device. At this size the glyph only has to hint at context; the number stays full size.</p>
     *
     * <p>Solid shapes rather than strokes: a hairline would disappear once the host re-tints the
     * icon and thickens edges at the smaller compact-tile size.</p>
     */
    private static void drawCornerWatch(Canvas canvas, int tint, int sizePx) {
        float radius = sizePx * CORNER_MARK_RADIUS;
        float cx = sizePx * (1f - CORNER_MARK_INSET);
        float cy = sizePx * (1f - CORNER_MARK_INSET);

        // Body as a stroked circle rather than a filled disc with a CLEAR hole: PorterDuff.CLEAR
        // needs a layer and can silently no-op on a hardware-backed tile bitmap.
        Paint ring = strokePaint(sizePx, tint);
        ring.setStrokeWidth(sizePx * 0.028f);
        canvas.drawCircle(cx, cy, radius, ring);

        // Crown stub on the right and strap tabs above and below: these details are what distinguish
        // a watch from a plain circle at this size. Both tabs are drawn so the glyph stays symmetric.
        float stub = radius * 0.45f;
        canvas.drawLine(cx + radius * 0.95f, cy, cx + radius + stub * 0.7f, cy, ring);
        float tabHalf = radius * 0.42f;
        canvas.drawLine(cx - tabHalf, cy - radius - stub * 0.45f,
                cx + tabHalf, cy - radius - stub * 0.45f, ring);
        canvas.drawLine(cx - tabHalf, cy + radius + stub * 0.45f,
                cx + tabHalf, cy + radius + stub * 0.45f, ring);
    }

    /** Round-capped stroke sized relative to the corner glyph. */
    private static Paint strokePaint(int sizePx, int tint) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(tint);
        paint.setStrokeWidth(sizePx * 0.028f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        return paint;
    }

    /**
     * Fits the digits inside the icon by solving for the size directly.
     *
     * <p>An earlier version shrank the text in a loop and stopped when both dimensions fit. That
     * never converged as intended: {@code getTextBounds} is quantised to integer pixels, so near
     * the limit the measured width stopped changing while the loop kept shrinking, and the glyphs
     * ended up ~30% smaller than the space allowed. Solving the ratio in one step avoids the
     * quantisation entirely.</p>
     */
    private static void fitInsideIcon(Paint paint, String text, int sizePx) {
        // The host scales this bitmap into a circle smaller than its own edge. 0.86 filled the tile
        // so completely that the digits read as clipped against the mask; 0.72 leaves a margin that
        // still keeps the number dominant.
        float maxWidth = sizePx * 0.72f;
        float maxHeight = sizePx * 0.72f;
        Rect ink = new Rect();
        paint.getTextBounds(text, 0, text.length(), ink);
        float inkWidth = Math.max(1, ink.right - ink.left);
        float inkHeight = Math.max(1, ink.bottom - ink.top);

        // Scale so whichever dimension is binding lands exactly on its limit.
        float scale = Math.min(maxWidth / inkWidth, maxHeight / inkHeight);
        if (scale < 1f) {
            paint.setTextSize(paint.getTextSize() * scale);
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
