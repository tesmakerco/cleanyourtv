package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class DownloadStatusTest {
    private static final long GB = 1024L * 1024L * 1024L;
    private static final long MB = 1024L * 1024L;

    private static DownloadStatus.Item movie(long size, long left, int seconds, String state) {
        return new DownloadStatus.Item("abc", size, left, seconds, state, false);
    }

    @Test public void nothingInTheQueueSaysRequestedAndWaiting() {
        DownloadStatus.Words words = new DownloadStatus.Words();
        assertEquals(words.waiting, DownloadStatus.line(DownloadStatus.total(new ArrayList<>()), -1, words));
        assertEquals(words.waiting, DownloadStatus.line(DownloadStatus.total(null), -1, words));
    }

    @Test public void aMovieShowsSizePercentSpeedAndTime() {
        DownloadStatus.Totals totals = DownloadStatus.total(Arrays.asList(movie(8 * GB, 6 * GB, 1200, "downloading")));
        assertEquals(25, totals.percent());
        assertEquals("2.0 GB of 8.0 GB · 25% · 5.0 MB/s · 20 min left",
                DownloadStatus.line(totals, 5 * MB, new DownloadStatus.Words()));
    }

    @Test public void aSeasonPackIsCountedOnceForItsBytesAndOncePerEpisode() {
        List<DownloadStatus.Item> items = new ArrayList<>();
        for (int i = 0; i < 3; i++) items.add(new DownloadStatus.Item("pack", 12 * GB, 9 * GB, 600, "downloading", true));
        items.add(new DownloadStatus.Item("single", 2 * GB, 2 * GB, -1, "queued", true));
        DownloadStatus.Totals totals = DownloadStatus.total(items);
        assertEquals(4, totals.episodes);
        assertEquals(14 * GB, totals.size);
        assertEquals(11 * GB, totals.left);
        assertTrue(DownloadStatus.line(totals, -1, new DownloadStatus.Words())
                .startsWith("4 episodes downloading · 3.0 GB of 14.0 GB · 21%"));
    }

    @Test public void packRecordsWithoutAnIdAreStillOneFile() {
        List<DownloadStatus.Item> items = new ArrayList<>();
        for (int i = 0; i < 5; i++) items.add(new DownloadStatus.Item("", 10 * GB, 4 * GB, 60, "downloading", true));
        DownloadStatus.Totals totals = DownloadStatus.total(items);
        assertEquals(5, totals.episodes);
        assertEquals(10 * GB, totals.size);
    }

    @Test public void aFinishedFileWaitsForPlexAndAPausedOneSaysSo() {
        DownloadStatus.Words words = new DownloadStatus.Words();
        assertEquals(words.importing,
                DownloadStatus.line(DownloadStatus.total(Arrays.asList(movie(GB, 0, 0, "completed"))), 0, words));
        String paused = DownloadStatus.line(DownloadStatus.total(Arrays.asList(movie(GB, GB / 2, -1, "paused"))), -1, words);
        assertTrue(paused, paused.endsWith("· paused"));
        String queued = DownloadStatus.line(DownloadStatus.total(Arrays.asList(movie(GB, GB, -1, "queued"))), -1, words);
        assertTrue(queued, queued.endsWith("0% · queued"));
        assertFalse(queued.contains("/s"));
    }

    @Test public void almostDoneIsNinetyNineNotAHundred() {
        assertEquals(99, DownloadStatus.total(Arrays.asList(movie(GB, 10, 1, "downloading"))).percent());
    }

    @Test public void timeSpansWithAndWithoutDays() {
        assertEquals(754, DownloadStatus.seconds("00:12:34"));
        assertEquals(86_400 + 2 * 3600 + 3 * 60 + 4, DownloadStatus.seconds("1.02:03:04"));
        assertEquals(754, DownloadStatus.seconds("00:12:34.5670000"));
        assertEquals(-1, DownloadStatus.seconds(""));
        assertEquals(-1, DownloadStatus.seconds("soon"));
        assertEquals(-1, DownloadStatus.seconds("00:99:00"));
        assertEquals(-1, DownloadStatus.seconds(null));
    }

    @Test public void speedNeedsTwoChangesAndUsesTheTimeLeftUntilThen() {
        DownloadStatus.Speed speed = new DownloadStatus.Speed();
        // First look: only Seerr's own time left is known. 6 GB over 1200 s.
        assertEquals(6 * GB / 1200, speed.observe(6 * GB, 0, 1200));
        // Same number five seconds later: Seerr has not read the queue again.
        assertEquals(6 * GB / 1200, speed.observe(6 * GB, 5_000, 1200));
        // First change: the mark is set, the estimate stays.
        long afterFirst = speed.observe(6 * GB - 300 * MB, 40_000, 1100);
        assertEquals((6 * GB - 300 * MB) / 1100, afterFirst);
        // Second change, 60 s later, 600 MB less: 10 MB a second, measured.
        assertEquals(10 * MB, speed.observe(6 * GB - 900 * MB, 100_000, 1000));
        // No change keeps the measured number.
        assertEquals(10 * MB, speed.observe(6 * GB - 900 * MB, 105_000, 1000));
        // Three minutes with no byte is a stall.
        assertEquals(0, speed.observe(6 * GB - 900 * MB, 300_000, 1000));
    }

    @Test public void speedStartsAgainWhenAnotherFileJoins() {
        DownloadStatus.Speed speed = new DownloadStatus.Speed();
        speed.observe(GB, 0, -1);
        speed.observe(GB - 100 * MB, 60_000, -1);
        assertEquals(100 * MB / 60, speed.observe(GB - 200 * MB, 120_000, -1));
        assertEquals(-1, speed.observe(5 * GB, 125_000, -1));
    }

    @Test public void unitsReadTheWayADownloadClientShowsThem() {
        assertEquals("8.4 GB", DownloadStatus.bytes((long) (8.4 * GB)));
        assertEquals("512 MB", DownloadStatus.bytes(512 * MB));
        assertEquals("480 KB/s", DownloadStatus.rate(480 * 1024));
        assertEquals("40 s", DownloadStatus.duration(40));
        assertEquals("17 min", DownloadStatus.duration(17 * 60));
        assertEquals("2 h 5 min", DownloadStatus.duration(2 * 3600 + 5 * 60));
        assertEquals("3 d", DownloadStatus.duration(3 * 86_400));
    }
}
