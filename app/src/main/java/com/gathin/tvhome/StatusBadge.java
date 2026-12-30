package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.FrameLayout;

/**
 * A small corner mark on a Seerr poster: a green check when the title is in Plex, an amber clock when it
 * is requested or downloading. Plex posters (library, continue watching) have their own watched mark, so
 * they get none.
 */
final class StatusBadge {

    static final int NONE = 0;
    static final int OWNED = 1;
    static final int WAITING = 2;

    private StatusBadge() {}

    /** Seerr media status: 2 pending, 3 processing, 4 partly available, 5 available. */
    static int kindOf(int status) {
        if (status == 4 || status == 5) return OWNED;
        if (status == 2 || status == 3) return WAITING;
        return NONE;
    }

    static void add(FrameLayout art, SeerrClient.Hit hit, int width, float density) {
        if (hit == null) return;
        boolean fromPlex = (hit.plexType != null && !hit.plexType.isEmpty())
                || (hit.markKey != null && !hit.markKey.isEmpty());
        int kind = fromPlex ? NONE : kindOf(hit.status);
        if (kind == NONE) return;
        int size = Math.round(22 * density);
        int inset = Math.round(6 * density);
        View badge = new View(art.getContext());
        badge.setBackground(new Mark(kind, density));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        lp.leftMargin = width - size - inset;
        lp.topMargin = inset;
        art.addView(badge, lp);
    }

    private static final class Mark extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int kind;

        Mark(int kind, float density) {
            this.kind = kind;
            fill.setColor(kind == OWNED ? 0xF22E9E5B : 0xF2E0A030);
            stroke.setColor(0xFFFFFFFF);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(2f * density);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(Canvas canvas) {
            float w = getBounds().width();
            float cx = getBounds().exactCenterX();
            float cy = getBounds().exactCenterY();
            canvas.drawCircle(cx, cy, w / 2f, fill);
            path.reset();
            if (kind == OWNED) {
                path.moveTo(cx - w * 0.22f, cy + w * 0.01f);
                path.lineTo(cx - w * 0.06f, cy + w * 0.17f);
                path.lineTo(cx + w * 0.23f, cy - w * 0.15f);
            } else {
                path.moveTo(cx, cy - w * 0.22f);
                path.lineTo(cx, cy);
                path.lineTo(cx + w * 0.16f, cy + w * 0.1f);
            }
            canvas.drawPath(path, stroke);
        }

        @Override
        public void setAlpha(int alpha) {
            fill.setAlpha(alpha);
            stroke.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
            fill.setColorFilter(filter);
            stroke.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
