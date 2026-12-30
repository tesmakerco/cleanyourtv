package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Home, Discover, and Lights. */
final class TopTabs {
    private static final int WATCH = 0;
    private static final int HOUSE = 1;
    private static final int SEARCH = 2;

    private static int page = WATCH;
    /** Tab that Down left, so Up from the continue-watching deck returns there. */
    private static int returnTab = R.id.tabWatch;

    static int focusReturnId() {
        return returnTab;
    }

    private TopTabs() {}

    static boolean showingWatch(Activity activity) {
        return page == WATCH;
    }

    static boolean showingSearch() {
        return page == SEARCH;
    }

    /** Remote Home. Close whatever is open and land on the first app. */
    static void goHome(Activity activity) {
        SeerrDetail.close(activity);
        show(activity, WATCH);
        if (activity instanceof MainActivity) ((MainActivity) activity).focusFirstApp();
    }

    static void bind(Activity activity) {
        TextView watch = activity.findViewById(R.id.tabWatch);
        TextView search = activity.findViewById(R.id.tabSearch);
        if (watch == null || search == null) return;

        int[] pills = {R.id.btnInputs, R.id.btnWifi, R.id.btnVpn, R.id.btnReorder, R.id.btnLibraryTop, R.id.btnSettings};
        for (int id : pills) {
            View pill = activity.findViewById(id);
            if (pill != null) pill.setNextFocusDownId(R.id.tabWatch);
        }

        watch.setOnClickListener(v -> show(activity, WATCH));
        search.setOnClickListener(v -> show(activity, SEARCH));

        TextView house = activity.findViewById(R.id.tabHouse);
        if (house != null) house.setOnClickListener(v -> show(activity, HOUSE));
        TextView[] shown = house == null
                ? new TextView[]{watch, search}
                : new TextView[]{watch, search, house};
        for (TextView tab : shown) {
            // Every arrow on a tab is handled in onTabKey. aim() sets Down for the open page.
            tab.setNextFocusUpId(View.NO_ID);
            tab.setNextFocusLeftId(View.NO_ID);
            tab.setNextFocusRightId(View.NO_ID);
            tab.setNextFocusDownId(View.NO_ID);
            tab.setFocusableInTouchMode(true);
            tab.setOnKeyListener((v, keyCode, event) -> onTabKey(activity, v, event));
        }

        View grid = activity.findViewById(R.id.grid);
        if (grid != null) {
            grid.setFocusable(false);
            grid.setFocusableInTouchMode(false);
        }

        LightsPage.bind(activity);
        SeerrPage.bind(activity);
        DiscoverPage.bind(activity);
        // The deck first: its load is queued ahead of the shelves on the same Plex thread.
        ContinueDeck.bind(activity);
        SeerrShelves.bind(activity);
        homeAsked = android.os.SystemClock.elapsedRealtime();

        show(activity, WATCH);
    }

    /** Back leaves Discover or House for Home. A House page can step back inside itself first. */
    static boolean onBack(Activity activity) {
        if (SeerrDetail.consumeBack(activity)) return true;
        if (ContinueDeck.consumeBack(activity)) return true;
        if (page == WATCH && SeerrShelves.consumeBack(activity)) return true;
        if (page == SEARCH && DiscoverPage.consumeBack(activity)) return true;
        View house = activity.findViewById(R.id.pageHouse);
        if (house != null && house.getVisibility() == View.VISIBLE) {
            if (LightsPage.consumeBack(activity)) return true;
            returnToWatch(activity);
            return true;
        }
        if (page == SEARCH) {
            returnToWatch(activity);
            return true;
        }
        return false;
    }

    static void voice(Activity activity) {
        Intent assist = new Intent(Intent.ACTION_ASSIST);
        assist.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (assist.resolveActivity(activity.getPackageManager()) != null) {
                activity.startActivity(assist);
                return;
            }
        } catch (ActivityNotFoundException ignored) {
        }
        Toast.makeText(activity, R.string.voice_unavailable, Toast.LENGTH_SHORT).show();
    }

    private static void returnToWatch(Activity activity) {
        show(activity, WATCH);
        View tab = activity.findViewById(R.id.tabWatch);
        if (tab != null) tab.requestFocus();
    }

    private static long homeAsked;

    /**
     * Home is in front again. The deck and the rows ask Plex and Seerr what changed, at most once
     * every ten seconds, so pressing Home twice does not ask twice.
     */
    static void homeAgain(Activity activity) {
        if (activity == null || activity.isDestroyed()) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (homeAsked != 0 && now - homeAsked < 10_000L) return;
        homeAsked = now;
        // The deck first: its load is queued ahead of the rows on the same Plex thread.
        ContinueDeck.refresh(activity);
        SeerrShelves.refreshHome(activity);
    }

    private static void show(Activity activity, int next) {
        boolean cameHome = next == WATCH && page != WATCH;
        page = next;
        if (cameHome) homeAgain(activity);
        View grid = activity.findViewById(R.id.watchScroll);
        if (grid == null) grid = activity.findViewById(R.id.grid);
        View house = activity.findViewById(R.id.pageHouse);
        View search = activity.findViewById(R.id.pageSearch);
        View hero = activity.findViewById(R.id.hero);
        View ambient = activity.findViewById(R.id.ambient);
        if (grid != null) grid.setVisibility(next == WATCH ? View.VISIBLE : View.GONE);
        if (house != null) house.setVisibility(next == HOUSE ? View.VISIBLE : View.GONE);
        if (search != null) search.setVisibility(next == SEARCH ? View.VISIBLE : View.GONE);
        // The big app name is shown by the focused tile, not by being on Home.
        // Leave the glow hidden on Home too. MainActivity turns it off, and showing it
        // here would paint the focused app's colour over the wallpaper.
        if (hero != null && next != WATCH) hero.setVisibility(View.INVISIBLE);
        if (ambient != null) ambient.setVisibility(View.GONE);
        ContinueDeck.onPage(activity, next == WATCH);
        HomeScene.onPage(activity, next == WATCH);
        DiscoverSpotlight.onPage(activity, next == SEARCH);
        DiscoverPage.onPage(activity, next == SEARCH);
        HomeScene.onScroll(activity, 0);
        if (next == WATCH) {
            View scroll = activity.findViewById(R.id.watchScroll);
            int y = scroll == null ? 0 : scroll.getScrollY();
            dim(activity, y > 0 ? PAGE_DIM : 0f, true);
        } else {
            dim(activity, BACK_DIM, true);
        }
        if (next != WATCH && activity instanceof MainActivity) {
            ((MainActivity) activity).hideGlassForPage();
        }
        mark(activity.findViewById(R.id.tabWatch), next == WATCH);
        mark(activity.findViewById(R.id.tabSearch), next == SEARCH);
        mark(activity.findViewById(R.id.tabHouse), next == HOUSE);
        View chrome = activity.findViewById(R.id.chrome);
        if (chrome != null) chrome.setTranslationY(0f);
        if (next == WATCH) {
            View scroll = activity.findViewById(R.id.watchScroll);
            if (scroll instanceof ScrollView) ((ScrollView) scroll).scrollTo(0, 0);
        }
        if (next == SEARCH) SeerrPage.onShow(activity);
        if (next == HOUSE) LightsPage.onShow(activity);
        else LightsPage.onHide();
        aim(activity, next);
    }

    /**
     * D-pad while a tab is focused, before the framework search.
     * False when focus is not a tab, so posters and apps keep their own path.
     */
    static boolean deliver(Activity activity, KeyEvent event) {
        if (activity == null || event == null) return false;
        int key = event.getKeyCode();
        boolean arrow = key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT
                || key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN;
        if (arrow && FocusRows.alreadyMoved(event)) return true;
        View focus = activity.getCurrentFocus();
        if (focus == null) return false;
        if (arrow && HomeScene.oneRow() && activity instanceof MainActivity && focus.getParent() instanceof View
                && ((View) focus.getParent()).getId() == R.id.topButtons) {
            return ((MainActivity) activity).onTopButtonKey(focus, event);
        }
        if (!tab(focus.getId())) return false;
        return onTabKey(activity, focus, event);
    }

    private static boolean tab(int id) {
        return id == R.id.tabWatch || id == R.id.tabSearch || id == R.id.tabHouse;
    }

    private static boolean onTabKey(Activity activity, View tab, KeyEvent event) {
        if (event == null || tab == null) return false;
        int key = event.getKeyCode();
        boolean arrow = key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT
                || key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN;
        if (!arrow) return false;
        if (event.getAction() == KeyEvent.ACTION_UP) return true;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (key == KeyEvent.KEYCODE_DPAD_DOWN) {
            returnTab = tab.getId();
            revealTab(activity, tab);
            focusBelow(activity);
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_UP) {
            if (HomeScene.oneRow()) {
                // The tabs are the top row, so Up does what it does on the buttons beside them.
                if (activity instanceof MainActivity) ((MainActivity) activity).aboveTopRow(event);
                return true;
            }
            View settings = activity.findViewById(R.id.btnSettings);
            if (settings != null && settings.isShown()) settings.requestFocus();
            return true;
        }
        int[] ids = {R.id.tabWatch, R.id.tabSearch, R.id.tabHouse};
        int at = -1;
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] == tab.getId()) at = i;
        }
        if (at < 0) return true;
        int next = key == KeyEvent.KEYCODE_DPAD_RIGHT ? at + 1 : at - 1;
        if (next >= 0 && next < ids.length) {
            View dest = activity.findViewById(ids[next]);
            if (dest != null) {
                revealTab(activity, dest);
                dest.requestFocus();
            }
        } else if (next == ids.length && HomeScene.oneRow() && activity instanceof MainActivity) {
            ((MainActivity) activity).leftmostTopButton().requestFocus();
        }
        return true;
    }

    /** Point the open tab at the first real control on this page. */
    private static void aim(Activity activity, int next) {
        int tabId = 0;
        View first = null;
        if (next == WATCH) {
            tabId = R.id.tabWatch;
            first = activity.findViewById(R.id.continueDeck);
        } else if (next == SEARCH) {
            tabId = R.id.tabSearch;
            first = SeerrClient.ready(activity) ? DiscoverPage.focusTarget() : activity.findViewById(R.id.seerrUrl);
        } else if (next == HOUSE) {
            tabId = R.id.tabHouse;
            first = LightsPage.focusTarget(activity);
        }
        if (tabId == 0 || first == null) return;
        if (first.getId() == View.NO_ID) first.setId(View.generateViewId());
        first.setFocusable(true);
        first.setFocusableInTouchMode(true);
        View tab = activity.findViewById(tabId);
        if (tab != null) {
            tab.setNextFocusDownId(first.getId());
            first.setNextFocusUpId(tab.getId());
        }
    }

    /** Home scrolls the tabs away with the page. Discover and Lights keep them where they are. */
    static void shiftChrome(Activity activity, View scrolled, int scrollY) {
        if (scrolled == null) return;
        if (page != WATCH || scrolled.getId() != R.id.watchScroll) return;
        View chrome = activity.findViewById(R.id.chrome);
        if (chrome == null) return;
        // The header sits below the column's top padding. Hide that padding too,
        // or the bottom of the tab row stays on screen after the clock has left.
        int hide = chrome.getHeight();
        if (chrome.getParent() instanceof View) hide += ((View) chrome.getParent()).getPaddingTop();
        hide += Math.round(12 * chrome.getResources().getDisplayMetrics().density);
        int shift = Math.max(0, Math.min(scrollY, hide));
        if (chrome.getTranslationY() != -shift) chrome.setTranslationY(-shift);
        if (page == WATCH) HomeScene.onScroll(activity, scrollY);
        // Home's wallpaper is untouched at the top and recedes as the shelves scroll up over it.
        if (page == WATCH) dim(activity, hide <= 0 ? 0f : PAGE_DIM * Math.min(1f, scrollY / (float) hide), false);
    }

    /** How dark the wallpaper goes behind anything that is not the top of Home. */
    private static final float PAGE_DIM = 0.42f;
    /** Behind Discover and Lights alike: the same scene as Home, at night. The room lights stand out on it. */
    private static final float BACK_DIM = 0.78f;

    private static void dim(Activity activity, float alpha, boolean glide) {
        View dim = activity.findViewById(R.id.pageDim);
        if (dim == null) return;
        dim.animate().cancel();
        if (glide) dim.animate().alpha(alpha).setDuration(220).start();
        else if (dim.getAlpha() != alpha) dim.setAlpha(alpha);
    }

    /** Focus is back on the clock or the tabs, so the page header returns with them. */
    static void snapChrome(Activity activity) {
        if (SeerrDetail.holdingChrome()) return;
        View chrome = activity.findViewById(R.id.chrome);
        if (chrome != null && chrome.getTranslationY() != 0f) chrome.setTranslationY(0f);
        if (page == WATCH) zeroScroll(activity, R.id.watchScroll);
    }

    static boolean chromeHolds(View focused) {
        View v = focused;
        while (v != null) {
            if (v.getId() == R.id.chrome) return true;
            Object parent = v.getParent();
            if (!(parent instanceof View)) return false;
            v = (View) parent;
        }
        return false;
    }

    private static void zeroScroll(Activity activity, int id) {
        View scroll = activity.findViewById(id);
        if (scroll instanceof ScrollView && scroll.getScrollY() != 0) ((ScrollView) scroll).scrollTo(0, 0);
    }

    /** Moving onto a tab opens its page. */
    private static void revealTab(Activity activity, View tab) {
        if (tab == null) return;
        int id = tab.getId();
        int next = -1;
        if (id == R.id.tabWatch) next = WATCH;
        else if (id == R.id.tabSearch) next = SEARCH;
        else if (id == R.id.tabHouse) next = HOUSE;
        if (next >= 0 && next != page) show(activity, next);
    }

    /** Left from the buttons, when they share the row: back onto the last tab. */
    static void focusLastTab(Activity activity) {
        View tab = activity.findViewById(R.id.tabHouse);
        if (tab == null) return;
        revealTab(activity, tab);
        tab.requestFocus();
    }

    /** Down from the tab row lands on something that is actually on screen. */
    static void focusBelow(Activity activity) {
        if (page == SEARCH) {
            View first = SeerrClient.ready(activity) ? DiscoverPage.focusTarget() : activity.findViewById(R.id.seerrUrl);
            if (first != null && first.isShown()) FocusRows.focus(first);
            return;
        }
        if (page == HOUSE) {
            View first = LightsPage.focusTarget(activity);
            if (first != null) first.requestFocus();
            return;
        }
        View deck = activity.findViewById(R.id.continueDeck);
        if (deck != null && deck.isShown()) {
            deck.requestFocus();
            return;
        }
        if (activity instanceof MainActivity) ((MainActivity) activity).focusFirstApp();
    }

    private static void mark(View tab, boolean on) {
        if (tab != null) tab.setActivated(on);
    }

    /** Search and the mic key open voice from anywhere on Home. */
    static boolean onSearchKey(Activity activity, KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_SEARCH && code != KeyEvent.KEYCODE_VOICE_ASSIST) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) voice(activity);
        return true;
    }
}
