package com.gathin.tvhome;

import android.app.Activity;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewParent;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;

import java.util.List;

/**
 * One D-pad path for chips, poster rows, and poster grids.
 * Left and right stay in the row and stop at the ends.
 * Up and down keep the column. The page jumps to the target. It does not glide.
 *
 * The emulator delivers the key to the focused view first. The TCL runs its own focus
 * search first, and that search stops when the layout's old target is hidden. Tabs and
 * these rows are handled in {@link #deliver} before that search, and the same moves are
 * also real next-focus ids so a search that never reaches the activity still lands.
 * If that search already moved focus for this key, the handler does not move again.
 * A poster is focusable in touch mode, because the remote's pointer keeps the window
 * there, and a failed focus is tried again on the next frame after the scroll.
 */
final class FocusRows {
    /** True while {@link #focus} is the one requesting focus, so that move is not treated as the remote's. */
    static boolean steering;
    /** When a focus change arrived from outside {@link #focus}, in uptime millis. */
    private static long outsideAt = Long.MIN_VALUE;

    private FocusRows() {}

    static void noteOutside() {
        outsideAt = SystemClock.uptimeMillis();
    }

    /** The set's focus search already used this key. Consume it and do not step again. */
    static boolean alreadyMoved(KeyEvent event) {
        if (event == null || event.getAction() != KeyEvent.ACTION_DOWN) return false;
        long t = event.getEventTime();
        return outsideAt >= t && outsideAt - t < 80;
    }

    /** Poster and genre tiles. The platform box follows the caption. The inset ring is the highlight. */
    static void quiet(View tile) {
        if (tile == null) return;
        tile.setFocusable(true);
        tile.setFocusableInTouchMode(true);
        tile.setDefaultFocusHighlightEnabled(false);
    }

    /** Remember the listener so {@link #deliver} can run it before the framework search. */
    static void listen(View view, View.OnKeyListener listener) {
        if (view == null) return;
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setOnKeyListener(listener);
        view.setTag(R.id.focus_row, listener);
    }

    /**
     * Handle a D-pad key for whatever row control is focused.
     * Called from the activity before the framework search. False when focus is not one of these rows.
     */
    static boolean deliver(Activity activity, KeyEvent event) {
        if (activity == null || event == null || !arrow(event.getKeyCode())) return false;
        if (alreadyMoved(event)) return true;
        int action = event.getAction();
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return false;
        View focus = activity.getCurrentFocus();
        if (focus == null) return false;
        Object tagged = focus.getTag(R.id.focus_row);
        if (!(tagged instanceof View.OnKeyListener)) return false;
        if (action == KeyEvent.ACTION_UP) return true;
        return ((View.OnKeyListener) tagged).onKey(focus, event.getKeyCode(), event);
    }

    /** Put focus here and bring it on screen in one jump. */
    static boolean focus(View target) {
        if (!ready(target)) return false;
        target.setFocusableInTouchMode(true);
        reveal(target);
        if (steer(target)) return true;
        // The TCL often refuses a focus change in the same frame as the scroll.
        target.post(() -> {
            if (!ready(target)) return;
            reveal(target);
            steer(target);
        });
        return false;
    }

    /** Put focus here and leave the scrolling to the page, which glides. */
    static boolean land(View target) {
        if (!ready(target)) return false;
        target.setFocusableInTouchMode(true);
        if (steer(target)) return true;
        target.post(() -> {
            if (ready(target)) steer(target);
        });
        return false;
    }

    private static boolean steer(View target) {
        steering = true;
        try {
            return target.requestFocus();
        } finally {
            steering = false;
        }
    }

    /**
     * Handle one key for a vertical list of horizontal rows.
     * {@code up} runs when Up leaves the first row. {@code down} runs when Down leaves the last row.
     * Either may be null, and then the key stays on this row.
     */
    static boolean onKey(KeyEvent event, List<? extends List<? extends View>> rows, int row, int col,
                         Runnable up, Runnable down) {
        if (event == null || !arrow(event.getKeyCode())) return false;
        if (event.getAction() == KeyEvent.ACTION_UP) return true;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (rows == null || row < 0 || row >= rows.size()) return false;
        List<? extends View> line = rows.get(row);
        if (line == null || line.isEmpty() || col < 0 || col >= line.size()) return false;
        int key = event.getKeyCode();
        if (key == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (col > 0) focus(line.get(col - 1));
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (col + 1 < line.size()) focus(line.get(col + 1));
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_UP) {
            if (row > 0) focus(column(rows.get(row - 1), col));
            else if (up != null) up.run();
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (row + 1 < rows.size()) focus(column(rows.get(row + 1), col));
            else if (down != null) down.run();
            return true;
        }
        return false;
    }

    private static boolean arrow(int key) {
        return key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT
                || key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN;
    }

    private static boolean ready(View target) {
        return target != null && target.isFocusable() && target.isShown();
    }

    private static View column(List<? extends View> row, int col) {
        if (row == null || row.isEmpty()) return null;
        return row.get(Math.min(col, row.size() - 1));
    }

    /** Scroll every ancestor just enough that the view is inside the padded viewport. */
    static void reveal(View target) {
        int pad = Math.round(40 * target.getResources().getDisplayMetrics().density);
        ViewParent parent = target.getParent();
        while (parent instanceof View) {
            if (parent instanceof HorizontalScrollView) {
                HorizontalScrollView scroll = (HorizontalScrollView) parent;
                View content = scroll.getChildAt(0);
                if (content != null) {
                    int left = offset(target, content, true);
                    int right = left + target.getWidth();
                    int x = scroll.getScrollX();
                    int width = scroll.getWidth();
                    int next = x;
                    if (left < x + pad) next = Math.max(0, left - pad);
                    else if (right > x + width - pad) next = Math.max(0, right - width + pad);
                    if (next != x) scroll.scrollTo(next, 0);
                }
            } else if (parent instanceof ScrollView) {
                ScrollView scroll = (ScrollView) parent;
                View content = scroll.getChildAt(0);
                if (content != null) {
                    int top = offset(target, content, false);
                    int bottom = top + target.getHeight();
                    int y = scroll.getScrollY();
                    int height = scroll.getHeight();
                    if (height <= 0) {
                        parent = parent.getParent();
                        continue;
                    }
                    int next = y;
                    if (top < y + pad) next = Math.max(0, top - pad);
                    else if (bottom > y + height - pad) next = Math.max(0, bottom - height + pad);
                    if (next != y) scroll.scrollTo(0, next);
                }
            }
            parent = parent.getParent();
        }
    }

    private static int offset(View target, View ancestor, boolean horizontal) {
        int at = 0;
        View view = target;
        while (view != null && view != ancestor) {
            at += horizontal ? view.getLeft() : view.getTop();
            Object parent = view.getParent();
            if (!(parent instanceof View)) break;
            view = (View) parent;
        }
        return at;
    }
}
