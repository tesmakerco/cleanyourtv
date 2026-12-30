package com.gathin.tvhome;

import android.view.KeyEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the arrows go on a title, person, genre or search page: a stack of rows, top to bottom.
 *
 * A row is asked for its views each time a key arrives, so a row that fills late, empties or changes needs no
 * wiring. Hidden rows are stepped over. A row remembers the item focus left it on, and coming back lands there.
 * Every view in a row is handed to {@link #listen} once; the key then reaches it before the framework search.
 */
final class FocusDeck implements View.OnKeyListener {
    /** Results of {@link #step} that leave the row. */
    static final int UP = -1, DOWN = -2;

    interface Views {
        List<? extends View> get();
    }

    private static final class Row {
        final Views views;
        /** Tiles across, or 0 for one line. */
        final int columns;
        View last;

        Row(Views views, int columns) {
            this.views = views;
            this.columns = columns;
        }

        List<View> shown() {
            List<View> out = new ArrayList<>();
            List<? extends View> all = views.get();
            if (all == null) return out;
            for (View view : all) if (view != null && view.isFocusable() && view.isShown()) out.add(view);
            return out;
        }
    }

    private final List<Row> rows = new ArrayList<>();

    FocusDeck row(Views views) {
        rows.add(new Row(views, 0));
        return this;
    }

    FocusDeck grid(Views views, int columns) {
        rows.add(new Row(views, columns));
        return this;
    }

    void listen(View view) {
        FocusRows.listen(view, this);
    }

    @Override
    public boolean onKey(View from, int code, KeyEvent event) {
        boolean arrow = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN;
        if (!arrow || event == null) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        for (int r = 0; r < rows.size(); r++) {
            Row row = rows.get(r);
            List<View> shown = row.shown();
            int at = shown.indexOf(from);
            if (at < 0) continue;
            row.last = from;
            int to = step(at, shown.size(), row.columns, code);
            if (to >= 0) {
                if (to != at) go(row, shown.get(to));
            } else {
                enter(r, to == UP ? -1 : 1);
            }
            return true;
        }
        // Not in any row (a heading holding focus while its page loads): the first row there is.
        enter(-1, 1);
        return true;
    }

    /** Focus the next row that has something in it, going up or down from this one. */
    boolean enter(int from, int way) {
        for (int r = from + way; r >= 0 && r < rows.size(); r += way) {
            List<View> shown = rows.get(r).shown();
            if (shown.isEmpty()) continue;
            Row row = rows.get(r);
            go(row, shown.contains(row.last) ? row.last : shown.get(0));
            return true;
        }
        return false;
    }

    /** The view this row opens on, until focus has been in it. */
    void open(View view) {
        for (Row row : rows) {
            List<? extends View> all = row.views.get();
            if (all != null && all.contains(view)) row.last = view;
        }
    }

    private static void go(Row row, View view) {
        row.last = view;
        FocusRows.land(view);
    }

    /** The place an arrow leads to inside a row of {@code count}, or {@link #UP} or {@link #DOWN} out of it. */
    static int step(int at, int count, int columns, int code) {
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
            return (columns > 0 ? at % columns : at) > 0 ? at - 1 : at;
        }
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            boolean end = at + 1 >= count || (columns > 0 && at % columns == columns - 1);
            return end ? at : at + 1;
        }
        if (columns <= 0) return code == KeyEvent.KEYCODE_DPAD_UP ? UP : DOWN;
        if (code == KeyEvent.KEYCODE_DPAD_UP) return at >= columns ? at - columns : UP;
        if (at + columns < count) return at + columns;
        // A short last line still takes focus, on its last tile.
        return at / columns < (count - 1) / columns ? count - 1 : DOWN;
    }
}
