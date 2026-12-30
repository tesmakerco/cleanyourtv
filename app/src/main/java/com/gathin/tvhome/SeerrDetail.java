package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.SystemClock;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.net.Uri;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;

import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The pages that open over the launcher, one on top of the other: a title (TitlePage), a person, a genre, search,
 * a season's episodes. Back closes one page, and focus goes back to what opened it.
 */
final class SeerrDetail {
    private static final String POSTER = "https://image.tmdb.org/t/p/w185";
    private static final String FACE = "https://image.tmdb.org/t/p/w342";

    private static FrameLayout stack;
    private static final List<View> pages = new ArrayList<>();
    private static final List<Integer> tokens = new ArrayList<>();
    private static int nextGen;
    /** Set when a trailer is handed to YouTube. Cleared on the next resume. */
    private static boolean trailerOut;
    /** Back that finishes YouTube can also reach this activity. Swallow that one. */
    private static long swallowBackUntil;
    /** Closing a page must not snap Discover back to the top while focus returns to its poster. */
    private static boolean holdChrome;
    /** Episode stills. Two threads, so a fast move down the list does not wait on one decode. */
    private static final ExecutorService STILLS = Executors.newFixedThreadPool(2, r -> {
        Thread thread = new Thread(r, "episode-still");
        thread.setDaemon(true);
        return thread;
    });

    static final android.os.Handler POLL = new android.os.Handler(android.os.Looper.getMainLooper());
    /** The download loop of each open title page that has one. A closed page takes itself off. */
    static final List<Runnable> POLLS = new ArrayList<>();
    static boolean pollStopped;

    private SeerrDetail() {}

    static void show(Activity activity, SeerrClient.Hit hit, Runnable onChanged) {
        TitlePage.open(activity, hit, onChanged, true);
    }

    /** Remote Home closes the whole stack. The title page is gone. */
    static void close(Activity activity) {
        dismiss(activity);
    }

    /** True while a title, actor, or tag page is covering Home. The app row must not take focus. */
    static boolean open() {
        return stack != null && !pages.isEmpty();
    }

    /**
     * The remote's Play or Play/Pause key on a title page plays its trailer, from wherever focus is on the page.
     * Pages without a trailer (or none shown yet) leave the key alone.
     */
    static boolean playKey(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && code != KeyEvent.KEYCODE_MEDIA_PLAY) return false;
        View page = open() ? top() : null;
        Object button = page == null ? null : page.getTag(R.id.trailerButton);
        if (!(button instanceof View)) return false;
        View trailer = (View) button;
        if (trailer.getVisibility() != View.VISIBLE || !trailer.isClickable()) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) trailer.performClick();
        return true;
    }

    /** YouTube closed. Keep the title that opened it, and ignore the Back that closed YouTube. */
    static void onResume() {
        if (pollStopped) {
            pollStopped = false;
            for (Runnable poll : new ArrayList<>(POLLS)) {
                POLL.removeCallbacks(poll);
                POLL.post(poll);
            }
        }
        if (!trailerOut) return;
        trailerOut = false;
        if (!open()) return;
        swallowBackUntil = SystemClock.uptimeMillis() + 700;
        View page = top();
        Object remembered = page == null ? null : page.getTag();
        if (!(remembered instanceof View)) return;
        View focus = (View) remembered;
        // The app row posts its own focus on resume. This runs after that, on the title.
        focus.post(() -> {
            if (open() && focus.isShown() && focus.isFocusable()) focus.requestFocus();
        });
    }

    static boolean consumeBack(Activity activity) {
        if (pages.isEmpty() || stack == null) return false;
        long now = SystemClock.uptimeMillis();
        if (swallowBackUntil != 0 && now < swallowBackUntil) {
            swallowBackUntil = 0;
            return true;
        }
        if (pages.size() == 1) {
            holdChrome = true;
            int[] scrollIds = {R.id.watchScroll};
            int[] kept = new int[scrollIds.length];
            for (int i = 0; i < scrollIds.length; i++) {
                View scroll = activity.findViewById(scrollIds[i]);
                kept[i] = scroll instanceof ScrollView ? scroll.getScrollY() : 0;
            }
            dismiss(activity);
            for (int i = 0; i < scrollIds.length; i++) {
                View scroll = activity.findViewById(scrollIds[i]);
                if (scroll instanceof ScrollView && scroll.getScrollY() != kept[i]) {
                    ((ScrollView) scroll).scrollTo(0, kept[i]);
                }
            }
            restoreReturn();
            return true;
        }
        pop();
        return true;
    }

    /** Home went behind another app. The download loops wait, and nothing is asked of Seerr meanwhile. */
    static void onStop() {
        pollStopped = true;
        for (Runnable poll : POLLS) POLL.removeCallbacks(poll);
    }

    private static View returnTo;

    /** The poster a closing page will return to. A row that rebuilds itself re-points this. */
    static View returnTile() {
        return returnTo;
    }

    /** True while Back is putting focus back on the poster under a page that just closed. */
    static boolean holdingChrome() {
        return holdChrome;
    }

    /** The poster or genre card to focus when the last page closes. */
    static void noteReturn(View tile) {
        returnTo = tile;
    }

    private static void restoreReturn() {
        View tile = returnTo;
        returnTo = null;
        if (tile == null || !tile.isShown() || !tile.isFocusable()) {
            holdChrome = false;
            return;
        }
        tile.post(() -> {
            if (tile.isShown() && tile.isFocusable()) tile.requestFocus();
            holdChrome = false;
        });
    }

    /** Genre cards and genre chips open this list as their own page. */
    static void openGenre(Activity activity, boolean movies, int genreId, String name) {
        if (activity == null || genreId <= 0) return;
        String[] sorts = movies ? SeerrClient.MOVIE_SORTS : SeerrClient.SERIES_SORTS;
        int[] labels = {R.string.seerr_sort_popular, R.string.seerr_sort_rating, R.string.seerr_sort_newest,
                R.string.seerr_sort_oldest, R.string.seerr_sort_title};
        Browse page = new Browse(activity, name == null || name.isEmpty() ? activity.getString(R.string.seerr_genre) : name);
        int[] chosen = {0};
        List<TextView> chips = new ArrayList<>();
        LinearLayout strip = page.strip(14);
        for (int i = 0; i < labels.length; i++) {
            TextView chip = rowButton(activity, activity.getString(labels[i]), page.density, page.face);
            chip.setTextSize(14);
            int index = i;
            Glass.paint(chip, i == 0 ? Glass.PICKED : Glass.REST, 22);
            chip.setOnFocusChangeListener((view, focused) -> {
                Glass.paint(chip, focused ? Glass.FOCUSED : index == chosen[0] ? Glass.PICKED : Glass.REST, 22);
                Glass.lift(chip, focused, Glass.LIFT);
            });
            chip.setOnClickListener(view -> {
                if (chosen[0] == index) return;
                TextView before = chips.get(chosen[0]);
                chosen[0] = index;
                Glass.paint(before, Glass.REST, 22);
                page.clear();
                loadGenre(page, movies, genreId, sorts[index], 1, page.epoch);
            });
            page.deck.listen(chip);
            chips.add(chip);
            strip.addView(chip);
        }
        page.deck.row(() -> chips).grid(() -> page.tiles, PosterGrid.COLUMNS);
        mount(activity, page.sheet.page, chips.get(0));
        loadGenre(page, movies, genreId, sorts[0], 1, page.epoch);
    }

    private static void loadGenre(Browse page, boolean movies, int genreId, String sort, int at, int epoch) {
        SeerrClient.catalog(page.activity, movies, sort, genreId, at, RowPager.TAKE, (hits, more, error) -> {
            if (page.gone() || page.epoch != epoch) return;
            if (at == 1) page.complain(error);
            page.append(hits, null);
            if (at == 1) page.first();
            if (more && hits != null && !hits.isEmpty() && at < 4) {
                loadGenre(page, movies, genreId, sort, at + 1, epoch);
            }
        });
    }

    /** A page of posters under a heading: a genre, a keyword, a person's films, or search results. */
    private static final class Browse {
        final Activity activity;
        final int gen;
        final float density;
        final Typeface face, medium;
        final Sheet sheet;
        final TextView heading;
        final FocusDeck deck = new FocusDeck();
        final LinearLayout rows;
        final LinearLayout grid;
        final List<View> tiles = new ArrayList<>();
        /** Goes up when the list starts over, so an answer for the old one is dropped. */
        int epoch;

        Browse(Activity activity, String title) {
            this.activity = activity;
            gen = token();
            density = activity.getResources().getDisplayMetrics().density;
            face = activity.getResources().getFont(R.font.outfit_regular);
            medium = activity.getResources().getFont(R.font.outfit_medium);
            sheet = sheet(activity, density);
            heading = heading(activity, title, medium);
            deck.listen(heading);
            sheet.column.addView(heading);
            rows = new LinearLayout(activity);
            rows.setOrientation(LinearLayout.VERTICAL);
            rows.setClipChildren(false);
            grid = grid();
            sheet.scroll.deep = grid;
            sheet.column.addView(rows, wide(0));
            sheet.column.addView(grid, wide(16));
        }

        LinearLayout grid() {
            LinearLayout made = new LinearLayout(activity);
            made.setOrientation(LinearLayout.VERTICAL);
            made.setClipChildren(false);
            made.setFocusable(false);
            return made;
        }

        LinearLayout strip(int top) {
            GlideRow scroll = new GlideRow(activity);
            LinearLayout strip = rowStrip(activity);
            scroll.addView(strip);
            LinearLayout.LayoutParams lp = wide(top);
            lp.leftMargin = -Math.round(Glass.HALO_DP * density);
            rows.addView(scroll, lp);
            return strip;
        }

        LinearLayout.LayoutParams wide(int top) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Math.round(top * density);
            return lp;
        }

        boolean gone() {
            return !alive(gen) || activity.isDestroyed();
        }

        void clear() {
            epoch++;
            grid.removeAllViews();
            tiles.clear();
        }

        void append(List<SeerrClient.Hit> hits, Runnable onChanged) {
            if (hits != null && !hits.isEmpty()) fill(grid, tiles, hits, onChanged);
            else if (tiles.isEmpty()) note();
        }

        void fill(LinearLayout into, List<View> list, List<SeerrClient.Hit> hits, Runnable onChanged) {
            List<View> added = PosterGrid.append(activity, into, hits, face, (tile, hit) -> {
                rememberFocus(tile);
                TitlePage.open(activity, hit, onChanged, false);
            });
            for (View tile : added) deck.listen(tile);
            list.addAll(added);
        }

        void note() {
            TextView note = emptyNote(activity, face, density);
            deck.listen(note);
            grid.addView(note);
            tiles.add(note);
        }

        /** The list is in: focus moves from the heading, which only held it, to the first tile. */
        void first() {
            boolean had = heading.hasFocus();
            if (had && top() == sheet.page) deck.enter(-1, 1);
            if (!heading.hasFocus()) heading.setFocusable(false);
        }

        void complain(String error) {
            if (!"refused".equals(error) && !"failed".equals(error)) return;
            Toast.makeText(activity, "refused".equals(error) ? R.string.seerr_refused : R.string.seerr_failed,
                    Toast.LENGTH_SHORT).show();
        }
    }

    /** Titles for one keyword. */
    static void openTag(Activity activity, String mediaType, SeerrClient.Tag tag, Runnable onChanged) {
        if (activity == null || tag == null || tag.id <= 0) return;
        String name = tag.name.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + tag.name.substring(1);
        Browse page = new Browse(activity, name);
        page.deck.grid(() -> page.tiles, PosterGrid.COLUMNS);
        mount(activity, page.sheet.page, page.heading);
        SeerrClient.tagged(activity, mediaType, tag, (hits, error) -> {
            if (page.gone()) return;
            page.complain(error);
            page.append(hits, onChanged);
            page.first();
        });
    }

    /** Search has a page of its own: results come as you type, people first, then titles. */
    static void openSearch(Activity activity) {
        Browse page = new Browse(activity, "");
        page.heading.setVisibility(View.GONE);
        page.heading.setFocusable(false);
        float density = page.density;
        EditText field = new EditText(activity);
        field.setId(View.generateViewId());
        field.setHint(R.string.search_hint);
        field.setSingleLine(true);
        field.setTextSize(20);
        field.setTypeface(page.face);
        field.setTextColor(0xFFFFFFFF);
        field.setHintTextColor(0x99FFFFFF);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        field.setDefaultFocusHighlightEnabled(false);
        field.setPadding(Math.round(22 * density), Math.round(12 * density), Math.round(22 * density), Math.round(12 * density));
        styleField(field, false);
        field.setOnFocusChangeListener((view, focused) -> styleField(field, focused));
        page.rows.addView(field, page.wide(0));

        TextView status = new TextView(activity);
        status.setTextColor(0x99FFFFFF);
        status.setTextSize(15);
        status.setTypeface(page.face);
        page.rows.addView(status, page.wide(12));
        List<View> faces = new ArrayList<>();
        LinearLayout people = page.strip(4);
        page.deck.row(() -> List.of(field)).row(() -> faces).grid(() -> page.tiles, PosterGrid.COLUMNS);

        Runnable look = () -> {
            String words = field.getText().toString().trim();
            page.clear();
            if (words.length() < 2) {
                faces.clear();
                people.removeAllViews();
                status.setText("");
                return;
            }
            status.setText(R.string.seerr_searching);
            int epoch = page.epoch;
            SeerrClient.find(activity, words, (hits, found, error) -> {
                if (page.gone() || page.epoch != epoch) return;
                faces.clear();
                people.removeAllViews();
                status.setText("refused".equals(error) ? activity.getString(R.string.seerr_refused)
                        : error != null ? activity.getString(R.string.seerr_failed)
                        : hits.isEmpty() && found.isEmpty() ? activity.getString(R.string.seerr_none) : "");
                for (SeerrClient.Person person : found) {
                    View card = personCard(activity, person, POSTER, density, page.face, page.medium);
                    card.setOnClickListener(view -> {
                        rememberFocus(view);
                        openPerson(activity, person, null);
                    });
                    page.deck.listen(card);
                    faces.add(card);
                    people.addView(card);
                }
                if (!hits.isEmpty()) page.fill(page.grid, page.tiles, hits, null);
            });
        };
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                // Wait for a pause in the typing. Each letter is not a question for Seerr.
                field.removeCallbacks(look);
                field.postDelayed(look, 400);
            }
        });
        InputMethodManager keyboard = activity.getSystemService(InputMethodManager.class);
        field.setOnEditorActionListener((view, action, event) -> {
            keyboard.hideSoftInputFromWindow(field.getWindowToken(), 0);
            page.deck.enter(0, 1);
            return true;
        });
        field.setOnClickListener(view -> keyboard.showSoftInput(field, 0));
        // Left and right belong to the cursor.
        FocusRows.listen(field, (view, code, event) -> {
            if (code == KeyEvent.KEYCODE_DPAD_CENTER && event.getAction() == KeyEvent.ACTION_DOWN) {
                keyboard.showSoftInput(field, 0);
                return true;
            }
            if (code != KeyEvent.KEYCODE_DPAD_DOWN && code != KeyEvent.KEYCODE_DPAD_UP) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_DPAD_DOWN) {
                keyboard.hideSoftInputFromWindow(field.getWindowToken(), 0);
                page.deck.enter(0, 1);
            }
            return true;
        });
        mount(activity, page.sheet.page, field);
        field.postDelayed(() -> {
            if (!page.gone() && field.hasFocus()) keyboard.showSoftInput(field, 0);
        }, 250);
    }

    private static void styleField(EditText field, boolean focused) {
        float density = field.getResources().getDisplayMetrics().density;
        GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                focused ? new int[]{0x40FFFFFF, 0x29FFFFFF} : new int[]{0x29FFFFFF, 0x0FFFFFFF});
        glass.setCornerRadius(26 * density);
        glass.setStroke(Math.max(1, Math.round((focused ? 2 : 1) * density)), focused ? 0xF2FFFFFF : 0x30FFFFFF);
        field.setBackground(glass);
    }

    /** The whole of a story or a life, when its page had to cut it short. */
    static void openText(Activity activity, String title, String text) {
        if (text == null || text.isEmpty()) return;
        Browse page = new Browse(activity, title);
        page.heading.setMaxLines(2);
        TextView body = new TextView(activity);
        body.setText(text);
        body.setTextColor(0xE6FFFFFF);
        // A very long one takes smaller letters, so it still fits on one screen.
        body.setTextSize(text.length() > 1400 ? 15 : 18);
        body.setLineSpacing(0, 1.18f);
        body.setTypeface(page.face);
        LinearLayout.LayoutParams lp = page.wide(16);
        lp.rightMargin = Math.round(90 * page.density);
        page.rows.addView(body, lp);
        mount(activity, page.sheet.page, page.heading);
    }

    interface Pick {
        void onPick(int index);
    }

    /** A short list over the page under it. Select picks and closes it, Back only closes it. */
    static void choose(Activity activity, String title, List<String> names, int picked, Pick pick) {
        token();
        float density = activity.getResources().getDisplayMetrics().density;
        Typeface medium = activity.getResources().getFont(R.font.outfit_medium);
        FrameLayout page = new FrameLayout(activity);
        page.setBackgroundColor(0xE0100E14);
        page.setClickable(true);
        page.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setClipChildren(false);
        TextView label = heading(activity, title, medium);
        label.setFocusable(false);
        label.setTextSize(24);
        label.setPadding(Math.round(6 * density), 0, 0, Math.round(10 * density));
        list.addView(label);
        FocusDeck deck = new FocusDeck();
        View open = null;
        for (int i = 0; i < names.size(); i++) {
            TextView row = rowButton(activity, names.get(i), density, medium);
            int index = i;
            Glass.paint(row, i == picked ? Glass.PICKED : Glass.REST, 22);
            row.setOnFocusChangeListener((view, focused) -> {
                Glass.paint(row, focused ? Glass.FOCUSED : index == picked ? Glass.PICKED : Glass.REST, 22);
                Glass.lift(row, focused, 1.03f);
            });
            row.setOnClickListener(view -> {
                pop();
                pick.onPick(index);
            });
            deck.listen(row);
            deck.row(() -> List.of(row));
            list.addView(row, new LinearLayout.LayoutParams(
                    Math.round(300 * density), ViewGroup.LayoutParams.WRAP_CONTENT));
            if (i == picked || open == null) open = row;
        }
        page.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        mount(activity, page, open);
    }

    /**
     * Season page. Episode names stay on the left. Moving through them fills the right side
     * with that episode. Play and Mark watched live there. The show page keeps its own marks.
     */
    static void openEpisodes(Activity activity, SeerrClient.Hit show, SeerrClient.Hit season) {
        if (activity == null || season == null) return;
        if (!(activity.findViewById(android.R.id.content) instanceof FrameLayout)) return;
        int gen = ++nextGen;
        tokens.add(gen);
        float density = activity.getResources().getDisplayMetrics().density;
        Typeface face = activity.getResources().getFont(R.font.outfit_regular);
        Typeface medium = activity.getResources().getFont(R.font.outfit_medium);
        Sheet sheet = sheet(activity, density);
        TextView title = heading(activity, season.title == null ? "" : season.title, medium);
        title.setFocusable(false);
        title.setFocusableInTouchMode(false);
        sheet.column.addView(title);

        int screenH = activity.getResources().getDisplayMetrics().heightPixels;
        int splitH = screenH - Math.round((28 + 28 + 44 + 12) * density);
        if (splitH < Math.round(240 * density)) splitH = Math.round(240 * density);
        int stillH = Math.min(Math.round(188 * density), (int) (splitH * 0.42f));
        int stillW = stillH * 16 / 9;

        LinearLayout split = new LinearLayout(activity);
        split.setOrientation(LinearLayout.HORIZONTAL);
        split.setFocusable(false);
        split.setClipChildren(false);
        LinearLayout.LayoutParams splitLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, splitH);
        splitLp.topMargin = Math.round(12 * density);
        sheet.column.addView(split, splitLp);

        ScrollView listScroll = new ScrollView(activity);
        listScroll.setFocusable(false);
        listScroll.setFillViewport(true);
        listScroll.setVerticalScrollBarEnabled(false);
        listScroll.setClipToPadding(false);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setFocusable(false);
        list.setClipChildren(false);
        listScroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        split.addView(listScroll, new LinearLayout.LayoutParams(
                Math.round(300 * density), ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout detail = new LinearLayout(activity);
        detail.setOrientation(LinearLayout.VERTICAL);
        detail.setFocusable(false);
        detail.setClipChildren(false);
        LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        detailLp.setMarginStart(Math.round(28 * density));
        split.addView(detail, detailLp);

        ImageView still = new ImageView(activity);
        still.setScaleType(ImageView.ScaleType.CENTER_CROP);
        still.setFocusable(false);
        FrameLayout stillFrame = SeerrShelves.roundArt(activity, still, stillW, stillH, 8 * density);
        detail.addView(stillFrame, new LinearLayout.LayoutParams(stillW, stillH));

        TextView epTitle = new TextView(activity);
        epTitle.setTextColor(0xFFFFFFFF);
        epTitle.setTextSize(22);
        epTitle.setMaxLines(2);
        epTitle.setTypeface(medium);
        epTitle.setFocusable(false);
        LinearLayout.LayoutParams epTitleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        epTitleLp.topMargin = Math.round(12 * density);
        detail.addView(epTitle, epTitleLp);

        TextView epSub = new TextView(activity);
        epSub.setTextColor(0x99FFFFFF);
        epSub.setTextSize(14);
        epSub.setTypeface(face);
        epSub.setFocusable(false);
        LinearLayout.LayoutParams epSubLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        epSubLp.topMargin = Math.round(2 * density);
        detail.addView(epSub, epSubLp);

        TextView overview = new TextView(activity);
        overview.setTextColor(0xD9FFFFFF);
        overview.setTextSize(15);
        overview.setMaxLines(4);
        overview.setEllipsize(android.text.TextUtils.TruncateAt.END);
        overview.setTypeface(face);
        overview.setFocusable(false);
        LinearLayout.LayoutParams overviewLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        overviewLp.topMargin = Math.round(8 * density);
        detail.addView(overview, overviewLp);

        TextView play = rowButton(activity, activity.getString(R.string.seerr_play), density, medium);
        TextView mark = rowButton(activity, "", density, face);
        play.setVisibility(View.GONE);
        mark.setVisibility(View.GONE);
        SeerrClient.Hit[] current = {null};
        play.setOnClickListener(v -> {
            if (current[0] != null) SeerrPage.play(activity, current[0]);
        });
        play.setOnFocusChangeListener((view, focused) -> styleAction(play, focused, density, true));
        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setFocusable(false);
        actions.setClipChildren(false);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = Math.round(14 * density);
        LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        markLp.setMarginStart(Math.round(10 * density));
        actions.addView(play);
        actions.addView(mark, markLp);
        detail.addView(actions, actionsLp);

        int[] stamp = {0};
        String[] shownPath = {""};
        mount(activity, sheet.page, null);
        PlexClient.children(activity, season, (kids, error) -> {
            if (!alive(gen) || activity.isDestroyed()) return;
            List<View> names = new ArrayList<>();
            SeerrClient.Hit firstHit = null;
            TextView firstName = null;
            if (kids == null || kids.isEmpty()) {
                TextView note = emptyNote(activity, face, density);
                list.addView(note);
                names.add(note);
            } else {
                for (SeerrClient.Hit episode : kids) {
                    if (episode == null || !"episode".equals(episode.plexType)) continue;
                    String label = episode.subtitle == null || episode.subtitle.isEmpty()
                            ? episode.title : episode.subtitle + "   " + episode.title;
                    TextView name = rowButton(activity, label, density, medium);
                    name.setMaxLines(1);
                    name.setSingleLine(true);
                    name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    name.setOnFocusChangeListener((view, focused) -> {
                        styleAction(name, focused, density, true);
                        if (!focused) return;
                        showEpisode(activity, show, episode, name, play, mark, still, epTitle, epSub,
                                overview, current, stamp, shownPath, gen, density);
                    });
                    name.setOnClickListener(v -> {
                        if (play.isFocusable()) play.requestFocus();
                        else if (mark.isFocusable()) mark.requestFocus();
                    });
                    LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (!names.isEmpty()) nameLp.topMargin = Math.round(6 * density);
                    list.addView(name, nameLp);
                    names.add(name);
                    if (firstHit == null) {
                        firstHit = episode;
                        firstName = name;
                    }
                }
            }
            wireEpisodeNames(names);
            if (firstHit != null && firstName != null) {
                showEpisode(activity, show, firstHit, firstName, play, mark, still, epTitle, epSub,
                        overview, current, stamp, shownPath, gen, density);
                TextView focus = firstName;
                focus.post(() -> {
                    if (top() == sheet.page && focus.isFocusable()) focus.requestFocus();
                });
            } else if (!names.isEmpty()) {
                View note = names.get(0);
                note.post(() -> {
                    if (top() == sheet.page && note.isFocusable()) note.requestFocus();
                });
            }
        });
    }

    /** Up and down stay in the episode list. Right is filled in when that episode is shown. */
    private static void wireEpisodeNames(List<View> names) {
        if (names == null) return;
        for (int i = 0; i < names.size(); i++) {
            View name = names.get(i);
            int id = name.getId();
            if (id == View.NO_ID) continue;
            int up = i == 0 ? id : names.get(i - 1).getId();
            int down = i + 1 < names.size() ? names.get(i + 1).getId() : id;
            name.setNextFocusLeftId(id);
            name.setNextFocusUpId(up);
            name.setNextFocusDownId(down);
            if (name.getNextFocusRightId() == View.NO_ID) name.setNextFocusRightId(id);
        }
    }

    /** Paint one episode on the right. A late still is dropped when the list has moved on. */
    private static void showEpisode(Activity activity, SeerrClient.Hit show, SeerrClient.Hit episode,
                                    TextView from, TextView play, TextView mark, ImageView still,
                                    TextView epTitle, TextView epSub, TextView overview,
                                    SeerrClient.Hit[] current, int[] stamp, String[] shownPath,
                                    int gen, float density) {
        if (episode == null || from == null || current == null) return;
        current[0] = episode;
        if (show != null && (episode.playServer == null || episode.playServer.isEmpty())) {
            episode.playServer = show.playServer;
        }
        epTitle.setText(episode.title == null ? "" : episode.title);
        String sub = episode.subtitle == null ? "" : episode.subtitle;
        epSub.setText(sub);
        epSub.setVisibility(sub.isEmpty() ? View.GONE : View.VISIBLE);
        String about = episode.overview == null ? "" : episode.overview;
        overview.setText(about);
        overview.setVisibility(about.isEmpty() ? View.GONE : View.VISIBLE);
        boolean playable = episode.playKey != null && episode.playKey.matches("[0-9]{1,12}")
                && episode.playServer != null && episode.playServer.matches("[A-Za-z0-9]{8,64}");
        play.setVisibility(playable ? View.VISIBLE : View.GONE);
        play.setFocusable(playable);
        play.setClickable(playable);
        styleAction(play, play.hasFocus(), density, true);
        bindMark(activity, episode, mark, null, density);
        int right = playable ? play.getId() : (mark.isFocusable() ? mark.getId() : from.getId());
        from.setNextFocusRightId(right);
        int back = from.getId();
        play.setNextFocusLeftId(back);
        play.setNextFocusUpId(play.getId());
        play.setNextFocusDownId(mark.isFocusable() ? mark.getId() : play.getId());
        play.setNextFocusRightId(mark.isFocusable() ? mark.getId() : play.getId());
        mark.setNextFocusLeftId(playable ? play.getId() : back);
        mark.setNextFocusRightId(mark.getId());
        mark.setNextFocusUpId(playable ? play.getId() : mark.getId());
        mark.setNextFocusDownId(mark.getId());
        String path = episode.still == null ? "" : episode.still;
        if (path.equals(shownPath[0])) return;
        shownPath[0] = path;
        int mine = ++stamp[0];
        still.setImageDrawable(null);
        if (path.isEmpty()) return;
        STILLS.execute(() -> {
            // Focus has already moved on down the list: this still would never be shown.
            if (stamp[0] != mine) return;
            // The frame is small. The 1280 by 720 backdrop size was four times the pixels it can show.
            byte[] bytes = PlexArtwork.bytes(activity, path, 640, 360);
            if (bytes == null || bytes.length == 0 || stamp[0] != mine) return;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (bitmap == null) return;
            activity.runOnUiThread(() -> {
                if (!alive(gen) || stamp[0] != mine || activity.isDestroyed()) {
                    bitmap.recycle();
                    return;
                }
                still.setImageBitmap(bitmap);
            });
        });
    }

    static TextView rowButton(Activity activity, String text, float density, Typeface face) {
        TextView button = new TextView(activity);
        button.setId(View.generateViewId());
        button.setText(text);
        button.setTextSize(16);
        button.setTypeface(face);
        button.setFocusable(true);
        button.setFocusableInTouchMode(true);
        button.setClickable(true);
        int h = Math.round(16 * density);
        int v = Math.round(8 * density);
        button.setPadding(h, v, h, v);
        styleAction(button, false, density, true);
        button.setOnFocusChangeListener((view, focused) -> styleAction(button, focused, density, true));
        return button;
    }

    static void bindMark(Activity activity, SeerrClient.Hit hit, TextView mark, Runnable onChanged,
                                 float density) {
        if (mark == null || hit == null) return;
        boolean on = PlexClient.digits(hit.markKey);
        mark.setVisibility(on ? View.VISIBLE : View.GONE);
        mark.setFocusable(on);
        mark.setClickable(on);
        if (!on) return;
        boolean done = hit.watched >= 3;
        mark.setText(done ? R.string.plex_mark_unwatched : R.string.plex_mark_watched);
        styleAction(mark, mark.hasFocus(), density, true);
        mark.setOnFocusChangeListener((view, focused) -> styleAction(mark, focused, density, true));
        mark.setOnClickListener(v -> {
            mark.setClickable(false);
            PlexClient.mark(activity, hit.markKey, !done, ok -> {
                if (activity.isDestroyed()) return;
                mark.setClickable(true);
                if (!ok) {
                    Toast.makeText(activity, R.string.plex_off, Toast.LENGTH_SHORT).show();
                    return;
                }
                hit.watched = done ? 1 : 3;
                if (done) hit.progress = 0;
                bindMark(activity, hit, mark, onChanged, density);
                if (onChanged != null) onChanged.run();
            });
        });
    }

    static void openPerson(Activity activity, SeerrClient.Person seed, Runnable onChanged) {
        if (activity == null || seed == null || seed.id <= 0) return;
        Browse page = new Browse(activity, seed.name == null ? "" : seed.name);
        float density = page.density;
        // The portrait stands on the left, and the name moves in beside it over the story.
        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setClipChildren(false);
        page.sheet.column.removeView(page.heading);
        page.sheet.column.addView(top, 0, page.wide(0));
        ImageView photo = new ImageView(activity);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int photoW = Math.round(124 * density), photoH = Math.round(168 * density);
        FrameLayout frame = SeerrShelves.roundArt(activity, photo, photoW, photoH, 10 * density);
        LinearLayout.LayoutParams frameLp = new LinearLayout.LayoutParams(photoW, photoH);
        frameLp.rightMargin = Math.round(24 * density);
        top.addView(frame, frameLp);
        frame.setVisibility(seed.photo.isEmpty() ? View.GONE : View.VISIBLE);
        if (!seed.photo.isEmpty()) SeerrShelves.bindImage(activity, photo, seed.photo, FACE);
        LinearLayout text = new LinearLayout(activity);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setClipChildren(false);
        top.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        text.addView(page.heading);
        TextView known = new TextView(activity);
        known.setTextColor(0xB3FFFFFF);
        known.setTextSize(14);
        known.setTypeface(page.face);
        text.addView(known, page.wide(2));
        TextView bio = new TextView(activity);
        bio.setTextColor(0xD9FFFFFF);
        bio.setTextSize(15);
        bio.setLineSpacing(0, 1.1f);
        bio.setMaxLines(4);
        bio.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bio.setTypeface(page.face);
        int glow = Math.round(10 * density);
        bio.setPadding(glow, glow / 2, glow, glow / 2);
        bio.setDefaultFocusHighlightEnabled(false);
        bio.setOnFocusChangeListener((view, focused) -> TitlePage.glow(bio, focused));
        bio.setVisibility(View.GONE);
        LinearLayout.LayoutParams bioLp = page.wide(4);
        bioLp.leftMargin = -glow;
        text.addView(bio, bioLp);

        List<View> more = new ArrayList<>();
        page.deck.listen(bio);
        bio.setFocusable(false);
        page.deck.row(() -> List.of(bio)).grid(() -> page.tiles, PosterGrid.COLUMNS)
                .grid(() -> more, PosterGrid.COLUMNS);
        mount(activity, page.sheet.page, page.heading);

        SeerrClient.person(activity, seed.id, person -> {
            if (page.gone() || person == null) return;
            if (!person.name.isEmpty()) page.heading.setText(person.name);
            known.setText(person.known);
            known.setVisibility(person.known.isEmpty() ? View.GONE : View.VISIBLE);
            if (!person.bio.isEmpty()) {
                bio.setText(person.bio);
                bio.setVisibility(View.VISIBLE);
                bio.setOnClickListener(view -> {
                    rememberFocus(bio);
                    openText(activity, page.heading.getText().toString(), person.bio);
                });
                bio.post(() -> {
                    android.text.Layout layout = bio.getLayout();
                    bio.setFocusable(layout != null && layout.getLineCount() > 0
                            && layout.getEllipsisCount(layout.getLineCount() - 1) > 0);
                });
            }
            if (!person.photo.isEmpty()) {
                frame.setVisibility(View.VISIBLE);
                SeerrShelves.bindImage(activity, photo, person.photo, FACE);
            }
            // What they are known for comes first: a director's films above the parts they played.
            List<SeerrClient.Hit> one = person.maker ? person.made : person.acting;
            List<SeerrClient.Hit> two = person.maker ? person.acting : person.made;
            int oneName = person.maker ? R.string.person_made : R.string.person_acting;
            int twoName = person.maker ? R.string.person_acting : R.string.person_made;
            if (one.isEmpty()) {
                one = two;
                oneName = twoName;
                two = new ArrayList<>();
            }
            if (one.isEmpty()) {
                page.note();
            } else {
                // Both lists share the grid block, so the page glides from one to the other line by line.
                page.grid.addView(sectionLabel(activity, activity.getString(oneName), page.medium, density));
                page.fill(page.grid, page.tiles, one, onChanged);
                if (!two.isEmpty()) {
                    TextView label = sectionLabel(activity, activity.getString(twoName), page.medium, density);
                    page.grid.addView(label, page.wide(22));
                    page.fill(page.grid, more, two, onChanged);
                }
            }
            page.first();
        });
    }

    private static Sheet sheet(Activity activity, float density) {
        FrameLayout page = new FrameLayout(activity);
        page.setBackgroundColor(0xFF100E14);
        page.setClickable(true);
        page.setFocusable(false);
        page.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        PageScroll scroll = new PageScroll(activity);
        page.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        int pad = Math.round(DiscoverPage.EDGE * density);
        column.setPadding(pad, Math.round(28 * density), pad, Math.round(28 * density));
        scroll.addView(column, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return new Sheet(page, scroll, column);
    }

    static void mount(Activity activity, FrameLayout page, View focus) {
        ViewGroup root = activity.findViewById(android.R.id.content);
        if (!(root instanceof FrameLayout)) return;
        if (stack == null || stack.getParent() == null) {
            stack = new FrameLayout(activity);
            root.addView(stack, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            pages.clear();
            guardHome(activity, true);
        }
        if (!pages.isEmpty() && pages.get(pages.size() - 1) instanceof ViewGroup) {
            ((ViewGroup) pages.get(pages.size() - 1)).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        }
        page.setTag(focus);
        pages.add(page);
        stack.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (focus != null) {
            focus.post(() -> {
                if (top() == page && focus.isFocusable()) focus.requestFocus();
            });
        }
    }

    private static void pop() {
        if (pages.isEmpty()) return;
        View page = pages.remove(pages.size() - 1);
        if (!tokens.isEmpty()) tokens.remove(tokens.size() - 1);
        if (page.getParent() instanceof ViewGroup) ((ViewGroup) page.getParent()).removeView(page);
        if (pages.isEmpty()) {
            removeStack();
            return;
        }
        View under = pages.get(pages.size() - 1);
        if (under instanceof ViewGroup) {
            ((ViewGroup) under).setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        }
        Object tag = under.getTag();
        if (tag instanceof View) {
            View focus = (View) tag;
            focus.post(() -> {
                if (top() == under && focus.isFocusable()) focus.requestFocus();
            });
        }
    }

    static void dismiss(Activity activity) {
        nextGen++;
        pages.clear();
        tokens.clear();
        // Every title page is gone: their download loops end now, not on their next tick.
        for (Runnable poll : POLLS) POLL.removeCallbacks(poll);
        POLLS.clear();
        removeStack();
    }

    private static void removeStack() {
        if (stack != null && stack.getContext() instanceof Activity) guardHome((Activity) stack.getContext(), false);
        if (stack != null && stack.getParent() instanceof ViewGroup) {
            ((ViewGroup) stack.getParent()).removeView(stack);
        }
        stack = null;
    }

    /**
     * While a title page covers Home, nothing under it takes focus. Up from the page's top row used to
     * land on the hidden clock bar, where one more Up opens the screensaver.
     */
    private static void guardHome(Activity activity, boolean covered) {
        View home = activity.findViewById(R.id.root);
        if (!(home instanceof ViewGroup)) return;
        ((ViewGroup) home).setDescendantFocusability(covered
                ? ViewGroup.FOCUS_BLOCK_DESCENDANTS : ViewGroup.FOCUS_BEFORE_DESCENDANTS);
    }

    /** A new page's own number. {@link #alive} is false once that page has closed. */
    static int token() {
        int gen = ++nextGen;
        tokens.add(gen);
        return gen;
    }

    static boolean alive(int gen) {
        return tokens.contains(gen);
    }

    static View top() {
        return pages.isEmpty() ? null : pages.get(pages.size() - 1);
    }

    /** The page under this view should take focus again here. */
    static void rememberFocus(View focused) {
        View page = pageOf(focused);
        if (page != null) page.setTag(focused);
    }

    private static View pageOf(View focused) {
        View current = focused;
        while (current != null) {
            if (current.getParent() == stack) return current;
            if (!(current.getParent() instanceof View)) return null;
            current = (View) current.getParent();
        }
        return null;
    }

    private static final class Sheet {
        final FrameLayout page;
        final PageScroll scroll;
        final LinearLayout column;

        Sheet(FrameLayout page, PageScroll scroll, LinearLayout column) {
            this.page = page;
            this.scroll = scroll;
            this.column = column;
        }
    }

    /** A face with a name and what they did here. Select opens their page, so the focused one gets a white ring. */
    static View personCard(Activity activity, SeerrClient.Person person, String size, float density,
                           Typeface face, Typeface medium) {
        int width = Math.round(92 * density), photo = Math.round(72 * density);
        LinearLayout card = new LinearLayout(activity);
        card.setId(View.generateViewId());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setClickable(true);
        FocusRows.quiet(card);
        card.setContentDescription(person.role.isEmpty() ? person.name : person.name + ", " + person.role);
        FrameLayout round = new FrameLayout(activity);
        round.setBackgroundColor(0xFF39333F);
        round.setClipToOutline(true);
        round.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        if (person.photo.isEmpty()) {
            TextView letters = cardText(activity, initials(person.name), 24, 0xB3FFFFFF, medium);
            letters.setGravity(Gravity.CENTER);
            round.addView(letters, new FrameLayout.LayoutParams(photo, photo));
        } else {
            ImageView image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            round.addView(image, new FrameLayout.LayoutParams(photo, photo));
            SeerrShelves.bindImage(activity, image, person.photo, size);
        }
        LinearLayout.LayoutParams roundLp = new LinearLayout.LayoutParams(photo, photo);
        roundLp.topMargin = Math.round(4 * density);
        card.addView(round, roundLp);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setStroke(Math.max(2, Math.round(3 * density)), 0xF5FFFFFF);
        TextView name = cardText(activity, person.name, 12, 0xD9FFFFFF, face);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        nameLp.topMargin = Math.round(6 * density);
        card.addView(name, nameLp);
        TextView role = cardText(activity, person.role, 11, 0x99FFFFFF, face);
        card.addView(role, new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.setOnFocusChangeListener((view, focused) -> {
            round.setForeground(focused ? ring : null);
            name.setTextColor(focused ? 0xFFFFFFFF : 0xD9FFFFFF);
            view.setPivotX(view.getWidth() * 0.5f);
            view.setPivotY(photo * 0.5f);
            view.animate().scaleX(focused ? 1.07f : 1f).scaleY(focused ? 1.07f : 1f).setDuration(120).start();
        });
        return card;
    }

    private static TextView cardText(Activity activity, String text, int size, int color, Typeface type) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(type);
        view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setGravity(Gravity.CENTER_HORIZONTAL);
        return view;
    }

    private static String initials(String name) {
        String[] parts = name.trim().split("\\s+");
        String first = parts[0].substring(0, Math.min(1, parts[0].length()));
        String last = parts.length > 1 ? parts[parts.length - 1].substring(0, 1) : "";
        return (first + last).toUpperCase(java.util.Locale.ROOT);
    }

    private static TextView heading(Activity activity, String text, Typeface medium) {
        TextView title = new TextView(activity);
        title.setId(View.generateViewId());
        title.setText(text);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(30);
        title.setMaxLines(2);
        title.setTypeface(medium);
        title.setFocusable(true);
        title.setClickable(false);
        return title;
    }

    private static TextView emptyNote(Activity activity, Typeface face, float density) {
        TextView note = new TextView(activity);
        note.setId(View.generateViewId());
        note.setText(R.string.seerr_none);
        note.setTextColor(0x99FFFFFF);
        note.setTextSize(16);
        note.setTypeface(face);
        note.setFocusable(true);
        note.setClickable(false);
        int pad = Math.round(8 * density);
        note.setPadding(0, pad, 0, pad);
        note.setOnFocusChangeListener((view, focused) -> note.setTextColor(focused ? 0xFFFFFFFF : 0x99FFFFFF));
        return note;
    }

    static TextView sectionLabel(Activity activity, String text, Typeface face, float density) {
        TextView label = new TextView(activity);
        label.setText(text);
        label.setTextColor(0xF2FFFFFF);
        label.setTextSize(16);
        label.setIncludeFontPadding(false);
        label.setTypeface(face);
        // Room for the focus ring of the row under it.
        label.setPadding(0, 0, 0, Math.round(8 * density));
        return label;
    }

    static LinearLayout rowStrip(Activity activity) {
        LinearLayout strip = new LinearLayout(activity);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setFocusable(false);
        strip.setClipChildren(false);
        strip.setClipToPadding(false);
        return strip;
    }

    /** Trailers play in the launcher's own player (TrailerActivity), signed out and out of the YouTube app. */
    static void openTrailer(Activity activity, String key) {
        if (activity == null || !TrailerActivity.validKey(key)) return;
        View page = top();
        if (page != null) {
            View focus = activity.getCurrentFocus();
            if (focus != null) page.setTag(focus);
        }
        try {
            trailerOut = true;
            activity.startActivity(TrailerActivity.intent(activity, key));
            activity.overridePendingTransition(0, 0);
        } catch (RuntimeException e) {
            trailerOut = false;
            openTrailerInYouTube(activity, key);
        }
    }

    /** The old way, kept for a video that will not play embedded: the YouTube app's standalone player. */
    static void openTrailerInYouTube(Activity activity, String key) {
        if (activity == null || key == null || !key.matches("[A-Za-z0-9_-]{11}")) return;
        // YouTube on TV crashes on vnd.youtube. The watch URL opens its ShellActivity.
        Uri watch = Uri.parse("https://www.youtube.com/watch?v=" + key);
        if (startTrailer(activity, watch, "com.google.android.youtube.tv")) return;
        if (startTrailer(activity, watch, "com.google.android.youtube")) return;
        if (!startTrailer(activity, watch, null)) {
            Toast.makeText(activity, R.string.seerr_trailer_missing, Toast.LENGTH_SHORT).show();
        }
    }

    private static boolean startTrailer(Activity activity, Uri data, String pkg) {
        Intent intent = new Intent(Intent.ACTION_VIEW, data);
        if (pkg != null) intent.setPackage(pkg);
        // Standalone player, then one Back. MainActivity keeps YouTube's own screens under the video.
        intent.putExtra("force_fullscreen", true);
        intent.putExtra("finish_on_ended", true);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TASK
                | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        View page = top();
        if (page != null) {
            View focus = activity.getCurrentFocus();
            if (focus != null) page.setTag(focus);
        }
        try {
            trailerOut = true;
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException ignored) {
            trailerOut = false;
            return false;
        } catch (RuntimeException ignored) {
            trailerOut = false;
            return false;
        }
    }

    /**
     * Play, Request, Trailer, Mark watched, Episodes and the like: glass pills (Glass). A button that only says where a
     * request stands (live false, "Approved") is fainter at rest, and grey on white when focused.
     */
    static void styleAction(TextView action, boolean focused, float density, boolean live) {
        Glass.paint(action, focused ? Glass.FOCUSED : live ? Glass.REST : Glass.MUTED, 22);
        if (focused && !live) action.setTextColor(0xFF5A5562);
        Glass.lift(action, focused, Glass.LIFT);
    }
}
