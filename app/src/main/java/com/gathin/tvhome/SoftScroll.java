package com.gathin.tvhome;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ScrollView;

/**
 * Home and Seerr scroll. The platform fading edge draws a hard band
 * on this device, so it stays off. The Home seam is the continue-watching deck fading
 * into the backdrop, not a second edge painted here.
 */
public final class SoftScroll extends ScrollView {
    /** Home under the glass clock: a focus whose rect ends within the first screen keeps the page at the top. */
    private boolean pinFirstScreen;

    public SoftScroll(Context context, AttributeSet attrs) {
        super(context, attrs);
        setVerticalFadingEdgeEnabled(false);
    }

    void setPinFirstScreen(boolean pin) {
        pinFirstScreen = pin;
    }

    @Override
    protected int computeScrollDeltaToGetChildRectOnScreen(android.graphics.Rect rect) {
        if (pinFirstScreen && rect.bottom <= getHeight() + 24 * getResources().getDisplayMetrics().density) {
            // The dock sits close to the bottom there, and the stock rule nudged the page down 8 dp on every
            // dock focus, cutting off the pills at the top.
            return -getScrollY();
        }
        return super.computeScrollDeltaToGetChildRectOnScreen(rect);
    }
}
