package com.gathin.tvhome;

import java.util.List;

/**
 * One Plex backdrop and the words that already came with it.
 * The detail line is the summary, otherwise the tagline, otherwise the studio, rating and genres
 * joined as they are. Nothing is added that was not in those fields.
 */
final class ArtStill {
    final String path;
    final String title;
    final String year;
    final String detail;

    ArtStill(String path, String title, String year, String detail) {
        this.path = path == null ? "" : path;
        this.title = title == null ? "" : title;
        this.year = year == null ? "" : year;
        this.detail = detail == null ? "" : detail;
    }

    /** A library art route. Rejects anything that could carry a query or a token. */
    static boolean artPath(String path) {
        if (path == null || path.length() < 8 || path.length() > 180 || !path.startsWith("/library/")) return false;
        if (path.indexOf("..") >= 0 || path.indexOf(' ') >= 0 || path.indexOf('?') >= 0) return false;
        if (path.indexOf('#') >= 0 || path.indexOf('%') >= 0) return false;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '/' || c == '_' || c == '-' || c == '.';
            if (!ok) return false;
        }
        return true;
    }

    /** Four-digit year from Plex's year, or from originallyAvailableAt. Empty when neither is a real year. */
    static String yearOf(int year, String originallyAvailableAt) {
        if (year >= 1888 && year <= 2100) return Integer.toString(year);
        if (originallyAvailableAt == null || originallyAvailableAt.length() < 4) return "";
        for (int i = 0; i < 4; i++) {
            char c = originallyAvailableAt.charAt(i);
            if (c < '0' || c > '9') return "";
        }
        if (originallyAvailableAt.length() > 4 && originallyAvailableAt.charAt(4) != '-') return "";
        int parsed;
        try {
            parsed = Integer.parseInt(originallyAvailableAt.substring(0, 4));
        } catch (NumberFormatException e) {
            return "";
        }
        return parsed >= 1888 && parsed <= 2100 ? Integer.toString(parsed) : "";
    }

    /**
     * Summary, otherwise tagline, otherwise the other fields separated by a dot.
     * An empty result means the overlay shows title and year only.
     */
    static String detailOf(String summary, String tagline, String studio, String contentRating, List<String> genres) {
        String prose = clip(summary);
        if (!prose.isEmpty()) return prose;
        prose = clip(tagline);
        if (!prose.isEmpty()) return prose;
        StringBuilder line = new StringBuilder();
        add(line, clean(studio));
        add(line, clean(contentRating));
        add(line, genresOf(genres));
        return line.toString();
    }

    /** Collapse whitespace and drop control characters. Empty when nothing readable is left. */
    static String clean(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder out = new StringBuilder(raw.length());
        boolean space = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                space = out.length() > 0;
                continue;
            }
            if (c < 0x20 || c == 0x7F) continue;
            if (space) out.append(' ');
            space = false;
            out.append(c);
        }
        return out.toString().trim();
    }

    private static String genresOf(List<String> genres) {
        if (genres == null || genres.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        int used = 0;
        for (String genre : genres) {
            if (used == 3) break;
            String one = clean(genre);
            if (one.isEmpty()) continue;
            if (one.length() > 40) one = one.substring(0, 40).trim();
            if (one.isEmpty()) continue;
            if (out.length() > 0) out.append(", ");
            out.append(one);
            used++;
        }
        return out.toString();
    }

    private static void add(StringBuilder line, String bit) {
        if (bit == null || bit.isEmpty()) return;
        if (line.length() > 0) line.append(" · ");
        line.append(bit);
    }

    /** Keep a long summary inside the overlay. Cut on a word. No words are added. */
    private static String clip(String raw) {
        String text = clean(raw);
        if (text.length() <= 280) return text;
        int cut = text.lastIndexOf(' ', 280);
        if (cut < 200) cut = 280;
        return text.substring(0, cut).trim();
    }
}
