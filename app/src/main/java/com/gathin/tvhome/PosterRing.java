package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.widget.FrameLayout;

/**
 * White poster outline. The tile scales from the left edge, so this view is drawn
 * outside the art and its stroke's outer edge sits outside the grown poster.
 * It is not clipped with the picture, and it does not include the caption.
 */
final class PosterRing extends View {
    static final float SCALE = 1.04f;
    /** Screen pixels the stroke's outer edge sits outside the grown poster. */
    private static final int OUTSIDE = 4;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float outerRadius;

    private PosterRing(Context context, float strokeWidth, float outerRadius) {
        super(context);
        this.outerRadius = outerRadius;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(strokeWidth);
        paint.setColor(0xF5FFFFFF);
        setFocusable(false);
        setClickable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Grow the tile on focus and show the ring. {@code after} runs as well, and may be null. */
    static void watch(FrameLayout tile, int artWidth, int artHeight, float radius,
                      View.OnFocusChangeListener after) {
        float density = tile.getResources().getDisplayMetrics().density;
        int stroke = Math.max(2, Math.round(2.5f * density));
        // Local px. The tile scale grows this margin out to OUTSIDE screen px.
        int outset = Math.max(1, Math.round(OUTSIDE / SCALE));
        PosterRing ring = new PosterRing(tile.getContext(), stroke, radius + outset);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.max(1, artWidth + outset * 2), Math.max(1, artHeight + outset * 2));
        lp.setMarginStart(-outset);
        lp.topMargin = -outset;
        ring.setVisibility(GONE);
        tile.setClipChildren(false);
        tile.setClipToPadding(false);
        tile.addView(ring, lp);
        tile.setOnFocusChangeListener((view, focused) -> {
            view.setPivotX(0f);
            view.setPivotY(artHeight * 0.5f);
            view.animate().scaleX(focused ? SCALE : 1f).scaleY(focused ? SCALE : 1f).setDuration(140).start();
            ring.setVisibility(focused ? VISIBLE : GONE);
            if (after != null) after.onFocusChange(view, focused);
        });
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float half = paint.getStrokeWidth() * 0.5f;
        float radius = Math.max(0f, outerRadius - half);
        canvas.drawRoundRect(half, half, getWidth() - half, getHeight() - half, radius, radius, paint);
    }
}
