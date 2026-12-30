package com.gathin.tvhome;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;

/**
 * Discover's spotlight: the focused title's backdrop fills the page behind the rows, shaded so the words and
 * posters stay clear. It waits a moment after focus lands, so running along a row does not load a picture
 * for every poster passed, and it shows only on Discover.
 */
final class DiscoverSpotlight {
    private static final String BASE = "https://image.tmdb.org/t/p/w1280";
    private static final long SETTLE_MS = 260;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static Runnable pending;
    private static String showing = "";
    private static int asked;

    private DiscoverSpotlight() {}

    static void show(Activity activity, String path) {
        if (pending != null) MAIN.removeCallbacks(pending);
        int ask = ++asked;
        if (path == null || path.isEmpty()) {
            // No picture of its own: the page goes back to the plain backdrop, not to the last title's.
            showing = "";
            View spot = activity.findViewById(R.id.discoverSpot);
            if (spot != null) spot.animate().alpha(0f).setDuration(200).start();
            return;
        }
        if (path.equals(showing)) return;
        pending = () -> SeerrShelves.fetchImage(activity, BASE, path, bitmap -> {
            if (ask != asked || activity.isDestroyed()) return;
            View spot = activity.findViewById(R.id.discoverSpot);
            ImageView image = activity.findViewById(R.id.discoverSpotImage);
            if (spot == null || image == null || !TopTabs.showingSearch()) return;
            showing = path;
            spot.setVisibility(View.VISIBLE);
            spot.animate().cancel();
            if (spot.getAlpha() < 0.05f) {
                image.setImageBitmap(bitmap);
                spot.animate().alpha(1f).setDuration(320).start();
            } else {
                // Dip and come back with the new picture: one layer, no second full-screen bitmap.
                spot.animate().alpha(0.35f).setDuration(140).withEndAction(() -> {
                    if (ask != asked) return;
                    image.setImageBitmap(bitmap);
                    spot.animate().alpha(1f).setDuration(260).start();
                }).start();
            }
        });
        MAIN.postDelayed(pending, SETTLE_MS);
    }

    /** Leaving Discover hides it; the last picture comes back with the next poster focused there. */
    static void onPage(Activity activity, boolean discover) {
        if (discover) return;
        if (pending != null) MAIN.removeCallbacks(pending);
        asked++;
        showing = "";
        View spot = activity.findViewById(R.id.discoverSpot);
        ImageView image = activity.findViewById(R.id.discoverSpotImage);
        if (spot == null) return;
        spot.animate().cancel();
        spot.setAlpha(0f);
        spot.setVisibility(View.GONE);
        if (image != null) image.setImageDrawable(null);
    }
}
