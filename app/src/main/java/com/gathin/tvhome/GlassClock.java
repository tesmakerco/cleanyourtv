package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.format.DateFormat;
import android.util.AttributeSet;
import android.view.View;

import java.util.Calendar;
import java.util.Locale;

/**
 * Home's big glass clock over the scenery, after Couch TV's .gclock (tv-home/web/app.css; MIT, Copyright (c) 2026
 * Seagey, see assets/scenes/NOTICE.txt).
 *
 * The digits are filled with a blurred, brightened copy of the scene lined up with the photo behind them, so they
 * read as frosted glass. A thin rim and a diagonal sheen sit on top. Then the scene's cut-out (everything in front
 * of the sky) is drawn over the bottom of the digits, so the peaks rise into the clock. The date and the weather
 * sit centred in the tab row above it.
 *
 * Full screen and not focusable. It redraws once a minute; scrolling only moves it (a hardware layer).
 */
public final class GlassClock extends View {
    private static final float REF_H = 1080f;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private LinearGradient sheenShader;
    private final float[] sheenAt = new float[4];
    private final Paint date = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cut = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix matrix = new Matrix();
    private final Rect bounds = new Rect();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private final Calendar now = Calendar.getInstance();

    private String scene = Scenery.NIGHT;
    private Bitmap glass;
    private BitmapShader glassShader;
    /** Rows of the scene's cut-out that cross the clock, and where those rows start in the 1080-high scene. */
    private Bitmap cutout;
    private int cutoutTop;
    private String weather = "";
    /** The digits' colour when there is no glass copy (the layered scene). */
    private int tone = 0xD9FFFFFF;
    /** The scene's drift (HomeScene), so the glass and the cut-out stay lined up with the moving photo. */
    private float driftScale = 1f, driftX, driftY;
    private boolean topOnly;

    public GlassClock(Context context) {
        this(context, null);
    }

    public GlassClock(Context context, AttributeSet attrs) {
        super(context, attrs);
        setWillNotDraw(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        Typeface thin = Typeface.create("sans-serif-condensed-light", Typeface.NORMAL);
        for (Paint p : new Paint[]{fill, rim, sheen}) {
            p.setTypeface(thin);
            p.setLetterSpacing(-0.02f);
            p.setTextAlign(Paint.Align.LEFT);
        }
        rim.setStyle(Paint.Style.FILL_AND_STROKE);
        date.setTypeface(UiFont.get(context, R.string.font_regular));
        date.setTextAlign(Paint.Align.CENTER);
    }

    /** A scene, its glass copy and its cut-out rows (null when the scene has none). */
    void setScene(String id, Bitmap glassCopy, Bitmap cutoutRows, int cutoutRowsTop) {
        scene = id;
        glass = glassCopy;
        glassShader = glass == null ? null : new BitmapShader(glass, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        cutout = cutoutRows;
        cutoutTop = cutoutRowsTop;
        boolean dark = Scenery.darkGlass(id);
        ColorMatrix m = new ColorMatrix();
        if (dark) {
            m.setSaturation(0.8f);
            scale(m, 0.46f * 1.1f);
            fill.setAlpha(204);
        } else if (Scenery.NIGHT.equals(id)) {
            m.setSaturation(1.2f);
            scale(m, 1.15f);
            fill.setAlpha(230);
        } else {
            scale(m, 1.08f);
            fill.setAlpha(240);
        }
        fill.setColorFilter(new ColorMatrixColorFilter(m));
        rim.setColor(dark ? 0x00FFFFFF : Scenery.NIGHT.equals(id) ? 0x0FFFC8D7 : 0x1AFFFFFF);
        date.setColor(Scenery.NIGHT.equals(id) ? 0xEBFFE8EE : 0xF2FFFFFF);
        date.setShadowLayer(16, 0, 2, 0x8C000000);
        invalidate();
    }

    private static void scale(ColorMatrix m, float k) {
        ColorMatrix b = new ColorMatrix();
        b.setScale(k, k, k, 1f);
        m.postConcat(b);
    }

    /** The digits' colour over the layered scene, which has no glass copy: white by day, dimmer at night. */
    void setTone(int color) {
        if (color == tone) return;
        tone = color;
        if (glassShader == null) invalidate();
    }

    /** "41° Cloudy", or empty while the weather is unknown. */
    void setWeather(String text) {
        String next = text == null ? "" : text;
        if (next.equals(weather)) return;
        weather = next;
        invalidate();
    }

    void setDrift(float scale, float dx, float dy) {
        if (scale == driftScale && dx == driftX && dy == driftY) return;
        driftScale = scale;
        driftX = dx;
        driftY = dy;
        invalidate();
    }

    /** The minute changed. */
    void tick() {
        invalidate();
    }

    /**
     * Over the layered scene only the top half holds the date and the digits. This view is as large as the screen
     * and is kept as a picture, so without this the TV blends its empty half into every frame as well.
     */
    void setTopOnly(boolean on) {
        topOnly = on;
        clipToTop();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        clipToTop();
    }

    private void clipToTop() {
        setClipBounds(topOnly && getHeight() > 0 ? new Rect(0, 0, getWidth(), Math.round(getHeight() * 0.56f)) : null);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float k = h / REF_H;
        int[] place = Scenery.clock(scene);
        float size = place[1] * k;
        float boxTop = place[0] * k;
        float boxH = size * Scenery.LINE;
        boolean dark = Scenery.darkGlass(scene);

        now.setTimeInMillis(System.currentTimeMillis());
        int hour = now.get(Calendar.HOUR_OF_DAY);
        if (!DateFormat.is24HourFormat(getContext())) hour = hour % 12 == 0 ? 12 : hour % 12;
        String time = String.format(Locale.ROOT, "%d:%02d", hour, now.get(Calendar.MINUTE));

        fill.setTextSize(size);
        rim.setTextSize(size);
        sheen.setTextSize(size);
        rim.setStrokeWidth(Math.max(1f, 1.45f * k));
        fill.getTextBounds("0", 0, 1, bounds);
        float capH = bounds.height();
        float baseline = boxTop + (boxH + capH) / 2f;
        float textW = fill.measureText(time);
        float x = place[2] >= 0 ? place[2] * k : (w - textW) / 2f;

        // Date and weather, centred under the top row.
        date.setTextSize(30 * k);
        date.setTextAlign(Paint.Align.CENTER);
        String line = DateFormat.format("EEEE d MMMM", now).toString();
        if (!weather.isEmpty()) line += "   ·   " + weather;
        canvas.drawText(line, w / 2f, Scenery.DATE_BASELINE * k, date);

        // Fill: the glass copy is stretched to the whole view, as the photo behind is.
        if (glassShader != null) {
            matrix.setScale(w / (float) glass.getWidth(), h / (float) glass.getHeight());
            matrix.postScale(driftScale, driftScale, w / 2f, h / 2f);
            matrix.postTranslate(driftX, driftY);
            glassShader.setLocalMatrix(matrix);
            fill.setShader(glassShader);
            fill.setShadowLayer(28 * k, 0, 6 * k, dark ? 0x00000000 : 0x4D000000);
        } else {
            fill.setShader(null);
            fill.setColorFilter(null);
            fill.setColor(dark ? 0xCC16201D : tone);
            fill.setShadowLayer(30 * k, 0, 6 * k, 0x40000000);
        }
        canvas.drawText(time, x, baseline, fill);

        // Rim: a faint tint and a thin bright edge.
        rim.setStyle(Paint.Style.FILL);
        canvas.drawText(time, x, baseline, rim);
        rim.setStyle(Paint.Style.STROKE);
        rim.setColor(dark ? 0x99FFFFFF : Scenery.NIGHT.equals(scene) ? 0x80FFD7E1 : 0x8CFFFFFF);
        canvas.drawText(time, x, baseline, rim);
        rim.setColor(dark ? 0x00FFFFFF : Scenery.NIGHT.equals(scene) ? 0x0FFFC8D7 : 0x1AFFFFFF);

        // Sheen: Couch TV's 160 degree highlight, bright at the top left and again at the bottom right.
        if (!dark) {
            float top = baseline - capH;
            // Rebuilt only when the digits move or change width, not every frame.
            if (sheenShader == null || sheenAt[0] != x || sheenAt[1] != top || sheenAt[2] != textW || sheenAt[3] != baseline) {
                sheenAt[0] = x;
                sheenAt[1] = top;
                sheenAt[2] = textW;
                sheenAt[3] = baseline;
                sheenShader = new LinearGradient(x, top, x + textW * 0.36f, baseline,
                        new int[]{0x8CFFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x38FFFFFF},
                        new float[]{0f, 0.38f, 0.7f, 1f}, Shader.TileMode.CLAMP);
                sheen.setShader(sheenShader);
            }
            canvas.drawText(time, x, baseline, sheen);
        }

        // The scenery in front of the sky, over the bottom of the digits.
        if (cutout != null) {
            src.set(0, 0, cutout.getWidth(), cutout.getHeight());
            float sx = w / (float) cutout.getWidth();
            dst.set(0, cutoutTop * k, w, cutoutTop * k + cutout.getHeight() * sx);
            int saved = canvas.save();
            canvas.translate(driftX, driftY);
            canvas.scale(driftScale, driftScale, w / 2f, h / 2f);
            canvas.drawBitmap(cutout, src, dst, cut);
            canvas.restoreToCount(saved);
        }
    }
}
