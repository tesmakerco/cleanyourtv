package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Opens a title in the Plex app (com.plexapp.android) on its details page.
 *
 * Plex 2026.19+ ignores the old {@code plex://server://...} and {@code plex://preplay} links; this form
 * opens the page instead. Checked on the TCL with Plex 2026.22 on 2026-11-20: a movie lands on Resume or
 * Play, an episode on that episode's Watch, a show on its show page. Plex has no outside link that starts
 * playback, so one more press of Select plays it.
 *
 *  - movie or episode: {@code plex://libraries/<server>/unmatched/%2Flibrary%2Fmetadata%2F<key>}
 *  - show:             {@code plex://libraries/<server>/unmatched/tv/%2Flibrary%2Fmetadata%2F<key>}
 */
final class PlexLink {

    static final String PLEX = "com.plexapp.android";

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "plex-link");
        t.setDaemon(true);
        return t;
    });

    private PlexLink() {}

    /** The details-page link, or null when the server id or rating key is not in the expected shape. */
    static String build(String server, String key, boolean show) {
        if (server == null || key == null) return null;
        if (!server.matches("[A-Za-z0-9]{8,64}") || !key.matches("[0-9]{1,12}")) return null;
        return "plex://libraries/" + server + "/unmatched/" + (show ? "tv/" : "")
                + "%2Flibrary%2Fmetadata%2F" + key;
    }

    /**
     * Opens this title in Plex. A Plex hit (continue watching, library) carries its own key. A Seerr title
     * in the library asks Seerr for its Plex rating key first. Anything else opens Plex's own Home.
     */
    static void open(Activity activity, SeerrClient.Hit hit) {
        if (!installed(activity)) {
            Toast.makeText(activity, R.string.plex_missing, Toast.LENGTH_SHORT).show();
            return;
        }
        if (hit == null) {
            launchHome(activity);
            return;
        }
        final String key = ownKey(hit);
        boolean show = key.isEmpty() ? "tv".equals(hit.mediaType) : "show".equals(hit.plexType);
        String known = hit.playServer == null ? "" : hit.playServer;
        EXEC.execute(() -> {
            String server = known.isEmpty() ? PlexClient.serverId(activity) : known;
            String rating = key.isEmpty() ? SeerrClient.plexKey(activity, hit) : key;
            String link = build(server, rating, show);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (link == null) launchHome(activity);
                else start(activity, new Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(PLEX));
            });
        });
    }

    /**
     * The Plex rating key a hit already carries. Continue watching and episodes keep it in playKey.
     * A title from a Home row (recently added, recently released) leaves playKey empty and keeps its
     * movie or show key in markKey. A Seerr title has neither.
     */
    static String ownKey(SeerrClient.Hit hit) {
        if (hit.playKey != null && !hit.playKey.isEmpty()) return hit.playKey;
        boolean fromPlex = hit.plexType != null && !hit.plexType.isEmpty();
        if (fromPlex && hit.markKey != null && !hit.markKey.isEmpty()) return hit.markKey;
        return "";
    }

    private static boolean installed(Activity activity) {
        return activity.getPackageManager().getLaunchIntentForPackage(PLEX) != null;
    }

    private static void launchHome(Activity activity) {
        Intent intent = activity.getPackageManager().getLeanbackLaunchIntentForPackage(PLEX);
        if (intent == null) intent = activity.getPackageManager().getLaunchIntentForPackage(PLEX);
        if (intent != null) start(activity, intent);
    }

    private static void start(Activity activity, Intent intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(activity, R.string.plex_missing, Toast.LENGTH_SHORT).show();
        }
    }
}
