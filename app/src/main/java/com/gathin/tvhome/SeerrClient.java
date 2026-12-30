package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Seerr search and request. The key stays in private prefs and is never logged. */
final class SeerrClient {
    private static final String PREFS = "tv_seerr";
    private static final String URL = "base_url";
    private static final String KEY = "api_key";
    private static final int MAX_BODY = 1024 * 1024;
    private static final int SHELF_TAKE = 12;
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "seerr");
        thread.setDaemon(true);
        return thread;
    });
    /** Detail lookups for one shelf. The key is still only read inside call(), never logged. */
    private static final ExecutorService CARDS = Executors.newFixedThreadPool(4, r -> {
        Thread thread = new Thread(r, "seerr-card");
        thread.setDaemon(true);
        return thread;
    });
    /** Recommendations, similar, scores, and profiles for one open title. They do not share fields. */
    private static final ExecutorService DETAIL = Executors.newFixedThreadPool(4, r -> {
        Thread thread = new Thread(r, "seerr-detail");
        thread.setDaemon(true);
        return thread;
    });

    static final class Hit {
        final int id;
        final String mediaType;
        final String title;
        String year;
        int status;
        /** TMDB path such as /abc.jpg. Empty when Seerr did not send one. Never a full URL. */
        String posterPath = "";
        /** Plex still path for an episode. Empty unless it is a short /library/ route. */
        String still = "";
        /** Plex machine id for one continue-watching item. Empty on a Seerr title. */
        String playServer = "";
        /** Plex rating key for that item. Empty on a Seerr title. */
        String playKey = "";
        /** Second poster line, such as S1 E3. Empty on Seerr rows. */
        String subtitle = "";
        /** Episode name for a continue-watching episode. Empty otherwise. */
        String episode = "";
        /** Minutes left on a continue-watching item, 0 when unknown. */
        int minutesLeft;
        /** Synopsis from Seerr. Empty until a detail panel asks for it. */
        String overview = "";
        /** TMDB average out of ten, 0 when unknown. */
        double vote;
        /** TMDB backdrop path from a Seerr list, for Discover's spotlight. Empty when the list had none. */
        String backdropPath = "";
        /** Playback position in thousandths of the duration. 0 hides the bar. */
        int progress;
        /**
         * Plex rating key for scrobble. Empty on a Seerr title.
         * A show uses the show key. Home rows leave {@link #playKey} empty so Play stays the title button.
         */
        String markKey = "";
        /** movie, show, season, or episode when this hit came from Plex. Empty on a Seerr title. */
        String plexType = "";
        /** 0 unknown, 1 unwatched, 2 in progress, 3 watched. */
        int watched;
        /** Release day from Seerr, YYYY-MM-DD, or empty. Tells "not out yet" from "not found yet". */
        String releaseDay = "";
        /** Season number of a Plex season, 0 for specials. -1 on anything else. */
        int seasonNumber = -1;
        /** Episodes Plex holds for a season (its leafCount). 0 on anything else. */
        int episodeCount;

        Hit(int id, String mediaType, String title, String year, int status) {
            this.id = id;
            this.mediaType = mediaType;
            this.title = title;
            this.year = year;
            this.status = status;
        }
    }

    /** A genre card from the movie or series slider. Not a title, so it is never requested. */
    static final class Genre {
        final int id;
        final String name;
        /** TMDB backdrop path, or empty. */
        final String backdrop;

        Genre(int id, String name, String backdrop) {
            this.id = id;
            this.name = name;
            this.backdrop = backdrop == null ? "" : backdrop;
        }
    }

    static final class Row {
        final String key;
        final List<Hit> hits;
        final List<Genre> genres;
        /** Shown instead of the string for {@link #key} when it is not empty. */
        final String title;
        /** Plex page query for the next page. Empty when the row does not page. */
        final String pageQuery;

        Row(String key, List<Hit> hits, List<Genre> genres) {
            this(key, hits, genres, "", "");
        }

        Row(String key, List<Hit> hits, List<Genre> genres, String title, String pageQuery) {
            this.key = key;
            this.hits = hits == null ? new ArrayList<>() : hits;
            this.genres = genres == null ? new ArrayList<>() : genres;
            this.title = title == null ? "" : title;
            this.pageQuery = pageQuery == null ? "" : pageQuery;
        }
    }

    interface SearchCb {
        void onResult(List<Hit> hits, String error);
    }

    /** One page of a catalog. {@code more} is false on the last page. */
    interface CatalogCb {
        void onCatalog(List<Hit> hits, boolean more, String error);
    }

    static final class Catalog {
        final List<Hit> hits;
        final boolean more;

        Catalog(List<Hit> hits, boolean more) {
            this.hits = hits == null ? new ArrayList<>() : hits;
            this.more = more;
        }
    }

    interface GenreCb {
        void onGenres(List<Genre> genres, String error);
    }

    /** Discover sort values Seerr accepts. Anything else stays on Popular. */
    static final String[] MOVIE_SORTS = {
            "popularity.desc",
            "vote_average.desc",
            "primary_release_date.desc",
            "primary_release_date.asc",
            "original_title.asc"
    };
    static final String[] SERIES_SORTS = {
            "popularity.desc",
            "vote_average.desc",
            "first_air_date.desc",
            "first_air_date.asc",
            "original_name.asc"
    };

    interface RequestCb {
        void onDone(boolean ok, String error);
    }

    /** null when the key was accepted. Otherwise rejected, refused, or failed. The key is saved only on success. */
    interface ProbeCb {
        void onProbe(String error);
    }

    /** error is null, off, refused, or failed. Rows are omitted when empty. */
    interface ShelvesCb {
        void onRows(List<Row> rows, String error);
    }

    /**
     * Fills posterPath from Seerr for hits that already have a TMDB id.
     * Call this off the UI thread, and not from the card pool: it waits on that pool.
     */
    static void fillPosters(Activity activity, List<Hit> hits) {
        if (hits == null || hits.isEmpty() || !ready(activity)) return;
        readPosters(activity);
        // A title seen before costs nothing: its TMDB poster path is remembered. Only new titles ask Seerr.
        List<Hit> asked = new ArrayList<>();
        List<Future<String>> waiting = new ArrayList<>();
        java.util.Set<String> queued = new java.util.HashSet<>();
        for (Hit hit : hits) {
            if (hit == null || hit.id <= 0) continue;
            String known = POSTER_OF.get(posterKey(hit.mediaType, hit.id));
            if (known != null) {
                hit.posterPath = known;
                continue;
            }
            asked.add(hit);
            // The same show can sit in a row several times (episodes). One lookup serves them all.
            if (queued.add(posterKey(hit.mediaType, hit.id))) waiting.add(CARDS.submit(() -> posterOnly(activity, hit)));
            else waiting.add(null);
        }
        java.util.Map<String, String> fresh = new java.util.HashMap<>();
        for (int i = 0; i < asked.size(); i++) {
            Hit hit = asked.get(i);
            String key = posterKey(hit.mediaType, hit.id);
            try {
                Future<String> job = waiting.get(i);
                String path = job == null ? fresh.get(key) : job.get();
                if (path != null && !path.isEmpty()) {
                    hit.posterPath = path;
                    fresh.put(key, path);
                }
            } catch (Exception ignored) {
                // One missing poster leaves the dark tile. The row still shows.
            }
        }
        rememberPosters(activity, fresh);
    }

    /** TMDB poster path for a title, by "movie/123" or "tv/123". Paths only: nothing here is private. */
    private static final java.util.concurrent.ConcurrentHashMap<String, String> POSTER_OF =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final String POSTER_PREFS = "tv_posters";
    private static final String POSTER_STAMP = "_at";
    private static final long POSTER_KEEP_MS = 7L * 24 * 60 * 60 * 1000;
    private static final int POSTER_CAP = 800;
    private static volatile boolean postersRead;

    private static String posterKey(String mediaType, int id) {
        return ("tv".equals(mediaType) ? "tv/" : "movie/") + id;
    }

    /** Once per process, off the UI thread. The saved list is dropped after a week so a changed poster shows up. */
    private static void readPosters(Context context) {
        if (postersRead) return;
        synchronized (POSTER_OF) {
            if (postersRead) return;
            try {
                SharedPreferences saved = context.getSharedPreferences(POSTER_PREFS, Context.MODE_PRIVATE);
                long at = saved.getLong(POSTER_STAMP, 0);
                long now = System.currentTimeMillis();
                if (at == 0 || now - at > POSTER_KEEP_MS || now < at) {
                    saved.edit().clear().putLong(POSTER_STAMP, now).apply();
                } else {
                    for (java.util.Map.Entry<String, ?> entry : saved.getAll().entrySet()) {
                        if (!(entry.getValue() instanceof String)) continue;
                        String path = imagePath((String) entry.getValue());
                        if (!path.isEmpty()) POSTER_OF.put(entry.getKey(), path);
                    }
                }
            } catch (Exception ignored) {
                // No saved list: every poster is asked for, as before.
            }
            postersRead = true;
        }
    }

    private static void rememberPosters(Context context, java.util.Map<String, String> fresh) {
        if (fresh == null || fresh.isEmpty()) return;
        POSTER_OF.putAll(fresh);
        try {
            SharedPreferences saved = context.getSharedPreferences(POSTER_PREFS, Context.MODE_PRIVATE);
            SharedPreferences.Editor edit = saved.edit();
            if (saved.getAll().size() + fresh.size() > POSTER_CAP) {
                edit.clear().putLong(POSTER_STAMP, System.currentTimeMillis());
                for (java.util.Map.Entry<String, String> entry : POSTER_OF.entrySet()) {
                    if (fresh.containsKey(entry.getKey())) continue;
                    POSTER_OF.remove(entry.getKey());
                }
            }
            for (java.util.Map.Entry<String, String> entry : fresh.entrySet()) {
                edit.putString(entry.getKey(), entry.getValue());
            }
            edit.apply();
        } catch (Exception ignored) {
            // The list in memory still serves this run.
        }
    }

    private static String posterOnly(Activity activity, Hit hit) {
        if (hit.id <= 0) return "";
        String type = "tv".equals(hit.mediaType) ? "tv" : "movie";
        try {
            Hit detailed = detail(activity, type, hit.id, hit.status);
            return detailed == null ? "" : detailed.posterPath;
        } catch (Exception ignored) {
            return "";
        }
    }

    private SeerrClient() {}

    static boolean ready(Context context) {
        return origin(context) != null && !key(context).isEmpty();
    }

    static URI origin(Context context) {
        return SeerrUrl.parse(prefs(context).getString(URL, ""));
    }

    static void save(Context context, String url, String apiKey) {
        URI uri = SeerrUrl.parse(url);
        if (uri == null || apiKey == null || apiKey.trim().isEmpty()) return;
        prefs(context).edit().putString(URL, uri.toString()).putString(KEY, apiKey.trim()).apply();
    }

    /** Checks the typed key against Seerr before it is stored. */
    static void connect(Activity activity, String url, String apiKey, ProbeCb cb) {
        EXEC.execute(() -> {
            String error = "failed";
            try {
                URI uri = SeerrUrl.parse(url);
                String secret = apiKey == null ? "" : apiKey.trim();
                if (uri == null) error = "rejected";
                else if (secret.isEmpty()) error = "rejected";
                else {
                    int code = status(uri, "/api/v1/auth/me", secret);
                    if (code == 200) {
                        prefs(activity).edit().putString(URL, uri.toString()).putString(KEY, secret).apply();
                        error = null;
                    } else if (code == 401 || code == 403) {
                        error = "refused";
                    }
                }
            } catch (Exception ignored) {
                error = "failed";
            }
            String done = error;
            deliver(activity, () -> cb.onProbe(done));
        });
    }

    /**
     * The shelves this server actually has turned on.
     * Discover uses the browse rows. Recent requests and the watchlist are for the bottom of Home.
     * A row that comes back empty is left out. One failed list does not drop the rest.
     */
    static void shelves(Activity activity, ShelvesCb cb) {
        EXEC.execute(() -> {
            List<Row> rows = new ArrayList<>();
            String error = null;
            try {
                if (!ready(activity)) {
                    error = "off";
                } else {
                    Future<List<Hit>> trendingF = CARDS.submit(() -> discover(activity, "/api/v1/discover/trending?page=1"));
                    Future<List<Hit>> moviesF = CARDS.submit(() -> discover(activity, "/api/v1/discover/movies?page=1"));
                    Future<List<Hit>> upcomingMoviesF = CARDS.submit(() -> discover(activity, "/api/v1/discover/movies/upcoming?page=1"));
                    Future<List<Hit>> seriesF = CARDS.submit(() -> discover(activity, "/api/v1/discover/tv?page=1"));
                    Future<List<Hit>> upcomingSeriesF = CARDS.submit(() -> discover(activity, "/api/v1/discover/tv/upcoming?page=1"));
                    Future<List<Genre>> movieGenresF = CARDS.submit(() -> genres(activity, "/api/v1/discover/genreslider/movie"));
                    Future<List<Genre>> seriesGenresF = CARDS.submit(() -> genres(activity, "/api/v1/discover/genreslider/tv"));
                    List<Hit> trending = joinHits(trendingF);
                    List<Hit> movies = joinHits(moviesF);
                    List<Hit> upcomingMovies = joinHits(upcomingMoviesF);
                    List<Hit> series = joinHits(seriesF);
                    List<Hit> upcomingSeries = joinHits(upcomingSeriesF);
                    List<Genre> movieGenres = joinGenres(movieGenresF);
                    List<Genre> seriesGenres = joinGenres(seriesGenresF);
                    // Detail lookups queue on the same pool, so they run after the lists above finish.
                    List<Hit> requests = optionalHits(() -> requests(activity));
                    List<Hit> watchlist = optionalHits(() -> watchlist(activity));
                    Row mine = optionalRow(() -> memberRow(activity));
                    if (mine != null) rows.add(mine);
                    addHits(rows, "requests", requests);
                    addHits(rows, "watchlist", watchlist);
                    // Titles first, browsing by genre last.
                    addHits(rows, "trending", trending);
                    addHits(rows, "movies", movies);
                    addHits(rows, "series", series);
                    addHits(rows, "upcoming_movies", upcomingMovies);
                    addHits(rows, "upcoming_series", upcomingSeries);
                    addGenres(rows, "movie_genres", movieGenres);
                    addGenres(rows, "series_genres", seriesGenres);
                }
            } catch (Refused e) {
                error = "refused";
            } catch (Exception e) {
                error = "failed";
            }
            List<Row> done = rows;
            String fail = error;
            deliver(activity, () -> cb.onRows(done, fail));
        });
    }

    /**
     * Recent requests and the watchlist only, for a Home refresh. The Discover lists are not asked again.
     * Rows is null when Seerr did not answer, so the rows on screen stay.
     */
    static void homeTail(Activity activity, ShelvesCb cb) {
        EXEC.execute(() -> {
            List<Row> rows = null;
            String error = null;
            try {
                if (!ready(activity)) {
                    error = "off";
                } else {
                    List<Hit> requests = requests(activity);
                    List<Hit> watchlist = optionalHits(() -> watchlist(activity));
                    rows = new ArrayList<>();
                    Row mine = optionalRow(() -> memberRow(activity));
                    if (mine != null) rows.add(mine);
                    addHits(rows, "requests", requests);
                    addHits(rows, "watchlist", watchlist);
                }
            } catch (Refused e) {
                error = "refused";
            } catch (Exception e) {
                error = "failed";
            }
            List<Row> done = rows;
            String fail = error;
            deliver(activity, () -> cb.onRows(done, fail));
        });
    }

    private interface HitSource {
        List<Hit> load() throws Exception;
    }

    private static void addHits(List<Row> rows, String key, List<Hit> hits) {
        if (hits != null && !hits.isEmpty()) rows.add(new Row(key, hits, null));
    }

    private static void addGenres(List<Row> rows, String key, List<Genre> genres) {
        if (genres != null && !genres.isEmpty()) rows.add(new Row(key, null, genres));
    }

    private interface RowSource {
        Row load() throws Exception;
    }

    /** Null on a network miss. A refused key still fails the whole load. */
    private static Row optionalRow(RowSource source) throws Refused {
        try {
            return source.load();
        } catch (Refused e) {
            throw e;
        } catch (Exception e) {
            return null;
        }
    }

    /** Empty on a network miss. A refused key still fails the whole load. */
    private static List<Hit> optionalHits(HitSource source) throws Refused {
        try {
            List<Hit> hits = source.load();
            return hits == null ? new ArrayList<>() : hits;
        } catch (Refused e) {
            throw e;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private static List<Hit> joinHits(Future<List<Hit>> future) throws Refused {
        try {
            List<Hit> hits = future.get();
            return hits == null ? new ArrayList<>() : hits;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Refused) throw (Refused) e.getCause();
            return new ArrayList<>();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ArrayList<>();
        }
    }

    private static List<Genre> joinGenres(Future<List<Genre>> future) throws Refused {
        try {
            List<Genre> genres = future.get();
            return genres == null ? new ArrayList<>() : genres;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Refused) throw (Refused) e.getCause();
            return new ArrayList<>();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ArrayList<>();
        }
    }

    interface FindCb {
        void onFound(List<Hit> hits, List<Person> people, String error);
    }

    /** Titles and people for typed words. A person opens their own page, the same as from a cast row. */
    static void find(Activity activity, String query, FindCb cb) {
        EXEC.execute(() -> {
            List<Hit> hits = new ArrayList<>();
            List<Person> people = new ArrayList<>();
            String error = null;
            try {
                String body = call(activity, "GET", "/api/v1/search?query=" + SeerrUrl.query(query) + "&page=1", null);
                JSONArray results = new JSONObject(body).optJSONArray("results");
                for (int i = 0; results != null && i < results.length(); i++) {
                    JSONObject item = results.optJSONObject(i);
                    if (item == null) continue;
                    Hit hit = hit(item);
                    if (hit != null) hits.add(hit);
                    else if ("person".equals(item.optString("mediaType", "")) && people.size() < 10) {
                        String name = item.optString("name", "").trim();
                        if (item.optInt("id", 0) <= 0 || name.isEmpty() || name.length() > 48) continue;
                        people.add(new Person(item.optInt("id", 0), name, clean(item, "knownForDepartment"),
                                imagePath(item.optString("profilePath", ""))));
                    }
                }
            } catch (Refused e) {
                error = "refused";
            } catch (Exception e) {
                error = "failed";
            }
            String done = error;
            deliver(activity, () -> cb.onFound(hits, people, done));
        });
    }

    private static String clean(JSONObject item, String name) {
        return item.isNull(name) ? "" : item.optString(name, "").trim();
    }

    static final class Person {
        final int id;
        final String name;
        final String role;
        final String photo;

        Person(int id, String name, String role, String photo) {
            this.id = id;
            this.name = name;
            this.role = role;
            this.photo = photo == null ? "" : photo;
        }
    }

    /** A genre or a keyword on the title page. Select opens that list. */
    static final class Tag {
        final String kind;
        final int id;
        final String name;

        Tag(String kind, int id, String name) {
            this.kind = kind;
            this.id = id;
            this.name = name;
        }
    }

    /** A person's page: their story, what they acted in, and what they directed, wrote or produced. */
    static final class PersonPage {
        String name = "";
        String bio = "";
        String photo = "";
        String known = "";
        final List<Hit> acting = new ArrayList<>();
        final List<Hit> made = new ArrayList<>();
        /** Known for work behind the camera, so that comes first. */
        boolean maker;
    }

    /** One Radarr or Sonarr quality profile. The request sends these ids only when the user picks Request. */
    static final class Profile {
        final int serverId;
        final int id;
        final String name;
        final String root;
        final boolean ultra;

        Profile(int serverId, int id, String name, String root, boolean ultra) {
            this.serverId = serverId;
            this.id = id;
            this.name = name;
            this.root = root == null ? "" : root;
            this.ultra = ultra;
        }
    }

    /** The Seerr title page: tags, cast, recommendations, similar titles, scores, and quality profiles. */
    static final class Media {
        String overview = "";
        String year = "";
        String runtime = "";
        String score = "";
        String backdrop = "";
        /** Rotten Tomatoes critics, already formatted, or empty. */
        String rt = "";
        /** Rotten Tomatoes audience, already formatted, or empty. */
        String audience = "";
        /** IMDb average, already formatted, or empty. Not the TMDB vote. */
        String imdb = "";
        /** Metacritic metascore, already formatted, or empty. */
        String metacritic = "";
        /** Directors or creators, writers and the composer. */
        final List<Person> crew = new ArrayList<>();
        /** YouTube trailer id, or empty. Never a full URL. */
        String trailer = "";
        int status;
        /** The Radarr or Sonarr queue for this title, as Seerr relays it. Empty when nothing is downloading. */
        List<DownloadStatus.Item> downloads = new ArrayList<>();
        /** The request behind this title, the queue and the release day. Never null. */
        Standing standing = new Standing();
        /** Plex rating key Seerr holds for this title (the show, for a series), or empty. */
        String plexKey = "";
        final List<Tag> tags = new ArrayList<>();
        final List<Person> cast = new ArrayList<>();
        final List<Hit> recommendations = new ArrayList<>();
        final List<Hit> similar = new ArrayList<>();
        final List<Profile> profiles = new ArrayList<>();

        /** A series' seasons as Seerr sees them. Empty for a movie. */
        List<Seasons.Seerr> seasons() {
            return standing.seasons;
        }
    }

    interface MediaCb {
        void onMedia(Media media);
    }

    /** Loads the title page. A miss still returns a media object so the panel can show the title. */
    static void media(Activity activity, Hit hit, MediaCb cb) {
        media(activity, hit, null, cb);
    }

    /**
     * Same, and {@code early} gets the title record as soon as it is read, before the scores, lists and
     * profiles: a series' seasons and its Plex key do not wait on those. {@code early} may be null. It
     * reads only {@link Media#seasons()} and {@link Media#plexKey}, which are not written after it runs.
     */
    static void media(Activity activity, Hit hit, MediaCb early, MediaCb cb) {
        EXEC.execute(() -> {
            Media media = new Media();
            try {
                if (hit != null && hit.id > 0 && ("movie".equals(hit.mediaType) || "tv".equals(hit.mediaType))) {
                    String body = call(activity, "GET", "/api/v1/" + hit.mediaType + "/" + hit.id, null);
                    JSONObject item = new JSONObject(body);
                    fillMedia(item, hit, media);
                    if (early != null) deliver(activity, () -> early.onMedia(media));
                    // These four writes touch different fields, so they run together.
                    CountDownLatch pending = new CountDownLatch(4);
                    detail(pending, () -> fillList(activity, hit, "/recommendations", media.recommendations));
                    detail(pending, () -> fillList(activity, hit, "/similar", media.similar));
                    detail(pending, () -> fillScores(activity, hit, item, media));
                    detail(pending, () -> fillProfiles(activity, hit, media));
                    pending.await();
                }
            } catch (Exception ignored) {
                // The panel still shows the title and the play or request action.
            }
            if (hit != null && hit.playKey != null && !hit.playKey.isEmpty()) media.status = 5;
            deliver(activity, () -> cb.onMedia(media));
        });
    }

    /** One title-page lookup. The latch counts down even when the work throws or the pool refuses it. */
    private static void detail(CountDownLatch pending, Runnable work) {
        try {
            DETAIL.execute(() -> {
                try {
                    work.run();
                } finally {
                    pending.countDown();
                }
            });
        } catch (RuntimeException rejected) {
            pending.countDown();
        }
    }

    interface PersonPageCb {
        void onPerson(PersonPage page);
    }

    /** Loads one actor. A miss still returns a page so the name can show. */
    static void person(Activity activity, int id, PersonPageCb cb) {
        EXEC.execute(() -> {
            PersonPage page = new PersonPage();
            try {
                if (id > 0) {
                    JSONObject item = new JSONObject(call(activity, "GET", "/api/v1/person/" + id, null));
                    page.name = item.optString("name", "").trim();
                    String bio = clean(item, "biography").replace('\n', ' ').trim();
                    if (bio.length() > 2400) bio = bio.substring(0, 2400).trim() + "\u2026";
                    page.bio = bio;
                    page.photo = imagePath(item.optString("profilePath", ""));
                    String department = clean(item, "knownForDepartment");
                    String place = clean(item, "placeOfBirth");
                    if (place.length() > 60) place = "";
                    if (!department.isEmpty() && !place.isEmpty()) page.known = department + "  ·  " + place;
                    else page.known = department.isEmpty() ? place : department;
                    String credits = call(activity, "GET", "/api/v1/person/" + id + "/combined_credits", null);
                    JSONObject both = new JSONObject(credits);
                    page.maker = !department.isEmpty() && !"Acting".equals(department);
                    fillCredits(both.optJSONArray("cast"), page.acting, page.maker ? 12 : 36);
                    fillCredits(both.optJSONArray("crew"), page.made, page.maker ? 36 : 12);
                }
            } catch (Exception ignored) {
                // The page still shows the name from the cast row.
            }
            deliver(activity, () -> cb.onPerson(page));
        });
    }

    /**
     * The best known first, each title once. Talk shows and "Self" are left out: they crowd out the films, and are
     * not what anyone opens a person's page for. Behind the camera, only directing, writing, creating and producing.
     */
    private static void fillCredits(JSONArray list, List<Hit> into, int cap) {
        List<JSONObject> rows = new ArrayList<>();
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject credit = list.optJSONObject(i);
            if (credit == null) continue;
            String part = clean(credit, "character"), job = clean(credit, "job");
            if (part.startsWith("Self") || part.startsWith("Himself") || part.startsWith("Herself")) continue;
            if (!job.isEmpty() && !MADE.contains(job)) continue;
            rows.add(credit);
        }
        rows.sort((a, b) -> {
            int votes = Integer.compare(b.optInt("voteCount", 0), a.optInt("voteCount", 0));
            return votes != 0 ? votes : Double.compare(b.optDouble("popularity", 0), a.optDouble("popularity", 0));
        });
        java.util.Set<String> have = new java.util.HashSet<>();
        for (JSONObject credit : rows) {
            if (into.size() >= cap) break;
            Hit known = hit(credit);
            if (known != null && have.add(known.mediaType + known.id)) into.add(known);
        }
    }

    private static final java.util.Set<String> MADE = java.util.Set.of(
            "Director", "Co-Director", "Writer", "Screenplay", "Story", "Creator", "Producer", "Executive Producer");

    /** Movies or shows for one genre or keyword. The id is only the number Seerr already sent. */
    static void tagged(Activity activity, String mediaType, Tag tag, SearchCb cb) {
        EXEC.execute(() -> {
            List<Hit> hits = new ArrayList<>();
            String error = null;
            try {
                if (tag != null && tag.id > 0 && ("movie".equals(mediaType) || "tv".equals(mediaType))) {
                    String query = "genre".equals(tag.kind) ? "genre" : "keywords";
                    String shelf = "tv".equals(mediaType) ? "tv" : "movies";
                    hits = discover(activity, "/api/v1/discover/" + shelf + "?" + query + "=" + tag.id + "&page=1");
                }
            } catch (Refused e) {
                error = "refused";
            } catch (Exception e) {
                error = "failed";
            }
            String done = error;
            List<Hit> found = hits;
            deliver(activity, () -> cb.onResult(found, done));
        });
    }

    /**
     * One page of the Movies or Series catalog. Sort is whitelisted. Genre 0 is every genre.
     * Page is 1-based. The same path is used after a filter change, starting again at page 1.
     */
    static void catalog(Activity activity, boolean movies, String sort, int genreId, int page, int take, CatalogCb cb) {
        EXEC.execute(() -> {
            List<Hit> hits = new ArrayList<>();
            boolean more = false;
            String error = null;
            try {
                String safe = allowedSort(movies, sort);
                int at = Math.max(1, page);
                int cap = take > 0 ? take : RowPager.TAKE;
                StringBuilder path = new StringBuilder("/api/v1/discover/");
                path.append(movies ? "movies" : "tv");
                path.append("?page=").append(at).append("&sortBy=").append(safe);
                if (genreId > 0) path.append("&genre=").append(genreId);
                if ("vote_average.desc".equals(safe)) path.append("&voteCountGte=100");
                Catalog loaded = loadCatalog(activity, path.toString(), cap);
                hits = loaded.hits;
                more = loaded.more;
            } catch (Refused e) {
                error = "refused";
            } catch (Exception e) {
                error = "failed";
            }
            String done = error;
            boolean another = more;
            List<Hit> found = hits;
            deliver(activity, () -> cb.onCatalog(found, another, done));
        });
    }

    /**
     * A later page of one Discover shelf: movies, series, trending, or what is coming.
     * Anything else comes back empty and does not call the network.
     */
    static void catalogShelf(Activity activity, String shelf, int page, int take, CatalogCb cb) {
        String path = shelfPath(shelf, page);
        if (path == null) {
            deliver(activity, () -> cb.onCatalog(new ArrayList<>(), false, null));
            return;
        }
        int cap = take > 0 ? take : SHELF_TAKE;
        EXEC.execute(() -> {
            List<Hit> hits = new ArrayList<>();
            boolean more = false;
            String error = null;
            try {
                Catalog loaded = loadCatalog(activity, path, cap);
                hits = loaded.hits;
                more = loaded.more;
            } catch (Refused e) {
                error = "refused";
            } catch (Exception e) {
                error = "failed";
            }
            String done = error;
            boolean another = more;
            List<Hit> found = hits;
            deliver(activity, () -> cb.onCatalog(found, another, done));
        });
    }

    /** Whitelisted Discover shelves that can grow. Null means do not fetch. */
    private static String shelfPath(String shelf, int page) {
        int at = Math.max(1, page);
        if ("movies".equals(shelf)) return "/api/v1/discover/movies?page=" + at;
        if ("series".equals(shelf)) return "/api/v1/discover/tv?page=" + at;
        if ("trending".equals(shelf)) return "/api/v1/discover/trending?page=" + at;
        if ("upcoming_movies".equals(shelf)) return "/api/v1/discover/movies/upcoming?page=" + at;
        if ("upcoming_series".equals(shelf)) return "/api/v1/discover/tv/upcoming?page=" + at;
        return null;
    }

    /** Genre chips for the Movies or Series page. A miss leaves the All chip. */
    static void genreCards(Activity activity, boolean movies, GenreCb cb) {
        EXEC.execute(() -> {
            List<Genre> genres = new ArrayList<>();
            String error = null;
            try {
                String path = movies
                        ? "/api/v1/discover/genreslider/movie"
                        : "/api/v1/discover/genreslider/tv";
                genres = genres(activity, path, 24);
            } catch (Refused e) {
                error = "refused";
            } catch (Exception e) {
                error = "failed";
            }
            String done = error;
            List<Genre> found = genres;
            deliver(activity, () -> cb.onGenres(found, done));
        });
    }

    private static String allowedSort(boolean movies, String sort) {
        String[] allowed = movies ? MOVIE_SORTS : SERIES_SORTS;
        if (sort != null) {
            for (String item : allowed) {
                if (item.equals(sort)) return item;
            }
        }
        return allowed[0];
    }

    private static void fillMedia(JSONObject item, Hit hit, Media media) {
        media.overview = overview(item);
        String date = item.optString("releaseDate", "");
        if (date.isEmpty()) date = item.optString("firstAirDate", "");
        if (date.length() >= 4) media.year = date.substring(0, 4);
        int minutes = item.optInt("runtime", 0);
        if (minutes <= 0) {
            JSONArray runs = item.optJSONArray("episodeRunTime");
            if (runs != null && runs.length() > 0) minutes = runs.optInt(0, 0);
        }
        if (minutes > 0 && minutes < 1000) {
            int hours = minutes / 60;
            int rest = minutes % 60;
            media.runtime = hours > 0 ? hours + "h " + rest + "m" : rest + "m";
        }
        double score = item.optDouble("voteAverage", 0);
        if (score > 0 && score <= 10) media.score = String.format(java.util.Locale.US, "%.1f", score);
        media.backdrop = imagePath(item.optString("backdropPath", ""));
        if (media.backdrop.isEmpty()) media.backdrop = imagePath(item.optString("backdrop_path", ""));
        if (hit.posterPath == null || hit.posterPath.isEmpty()) hit.posterPath = poster(item);
        if ((hit.playKey == null || hit.playKey.isEmpty()) && !item.isNull("mediaInfo")) {
            JSONObject info = item.optJSONObject("mediaInfo");
            if (info != null && info.optInt("status", 0) != 0) media.status = info.optInt("status", 0);
        }
        media.downloads = downloadsOf(item.optJSONObject("mediaInfo"));
        media.standing = standingOf(item);
        JSONObject held = item.optJSONObject("mediaInfo");
        if (held != null) {
            String key = held.isNull("ratingKey") ? "" : held.optString("ratingKey", "");
            if (!key.matches("[0-9]{1,12}") && !held.isNull("ratingKey4k")) key = held.optString("ratingKey4k", "");
            if (key.matches("[0-9]{1,12}")) media.plexKey = key;
        }
        JSONArray genres = item.optJSONArray("genres");
        if (genres != null) {
            for (int i = 0; i < genres.length() && media.tags.size() < 6; i++) {
                JSONObject genre = genres.optJSONObject(i);
                if (genre == null) continue;
                String name = genre.optString("name", "").trim();
                int id = genre.optInt("id", 0);
                if (id > 0 && !name.isEmpty() && name.length() <= 24) media.tags.add(new Tag("genre", id, name));
            }
        }
        JSONArray keywords = item.optJSONArray("keywords");
        if (keywords != null) {
            for (int i = 0; i < keywords.length() && media.tags.size() < 8; i++) {
                JSONObject word = keywords.optJSONObject(i);
                if (word == null) continue;
                String name = word.optString("name", "").trim();
                int id = word.optInt("id", 0);
                if (id > 0 && !name.isEmpty() && name.length() <= 24 && !hasTag(media.tags, "keyword", id)) {
                    media.tags.add(new Tag("keyword", id, name));
                }
            }
        }
        JSONObject credits = item.optJSONObject("credits");
        JSONArray cast = credits == null ? null : credits.optJSONArray("cast");
        if (cast != null) {
            for (int i = 0; i < cast.length() && media.cast.size() < 20; i++) {
                JSONObject person = cast.optJSONObject(i);
                if (person == null) continue;
                String name = person.optString("name", "").trim();
                if (name.isEmpty() || name.length() > 40) continue;
                String role = person.optString("character", "").trim();
                if (role.length() > 40) role = role.substring(0, 40);
                media.cast.add(new Person(person.optInt("id", 0), name, role, imagePath(person.optString("profilePath", ""))));
            }
        }
        fillCrew(item, hit, media);
        media.trailer = trailerKey(item);
    }

    private static void fillList(Activity activity, Hit hit, String suffix, List<Hit> into) {
        try {
            String body = call(activity, "GET", "/api/v1/" + hit.mediaType + "/" + hit.id + suffix, null);
            JSONArray results = new JSONObject(body).optJSONArray("results");
            if (results == null) return;
            for (int i = 0; i < results.length() && into.size() < 20; i++) {
                Hit next = hit(results.optJSONObject(i));
                if (next != null && next.id != hit.id) into.add(next);
            }
        } catch (Exception ignored) {
            // One missing list leaves the rest of the page.
        }
    }

    /** RT, IMDb, and Metacritic. A miss leaves that chip off and does not drop the key. */
    private static void fillScores(Activity activity, Hit hit, JSONObject item, Media media) {
        try {
            if ("movie".equals(hit.mediaType)) {
                applyCombined(callOptional(activity, "/api/v1/movie/" + hit.id + "/ratingscombined"), media);
                String imdbId = imdbId(item);
                if (!imdbId.isEmpty()) applyRadarr(radarr(imdbId), media);
            } else if ("tv".equals(hit.mediaType)) {
                applyRt(callOptional(activity, "/api/v1/tv/" + hit.id + "/ratings"), media);
            }
        } catch (Exception ignored) {
            // Scores are optional. The title page still paints.
        }
    }

    private static void applyCombined(String body, Media media) {
        if (body == null || body.isEmpty()) return;
        try {
            JSONObject json = new JSONObject(body);
            applyRt(json.optJSONObject("rt"), media);
            JSONObject imdb = json.optJSONObject("imdb");
            if (imdb != null && imdb.has("criticsScore") && media.imdb.isEmpty()) {
                media.imdb = imdbText(imdb.optDouble("criticsScore", -1));
            }
        } catch (Exception ignored) {
        }
    }

    private static void applyRt(String body, Media media) {
        if (body == null || body.isEmpty()) return;
        try {
            applyRt(new JSONObject(body), media);
        } catch (Exception ignored) {
        }
    }

    private static void applyRt(JSONObject rt, Media media) {
        if (rt == null) return;
        if (media.rt.isEmpty()) {
            int score = percent(rt, "criticsScore");
            if (score >= 0) media.rt = score + "%";
        }
        if (media.audience.isEmpty()) {
            int score = percent(rt, "audienceScore");
            if (score >= 0) media.audience = score + "%";
        }
    }

    /** A missing score stays hidden. Zero is a real score. */
    private static int percent(JSONObject obj, String name) {
        if (obj == null || !obj.has(name) || obj.isNull(name)) return -1;
        double value = obj.optDouble(name, Double.NaN);
        if (Double.isNaN(value) || value < 0 || value > 100) return -1;
        return (int) Math.round(value);
    }

    private static final Pattern YOUTUBE_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final Pattern YOUTUBE_URL = Pattern.compile(
            "(?:[?&]v=|youtu\\.be/|embed/)([A-Za-z0-9_-]{11})(?:[&?#]|$)");

    /** Director and writers on a movie. A show uses its creators, and its directors only when it names none. */
    private static void fillCrew(JSONObject item, Hit hit, Media media) {
        boolean series = hit != null && "tv".equals(hit.mediaType);
        Crew crew = new Crew();
        JSONArray created = item.optJSONArray("createdBy");
        for (int i = 0; created != null && i < created.length(); i++) addCrew(crew, created.optJSONObject(i), "Creator");
        JSONObject credits = item.optJSONObject("credits");
        JSONArray listed = credits == null ? null : credits.optJSONArray("crew");
        boolean named = crew.led();
        for (int i = 0; listed != null && i < listed.length(); i++) {
            JSONObject person = listed.optJSONObject(i);
            String job = person == null ? "" : person.optString("job", "");
            if (series && named && "Director".equals(job)) continue;
            addCrew(crew, person, job);
        }
        for (Crew.One one : crew.list()) media.crew.add(new Person(one.id, one.name, one.jobs, one.photo));
    }

    private static void addCrew(Crew crew, JSONObject person, String job) {
        if (person == null) return;
        crew.add(person.optInt("id", 0), person.optString("name", ""), job, imagePath(person.optString("profilePath", "")));
    }

    /** The first YouTube trailer on the title, or a teaser when no trailer was sent. */
    private static String trailerKey(JSONObject item) {
        JSONArray related = item.optJSONArray("relatedVideos");
        JSONObject videos = item.optJSONObject("videos");
        JSONArray results = videos == null ? null : videos.optJSONArray("results");
        String key = firstVideo(related, "Trailer");
        if (!key.isEmpty()) return key;
        key = firstVideo(results, "Trailer");
        if (!key.isEmpty()) return key;
        key = firstVideo(related, "Teaser");
        if (!key.isEmpty()) return key;
        return firstVideo(results, "Teaser");
    }

    private static String firstVideo(JSONArray videos, String type) {
        if (videos == null) return "";
        for (int i = 0; i < videos.length(); i++) {
            JSONObject video = videos.optJSONObject(i);
            if (video == null || !type.equalsIgnoreCase(video.optString("type", "").trim())) continue;
            if (!youtubeSite(video)) continue;
            String key = video.optString("key", "").trim();
            if (!youtubeId(key)) key = keyFromUrl(video.optString("url", ""));
            if (youtubeId(key)) return key;
        }
        return "";
    }

    private static boolean youtubeSite(JSONObject video) {
        String site = video.optString("site", "").trim();
        if ("YouTube".equalsIgnoreCase(site)) return true;
        if (!site.isEmpty()) return false;
        String url = video.optString("url", "");
        return url.contains("youtube.com") || url.contains("youtu.be");
    }

    private static boolean youtubeId(String key) {
        return key != null && YOUTUBE_ID.matcher(key).matches();
    }

    private static String keyFromUrl(String url) {
        if (url == null || url.isEmpty()) return "";
        Matcher match = YOUTUBE_URL.matcher(url);
        return match.find() ? match.group(1) : "";
    }

    private static String imdbText(double value) {
        if (value <= 0 || value > 100) return "";
        if (value > 10) value = value / 10.0;
        return String.format(java.util.Locale.US, "%.1f", value);
    }

    private static String imdbId(JSONObject item) {
        String id = item.optString("imdbId", "");
        if (id.isEmpty()) {
            JSONObject external = item.optJSONObject("externalIds");
            if (external != null) id = external.optString("imdbId", "");
        }
        return id != null && id.matches("tt[0-9]{5,12}") ? id : "";
    }

    /** Metacritic is not in Seerr's ratings payload. This host is the only extra one. */
    private static String radarr(String imdbId) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) URI.create("https://api.radarr.video/v1/movie/imdb/" + imdbId).toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            return read(conn.getInputStream());
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void applyRadarr(String body, Media media) {
        if (body == null || body.isEmpty()) return;
        try {
            String trimmed = body.trim();
            JSONObject movie;
            if (trimmed.startsWith("[")) {
                movie = new JSONArray(trimmed).optJSONObject(0);
            } else {
                JSONObject obj = new JSONObject(trimmed);
                JSONArray results = obj.optJSONArray("results");
                movie = results != null ? results.optJSONObject(0) : obj;
            }
            if (movie == null) return;
            JSONObject ratings = movie.optJSONObject("MovieRatings");
            if (ratings == null) ratings = movie.optJSONObject("movieRatings");
            if (ratings == null) return;
            if (media.metacritic.isEmpty()) {
                double score = ratingNumber(ratings, "Metacritic", "metacritic");
                int rounded = (int) Math.round(score);
                if (rounded >= 0 && rounded <= 100) media.metacritic = Integer.toString(rounded);
            }
            if (media.imdb.isEmpty()) media.imdb = imdbText(ratingNumber(ratings, "Imdb", "imdb"));
        } catch (Exception ignored) {
        }
    }

    private static double ratingNumber(JSONObject ratings, String name, String alt) {
        JSONObject node = ratings.optJSONObject(name);
        if (node == null) node = ratings.optJSONObject(alt);
        if (node == null) return -1;
        if (node.has("Value")) return node.optDouble("Value", -1);
        if (node.has("value")) return node.optDouble("value", -1);
        return -1;
    }

    /** One title as Seerr sees it right now: the request, the media status, the queue, the release day. */
    static final class Standing {
        /** Seerr media status, 0 when Seerr has no record. */
        int media;
        /** Status of the newest request: 1 pending, 2 approved, 3 declined, 4 failed, 5 completed. 0 when none. */
        int request;
        /** Display name of who asked. Empty when there is no request. */
        String who = "";
        /** YYYY-MM-DD, or empty. */
        String releaseDay = "";
        List<DownloadStatus.Item> items = new ArrayList<>();
        /** A series' seasons: TMDB's list, Seerr's status for each, and the newest request naming each. */
        List<Seasons.Seerr> seasons = new ArrayList<>();
    }

    interface StandingCb {
        /** Null means Seerr did not answer: keep what is on screen. */
        void onStanding(Standing standing);
    }

    /**
     * The title's request, status and download queue, for the line on an open title page.
     * One GET of the title. A refusal here does not delete the saved key.
     */
    static void standing(Activity activity, Hit hit, StandingCb cb) {
        if (activity == null || hit == null || cb == null) return;
        try {
            DETAIL.execute(() -> {
                Standing found = null;
                try {
                    String type = "tv".equals(hit.mediaType) ? "tv" : "movie";
                    String body = hit.id > 0 ? callLoose(activity, "/api/v1/" + type + "/" + hit.id) : null;
                    if (body != null) found = standingOf(new JSONObject(body));
                    // Who approves: the owner of this TV's key. Asked once, then kept.
                    if (found != null && found.request == 1) loadMembers(activity);
                } catch (Exception ignored) {
                    found = null;
                }
                Standing done = found;
                deliver(activity, () -> cb.onStanding(done));
            });
        } catch (RuntimeException rejected) {
            // The pool is shutting down with the process.
        }
    }

    /** Reads a title record. The newest request speaks for the title. Names only: no email, no avatar. */
    static Standing standingOf(JSONObject item) {
        Standing standing = new Standing();
        if (item == null) return standing;
        String day = item.optString("releaseDate", "");
        if (day.isEmpty()) day = item.optString("firstAirDate", "");
        if (day.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}.*")) standing.releaseDay = day.substring(0, 10);
        standing.seasons = seasonsOf(item);
        JSONObject info = item.optJSONObject("mediaInfo");
        if (info == null) return standing;
        standing.media = info.optInt("status", 0);
        standing.items = downloadsOf(info);
        JSONArray requests = info.optJSONArray("requests");
        int newest = -1;
        if (requests != null) {
            for (int i = 0; i < requests.length(); i++) {
                JSONObject request = requests.optJSONObject(i);
                if (request == null) continue;
                int id = request.optInt("id", 0);
                if (id <= newest) continue;
                newest = id;
                standing.request = request.optInt("status", 0);
                standing.who = memberName(request.optJSONObject("requestedBy"));
                // A 4K request follows the 4K copy's status.
                if (request.optBoolean("is4k", false) && info.optInt("status4k", 0) != 0
                        && info.optInt("status", 0) <= 1) {
                    standing.media = info.optInt("status4k", 0);
                }
            }
        }
        return standing;
    }

    /**
     * A series' seasons from its Seerr record: {@code seasons} (TMDB's list), {@code mediaInfo.seasons}
     * (Seerr's status for each) and {@code mediaInfo.requests[].seasons} (which request named which
     * season). Names only from the requests: no email, no avatar. Empty for a movie.
     */
    static List<Seasons.Seerr> seasonsOf(JSONObject item) {
        List<Seasons.Seerr> out = new ArrayList<>();
        if (item == null) return out;
        JSONArray tmdb = item.optJSONArray("seasons");
        if (tmdb == null) return out;
        java.util.Map<Integer, Seasons.Seerr> byNumber = new java.util.HashMap<>();
        for (int i = 0; i < tmdb.length() && out.size() < 100; i++) {
            JSONObject one = tmdb.optJSONObject(i);
            if (one == null) continue;
            int number = one.optInt("seasonNumber", -1);
            if (number < 0 || number >= 1000 || byNumber.containsKey(number)) continue;
            Seasons.Seerr season = new Seasons.Seerr(number);
            String name = one.isNull("name") ? "" : ArtStill.clean(one.optString("name", ""));
            season.name = name.length() > 60 ? name.substring(0, 60).trim() : name;
            int episodes = one.optInt("episodeCount", 0);
            season.episodes = episodes > 0 && episodes < 10000 ? episodes : 0;
            String air = one.isNull("airDate") ? "" : one.optString("airDate", "");
            if (air.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}.*")) season.airDay = air.substring(0, 10);
            byNumber.put(number, season);
            out.add(season);
        }
        JSONObject info = item.optJSONObject("mediaInfo");
        if (info == null) return out;
        JSONArray known = info.optJSONArray("seasons");
        if (known != null) {
            for (int i = 0; i < known.length(); i++) {
                JSONObject one = known.optJSONObject(i);
                Seasons.Seerr season = one == null ? null : byNumber.get(one.optInt("seasonNumber", -1));
                if (season == null) continue;
                season.media = one.optInt("status", 0);
                season.media4k = one.optInt("status4k", 0);
            }
        }
        JSONArray requests = info.optJSONArray("requests");
        if (requests == null) return out;
        java.util.Map<Integer, Integer> newest = new java.util.HashMap<>();
        java.util.Map<Integer, Integer> newest4k = new java.util.HashMap<>();
        for (int i = 0; i < requests.length(); i++) {
            JSONObject request = requests.optJSONObject(i);
            if (request == null) continue;
            int id = request.optInt("id", 0);
            boolean ultra = request.optBoolean("is4k", false);
            JSONArray named = request.optJSONArray("seasons");
            if (named == null) continue;
            String who = memberName(request.optJSONObject("requestedBy"));
            for (int j = 0; j < named.length(); j++) {
                JSONObject one = named.optJSONObject(j);
                if (one == null) continue;
                int number = one.optInt("seasonNumber", -1);
                Seasons.Seerr season = byNumber.get(number);
                if (season == null) continue;
                java.util.Map<Integer, Integer> seen = ultra ? newest4k : newest;
                Integer prior = seen.get(number);
                if (prior != null && prior >= id) continue;
                seen.put(number, id);
                // The season's own status follows the request's; an old record may only have the request's.
                int status = one.optInt("status", 0);
                if (status <= 0) status = request.optInt("status", 0);
                if (ultra) {
                    season.request4k = status;
                    season.who4k = who;
                } else {
                    season.request = status;
                    season.who = who;
                }
            }
        }
        return out;
    }

    /** Who approves a pending request: the owner of this TV's Seerr key, once it has been asked. */
    static String approver() {
        String name = ownerName;
        return name == null ? "" : name;
    }

    // ---- who is asking ---------------------------------------------------------------------------

    /** A Seerr user: the id the request API takes, and a display name. Nothing else is read. */
    static final class Member {
        final int id;
        final String name;

        Member(int id, String name) {
            this.id = id;
            this.name = name == null ? "" : name;
        }
    }

    private static volatile List<Member> members = new ArrayList<>();
    private static volatile long membersAt;
    private static volatile int ownerId;
    private static volatile String ownerName = "";
    private static final long MEMBERS_MS = 10 * 60 * 1000L;
    /** Requests from this TV go under the Seerr user with this display name. Nobody is asked. */
    static final String TV_USER = "TV";

    /** Runs on the calling thread. Kept for ten minutes. */
    private static List<Member> loadMembers(Activity activity) {
        long now = android.os.SystemClock.elapsedRealtime();
        List<Member> known = members;
        if (!known.isEmpty() && now - membersAt < MEMBERS_MS) return known;
        List<Member> found = new ArrayList<>();
        try {
            String me = callLoose(activity, "/api/v1/auth/me");
            String list = callLoose(activity, "/api/v1/user?take=50&skip=0&sort=displayname&sortDirection=asc");
            int owner = 0;
            if (me != null) {
                JSONObject self = new JSONObject(me);
                owner = self.optInt("id", 0);
                if (owner > 0) {
                    found.add(new Member(owner, memberName(self)));
                    ownerId = owner;
                    ownerName = found.get(0).name;
                }
            }
            JSONArray results = list == null ? null : new JSONObject(list).optJSONArray("results");
            if (results != null) {
                for (int i = 0; i < results.length() && found.size() < 40; i++) {
                    JSONObject user = results.optJSONObject(i);
                    if (user == null) continue;
                    int id = user.optInt("id", 0);
                    if (id <= 0 || id == owner) continue;
                    found.add(new Member(id, memberName(user)));
                }
            }
        } catch (Exception ignored) {
            // No list: the request goes under this TV's own account.
        }
        if (!found.isEmpty()) {
            members = found;
            membersAt = now;
        }
        return found;
    }

    /** Display name, then the user name. The email address is never read. */
    private static String memberName(JSONObject user) {
        if (user == null) return "";
        for (String field : new String[]{"displayName", "username", "plexUsername", "jellyfinUsername"}) {
            if (user.isNull(field)) continue;
            String name = ArtStill.clean(user.optString(field, ""));
            // A display name can fall back to the address inside Seerr. That is not shown on a TV.
            if (name.isEmpty() || name.indexOf('@') >= 0) continue;
            return name.length() > 40 ? name.substring(0, 40).trim() : name;
        }
        return "";
    }

    /**
     * The Seerr user this TV requests as: the one whose display name is {@link #TV_USER}. Id 0 when
     * Seerr has no such user or did not answer, and the request then goes under the key's owner.
     * Runs on the calling thread.
     */
    private static Member tvMember(Activity activity) {
        for (Member member : loadMembers(activity)) {
            if (TV_USER.equalsIgnoreCase(member.name)) return member;
        }
        return new Member(0, "");
    }

    /** Minutes since this title's download last moved, kept across visits in a small private file. */
    private static int quietMinutes(Context context, String key, DownloadStatus.Totals totals) {
        try {
            SharedPreferences prefs = context.getSharedPreferences("tv_progress", Context.MODE_PRIVATE);
            if (totals == null || totals.empty() || totals.left <= 0) {
                if (prefs.contains(key)) prefs.edit().remove(key).apply();
                return 0;
            }
            long now = System.currentTimeMillis();
            long[] prior = null;
            String saved = prefs.getString(key, "");
            int comma = saved.indexOf(',');
            if (comma > 0) prior = new long[]{Long.parseLong(saved.substring(0, comma)), Long.parseLong(saved.substring(comma + 1))};
            long[] mark = RequestStatus.step(prior, totals.left, now);
            if (mark != prior) {
                SharedPreferences.Editor edit = prefs.edit();
                if (prefs.getAll().size() > 200) edit.clear();
                edit.putString(key, mark[0] + "," + mark[1]).apply();
            }
            return RequestStatus.quietMinutes(mark, now);
        } catch (Exception e) {
            return 0;
        }
    }

    /** Where a title stands, worked out the same way for the title page and the row. */
    static RequestStatus.Facts facts(Context context, Hit hit, Standing standing) {
        RequestStatus.Facts facts = new RequestStatus.Facts();
        facts.totals = DownloadStatus.total(standing.items);
        facts.quietMinutes = quietMinutes(context, posterKey(hit.mediaType, hit.id), facts.totals);
        java.time.LocalDate today = java.time.LocalDate.now();
        facts.state = RequestStatus.of(standing.request, standing.media, facts.totals, facts.quietMinutes,
                RequestStatus.unreleased(standing.releaseDay, today));
        facts.who = standing.who;
        facts.approver = ownerName;
        facts.releaseDay = RequestStatus.day(standing.releaseDay, today);
        return facts;
    }

    static RequestStatus.Words words(Context context) {
        RequestStatus.Words words = new RequestStatus.Words();
        words.by = context.getString(R.string.request_by);
        words.approvalBy = context.getString(R.string.request_approval_by);
        words.approval = context.getString(R.string.request_approval);
        words.declined = context.getString(R.string.request_declined);
        words.failed = context.getString(R.string.request_failed);
        words.notFound = context.getString(R.string.request_not_found);
        words.notOutOn = context.getString(R.string.request_not_out_on);
        words.notOut = context.getString(R.string.request_not_out);
        words.queued = context.getString(R.string.request_queued);
        words.paused = context.getString(R.string.request_paused);
        words.downloading = context.getString(R.string.request_downloading);
        words.stalled = context.getString(R.string.request_stalled);
        words.quiet = context.getString(R.string.request_quiet);
        words.problem = context.getString(R.string.request_problem);
        words.done = context.getString(R.string.request_done);
        words.importing = context.getString(R.string.request_importing);
        words.partly = context.getString(R.string.request_partly);
        words.ready = context.getString(R.string.request_ready);
        words.shortApproval = context.getString(R.string.request_short_approval);
        words.shortDeclined = context.getString(R.string.request_short_declined);
        words.shortFailed = context.getString(R.string.request_short_failed);
        words.shortNotFound = context.getString(R.string.request_short_not_found);
        words.shortNotOut = context.getString(R.string.request_short_not_out);
        words.shortQueued = context.getString(R.string.request_short_queued);
        words.shortPaused = context.getString(R.string.request_short_paused);
        words.shortDownloading = context.getString(R.string.request_short_downloading);
        words.shortStalled = context.getString(R.string.request_short_stalled);
        words.shortImporting = context.getString(R.string.request_short_importing);
        words.shortPartly = context.getString(R.string.request_short_partly);
        words.shortReady = context.getString(R.string.request_short_ready);
        words.download.progress = context.getString(R.string.download_progress);
        words.download.left = context.getString(R.string.download_left);
        words.download.oneEpisode = context.getString(R.string.download_one_episode);
        words.download.episodes = context.getString(R.string.download_episodes);
        return words;
    }

    /**
     * What was requested from this TV (Seerr's "TV" user), newest first, each with where it stands
     * under its poster. Without that user the row is the key owner's requests.
     */
    private static Row memberRow(Activity activity) throws Exception {
        Member who = tvMember(activity);
        boolean tv = who.id > 0;
        int id = tv ? who.id : ownerId;
        List<Hit> hits = new ArrayList<>();
        if (id > 0) {
            RequestStatus.Words words = words(activity);
            String body = call(activity, "GET", "/api/v1/request?take=" + SHELF_TAKE
                    + "&skip=0&filter=all&sort=added&requestedBy=" + id, null);
            JSONArray results = new JSONObject(body).optJSONArray("results");
            List<Future<Hit>> waiting = new ArrayList<>();
            List<Standing> standings = new ArrayList<>();
            if (results != null) {
                for (int i = 0; i < results.length() && waiting.size() < SHELF_TAKE; i++) {
                    JSONObject item = results.optJSONObject(i);
                    JSONObject media = item == null ? null : item.optJSONObject("media");
                    if (media == null) continue;
                    String type = media.optString("mediaType", "");
                    int tmdb = media.optInt("tmdbId", 0);
                    if (tmdb <= 0 || (!"movie".equals(type) && !"tv".equals(type))) continue;
                    Standing standing = new Standing();
                    standing.request = item.optInt("status", 0);
                    boolean ultra = item.optBoolean("is4k", false);
                    standing.media = media.optInt(ultra ? "status4k" : "status", 0);
                    standing.items = downloadsOf(media);
                    standings.add(standing);
                    int library = standing.media;
                    waiting.add(CARDS.submit(() -> card(activity, type, tmdb, library)));
                }
            }
            for (int i = 0; i < waiting.size(); i++) {
                try {
                    Hit hit = waiting.get(i).get();
                    if (hit == null) continue;
                    standings.get(i).releaseDay = hit.releaseDay;
                    RequestStatus.Facts facts = facts(activity, hit, standings.get(i));
                    hit.subtitle = RequestStatus.caption(facts.state, facts.totals, words);
                    hits.add(hit);
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof Refused) throw (Refused) e.getCause();
                }
            }
        }
        String title = activity.getString(tv ? R.string.seerr_shelf_tv : R.string.seerr_shelf_mine);
        return new Row("mine", hits, null, title, "");
    }

    /** mediaInfo.downloadStatus and downloadStatus4k. Sizes are bytes. Titles and paths are not read. */
    static List<DownloadStatus.Item> downloadsOf(JSONObject info) {
        List<DownloadStatus.Item> items = new ArrayList<>();
        if (info == null) return items;
        for (String field : new String[]{"downloadStatus", "downloadStatus4k"}) {
            JSONArray queue = info.optJSONArray(field);
            if (queue == null) continue;
            for (int i = 0; i < queue.length() && items.size() < 200; i++) {
                JSONObject one = queue.optJSONObject(i);
                if (one == null) continue;
                long size = (long) one.optDouble("size", 0);
                long left = (long) one.optDouble("sizeLeft", 0);
                if (size <= 0) continue;
                String id = one.optString("downloadId", "");
                if (id.length() > 80 || one.isNull("downloadId")) id = "";
                JSONObject ep = one.optJSONObject("episode");
                boolean episode = ep != null || "tv".equals(one.optString("mediaType", ""));
                int season = ep == null ? -1 : ep.optInt("seasonNumber", -1);
                items.add(new DownloadStatus.Item(id, size, left,
                        DownloadStatus.seconds(one.optString("timeLeft", "")),
                        one.optString("status", ""), episode, season));
            }
        }
        return items;
    }

    /**
     * Plex rating key Seerr holds for this title (mediaInfo.ratingKey), for the Plex link.
     * Runs on the calling thread. Empty when Seerr has none or does not answer.
     */
    static String plexKey(Activity activity, Hit hit) {
        if (hit == null || hit.id <= 0) return "";
        String type = "tv".equals(hit.mediaType) ? "tv" : "movie";
        try {
            JSONObject item = new JSONObject(call(activity, "GET", "/api/v1/" + type + "/" + hit.id, null));
            JSONObject info = item.optJSONObject("mediaInfo");
            String key = info == null ? "" : info.optString("ratingKey", "");
            // A title held only in 4K has its key in the second field.
            if (!key.matches("[0-9]{1,12}") && info != null) key = info.optString("ratingKey4k", "");
            return key.matches("[0-9]{1,12}") ? key : "";
        } catch (Exception e) {
            return "";
        }
    }

    private static String callOptional(Activity activity, String path) {
        if (!ratingsPath(path)) return null;
        HttpURLConnection conn = null;
        try {
            URI origin = origin(activity);
            String apiKey = key(activity);
            if (origin == null || apiKey.isEmpty()) return null;
            conn = (HttpURLConnection) URI.create(origin.toString() + path).toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("X-Api-Key", apiKey);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            return read(conn.getInputStream());
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean ratingsPath(String path) {
        if (path == null || path.indexOf("..") >= 0 || path.indexOf('?') >= 0 || path.indexOf('#') >= 0) return false;
        boolean movie = path.startsWith("/api/v1/movie/");
        boolean tv = path.startsWith("/api/v1/tv/");
        if (!movie && !tv) return false;
        return path.endsWith("/ratings") || path.endsWith("/ratingscombined");
    }

    private static boolean hasTag(List<Tag> tags, String kind, int id) {
        for (Tag tag : tags) {
            if (tag.id == id && kind.equals(tag.kind)) return true;
        }
        return false;
    }

    private static void fillProfiles(Activity activity, Hit hit, Media media) {
        String kind = "tv".equals(hit.mediaType) ? "sonarr" : "radarr";
        try {
            String listBody = callLoose(activity, "/api/v1/service/" + kind);
            if (listBody == null) return;
            listBody = listBody.trim();
            if (!listBody.startsWith("[")) return;
            JSONArray servers = new JSONArray(listBody);
            if (servers.length() == 0) return;
            JSONObject server = servers.optJSONObject(0);
            for (int i = 0; i < servers.length(); i++) {
                JSONObject candidate = servers.optJSONObject(i);
                if (candidate != null && candidate.optBoolean("isDefault", false)) {
                    server = candidate;
                    break;
                }
            }
            if (server == null) return;
            int serverId = server.optInt("id", -1);
            if (serverId < 0) return;
            String detailBody = callLoose(activity, "/api/v1/service/" + kind + "/" + serverId);
            if (detailBody == null) return;
            JSONObject detail = new JSONObject(detailBody);
            JSONObject info = detail.optJSONObject("server");
            if (info == null) info = server;
            int activeId = info.optInt("activeProfileId", -1);
            boolean ultra = info.optBoolean("is4k", false);
            String root = info.optString("activeDirectory", "");
            if (root.isEmpty()) {
                JSONArray folders = detail.optJSONArray("rootFolders");
                JSONObject folder = folders == null ? null : folders.optJSONObject(0);
                if (folder != null) root = folder.optString("path", "");
            }
            if (root.length() > 180) root = "";
            JSONArray profiles = detail.optJSONArray("profiles");
            if (profiles == null) return;
            for (int i = 0; i < profiles.length(); i++) {
                JSONObject profile = profiles.optJSONObject(i);
                if (profile == null) continue;
                int id = profile.optInt("id", 0);
                String name = profile.optString("name", "").trim();
                if (id <= 0 || name.isEmpty() || name.length() > 32) continue;
                Profile made = new Profile(serverId, id, name, root, ultra);
                if (id == activeId) media.profiles.add(0, made);
                else media.profiles.add(made);
            }
            while (media.profiles.size() > 8) media.profiles.remove(media.profiles.size() - 1);
        } catch (Exception ignored) {
            // Request still works with Seerr's default profile.
        }
    }

    /** Like {@link #call}, but a refusal here does not delete the saved Seerr key. */
    private static String callLoose(Activity activity, String path) {
        HttpURLConnection conn = null;
        try {
            URI origin = origin(activity);
            String apiKey = key(activity);
            if (origin == null || apiKey.isEmpty() || path == null) return null;
            if (!path.startsWith("/api/v1/service/") && !path.matches("/api/v1/(movie|tv)/[0-9]{1,9}")
                    && !path.equals("/api/v1/auth/me") && !path.startsWith("/api/v1/user?take=")) return null;
            conn = (HttpURLConnection) URI.create(origin.toString() + path).toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("X-Api-Key", apiKey);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            return read(conn.getInputStream());
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Sends the request under Seerr's "TV" user when there is one, else as the key's owner.
     * Seerr takes a userId only from a key that may manage requests.
     */
    static void request(Activity activity, Hit hit, Profile profile, RequestCb cb) {
        EXEC.execute(() -> {
            boolean ok = false;
            String error = null;
            try {
                int userId = tvMember(activity).id;
                JSONObject body = new JSONObject();
                body.put("mediaType", hit.mediaType);
                body.put("mediaId", hit.id);
                if ("tv".equals(hit.mediaType)) body.put("seasons", "all");
                if (profile != null) {
                    body.put("serverId", profile.serverId);
                    body.put("profileId", profile.id);
                    body.put("is4k", profile.ultra);
                    if (!profile.root.isEmpty()) body.put("rootFolder", profile.root);
                }
                if (userId > 0 && userId != ownerId) body.put("userId", userId);
                call(activity, "POST", "/api/v1/request", body.toString(), true);
                ok = true;
            } catch (Denied e) {
                // Seerr answers 403 for a quota that is used up. The key is fine and stays.
                error = "denied";
            } catch (Refused e) {
                error = "refused";
            } catch (Exception e) {
                error = "failed";
            }
            boolean done = ok;
            String fail = error;
            deliver(activity, () -> cb.onDone(done, fail));
        });
    }

    /**
     * Asks for one season of a series, the same way as {@link #request}: same user, same quality.
     * Seerr requests whole seasons, never single episodes. Seerr answers 202 with no request when it
     * already counts the season; that comes back as error "none".
     */
    static void requestSeason(Activity activity, Hit hit, int season, Profile profile, RequestCb cb) {
        EXEC.execute(() -> {
            boolean ok = false;
            String error = null;
            try {
                if (hit == null || !"tv".equals(hit.mediaType) || hit.id <= 0 || season <= 0 || season >= 1000) {
                    throw new IllegalArgumentException("season");
                }
                int userId = tvMember(activity).id;
                JSONObject body = new JSONObject();
                body.put("mediaType", "tv");
                body.put("mediaId", hit.id);
                body.put("seasons", new JSONArray().put(season));
                if (profile != null) {
                    body.put("serverId", profile.serverId);
                    body.put("profileId", profile.id);
                    body.put("is4k", profile.ultra);
                    if (!profile.root.isEmpty()) body.put("rootFolder", profile.root);
                }
                if (userId > 0 && userId != ownerId) body.put("userId", userId);
                String answer = call(activity, "POST", "/api/v1/request", body.toString(), true);
                JSONObject made = answer == null || answer.isEmpty() ? null : new JSONObject(answer);
                if (made != null && made.optInt("id", 0) > 0) ok = true;
                else error = "none";
            } catch (Denied e) {
                error = "denied";
            } catch (Refused e) {
                error = "refused";
            } catch (Exception e) {
                error = "failed";
            }
            boolean done = ok;
            String fail = error;
            deliver(activity, () -> cb.onDone(done, fail));
        });
    }

    private static List<Hit> discover(Activity activity, String path) throws Exception {
        return loadCatalog(activity, path, 20).hits;
    }

    /** Reads {@code totalPages} when Seerr sends it. A full page means there may be another. */
    private static Catalog loadCatalog(Activity activity, String path, int take) throws Exception {
        String body = call(activity, "GET", path, null);
        JSONObject root = new JSONObject(body);
        JSONArray results = root.optJSONArray("results");
        List<Hit> hits = new ArrayList<>();
        int cap = take > 0 ? take : SHELF_TAKE;
        if (results != null) {
            for (int i = 0; i < results.length() && hits.size() < cap; i++) {
                Hit hit = hit(results.optJSONObject(i));
                if (hit != null) hits.add(hit);
            }
        }
        int at = root.optInt("page", 1);
        boolean more;
        if (root.has("totalPages")) more = at < root.optInt("totalPages", 0);
        else if (root.has("total_pages")) more = at < root.optInt("total_pages", 0);
        else more = hits.size() >= cap;
        if (hits.isEmpty()) more = false;
        return new Catalog(hits, more);
    }

    /** Recent requests. The requester is never read. The title comes from the movie or show detail. */
    private static List<Hit> requests(Activity activity) throws Exception {
        String body = call(activity, "GET",
                "/api/v1/request?take=" + SHELF_TAKE + "&skip=0&filter=all", null);
        JSONArray results = new JSONObject(body).optJSONArray("results");
        List<int[]> ids = new ArrayList<>();
        List<String> types = new ArrayList<>();
        if (results != null) {
            for (int i = 0; i < results.length() && ids.size() < SHELF_TAKE; i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) continue;
                JSONObject media = item.optJSONObject("media");
                if (media == null) continue;
                String type = media.optString("mediaType", "");
                if (!"movie".equals(type) && !"tv".equals(type)) continue;
                int tmdb = media.optInt("tmdbId", 0);
                if (tmdb <= 0) continue;
                types.add(type);
                ids.add(new int[]{tmdb, media.optInt("status", 0)});
            }
        }
        return detailsFor(activity, types, ids);
    }

    /** Watchlist rows have a tmdb id and a type, not a poster. */
    private static List<Hit> watchlist(Activity activity) throws Exception {
        String body = call(activity, "GET", "/api/v1/discover/watchlist?page=1", null);
        JSONArray results = new JSONObject(body).optJSONArray("results");
        List<int[]> ids = new ArrayList<>();
        List<String> types = new ArrayList<>();
        if (results != null) {
            for (int i = 0; i < results.length() && ids.size() < SHELF_TAKE; i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) continue;
                String type = item.optString("mediaType", "");
                if (!"movie".equals(type) && !"tv".equals(type)) continue;
                int tmdb = item.optInt("tmdbId", 0);
                if (tmdb <= 0) continue;
                types.add(type);
                ids.add(new int[]{tmdb, 0});
            }
        }
        return detailsFor(activity, types, ids);
    }

    /** A requests or watchlist card looked up a moment ago. Saves a title lookup per card on a Home refresh. */
    private static final class Known {
        final Hit hit;
        final long at;

        Known(Hit hit, long at) {
            this.hit = hit;
            this.at = at;
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Known> KNOWN =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long KNOWN_MS = 10 * 60 * 1000L;

    /**
     * The card for one request or watchlist entry. Its name, year and poster do not change, so they are
     * kept. The status does: {@code library} is the status the request list just sent (0 on the
     * watchlist, which sends none), and it wins over the kept one.
     */
    private static Hit card(Activity activity, String kind, int id, int library) throws Exception {
        String key = posterKey(kind, id);
        Known known = KNOWN.get(key);
        long now = android.os.SystemClock.elapsedRealtime();
        if (known != null && now - known.at < KNOWN_MS) {
            Hit copy = new Hit(known.hit.id, known.hit.mediaType, known.hit.title, known.hit.year,
                    library != 0 ? library : known.hit.status);
            copy.posterPath = known.hit.posterPath;
            copy.releaseDay = known.hit.releaseDay;
            return copy;
        }
        Hit hit = detail(activity, kind, id, library);
        if (hit != null) {
            KNOWN.put(key, new Known(hit, now));
            if (KNOWN.size() > 400) KNOWN.clear();
        }
        return hit;
    }

    private static List<Hit> detailsFor(Activity activity, List<String> types, List<int[]> ids) throws Exception {
        List<Future<Hit>> waiting = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            String kind = types.get(i);
            int id = ids.get(i)[0];
            int library = ids.get(i)[1];
            waiting.add(CARDS.submit(() -> card(activity, kind, id, library)));
        }
        List<Hit> hits = new ArrayList<>();
        Refused refused = null;
        for (Future<Hit> future : waiting) {
            try {
                Hit hit = future.get();
                if (hit != null) hits.add(hit);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof Refused) refused = (Refused) e.getCause();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (refused != null) throw refused;
        return hits;
    }

    /** Genre slider. A backdrop path is optional. Names are the card labels. */
    private static List<Genre> genres(Activity activity, String path) throws Exception {
        return genres(activity, path, 16);
    }

    private static List<Genre> genres(Activity activity, String path, int cap) throws Exception {
        String body = call(activity, "GET", path, null).trim();
        JSONArray results = body.startsWith("[") ? new JSONArray(body) : new JSONObject(body).optJSONArray("results");
        List<Genre> genres = new ArrayList<>();
        if (results == null) return genres;
        // One title often leads several genres; give each card a picture no other card has.
        java.util.Set<String> used = new java.util.HashSet<>();
        for (int i = 0; i < results.length() && genres.size() < cap; i++) {
            JSONObject item = results.optJSONObject(i);
            if (item == null) continue;
            int id = item.optInt("id", 0);
            String name = item.optString("name", "").trim();
            if (id <= 0 || name.isEmpty() || name.length() > 40) continue;
            String backdrop = "";
            JSONArray backs = item.optJSONArray("backdrops");
            if (backs != null) {
                String fallback = "";
                for (int b = 0; b < backs.length(); b++) {
                    String candidate = imagePath(backs.optString(b, ""));
                    if (candidate.isEmpty()) continue;
                    if (fallback.isEmpty()) fallback = candidate;
                    if (used.add(candidate)) {
                        backdrop = candidate;
                        break;
                    }
                }
                if (backdrop.isEmpty()) backdrop = fallback;
            }
            genres.add(new Genre(id, name, backdrop));
        }
        return genres;
    }

    interface TitleCb {
        void onTitle(Hit hit);
    }

    /** One title by kind and TMDB id, for a link from outside (TitleLink). Null when Seerr has no such title. */
    static void title(Activity activity, String type, int tmdbId, TitleCb cb) {
        EXEC.execute(() -> {
            Hit found = null;
            try {
                if (("movie".equals(type) || "tv".equals(type)) && tmdbId > 0) found = detail(activity, type, tmdbId, 0);
            } catch (Exception e) {
                found = null;
            }
            Hit hit = found;
            deliver(activity, () -> cb.onTitle(hit));
        });
    }

    private static Hit detail(Activity activity, String type, int tmdbId, int status) throws Exception {
        String body = call(activity, "GET", "/api/v1/" + type + "/" + tmdbId, null);
        JSONObject item = new JSONObject(body);
        String title = item.optString("title", "");
        if (title.isEmpty()) title = item.optString("name", "");
        if (title.isEmpty()) return null;
        String date = item.optString("releaseDate", "");
        if (date.isEmpty()) date = item.optString("firstAirDate", "");
        String year = date.length() >= 4 ? date.substring(0, 4) : "";
        if (!item.isNull("mediaInfo")) {
            JSONObject info = item.optJSONObject("mediaInfo");
            if (info != null && info.optInt("status", 0) != 0) status = info.optInt("status", status);
        }
        Hit hit = new Hit(tmdbId, type, title, year, status);
        hit.posterPath = poster(item);
        if (date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}.*")) hit.releaseDay = date.substring(0, 10);
        return hit;
    }

    /** Fills the synopsis, and the year when the shelf did not have one. Leaves a Plex play link alone. */
    static void describe(Activity activity, Hit hit, Runnable done) {
        EXEC.execute(() -> {
            try {
                if (hit != null && hit.id > 0 && ("movie".equals(hit.mediaType) || "tv".equals(hit.mediaType))) {
                    String body = call(activity, "GET", "/api/v1/" + hit.mediaType + "/" + hit.id, null);
                    JSONObject item = new JSONObject(body);
                    hit.overview = overview(item);
                    if (hit.year == null || hit.year.isEmpty()) {
                        String date = item.optString("releaseDate", "");
                        if (date.isEmpty()) date = item.optString("firstAirDate", "");
                        if (date.length() >= 4) hit.year = date.substring(0, 4);
                    }
                    if ((hit.playKey == null || hit.playKey.isEmpty()) && !item.isNull("mediaInfo")) {
                        JSONObject info = item.optJSONObject("mediaInfo");
                        if (info != null && info.optInt("status", 0) != 0) hit.status = info.optInt("status", hit.status);
                    }
                    if (hit.posterPath == null || hit.posterPath.isEmpty()) hit.posterPath = poster(item);
                }
            } catch (Exception ignored) {
                // The panel still shows the title and the play or request action.
            }
            deliver(activity, done);
        });
    }

    private static Hit hit(JSONObject item) {
        if (item == null) return null;
        String type = item.optString("mediaType", "");
        if (!"movie".equals(type) && !"tv".equals(type)) return null;
        int id = item.optInt("id", 0);
        if (id <= 0) return null;
        String title = item.optString("title", "");
        if (title.isEmpty()) title = item.optString("name", "");
        if (title.isEmpty()) return null;
        String date = item.optString("releaseDate", "");
        if (date.isEmpty()) date = item.optString("firstAirDate", "");
        String year = date.length() >= 4 ? date.substring(0, 4) : "";
        int status = 0;
        if (!item.isNull("mediaInfo")) {
            JSONObject info = item.optJSONObject("mediaInfo");
            if (info != null) status = info.optInt("status", 0);
        }
        Hit hit = new Hit(id, type, title, year, status);
        hit.posterPath = poster(item);
        String backdrop = item.optString("backdropPath", "");
        if (backdrop.isEmpty()) backdrop = item.optString("backdrop_path", "");
        hit.backdropPath = imagePath(backdrop);
        hit.overview = overview(item);
        double vote = item.optDouble("voteAverage", 0);
        if (vote > 0 && vote <= 10) hit.vote = vote;
        return hit;
    }

    /** The synopsis on one line. Long enough for the page that shows all of it. */
    private static String overview(JSONObject item) {
        String text = item.isNull("overview") ? "" : item.optString("overview", "").replace('\n', ' ').trim();
        return text.length() > 1600 ? text.substring(0, 1600).trim() + "\u2026" : text;
    }

    private static String poster(JSONObject item) {
        String path = item.optString("posterPath", "");
        if (path.isEmpty()) path = item.optString("poster_path", "");
        return imagePath(path);
    }

    /** A TMDB image path. Anything else is dropped so it cannot be turned into a URL. */
    private static String imagePath(String path) {
        if (path == null || path.length() < 2 || path.length() > 80 || path.charAt(0) != '/') return "";
        for (int i = 1; i < path.length(); i++) {
            char c = path.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-' || c == '/';
            if (!ok) return "";
        }
        return path.indexOf("..") >= 0 ? "" : path;
    }

    /** Status only. Does not read a body and does not touch the saved key. */
    private static int status(URI origin, String path, String apiKey) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) URI.create(origin.toString() + path).toURL().openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("X-Api-Key", apiKey);
            return conn.getResponseCode();
        } finally {
            conn.disconnect();
        }
    }

    /** Returns the body. Throws Refused on 401/403 after forgetting the key. */
    private static String call(Activity activity, String method, String path, String json) throws Exception {
        return call(activity, method, path, json, false);
    }

    /** @param rules true when a 403 means Seerr's own rules said no (a quota), not that the key is bad. */
    private static String call(Activity activity, String method, String path, String json, boolean rules)
            throws Exception {
        URI origin = origin(activity);
        String apiKey = key(activity);
        if (origin == null || apiKey.isEmpty()) throw new Refused();
        HttpURLConnection conn = (HttpURLConnection) URI.create(origin.toString() + path).toURL().openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("X-Api-Key", apiKey);
            if (json != null) {
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(bytes);
                }
            }
            int code = conn.getResponseCode();
            if (code == 403 && rules) throw new Denied();
            if (code == 401 || code == 403) {
                prefs(activity).edit().remove(KEY).apply();
                throw new Refused();
            }
            if (code < 200 || code >= 300) throw new IllegalStateException("http");
            InputStream in = conn.getInputStream();
            return read(in);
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

    private static void deliver(Activity activity, Runnable work) {
        activity.runOnUiThread(() -> {
            if (!activity.isDestroyed()) work.run();
        });
    }

    private static String key(Context context) {
        String value = prefs(context).getString(KEY, "");
        return value == null ? "" : value;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static final class Refused extends Exception {}

    private static final class Denied extends Exception {}
}
