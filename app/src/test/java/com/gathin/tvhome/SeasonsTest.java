package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class SeasonsTest {
    private static final long GB = 1024L * 1024L * 1024L;
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);
    private static final Seasons.Words WORDS = new Seasons.Words();
    private static final RequestStatus.Words STATUS = new RequestStatus.Words();
    private static final RequestStatus.Finish CLOCK = seconds -> "9:40 PM";

    private static Seasons.Seerr seerr(int number, int episodes, String airDay) {
        Seasons.Seerr s = new Seasons.Seerr(number);
        s.name = number == 0 ? "Specials" : "Season " + number;
        s.episodes = episodes;
        s.airDay = airDay;
        return s;
    }

    private static List<Seasons.Seerr> blackMirror() {
        // Three seasons on TMDB, plus specials.
        return new ArrayList<>(Arrays.asList(
                seerr(0, 1, "2014-12-16"),
                seerr(1, 3, "2011-12-04"),
                seerr(2, 3, "2013-02-11"),
                seerr(3, 6, "2016-10-21")));
    }

    private static List<Seasons.Row> merge(List<Seasons.Seerr> seerr, List<Seasons.Plex> plex,
                                           List<DownloadStatus.Item> queue) {
        return Seasons.merge(seerr, plex, queue, false, true, 0, TODAY);
    }

    private static DownloadStatus.Item episode(String id, int season, long size, long left, String state) {
        return new DownloadStatus.Item(id, size, left, 600, state, true, season);
    }

    @Test public void plexHasSeasonOneAndSeasonTwoCanBeRequested() {
        List<Seasons.Row> rows = merge(blackMirror(), Collections.singletonList(new Seasons.Plex(1, 3, 0)),
                Collections.emptyList());
        // Specials are left out: Plex has none, and Seerr would not send them with the series.
        assertEquals(3, rows.size());
        assertEquals(1, rows.get(0).number);
        assertEquals(RequestStatus.READY, rows.get(0).state);
        assertTrue(rows.get(0).inPlex());
        assertFalse(rows.get(0).requestable);
        assertEquals(2, rows.get(1).number);
        assertEquals(RequestStatus.NONE, rows.get(1).state);
        assertFalse(rows.get(1).inPlex());
        assertTrue(rows.get(1).requestable);
        assertTrue(rows.get(2).requestable);
        assertEquals("In Plex", Seasons.caption(rows.get(0), WORDS, STATUS));
        assertEquals("Not in Plex", Seasons.caption(rows.get(1), WORDS, STATUS));
        assertEquals("All 3 episodes are in Plex", line(rows.get(0)));
        assertEquals("Not in Plex", line(rows.get(1)));
    }

    @Test public void specialsComeLastWhenPlexHasThem() {
        List<Seasons.Plex> plex = Arrays.asList(new Seasons.Plex(0, 1, 0), new Seasons.Plex(1, 3, 1));
        List<Seasons.Row> rows = merge(blackMirror(), plex, Collections.emptyList());
        assertEquals(4, rows.size());
        assertEquals(1, rows.get(0).number);
        assertEquals(0, rows.get(3).number);
        assertEquals(0, rows.get(3).plexAt);
        assertEquals(1, rows.get(0).plexAt);
        // Specials are never offered as a request.
        assertFalse(rows.get(3).requestable);
        assertEquals("Specials", Seasons.label(0, WORDS));
    }

    @Test public void aSeasonPlexHasPartOfIsPartlyAndCannotBeRequested() {
        List<Seasons.Row> rows = merge(blackMirror(), Collections.singletonList(new Seasons.Plex(3, 4, 0)),
                Collections.emptyList());
        Seasons.Row three = rows.get(2);
        assertEquals(RequestStatus.PARTLY, three.state);
        assertFalse(three.requestable);
        assertEquals("4 of 6", Seasons.caption(three, WORDS, STATUS));
        assertEquals("4 of 6 episodes in Plex", line(three));
    }

    @Test public void plexWithoutSeerrStillListsItsSeasons() {
        List<Seasons.Plex> plex = Arrays.asList(new Seasons.Plex(1, 10, 0), new Seasons.Plex(2, 1, 1));
        List<Seasons.Row> rows = Seasons.merge(Collections.emptyList(), plex, Collections.emptyList(),
                false, false, 0, TODAY);
        assertEquals(2, rows.size());
        assertEquals(RequestStatus.READY, rows.get(0).state);
        assertFalse(rows.get(0).requestable);
        assertEquals("10 episodes in Plex", line(rows.get(0)));
        assertEquals("1 episode in Plex", line(rows.get(1)));
        assertEquals("Season 1", Seasons.heading(rows.get(0), WORDS));
    }

    @Test public void noSeerrKeyMeansNoRequestButton() {
        List<Seasons.Row> rows = Seasons.merge(blackMirror(), Collections.emptyList(), Collections.emptyList(),
                false, false, 0, TODAY);
        for (Seasons.Row row : rows) assertFalse(row.requestable);
    }

    @Test public void aRequestedSeasonShowsWhereItStands() {
        List<Seasons.Seerr> seerr = blackMirror();
        seerr.get(2).request = 1;
        seerr.get(2).media = 2;
        seerr.get(2).who = "TV";
        List<Seasons.Row> rows = merge(seerr, Collections.singletonList(new Seasons.Plex(1, 3, 0)),
                Collections.emptyList());
        Seasons.Row two = rows.get(1);
        assertEquals(RequestStatus.NEEDS_APPROVAL, two.state);
        assertFalse(two.requestable);
        assertEquals("Needs approval", Seasons.caption(two, WORDS, STATUS));
        assertEquals("Requested by TV · Waiting for Sam’s approval",
                Seasons.line(two, "Sam", -1, 0, CLOCK, WORDS, STATUS, TODAY));
        assertTrue(Seasons.busy(rows));
    }

    @Test public void approvedWithNothingFoundAndDeclined() {
        List<Seasons.Seerr> seerr = blackMirror();
        seerr.get(2).request = 2;
        seerr.get(2).media = 3;
        seerr.get(3).request = 3;
        List<Seasons.Row> rows = merge(seerr, Collections.emptyList(), Collections.emptyList());
        assertEquals(RequestStatus.NOT_FOUND, rows.get(1).state);
        assertFalse(rows.get(1).requestable);
        assertEquals("Approved, but nothing to download has been found yet", line(rows.get(1)));
        // A declined season may be asked for again: Seerr does not count a declined request.
        assertEquals(RequestStatus.DECLINED, rows.get(2).state);
        assertTrue(rows.get(2).requestable);
    }

    @Test public void theQueueIsSplitBySeason() {
        List<DownloadStatus.Item> queue = Arrays.asList(
                episode("pack", 2, 6 * GB, 3 * GB, "downloading"),
                episode("pack", 2, 6 * GB, 3 * GB, "downloading"),
                episode("pack", 2, 6 * GB, 3 * GB, "downloading"),
                episode("e1", 3, 2 * GB, 2 * GB, "queued"));
        List<Seasons.Seerr> seerr = blackMirror();
        seerr.get(2).request = 2;
        seerr.get(2).media = 3;
        seerr.get(3).request = 2;
        seerr.get(3).media = 3;
        List<Seasons.Row> rows = merge(seerr, Collections.singletonList(new Seasons.Plex(1, 3, 0)), queue);
        Seasons.Row two = rows.get(1);
        assertEquals(RequestStatus.DOWNLOADING, two.state);
        assertEquals(3, two.totals.episodes);
        assertEquals(6 * GB, two.totals.size);
        assertEquals("Downloading 50%", Seasons.caption(two, WORDS, STATUS));
        assertEquals("Downloading · 3 episodes downloading · 3.0 GB of 6.0 GB · 50% · done about 9:40 PM",
                line(two));
        assertEquals(RequestStatus.QUEUED, rows.get(2).state);
        assertEquals(RequestStatus.READY, rows.get(0).state);
        assertFalse(two.requestable);
    }

    @Test public void moreEpisodesComingForASeasonPlexHasPartOf() {
        List<Seasons.Seerr> seerr = blackMirror();
        seerr.get(3).request = 2;
        seerr.get(3).media = 4;
        List<DownloadStatus.Item> queue = Collections.singletonList(episode("e5", 3, 2 * GB, GB, "downloading"));
        List<Seasons.Row> rows = merge(seerr, Collections.singletonList(new Seasons.Plex(3, 4, 0)), queue);
        Seasons.Row three = rows.get(2);
        assertEquals(RequestStatus.DOWNLOADING, three.state);
        assertTrue(three.inPlex());
        assertTrue(line(three).startsWith("4 of 6 episodes in Plex · Downloading · 1 episode downloading"));
    }

    @Test public void aSeasonNotOutYetSaysWhen() {
        List<Seasons.Seerr> seerr = blackMirror();
        seerr.add(seerr(4, 0, "2027-03-04"));
        List<Seasons.Row> rows = merge(seerr, Collections.emptyList(), Collections.emptyList());
        Seasons.Row four = rows.get(3);
        assertTrue(four.unreleased);
        assertTrue(four.requestable);
        assertEquals("Not out yet", Seasons.caption(four, WORDS, STATUS));
        assertEquals("Not in Plex. Not out yet: airs Mar 4, 2027", line(four));
        // Requested, approved, not out: the request wording takes over.
        four = merge(withRequest(seerr, 4), Collections.emptyList(), Collections.emptyList()).get(3);
        assertEquals(RequestStatus.NOT_OUT, four.state);
        assertEquals("Approved. Not released yet: out Mar 4, 2027", line(four));
    }

    @Test public void fourKCountsItsOwnStatusAndRequests() {
        List<Seasons.Seerr> seerr = blackMirror();
        seerr.get(2).media = 5;
        seerr.get(2).request4k = 0;
        seerr.get(3).request = 0;
        seerr.get(3).request4k = 2;
        seerr.get(3).media4k = 3;
        List<Seasons.Row> hd = Seasons.merge(seerr, Collections.emptyList(), Collections.emptyList(),
                false, true, 0, TODAY);
        List<Seasons.Row> uhd = Seasons.merge(seerr, Collections.emptyList(), Collections.emptyList(),
                true, true, 0, TODAY);
        assertEquals(RequestStatus.READY, hd.get(1).state);
        assertFalse(hd.get(1).requestable);
        assertTrue(uhd.get(1).requestable);
        assertTrue(hd.get(2).requestable);
        assertFalse(uhd.get(2).requestable);
    }

    @Test public void aRemovedSeasonCanBeAskedForAgain() {
        List<Seasons.Seerr> seerr = blackMirror();
        seerr.get(1).media = 7;
        assertTrue(merge(seerr, Collections.emptyList(), Collections.emptyList()).get(0).requestable);
    }

    @Test public void aStalledTitleStallsItsSeasons() {
        List<Seasons.Seerr> seerr = blackMirror();
        seerr.get(2).request = 2;
        List<DownloadStatus.Item> queue = Collections.singletonList(episode("e1", 2, 2 * GB, GB, "downloading"));
        List<Seasons.Row> rows = Seasons.merge(seerr, Collections.emptyList(), queue, false, true, 20, TODAY);
        assertEquals(RequestStatus.STALLED, rows.get(1).state);
    }

    @Test public void busyOnlyWhileSomethingIsOnItsWay() {
        List<Seasons.Row> rows = merge(blackMirror(), Collections.singletonList(new Seasons.Plex(1, 3, 0)),
                Collections.emptyList());
        assertFalse(Seasons.busy(rows));
        assertFalse(Seasons.busy(null));
    }

    @Test public void theOpeningSeasonIsTheFirstUnwatchedOneInPlexThenTheFirstMissing() {
        List<Seasons.Plex> plex = Arrays.asList(new Seasons.Plex(1, 3, 0), new Seasons.Plex(2, 3, 1));
        List<Seasons.Row> rows = merge(blackMirror(), plex, Collections.emptyList());
        assertEquals(1, Seasons.opening(rows, new int[]{1, 1, 0}));
        assertEquals(2, Seasons.opening(rows, new int[]{3, 2, 0}));
        // Everything in Plex watched: the first season Plex lacks.
        assertEquals(3, Seasons.opening(rows, new int[]{3, 3, 0}));
        assertEquals(-1, Seasons.opening(Collections.emptyList(), null));
        assertEquals(2, Seasons.indexOf(rows, 3));
        assertEquals(-1, Seasons.indexOf(rows, 9));
    }

    @Test public void sameSeasonsComparesNumbersOnly() {
        List<Seasons.Row> a = merge(blackMirror(), Collections.emptyList(), Collections.emptyList());
        List<Seasons.Seerr> requested = withRequest(blackMirror(), 2);
        List<Seasons.Row> b = merge(requested, Collections.emptyList(), Collections.emptyList());
        assertTrue(Seasons.sameSeasons(a, b));
        List<Seasons.Row> c = merge(blackMirror(), Collections.singletonList(new Seasons.Plex(0, 1, 0)),
                Collections.emptyList());
        assertFalse(Seasons.sameSeasons(a, c));
    }

    @Test public void headingNamesTheSeasonCountsEpisodesAndGivesTheYear() {
        Seasons.Seerr named = seerr(1, 20, "2005-02-21");
        named.name = "Book One: Water";
        Seasons.Row row = merge(Collections.singletonList(named), Collections.emptyList(),
                Collections.emptyList()).get(0);
        assertEquals("Season 1 · Book One: Water · 20 episodes · 2005", Seasons.heading(row, WORDS));
        Seasons.Row plain = merge(Collections.singletonList(seerr(2, 1, "")), Collections.emptyList(),
                Collections.emptyList()).get(0);
        assertEquals("Season 2 · 1 episode", Seasons.heading(plain, WORDS));
    }

    @Test public void queueRecordsKeepTheirSeasonOnlyForEpisodes() {
        assertEquals(2, new DownloadStatus.Item("a", 1, 1, 1, "queued", true, 2).season);
        assertEquals(-1, new DownloadStatus.Item("a", 1, 1, 1, "queued", false, 2).season);
        assertEquals(-1, new DownloadStatus.Item("a", 1, 1, 1, "queued", true).season);
        assertEquals(-1, new DownloadStatus.Item("a", 1, 1, 1, "queued", true, 5000).season);
    }

    private static List<Seasons.Seerr> withRequest(List<Seasons.Seerr> seerr, int number) {
        for (Seasons.Seerr s : seerr) {
            if (s.number == number) {
                s.request = 2;
                s.media = 3;
            }
        }
        return seerr;
    }

    private static String line(Seasons.Row row) {
        return Seasons.line(row, "", -1, 0, CLOCK, WORDS, STATUS, TODAY);
    }
}
