package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Continue watching from the Plex server named in config.xml (plex_url). The token stays in private prefs
 * and is sent only as a header. It is never put on a URL or written to a log.
 */
final class PlexClient {
    private static final String TAG = "PlexRow";
    private static final String PREFS = "tv_plex";
    private static final String TOKEN = "token";
    /** plex_url from config.xml, set the first time the token is read. Every request reads the token first. */
    static volatile String base = "";
    private static final int TAKE = 12;
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "plex");
        thread.setDaemon(true);
        return thread;
    });

    /** null when the row should be left out. */
    interface RowCb {
        void onRow(SeerrClient.Row row);
    }

    private PlexClient() {}

    static boolean ready(Context context) {
        return !token(context).isEmpty();
    }

    static void continueWatching(Activity activity, RowCb cb) {
        EXEC.execute(() -> {
            SeerrClient.Row row = null;
            try {
                row = load(activity);
            } catch (Exception e) {
                row = null;
                note(e);
            }
            SeerrClient.Row done = row;
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) cb.onRow(done);
            });
        });
    }

    /** Continue watching, then a few library rows. Empty when Plex is not signed in. */
    interface HomeCb {
        void onRows(List<SeerrClient.Row> rows);
    }

    static void home(Activity activity, HomeCb cb) {
        EXEC.execute(() -> {
            List<SeerrClient.Row> rows = new ArrayList<>();
            try {
                rows = buildHome(activity);
            } catch (Exception e) {
                note(e);
            }
            List<SeerrClient.Row> done = rows;
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) cb.onRows(done);
            });
        });
    }

    /** One later page of a home row. {@code index} is 1-based, the same as {@link RowPager}. */
    static void page(Activity activity, String query, int index, RowPager.Cb cb) {
        if (activity == null || cb == null) return;
        EXEC.execute(() -> {
            RowPager.Batch batch = new RowPager.Batch(null, false);
            String error = null;
            try {
                String secret = token(activity);
                if (secret.isEmpty() || query == null || query.isEmpty()) {
                    error = "off";
                } else {
                    int start = Math.max(0, index - 1) * HOME_TAKE;
                    Window got = window(secret, query, start, HOME_TAKE);
                    try {
                        SeerrClient.fillPosters(activity, got.hits);
                    } catch (Exception e) {
                        note(e);
                    }
                    batch = new RowPager.Batch(got.hits, got.more);
                    Log.i(TAG, "n" + got.hits.size());
                }
            } catch (Exception e) {
                note(e);
                error = "failed";
            }
            RowPager.Batch done = batch;
            String why = error;
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) cb.onBatch(done, why);
            });
        });
    }

    private static final int HOME_TAKE = 12;

    private static List<SeerrClient.Row> buildHome(Activity activity) throws Exception {
        List<SeerrClient.Row> rows = new ArrayList<>();
        String secret = token(activity);
        if (secret.isEmpty()) {
            Log.i(TAG, "token");
            return rows;
        }
        // Continue watching is not loaded here: Home's deck asks for it on its own (continueWatching).
        String movie = "";
        String show = "";
        try {
            JSONObject root = get(secret, "/library/sections");
            JSONObject container = root.optJSONObject("MediaContainer");
            JSONArray dirs = container == null ? null : container.optJSONArray("Directory");
            movie = largest(dirs, "movie");
            show = largest(dirs, "show");
        } catch (Exception e) {
            note(e);
            Log.i(TAG, "section");
            return rows;
        }
        List<SeerrClient.Row> feeds = new ArrayList<>();
        if (!movie.isEmpty()) {
            feeds.add(feed(secret, movie, "1", "sort=addedAt:desc",
                    "movies_added", activity.getString(R.string.seerr_shelf_movies_added)));
        }
        if (!show.isEmpty()) {
            feeds.add(feed(secret, show, "2", "sort=addedAt:desc",
                    "shows_added", activity.getString(R.string.seerr_shelf_shows_added)));
        }
        if (!movie.isEmpty()) {
            feeds.add(feed(secret, movie, "1", "sort=originallyAvailableAt:desc",
                    "movies_released", activity.getString(R.string.seerr_shelf_movies_released)));
        }
        if (!show.isEmpty()) {
            feeds.add(feed(secret, show, "4", "sort=originallyAvailableAt:desc",
                    "episodes_released", activity.getString(R.string.seerr_shelf_episodes_released)));
        }
        List<SeerrClient.Hit> pending = new ArrayList<>();
        for (SeerrClient.Row row : feeds) {
            if (row == null || row.hits == null) continue;
            rows.add(row);
            pending.addAll(row.hits);
        }
        try {
            SeerrClient.fillPosters(activity, pending);
        } catch (Exception e) {
            note(e);
        }
        Log.i(TAG, "n" + rows.size());
        return rows;
    }

    private static SeerrClient.Row feed(String secret, String section, String type, String filter,
                                       String key, String title) {
        String base = "/library/sections/" + section + "/all?type=" + type + "&" + filter + "&includeGuids=1";
        if (base.indexOf(' ') >= 0 || base.indexOf('#') >= 0) return null;
        try {
            Window got = window(secret, base, 0, HOME_TAKE);
            if (got.hits.isEmpty()) {
                Log.i(TAG, "empty");
                return null;
            }
            return new SeerrClient.Row(key, got.hits, null, title, got.more ? base : "");
        } catch (Exception e) {
            note(e);
            return null;
        }
    }

    private static Window window(String secret, String base, int start, int take) throws Exception {
        JSONObject root = get(secret, base + "&X-Plex-Container-Start=" + start + "&X-Plex-Container-Size=" + take);
        JSONObject container = root.optJSONObject("MediaContainer");
        JSONArray metas = container == null ? null : container.optJSONArray("Metadata");
        boolean episodes = base.contains("type=4");
        Map<String, Integer> shows = episodes ? showIds(secret, metas) : null;
        List<SeerrClient.Hit> hits = new ArrayList<>();
        if (metas != null) {
            for (int i = 0; i < metas.length() && hits.size() < take; i++) {
                JSONObject raw = metas.optJSONObject(i);
                SeerrClient.Hit hit = episodes ? episodeHit(raw, shows) : libraryHit(raw);
                if (hit != null) hits.add(hit);
            }
        }
        int total = container == null ? -1 : container.optInt("totalSize", -1);
        boolean more = !hits.isEmpty() && (total >= 0 ? start + hits.size() < total : hits.size() >= take);
        return new Window(hits, more);
    }

    private static SeerrClient.Hit libraryHit(JSONObject raw) {
        if (raw == null || PlexLibraries.personalItem(raw.optString("guid", ""))) return null;
        String type = raw.optString("type", "");
        String media;
        if ("movie".equals(type)) media = "movie";
        else if ("show".equals(type)) media = "tv";
        else return null;
        String title = raw.optString("title", "").trim();
        if (title.isEmpty()) return null;
        if (title.length() > 80) title = title.substring(0, 80);
        int year = raw.optInt("year", 0);
        String yearText = year > 0 && year < 10000 ? Integer.toString(year) : "";
        SeerrClient.Hit hit = new SeerrClient.Hit(tmdbId(raw), media, title, yearText, 5);
        hit.still = stillPath(raw.optString("thumb", ""));
        hit.markKey = digits(raw.optString("ratingKey", "")) ? raw.optString("ratingKey", "") : "";
        hit.plexType = media.equals("movie") ? "movie" : "show";
        hit.watched = watchedOf(raw);
        long duration = raw.optLong("duration", 0);
        long offset = raw.optLong("viewOffset", 0);
        if (duration > 0 && offset > 0) {
            int permille = (int) Math.min(1000L, offset * 1000L / duration);
            if (permille > 0) hit.progress = permille;
        }
        return hit;
    }

    /** One episode, titled as its show. The poster id is the show, not the episode. */
    private static SeerrClient.Hit episodeHit(JSONObject raw, Map<String, Integer> shows) {
        if (raw == null || !"episode".equals(raw.optString("type", ""))) return null;
        String show = raw.optString("grandparentTitle", "").trim();
        if (show.isEmpty()) show = raw.optString("title", "").trim();
        if (show.isEmpty()) return null;
        if (show.length() > 80) show = show.substring(0, 80);
        int season = raw.optInt("parentIndex", 0);
        int episode = raw.optInt("index", 0);
        String subtitle = "";
        if (season > 0 && episode > 0 && season < 1000 && episode < 10000) {
            subtitle = "S" + season + " E" + episode;
        }
        String parent = raw.optString("grandparentRatingKey", "");
        int tmdb = 0;
        if (shows != null && digits(parent) && shows.containsKey(parent)) tmdb = shows.get(parent);
        SeerrClient.Hit hit = new SeerrClient.Hit(tmdb, "tv", show, "", 5);
        hit.subtitle = subtitle;
        hit.watched = watchedOf(raw);
        if (digits(parent)) {
            hit.markKey = parent;
            hit.plexType = "show";
        }
        return hit;
    }

    /** Show TMDB ids for a page of episodes. A miss leaves the poster empty. */
    private static Map<String, Integer> showIds(String secret, JSONArray metas) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (metas == null) return out;
        StringBuilder path = new StringBuilder("/library/metadata/");
        boolean first = true;
        for (int i = 0; i < metas.length(); i++) {
            JSONObject raw = metas.optJSONObject(i);
            if (raw == null) continue;
            String key = raw.optString("grandparentRatingKey", "");
            if (!digits(key) || out.containsKey(key)) continue;
            out.put(key, 0);
            if (!first) path.append(',');
            first = false;
            path.append(key);
        }
        if (first) return out;
        path.append("?includeGuids=1");
        try {
            JSONObject root = get(secret, path.toString());
            JSONObject container = root.optJSONObject("MediaContainer");
            JSONArray found = container == null ? null : container.optJSONArray("Metadata");
            if (found == null) return out;
            for (int i = 0; i < found.length(); i++) {
                JSONObject meta = found.optJSONObject(i);
                if (meta == null) continue;
                String key = meta.optString("ratingKey", "");
                if (!out.containsKey(key)) continue;
                int tmdb = tmdbId(meta);
                if (tmdb > 0) out.put(key, tmdb);
            }
        } catch (Exception e) {
            note(e);
        }
        return out;
    }

    interface ChildrenCb {
        void onChildren(List<SeerrClient.Hit> hits, String error);
    }

    interface MarkCb {
        void onMark(boolean ok);
    }

    /** Seasons of a show, or episodes of a season. The key is the parent rating key. */
    static void children(Activity activity, SeerrClient.Hit parent, ChildrenCb cb) {
        EXEC.execute(() -> {
            List<SeerrClient.Hit> hits = new ArrayList<>();
            String error = null;
            try {
                String secret = token(activity);
                String key = parent == null ? "" : parent.markKey;
                if (secret.isEmpty() || !digits(key)) {
                    error = "off";
                } else {
                    String server = parent.playServer == null ? "" : parent.playServer;
                    if (!server.matches("[A-Za-z0-9]{8,64}")) {
                        try {
                            server = machineId(secret);
                        } catch (Exception e) {
                            note(e);
                        }
                    }
                    JSONObject root = get(secret, "/library/metadata/" + key + "/children");
                    JSONObject container = root.optJSONObject("MediaContainer");
                    JSONArray metas = container == null ? null : container.optJSONArray("Metadata");
                    if (metas != null) {
                        for (int i = 0; i < metas.length() && hits.size() < 80; i++) {
                            SeerrClient.Hit hit = childHit(metas.optJSONObject(i), parent, server);
                            if (hit != null) hits.add(hit);
                        }
                    }
                }
            } catch (Exception e) {
                note(e);
                error = "failed";
            }
            List<SeerrClient.Hit> done = hits;
            String why = error;
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) cb.onChildren(done, why);
            });
        });
    }

    /** Mark a movie, show, season, or episode watched or unwatched. */
    static void mark(Activity activity, String ratingKey, boolean watched, MarkCb cb) {
        EXEC.execute(() -> {
            boolean ok = false;
            try {
                String secret = token(activity);
                if (!secret.isEmpty() && digits(ratingKey)) ok = scrobble(secret, ratingKey, watched);
            } catch (Exception e) {
                note(e);
            }
            boolean done = ok;
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) cb.onMark(done);
            });
        });
    }

    private static SeerrClient.Hit childHit(JSONObject raw, SeerrClient.Hit parent, String server) {
        if (raw == null || parent == null) return null;
        String type = raw.optString("type", "");
        String rating = raw.optString("ratingKey", "");
        if (!digits(rating)) return null;
        if ("season".equals(type)) {
            String title = raw.optString("title", "").trim();
            int index = raw.optInt("index", -1);
            if (title.isEmpty()) title = index > 0 ? "Season " + index : "Specials";
            if (title.length() > 80) title = title.substring(0, 80);
            SeerrClient.Hit hit = new SeerrClient.Hit(parent.id, "tv", title, "", 5);
            hit.markKey = rating;
            hit.plexType = "season";
            hit.playServer = server;
            hit.watched = watchedOf(raw);
            hit.seasonNumber = index >= 0 && index < 1000 ? index : -1;
            int leaves = raw.optInt("leafCount", 0);
            hit.episodeCount = leaves > 0 && leaves < 10000 ? leaves : 0;
            return hit;
        }
        if (!"episode".equals(type)) return null;
        String title = raw.optString("title", "").trim();
        if (title.isEmpty()) return null;
        if (title.length() > 80) title = title.substring(0, 80);
        int season = raw.optInt("parentIndex", 0);
        int episode = raw.optInt("index", 0);
        SeerrClient.Hit hit = new SeerrClient.Hit(parent.id, "tv", title, "", 5);
        hit.markKey = rating;
        hit.playKey = rating;
        hit.playServer = server;
        hit.plexType = "episode";
        hit.watched = watchedOf(raw);
        if (season >= 0 && episode > 0 && season < 1000 && episode < 10000) {
            hit.subtitle = "S" + season + " E" + episode;
        }
        hit.still = stillPath(raw.optString("thumb", ""));
        String summary = raw.optString("summary", "").trim();
        if (summary.length() > 600) summary = summary.substring(0, 600);
        hit.overview = summary;
        return hit;
    }

    /** Episode still. Empty unless it is a short Plex /library/ route with no query. */
    private static String stillPath(String path) {
        if (path == null || path.length() < 16 || path.length() > 160) return "";
        if (!path.startsWith("/library/metadata/")) return "";
        if (path.indexOf("..") >= 0 || path.indexOf(' ') >= 0 || path.indexOf('?') >= 0
                || path.indexOf('#') >= 0) return "";
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '/' || c == '_' || c == '-' || c == '.';
            if (!ok) return "";
        }
        return path;
    }

    private static int watchedOf(JSONObject raw) {
        String type = raw.optString("type", "");
        if ("show".equals(type) || "season".equals(type)) {
            int leaf = raw.optInt("leafCount", 0);
            int seen = raw.optInt("viewedLeafCount", 0);
            if (leaf > 0 && seen >= leaf) return 3;
            if (seen > 0) return 2;
            return 1;
        }
        if (raw.optLong("viewOffset", 0) > 0) return 2;
        if (raw.optInt("viewCount", 0) > 0) return 3;
        return 1;
    }

    private static boolean scrobble(String secret, String ratingKey, boolean watched) {
        String verb = watched ? "scrobble" : "unscrobble";
        String base = "/:/" + verb + "?identifier=com.plexapp.plugins.library&key=";
        try {
            touch(secret, base + ratingKey);
            return true;
        } catch (Exception e) {
            note(e);
        }
        try {
            touch(secret, base + enc("/library/metadata/" + ratingKey));
            return true;
        } catch (Exception e) {
            note(e);
            return false;
        }
    }

    private static String enc(String raw) {
        try {
            return URLEncoder.encode(raw, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return "";
        }
    }

    private static String largest(JSONArray dirs, String type) {
        String best = "";
        int bestSize = -1;
        if (dirs == null) return best;
        for (int i = 0; i < dirs.length(); i++) {
            JSONObject dir = dirs.optJSONObject(i);
            if (dir == null || !type.equals(dir.optString("type", ""))) continue;
            // A personal library never feeds a Home row, however large it is.
            if (PlexLibraries.personal(dir.optString("agent", ""), dir.optString("title", ""))) continue;
            String key = dir.optString("key", "");
            if (!digits(key)) continue;
            int size = dir.optInt("size", 0);
            if (best.isEmpty() || size > bestSize) {
                best = key;
                bestSize = size;
            }
        }
        return best;
    }

    private static final class Window {
        final List<SeerrClient.Hit> hits;
        final boolean more;

        Window(List<SeerrClient.Hit> hits, boolean more) {
            this.hits = hits;
            this.more = more;
        }
    }

    private static SeerrClient.Row load(Activity activity) throws Exception {
        String secret = token(activity);
        if (secret.isEmpty()) {
            Log.i(TAG, "token");
            return null;
        }
        // Asked once per process. It does not change while the server runs.
        String server = serverId(activity);
        if (server.isEmpty()) {
            Log.i(TAG, "machine");
            return null;
        }
        JSONArray items = hubItems(get(secret, "/hubs/continueWatching?count=" + TAKE));
        if (items == null) {
            Log.i(TAG, "hub");
            return null;
        }
        List<Item> pending = new ArrayList<>();
        for (int i = 0; i < items.length() && pending.size() < TAKE; i++) {
            Item item = item(items.optJSONObject(i));
            if (item != null) pending.add(item);
        }
        if (pending.isEmpty()) {
            Log.i(TAG, "empty");
            return null;
        }
        try {
            applyTmdb(secret, pending);
        } catch (Exception e) {
            // Posters can still load from Seerr. A guid miss must not drop the row.
            note(e);
        }
        List<SeerrClient.Hit> hits = new ArrayList<>();
        for (Item item : pending) {
            SeerrClient.Hit hit = new SeerrClient.Hit(item.tmdb, item.mediaType, item.title, "", 5);
            hit.playServer = server;
            hit.playKey = item.ratingKey;
            hit.markKey = item.ratingKey;
            hit.plexType = item.plexType;
            hit.subtitle = item.subtitle;
            hit.episode = item.episode;
            hit.minutesLeft = item.minutesLeft;
            hit.progress = item.progress;
            hit.watched = item.progress > 0 ? 2 : 3;
            hits.add(hit);
        }
        try {
            SeerrClient.fillPosters(activity, hits);
        } catch (Exception e) {
            note(e);
        }
        Log.i(TAG, "n" + hits.size());
        return new SeerrClient.Row("continue", hits, null);
    }

    /** Class name, or an http status. Never the token, the machine id, or a title. */
    private static void note(Exception e) {
        String why = e.getClass().getSimpleName();
        String msg = e.getMessage();
        if (msg != null && msg.matches("http( [0-9]{3})?")) why = msg;
        Log.i(TAG, why);
    }

    private static Item item(JSONObject raw) {
        if (raw == null) return null;
        // A home video someone left half watched stays out of the deck.
        if (PlexLibraries.personalItem(raw.optString("guid", ""))
                || PlexLibraries.personal("", raw.optString("librarySectionTitle", ""))) return null;
        String type = raw.optString("type", "");
        String rating = raw.optString("ratingKey", "");
        if (!digits(rating)) return null;
        Item item = new Item();
        item.ratingKey = rating;
        item.plexType = "episode".equals(type) ? "episode" : "movie";
        if ("episode".equals(type)) {
            item.title = raw.optString("grandparentTitle", "").trim();
            if (item.title.isEmpty()) item.title = raw.optString("title", "").trim();
            item.mediaType = "tv";
            item.artKey = raw.optString("grandparentRatingKey", "");
            int season = raw.optInt("parentIndex", 0);
            int episode = raw.optInt("index", 0);
            if (season > 0 && episode > 0 && season < 1000 && episode < 10000) {
                item.subtitle = "S" + season + " E" + episode;
            }
            String name = raw.optString("title", "").trim();
            if (!name.equals(item.title)) item.episode = name.length() > 80 ? name.substring(0, 80) : name;
        } else if ("movie".equals(type)) {
            item.title = raw.optString("title", "").trim();
            item.mediaType = "movie";
            item.artKey = rating;
        } else {
            return null;
        }
        if (item.title.isEmpty()) return null;
        if (item.title.length() > 80) item.title = item.title.substring(0, 80);
        if (!digits(item.artKey)) item.artKey = "";
        long duration = raw.optLong("duration", 0);
        long offset = raw.optLong("viewOffset", 0);
        if (duration > 0 && offset > 0) {
            int permille = (int) Math.min(1000L, offset * 1000L / duration);
            if (permille > 0) item.progress = permille;
        }
        if (duration > 0) item.minutesLeft = (int) Math.max(1L, (duration - Math.max(0L, offset) + 59_999L) / 60_000L);
        return item;
    }

    private static void applyTmdb(String secret, List<Item> pending) throws Exception {
        Map<String, List<Item>> byArt = new LinkedHashMap<>();
        StringBuilder path = new StringBuilder("/library/metadata/");
        boolean first = true;
        for (Item item : pending) {
            if (item.artKey.isEmpty()) continue;
            List<Item> group = byArt.get(item.artKey);
            if (group == null) {
                group = new ArrayList<>();
                byArt.put(item.artKey, group);
                if (!first) path.append(',');
                first = false;
                path.append(item.artKey);
            }
            group.add(item);
        }
        if (byArt.isEmpty()) return;
        path.append("?includeGuids=1");
        JSONObject root = get(secret, path.toString());
        JSONObject container = root.optJSONObject("MediaContainer");
        JSONArray metas = container == null ? null : container.optJSONArray("Metadata");
        if (metas == null) return;
        for (int i = 0; i < metas.length(); i++) {
            JSONObject meta = metas.optJSONObject(i);
            if (meta == null) continue;
            List<Item> group = byArt.get(meta.optString("ratingKey", ""));
            if (group == null) continue;
            int tmdb = tmdbId(meta);
            if (tmdb <= 0) continue;
            for (Item item : group) item.tmdb = tmdb;
        }
    }

    private static int tmdbId(JSONObject meta) {
        JSONArray guids = meta.optJSONArray("Guid");
        if (guids == null) return 0;
        for (int i = 0; i < guids.length(); i++) {
            JSONObject guid = guids.optJSONObject(i);
            if (guid == null) continue;
            String id = guid.optString("id", "");
            if (!id.startsWith("tmdb://")) continue;
            String num = id.substring(7);
            if (!num.matches("[0-9]{1,9}")) continue;
            return Integer.parseInt(num);
        }
        return 0;
    }

    private static JSONArray hubItems(JSONObject root) {
        JSONObject container = root.optJSONObject("MediaContainer");
        if (container == null) return null;
        JSONArray hubs = container.optJSONArray("Hub");
        if (hubs != null) {
            for (int i = 0; i < hubs.length(); i++) {
                JSONObject hub = hubs.optJSONObject(i);
                if (hub == null) continue;
                JSONArray meta = hub.optJSONArray("Metadata");
                if (meta != null && meta.length() > 0) return meta;
            }
        }
        return container.optJSONArray("Metadata");
    }

    private static volatile String cachedServer = "";

    /** This Plex server's machine id, asked once per process. Runs on the calling thread. Empty on failure. */
    static String serverId(Context context) {
        String known = cachedServer;
        if (!known.isEmpty()) return known;
        String secret = token(context);
        if (secret.isEmpty()) return "";
        try {
            cachedServer = machineId(secret);
        } catch (Exception e) {
            note(e);
        }
        return cachedServer;
    }

    private static String machineId(String secret) throws Exception {
        JSONObject root = get(secret, "/identity");
        JSONObject container = root.optJSONObject("MediaContainer");
        String id = container == null ? "" : container.optString("machineIdentifier", "");
        return id.matches("[A-Za-z0-9]{8,64}") ? id : "";
    }

    /** Backdrop stills. The list itself is built in {@link PlexArtwork}. */
    static List<ArtStill> artwork(Context context) {
        return PlexArtwork.paths(context);
    }

    /** Image bytes for one artwork path. Null when the path is not a Plex art route. */
    static byte[] artBytes(Context context, String path) {
        return PlexArtwork.bytes(context, path);
    }

    /** Poster-sized thumb. The token stays in the header. */
    static byte[] posterBytes(Context context, String path) {
        return PlexArtwork.bytes(context, path, 180, 270);
    }

    /** Scrobble answers with an empty body. The token stays in the header. */
    private static void touch(String secret, String path) throws Exception {
        if (path == null || !path.startsWith("/") || path.indexOf(' ') >= 0 || path.indexOf('#') >= 0) {
            throw new IllegalArgumentException("path");
        }
        HttpURLConnection conn = (HttpURLConnection) URI.create(base + path).toURL().openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("X-Plex-Product", "CleanYourTV");
            conn.setRequestProperty("X-Plex-Client-Identifier", "cleanyourtv");
            conn.setRequestProperty("X-Plex-Token", secret);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalStateException("http " + code);
        } finally {
            conn.disconnect();
        }
    }

    /** Path is a fixed Plex route. The token is a header, so it cannot land in an image URL. */
    static JSONObject get(String secret, String path) throws Exception {
        if (path == null || !path.startsWith("/") || path.indexOf(' ') >= 0 || path.indexOf('#') >= 0) {
            throw new IllegalArgumentException("path");
        }
        HttpURLConnection conn = (HttpURLConnection) URI.create(base + path).toURL().openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("X-Plex-Product", "CleanYourTV");
            conn.setRequestProperty("X-Plex-Client-Identifier", "cleanyourtv");
            conn.setRequestProperty("X-Plex-Token", secret);
            int code = conn.getResponseCode();
            if (code != 200) throw new IllegalStateException("http " + code);
            return new JSONObject(read(conn.getInputStream()));
        } finally {
            conn.disconnect();
        }
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] block = new byte[4096];
        int total = 0;
        int n;
        while ((n = in.read(block)) >= 0 && total < MAX_BODY) {
            int take = Math.min(n, MAX_BODY - total);
            buf.write(block, 0, take);
            total += take;
        }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    static String token(Context context) {
        java.net.URI server = SeerrUrl.parse(context.getString(R.string.plex_url));
        if (server == null) return "";
        base = server.toString();
        String value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TOKEN, "");
        if (value == null) return "";
        value = value.trim();
        return value.matches("[A-Za-z0-9_\\-]{8,128}") ? value : "";
    }

    static boolean digits(String value) {
        return value != null && value.matches("[0-9]{1,12}");
    }

    private static final class Item {
        String ratingKey = "";
        String artKey = "";
        String title = "";
        String mediaType = "";
        String plexType = "";
        String subtitle = "";
        String episode = "";
        int tmdb;
        int progress;
        int minutesLeft;
    }
}
