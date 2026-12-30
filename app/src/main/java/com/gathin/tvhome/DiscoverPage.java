package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Discover. The header stays where Home has it. Under it the focused title is described over its own
 * backdrop, and the poster rows slide past underneath, one row at a time.
 *
 * The first row is Search and a jump to each group of rows. A row grows sideways as focus nears its end.
 * Rows and posters move with translation only, so nothing is laid out again while they slide.
 */
final class DiscoverPage {
    /** Left edge of everything on Discover, Lights and the title pages: the tabs' own edge. In dp. */
    static final int EDGE = 38;
    private static final int HERO_H = 146;
    private static final int CHIP_ROW = 44, LABEL_TOP = 8, LABEL = LABEL_TOP + 30, POSTER_ROW = LABEL + 156 + 14, GENRE_W = 196, GENRE_H = 110;
    private static final int LAST_PAGE = 4;
    private static final long SLIDE_MS = 220;

    private static final class Line {
        final String key;
        final FrameLayout block;
        final LinearLayout strip;
        final List<View> tiles = new ArrayList<>();
        final List<SeerrClient.Hit> hits = new ArrayList<>();
        final List<SeerrClient.Genre> genres = new ArrayList<>();
        final RowPager pager = new RowPager();
        /** Width of one step along the row, or 0 for the chips. */
        int step;
        int at;

        Line(String key, FrameLayout block, LinearLayout strip) {
            this.key = key;
            this.block = block;
            this.strip = strip;
        }
    }

    private static final class Ui {
        Activity activity;
        FrameLayout stage;
        View hero, window;
        TextView title, meta, about;
        LinearLayout column;
        final List<Line> lines = new ArrayList<>();
        float density;
        Typeface face, medium;
    }

    private static Ui ui;

    private DiscoverPage() {}

    static void bind(Activity activity) {
        FrameLayout stage = activity.findViewById(R.id.discoverStage);
        if (stage == null) return;
        Ui made = new Ui();
        made.activity = activity;
        made.stage = stage;
        made.density = activity.getResources().getDisplayMetrics().density;
        made.face = activity.getResources().getFont(R.font.outfit_regular);
        made.medium = activity.getResources().getFont(R.font.outfit_medium);
        ui = made;
        stage.removeAllViews();

        LinearLayout hero = new LinearLayout(activity);
        hero.setOrientation(LinearLayout.VERTICAL);
        made.title = text(34, 0xFFFFFFFF, made.medium, 1);
        made.title.setLetterSpacing(-0.01f);
        made.title.setIncludeFontPadding(false);
        made.meta = text(14, 0xD9FFFFFF, made.face, 1);
        made.about = text(15, 0xCCFFFFFF, made.face, 3);
        made.about.setLineSpacing(0, 1.08f);
        hero.addView(made.title, wide(0));
        hero.addView(made.meta, wide(6));
        hero.addView(made.about, wide(6));
        FrameLayout.LayoutParams heroLp = new FrameLayout.LayoutParams(dp(600), dp(HERO_H));
        heroLp.leftMargin = dp(EDGE);
        stage.addView(hero, heroLp);

        // The window the rows slide in. It reaches both screen edges, so a poster leaves at the glass.
        FrameLayout window = new FrameLayout(activity);
        window.setClipChildren(true);
        made.column = new LinearLayout(activity);
        made.column.setOrientation(LinearLayout.VERTICAL);
        made.column.setClipChildren(false);
        window.addView(made.column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams windowLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        stage.addView(window, windowLp);
        made.hero = hero;
        made.window = window;
        place(dp(116));
        buildChips();
        note(R.string.seerr_shelves_loading);
    }

    /** Everything starts under the header, wherever that ends. {@code top} is in pixels from the top of the screen. */
    static void place(int top) {
        if (ui == null) return;
        int[] tops = {top, top + dp(HERO_H)};
        View[] views = {ui.hero, ui.window};
        for (int i = 0; i < views.length; i++) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) views[i].getLayoutParams();
            if (lp.topMargin == tops[i]) continue;
            lp.topMargin = tops[i];
            views[i].setLayoutParams(lp);
        }
    }

    /** Shown or hidden with the Discover tab. It opens on the first row. */
    static void onPage(Activity activity, boolean shown) {
        if (ui == null || ui.activity != activity) return;
        boolean ready = SeerrClient.ready(activity);
        ui.stage.setVisibility(shown && ready ? View.VISIBLE : View.GONE);
        if (!shown || !ready) return;
        ui.column.animate().cancel();
        ui.column.setTranslationY(0f);
        openHero();
    }

    /** Nothing to show yet, or no answer: the reason stands where a title would. */
    static void note(int text) {
        if (ui == null) return;
        boolean had = ui.column.hasFocus();
        while (ui.lines.size() > 1) ui.column.removeView(ui.lines.remove(ui.lines.size() - 1).block);
        buildChips();
        ui.title.setText("");
        ui.meta.setText("");
        ui.about.setText(text);
        if (text == R.string.seerr_failed) {
            chip(ui.lines.get(0), R.string.discover_again, () -> SeerrShelves.retryDiscover(ui.activity));
        }
        if (had) focus(0);
    }

    static void setRows(List<SeerrClient.Row> rows) {
        if (ui == null || rows == null) return;
        boolean had = ui.column.hasFocus();
        while (ui.lines.size() > 1) ui.column.removeView(ui.lines.remove(ui.lines.size() - 1).block);
        for (SeerrClient.Row row : rows) {
            boolean genres = !row.genres.isEmpty();
            if (!genres && row.hits.isEmpty()) continue;
            Line line = line(row.key, genres ? LABEL + GENRE_H + 14 : POSTER_ROW);
            TextView label = text(16, 0xF2FFFFFF, ui.medium, 1);
            label.setIncludeFontPadding(false);
            label.setText(SeerrShelves.titleFor(row.key));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(EDGE);
            lp.topMargin = dp(LABEL_TOP);
            line.block.addView(label, lp);
            line.step = (genres ? dp(GENRE_W) : SeerrShelves.artWidth(ui.density)) + SeerrShelves.artGap(ui.density);
            line.genres.addAll(row.genres);
            addHits(line, row.hits);
            line.pager.startAt(2);
        }
        // The column is as tall as all its rows. Sized to the window it would be cut off as it slides.
        int height = 0;
        for (Line line : ui.lines) height += line.block.getLayoutParams().height;
        ViewGroup.LayoutParams tall = ui.column.getLayoutParams();
        tall.height = height;
        ui.column.setLayoutParams(tall);
        buildChips();
        build(2);
        openHero();
        if (had) focus(0);
    }

    static View focusTarget() {
        if (ui == null || ui.lines.isEmpty() || ui.lines.get(0).tiles.isEmpty()) return null;
        return ui.lines.get(0).tiles.get(ui.lines.get(0).at);
    }

    /** Back in the rows goes to the top of the page. From there it leaves for Home. */
    static boolean consumeBack(Activity activity) {
        if (ui == null || ui.activity != activity || !ui.column.hasFocus() || ui.lines.get(0).block.hasFocus()) return false;
        ui.lines.get(0).at = 0;
        focus(0);
        return true;
    }

    // ---- the rows

    private static Line line(String key, int height) {
        FrameLayout block = new FrameLayout(ui.activity);
        block.setClipChildren(false);
        LinearLayout strip = new LinearLayout(ui.activity);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setClipChildren(false);
        FrameLayout.LayoutParams stripLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stripLp.leftMargin = dp(EDGE);
        stripLp.topMargin = dp("chips".equals(key) ? 2 : LABEL);
        // A row wider than the screen keeps its full width.
        block.addView(strip, stripLp);
        ui.column.addView(block, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(height)));
        Line line = new Line(key, block, strip);
        ui.lines.add(line);
        return line;
    }

    /** Search, then a jump to each kind of row that is on the page. */
    private static void buildChips() {
        Line chips = ui.lines.isEmpty() ? line("chips", CHIP_ROW) : ui.lines.get(0);
        int kept = chips.block.hasFocus() ? chips.at : 0;
        View root = chips.block.hasFocus() ? chips.strip : null;
        chips.strip.removeAllViews();
        chips.tiles.clear();
        chips.at = 0;
        chip(chips, R.string.discover_search, () -> SeerrDetail.openSearch(ui.activity));
        String[][] groups = {{"trending"}, {"movies"}, {"series"}, {"upcoming_movies", "upcoming_series"}, {"movie_genres", "series_genres"}};
        int[] names = {R.string.seerr_shelf_trending, R.string.discover_movies, R.string.discover_shows,
                R.string.discover_soon, R.string.discover_genres};
        for (int g = 0; g < groups.length; g++) {
            int to = -1;
            for (String key : groups[g]) if (to < 0) to = indexOf(key);
            if (to < 0) continue;
            String[] group = groups[g];
            chip(chips, names[g], () -> {
                for (String key : group) {
                    int row = indexOf(key);
                    if (row < 0) continue;
                    focus(row);
                    return;
                }
            });
        }
        if (root != null) {
            chips.at = Math.min(kept, chips.tiles.size() - 1);
            focus(0);
        }
    }

    private static int indexOf(String key) {
        for (int i = 0; i < ui.lines.size(); i++) if (ui.lines.get(i).key.equals(key)) return i;
        return -1;
    }

    private static void chip(Line line, int label, Runnable open) {
        TextView chip = text(14, 0xFFFFFFFF, ui.medium, 1);
        chip.setText(label);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(16), dp(7), dp(16), dp(7));
        chip.setClickable(true);
        chip.setDefaultFocusHighlightEnabled(false);
        if (label == R.string.discover_search) {
            android.graphics.drawable.Drawable icon = ui.activity.getDrawable(R.drawable.ic_search);
            if (icon != null) {
                icon = icon.mutate();
                icon.setBounds(0, 0, dp(16), dp(16));
                chip.setCompoundDrawables(icon, null, null, null);
                chip.setCompoundDrawablePadding(dp(8));
            }
        }
        paintChip(chip, false);
        chip.setOnFocusChangeListener((view, focused) -> {
            paintChip(chip, focused);
            if (focused) landed(line, chip);
        });
        chip.setOnClickListener(view -> {
            SeerrDetail.noteReturn(chip);
            open.run();
        });
        FocusRows.listen(chip, (view, code, event) -> key(line, view, event));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        // The pill is painted a halo in from its view, so the first one is pulled out to the page's edge.
        if (line.tiles.isEmpty()) lp.leftMargin = -Math.round(Glass.HALO_DP * ui.density);
        else lp.leftMargin = dp(4);
        line.strip.addView(chip, lp);
        line.tiles.add(chip);
    }

    private static void paintChip(TextView chip, boolean focused) {
        Glass.paint(chip, focused ? Glass.FOCUSED : Glass.REST, 18);
        chip.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(chip.getCurrentTextColor()));
        Glass.lift(chip, focused, Glass.LIFT);
    }

    /** Titles this row does not have yet. Seerr repeats some from page to page. */
    private static int addHits(Line line, List<SeerrClient.Hit> hits) {
        Set<String> have = new HashSet<>();
        for (SeerrClient.Hit hit : line.hits) have.add(hit.mediaType + hit.id);
        int before = line.hits.size();
        for (SeerrClient.Hit hit : hits) {
            if (hit == null || hit.title == null || hit.title.isEmpty() || !have.add(hit.mediaType + hit.id)) continue;
            line.hits.add(hit);
        }
        return line.hits.size() - before;
    }

    /** Draws the posters of every row down to this one. A row further down waits until focus comes near. */
    private static void build(int last) {
        for (int i = 1; i <= last && i < ui.lines.size(); i++) grow(ui.lines.get(i));
    }

    private static void grow(Line line) {
        for (int i = line.tiles.size(); i < line.genres.size(); i++) add(line, genreTile(line, line.genres.get(i)));
        for (int i = line.tiles.size(); i < line.hits.size(); i++) add(line, poster(line, line.hits.get(i)));
    }

    private static void add(Line line, View tile) {
        FocusRows.listen(tile, (view, code, event) -> key(line, view, event));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                line.step - SeerrShelves.artGap(ui.density), ViewGroup.LayoutParams.WRAP_CONTENT);
        if (!line.tiles.isEmpty()) lp.leftMargin = SeerrShelves.artGap(ui.density);
        line.strip.addView(tile, lp);
        line.tiles.add(tile);
    }

    private static View poster(Line line, SeerrClient.Hit hit) {
        Activity activity = ui.activity;
        int width = SeerrShelves.artWidth(ui.density), height = SeerrShelves.artHeight(ui.density);
        FrameLayout tile = new FrameLayout(activity);
        FocusRows.quiet(tile);
        tile.setClickable(true);
        tile.setContentDescription(hit.title);
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        FrameLayout art = SeerrShelves.roundArt(activity, image, width, height, 8 * ui.density);
        tile.addView(art, new FrameLayout.LayoutParams(width, height));
        StatusBadge.add(art, hit, width, ui.density);
        int[] shown = {StatusBadge.kindOf(hit.status)};
        PosterRing.watch(tile, width, height, 8 * ui.density, (view, focused) -> {
            if (!focused) return;
            int now = StatusBadge.kindOf(hit.status);
            if (now != shown[0]) {
                // Requested from its own page since this was drawn.
                while (art.getChildCount() > 1) art.removeViewAt(1);
                StatusBadge.add(art, hit, width, ui.density);
                shown[0] = now;
            }
            describe(hit);
            landed(line, tile);
        });
        tile.setOnClickListener(view -> {
            SeerrDetail.noteReturn(tile);
            SeerrPage.open(activity, hit);
        });
        SeerrShelves.bindPoster(activity, image, hit.posterPath);
        return tile;
    }

    private static View genreTile(Line line, SeerrClient.Genre genre) {
        Activity activity = ui.activity;
        FrameLayout tile = new FrameLayout(activity);
        FocusRows.quiet(tile);
        tile.setClickable(true);
        tile.setContentDescription(genre.name);
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setColorFilter(0x73100E14);
        FrameLayout art = SeerrShelves.roundArt(activity, image, dp(GENRE_W), dp(GENRE_H), 8 * ui.density);
        TextView name = text(18, 0xFFFFFFFF, ui.medium, 2);
        name.setText(genre.name);
        name.setGravity(Gravity.CENTER);
        art.addView(name, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        tile.addView(art, new FrameLayout.LayoutParams(dp(GENRE_W), dp(GENRE_H)));
        boolean movies = !"series_genres".equals(line.key);
        PosterRing.watch(tile, dp(GENRE_W), dp(GENRE_H), 8 * ui.density, (view, focused) -> {
            if (!focused) return;
            ui.title.setText(genre.name);
            ui.meta.setText(SeerrShelves.titleFor(line.key));
            ui.about.setText("");
            DiscoverSpotlight.show(activity, genre.backdrop);
            landed(line, tile);
        });
        tile.setOnClickListener(view -> {
            SeerrDetail.noteReturn(tile);
            SeerrDetail.openGenre(activity, movies, genre.id, genre.name);
        });
        SeerrShelves.bindImage(activity, image, genre.backdrop, "https://image.tmdb.org/t/p/w500");
        return tile;
    }

    // ---- moving about

    private static boolean key(Line line, View from, KeyEvent event) {
        int code = event.getKeyCode();
        boolean arrow = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN;
        if (!arrow) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        int row = ui.lines.indexOf(line);
        int at = line.tiles.indexOf(from);
        if (row < 0 || at < 0) return true;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT && at > 0) {
            line.at = at - 1;
            focus(row);
        } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT && at + 1 < line.tiles.size()) {
            line.at = at + 1;
            focus(row);
        } else if (code == KeyEvent.KEYCODE_DPAD_DOWN && row + 1 < ui.lines.size()) {
            focus(row + 1);
        } else if (code == KeyEvent.KEYCODE_DPAD_UP) {
            if (row > 0) focus(row - 1);
            else FocusRows.focus(ui.activity.findViewById(R.id.tabSearch));
        }
        return true;
    }

    /** Focus the title this row was last on. */
    private static void focus(int row) {
        build(row + 2);
        Line line = ui.lines.get(row);
        if (line.tiles.isEmpty()) return;
        FocusRows.focus(line.tiles.get(Math.min(line.at, line.tiles.size() - 1)));
    }

    /** Focus arrived here: slide the rows, and fetch more when the end of this one is near. */
    private static void landed(Line line, View tile) {
        int row = ui.lines.indexOf(line);
        line.at = Math.max(0, line.tiles.indexOf(tile));
        build(row + 2);
        // The chips and the first row fit together, so nothing moves between those two.
        int up = 0;
        for (int i = 0; row > 1 && i < row; i++) up += ui.lines.get(i).block.getLayoutParams().height;
        slide(ui.column, View.TRANSLATION_Y, -up);
        if (line.step == 0) {
            // Up here the page is about its first row again, not a row left further down.
            openHero();
            return;
        }
        int room = ui.activity.getResources().getDisplayMetrics().widthPixels - dp(EDGE) * 2;
        slide(line.strip, View.TRANSLATION_X, -shift(line.at, line.tiles.size(), line.step,
                SeerrShelves.artGap(ui.density), room));
        if (line.at >= line.tiles.size() - 7) more(line);
    }

    /** How far a row is pushed left: the focused title leads the row, and the last one stops at the right edge. */
    static int shift(int at, int count, int step, int gap, int room) {
        int most = Math.max(0, count * step - gap - room);
        return Math.min(at * step, most);
    }

    private static void slide(View view, android.util.Property<View, Float> way, float to) {
        android.view.ViewPropertyAnimator move = view.animate();
        move.cancel();
        if (way.get(view) == to) return;
        if (way == View.TRANSLATION_X) move.translationX(to);
        else move.translationY(to);
        move.setDuration(SLIDE_MS).setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    private static void more(Line line) {
        if (line.pager.pending() > LAST_PAGE) return;
        Ui mine = ui;
        line.pager.prefetch(mine.activity, (host, page, cb) -> SeerrClient.catalogShelf(host, line.key, page, 20,
                (hits, more, error) -> cb.onBatch(new RowPager.Batch(hits, more), error)), (batch, error) -> {
            if (ui != mine || !mine.lines.contains(line) || error != null || batch == null) return;
            if (addHits(line, batch.hits) > 0) grow(line);
        });
    }

    // ---- the title on top

    /** While no poster has focus the page is about the title its first row is on. */
    private static void openHero() {
        for (Line line : ui.lines) {
            if (line.hits.isEmpty()) continue;
            describe(line.hits.get(Math.min(line.at, line.hits.size() - 1)));
            return;
        }
    }

    private static void describe(SeerrClient.Hit hit) {
        ui.title.setText(hit.title);
        ui.meta.setText(meta(ui.activity, hit));
        ui.about.setText(hit.overview == null ? "" : hit.overview);
        DiscoverSpotlight.show(ui.activity, hit.backdropPath);
    }

    private static String meta(Activity activity, SeerrClient.Hit hit) {
        List<String> parts = new ArrayList<>();
        if (hit.year != null && !hit.year.isEmpty()) parts.add(hit.year);
        parts.add(activity.getString("tv".equals(hit.mediaType) ? R.string.discover_series : R.string.discover_movie));
        if (hit.vote > 0) parts.add(String.format(java.util.Locale.US, "\u2605 %.1f", hit.vote));
        if (StatusBadge.kindOf(hit.status) == StatusBadge.OWNED) parts.add(activity.getString(R.string.discover_in_plex));
        else if (StatusBadge.kindOf(hit.status) == StatusBadge.WAITING) parts.add(activity.getString(R.string.discover_requested));
        return android.text.TextUtils.join("   \u00b7   ", parts);
    }

    private static TextView text(int size, int color, Typeface face, int lines) {
        TextView view = new TextView(ui.activity);
        view.setId(View.generateViewId());
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(face);
        view.setMaxLines(lines);
        if (lines == 1) view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return view;
    }

    private static LinearLayout.LayoutParams wide(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(top);
        return lp;
    }

    private static int dp(float value) {
        return Math.round(value * ui.density);
    }
}
