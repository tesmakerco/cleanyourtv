package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.LocalDate;
import java.util.Arrays;

public class RequestStatusTest {
    private static final long GB = 1024L * 1024L * 1024L;
    private static final long MB = 1024L * 1024L;
    private static final DownloadStatus.Totals EMPTY = new DownloadStatus.Totals();

    private static DownloadStatus.Totals queue(long size, long left, int seconds, String state) {
        return DownloadStatus.total(Arrays.asList(new DownloadStatus.Item("a", size, left, seconds, state, false)));
    }

    @Test public void aPendingRequestWaitsForApproval() {
        assertEquals(RequestStatus.NEEDS_APPROVAL, RequestStatus.of(1, 2, EMPTY, 0, false));
        // No request record, only the media status: still waiting.
        assertEquals(RequestStatus.NEEDS_APPROVAL, RequestStatus.of(0, 2, EMPTY, 0, false));
    }

    @Test public void approvedWithNothingInTheQueueIsNotFoundOrNotOutYet() {
        assertEquals(RequestStatus.NOT_FOUND, RequestStatus.of(2, 3, EMPTY, 0, false));
        assertEquals(RequestStatus.NOT_OUT, RequestStatus.of(2, 3, EMPTY, 0, true));
    }

    @Test public void declinedAndFailedAreTheirOwnStates() {
        assertEquals(RequestStatus.DECLINED, RequestStatus.of(3, 1, EMPTY, 0, false));
        assertEquals(RequestStatus.FAILED, RequestStatus.of(4, 3, EMPTY, 0, false));
    }

    @Test public void theQueueDecidesDownloadingStalledPausedQueuedImporting() {
        assertEquals(RequestStatus.DOWNLOADING, RequestStatus.of(2, 3, queue(8 * GB, 6 * GB, 600, "downloading"), 3, false));
        assertEquals(RequestStatus.STALLED, RequestStatus.of(2, 3, queue(8 * GB, 6 * GB, 600, "downloading"), 15, false));
        assertEquals(RequestStatus.STALLED, RequestStatus.of(2, 3, queue(8 * GB, 6 * GB, -1, "warning"), 0, false));
        assertEquals(RequestStatus.STALLED, RequestStatus.of(2, 3, queue(8 * GB, 6 * GB, -1, "failed"), 0, false));
        assertEquals(RequestStatus.PAUSED, RequestStatus.of(2, 3, queue(8 * GB, 6 * GB, -1, "paused"), 500, false));
        assertEquals(RequestStatus.QUEUED, RequestStatus.of(2, 3, queue(8 * GB, 8 * GB, -1, "queued"), 500, false));
        assertEquals(RequestStatus.IMPORTING, RequestStatus.of(2, 3, queue(8 * GB, 0, 0, "completed"), 0, false));
    }

    @Test public void availableIsReadyWhateverElseIsSaid() {
        assertEquals(RequestStatus.READY, RequestStatus.of(2, 5, EMPTY, 0, false));
        assertEquals(RequestStatus.READY, RequestStatus.of(5, 5, EMPTY, 0, true));
        assertEquals(RequestStatus.PARTLY, RequestStatus.of(2, 4, EMPTY, 0, false));
        assertEquals(RequestStatus.NONE, RequestStatus.of(0, 0, EMPTY, 0, false));
    }

    @Test public void releaseDates() {
        LocalDate today = LocalDate.of(2026, 11, 28);
        assertTrue(RequestStatus.unreleased("2026-12-18", today));
        assertFalse(RequestStatus.unreleased("2026-11-28", today));
        assertFalse(RequestStatus.unreleased("", today));
        assertFalse(RequestStatus.unreleased("soon", today));
        assertTrue(RequestStatus.unreleased("2027-03-04T00:00:00.000Z", today));
        assertEquals("Dec 18", RequestStatus.day("2026-12-18", today));
        assertEquals("Mar 4, 2027", RequestStatus.day("2027-03-04", today));
        assertEquals("", RequestStatus.day("2027-13-40", today));
    }

    @Test public void noProgressIsCountedFromTheLastChange() {
        long[] first = RequestStatus.step(null, 6 * GB, 1_000_000L);
        assertEquals(0, RequestStatus.quietMinutes(first, 1_000_000L));
        long[] same = RequestStatus.step(first, 6 * GB, 1_000_000L + 20 * 60_000L);
        assertSame(first, same);
        assertEquals(20, RequestStatus.quietMinutes(same, 1_000_000L + 20 * 60_000L));
        long[] moved = RequestStatus.step(same, 5 * GB, 1_000_000L + 21 * 60_000L);
        assertEquals(0, RequestStatus.quietMinutes(moved, 1_000_000L + 21 * 60_000L));
        // A clock that went backwards starts the count again.
        assertEquals(0, RequestStatus.quietMinutes(RequestStatus.step(moved, 5 * GB, 5L), 5L));
    }

    private static RequestStatus.Facts facts(int state, DownloadStatus.Totals totals) {
        RequestStatus.Facts facts = new RequestStatus.Facts();
        facts.state = state;
        facts.totals = totals;
        facts.who = "Alex";
        facts.approver = "Sam";
        return facts;
    }

    @Test public void theLineSaysWhoAskedAndWhereItStands() {
        RequestStatus.Words words = new RequestStatus.Words();
        assertEquals("Requested by Alex · Waiting for Sam’s approval",
                RequestStatus.line(facts(RequestStatus.NEEDS_APPROVAL, EMPTY), null, words));
        RequestStatus.Facts unknown = facts(RequestStatus.NEEDS_APPROVAL, EMPTY);
        unknown.who = "";
        unknown.approver = "";
        assertEquals("Waiting for approval", RequestStatus.line(unknown, null, words));
        assertEquals("Requested by Alex · Approved, but nothing to download has been found yet",
                RequestStatus.line(facts(RequestStatus.NOT_FOUND, EMPTY), null, words));
        RequestStatus.Facts later = facts(RequestStatus.NOT_OUT, EMPTY);
        later.releaseDay = "Dec 18";
        assertEquals("Requested by Alex · Approved. Not released yet: out Dec 18", RequestStatus.line(later, null, words));
        assertEquals("Ready in Plex", RequestStatus.line(facts(RequestStatus.READY, EMPTY), null, words));
        assertEquals("", RequestStatus.line(facts(RequestStatus.NONE, EMPTY), null, words));
    }

    @Test public void downloadingShowsPercentSpeedAndAFinishTime() {
        RequestStatus.Words words = new RequestStatus.Words();
        RequestStatus.Facts facts = facts(RequestStatus.DOWNLOADING, queue(8 * GB, 6 * GB, 1200, "downloading"));
        facts.rate = 5 * MB;
        assertEquals("Requested by Alex · Downloading · 2.0 GB of 8.0 GB · 25% · 5.0 MB/s · done about 9:40 PM",
                RequestStatus.line(facts, seconds -> "9:40 PM", words));
        // No clock (more than a day away): how long is left instead.
        assertTrue(RequestStatus.line(facts, seconds -> "", words).endsWith("5.0 MB/s · 20 min left"));
    }

    @Test public void stalledSaysWhy() {
        RequestStatus.Words words = new RequestStatus.Words();
        RequestStatus.Facts quiet = facts(RequestStatus.STALLED, queue(8 * GB, 6 * GB, 1200, "downloading"));
        quiet.quietMinutes = 40;
        assertEquals("Requested by Alex · Stalled · 2.0 GB of 8.0 GB · 25% · no progress for 40 min",
                RequestStatus.line(quiet, null, words));
        RequestStatus.Facts warned = facts(RequestStatus.STALLED, queue(8 * GB, 6 * GB, -1, "warning"));
        assertTrue(RequestStatus.line(warned, null, words).endsWith("25% · the downloader reports a problem"));
    }

    @Test public void captionsAreAFewWords() {
        RequestStatus.Words words = new RequestStatus.Words();
        assertEquals("Needs approval", RequestStatus.caption(RequestStatus.NEEDS_APPROVAL, EMPTY, words));
        assertEquals("Downloading 25%", RequestStatus.caption(RequestStatus.DOWNLOADING, queue(8 * GB, 6 * GB, 1, "downloading"), words));
        assertEquals("Stalled 25%", RequestStatus.caption(RequestStatus.STALLED, queue(8 * GB, 6 * GB, 1, "warning"), words));
        assertEquals("Ready", RequestStatus.caption(RequestStatus.READY, EMPTY, words));
        assertEquals("", RequestStatus.caption(RequestStatus.NONE, EMPTY, words));
    }
}
