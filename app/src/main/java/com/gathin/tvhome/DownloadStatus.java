package com.gathin.tvhome;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The download line on a title page. Seerr relays the Radarr or Sonarr queue for a title in
 * mediaInfo.downloadStatus: size, sizeLeft, timeLeft and a status word for each queue record.
 * This class adds those up and words the line. No network and no Android classes, so it is unit tested.
 *
 * Seerr has no speed field. Speed is worked out from how far sizeLeft fell between two changes
 * ({@link Speed}); until two changes have been seen it is sizeLeft over the timeLeft Seerr sent.
 */
final class DownloadStatus {
    private DownloadStatus() {}

    /** One queue record. A season pack is several records with the same download id and the same size. */
    static final class Item {
        /** The download client's id for the file. Empty when Seerr sent none. */
        final String id;
        final long size;
        final long left;
        /** Seconds left, or -1 when unknown. */
        final int seconds;
        /** Radarr or Sonarr's word: downloading, queued, paused, delay, completed, warning, failed. */
        final String state;
        final boolean episode;
        /** Season the episode record belongs to, from Sonarr's own episode. -1 for a movie or when unknown. */
        final int season;

        Item(String id, long size, long left, int seconds, String state, boolean episode) {
            this(id, size, left, seconds, state, episode, -1);
        }

        Item(String id, long size, long left, int seconds, String state, boolean episode, int season) {
            this.season = episode && season >= 0 && season < 1000 ? season : -1;
            this.id = id == null ? "" : id;
            this.size = Math.max(0L, size);
            this.left = Math.max(0L, Math.min(left, this.size));
            this.seconds = seconds;
            this.state = state == null ? "" : state.trim().toLowerCase(Locale.ROOT);
            this.episode = episode;
        }
    }

    /** The whole queue for one title. */
    static final class Totals {
        long size;
        long left;
        /** Episode records in the queue. 0 for a movie. */
        int episodes;
        /** Seconds until the slowest file is done, or -1 when no record had a time. */
        int seconds = -1;
        boolean downloading;
        boolean paused;
        boolean failed;

        boolean empty() {
            return size <= 0;
        }

        /** 0 to 100. A file with a few bytes left reads 99, not 100. */
        int percent() {
            if (size <= 0) return 0;
            if (left <= 0) return 100;
            return (int) Math.max(0L, Math.min(99L, (size - left) * 100L / size));
        }
    }

    /** Adds the queue up. A file that carries several episodes is counted once for its bytes. */
    static Totals total(List<Item> items) {
        Totals totals = new Totals();
        if (items == null) return totals;
        Set<String> seen = new HashSet<>();
        for (Item item : items) {
            if (item == null || item.size <= 0) continue;
            if (item.episode) totals.episodes++;
            // Without an id, a movie's records are separate files. Episode records of one size are one pack.
            String key;
            if (!item.id.isEmpty()) key = item.id;
            else if (item.episode) key = "pack/" + item.size + "/" + item.left;
            else key = "file/" + seen.size();
            if (!seen.add(key)) continue;
            totals.size += item.size;
            totals.left += item.left;
            if (item.seconds > totals.seconds) totals.seconds = item.seconds;
            if ("downloading".equals(item.state)) totals.downloading = true;
            else if ("paused".equals(item.state)) totals.paused = true;
            else if ("failed".equals(item.state) || "warning".equals(item.state)) totals.failed = true;
        }
        return totals;
    }

    /** Seconds in a Radarr time span: "00:12:34", or "1.02:03:04" with days. -1 when it is not one. */
    static int seconds(String span) {
        if (span == null) return -1;
        String text = span.trim();
        if (text.isEmpty() || text.length() > 24) return -1;
        long days = 0;
        int dot = text.indexOf('.');
        int colon = text.indexOf(':');
        if (dot > 0 && dot < colon) {
            days = number(text.substring(0, dot));
            text = text.substring(dot + 1);
        }
        String[] parts = text.split(":");
        if (parts.length != 3 || days < 0) return -1;
        long hours = number(parts[0]);
        long minutes = number(parts[1]);
        String secondsText = parts[2];
        int fraction = secondsText.indexOf('.');
        if (fraction >= 0) secondsText = secondsText.substring(0, fraction);
        long secs = number(secondsText);
        if (hours < 0 || minutes < 0 || secs < 0 || minutes > 59 || secs > 59) return -1;
        long total = days * 86_400L + hours * 3_600L + minutes * 60L + secs;
        return total > 30L * 86_400L ? -1 : (int) total;
    }

    private static long number(String digits) {
        if (digits == null || digits.isEmpty() || digits.length() > 6) return -1;
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') return -1;
        }
        return Long.parseLong(digits);
    }

    /** 8.4 GB, 512 MB, 90 KB. Binary units, the way the download client shows them. */
    static String bytes(long value) {
        if (value < 0) value = 0;
        double gb = value / (1024.0 * 1024.0 * 1024.0);
        if (gb >= 1) return String.format(Locale.US, gb >= 100 ? "%.0f GB" : "%.1f GB", gb);
        double mb = value / (1024.0 * 1024.0);
        if (mb >= 1) return String.format(Locale.US, "%.0f MB", mb);
        return String.format(Locale.US, "%.0f KB", value / 1024.0);
    }

    /** 6.2 MB/s, 480 KB/s. */
    static String rate(long bytesPerSecond) {
        if (bytesPerSecond < 0) bytesPerSecond = 0;
        double mb = bytesPerSecond / (1024.0 * 1024.0);
        if (mb >= 1) return String.format(Locale.US, mb >= 100 ? "%.0f MB/s" : "%.1f MB/s", mb);
        return String.format(Locale.US, "%.0f KB/s", bytesPerSecond / 1024.0);
    }

    /** 40 s, 17 min, 2 h 5 min, 3 d. */
    static String duration(int seconds) {
        if (seconds < 60) return Math.max(1, seconds) + " s";
        int minutes = (seconds + 30) / 60;
        if (minutes < 60) return minutes + " min";
        int hours = minutes / 60;
        if (hours >= 48) return (hours / 24) + " d";
        int rest = minutes % 60;
        return rest == 0 ? hours + " h" : hours + " h " + rest + " min";
    }

    /**
     * Bytes per second, from two changes of sizeLeft. Seerr reads the queue about once a minute, so the
     * number moves in steps. The first sample only sets the mark: the moment it was taken says nothing
     * about when Seerr last read the queue.
     */
    static final class Speed {
        private long lastLeft = -1;
        private long lastAt;
        private boolean anchored;
        private long measured = -1;

        /**
         * @param left    bytes left now
         * @param nowMs   a monotonic clock
         * @param seconds Seerr's time left, or -1
         * @return bytes per second, or -1 when nothing can be said yet
         */
        long observe(long left, long nowMs, int seconds) {
            if (lastLeft < 0 || left > lastLeft) {
                // First look, or another file joined the queue: start again.
                lastLeft = left;
                lastAt = nowMs;
                anchored = false;
                measured = -1;
            } else if (left < lastLeft) {
                if (anchored && nowMs > lastAt) measured = (lastLeft - left) * 1000L / (nowMs - lastAt);
                lastLeft = left;
                lastAt = nowMs;
                anchored = true;
            } else if (anchored && nowMs - lastAt > 180_000L) {
                // Three minutes without a byte: stalled.
                measured = 0;
            }
            if (measured >= 0) return measured;
            if (seconds > 0 && left > 0) return left / seconds;
            return -1;
        }
    }

    /** The words the line is built from. The app fills these from its string resources. */
    static final class Words {
        String waiting = "Requested. Waiting for a download to start.";
        String importing = "Downloaded. Waiting to be added to Plex.";
        /** %1$s done, %2$s size, %3$d percent. */
        String progress = "%1$s of %2$s · %3$d%%";
        /** %1$s the time. */
        String left = "%1$s left";
        String oneEpisode = "1 episode downloading";
        /** %1$d the count. */
        String episodes = "%1$d episodes downloading";
        String paused = "paused";
        String queued = "queued";
        String problem = "the download client reports a problem";
    }

    /**
     * One line for the page.
     *
     * @param rate bytes per second from {@link Speed}, or -1
     */
    static String line(Totals totals, long rate, Words words) {
        if (totals == null || totals.empty()) return words.waiting;
        if (totals.left <= 0) return words.importing;
        StringBuilder out = new StringBuilder();
        if (totals.episodes == 1) out.append(words.oneEpisode).append(" · ");
        else if (totals.episodes > 1) {
            out.append(String.format(Locale.US, words.episodes, totals.episodes)).append(" · ");
        }
        out.append(String.format(Locale.US, words.progress,
                bytes(totals.size - totals.left), bytes(totals.size), totals.percent()));
        if (totals.downloading) {
            if (rate >= 0) out.append(" · ").append(rate(rate));
            int seconds = totals.seconds;
            // A measured speed gives a fresher time than the one Seerr sent a minute ago.
            if (rate > 0) seconds = (int) Math.min(30L * 86_400L, totals.left / rate);
            if (seconds > 0) out.append(" · ").append(String.format(Locale.US, words.left, duration(seconds)));
        } else if (totals.failed) {
            out.append(" · ").append(words.problem);
        } else if (totals.paused) {
            out.append(" · ").append(words.paused);
        } else {
            out.append(" · ").append(words.queued);
        }
        return out.toString();
    }
}
