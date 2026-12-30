package com.gathin.tvhome;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The stills the art screensaver actually showed, oldest first, and where in them the screen is now.
 * Left goes back through this and Right goes forward. It keeps the last {@link #MAX} and lasts as long
 * as the screensaver is up. Numbers are places in ArtIdle's list. No Android types, for the JVM tests.
 */
final class ShownStills {
    static final int MAX = 20;
    static final int NONE = -1;

    private final List<Integer> shown = new ArrayList<>();
    private int at = NONE;

    /**
     * A new still came up: it is the newest. When the screen had been taken back to an older one, that
     * one moves up beside it first, so Left from the new still is always the one that was just showing.
     */
    void add(int still) {
        if (at != NONE && at < shown.size() - 1) shown.add(shown.remove(at));
        shown.add(still);
        while (shown.size() > MAX) shown.remove(0);
        at = shown.size() - 1;
    }

    /** The still shown before this one, or NONE at the oldest. Moves there. */
    int back() {
        if (at <= 0) return NONE;
        return shown.get(--at);
    }

    /** The still shown after this one, or NONE at the newest, where a new one is due. Moves there. */
    int forward() {
        if (at == NONE || at >= shown.size() - 1) return NONE;
        return shown.get(++at);
    }

    /** Nothing that way would load, so the screen did not change: back to the still it is on. */
    void stayOn(int still) {
        int place = shown.lastIndexOf(still);
        if (place >= 0) at = place;
    }

    /** The still the history is on, or NONE. */
    int current() {
        return at < 0 || at >= shown.size() ? NONE : shown.get(at);
    }

    /** A still at random: one not in the history when there is one, and never {@code current} when there is a choice. */
    int pick(int size, int current, Random random) {
        if (size <= 1) return 0;
        List<Integer> fresh = new ArrayList<>();
        for (int i = 0; i < size; i++) if (i != current && !shown.contains(i)) fresh.add(i);
        if (!fresh.isEmpty()) return fresh.get(random.nextInt(fresh.size()));
        return (current + 1 + random.nextInt(size - 1)) % size;
    }
}
