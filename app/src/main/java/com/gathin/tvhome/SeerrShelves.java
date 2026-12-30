package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.view.ViewOutlineProvider;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Poster rows. Home is Plex: continue watching, recently added movies, recently added shows,
 * recently released movies, and recently released episodes, then recent requests and the watchlist.
 * Discover keeps the Seerr browse lists.
 * On Home the rows continue under the app row, and the continue-watching deck scrolls away with the page.
 * On Discover they sit under the search field. Posters come from the public TMDB image host.
 * The Seerr key and the Plex token are never put on a URL.
 */
final class SeerrShelves {
    /** Shared poster. A little under the old 108×162 so a row title and the next poster both fit. */
    static int artWidth(float density) { return Math.round(104 * density); }
    static int artHeight(float density) { return Math.round(156 * density); }
    static int artGap(float density) { return Math.round(14 * density); }
    private static final String IMAGE = "https://image.tmdb.org/t/p/w185";
    private static final Object POSTER = "poster";
    private static final Object NOTE = "note";
    private static int generation;
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private static final ExecutorService IMAGES = Executors.newFixedThreadPool(8, r -> {
        Thread thread = new Thread(r, "seerr-poster");
        thread.setDaemon(true);
        return thread;
    });
    /** Home rows that still have another Plex page. Keyed by the live poster list. */
    private static final Map<List<View>, PagedLine> PAGE_OF = new IdentityHashMap<>();
    /** Plex home rows. Null until that load finishes. */
    private static List<SeerrClient.Row> homePlex;
    /** Recent requests and the watchlist, drawn under the Plex rows. */
    private static List<SeerrClient.Row> homeTail;
    private static boolean homeLaidOut;
    private static boolean tailAttached;
    private static List<List<View>> homeColumns;
    private static List<View> continuePosters;
    private static View continueBlock;
    private static LinearLayout continueStrip;
    private static TextView continueRefresh;
    private static int continueGen;
    /** The Home rows on screen, in order, with what each one showed. A refresh compares against these. */
    private static final List<HomeLine> HOME_LINES = new ArrayList<>();
    private static boolean homeLoading;
    private static int refreshGen;

    private SeerrShelves() {}

    static void bind(Activity activity) {
        load(activity);
    }

    static void load(Activity activity) {
        LinearLayout home = activity.findViewById(R.id.seerrShelves);
        if (home == null) return;
        int gen = ++generation;
        refreshGen++;
        HOME_LINES.clear();
        homeLoading = false;
        homePlex = null;
        homeTail = null;
        homeLaidOut = false;
        tailAttached = false;
        homeColumns = null;
        continuePosters = null;
        continueBlock = null;
        continueStrip = null;
        continueRefresh = null;
        boolean seerrReady = SeerrClient.ready(activity);
        boolean plexReady = PlexClient.ready(activity);
        if (!seerrReady && !plexReady) {
            showNote(activity, home, R.string.seerr_shelves_off);
            DiscoverPage.note(R.string.seerr_shelves_off);
            return;
        }
        showNote(activity, home, plexReady ? R.string.seerr_shelves_loading : R.string.plex_home_off);
        DiscoverPage.note(seerrReady ? R.string.seerr_shelves_loading : R.string.seerr_shelves_off);
        if (seerrReady) {
            SeerrClient.shelves(activity, (rows, error) -> {
                if (gen != generation || activity.isDestroyed()) return;
                List<SeerrClient.Row> discover = new ArrayList<>();
                List<SeerrClient.Row> tail = new ArrayList<>();
                if (rows != null) {
                    for (SeerrClient.Row row : rows) {
                        if (row == null) continue;
                        if (homeRow(row)) tail.add(row);
                        else discover.add(row);
                    }
                }
                homeTail = tail;
                boolean pageReady = error == null && !discover.isEmpty();
                if (!pageReady) DiscoverPage.note(noteFor(error));
                else DiscoverPage.setRows(discover);
                if (homePlex == null) return;
                if (homeLaidOut && !tailAttached) {
                    appendTail(activity, tail);
                    tailAttached = true;
                } else if (!homeLaidOut) {
                    paintHome(activity, gen);
                }
            });
        }
        if (plexReady) {
            homeLoading = true;
            PlexClient.home(activity, rows -> {
                if (gen != generation || activity.isDestroyed()) {
                    Log.i("PlexRow", "stale");
                    return;
                }
                homeLoading = false;
                homePlex = rows == null ? new ArrayList<>() : rows;
                if (homePlex.isEmpty()) Log.i("PlexRow", "null");
                paintHome(activity, gen);
            });
        } else {
            Log.i("PlexRow", "off");
        }
    }

    /** Asks for Discover's rows again, after Seerr did not answer. Home is left as it is. */
    static void retryDiscover(Activity activity) {
        int gen = generation;
        DiscoverPage.note(R.string.seerr_shelves_loading);
        SeerrClient.shelves(activity, (rows, error) -> {
            if (gen != generation || activity.isDestroyed()) return;
            List<SeerrClient.Row> discover = new ArrayList<>();
            if (rows != null) {
                for (SeerrClient.Row row : rows) if (row != null && !homeRow(row)) discover.add(row);
            }
            if (error != null || discover.isEmpty()) DiscoverPage.note(noteFor(error));
            else DiscoverPage.setRows(discover);
        });
    }

    private static boolean homeRow(SeerrClient.Row row) {
        return "mine".equals(row.key) || "requests".equals(row.key) || "watchlist".equals(row.key);
    }

    private static int noteFor(String error) {
        if ("refused".equals(error)) return R.string.seerr_refused;
        if ("off".equals(error)) return R.string.seerr_shelves_off;
        // Each list hides its own failure, so no lists at all means Seerr was not there.
        return R.string.seerr_failed;
    }

    /** Plex rows, then recent requests and the watchlist once both loads have answered. */
    private static void paintHome(Activity activity, int gen) {
        if (gen != generation || activity.isDestroyed() || homePlex == null) return;
        LinearLayout home = activity.findViewById(R.id.seerrShelves);
        if (home == null) return;
        List<SeerrClient.Row> all = new ArrayList<>();
        // Continue watching is the deck at the top of Home (ContinueDeck), not a shelf.
        for (SeerrClient.Row row : homePlex) if (row != null && !"continue".equals(row.key)) all.add(row);
        if (homeTail != null) all.addAll(homeTail);
        if (all.isEmpty()) {
            showNote(activity, home, R.string.seerr_shelves_empty);
            return;
        }
        boolean grab = !homeLaidOut && home.findFocus() != null;
        showRows(activity, home, all, grab);
        tailAttached = homeTail != null;
    }

    /** Add the Home tail without rebuilding the Plex rows already on screen. */
    private static void appendTail(Activity activity, List<SeerrClient.Row> tail) {
        LinearLayout home = activity.findViewById(R.id.seerrShelves);
        if (home == null || homeColumns == null || tail == null) return;
        for (SeerrClient.Row row : tail) {
            if (row == null || !keeps(row)) continue;
            HomeLine line = appendShelf(activity, home, homeColumns, row.key, row.hits, row.title);
            if (line != null) HOME_LINES.add(line);
        }
    }

    /**
     * Home is in front again: the Home button, Back from Discover or Lights, or a return from Plex or
     * another app. Asks Plex for its rows and Seerr for recent requests and the watchlist, and changes
     * only what changed. A row with the same posters in the same state is not touched, so nothing blinks
     * and focus stays where it is. A row that did change is rebuilt in place and focus goes back to the
     * same position in it. Posters already loaded come from the cache, so they are drawn at once.
     * A load that fails leaves the rows on screen.
     */
    static void refreshHome(Activity activity) {
        if (activity == null) return;
        if (!homeLaidOut || homeColumns == null) {
            // Nothing painted: the first load is still running, or it failed (Plex was down). Try the whole load.
            if (!homeLoading && (PlexClient.ready(activity) || SeerrClient.ready(activity))) load(activity);
            return;
        }
        int gen = generation;
        int mine = ++refreshGen;
        boolean plexReady = PlexClient.ready(activity);
        boolean seerrReady = SeerrClient.ready(activity);
        if (!plexReady && !seerrReady) return;
        Object[] got = new Object[2];
        boolean[] back = new boolean[]{!plexReady, !seerrReady};
        Runnable apply = () -> {
            if (!back[0] || !back[1]) return;
            if (gen != generation || mine != refreshGen || activity.isDestroyed() || !homeLaidOut) return;
            @SuppressWarnings("unchecked")
            List<SeerrClient.Row> plex = (List<SeerrClient.Row>) got[0];
            @SuppressWarnings("unchecked")
            List<SeerrClient.Row> tail = (List<SeerrClient.Row>) got[1];
            // An empty answer from Plex is a failed load, not an empty library: keep what is there.
            if (plex != null && !plex.isEmpty()) homePlex = plex;
            if (tail != null) homeTail = tail;
            applyHome(activity);
        };
        if (plexReady) {
            PlexClient.home(activity, rows -> {
                got[0] = rows;
                back[0] = true;
                apply.run();
            });
        }
        if (seerrReady) {
            SeerrClient.homeTail(activity, (rows, error) -> {
                got[1] = rows;
                back[1] = true;
                apply.run();
            });
        }
    }

    /** Put the newest rows on Home, touching as little as possible. */
    private static void applyHome(Activity activity) {
        LinearLayout home = activity.findViewById(R.id.seerrShelves);
        if (home == null || homeColumns == null) return;
        List<SeerrClient.Row> all = new ArrayList<>();
        if (homePlex != null) {
            for (SeerrClient.Row row : homePlex) {
                if (row != null && !"continue".equals(row.key) && row.hits != null && !row.hits.isEmpty()) all.add(row);
            }
        }
        if (homeTail != null) {
            for (SeerrClient.Row row : homeTail) {
                if (row != null && keeps(row)) all.add(row);
            }
        }
        if (all.isEmpty()) return;
        boolean sameRows = all.size() == HOME_LINES.size();
        for (int i = 0; sameRows && i < all.size(); i++) {
            sameRows = all.get(i).key.equals(HOME_LINES.get(i).key);
        }
        if (sameRows) {
            for (int i = 0; i < all.size(); i++) {
                HomeLine line = HOME_LINES.get(i);
                String now = signature(all.get(i));
                if (now.equals(line.signature)) continue;
                rebuildLine(activity, line, all.get(i), now);
            }
            return;
        }
        // A row appeared or went away. Lay the rows out again and put focus and the page back where they were.
        View focus = activity.getCurrentFocus();
        View back = SeerrDetail.returnTile();
        String focusKey = null;
        String backKey = null;
        int focusAt = -1;
        int backAt = -1;
        for (HomeLine line : HOME_LINES) {
            int at = focus == null ? -1 : line.posters.indexOf(focus);
            if (at >= 0) {
                focusKey = line.key;
                focusAt = at;
            }
            at = back == null ? -1 : line.posters.indexOf(back);
            if (at >= 0) {
                backKey = line.key;
                backAt = at;
            }
        }
        ScrollView scroll = scrollOf(home);
        int y = scroll == null ? 0 : scroll.getScrollY();
        int[] quiet = hush(activity);
        showRows(activity, home, all, false);
        tailAttached = homeTail != null;
        unhush(activity, quiet);
        for (HomeLine line : HOME_LINES) {
            if (line.posters.isEmpty()) continue;
            if (line.key.equals(backKey)) {
                SeerrDetail.noteReturn(line.posters.get(Math.min(backAt, line.posters.size() - 1)));
            }
        }
        if (scroll != null && scroll.getScrollY() != y) scroll.scrollTo(0, y);
        if (focusAt < 0) return;
        View target = null;
        for (HomeLine line : HOME_LINES) {
            if (line.key.equals(focusKey) && !line.posters.isEmpty()) {
                target = line.posters.get(Math.min(focusAt, line.posters.size() - 1));
            }
        }
        // The row that had focus is gone: the first row takes it, as a first paint would.
        if (target == null && !HOME_LINES.isEmpty() && !HOME_LINES.get(0).posters.isEmpty()) {
            target = HOME_LINES.get(0).posters.get(0);
        }
        if (target != null) FocusRows.focus(target);
    }

    /** One row changed. Swap its posters where it stands. */
    private static void rebuildLine(Activity activity, HomeLine line, SeerrClient.Row row, String signature) {
        View focus = activity.getCurrentFocus();
        int was = focus == null ? -1 : line.posters.indexOf(focus);
        // Focus is out past the first page of this row. Leave the row alone until focus has left it.
        if (was >= row.hits.size()) return;
        if (line.label != null && row.title != null && !row.title.isEmpty()) line.label.setText(row.title);
        View back = SeerrDetail.returnTile();
        int backAt = back == null ? -1 : line.posters.indexOf(back);
        float density = activity.getResources().getDisplayMetrics().density;
        int width = artWidth(density);
        int height = artHeight(density);
        // Taking the focused poster out would send focus hunting across Home for one frame.
        int[] quiet = was >= 0 ? hush(activity) : null;
        line.strip.removeAllViews();
        line.posters.clear();
        PAGE_OF.remove(line.posters);
        int shown = 0;
        for (SeerrClient.Hit hit : row.hits) {
            if (hit == null || hit.title == null || hit.title.isEmpty()) continue;
            View tile = poster(activity, hit, width, height, density, homeColumns, line.posters,
                    line.block, line.rowIndex, shown);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (shown > 0) lp.setMarginStart(artGap(density));
            tile.setLayoutParams(lp);
            line.strip.addView(tile);
            line.posters.add(tile);
            shown++;
        }
        line.signature = signature;
        if (quiet != null) unhush(activity, quiet);
        if (row.pageQuery != null && !row.pageQuery.isEmpty()) {
            PagedLine paged = new PagedLine(row.pageQuery, line.posters, line.strip, line.block,
                    homeColumns, line.rowIndex, generation);
            PAGE_OF.put(line.posters, paged);
            paged.pager.startAt(2);
            pullHome(activity, paged);
        }
        if (line.posters.isEmpty()) return;
        if (backAt >= 0) SeerrDetail.noteReturn(line.posters.get(Math.min(backAt, line.posters.size() - 1)));
        if (was >= 0) FocusRows.focus(line.posters.get(Math.min(was, line.posters.size() - 1)));
    }

    /** Stop Home from handing focus to some other view while a row is swapped. Returns what to restore. */
    private static int[] hush(Activity activity) {
        View root = activity.findViewById(R.id.root);
        if (!(root instanceof ViewGroup)) return null;
        int[] was = new int[]{((ViewGroup) root).getDescendantFocusability()};
        ((ViewGroup) root).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        return was;
    }

    private static void unhush(Activity activity, int[] was) {
        View root = activity.findViewById(R.id.root);
        if (was == null || !(root instanceof ViewGroup)) return;
        ((ViewGroup) root).setDescendantFocusability(was[0]);
    }

    private static boolean keeps(SeerrClient.Row row) {
        return row.hits != null && !row.hits.isEmpty();
    }

    private static String signature(SeerrClient.Row row) {
        return row.title + "\n" + signature(row.hits);
    }

    /** What a row shows: each title, its mark, its progress and its poster. Two equal strings need no redraw. */
    static String signature(List<SeerrClient.Hit> hits) {
        StringBuilder out = new StringBuilder();
        if (hits == null) return "";
        for (SeerrClient.Hit hit : hits) {
            if (hit == null || hit.title == null || hit.title.isEmpty()) continue;
            out.append(hit.mediaType).append('/').append(hit.id).append('/').append(hit.markKey)
                    .append('/').append(hit.title).append('/').append(hit.subtitle)
                    .append('/').append(hit.status).append('/').append(hit.watched)
                    .append('/').append(hit.progress).append('/').append(hit.posterPath).append('\n');
        }
        return out.toString();
    }

    /** One Home row on screen. The poster list is the same object FocusRows reads. */
    private static final class HomeLine {
        final String key;
        String signature;
        final List<View> posters;
        final LinearLayout strip;
        final View block;
        final int rowIndex;
        /** The row's heading. The picked person's row changes it with the person. */
        TextView label;

        HomeLine(String key, String signature, List<View> posters, LinearLayout strip, View block, int rowIndex) {
            this.key = key;
            this.signature = signature;
            this.posters = posters;
            this.strip = strip;
            this.block = block;
            this.rowIndex = rowIndex;
        }
    }

    /**
     * Replace Continue watching in place. Used when Home comes back from another app,
     * and when the Refresh chip on that row is selected.
     */
    static void refreshContinue(Activity activity) {
        if (activity == null || continuePosters == null || continueStrip == null) return;
        int gen = ++continueGen;
        int painted = generation;
        PlexClient.continueWatching(activity, row -> {
            if (gen != continueGen || painted != generation || activity.isDestroyed()) return;
            if (row == null || row.hits == null || row.hits.isEmpty()) return;
            applyContinue(activity, row.hits);
        });
    }

    private static void applyContinue(Activity activity, List<SeerrClient.Hit> hits) {
        if (continuePosters == null || continueStrip == null || homeColumns == null || continueBlock == null) return;
        View focus = activity.getCurrentFocus();
        int was = focus == null ? -1 : continuePosters.indexOf(focus);
        boolean onRefresh = focus == continueRefresh;
        float density = activity.getResources().getDisplayMetrics().density;
        int width = artWidth(density);
        int height = artHeight(density);
        int rowIndex = homeColumns.indexOf(continuePosters);
        if (rowIndex < 0) return;
        continueStrip.removeAllViews();
        continuePosters.clear();
        int shown = 0;
        for (SeerrClient.Hit hit : hits) {
            if (hit == null || hit.title == null || hit.title.isEmpty()) continue;
            View tile = poster(activity, hit, width, height, density, homeColumns, continuePosters,
                    continueBlock, rowIndex, shown);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (shown > 0) lp.setMarginStart(artGap(density));
            tile.setLayoutParams(lp);
            continueStrip.addView(tile);
            continuePosters.add(tile);
            shown++;
        }
        if (onRefresh) return;
        if (was >= 0 && !continuePosters.isEmpty()) {
            FocusRows.focus(continuePosters.get(Math.min(was, continuePosters.size() - 1)));
        }
    }

    /** Down from the app row. False when there is nothing under it yet. */
    static boolean focusFirst(Activity activity) {
        return focusIn(activity, R.id.seerrShelves, true);
    }

    private static boolean focusIn(Activity activity, int shelvesId, boolean hideTitle) {
        LinearLayout shelves = activity.findViewById(shelvesId);
        if (shelves == null || !shelves.isShown()) return false;
        View target = firstFocusable(shelves);
        if (target == null) return false;
        if (hideTitle) hideDockTitle(activity);
        return FocusRows.focus(target);
    }

    /** Back from a Home poster returns to the app row. False when focus is not on a poster. */
    static boolean consumeBack(Activity activity) {
        View focus = activity.getCurrentFocus();
        if (focus == null || (focus.getTag() != POSTER && focus.getTag() != NOTE)) return false;
        if (activity instanceof MainActivity) ((MainActivity) activity).focusFirstApp();
        return true;
    }

    private static void showNote(Activity activity, LinearLayout shelves, int text) {
        if (shelves == null) return;
        if (shelves.getId() == R.id.seerrShelves) {
            PAGE_OF.clear();
            HOME_LINES.clear();
            homeLaidOut = false;
            homeColumns = null;
            continuePosters = null;
            continueBlock = null;
            continueStrip = null;
            continueRefresh = null;
        }
        boolean take = shelves.findFocus() != null;
        shelves.removeAllViews();
        TextView note = new TextView(activity);
        note.setTag(NOTE);
        note.setText(text);
        note.setTextColor(0xB3FFFFFF);
        note.setTextSize(18);
        note.setFocusable(true);
        note.setTypeface(activity.getResources().getFont(R.font.outfit_regular));
        int pad = Math.round(8 * activity.getResources().getDisplayMetrics().density);
        note.setPadding(0, pad, 0, pad);
        note.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) leaveUp(activity, shelves);
                return true;
            }
            return false;
        });
        note.setOnFocusChangeListener((v, focused) -> {
            if (focused) reveal(note);
        });
        shelves.addView(note);
        if (take) note.requestFocus();
    }

    private static void showRows(Activity activity, LinearLayout shelves, List<SeerrClient.Row> rows) {
        showRows(activity, shelves, rows, null);
    }

    private static void showRows(Activity activity, LinearLayout shelves, List<SeerrClient.Row> rows, Boolean grab) {
        if (shelves == null) return;
        boolean take = grab != null ? grab : shelves.findFocus() != null;
        boolean home = shelves.getId() == R.id.seerrShelves;
        if (home) {
            PAGE_OF.clear();
            HOME_LINES.clear();
            continuePosters = null;
            continueBlock = null;
            continueStrip = null;
            continueRefresh = null;
        }
        shelves.removeAllViews();
        shelves.setClipChildren(false);
        shelves.setClipToPadding(false);
        float density = activity.getResources().getDisplayMetrics().density;
        List<List<View>> columns = new ArrayList<>();
        if (home) homeColumns = columns;
        List<PagedLine> armed = new ArrayList<>();
        View first = null;
        for (int r = 0; r < rows.size(); r++) {
            SeerrClient.Row row = rows.get(r);
            boolean categories = row.genres != null && !row.genres.isEmpty();
            if (!categories && (row.hits == null || row.hits.isEmpty())) continue;
            LinearLayout block = new LinearLayout(activity);
            block.setOrientation(LinearLayout.VERTICAL);
            block.setFocusable(false);
            block.setClipChildren(false);
            block.setClipToPadding(false);
            LinearLayout.LayoutParams blockLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blockLp.topMargin = Math.round((r == 0 ? 2 : 8) * density);
            block.setLayoutParams(blockLp);

            TextView label = new TextView(activity);
            label.setText(row.title == null || row.title.isEmpty()
                    ? activity.getString(titleFor(row.key)) : row.title);
            label.setTextColor(0xE6FFFFFF);
            label.setTextSize(16);
            label.setIncludeFontPadding(false);
            label.setTypeface(activity.getResources().getFont(R.font.outfit_regular));
            int room = Math.round(16 * density);
            // The label and the posters share this inset. It lives on the scroller, not the
            // strip, so focusing the first poster cannot scroll the gutter off and clip it.
            label.setPadding(room, 0, room, Math.round(4 * density));
            if (home && "continue".equals(row.key)) {
                LinearLayout bar = new LinearLayout(activity);
                bar.setOrientation(LinearLayout.HORIZONTAL);
                bar.setFocusable(false);
                bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
                bar.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView refresh = refreshChip(activity, density);
                bar.addView(refresh);
                continueRefresh = refresh;
                continueBlock = block;
                block.addView(bar);
            } else {
                block.addView(label);
            }

            SoftRow scroller = new SoftRow(activity);
            scroller.setFocusable(false);
            scroller.setFocusableInTouchMode(false);
            scroller.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            scroller.setClipToPadding(false);
            scroller.setClipChildren(false);
            // Just enough for the ring to clear the row. A taller pad hid the title above.
            int lift = Math.round(6 * density);
            scroller.setPadding(room, lift, room, lift);

            LinearLayout strip = new LinearLayout(activity);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            strip.setFocusable(false);
            strip.setClipChildren(false);
            strip.setClipToPadding(false);
            scroller.addView(strip);

            List<View> posters = new ArrayList<>();
            int rowIndex = columns.size();
            int count = categories ? row.genres.size() : row.hits.size();
            int width = categories ? Math.round(196 * density) : artWidth(density);
            int height = categories ? Math.round(110 * density) : artHeight(density);
            int lead = 0;
            for (int i = 0; i < count; i++) {
                View tile = categories
                        ? genreTile(activity, row.key, row.genres.get(i), width, height, density, columns, posters, block, rowIndex, i)
                        : poster(activity, row.hits.get(i), width, height, density, columns, posters, block, rowIndex, i + lead);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i + lead > 0) lp.setMarginStart(artGap(density));
                tile.setLayoutParams(lp);
                strip.addView(tile);
                posters.add(tile);
                if (first == null) first = tile;
            }
            columns.add(posters);
            if (continueBlock == block) {
                continuePosters = posters;
                continueStrip = strip;
                FocusRows.listen(continueRefresh, (view, keyCode, event) -> {
                    if (event == null || continuePosters == null || continuePosters.isEmpty()) return false;
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return event.getAction() == KeyEvent.ACTION_UP;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        FocusRows.focus(continuePosters.get(0));
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        leaveUp(activity, block);
                        return true;
                    }
                    return keyCode == KeyEvent.KEYCODE_DPAD_LEFT;
                });
            }
            block.addView(scroller);
            shelves.addView(block);
            if (home && !categories) {
                HomeLine made = new HomeLine(row.key, signature(row), posters, strip, block, rowIndex);
                made.label = label;
                HOME_LINES.add(made);
            }
            if (home && row.pageQuery != null && !row.pageQuery.isEmpty()) {
                PagedLine line = new PagedLine(row.pageQuery, posters, strip, block, columns, rowIndex, generation);
                PAGE_OF.put(posters, line);
                armed.add(line);
            }
        }
        // Room under the last row so its titles can scroll clear of the bottom fade.
        View spacer = new View(activity);
        spacer.setFocusable(false);
        spacer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        shelves.addView(spacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(160 * density)));
        for (PagedLine line : armed) {
            line.pager.startAt(2);
            pullHome(activity, line);
        }
        if (home) homeLaidOut = true;
        if (take && first != null) first.requestFocus();
    }

    private static TextView refreshChip(Activity activity, float density) {
        TextView chip = new TextView(activity);
        chip.setId(View.generateViewId());
        chip.setText(R.string.seerr_refresh);
        chip.setTextSize(13);
        chip.setTypeface(activity.getResources().getFont(R.font.outfit_regular));
        chip.setFocusable(true);
        chip.setFocusableInTouchMode(true);
        chip.setClickable(true);
        int h = Math.round(12 * density);
        int v = Math.round(5 * density);
        chip.setPadding(h, v, h, v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(Math.round(16 * density));
        chip.setLayoutParams(lp);
        chip.setOnFocusChangeListener((view, focused) -> styleChip(chip, focused, density));
        styleChip(chip, false, density);
        chip.setOnClickListener(view -> refreshContinue(activity));
        return chip;
    }

    private static void styleChip(TextView chip, boolean focused, float density) {
        Glass.paint(chip, focused ? Glass.FOCUSED : Glass.REST, 14);
        Glass.lift(chip, focused, Glass.LIFT);
    }

    /** One more horizontal row, above the empty buffer under the last shelf. */
    private static HomeLine appendShelf(Activity activity, LinearLayout shelves, List<List<View>> columns,
                                        String key, List<SeerrClient.Hit> hits) {
        return appendShelf(activity, shelves, columns, key, hits, null);
    }

    private static HomeLine appendShelf(Activity activity, LinearLayout shelves, List<List<View>> columns,
                                        String key, List<SeerrClient.Hit> hits, String heading) {
        if (shelves == null || columns == null || hits == null || hits.isEmpty()) return null;
        float density = activity.getResources().getDisplayMetrics().density;
        int width = artWidth(density);
        int height = artHeight(density);
        int room = Math.round(16 * density);
        LinearLayout block = new LinearLayout(activity);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setFocusable(false);
        block.setClipChildren(false);
        block.setClipToPadding(false);
        LinearLayout.LayoutParams blockLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blockLp.topMargin = Math.round(14 * density);
        block.setLayoutParams(blockLp);

        TextView label = new TextView(activity);
        if (heading != null && !heading.isEmpty()) label.setText(heading);
        else label.setText(titleFor(key));
        label.setTextColor(0xF2FFFFFF);
        label.setTextSize(17);
        label.setIncludeFontPadding(false);
        label.setTypeface(activity.getResources().getFont(R.font.outfit_medium));
        label.setShadowLayer(6 * density, 0, 0, 0x80000000);
        label.setPadding(room, 0, room, Math.round(8 * density));
        block.addView(label);

        SoftRow scroller = new SoftRow(activity);
        scroller.setFocusable(false);
        scroller.setFocusableInTouchMode(false);
        scroller.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        scroller.setClipToPadding(false);
        scroller.setClipChildren(false);
        int lift = Math.round(6 * density);
        scroller.setPadding(room, lift, room, lift);
        LinearLayout strip = new LinearLayout(activity);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setFocusable(false);
        strip.setClipChildren(false);
        strip.setClipToPadding(false);
        scroller.addView(strip);

        List<View> posters = new ArrayList<>();
        int rowIndex = columns.size();
        int shown = 0;
        for (int i = 0; i < hits.size(); i++) {
            SeerrClient.Hit hit = hits.get(i);
            if (hit == null || hit.title == null || hit.title.isEmpty()) continue;
            View tile = poster(activity, hit, width, height, density, columns, posters, block, rowIndex, shown);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (shown > 0) lp.setMarginStart(artGap(density));
            tile.setLayoutParams(lp);
            strip.addView(tile);
            posters.add(tile);
            shown++;
        }
        if (posters.isEmpty()) return null;
        columns.add(posters);
        block.addView(scroller);
        int at = shelves.getChildCount();
        if (at > 0 && !(shelves.getChildAt(at - 1) instanceof LinearLayout)) at -= 1;
        shelves.addView(block, at);
        HomeLine made = new HomeLine(key, (heading == null ? "" : heading) + "\n" + signature(hits), posters, strip, block, rowIndex);
        made.label = label;
        return made;
    }

    private static View poster(Activity activity, SeerrClient.Hit hit, int width, int height, float density,
                               List<List<View>> columns, List<View> posters, View block, int rowIndex, int colIndex) {
        FrameLayout tile = new FrameLayout(activity);
        tile.setTag(POSTER);
        FocusRows.quiet(tile);
        tile.setClickable(true);
        tile.setContentDescription(hit.subtitle == null || hit.subtitle.isEmpty()
                ? hit.title : hit.title + ", " + hit.subtitle);

        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(0xFF1A1620);
        FrameLayout art = roundArt(activity, image, width, height, 8 * density);
        tile.addView(art, new FrameLayout.LayoutParams(width, height));

        TextView title = new TextView(activity);
        title.setText(hit.title);
        title.setTextColor(0x99FFFFFF);
        title.setTextSize(13);
        title.setIncludeFontPadding(true);
        title.setMaxLines(1);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTypeface(activity.getResources().getFont(R.font.outfit_regular));
        boolean caption = hit.subtitle != null && !hit.subtitle.isEmpty();
        int titleTop = height + Math.round(6 * density);
        FrameLayout.LayoutParams titleLp = new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = titleTop;
        titleLp.bottomMargin = Math.round((caption ? 0 : 2) * density);
        tile.addView(title, titleLp);
        if (caption) {
            TextView sub = new TextView(activity);
            sub.setText(hit.subtitle);
            sub.setTextColor(0x99FFFFFF);
            sub.setTextSize(11);
            sub.setIncludeFontPadding(true);
            sub.setMaxLines(1);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            sub.setTypeface(activity.getResources().getFont(R.font.outfit_regular));
            FrameLayout.LayoutParams subLp = new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = titleTop + Math.round(16 * density);
            subLp.bottomMargin = Math.round(2 * density);
            tile.addView(sub, subLp);
        }
        if (hit.progress > 0 && hit.progress <= 1000) {
            int barH = Math.max(2, Math.round(3 * density));
            View track = new View(activity);
            track.setBackgroundColor(0x66000000);
            FrameLayout.LayoutParams trackLp = new FrameLayout.LayoutParams(width, barH);
            trackLp.topMargin = height - barH;
            art.addView(track, trackLp);
            View fill = new View(activity);
            fill.setBackgroundColor(0xE6FFFFFF);
            FrameLayout.LayoutParams fillLp = new FrameLayout.LayoutParams(
                    Math.max(1, width * hit.progress / 1000), barH);
            fillLp.topMargin = height - barH;
            art.addView(fill, fillLp);
        }
        WatchedMark.dot(art, hit.watched, hit.progress, density);
        StatusBadge.add(art, hit, width, density);

        PosterRing.watch(tile, width, height, 8 * density, (v, focused) -> {
            title.setTextColor(focused ? 0xFFFFFFFF : 0x99FFFFFF);
            if (!focused) return;
            if (shelfId(block) == R.id.seerrShelves) hideDockTitle(activity);
            reveal(block);
        });
        FocusRows.listen(tile, rowKeys(activity, columns, posters, block, rowIndex, colIndex));
        tile.setOnClickListener(v -> {
            SeerrDetail.noteReturn(tile);
            SeerrPage.open(activity, hit);
        });
        loadPoster(activity, image, hit.posterPath);
        return tile;
    }

    static void bindPoster(Activity activity, ImageView image, String path) {
        loadPoster(activity, image, path);
    }

    static void bindImage(Activity activity, ImageView image, String path, String base) {
        loadImage(activity, image, path, base);
    }

    /** Clips the picture to the same rounded rect as the white highlight. */
    static FrameLayout roundArt(Activity activity, ImageView image, int width, int height, float radius) {
        FrameLayout art = new FrameLayout(activity);
        art.setBackgroundColor(0xFF1A1620);
        art.setClipToOutline(true);
        art.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        art.addView(image, new FrameLayout.LayoutParams(width, height));
        return art;
    }

    /** A genre is a category, not a title. Select does not request it. */
    private static View genreTile(Activity activity, String rowKey, SeerrClient.Genre genre, int width, int height, float density,
                                  List<List<View>> columns, List<View> posters, View block, int rowIndex, int colIndex) {
        FrameLayout tile = new FrameLayout(activity);
        tile.setTag(POSTER);
        FocusRows.quiet(tile);
        tile.setClickable(true);
        tile.setContentDescription(genre.name);

        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(0xFF1A1620);
        FrameLayout art = roundArt(activity, image, width, height, 8 * density);
        tile.addView(art, new FrameLayout.LayoutParams(width, height));

        TextView title = new TextView(activity);
        title.setText(genre.name);
        title.setTextColor(0xD9FFFFFF);
        title.setTextSize(13);
        title.setIncludeFontPadding(true);
        title.setMaxLines(1);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTypeface(activity.getResources().getFont(R.font.outfit_regular));
        FrameLayout.LayoutParams titleLp = new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = height + Math.round(6 * density);
        titleLp.bottomMargin = Math.round(2 * density);
        tile.addView(title, titleLp);

        PosterRing.watch(tile, width, height, 8 * density, (v, focused) -> {
            if (!focused) return;
            if (shelfId(block) == R.id.seerrShelves) hideDockTitle(activity);
            reveal(block);
        });
        FocusRows.listen(tile, rowKeys(activity, columns, posters, block, rowIndex, colIndex));
        tile.setOnClickListener(v -> {
            if (genre.id <= 0) return;
            SeerrDetail.noteReturn(tile);
            SeerrDetail.openGenre(activity, !"series_genres".equals(rowKey), genre.id, genre.name);
        });
        loadImage(activity, image, genre.backdrop, "https://image.tmdb.org/t/p/w500");
        return tile;
    }

    private static View.OnKeyListener rowKeys(Activity activity, List<List<View>> columns, List<View> posters,
                                              View block, int rowIndex, int colIndex) {
        return (v, keyCode, event) -> {
            if (continuePosters == posters && colIndex == 0 && continueRefresh != null
                    && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (event != null && event.getAction() == KeyEvent.ACTION_DOWN) FocusRows.focus(continueRefresh);
                return event == null || event.getAction() == KeyEvent.ACTION_DOWN
                        || event.getAction() == KeyEvent.ACTION_UP;
            }
            PagedLine line = PAGE_OF.get(posters);
            if (line != null && event != null && event.getAction() == KeyEvent.ACTION_DOWN
                    && colIndex >= posters.size() - 4) {
                pullHome(activity, line);
            }
            return FocusRows.onKey(event, columns, rowIndex, colIndex,
                    () -> leaveUp(activity, block), null);
        };
    }

    /** The next page of one home row, appended onto the same poster list. */
    private static void pullHome(Activity activity, PagedLine line) {
        if (line == null || activity == null) return;
        int gen = line.gen;
        line.pager.prefetch(activity,
                (host, page, cb) -> PlexClient.page(host, line.query, page, cb),
                (batch, error) -> {
                    if (gen != generation || activity.isDestroyed()) return;
                    if (error != null || batch == null || batch.hits.isEmpty()) return;
                    appendLine(activity, line, batch.hits);
                });
    }

    private static void appendLine(Activity activity, PagedLine line, List<SeerrClient.Hit> hits) {
        float density = activity.getResources().getDisplayMetrics().density;
        int width = artWidth(density);
        int height = artHeight(density);
        for (SeerrClient.Hit hit : hits) {
            if (hit == null || hit.title == null || hit.title.isEmpty()) continue;
            int col = line.posters.size();
            View tile = poster(activity, hit, width, height, density, line.columns, line.posters,
                    line.block, line.rowIndex, col);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (col > 0) lp.setMarginStart(artGap(density));
            tile.setLayoutParams(lp);
            line.strip.addView(tile);
            line.posters.add(tile);
        }
    }

    /** One home row that pages. The poster list is the same object FocusRows reads. */
    private static final class PagedLine {
        final String query;
        final RowPager pager = new RowPager();
        final List<View> posters;
        final LinearLayout strip;
        final View block;
        final List<List<View>> columns;
        final int rowIndex;
        final int gen;

        PagedLine(String query, List<View> posters, LinearLayout strip, View block,
                  List<List<View>> columns, int rowIndex, int gen) {
            this.query = query;
            this.posters = posters;
            this.strip = strip;
            this.block = block;
            this.columns = columns;
            this.rowIndex = rowIndex;
            this.gen = gen;
        }
    }

    /** A larger TMDB poster for the Home deck, through the same cache and pool. Delivered on the UI thread. */
    static void deckPoster(Activity activity, String path, java.util.function.Consumer<Bitmap> done) {
        fetchImage(activity, "https://image.tmdb.org/t/p/w342", path, done);
    }

    /** A TMDB picture by base size and path, from the cache or the image host; done runs on the UI thread. */
    static void fetchImage(Activity activity, String base, String path, java.util.function.Consumer<Bitmap> done) {
        if (path == null || path.isEmpty()) return;
        String key = base + path;
        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            done.accept(cached);
            return;
        }
        IMAGES.execute(() -> {
            Bitmap bitmap = fetchPoster(key);
            if (bitmap == null) return;
            CACHE.put(key, bitmap);
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) done.accept(bitmap);
            });
        });
    }

    private static void loadPoster(Activity activity, ImageView image, String path) {
        loadImage(activity, image, path, IMAGE);
    }

    private static void loadImage(Activity activity, ImageView image, String path, String base) {
        if (path == null || path.isEmpty()) return;
        String key = base + path;
        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            image.setImageBitmap(cached);
            return;
        }
        int gen = generation;
        IMAGES.execute(() -> {
            Bitmap bitmap = fetchPoster(key);
            if (bitmap == null) return;
            CACHE.put(key, bitmap);
            activity.runOnUiThread(() -> {
                if (gen != generation || activity.isDestroyed()) return;
                image.setImageBitmap(bitmap);
            });
        });
    }

    private static Bitmap fetchPoster(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            if (conn.getResponseCode() != 200) return null;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            // Read to the end and close, without disconnect(): the connection goes back to the pool, and
            // the next poster skips the TLS handshake with the image host.
            java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream(32 * 1024);
            try (InputStream in = conn.getInputStream()) {
                byte[] block = new byte[8192];
                int n;
                while ((n = in.read(block)) >= 0) {
                    if (buf.size() + n > 2 * 1024 * 1024) return null;
                    buf.write(block, 0, n);
                }
            }
            conn = null;
            byte[] bytes = buf.toByteArray();
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Up from the first row: the app row. */
    private static void leaveUp(Activity activity, View from) {
        if (activity instanceof MainActivity) ((MainActivity) activity).focusFirstApp();
    }

    private static int shelfId(View from) {
        View v = from;
        while (v != null) {
            int id = v.getId();
            if (id == R.id.seerrShelves) return id;
            Object parent = v.getParent();
            if (!(parent instanceof View)) break;
            v = (View) parent;
        }
        return 0;
    }

    /**
     * Put the focused row high enough that the title of the row above stays whole,
     * and keep this row's own title off the bottom edge.
     */
    private static void reveal(View block) {
        ScrollView scroll = scrollOf(block);
        if (scroll == null) return;
        block.post(() -> {
            View content = scroll.getChildAt(0);
            if (content == null) return;
            int top = offsetIn(block, content);
            int bottom = top + block.getHeight();
            float density = block.getResources().getDisplayMetrics().density;
            // The focused row's label lands a fixed step under the top edge, so the row above is gone
            // whole instead of leaving half a poster or a line of captions behind.
            int above = Math.round(10 * density);
            int height = scroll.getHeight();
            int target = Math.max(0, top - above);
            int limit = Math.max(0, content.getHeight() - height);
            if (target > limit) target = limit;
            if (target != scroll.getScrollY()) scroll.smoothScrollTo(0, target);
        });
    }

    private static int offsetIn(View target, View ancestor) {
        int y = 0;
        View v = target;
        while (v != null && v != ancestor) {
            y += v.getTop();
            Object parent = v.getParent();
            if (!(parent instanceof View)) break;
            v = (View) parent;
        }
        return y;
    }

    private static ScrollView scrollOf(View from) {
        Object parent = from.getParent();
        while (parent instanceof View) {
            if (parent instanceof ScrollView) return (ScrollView) parent;
            parent = ((View) parent).getParent();
        }
        return null;
    }

    private static void hideDockTitle(Activity activity) {
        View hero = activity.findViewById(R.id.hero);
        if (hero != null) hero.setVisibility(View.INVISIBLE);
    }

    private static View firstFocusable(View root) {
        // Refresh sits in the label row, ahead of the posters. Down from the apps skips it.
        if (root != continueRefresh && root.isFocusable() && root.getVisibility() == View.VISIBLE) return root;
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = firstFocusable(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    static int titleFor(String key) {
        if ("continue".equals(key)) return R.string.seerr_shelf_continue;
        if ("recent".equals(key)) return R.string.seerr_shelf_recent;
        if ("requests".equals(key)) return R.string.seerr_shelf_requests;
        if ("watchlist".equals(key)) return R.string.seerr_shelf_watchlist;
        if ("mine".equals(key)) return R.string.seerr_shelf_mine;
        if ("movies".equals(key)) return R.string.seerr_shelf_movies;
        if ("upcoming_movies".equals(key)) return R.string.seerr_shelf_upcoming_movies;
        if ("series".equals(key)) return R.string.seerr_shelf_series;
        if ("upcoming_series".equals(key)) return R.string.seerr_shelf_upcoming_series;
        if ("movie_genres".equals(key)) return R.string.seerr_shelf_movie_genres;
        if ("series_genres".equals(key)) return R.string.seerr_shelf_series_genres;
        if ("unwatched".equals(key)) return R.string.seerr_shelf_unwatched;
        if ("again".equals(key)) return R.string.seerr_shelf_again;
        if ("shows_added".equals(key)) return R.string.seerr_shelf_shows_added;
        if ("movies_added".equals(key)) return R.string.seerr_shelf_movies_added;
        if ("movies_released".equals(key)) return R.string.seerr_shelf_movies_released;
        if ("episodes_released".equals(key)) return R.string.seerr_shelf_episodes_released;
        if ("genre".equals(key)) return R.string.seerr_shelf_top_prefix;
        return R.string.seerr_shelf_trending;
    }
}
