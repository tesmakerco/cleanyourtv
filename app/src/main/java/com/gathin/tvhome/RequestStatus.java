package com.gathin.tvhome;

import java.time.LocalDate;
import java.util.Locale;

/**
 * Where a request stands, in plain words. Everything here comes from Seerr: the request's own status,
 * the title's media status, the release date, and the download queue Seerr relays
 * ({@link DownloadStatus}). No network and no Android classes, so it is unit tested.
 *
 * What Seerr cannot say: why an approved title has no download. "No release exists" and "the search
 * failed" look the same from here, so both are {@link #NOT_FOUND}. A title that is not out yet is told
 * apart by its release date.
 */
final class RequestStatus {
    private RequestStatus() {}

    static final int NONE = 0;
    /** Seerr request status 1: someone with the right has to approve it. */
    static final int NEEDS_APPROVAL = 1;
    static final int DECLINED = 2;
    /** Seerr request status 4: Seerr could not hand the title to Radarr or Sonarr. */
    static final int FAILED = 3;
    /** Approved, nothing in the queue, and the title is out. */
    static final int NOT_FOUND = 4;
    /** Approved, nothing in the queue, and the release date is still ahead. */
    static final int NOT_OUT = 5;
    static final int QUEUED = 6;
    static final int PAUSED = 7;
    static final int DOWNLOADING = 8;
    /** The queue reports a warning or a failure, or no byte has arrived for {@link #STALL_MINUTES}. */
    static final int STALLED = 9;
    static final int IMPORTING = 10;
    /** A series with some episodes in Plex and nothing downloading. */
    static final int PARTLY = 11;
    static final int READY = 12;

    /** Minutes without a byte before a download that claims to be running is called stalled. */
    static final int STALL_MINUTES = 15;

    /**
     * @param request      Seerr request status: 1 pending, 2 approved, 3 declined, 4 failed, 5 completed. 0 unknown.
     * @param media        Seerr media status: 2 pending, 3 processing, 4 partly available, 5 available. 0 unknown.
     * @param totals       the queue, added up
     * @param quietMinutes minutes since the bytes left last changed, 0 when unknown
     * @param unreleased   the release date is after today
     */
    static int of(int request, int media, DownloadStatus.Totals totals, int quietMinutes, boolean unreleased) {
        if (media == 5) return READY;
        if (totals != null && !totals.empty()) {
            if (totals.left <= 0) return IMPORTING;
            if (totals.downloading) return quietMinutes >= STALL_MINUTES ? STALLED : DOWNLOADING;
            if (totals.failed) return STALLED;
            if (totals.paused) return PAUSED;
            return QUEUED;
        }
        if (request == 3) return DECLINED;
        if (request == 4) return FAILED;
        if (request == 1 || (request == 0 && media == 2)) return NEEDS_APPROVAL;
        if (media == 4) return PARTLY;
        if (request == 2 || media == 3) return unreleased ? NOT_OUT : NOT_FOUND;
        return NONE;
    }

    /** True when {@code day} (YYYY-MM-DD, as Seerr sends it) is after {@code today}. False when it is not a date. */
    static boolean unreleased(String day, LocalDate today) {
        LocalDate date = date(day);
        return date != null && today != null && date.isAfter(today);
    }

    static LocalDate date(String day) {
        if (day == null || day.length() < 10) return null;
        try {
            return LocalDate.parse(day.substring(0, 10));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** "Mar 4", or "Mar 4, 2027" when it is another year. Empty when it is not a date. */
    static String day(String day, LocalDate today) {
        LocalDate date = date(day);
        if (date == null) return "";
        String month = date.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.US);
        String text = month + " " + date.getDayOfMonth();
        return today != null && today.getYear() == date.getYear() ? text : text + ", " + date.getYear();
    }

    /**
     * Minutes without progress. {@code prior} is {bytes left, time of the last change}, or null on the
     * first look. Returns the pair to keep: the same one while nothing moved, a new one when it did.
     */
    static long[] step(long[] prior, long left, long now) {
        if (prior == null || prior.length < 2 || prior[0] != left || now < prior[1]) return new long[]{left, now};
        return prior;
    }

    static int quietMinutes(long[] mark, long now) {
        if (mark == null || mark.length < 2 || now <= mark[1]) return 0;
        return (int) Math.min(100_000L, (now - mark[1]) / 60_000L);
    }

    /** The words. The app fills these from its string resources. */
    static final class Words {
        /** %1$s the requester. */
        String by = "Requested by %1$s";
        /** %1$s who approves. */
        String approvalBy = "Waiting for %1$s’s approval";
        String approval = "Waiting for approval";
        String declined = "Declined";
        String failed = "Stuck: Seerr could not send it to the downloader";
        String notFound = "Approved, but nothing to download has been found yet";
        /** %1$s the day. */
        String notOutOn = "Approved. Not released yet: out %1$s";
        String notOut = "Approved. Not released yet";
        String queued = "Queued to download";
        String paused = "Download paused";
        String downloading = "Downloading";
        String stalled = "Stalled";
        /** %1$s a duration. */
        String quiet = "no progress for %1$s";
        String problem = "the downloader reports a problem";
        /** %1$s a clock time or a duration. */
        String done = "done about %1$s";
        String importing = "Downloaded. Being added to Plex";
        String partly = "Some episodes are ready in Plex";
        String ready = "Ready in Plex";
        // Short forms, under a poster.
        String shortApproval = "Needs approval";
        String shortDeclined = "Declined";
        String shortFailed = "Stuck";
        String shortNotFound = "Not found yet";
        String shortNotOut = "Not out yet";
        String shortQueued = "Queued";
        String shortPaused = "Paused";
        String shortDownloading = "Downloading";
        String shortStalled = "Stalled";
        String shortImporting = "Adding to Plex";
        String shortPartly = "Partly ready";
        String shortReady = "Ready";
        DownloadStatus.Words download = new DownloadStatus.Words();
    }

    /** Turns seconds from now into what the line shows after "done about": a clock time, or a duration. */
    interface Finish {
        String at(int secondsFromNow);
    }

    /** Everything one line needs. */
    static final class Facts {
        int state;
        DownloadStatus.Totals totals = new DownloadStatus.Totals();
        /** Bytes per second, or -1. */
        long rate = -1;
        /** Who asked. Empty when Seerr did not say. */
        String who = "";
        /** Who approves. Empty when unknown. */
        String approver = "";
        /** Release day, already worded. Empty when unknown. */
        String releaseDay = "";
        int quietMinutes;
    }

    /** The line on a title page. Empty for {@link #NONE}. */
    static String line(Facts facts, Finish finish, Words words) {
        String text = stateText(facts, finish, words);
        if (text.isEmpty()) return "";
        if (facts.who == null || facts.who.isEmpty() || facts.state == READY || facts.state == PARTLY) return text;
        return String.format(Locale.US, words.by, facts.who) + " · " + text;
    }

    private static String stateText(Facts facts, Finish finish, Words words) {
        DownloadStatus.Totals totals = facts.totals == null ? new DownloadStatus.Totals() : facts.totals;
        switch (facts.state) {
            case NEEDS_APPROVAL:
                return facts.approver == null || facts.approver.isEmpty()
                        ? words.approval : String.format(Locale.US, words.approvalBy, facts.approver);
            case DECLINED:
                return words.declined;
            case FAILED:
                return words.failed;
            case NOT_FOUND:
                return words.notFound;
            case NOT_OUT:
                return facts.releaseDay == null || facts.releaseDay.isEmpty()
                        ? words.notOut : String.format(Locale.US, words.notOutOn, facts.releaseDay);
            case QUEUED:
                return words.queued + " · " + progress(totals, words);
            case PAUSED:
                return words.paused + " · " + progress(totals, words);
            case DOWNLOADING: {
                StringBuilder out = new StringBuilder(words.downloading).append(" · ").append(progress(totals, words));
                if (facts.rate >= 0) out.append(" · ").append(DownloadStatus.rate(facts.rate));
                int seconds = totals.seconds;
                // A measured speed gives a fresher time than the one Seerr sent a minute ago.
                if (facts.rate > 0) seconds = (int) Math.min(30L * 86_400L, totals.left / facts.rate);
                if (seconds > 0) {
                    String when = finish == null ? "" : finish.at(seconds);
                    if (when != null && !when.isEmpty()) {
                        out.append(" · ").append(String.format(Locale.US, words.done, when));
                    } else {
                        out.append(" · ").append(String.format(Locale.US, words.download.left,
                                DownloadStatus.duration(seconds)));
                    }
                }
                return out.toString();
            }
            case STALLED: {
                String why = totals.failed && !totals.downloading ? words.problem
                        : String.format(Locale.US, words.quiet, DownloadStatus.duration(Math.max(1, facts.quietMinutes) * 60));
                return words.stalled + " · " + progress(totals, words) + " · " + why;
            }
            case IMPORTING:
                return words.importing;
            case PARTLY:
                return words.partly;
            case READY:
                return words.ready;
            default:
                return "";
        }
    }

    /** "4 episodes · 2.0 GB of 8.0 GB · 25%". */
    private static String progress(DownloadStatus.Totals totals, Words words) {
        String sizes = String.format(Locale.US, words.download.progress,
                DownloadStatus.bytes(totals.size - totals.left), DownloadStatus.bytes(totals.size), totals.percent());
        if (totals.episodes == 1) return words.download.oneEpisode + " · " + sizes;
        if (totals.episodes > 1) {
            return String.format(Locale.US, words.download.episodes, totals.episodes) + " · " + sizes;
        }
        return sizes;
    }

    /** A few words for under a poster: "Downloading 42%". */
    static String caption(int state, DownloadStatus.Totals totals, Words words) {
        int percent = totals == null ? 0 : totals.percent();
        switch (state) {
            case NEEDS_APPROVAL: return words.shortApproval;
            case DECLINED: return words.shortDeclined;
            case FAILED: return words.shortFailed;
            case NOT_FOUND: return words.shortNotFound;
            case NOT_OUT: return words.shortNotOut;
            case QUEUED: return words.shortQueued;
            case PAUSED: return words.shortPaused + " " + percent + "%";
            case DOWNLOADING: return words.shortDownloading + " " + percent + "%";
            case STALLED: return words.shortStalled + " " + percent + "%";
            case IMPORTING: return words.shortImporting;
            case PARTLY: return words.shortPartly;
            case READY: return words.shortReady;
            default: return "";
        }
    }
}
