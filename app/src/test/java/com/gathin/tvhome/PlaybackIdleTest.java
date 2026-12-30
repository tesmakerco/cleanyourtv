package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class PlaybackIdleTest {
    private static final long IDLE = 15 * 60_000L;

    private static PlaybackIdle.Status at(long now, long quietSince, long lastInput, long reopenAfter,
            boolean home, boolean known, String front, boolean auto, boolean art,
            PlaybackIdle.Snap... snaps) {
        return PlaybackIdle.step(now, quietSince, lastInput, IDLE, reopenAfter, home, known, front, auto, art,
                false, snaps == null ? Collections.emptyList() : Arrays.asList(snaps));
    }

    @Test public void pausedPlayerOpensAfterFifteenQuietMinutes() {
        PlaybackIdle.Snap plex = new PlaybackIdle.Snap(PlaybackIdle.PLEX, PlaybackIdle.PAUSED);
        PlaybackIdle.Status first = at(1_000, 0, 0, 0, false, true, PlaybackIdle.PLEX, false, false, plex);
        assertEquals(PlaybackIdle.HOLD, first.action);
        assertEquals(1_000, first.quietSince);
        PlaybackIdle.Status ready = at(1_000 + IDLE, first.quietSince, 0, 0, false, true, PlaybackIdle.PLEX, false, false, plex);
        assertEquals(PlaybackIdle.OPEN, ready.action);
        PlaybackIdle.Status early = at(1_000 + IDLE - 1, first.quietSince, 0, 0, false, true, PlaybackIdle.PLEX, false, false, plex);
        assertEquals(PlaybackIdle.HOLD, early.action);
    }

    @Test public void stoppedCountsAsEndedForEachWatchedPlayer() {
        for (String pkg : new String[] {PlaybackIdle.YOUTUBE_TV, PlaybackIdle.YOUTUBE, PlaybackIdle.PLEZY, PlaybackIdle.PLEX}) {
            PlaybackIdle.Status status = at(10_000 + IDLE, 10_000, 0, 0, false, true, pkg, false, false,
                    new PlaybackIdle.Snap(pkg, PlaybackIdle.STOPPED));
            assertEquals(pkg, PlaybackIdle.OPEN, status.action);
        }
    }

    @Test public void playingOrBufferingNeverOpensAndDismissesAnAutomaticStill() {
        int[] busy = {PlaybackIdle.PLAYING, PlaybackIdle.BUFFERING, PlaybackIdle.CONNECTING,
                PlaybackIdle.FAST_FORWARDING, PlaybackIdle.REWINDING};
        for (int state : busy) {
            PlaybackIdle.Snap snap = new PlaybackIdle.Snap(PlaybackIdle.YOUTUBE_TV, state);
            PlaybackIdle.Status covered = at(IDLE * 2, 0, 0, 0, false, true, PlaybackIdle.YOUTUBE_TV, false, false, snap);
            assertEquals(PlaybackIdle.HOLD, covered.action);
            assertTrue(covered.busy);
            PlaybackIdle.Status auto = at(IDLE * 2, 5_000, 0, 0, false, true, PlaybackIdle.YOUTUBE_TV, true, true, snap);
            assertEquals(PlaybackIdle.DISMISS, auto.action);
        }
    }

    @Test public void aPlayingEndScreenIsNotTreatedAsEnded() {
        // The session is still PLAYING, which is what an end screen often does. That is not "ended".
        PlaybackIdle.Status status = at(IDLE * 4, 0, 0, 0, false, true, PlaybackIdle.YOUTUBE_TV, false, false,
                new PlaybackIdle.Snap(PlaybackIdle.YOUTUBE_TV, PlaybackIdle.PLAYING));
        assertEquals(PlaybackIdle.HOLD, status.action);
        assertTrue(status.busy);
    }

    @Test public void youtubeHomeWithNoSessionOpensAfterIdle() {
        PlaybackIdle.Status first = at(1_000, 0, 0, 0, false, true, PlaybackIdle.YOUTUBE_TV, false, false);
        assertEquals(PlaybackIdle.HOLD, first.action);
        assertEquals(1_000, first.quietSince);
        PlaybackIdle.Status ready = at(1_000 + IDLE, first.quietSince, 0, 0, false, true, PlaybackIdle.YOUTUBE_TV, false, false);
        assertEquals(PlaybackIdle.OPEN, ready.action);
        assertFalse(ready.busy);
    }

    @Test public void aSilentVanishedSessionKeepsTheStill() {
        PlaybackIdle.Status status = at(IDLE * 4, 10, 0, 0, false, true, PlaybackIdle.YOUTUBE_TV, true, true);
        assertEquals(PlaybackIdle.HOLD, status.action);
        assertFalse(status.busy);
        assertEquals(10, status.quietSince);
    }

    @Test public void sessionlessAudioStaysUncovered() {
        PlaybackIdle.Status held = PlaybackIdle.step(IDLE * 2, 0, 0, IDLE, 0, false, true,
                PlaybackIdle.YOUTUBE_TV, false, false, true, Collections.emptyList());
        assertEquals(PlaybackIdle.HOLD, held.action);
        assertTrue(held.busy);
        PlaybackIdle.Status auto = PlaybackIdle.step(IDLE * 2, 0, 0, IDLE, 0, false, true,
                PlaybackIdle.YOUTUBE_TV, true, true, true, Collections.emptyList());
        assertEquals(PlaybackIdle.DISMISS, auto.action);
    }

    @Test public void f1WithNoSessionStaysUncovered() {
        assertEquals(PlaybackIdle.HOLD, at(IDLE * 2, 0, 0, 0, false, true, PlaybackIdle.F1, false, false).action);
    }

    @Test public void resumeDoesNotDismissAStillOpenedByHand() {
        PlaybackIdle.Status status = at(IDLE, 0, 0, 0, false, true, PlaybackIdle.PLEX, false, true,
                new PlaybackIdle.Snap(PlaybackIdle.PLEX, PlaybackIdle.PLAYING));
        assertEquals(PlaybackIdle.HOLD, status.action);
        assertTrue(status.busy);
    }

    @Test public void interactionRestartsTheWait() {
        PlaybackIdle.Snap paused = new PlaybackIdle.Snap(PlaybackIdle.PLEZY, PlaybackIdle.PAUSED);
        PlaybackIdle.Status status = at(20 * 60_000L, 1_000, 14 * 60_000L, 0, false, true, PlaybackIdle.PLEZY, false, false, paused);
        assertEquals(PlaybackIdle.HOLD, status.action);
        assertEquals(14 * 60_000L, status.quietSince);
    }

    @Test public void unknownOrOtherForegroundDoesNotOpen() {
        PlaybackIdle.Snap paused = new PlaybackIdle.Snap(PlaybackIdle.PLEX, PlaybackIdle.PAUSED);
        assertEquals(PlaybackIdle.HOLD, at(IDLE * 2, 0, 0, 0, false, false, "", false, false, paused).action);
        assertEquals(PlaybackIdle.HOLD, at(IDLE * 2, 0, 0, 0, false, true, "com.android.tv.settings", false, false, paused).action);
        assertEquals(PlaybackIdle.HOLD, at(IDLE * 2, 0, 0, 0, true, true, PlaybackIdle.PLEX, false, false, paused).action);
        assertEquals(PlaybackIdle.HOLD, at(IDLE * 2, 0, 0, 0, false, true, "com.netflix.ninja", false, false,
                new PlaybackIdle.Snap("com.netflix.ninja", PlaybackIdle.PAUSED)).action);
    }

    @Test public void somethingPlayingElsewhereBlocksAPausedPlayer() {
        PlaybackIdle.Status status = at(IDLE * 2, 0, 0, 0, false, true, PlaybackIdle.PLEX, false, false,
                new PlaybackIdle.Snap(PlaybackIdle.PLEX, PlaybackIdle.PAUSED),
                new PlaybackIdle.Snap(PlaybackIdle.YOUTUBE_TV, PlaybackIdle.BUFFERING));
        assertEquals(PlaybackIdle.HOLD, status.action);
        assertTrue(status.busy);
    }

    @Test public void closingItStartsTheWaitOver() {
        PlaybackIdle.Snap paused = new PlaybackIdle.Snap(PlaybackIdle.YOUTUBE_TV, PlaybackIdle.PAUSED);
        long closed = 30 * 60_000L;
        PlaybackIdle.Status held = at(closed + 1_000, 0, 0, closed + IDLE, false, true, PlaybackIdle.YOUTUBE_TV, false, false, paused);
        assertEquals(PlaybackIdle.HOLD, held.action);
        PlaybackIdle.Status again = at(closed + IDLE, closed, 0, closed + IDLE, false, true, PlaybackIdle.YOUTUBE_TV, false, false, paused);
        assertEquals(PlaybackIdle.OPEN, again.action);
    }

    @Test public void anErrorSessionIsNotPausedAndNotPlaying() {
        PlaybackIdle.Status status = at(IDLE * 2, 0, 0, 0, false, true, PlaybackIdle.PLEX, false, false,
                new PlaybackIdle.Snap(PlaybackIdle.PLEX, PlaybackIdle.ERROR));
        assertEquals(PlaybackIdle.HOLD, status.action);
        assertFalse(status.busy);
    }

    @Test public void rawPositionUndoesExtrapolation() {
        long updated = 1_000;
        long now = updated + 10_000;
        assertEquals(333, PlaybackIdle.rawPosition(PlaybackIdle.PLAYING, 10_333, 1f, updated, now));
        assertEquals(500, PlaybackIdle.rawPosition(PlaybackIdle.PAUSED, 500, 0f, updated, now));
        assertEquals(800, PlaybackIdle.rawPosition(PlaybackIdle.PLAYING, 800, 1f, 0, now));
    }

    @Test public void aFrozenPlayheadCountsAsEnded() {
        assertFalse(PlaybackIdle.frozen(PlaybackIdle.PLAYING, 1_000, 1_000));
        assertFalse(PlaybackIdle.frozen(PlaybackIdle.PLAYING, 10_000 + PlaybackIdle.STALL_MS - 1, 10_000));
        assertTrue(PlaybackIdle.frozen(PlaybackIdle.PLAYING, 10_000 + PlaybackIdle.STALL_MS, 10_000));
        assertFalse(PlaybackIdle.frozen(PlaybackIdle.PAUSED, 10_000 + PlaybackIdle.STALL_MS, 10_000));
        PlaybackIdle.Snap frozen = new PlaybackIdle.Snap(PlaybackIdle.YOUTUBE_TV, PlaybackIdle.PLAYING, true);
        PlaybackIdle.Status first = at(1_000, 0, 0, 0, false, true, PlaybackIdle.YOUTUBE_TV, false, false, frozen);
        assertEquals(PlaybackIdle.HOLD, first.action);
        PlaybackIdle.Status status = at(1_000 + IDLE, first.quietSince, 0, 0, false, true, PlaybackIdle.YOUTUBE_TV, false, false, frozen);
        assertEquals(PlaybackIdle.OPEN, status.action);
        assertFalse(status.busy);
    }

    @Test public void f1WithAMovingPlayheadStaysCovered() {
        PlaybackIdle.Status status = at(IDLE * 4, 0, 0, 0, false, true, PlaybackIdle.F1, false, false,
                new PlaybackIdle.Snap(PlaybackIdle.F1, PlaybackIdle.PLAYING));
        assertEquals(PlaybackIdle.HOLD, status.action);
        assertTrue(status.busy);
    }

    @Test public void f1WithoutAUsablePlayheadNeverGetsArt() {
        assertFalse(PlaybackIdle.coverF1);
        PlaybackIdle.Snap paused = new PlaybackIdle.Snap(PlaybackIdle.F1, PlaybackIdle.PAUSED);
        assertEquals(PlaybackIdle.HOLD, at(IDLE * 2, 0, 0, 0, false, true, PlaybackIdle.F1, false, false, paused).action);
        PlaybackIdle.Status auto = at(IDLE * 2, 0, 0, 0, false, true, PlaybackIdle.F1, true, true, paused);
        assertEquals(PlaybackIdle.DISMISS, auto.action);
        PlaybackIdle.Status hand = at(IDLE * 2, 0, 0, 0, false, true, PlaybackIdle.F1, false, true, paused);
        assertEquals(PlaybackIdle.HOLD, hand.action);
    }

    @Test public void f1PausedSessionCanOpenWhenCoverIsAllowed() {
        boolean previous = PlaybackIdle.coverF1;
        PlaybackIdle.coverF1 = true;
        try {
            PlaybackIdle.Snap paused = new PlaybackIdle.Snap(PlaybackIdle.F1, PlaybackIdle.PAUSED);
            PlaybackIdle.Status first = at(1_000, 0, 0, 0, false, true, PlaybackIdle.F1, false, false, paused);
            assertEquals(PlaybackIdle.HOLD, first.action);
            PlaybackIdle.Status ready = at(1_000 + IDLE, first.quietSince, 0, 0, false, true, PlaybackIdle.F1, false, false, paused);
            assertEquals(PlaybackIdle.OPEN, ready.action);
        } finally {
            PlaybackIdle.coverF1 = previous;
        }
    }

    @Test public void idleDisabledNeverOpens() {
        PlaybackIdle.Status status = PlaybackIdle.step(IDLE, 0, 0, 0, 0, false, true, PlaybackIdle.PLEX, false, false,
                false, Collections.singletonList(new PlaybackIdle.Snap(PlaybackIdle.PLEX, PlaybackIdle.PAUSED)));
        assertEquals(PlaybackIdle.HOLD, status.action);
    }
}
