package com.gathin.tvhome;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The season strip on a series page. Plex says which seasons can be played and how many episodes each
 * holds. Seerr says which seasons exist (from TMDB), which ones were requested, and what Sonarr is
 * downloading for each. This class puts the two together, one row per season, and words each row.
 * No network and no Android classes, so it is unit tested.
 *
 * Seerr requests whole seasons. A season Plex has only part of cannot be asked for again: Seerr refuses
 * a season it already counts, and Sonarr keeps looking for the rest of a season it monitors.
 */
final class Seasons {
    private Seasons() {}

    /** Seerr's media status for a season that Seerr has never seen, or that was removed. */
    private static final int UNKNOWN = 1;
    private static final int DELETED = 7;

    /** One season as Seerr sees it: TMDB's list on the title, mediaInfo.seasons, and the requests. */
    static final class Seerr {
        final int number;
        String name = "";
        /** Episodes TMDB lists for the season, aired or not. 0 when unknown. */
        int episodes;
        /** YYYY-MM-DD, or empty. */
        String airDay = "";
        /** Seerr media status of the season: 1 unknown, 2 pending, 3 processing, 4 partly, 5 available. */
        int media;
        int media4k;
        /** Newest request that names this season: 1 pending, 2 approved, 3 declined, 4 failed, 5 done. */
        int request;
        int request4k;
        /** Who sent that request. Empty when none. */
        String who = "";
        String who4k = "";

        Seerr(int number) {
            this.number = number;
        }
    }

    /** One season Plex holds. {@code at} is the caller's index into its own list of Plex seasons. */
    static final class Plex {
        final int number;
        final int episodes;
        final int at;

        Plex(int number, int episodes, int at) {
            this.number = number;
            this.episodes = Math.max(0, episodes);
            this.at = at;
        }
    }

    /** One chip on the strip. */
    static final class Row {
        int number;
        String name = "";
        /** Episodes TMDB lists. 0 when unknown. */
        int total;
        /** Episodes in Plex. 0 when Plex does not have the season. */
        int inPlex;
        /** Index into the caller's Plex list, or -1 when Plex does not have the season. */
        int plexAt = -1;
        String airDay = "";
        /** A {@link RequestStatus} state. */
        int state = RequestStatus.NONE;
        DownloadStatus.Totals totals = new DownloadStatus.Totals();
        String who = "";
        /** Request shows for this season: Seerr knows it, Plex has none of it, and nothing is asked yet. */
        boolean requestable;
        boolean unreleased;

        boolean inPlex() {
            return plexAt >= 0;
        }
    }

    /**
     * @param seerr      Seerr's seasons for the title. Empty when Seerr does not know the title.
     * @param plex       Plex's seasons. Empty when Plex does not have the show or did not answer.
     * @param queue      the Sonarr queue Seerr relays, records carrying their season
     * @param ultra      the picked quality is 4K: the 4K status and requests count
     * @param canRequest Seerr is set up and knows this title by its TMDB id
     * @param quiet      minutes the whole title's queue has not moved
     * @param today      for "not out yet"
     */
    static List<Row> merge(List<Seerr> seerr, List<Plex> plex, List<DownloadStatus.Item> queue,
                           boolean ultra, boolean canRequest, int quiet, LocalDate today) {
        Map<Integer, Seerr> fromSeerr = new TreeMap<>();
        if (seerr != null) {
            for (Seerr one : seerr) {
                if (one != null && one.number >= 0 && one.number < 1000) fromSeerr.put(one.number, one);
            }
        }
        Map<Integer, Plex> fromPlex = new TreeMap<>();
        if (plex != null) {
            for (Plex one : plex) {
                if (one != null && one.number >= 0 && one.number < 1000 && !fromPlex.containsKey(one.number)) {
                    fromPlex.put(one.number, one);
                }
            }
        }
        List<Integer> numbers = new ArrayList<>();
        for (Integer number : fromSeerr.keySet()) {
            // Specials only when Plex has some. Seerr leaves them out of a whole-series request too.
            if (number > 0 || fromPlex.containsKey(number)) numbers.add(number);
        }
        for (Integer number : fromPlex.keySet()) {
            if (!numbers.contains(number)) numbers.add(number);
        }
        Collections.sort(numbers);
        // Specials go last, so the strip starts on season 1.
        if (!numbers.isEmpty() && numbers.get(0) == 0) numbers.add(numbers.remove(0));

        List<Row> rows = new ArrayList<>();
        for (int number : numbers) {
            Seerr s = fromSeerr.get(number);
            Plex p = fromPlex.get(number);
            Row row = new Row();
            row.number = number;
            if (s != null) {
                row.name = s.name == null ? "" : s.name;
                row.total = Math.max(0, s.episodes);
                row.airDay = s.airDay == null ? "" : s.airDay;
            }
            if (p != null) {
                row.inPlex = p.episodes;
                row.plexAt = p.at;
            }
            List<DownloadStatus.Item> mine = new ArrayList<>();
            if (queue != null) {
                for (DownloadStatus.Item item : queue) {
                    if (item != null && item.season == number) mine.add(item);
                }
            }
            row.totals = DownloadStatus.total(mine);
            row.unreleased = RequestStatus.unreleased(row.airDay, today);
            int media = s == null ? 0 : (ultra ? s.media4k : s.media);
            int request = s == null ? 0 : (ultra ? s.request4k : s.request);
            String who = s == null ? "" : (ultra ? s.who4k : s.who);
            row.who = who == null ? "" : who;
            int state = RequestStatus.of(request, media, row.totals, quiet, row.unreleased);
            if (p != null && row.totals.empty()) {
                // Plex is the one that plays it, so Plex says whether it is all there.
                state = row.total > 0 && row.inPlex < row.total ? RequestStatus.PARTLY : RequestStatus.READY;
            }
            row.state = state;
            boolean asked = request == 1 || request == 2 || request == 4 || request == 5;
            boolean known = media == 0 || media == UNKNOWN || media == DELETED;
            row.requestable = canRequest && s != null && number > 0 && p == null && known && !asked
                    && row.totals.empty();
            rows.add(row);
        }
        return rows;
    }

    /** True while some season is on its way: the page keeps asking Seerr how it is going. */
    static boolean busy(List<Row> rows) {
        if (rows == null) return false;
        for (Row row : rows) {
            if (row == null) continue;
            switch (row.state) {
                case RequestStatus.NEEDS_APPROVAL:
                case RequestStatus.NOT_FOUND:
                case RequestStatus.NOT_OUT:
                case RequestStatus.QUEUED:
                case RequestStatus.PAUSED:
                case RequestStatus.DOWNLOADING:
                case RequestStatus.STALLED:
                case RequestStatus.IMPORTING:
                    return true;
                default:
                    break;
            }
        }
        return false;
    }

    /** True when the rows have the same seasons in the same order, so the strip can be relabelled in place. */
    static boolean sameSeasons(List<Row> a, List<Row> b) {
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i).number != b.get(i).number) return false;
        }
        return true;
    }

    /**
     * The season a page opens on: the first one Plex has that is not watched all through, then the
     * first one Plex does not have, then the first season.
     *
     * @param watched watched state per row, as Plex gives it (3 means all watched), or null
     */
    static int opening(List<Row> rows, int[] watched) {
        if (rows == null || rows.isEmpty()) return -1;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            int seen = watched != null && i < watched.length ? watched[i] : 0;
            if (row.number > 0 && row.inPlex() && seen < 3) return row.number;
        }
        for (Row row : rows) {
            if (row.number > 0 && !row.inPlex()) return row.number;
        }
        return rows.get(0).number;
    }

    /** Index of the season in the rows, or -1. */
    static int indexOf(List<Row> rows, int number) {
        if (rows == null) return -1;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).number == number) return i;
        }
        return -1;
    }

    /** The words. The app fills these from its string resources. */
    static final class Words {
        /** %1$d the season. */
        String season = "Season %1$d";
        String specials = "Specials";
        String inPlex = "In Plex";
        /** %1$d in Plex, %2$d in the season. Under a chip. */
        String someOf = "%1$d of %2$d";
        String missing = "Not in Plex";
        String notOut = "Not out yet";
        /** %1$d the count. */
        String allIn = "All %1$d episodes are in Plex";
        /** %1$d the count. */
        String countIn = "%1$d episodes in Plex";
        String oneIn = "1 episode in Plex";
        /** %1$d in Plex, %2$d in the season. */
        String partIn = "%1$d of %2$d episodes in Plex";
        /** %1$s the day. */
        String airsOn = "Not in Plex. Not out yet: airs %1$s";
        /** %1$d the count. */
        String episodes = "%1$d episodes";
        String oneEpisode = "1 episode";
    }

    /** "Season 2", or "Specials". */
    static String label(int number, Words words) {
        return number == 0 ? words.specials : String.format(Locale.US, words.season, number);
    }

    /** "Season 2 · The Name · 10 episodes · 2016". A name that only repeats the label is left out. */
    static String heading(Row row, Words words) {
        StringBuilder out = new StringBuilder(label(row.number, words));
        String name = row.name == null ? "" : row.name.trim();
        if (!name.isEmpty() && !name.equalsIgnoreCase(out.toString()) && name.length() <= 60) {
            out.append(" · ").append(name);
        }
        if (row.total == 1) out.append(" · ").append(words.oneEpisode);
        else if (row.total > 1) out.append(" · ").append(String.format(Locale.US, words.episodes, row.total));
        LocalDate date = RequestStatus.date(row.airDay);
        if (date != null) out.append(" · ").append(date.getYear());
        return out.toString();
    }

    /** A few words under the chip: In Plex, 6 of 10, Not in Plex, Downloading 42%. */
    static String caption(Row row, Words words, RequestStatus.Words status) {
        switch (row.state) {
            case RequestStatus.READY:
                return words.inPlex;
            case RequestStatus.PARTLY:
                if (row.inPlex() && row.total > 0) {
                    return String.format(Locale.US, words.someOf, row.inPlex, row.total);
                }
                return status.shortPartly;
            case RequestStatus.NONE:
                return row.unreleased ? words.notOut : words.missing;
            default:
                return RequestStatus.caption(row.state, row.totals, status);
        }
    }

    /**
     * The line under the strip, for the season the strip is on.
     *
     * @param approver who approves a pending request, or empty
     * @param rate     bytes per second for this season's download, or -1
     */
    static String line(Row row, String approver, long rate, int quiet, RequestStatus.Finish finish,
                       Words words, RequestStatus.Words status, LocalDate today) {
        String plex = plexPart(row, words);
        switch (row.state) {
            case RequestStatus.READY:
            case RequestStatus.PARTLY:
                return plex.isEmpty() ? (row.state == RequestStatus.READY ? status.ready : status.partly) : plex;
            case RequestStatus.NONE:
                if (row.unreleased) {
                    String day = RequestStatus.day(row.airDay, today);
                    if (!day.isEmpty()) return String.format(Locale.US, words.airsOn, day);
                    return words.missing + ". " + words.notOut;
                }
                return words.missing;
            default: {
                RequestStatus.Facts facts = new RequestStatus.Facts();
                facts.state = row.state;
                facts.totals = row.totals;
                facts.rate = rate;
                facts.who = row.who;
                facts.approver = approver == null ? "" : approver;
                facts.releaseDay = RequestStatus.day(row.airDay, today);
                facts.quietMinutes = quiet;
                String text = RequestStatus.line(facts, finish, status);
                // More episodes on the way for a season Plex has part of: say both.
                return plex.isEmpty() ? text : plex + " · " + text;
            }
        }
    }

    /** What Plex holds of the season, or empty when it holds none. */
    private static String plexPart(Row row, Words words) {
        if (!row.inPlex() || row.inPlex <= 0) return "";
        if (row.total > 0 && row.inPlex >= row.total) return String.format(Locale.US, words.allIn, row.inPlex);
        if (row.total > 0) return String.format(Locale.US, words.partIn, row.inPlex, row.total);
        return row.inPlex == 1 ? words.oneIn : String.format(Locale.US, words.countIn, row.inPlex);
    }
}
