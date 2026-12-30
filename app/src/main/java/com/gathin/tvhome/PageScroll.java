package com.gathin.tvhome;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ScrollView;

/**
 * Title, person, genre and search pages scroll in this view.
 * The rows live in {@link #deep}, one block for each. The focused block glides to a fixed step under the top edge,
 * label and all. A block that already fits on the first screen, and everything above the rows, keep the page at
 * its top, so the title stays in sight.
 */
final class PageScroll extends ScrollView {
    /** The rows. Null on a page that always sits at the top. */
    View deep;
    private final int lead;
    private ValueAnimator glide;

    PageScroll(Activity activity) {
        super(activity);
        lead = Math.round(28 * activity.getResources().getDisplayMetrics().density);
        setFillViewport(true);
        setFocusable(false);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        setClipToPadding(false);
        setClipChildren(false);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
    }

    /** The platform's own jump to a focused child. This page glides instead. */
    @Override
    protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        return 0;
    }

    @Override
    public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        if (getHeight() == 0 || isLayoutRequested()) post(() -> show(focused));
        else show(focused);
    }

    private void show(View focused) {
        View content = getChildAt(0);
        if (content == null || focused == null) return;
        View block = null;
        for (View v = focused; v != null && v != content; ) {
            if (deep != null && v.getParent() == deep) block = v;
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        int to = 0;
        if (block != null) {
            int top = 0;
            for (View v = block; v != content; v = (View) v.getParent()) top += v.getTop();
            to = rest(top, block.getHeight(), getHeight(), content.getHeight(), lead);
        }
        if (glide != null) glide.cancel();
        if (to == getScrollY()) return;
        glide = ValueAnimator.ofInt(getScrollY(), to);
        glide.addUpdateListener(a -> scrollTo(0, (int) a.getAnimatedValue()));
        glide.setDuration(GlideRow.GLIDE_MS);
        glide.setInterpolator(new DecelerateInterpolator(1.6f));
        glide.start();
    }

    /** Where the page rests for a block of this height at this top. */
    static int rest(int top, int height, int view, int content, int lead) {
        if (top + height <= view) return 0;
        return Math.max(0, Math.min(top - lead, content - view));
    }
}
