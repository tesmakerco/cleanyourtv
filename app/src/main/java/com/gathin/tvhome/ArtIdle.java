package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;

import java.util.List;
import java.util.Random;

/**
 * The idle screen: Home's Plex backdrops, one at a time. The first still fades in from black.
 * Later stills crossfade, each a new one at random. Left goes back through the stills that were shown
 * ({@link ShownStills}) and right goes forward, then on to a new one. Either starts the hold again.
 * When every still fails, the clock's own wallpaper is used instead of a black screen.
 */
final class ArtIdle {
    private static final long FADE_IN_MS = 5_000L;
    private static final long CROSS_MS = 2_800L;
    private static final long HOLD_MS = 30_000L;

    /** told when a still is on screen, and when none of them decoded. */
    interface Frame {
        void shown(ArtStill still);
        void missed();
    }

    private final Activity activity;
    private final ImageView front;
    private final ImageView back;
    private final List<ArtStill> stills;
    private final Frame frame;
    private final Random order = new Random();
    private final ShownStills history = new ShownStills();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int index;
    /** The still {@link #prefetch} is decoding. Advance shows that one, then picks another. */
    private int upcoming = -1;
    private int generation;
    private boolean started;
    private boolean showing;
    private Bitmap ready;

    ArtIdle(Activity activity, ImageView front, ImageView back, List<ArtStill> stills, int index, Frame frame) {
        this.activity = activity;
        this.front = front;
        this.back = back;
        this.stills = stills;
        this.frame = frame;
        this.index = stills.isEmpty() ? 0 : Math.floorMod(index, stills.size());
        front.setAlpha(0f);
        front.setVisibility(View.VISIBLE);
        if (back != null) {
            back.setAlpha(0f);
            back.setVisibility(View.VISIBLE);
        }
    }

    void start() {
        if (started || stills.isEmpty()) return;
        started = true;
        load(index, true, 0, 0);
    }

    void stop() {
        generation++;
        handler.removeCallbacksAndMessages(null);
        front.animate().cancel();
        if (back != null) back.animate().cancel();
        if (ready != null) {
            ready.recycle();
            ready = null;
        }
    }

    /**
     * Back to the still that was on screen before, or forward again. Right on the newest one brings a new
     * still. Left on the oldest one stays. The 30 second hold starts again.
     */
    void step(int direction) {
        if (stills.size() < 2 || activity.isDestroyed() || history.current() == ShownStills.NONE) return;
        int to = direction < 0 ? history.back() : history.forward();
        if (to != ShownStills.NONE) {
            handler.removeCallbacksAndMessages(null);
            load(to, false, 0, direction);
        } else if (direction > 0) {
            handler.removeCallbacksAndMessages(null);
            advance();
        }
    }

    ArtStill current() {
        if (stills.isEmpty()) return null;
        return stills.get(Math.floorMod(index, stills.size()));
    }

    /** {@code direction} is -1 or 1 for a step through the history, and 0 for a still that is new to it. */
    private void load(int at, boolean first, int tries, int direction) {
        if (activity.isDestroyed()) return;
        if (tries >= stills.size()) {
            if (!showing && frame != null) frame.missed();
            return;
        }
        int gen = ++generation;
        ArtStill still = stills.get(at);
        new Thread(() -> {
            byte[] bytes = PlexClient.artBytes(activity, still.path);
            Bitmap bitmap = bytes == null ? null : BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            activity.runOnUiThread(() -> {
                if (gen != generation || activity.isDestroyed()) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                if (bitmap == null) {
                    if (direction == 0) load((at + 1) % stills.size(), first, tries + 1, 0);
                    else skip(direction);
                    return;
                }
                if (direction == 0) history.add(at);
                index = at;
                place(bitmap, first);
                if (frame != null) frame.shown(still);
                upcoming = nextStill(at);
                prefetch(upcoming);
                handler.removeCallbacksAndMessages(null);
                handler.postDelayed(this::advance, HOLD_MS);
            });
        }, "art-idle").start();
    }

    /** A still from the history would not load. Try the next one that way, or stay on what is showing. */
    private void skip(int direction) {
        int to = direction < 0 ? history.back() : history.forward();
        if (to != ShownStills.NONE) {
            load(to, false, 0, direction);
            return;
        }
        history.stayOn(index);
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(this::advance, HOLD_MS);
    }

    private void place(Bitmap bitmap, boolean first) {
        front.animate().cancel();
        // A crossfade cut short by a step must stop, or its still comes up over this one.
        if (back != null) back.animate().cancel();
        swapBitmap(front, bitmap);
        front.setAlpha(0f);
        front.animate().alpha(1f).setDuration(first ? FADE_IN_MS : CROSS_MS).start();
        if (back != null) back.setAlpha(0f);
        showing = true;
    }

    /** The picture after this one, decoded while the current one is on screen. */
    private void prefetch(int at) {
        if (stills.size() < 2 || at == index) return;
        int gen = generation;
        ArtStill still = stills.get(at);
        new Thread(() -> {
            byte[] bytes = PlexClient.artBytes(activity, still.path);
            Bitmap bitmap = bytes == null ? null : BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            activity.runOnUiThread(() -> {
                if (bitmap == null) return;
                if (gen != generation || activity.isDestroyed()) {
                    bitmap.recycle();
                    return;
                }
                if (ready != null) ready.recycle();
                ready = bitmap;
            });
        }, "art-idle").start();
    }

    private void advance() {
        if (activity.isDestroyed() || stills.size() < 2) return;
        int next = upcoming >= 0 && upcoming < stills.size() ? upcoming : nextStill(index);
        upcoming = -1;
        Bitmap pending = ready;
        ready = null;
        int gen = ++generation;
        if (pending == null || back == null) {
            load(next, false, 0, 0);
            return;
        }
        // Counted as shown from the first frame of the fade, so Left during it goes to the one fading out.
        history.add(next);
        back.animate().cancel();
        swapBitmap(back, pending);
        back.setAlpha(0f);
        back.animate().alpha(1f).setDuration(CROSS_MS).withEndAction(() -> {
            if (gen != generation || activity.isDestroyed()) return;
            Bitmap shown = bitmapOf(back);
            if (shown == null) return;
            // Front takes the bitmap. Clearing the back must not recycle it.
            swapBitmap(front, shown);
            front.setAlpha(1f);
            back.setImageDrawable(null);
            back.setAlpha(0f);
            index = next;
            if (frame != null) frame.shown(stills.get(next));
            upcoming = nextStill(next);
            prefetch(upcoming);
            handler.postDelayed(this::advance, HOLD_MS);
        }).start();
    }

    private int nextStill(int current) {
        return history.pick(stills.size(), current, order);
    }

    private static void swapBitmap(ImageView view, Bitmap bitmap) {
        Bitmap old = bitmapOf(view);
        view.setImageBitmap(bitmap);
        if (old != null && old != bitmap) old.recycle();
    }

    private static Bitmap bitmapOf(ImageView view) {
        if (!(view.getDrawable() instanceof BitmapDrawable)) return null;
        return ((BitmapDrawable) view.getDrawable()).getBitmap();
    }
}
