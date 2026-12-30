package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.widget.HorizontalScrollView;

/**
 * A poster row. A poster that runs off either end dissolves, and the wallpaper behind the row
 * stays put. The mask is drawn in an offscreen layer so it only fades poster pixels.
 * A black band painted over the row reads as a glitch on the still, and it tears while the row scrolls.
 * The left edge stays solid until the row actually scrolls, so the first outline is whole.
 */
public final class SoftRow extends HorizontalScrollView {
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int fadePx;

    public SoftRow(Context context) {
        super(context);
        fadePx = Math.round(64 * getResources().getDisplayMetrics().density);
        setHorizontalScrollBarEnabled(false);
        setHorizontalFadingEdgeEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setWillNotDraw(false);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        int h = getHeight();
        int w = getWidth();
        int x = getScrollX();
        boolean right = w > 0 && h > 0 && fadePx > 0 && canScrollHorizontally(1);
        boolean left = x > 0 && fadePx > 0;
        if (!right && !left) {
            super.dispatchDraw(canvas);
            return;
        }
        int save = canvas.saveLayer(x, 0, x + w, h, null);
        super.dispatchDraw(canvas);
        if (right) mask(canvas, x + w - fadePx, x + w, true, 255, h);
        if (left) {
            int drop = Math.min(255, Math.round(255f * x / fadePx));
            mask(canvas, x, x + fadePx, false, drop, h);
        }
        canvas.restoreToCount(save);
    }

    /**
     * DST_IN keeps poster pixels where the mask is opaque and lets the wallpaper through
     * where it fades. {@code toEdge} fades toward the right. {@code drop} is how far the
     * outer end goes, from 0 (solid) to 255 (gone).
     */
    private void mask(Canvas canvas, int from, int to, boolean toEdge, int drop, int h) {
        int keep = 0xFF000000;
        int gone = ((255 - drop) << 24);
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        maskPaint.setShader(new LinearGradient(from, 0, to, 0,
                toEdge ? keep : gone, toEdge ? gone : keep, Shader.TileMode.CLAMP));
        canvas.drawRect(from, 0, to, h, maskPaint);
        maskPaint.setXfermode(null);
        maskPaint.setShader(null);
    }
}
