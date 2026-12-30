package com.gathin.tvhome;

import java.util.ArrayList;
import java.util.List;

/**
 * The people behind a title: directors and creators, then writers, then the composer. One entry for each person,
 * with every job they had, so a writer-director is one card that opens one page.
 */
final class Crew {
    static final class One {
        final int id;
        final String name;
        final String photo;
        String jobs;

        One(int id, String name, String jobs, String photo) {
            this.id = id;
            this.name = name;
            this.jobs = jobs;
            this.photo = photo == null ? "" : photo;
        }
    }

    private static final int CAP = 3;
    private final List<One> lead = new ArrayList<>(), writers = new ArrayList<>(), music = new ArrayList<>();

    /** {@code job} is TMDB's word for it. A job this page does not show is dropped. */
    void add(int id, String name, String job, String photo) {
        String clean = name == null ? "" : name.trim();
        if (id <= 0 || clean.isEmpty() || clean.length() > 48 || job == null) return;
        List<One> group;
        String word;
        switch (job) {
            case "Director":
            case "Creator":
                group = lead;
                word = job;
                break;
            case "Writer":
            case "Screenplay":
                group = writers;
                word = "Writer";
                break;
            case "Original Music Composer":
                group = music;
                word = "Music";
                break;
            default:
                return;
        }
        for (List<One> known : List.of(lead, writers, music)) {
            for (One one : known) {
                if (one.id != id) continue;
                if (!List.of(one.jobs.split(", ")).contains(word)) {
                    one.jobs = group == lead ? word + ", " + one.jobs : one.jobs + ", " + word;
                    if (group == lead && known != lead && lead.size() < CAP) {
                        known.remove(one);
                        lead.add(one);
                    }
                }
                return;
            }
        }
        if (group.size() < (group == music ? 1 : CAP)) group.add(new One(id, clean, word, photo));
    }

    boolean led() {
        return !lead.isEmpty();
    }

    List<One> list() {
        List<One> all = new ArrayList<>(lead);
        all.addAll(writers);
        all.addAll(music);
        return all;
    }
}
