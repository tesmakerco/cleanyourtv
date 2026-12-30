package com.gathin.tvhome;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.HorizontalScrollView;

/** A row on a title page. It reaches both screen edges, and the focused item glides to the page's left margin. */
final class GlideRow extends HorizontalScrollView {
    static final long GLIDE_MS = 220;
    private final int lead;
    private ValueAnimator glide;

    GlideRow(Activity activity) {
        super(activity);
        lead = Math.round(DiscoverPage.EDGE * activity.getResources().getDisplayMetrics().density);
        setHorizontalScrollBarEnabled(false);
        setHorizontalFadingEdgeEnabled(false);
        setFocusable(false);
        setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        setClipToPadding(false);
        setClipChildren(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
    }

    /** The platform's own jump to a focused child. This row glides instead. */
    @Override
    protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        return 0;
    }

    @Override
    public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        if (getWidth() == 0 || isLayoutRequested()) post(() -> show(focused));
        else show(focused);
    }

    void show(View item) {
        View content = getChildAt(0);
        if (content == null || item == null) return;
        int left = 0;
        for (View v = item; v != content; v = (View) v.getParent()) {
            if (v == null || !(v.getParent() instanceof View)) return;
            left += v.getLeft();
        }
        int most = Math.max(0, content.getWidth() - getWidth());
        int to = Math.max(0, Math.min(left - lead, most));
        if (glide != null) glide.cancel();
        if (to == getScrollX()) return;
        glide = ValueAnimator.ofInt(getScrollX(), to);
        glide.addUpdateListener(a -> scrollTo((int) a.getAnimatedValue(), 0));
        glide.setDuration(GLIDE_MS);
        glide.setInterpolator(new DecelerateInterpolator(1.6f));
        glide.start();
    }
}
