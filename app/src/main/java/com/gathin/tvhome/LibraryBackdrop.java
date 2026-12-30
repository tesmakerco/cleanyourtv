package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.ScrollView;

import java.util.List;
import java.util.Random;

/**
 * Home backdrop from the Plex movie and show libraries. A new still every 30 seconds.
 * The still stays in colour. Rewriting it to grey on each scroll step stalled the jump
 * from the app row to the first shelf, and this GPU never showed that grey.
 * A still that does not decode is skipped. The theme wallpaper stays until one does.
 * The token stays in the Plex client.
 */
final class LibraryBackdrop {
    private static final long INTERVAL = 30_000L;
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static int generation;
    /** Bumped for every decode, so a slow older still cannot cover a newer one. */
    private static int frame;
    private static final Random ORDER = new Random();
    private static List<ArtStill> arts = java.util.Collections.emptyList();
    private static int index;
    /** Last stills Home showed. Idle keeps these after stop() clears the live list. */
    private static List<ArtStill> saved = java.util.Collections.emptyList();
    private static int savedAt;
    private static Bitmap source;
    private static final long LIST_KEEP_MS = 30 * 60 * 1000L;
    /** When the still list was last fetched from Plex. */
    private static long listedAt;
    private static Runnable tick;

    private LibraryBackdrop() {}

    static void start(Activity activity) {
        stop();
        ImageView image = activity.findViewById(R.id.libraryBackdrop);
        View shade = activity.findViewById(R.id.libraryShade);
        ScrollView scroll = activity.findViewById(R.id.watchScroll);
        if (image == null) return;
        int gen = ++generation;
        if (scroll != null) scroll.setOnScrollChangeListener(null);
        tick = () -> {
            if (gen != generation || activity.isDestroyed()) return;
            advance(activity, image, shade, gen);
        };
        // The list is nine Plex requests. Coming back from an app within half an hour uses the last one.
        boolean keep = !saved.isEmpty() && android.os.SystemClock.elapsedRealtime() - listedAt < LIST_KEEP_MS;
        List<ArtStill> kept = keep ? new java.util.ArrayList<>(saved) : null;
        new Thread(() -> {
            List<ArtStill> found = kept != null ? kept : PlexClient.artwork(activity);
            activity.runOnUiThread(() -> {
                if (gen != generation || activity.isDestroyed()) return;
                if (kept == null && !found.isEmpty()) listedAt = android.os.SystemClock.elapsedRealtime();
                arts = found;
                index = arts.isEmpty() ? 0 : ORDER.nextInt(arts.size());
                if (arts.isEmpty()) {
                    // Signed out, or nothing with an art route. The sky and theme wallpaper stay.
                    hide(image, shade);
                    return;
                }
                showAt(activity, image, shade, index, 0, gen);
                HANDLER.postDelayed(tick, INTERVAL);
            });
        }, "plex-art").start();
    }

    static void stop() {
        if (!arts.isEmpty()) {
            saved = new java.util.ArrayList<>(arts);
            savedAt = index;
        }
        generation++;
        if (tick != null) HANDLER.removeCallbacks(tick);
        tick = null;
        arts = java.util.Collections.emptyList();
    }

    /** A copy of the stills Home last showed, for the idle screen. */
    static List<ArtStill> saved() {
        // While Home is only paused the live list is the newest one; stop() has not copied it yet.
        return new java.util.ArrayList<>(arts.isEmpty() ? saved : arts);
    }

    static int savedAt() {
        return arts.isEmpty() ? savedAt : index;
    }

    /** Another still, never the one on screen when there is a choice. */
    private static int nextStill(int size, int current) {
        if (size <= 1) return 0;
        int jump = 1 + ORDER.nextInt(size - 1);
        return (current + jump) % size;
    }

    private static void advance(Activity activity, ImageView image, View shade, int gen) {
        if (arts.isEmpty() || gen != generation) return;
        int next = nextStill(arts.size(), index);
        showAt(activity, image, shade, next, 0, gen);
        if (gen == generation) HANDLER.postDelayed(tick, INTERVAL);
    }

    /** tries counts failed stills in this pass. One full pass with nothing on screen leaves the wallpaper up. */
    private static void showAt(Activity activity, ImageView image, View shade, int at, int tries, int gen) {
        if (gen != generation || activity.isDestroyed()) return;
        if (arts.isEmpty() || tries >= arts.size()) return;
        int frameId = ++frame;
        ArtStill still = arts.get(at);
        new Thread(() -> {
            byte[] bytes = PlexClient.artBytes(activity, still.path);
            Bitmap bitmap = bytes == null ? null : BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            activity.runOnUiThread(() -> {
                if (gen != generation || frameId != frame || activity.isDestroyed()) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                if (bitmap == null) {
                    showAt(activity, image, shade, (at + 1) % arts.size(), tries + 1, gen);
                    return;
                }
                index = at;
                place(image, shade, bitmap);
            });
        }, "plex-art").start();
    }

    private static void place(ImageView image, View shade, Bitmap bitmap) {
        Bitmap old = source;
        source = bitmap;
        image.setImageBitmap(bitmap);
        image.setVisibility(View.VISIBLE);
        if (shade != null) shade.setVisibility(View.VISIBLE);
        if (old != null && old != bitmap) old.recycle();
    }

    private static void hide(ImageView image, View shade) {
        image.setImageDrawable(null);
        image.setVisibility(View.GONE);
        if (shade != null) shade.setVisibility(View.GONE);
        if (source != null) {
            source.recycle();
            source = null;
        }
    }
}
