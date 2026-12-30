package com.gathin.tvhome;

import java.util.Locale;

/**
 * Which Plex libraries the launcher may show. A personal library (Home Videos, "Other Videos",
 * home movies) is never a wallpaper, an idle still, a Home row, or a continue-watching poster.
 *
 * Plex gives such a library type "movie" like any film library. What marks it is the agent:
 * "none" (com.plexapp.agents.none, tv.plex.agents.none), which is Plex's "Personal Media".
 * The name is checked as well, so a home-video library set up with a film agent is still left out.
 * Every place that picks a library or a library item goes through here.
 */
final class PlexLibraries {
    private PlexLibraries() {}

    /** True for a library that holds personal films. Type is kept for the caller's own movie or show check. */
    static boolean personal(String agent, String title) {
        if (noneAgent(agent)) return true;
        String name = title == null ? "" : title.toLowerCase(Locale.ROOT).replace('-', ' ').trim();
        return name.contains("home video") || name.contains("home movie")
                || name.contains("other video") || name.contains("personal")
                || name.contains("family video");
    }

    /**
     * True for one item that came from a personal library, read from its guid
     * (com.plexapp.agents.none://..., tv.plex.agents.none://...). Catches an item that reaches the
     * launcher through a hub, where the library list was not asked for.
     */
    static boolean personalItem(String guid) {
        if (guid == null) return false;
        int at = guid.indexOf("://");
        return at > 0 && noneAgent(guid.substring(0, at));
    }

    private static boolean noneAgent(String agent) {
        if (agent == null) return false;
        String value = agent.toLowerCase(Locale.ROOT).trim();
        return value.equals("none") || value.endsWith(".agents.none") || value.endsWith(".none");
    }
}
