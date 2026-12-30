package com.gathin.tvhome;

import java.util.List;

/**
 * When the existing art screensaver may open over YouTube, Plezy, Plex or F1 TV.
 * Playing, buffering, connecting and seeking never open it, and they dismiss one that opened on its own,
 * unless that "playing" state has held the same reported position long enough to be a frozen end screen.
 * A missing session with the music stream quiet is idle: YouTube left on its home screen.
 * A missing session that is still making sound counts as playing, because some players never
 * publish a session. F1 is never covered. Stopped, paused, and a frozen playhead are ended.
 */
final class PlaybackIdle {
    static final int HOLD = 0;
    static final int OPEN = 1;
    static final int DISMISS = 2;

    /** android.media.session.PlaybackState values. */
    static final int NONE = 0;
    static final int STOPPED = 1;
    static final int PAUSED = 2;
    static final int PLAYING = 3;
    static final int FAST_FORWARDING = 4;
    static final int REWINDING = 5;
    static final int BUFFERING = 6;
    static final int ERROR = 7;
    static final int CONNECTING = 8;
    static final int SKIPPING_TO_PREVIOUS = 9;
    static final int SKIPPING_TO_NEXT = 10;
    static final int SKIPPING_TO_QUEUE_ITEM = 11;

    static final String YOUTUBE_TV = "com.google.android.youtube.tv";
    static final String YOUTUBE = "com.google.android.youtube";
    static final String PLEZY = "com.edde746.plezy";
    static final String PLEX = "com.plexapp.android";
    static final String F1 = "com.formulaone.production";

    /** How long a busy state may keep the same reported position before it counts as stopped. */
    static final long STALL_MS = 45_000L;

    /**
     * Plex art stays off F1. On this set the player holds the screen and audio focus and publishes
     * no media session, so a playhead cannot tell a race from a menu.
     */
    static boolean coverF1 = false;

    private PlaybackIdle() {}

    static boolean watched(String pkg) {
        return YOUTUBE_TV.equals(pkg) || YOUTUBE.equals(pkg) || PLEZY.equals(pkg) || PLEX.equals(pkg)
                || F1.equals(pkg);
    }

    static final class Snap {
        final String pkg;
        final int state;
        /** True when a busy state has not moved its reported position for {@link #STALL_MS}. */
        final boolean stalled;

        Snap(String pkg, int state) {
            this(pkg, state, false);
        }

        Snap(String pkg, int state, boolean stalled) {
            this.pkg = pkg == null ? "" : pkg;
            this.state = state;
            this.stalled = stalled;
        }
    }

    static final class Status {
        final int action;
        final long quietSince;
        /** True when some session is playing, buffering, connecting or seeking. */
        final boolean busy;

        Status(int action, long quietSince, boolean busy) {
            this.action = action;
            this.quietSince = quietSince;
            this.busy = busy;
        }
    }

    static boolean busyState(int state) {
        switch (state) {
            case PLAYING:
            case FAST_FORWARDING:
            case REWINDING:
            case BUFFERING:
            case CONNECTING:
            case SKIPPING_TO_PREVIOUS:
            case SKIPPING_TO_NEXT:
            case SKIPPING_TO_QUEUE_ITEM:
                return true;
            default:
                return false;
        }
    }

    /**
     * The position the player reported, with {@code getPosition}'s extrapolation taken back off.
     * A frozen end screen keeps this number and its update time still while the state stays playing.
     */
    static long rawPosition(int state, long shown, float speed, long updatedAt, long now) {
        long position = Math.max(shown, 0);
        if (state != PLAYING || updatedAt <= 0 || speed == 0f || now <= updatedAt) return position;
        long advanced = (long) (speed * (double) (now - updatedAt));
        if (advanced <= 0 || advanced > position) return position;
        return position - advanced;
    }

    /** A busy state whose reported position has not changed since {@code since}. */
    static boolean frozen(int state, long now, long since) {
        return busyState(state) && since > 0 && now - since >= STALL_MS;
    }

    /**
     * @param reopenAfter do not open again before this uptime. Closing the screensaver starts a fresh wait.
     * @param artUp       the screensaver is already showing, including one opened by hand
     * @param audible     the music stream is active. A picture with no session still sounds like this.
     */
    static Status step(long now, long quietSince, long lastInput, long idleMs, long reopenAfter,
            boolean homeVisible, boolean foregroundKnown, String foreground, boolean autoOpen, boolean artUp,
            boolean audible, List<Snap> sessions) {
        if (idleMs <= 0 || now < 0) return new Status(HOLD, 0, false);
        if (anyBusy(sessions)) return new Status(autoOpen ? DISMISS : HOLD, 0, true);
        if (F1.equals(foreground) && !coverF1) {
            return new Status(autoOpen && artUp ? DISMISS : HOLD, 0, false);
        }
        if (audible && !hasOwnSession(foreground, sessions)) {
            return new Status(autoOpen && artUp ? DISMISS : HOLD, 0, true);
        }
        if (!quietFront(homeVisible, foregroundKnown, foreground, sessions)) return new Status(HOLD, 0, false);
        long since = quietSince == 0 ? now : quietSince;
        long mark = lastInput > since ? lastInput : since;
        if (artUp || autoOpen || now < reopenAfter || now - mark < idleMs) return new Status(HOLD, mark, false);
        return new Status(OPEN, mark, false);
    }

    private static boolean anyBusy(List<Snap> sessions) {
        if (sessions == null) return false;
        for (Snap snap : sessions) {
            if (snap != null && !snap.stalled && busyState(snap.state)) return true;
        }
        return false;
    }

    /** The front app is a watched player and every session of that app is paused, stopped, frozen, or absent. */
    private static boolean quietFront(boolean homeVisible, boolean foregroundKnown, String foreground,
            List<Snap> sessions) {
        if (homeVisible || !foregroundKnown || foreground == null || !watched(foreground)) return false;
        if (sessions == null) return false;
        for (Snap snap : sessions) {
            if (snap == null || !foreground.equals(snap.pkg)) continue;
            if (snap.stalled) continue;
            if (snap.state != PAUSED && snap.state != STOPPED) return false;
        }
        return true;
    }

    private static boolean hasOwnSession(String foreground, List<Snap> sessions) {
        if (foreground == null || sessions == null) return false;
        for (Snap snap : sessions) {
            if (snap != null && foreground.equals(snap.pkg)) return true;
        }
        return false;
    }
}
