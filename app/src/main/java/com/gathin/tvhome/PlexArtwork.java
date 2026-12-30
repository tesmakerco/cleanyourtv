package com.gathin.tvhome;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Movie and show backdrops for Home and the idle screen.
 * Each library is fetched on its own, a few at a time, so one slow library does not
 * hold up the others. The token stays a header inside {@link PlexClient}. A failed
 * still is skipped. A short or redirected body is not returned as an image.
 */
final class PlexArtwork {
    private static final int CAP = 72;
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3, runnable -> {
        Thread thread = new Thread(runnable, "plex-art");
        thread.setDaemon(true);
        return thread;
    });

    private PlexArtwork() {}

    /** Shuffled stills. Empty when Plex is not signed in. Paths are server routes, never a token URL. */
    static List<ArtStill> paths(Context context) {
        List<ArtStill> arts = new ArrayList<>();
        try {
            String secret = PlexClient.token(context);
            if (secret.isEmpty()) return arts;
            List<String> libraries = libraries(secret);
            List<Future<List<ArtStill>>> jobs = new ArrayList<>();
            for (String base : libraries) {
                jobs.add(POOL.submit(() -> oneLibrary(secret, base)));
            }
            List<List<ArtStill>> buckets = new ArrayList<>();
            for (Future<List<ArtStill>> job : jobs) {
                try {
                    List<ArtStill> bucket = job.get(25, TimeUnit.SECONDS);
                    if (bucket != null && !bucket.isEmpty()) buckets.add(bucket);
                } catch (Exception ignored) {
                    // That library is skipped. The others still count.
                }
            }
            int[] cursor = new int[buckets.size()];
            boolean more = true;
            while (more && arts.size() < CAP) {
                more = false;
                for (int b = 0; b < buckets.size() && arts.size() < CAP; b++) {
                    List<ArtStill> bucket = buckets.get(b);
                    if (cursor[b] >= bucket.size()) continue;
                    more = true;
                    ArtStill art = bucket.get(cursor[b]++);
                    if (!hasPath(arts, art.path)) arts.add(art);
                }
            }
            Collections.shuffle(arts);
        } catch (Exception ignored) {
            return arts;
        }
        return arts;
    }

    /** Image bytes for one artwork path. Null when the path is not a Plex art route or the body is not an image. */
    static byte[] bytes(Context context, String path) {
        return bytes(context, path, 1280, 720);
    }

    /**
     * Image bytes scaled by Plex. Width and height are pixels, and the token stays in the header.
     * A width on the thumb route is ignored and the original poster comes back, so this uses the
     * photo transcoder. One same-host redirect is requested again with the header. The token is
     * never written into the next URL.
     */
    static byte[] bytes(Context context, String path, int width, int height) {
        String secret = PlexClient.token(context);
        if (secret.isEmpty() || !ArtStill.artPath(path)) return null;
        int w = width < 16 ? 16 : Math.min(width, 1920);
        int h = height < 16 ? 16 : Math.min(height, 1920);
        String encoded;
        try {
            encoded = URLEncoder.encode(path, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return null;
        }
        String sized = "/photo/:/transcode?width=" + w + "&height=" + h
                + "&minSize=1&upscale=0&url=" + encoded;
        return fetch(PlexClient.base, sized, secret, true);
    }

    /**
     * One metadata record. On device this is a Plex JSON object. Tests supply the same
     * field names without Android's JSON stub, which throws on every read.
     */
    interface Fields {
        String text(String key);

        int number(String key);

        /** Values of one field inside an array, such as Genre / tag. */
        List<String> tags(String arrayKey, String field);
    }

    /** Metadata for one library item. Null when it has no art route. No network. */
    static ArtStill still(JSONObject meta) {
        if (meta == null) return null;
        return still(new Fields() {
            @Override public String text(String key) { return meta.optString(key, ""); }

            @Override public int number(String key) { return meta.optInt(key, 0); }

            @Override public List<String> tags(String arrayKey, String field) {
                List<String> tags = new ArrayList<>();
                JSONArray array = meta.optJSONArray(arrayKey);
                if (array == null) return tags;
                for (int i = 0; i < array.length() && tags.size() < 3; i++) {
                    JSONObject one = array.optJSONObject(i);
                    if (one == null) continue;
                    tags.add(one.optString(field, ""));
                }
                return tags;
            }
        });
    }

    static ArtStill still(Fields meta) {
        if (meta == null) return null;
        String path = meta.text("art");
        if (!ArtStill.artPath(path)) return null;
        String title = ArtStill.clean(meta.text("title"));
        if (title.length() > 80) title = title.substring(0, 80).trim();
        return new ArtStill(path, title,
                ArtStill.yearOf(meta.number("year"), meta.text("originallyAvailableAt")),
                ArtStill.detailOf(meta.text("summary"), meta.text("tagline"),
                        meta.text("studio"), meta.text("contentRating"), meta.tags("Genre", "tag")));
    }

    private static byte[] fetch(String base, String path, String secret, boolean allowRedirect) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = (HttpURLConnection) URI.create(base + path).toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("Accept", "image/jpeg,image/png,image/webp");
            conn.setRequestProperty("X-Plex-Product", "CleanYourTV");
            conn.setRequestProperty("X-Plex-Client-Identifier", "cleanyourtv");
            conn.setRequestProperty("X-Plex-Token", secret);
            int code = conn.getResponseCode();
            if (allowRedirect && code >= 300 && code < 400 && code != 304) {
                String next = ArtRedirect.sameHostTarget(base, conn.getHeaderField("Location"));
                close(null, conn);
                conn = null;
                if (next == null) return null;
                return fetch(base, next, secret, false);
            }
            if (code != 200) return null;
            int length = conn.getContentLength();
            in = conn.getInputStream();
            if (in == null) return null;
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] block = new byte[8192];
            int total = 0;
            boolean overflow = false;
            int n;
            while ((n = in.read(block)) >= 0) {
                if (total + n > ArtImage.CAP) {
                    overflow = true;
                    break;
                }
                buf.write(block, 0, n);
                total += n;
            }
            return ArtImage.accepted(buf.toByteArray(), length, overflow);
        } catch (Exception ignored) {
            return null;
        } finally {
            close(in, conn);
        }
    }

    private static void close(InputStream in, HttpURLConnection conn) {
        if (in != null) {
            try {
                in.close();
            } catch (Exception ignored) {
            }
        }
        if (conn != null) conn.disconnect();
    }

    private static boolean hasPath(List<ArtStill> arts, String path) {
        for (ArtStill art : arts) if (art.path.equals(path)) return true;
        return false;
    }

    private static List<String> libraries(String secret) throws Exception {
        List<String> bases = new ArrayList<>();
        JSONObject root = PlexClient.get(secret, "/library/sections");
        JSONObject container = root.optJSONObject("MediaContainer");
        JSONArray dirs = container == null ? null : container.optJSONArray("Directory");
        if (dirs == null) return bases;
        for (int i = 0; i < dirs.length() && bases.size() < 8; i++) {
            JSONObject dir = dirs.optJSONObject(i);
            if (dir == null) continue;
            String kind = sectionKind(dir.optString("type", ""));
            String key = dir.optString("key", "");
            if (kind.isEmpty() || !PlexClient.digits(key)) continue;
            // Home Videos and other personal libraries are never a wallpaper or an idle still.
            if (PlexLibraries.personal(dir.optString("agent", ""), dir.optString("title", ""))) continue;
            bases.add("/library/sections/" + key + "/all?type=" + kind);
        }
        return bases;
    }

    /** Recently added, recently watched, then a random slice of the rest of that library. */
    private static List<ArtStill> oneLibrary(String secret, String base) {
        List<ArtStill> bucket = new ArrayList<>();
        collect(secret, base + "&sort=addedAt:desc&limit=8", bucket, 8);
        collect(secret, base + "&sort=lastViewedAt:desc&limit=8", bucket, 16);
        collect(secret, base + "&sort=random&limit=28", bucket, 44);
        return bucket;
    }

    /** Movie items are type 1. Show items are type 2, the series art rather than an episode still. */
    private static String sectionKind(String type) {
        if ("movie".equals(type)) return "1";
        if ("show".equals(type)) return "2";
        return "";
    }

    private static void collect(String secret, String path, List<ArtStill> arts, int cap) {
        if (arts.size() >= cap) return;
        try {
            JSONObject root = PlexClient.get(secret, path);
            JSONObject container = root.optJSONObject("MediaContainer");
            JSONArray metas = container == null ? null : container.optJSONArray("Metadata");
            if (metas == null) return;
            for (int i = 0; i < metas.length() && arts.size() < cap; i++) {
                JSONObject meta = metas.optJSONObject(i);
                if (meta != null && PlexLibraries.personalItem(meta.optString("guid", ""))) continue;
                ArtStill still = still(meta);
                if (still != null && !hasPath(arts, still.path)) arts.add(still);
            }
        } catch (Exception ignored) {
            // One sort can fail. The other stills in this library stay.
        }
    }
}
