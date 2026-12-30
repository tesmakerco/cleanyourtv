package com.gathin.tvhome;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

/** Watched dot and progress bar drawn inside a poster. The focus ring stays outside. */
final class WatchedMark {
    private WatchedMark() {}

    static void bar(FrameLayout art, int width, int progress, float density) {
        if (art == null || progress <= 0 || progress > 1000) return;
        int barH = Math.max(2, Math.round(3 * density));
        View track = new View(art.getContext());
        track.setBackgroundColor(0x66000000);
        FrameLayout.LayoutParams trackLp = new FrameLayout.LayoutParams(width, barH);
        trackLp.gravity = Gravity.BOTTOM;
        art.addView(track, trackLp);
        View fill = new View(art.getContext());
        fill.setBackgroundColor(0xE6FFFFFF);
        FrameLayout.LayoutParams fillLp = new FrameLayout.LayoutParams(
                Math.max(1, width * progress / 1000), barH);
        fillLp.gravity = Gravity.BOTTOM;
        art.addView(fill, fillLp);
    }

    /** Filled dot when the item is watched and there is no progress bar. */
    static void dot(FrameLayout art, int watched, int progress, float density) {
        if (art == null || watched < 3 || progress > 0) return;
        int size = Math.max(6, Math.round(8 * density));
        View dot = new View(art.getContext());
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(0xF5FFFFFF);
        dot.setBackground(shape);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        lp.gravity = Gravity.END | Gravity.BOTTOM;
        int margin = Math.round(6 * density);
        lp.setMarginEnd(margin);
        lp.bottomMargin = margin;
        art.addView(dot, lp);
    }
}
