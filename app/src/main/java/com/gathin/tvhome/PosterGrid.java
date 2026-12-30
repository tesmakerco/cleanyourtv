package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Poster columns, the same tile as the horizontal rows. */
final class PosterGrid {
    static final int COLUMNS = 7;
    private static final ExecutorService ART = Executors.newFixedThreadPool(3, runnable -> {
        Thread thread = new Thread(runnable, "plex-poster");
        thread.setDaemon(true);
        return thread;
    });
    private static final LruCache<String, Bitmap> POSTERS = new LruCache<>(40);

    interface Opener {
        void open(View tile, SeerrClient.Hit hit);
    }

    private PosterGrid() {}

    static List<View> fill(Activity activity, LinearLayout grid, List<SeerrClient.Hit> hits,
                           Typeface face, Opener opener) {
        grid.removeAllViews();
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setFocusable(false);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        return append(activity, grid, hits, face, opener);
    }

    /** Add poster rows under whatever is already in the grid. */
    static List<View> append(Activity activity, LinearLayout grid, List<SeerrClient.Hit> hits,
                             Typeface face, Opener opener) {
        List<View> tiles = new ArrayList<>();
        if (grid == null || hits == null || hits.isEmpty()) return tiles;
        float density = activity.getResources().getDisplayMetrics().density;
        int width = SeerrShelves.artWidth(density);
        int height = SeerrShelves.artHeight(density);
        int gap = SeerrShelves.artGap(density);
        LinearLayout row = null;
        int col = 0;
        for (SeerrClient.Hit hit : hits) {
            if (hit == null || hit.title == null || hit.title.isEmpty()) continue;
            if (col == 0) {
                row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                row.setFocusable(false);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (grid.getChildCount() > 0) rowLp.topMargin = gap;
                grid.addView(row, rowLp);
            }
            View tile = tile(activity, hit, width, height, density, face, opener);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    width, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (col > 0) lp.setMarginStart(gap);
            row.addView(tile, lp);
            tiles.add(tile);
            col++;
            if (col == COLUMNS) col = 0;
        }
        return tiles;
    }

    static View tile(Activity activity, SeerrClient.Hit hit, int width, int height, float density,
                             Typeface face, Opener opener) {
        FrameLayout tile = new FrameLayout(activity);
        tile.setId(View.generateViewId());
        FocusRows.quiet(tile);
        tile.setClickable(true);
        tile.setClipChildren(false);
        tile.setContentDescription(hit.title);
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        FrameLayout art = SeerrShelves.roundArt(activity, image, width, height, 8 * density);
        tile.addView(art, new FrameLayout.LayoutParams(width, height));
        WatchedMark.bar(art, width, hit.progress, density);
        WatchedMark.dot(art, hit.watched, hit.progress, density);
        StatusBadge.add(art, hit, width, density);
        TextView caption = new TextView(activity);
        caption.setText(hit.title);
        caption.setTextColor(0xD9FFFFFF);
        caption.setTextSize(12);
        caption.setMaxLines(1);
        caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
        caption.setTypeface(face);
        FrameLayout.LayoutParams captionLp = new FrameLayout.LayoutParams(
                width, ViewGroup.LayoutParams.WRAP_CONTENT);
        captionLp.topMargin = height + Math.round(6 * density);
        tile.addView(caption, captionLp);
        PosterRing.watch(tile, width, height, 8 * density, null);
        tile.setOnClickListener(view -> {
            if (opener != null) opener.open(view, hit);
        });
        if (hit.still != null && hit.still.startsWith("/library/")) bindPlex(activity, image, hit.still);
        else SeerrShelves.bindPoster(activity, image, hit.posterPath);
        return tile;
    }

    /** Plex thumb, after the tile is on screen. */
    private static void bindPlex(Activity activity, ImageView image, String path) {
        Bitmap cached = POSTERS.get(path);
        if (cached != null && !cached.isRecycled()) {
            image.setImageBitmap(cached);
            return;
        }
        ART.execute(() -> {
            byte[] bytes = PlexClient.posterBytes(activity, path);
            if (bytes == null || bytes.length == 0) return;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (bitmap == null) return;
            POSTERS.put(path, bitmap);
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed()) return;
                image.setImageBitmap(bitmap);
            });
        });
    }
}
