package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Seasons on a series page: one chip per season in a row, and under it the season the row is on.
 *
 * Left and Right move along the seasons. The panel under the row follows: what the season is, where it
 * stands, and its buttons. Episodes opens the season's episode list (a season Plex has). Request season N
 * asks Seerr for that season (a season Plex has none of). Down from a chip goes to those buttons, Up
 * from them comes back to the chip. Select on a chip opens Episodes, or moves to Request.
 *
 * The rows come from {@link Seasons}. Plex and Seerr arrive separately and either may be missing; the
 * strip is drawn from whatever has arrived and relabelled in place when more does.
 */
final class SeasonStrip {
    /** Sends one season's request. {@code done} runs on the UI thread with whether Seerr took it. */
    interface Requester {
        void request(int season, Runnable done);
    }

    final LinearLayout box;
    private final Activity activity;
    private final float density;
    private final Typeface face;
    private final Typeface medium;
    private final FocusDeck deck;
    private final GlideRow scroll;
    private final LinearLayout strip;
    private final TextView heading;
    private final TextView line;
    private final TextView episodes;
    private final TextView mark;
    private final TextView request;
    private final TextView note;
    private final List<TextView> chips = new ArrayList<>();
    /** The season numbers the chips were built for, in order. */
    private final List<Integer> shownNumbers = new ArrayList<>();
    private final Seasons.Words words;
    private final RequestStatus.Words status;
    private final RequestStatus.Finish finish;

    /** The show the episode pages belong to. Its play server is handed to the episodes. */
    private SeerrClient.Hit show;
    private List<SeerrClient.Hit> plex = new ArrayList<>();
    private List<Seasons.Seerr> seerr = new ArrayList<>();
    private List<DownloadStatus.Item> queue = new ArrayList<>();
    private List<Seasons.Row> rows = new ArrayList<>();
    private boolean canRequest;
    private boolean ultra;
    private int quiet;
    private boolean ready;
    private boolean sending;
    /** Season number the panel shows, or -1 before the first draw. */
    private int selected = -1;
    /**
     * True once a chip has had focus. Until then the opening season is picked again whenever Plex or
     * Seerr arrives: Seerr's seasons usually come first, and alone they cannot say which one Plex has.
     */
    private boolean chosen;
    private Requester requester;
    /** Asks Plex for the seasons again. Null when there is no Plex show to ask about. */
    private Runnable plexReload;
    private long plexAskedAt;

    SeasonStrip(Activity activity, float density, Typeface face, Typeface medium, FocusDeck deck) {
        this.deck = deck;
        this.activity = activity;
        this.density = density;
        this.face = face;
        this.medium = medium;
        words = words(activity);
        status = SeerrClient.words(activity);
        finish = seconds -> seconds > 20 * 3600 ? ""
                : android.text.format.DateFormat.getTimeFormat(activity)
                        .format(new java.util.Date(System.currentTimeMillis() + seconds * 1000L));

        box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClipChildren(false);
        box.setFocusable(false);
        box.setVisibility(View.GONE);
        int edge = Math.round(DiscoverPage.EDGE * density);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelLp.leftMargin = edge;
        box.addView(SeerrDetail.sectionLabel(activity, activity.getString(R.string.plex_seasons), medium, density), labelLp);

        scroll = new GlideRow(activity);
        strip = SeerrDetail.rowStrip(activity);
        int ring = Math.round(4 * density);
        int halo = Math.round(Glass.HALO_DP * density);
        strip.setPadding(edge - halo, ring, edge, ring);
        scroll.addView(strip);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        box.addView(scroll, scrollLp);

        heading = new TextView(activity);
        heading.setTextColor(0xFFFFFFFF);
        heading.setTextSize(17);
        heading.setTypeface(medium);
        heading.setMaxLines(1);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setFocusable(false);
        LinearLayout.LayoutParams headingLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headingLp.topMargin = Math.round(4 * density);
        headingLp.leftMargin = headingLp.rightMargin = edge;
        box.addView(heading, headingLp);

        line = new TextView(activity);
        line.setTextColor(0xD9FFFFFF);
        line.setTextSize(14);
        line.setTypeface(face);
        line.setMaxLines(2);
        line.setEllipsize(android.text.TextUtils.TruncateAt.END);
        line.setFocusable(false);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lineLp.topMargin = Math.round(2 * density);
        lineLp.leftMargin = lineLp.rightMargin = edge;
        box.addView(line, lineLp);

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setClipChildren(false);
        actions.setFocusable(false);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = Math.round(6 * density);
        actionsLp.leftMargin = edge - halo;
        actionsLp.rightMargin = edge;
        box.addView(actions, actionsLp);

        episodes = SeerrDetail.rowButton(activity, activity.getString(R.string.season_episodes_button), density, medium);
        mark = SeerrDetail.rowButton(activity, "", density, face);
        request = SeerrDetail.rowButton(activity, "", density, medium);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gap.setMarginEnd(Math.round(10 * density));
        actions.addView(episodes, new LinearLayout.LayoutParams(gap));
        actions.addView(mark, new LinearLayout.LayoutParams(gap));
        actions.addView(request, new LinearLayout.LayoutParams(gap));
        note = new TextView(activity);
        note.setText(R.string.season_whole);
        note.setTextColor(0x99FFFFFF);
        note.setTextSize(13);
        note.setTypeface(face);
        note.setFocusable(false);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        noteLp.setMarginStart(Math.round(4 * density));
        actions.addView(note, noteLp);
        for (TextView button : new TextView[]{episodes, mark, request}) {
            deck.listen(button);
            button.setVisibility(View.GONE);
            button.setFocusable(false);
        }
        note.setVisibility(View.GONE);

        episodes.setOnClickListener(v -> {
            SeerrClient.Hit season = plexSeason(row(selected));
            if (season == null) return;
            SeerrDetail.rememberFocus(episodes);
            SeerrDetail.openEpisodes(activity, show, season);
        });
        request.setOnClickListener(v -> send());
    }

    static Seasons.Words words(Activity activity) {
        Seasons.Words words = new Seasons.Words();
        words.season = activity.getString(R.string.season_label);
        words.specials = activity.getString(R.string.season_specials);
        words.inPlex = activity.getString(R.string.season_in_plex);
        words.someOf = activity.getString(R.string.season_some_of);
        words.missing = activity.getString(R.string.season_missing);
        words.notOut = activity.getString(R.string.season_not_out);
        words.allIn = activity.getString(R.string.season_all_in);
        words.countIn = activity.getString(R.string.season_count_in);
        words.oneIn = activity.getString(R.string.season_one_in);
        words.partIn = activity.getString(R.string.season_part_in);
        words.airsOn = activity.getString(R.string.season_airs_on);
        words.episodes = activity.getString(R.string.season_episodes);
        words.oneEpisode = activity.getString(R.string.season_one_episode);
        return words;
    }

    void setRequester(Requester requester) {
        this.requester = requester;
    }

    void setPlexReload(Runnable reload) {
        this.plexReload = reload;
    }

    /** Request works once the title's quality profiles are in, as the title's own Request does. */
    void setReady(boolean ready) {
        this.ready = ready;
        if (selected >= 0) showPanel(false);
    }

    /** Plex's seasons of the show. {@code parent} is the Plex show they belong to. */
    void setPlex(SeerrClient.Hit parent, List<SeerrClient.Hit> seasons) {
        if (parent != null) show = parent;
        plexAskedAt = SystemClock.elapsedRealtime();
        List<SeerrClient.Hit> kept = new ArrayList<>();
        if (seasons != null) {
            for (SeerrClient.Hit one : seasons) {
                if (one != null && "season".equals(one.plexType) && one.seasonNumber >= 0) kept.add(one);
            }
        }
        plex = kept;
        refresh();
    }

    /** Seerr's view of the seasons, from the title record or a poll of it. */
    void setSeerr(List<Seasons.Seerr> seasons, List<DownloadStatus.Item> items, int quietMinutes,
                  boolean fourK, boolean seerrKnows) {
        seerr = seasons == null ? new ArrayList<>() : seasons;
        queue = items == null ? new ArrayList<>() : items;
        quiet = quietMinutes;
        ultra = fourK;
        canRequest = seerrKnows;
        refresh();
        // A season Seerr now calls available that Plex did not list a minute ago: ask Plex again.
        if (plexReload != null && SystemClock.elapsedRealtime() - plexAskedAt > 60_000L && landed()) {
            plexAskedAt = SystemClock.elapsedRealtime();
            plexReload.run();
        }
    }

    /** True while a season is requested or downloading: the page keeps asking Seerr. */
    boolean busy() {
        return Seasons.busy(rows);
    }

    boolean shown() {
        return box.getVisibility() == View.VISIBLE && !chips.isEmpty();
    }

    /** The season chips, for the page's arrow keys. */
    List<TextView> chips() {
        return chips;
    }

    /** True while some season can still be asked for. */
    boolean requestable() {
        for (Seasons.Row row : rows) if (row.requestable) return true;
        return false;
    }

    private void refresh() {
        List<Seasons.Plex> fromPlex = new ArrayList<>();
        for (int i = 0; i < plex.size(); i++) {
            SeerrClient.Hit one = plex.get(i);
            fromPlex.add(new Seasons.Plex(one.seasonNumber, one.episodeCount, i));
        }
        List<Seasons.Row> next = Seasons.merge(seerr, fromPlex, queue, ultra, canRequest, quiet, LocalDate.now());
        boolean same = Seasons.sameSeasons(rows, next);
        rows = next;
        if (rows.isEmpty()) {
            boolean had = box.hasFocus();
            strip.removeAllViews();
            chips.clear();
            shownNumbers.clear();
            box.setVisibility(View.GONE);
            if (had) deck.enter(-1, 1);
            return;
        }
        box.setVisibility(View.VISIBLE);
        if (same && !chips.isEmpty()) {
            if (!chosen) selected = Seasons.opening(rows, watched());
            for (int i = 0; i < chips.size(); i++) paintChip(chips.get(i), rows.get(i));
            showPanel(false);
            if (!chosen) showOpening();
            return;
        }
        int focusedSeason = -1;
        for (int i = 0; i < chips.size() && i < shownNumbers.size(); i++) {
            if (chips.get(i).hasFocus()) focusedSeason = shownNumbers.get(i);
        }
        shownNumbers.clear();
        for (Seasons.Row row : rows) shownNumbers.add(row.number);
        strip.removeAllViews();
        chips.clear();
        if (!chosen || selected < 0 || Seasons.indexOf(rows, selected) < 0) {
            selected = Seasons.opening(rows, watched());
        }
        for (Seasons.Row row : rows) {
            TextView chip = chip(row);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(Math.round(10 * density));
            strip.addView(chip, lp);
            chips.add(chip);
        }
        showPanel(false);
        if (focusedSeason >= 0) {
            TextView again = chipFor(Seasons.indexOf(rows, focusedSeason) >= 0 ? focusedSeason : selected);
            if (again != null) again.post(() -> {
                FocusRows.land(again);
            });
        } else {
            showOpening();
        }
    }

    /** The strip opens on a later season: show that chip without moving focus. */
    private void showOpening() {
        TextView opening = chipFor(selected);
        if (opening == null) return;
        deck.open(opening);
        opening.post(() -> scroll.show(opening));
    }

    private int[] watched() {
        int[] out = new int[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            SeerrClient.Hit season = plexSeason(rows.get(i));
            out[i] = season == null ? 0 : season.watched;
        }
        return out;
    }

    private boolean landed() {
        for (Seasons.Seerr one : seerr) {
            int media = ultra ? one.media4k : one.media;
            if ((media == 4 || media == 5) && row(one.number) != null && !row(one.number).inPlex()) return true;
        }
        return false;
    }

    private TextView chip(Seasons.Row row) {
        TextView chip = new TextView(activity);
        chip.setId(View.generateViewId());
        chip.setTextSize(15);
        chip.setTypeface(medium);
        chip.setGravity(Gravity.CENTER);
        chip.setMinWidth(Math.round(104 * density));
        chip.setFocusable(true);
        chip.setFocusableInTouchMode(true);
        chip.setClickable(true);
        chip.setDefaultFocusHighlightEnabled(false);
        int h = Math.round(16 * density);
        int v = Math.round(7 * density);
        chip.setPadding(h, v, h, v);
        paintChip(chip, row);
        chip.setOnFocusChangeListener((view, focused) -> {
            Seasons.Row now = rowOf(chip);
            if (focused) chosen = true;
            if (focused && now != null && now.number != selected) {
                selected = now.number;
                for (int i = 0; i < chips.size() && i < rows.size(); i++) paintChip(chips.get(i), rows.get(i));
                showPanel(true);
            } else if (now != null) {
                paintChip(chip, now);
            }
        });
        deck.listen(chip);
        chip.setOnClickListener(view -> {
            Seasons.Row now = rowOf(chip);
            if (now == null) return;
            if (now.inPlex() && episodes.getVisibility() == View.VISIBLE) episodes.performClick();
            else if (request.getVisibility() == View.VISIBLE && request.isFocusable()) FocusRows.land(request);
        });
        return chip;
    }

    /** "Season 2" over a short status. The status takes a colour: green in Plex, amber on its way. */
    private void paintChip(TextView chip, Seasons.Row row) {
        boolean focused = chip.isFocused();
        boolean picked = row.number == selected;
        Glass.paint(chip, focused ? Glass.FOCUSED : picked ? Glass.PICKED : Glass.REST, 14);
        String label = Seasons.label(row.number, words);
        String caption = Seasons.caption(row, words, status);
        SpannableString both = new SpannableString(caption.isEmpty() ? label : label + "\n" + caption);
        if (!caption.isEmpty()) {
            int start = label.length() + 1;
            both.setSpan(new RelativeSizeSpan(0.8f), start, both.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            both.setSpan(new ForegroundColorSpan(tone(row.state, focused)), start, both.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        chip.setText(both);
        chip.setContentDescription(caption.isEmpty() ? label : label + ", " + caption);
        float scale = focused ? 1.06f : 1f;
        if (Math.abs(chip.getScaleX() - scale) > 0.01f) {
            chip.animate().scaleX(scale).scaleY(scale).setDuration(focused ? 160 : 120).start();
        }
    }

    private static int tone(int state, boolean onWhite) {
        switch (state) {
            case RequestStatus.READY:
            case RequestStatus.PARTLY:
                return onWhite ? 0xFF1E7A43 : 0xFF8FE3A8;
            case RequestStatus.DECLINED:
            case RequestStatus.FAILED:
            case RequestStatus.STALLED:
                return onWhite ? 0xFFB3261E : 0xFFFF9A8F;
            case RequestStatus.NONE:
                return onWhite ? 0xFF5A5560 : 0x99FFFFFF;
            default:
                return onWhite ? 0xFF8A5A00 : 0xFFFFC870;
        }
    }

    /**
     * The panel for the season the strip is on. {@code moved} is true when the strip just moved to
     * another season: focus is on a chip then, so the buttons change under nobody.
     */
    private void showPanel(boolean moved) {
        Seasons.Row row = row(selected);
        if (row == null) return;
        heading.setText(Seasons.heading(row, words));
        String text = Seasons.line(row, SeerrClient.approver(), -1, quiet, finish, words, status, LocalDate.now());
        line.setText(text);
        line.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        View had = box.findFocus();

        SeerrClient.Hit season = plexSeason(row);
        boolean canOpen = season != null && show != null;
        episodes.setVisibility(canOpen ? View.VISIBLE : View.GONE);
        episodes.setFocusable(canOpen);
        if (season != null) {
            SeerrDetail.bindMark(activity, season, mark, null, density);
        } else {
            mark.setVisibility(View.GONE);
            mark.setFocusable(false);
        }
        boolean ask = row.requestable && requester != null;
        request.setVisibility(ask ? View.VISIBLE : View.GONE);
        request.setFocusable(ask);
        request.setText(activity.getString(R.string.season_request, row.number));
        boolean live = ask && ready && !sending;
        request.setClickable(live);
        request.setAlpha(live ? 1f : 0.7f);
        note.setVisibility(ask ? View.VISIBLE : View.GONE);

        if (!moved && had != null && had != box && !had.isShown()) {
            // The button that had focus went away (the request went through): back to the season.
            TextView chip = chipFor(selected);
            if (chip != null) FocusRows.land(chip);
        }
    }

    private void send() {
        Seasons.Row row = row(selected);
        if (row == null || !row.requestable || requester == null || !ready || sending) return;
        int number = row.number;
        sending = true;
        showPanel(false);
        requester.request(number, () -> {
            sending = false;
            showPanel(false);
        });
    }

    /** A season request went through. Until the next poll it reads as approved, the way the TV's key sends it. */
    void markRequested(int number) {
        for (Seasons.Seerr one : seerr) {
            if (one.number != number) continue;
            if (ultra) {
                one.request4k = 2;
                if (one.media4k <= 1) one.media4k = 3;
            } else {
                one.request = 2;
                if (one.media <= 1) one.media = 3;
            }
        }
        refresh();
    }

    /** The shown season's buttons, for the page's arrow keys. */
    List<TextView> buttons() {
        List<TextView> out = new ArrayList<>();
        for (TextView button : new TextView[]{episodes, mark, request}) {
            if (button.getVisibility() == View.VISIBLE && button.isFocusable()) out.add(button);
        }
        return out;
    }

    /** The row a chip stands for. Chips and rows keep the same order. */
    private Seasons.Row rowOf(TextView chip) {
        int at = chips.indexOf(chip);
        return at < 0 || at >= rows.size() ? null : rows.get(at);
    }

    private Seasons.Row row(int number) {
        int at = Seasons.indexOf(rows, number);
        return at < 0 ? null : rows.get(at);
    }

    private TextView chipFor(int number) {
        int at = Seasons.indexOf(rows, number);
        return at < 0 || at >= chips.size() ? null : chips.get(at);
    }

    private SeerrClient.Hit plexSeason(Seasons.Row row) {
        if (row == null || row.plexAt < 0 || row.plexAt >= plex.size()) return null;
        return plex.get(row.plexAt);
    }

    /** Words for a refused season request. */
    static void complain(Activity activity, String error) {
        int message;
        if ("denied".equals(error)) message = R.string.request_denied;
        else if ("none".equals(error)) message = R.string.season_already;
        else if ("refused".equals(error)) message = R.string.seerr_refused;
        else message = R.string.seerr_failed;
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }
}
