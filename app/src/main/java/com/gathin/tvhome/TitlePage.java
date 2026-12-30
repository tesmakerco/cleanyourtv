package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One movie or show, over its own backdrop.
 *
 * The first screen answers "what is it and can I watch it": the title, the facts and scores, the story, one row of
 * buttons, and then the seasons of a show or the people behind a movie. The rows under that glide up one at a time.
 * The first people are the director or creator and the writers, and each opens their own page like the cast.
 */
final class TitlePage {
    /** The backdrop is shown at full strength, so it is the sharper 1280 size. */
    private static final String HERO = "https://image.tmdb.org/t/p/w1280";
    private static final String FACE = "https://image.tmdb.org/t/p/w185";
    private static final long POLL_MS = 5_000L;

    private final Activity activity;
    private final SeerrClient.Hit hit;
    private final Runnable onChanged;
    private final int gen;
    private final float density;
    private final Typeface face, medium;
    private final boolean series;
    private final FocusDeck deck = new FocusDeck();

    private FrameLayout page, posterArt, downloadTrack;
    private ImageView backdrop, posterView;
    private TextView meta, scores, synopsis, action, trailer, watched, quality, downloadLine;
    private LinearLayout downloadBox;
    private View downloadFill;
    private int downloadWidth;
    private SeasonStrip seasons;
    private Section people, like, explore;

    private SeerrClient.Media media = new SeerrClient.Media();
    private boolean ready, sending;
    private int picked;

    private final DownloadStatus.Speed speed = new DownloadStatus.Speed();
    private final RequestStatus.Words words;
    private final RequestStatus.Finish finish;
    private boolean queued, polling;
    private int quiet;
    private final Runnable poll = this::poll;
    /** The Plex show behind the seasons: this hit when it is the show, else the key Seerr holds for it. */
    private SeerrClient.Hit plexShow;

    /** A label over a row of tiles, hidden while it has none. */
    private static final class Section {
        final LinearLayout block, strip;
        final GlideRow scroll;
        final List<View> tiles = new ArrayList<>();

        Section(LinearLayout block, GlideRow scroll, LinearLayout strip) {
            this.block = block;
            this.scroll = scroll;
            this.strip = strip;
        }
    }

    static void open(Activity activity, SeerrClient.Hit hit, Runnable onChanged, boolean fresh) {
        if (activity == null || hit == null) return;
        if (!(activity.findViewById(android.R.id.content) instanceof FrameLayout)) return;
        if (fresh) SeerrDetail.dismiss(activity);
        TitlePage made = new TitlePage(activity, hit, onChanged);
        made.build();
        made.paint();
        SeerrDetail.mount(activity, made.page, made.action);
        made.load();
    }

    private TitlePage(Activity activity, SeerrClient.Hit hit, Runnable onChanged) {
        this.activity = activity;
        this.hit = hit;
        this.onChanged = onChanged;
        gen = SeerrDetail.token();
        density = activity.getResources().getDisplayMetrics().density;
        face = activity.getResources().getFont(R.font.outfit_regular);
        medium = activity.getResources().getFont(R.font.outfit_medium);
        series = "tv".equals(hit.mediaType);
        words = SeerrClient.words(activity);
        // "done about 9:40 PM". Past twenty hours a clock time misleads, so the line says how long instead.
        finish = seconds -> seconds > 20 * 3600 ? ""
                : android.text.format.DateFormat.getTimeFormat(activity)
                        .format(new java.util.Date(System.currentTimeMillis() + seconds * 1000L));
    }

    // ---- what is on it

    private void build() {
        page = new FrameLayout(activity);
        page.setBackgroundColor(0xFF100E14);
        page.setClickable(true);
        page.setFocusable(false);
        page.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);

        // Full strength on the right, shaded to the left under the words and to the bottom under the rows.
        // Moving down into the rows darkens it the rest of the way.
        backdrop = new ImageView(activity);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        page.addView(backdrop, fill());
        shade(GradientDrawable.Orientation.LEFT_RIGHT, 0xF2100E14, 0xCC100E14, 0x33100E14, 0x00100E14);
        shade(GradientDrawable.Orientation.TOP_BOTTOM, 0x26100E14, 0x00100E14, 0xB3100E14, 0xF7100E14);
        View deep = new View(activity);
        deep.setBackgroundColor(0xFF100E14);
        deep.setAlpha(0f);
        page.addView(deep, fill());

        PageScroll scroll = new PageScroll(activity);
        page.addView(scroll, fill());
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> deep.setAlpha(Math.min(0.82f, y / (260 * density) * 0.82f)));
        LinearLayout column = column();
        column.setPadding(0, dp(34), 0, dp(40));
        scroll.addView(column, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout top = new FrameLayout(activity);
        top.setClipChildren(false);
        column.addView(top, wide(0));
        LinearLayout text = column();
        FrameLayout.LayoutParams textLp = new FrameLayout.LayoutParams(dp(600), ViewGroup.LayoutParams.WRAP_CONTENT);
        textLp.leftMargin = dp(DiscoverPage.EDGE);
        top.addView(text, textLp);

        // The poster stands on the right for a title with no backdrop. The backdrop says it otherwise.
        posterView = new ImageView(activity);
        posterView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        posterArt = SeerrShelves.roundArt(activity, posterView, dp(170), dp(255), 10 * density);
        posterArt.setVisibility(View.GONE);
        FrameLayout.LayoutParams posterLp = new FrameLayout.LayoutParams(dp(170), dp(255), Gravity.END);
        posterLp.rightMargin = dp(DiscoverPage.EDGE + 40);
        top.addView(posterArt, posterLp);

        TextView title = text(38, 0xFFFFFFFF, medium, 2);
        title.setText(hit.title);
        title.setLetterSpacing(-0.01f);
        title.setIncludeFontPadding(false);
        title.setShadowLayer(12 * density, 0, 2 * density, 0x66000000);
        text.addView(title, wide(0));
        meta = text(15, 0xE0FFFFFF, face, 1);
        text.addView(meta, wide(8));
        scores = text(14, 0xB3FFFFFF, face, 1);
        text.addView(scores, wide(3));

        synopsis = text(16, 0xE6FFFFFF, face, 4);
        synopsis.setId(View.generateViewId());
        synopsis.setLineSpacing(0, 1.1f);
        // Room for the glow behind it when it can be opened; pulled back out so the words keep the margin.
        synopsis.setPadding(dp(10), dp(6), dp(10), dp(6));
        synopsis.setDefaultFocusHighlightEnabled(false);
        synopsis.setOnFocusChangeListener((view, focused) -> glow(synopsis, focused));
        synopsis.setOnClickListener(view -> {
            SeerrDetail.rememberFocus(synopsis);
            SeerrDetail.openText(activity, hit.title, hit.overview);
        });
        // Only a story that is cut short has more to open.
        synopsis.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            android.text.Layout layout = synopsis.getLayout();
            boolean cut = layout != null && layout.getLineCount() > 0
                    && layout.getEllipsisCount(layout.getLineCount() - 1) > 0;
            if (synopsis.isFocusable() != cut) synopsis.post(() -> synopsis.setFocusable(cut));
        });
        LinearLayout.LayoutParams synopsisLp = wide(5);
        synopsisLp.leftMargin = synopsisLp.rightMargin = -dp(10);
        text.addView(synopsis, synopsisLp);

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setClipChildren(false);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = dp(8);
        actionsLp.leftMargin = -Math.round(Glass.HALO_DP * density);
        text.addView(actions, actionsLp);
        action = button(actions);
        trailer = button(actions);
        trailer.setText(R.string.seerr_trailer);
        watched = button(actions);
        quality = button(actions);
        for (TextView one : new TextView[]{trailer, watched, quality}) one.setVisibility(View.GONE);
        quality.setOnClickListener(view -> chooseQuality());

        // Where a request or a download stands. Hidden for a title nobody asked for.
        downloadBox = column();
        downloadBox.setVisibility(View.GONE);
        downloadLine = text(14, 0xD9FFFFFF, face, 1);
        downloadBox.addView(downloadLine, wide(0));
        downloadWidth = dp(280);
        int bar = Math.max(2, dp(4));
        downloadTrack = new FrameLayout(activity);
        downloadTrack.setBackground(rounded(0x33FFFFFF, bar));
        downloadFill = new View(activity);
        downloadFill.setBackground(rounded(0xFFFFFFFF, bar));
        downloadTrack.addView(downloadFill, new FrameLayout.LayoutParams(0, bar));
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(downloadWidth, bar);
        trackLp.topMargin = dp(6);
        downloadBox.addView(downloadTrack, trackLp);
        text.addView(downloadBox, wide(8));

        LinearLayout rows = column();
        column.addView(rows, wide(0));
        scroll.deep = rows;
        if (series) {
            seasons = new SeasonStrip(activity, density, face, medium, deck);
            rows.addView(seasons.box, wide(16));
        }
        people = section(rows, R.string.title_people);
        like = section(rows, R.string.title_more);
        explore = section(rows, R.string.title_explore);

        deck.row(() -> List.of(synopsis));
        deck.row(() -> Arrays.asList(action, trailer, watched, quality));
        if (seasons != null) deck.row(seasons::chips).row(seasons::buttons);
        deck.row(() -> people.tiles).row(() -> like.tiles).row(() -> explore.tiles);
        for (View view : new View[]{synopsis, action, trailer, watched, quality}) deck.listen(view);
        synopsis.setFocusable(false);
        page.setTag(R.id.trailerButton, trailer);
        if (seasons != null) seasons.setRequester(this::requestSeason);
    }

    private Section section(LinearLayout rows, int label) {
        LinearLayout block = column();
        TextView name = SeerrDetail.sectionLabel(activity, activity.getString(label), medium, density);
        LinearLayout.LayoutParams nameLp = wide(0);
        nameLp.leftMargin = dp(DiscoverPage.EDGE);
        block.addView(name, nameLp);
        GlideRow scroll = new GlideRow(activity);
        LinearLayout strip = SeerrDetail.rowStrip(activity);
        strip.setPadding(dp(DiscoverPage.EDGE), dp(4), dp(DiscoverPage.EDGE), dp(12));
        scroll.addView(strip);
        block.addView(scroll, wide(0));
        block.setVisibility(View.GONE);
        rows.addView(block, wide(14));
        return new Section(block, scroll, strip);
    }

    private TextView button(LinearLayout into) {
        TextView made = SeerrDetail.rowButton(activity, "", density, medium);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (into.getChildCount() > 0) lp.leftMargin = dp(6);
        into.addView(made, lp);
        return made;
    }

    // ---- filling it in

    private void load() {
        if (seasons != null) {
            seasons.setPlexReload(this::askPlex);
            if ("show".equals(hit.plexType) && PlexClient.digits(hit.markKey)) {
                plexShow = hit;
                askPlex();
            }
        }
        boolean keepOverview = "episode".equals(hit.plexType);
        String episodeOverview = hit.overview;
        SeerrClient.media(activity, hit, seasons == null ? null : this::early, full -> {
            if (gone() || full == null) return;
            if (keepOverview) hit.overview = episodeOverview;
            else if (!full.overview.isEmpty()) hit.overview = full.overview;
            if (!full.year.isEmpty()) hit.year = full.year;
            if (!fromPlex() && full.status != 0) hit.status = full.status;
            media = full;
            ready = true;
            if (picked >= media.profiles.size()) picked = 0;
            paint();
            fillPeople();
            fillLike();
            fillExplore();
            showDownloads(media.standing);
            if (seasons != null) {
                seasons.setSeerr(media.seasons(), media.standing.items, quiet, fourK(),
                        hit.id > 0 && SeerrClient.ready(activity));
                seasons.setReady(true);
                // Which seasons can still be asked for decides whether the quality is a choice.
                paintButtons();
            }
            startPoll();
        });
    }

    /** The seasons only need the title record, so they do not wait for the scores and lists. */
    private void early(SeerrClient.Media first) {
        if (gone() || first == null) return;
        seasons.setSeerr(first.seasons(), first.standing.items, 0, false, false);
        if (plexShow != null || !PlexClient.digits(first.plexKey)) return;
        SeerrClient.Hit parent = new SeerrClient.Hit(hit.id, "tv", hit.title, hit.year, 5);
        parent.markKey = first.plexKey;
        parent.plexType = "show";
        parent.playServer = hit.playServer == null ? "" : hit.playServer;
        plexShow = parent;
        askPlex();
    }

    private void askPlex() {
        SeerrClient.Hit parent = plexShow;
        if (seasons == null || parent == null) return;
        PlexClient.children(activity, parent, (kids, error) -> {
            if (gone() || error != null) return;
            seasons.setPlex(parent, kids);
            startPoll();
        });
    }

    /** The words, the pictures and the buttons, from whatever is known so far. */
    private void paint() {
        List<String> facts = new ArrayList<>();
        if (hit.subtitle != null && !hit.subtitle.isEmpty()) facts.add(hit.subtitle);
        else if (hit.year != null && !hit.year.isEmpty()) facts.add(hit.year);
        facts.add(activity.getString(series ? R.string.discover_series : R.string.discover_movie));
        if (!media.runtime.isEmpty()) facts.add(media.runtime);
        List<String> genres = new ArrayList<>();
        for (SeerrClient.Tag tag : media.tags) if ("genre".equals(tag.kind) && genres.size() < 3) genres.add(tag.name);
        if (!genres.isEmpty()) facts.add(android.text.TextUtils.join(", ", genres));
        if (hit.status == 4 || hit.status == 5) facts.add(activity.getString(R.string.discover_in_plex));
        meta.setText(android.text.TextUtils.join("   \u00b7   ", facts));

        List<String> marks = new ArrayList<>();
        String vote = !media.score.isEmpty() ? media.score
                : hit.vote > 0 ? String.format(java.util.Locale.US, "%.1f", hit.vote) : "";
        if (!vote.isEmpty()) marks.add("\u2605 " + vote);
        if (!media.rt.isEmpty()) marks.add("Rotten Tomatoes " + media.rt);
        if (!media.audience.isEmpty()) marks.add("Audience " + media.audience);
        if (!media.imdb.isEmpty()) marks.add("IMDb " + media.imdb);
        if (!media.metacritic.isEmpty()) marks.add("Metacritic " + media.metacritic);
        scores.setText(android.text.TextUtils.join("     ", marks));
        scores.setVisibility(marks.isEmpty() ? View.GONE : View.VISIBLE);

        String about = hit.overview == null ? "" : hit.overview;
        synopsis.setText(about);
        synopsis.setVisibility(about.isEmpty() ? View.GONE : View.VISIBLE);
        String art = !media.backdrop.isEmpty() ? media.backdrop : hit.backdropPath;
        boolean hero = art != null && !art.isEmpty();
        if (hero) SeerrShelves.bindImage(activity, backdrop, art, HERO);
        else if (ready) SeerrShelves.bindPoster(activity, posterView, hit.posterPath);
        posterArt.setVisibility(hero || !ready ? View.GONE : View.VISIBLE);
        paintButtons();
    }

    private void paintButtons() {
        View had = page.findFocus();
        if (playable()) {
            live(action, true);
            action.setText(R.string.seerr_play);
            action.setOnClickListener(v -> {
                SeerrDetail.dismiss(activity);
                SeerrPage.play(activity, hit);
            });
        } else if (hit.status == 2 || hit.status == 3) {
            live(action, false);
            action.setText(hit.status == 3 ? R.string.seerr_downloading : R.string.seerr_requested);
            action.setOnClickListener(null);
            action.setClickable(false);
        } else {
            live(action, true);
            action.setText(series ? R.string.seerr_request_all : R.string.seerr_request);
            action.setOnClickListener(v -> request());
            action.setAlpha(ready && !sending ? 1f : 0.7f);
        }

        String key = media.trailer;
        boolean plays = key != null && TrailerActivity.validKey(key);
        trailer.setVisibility(plays ? View.VISIBLE : View.GONE);
        trailer.setClickable(plays);
        if (plays) trailer.setOnClickListener(v -> SeerrDetail.openTrailer(activity, key));

        SeerrDetail.bindMark(activity, hit, watched, onChanged, density);

        boolean choice = canRequest() && media.profiles.size() > 1;
        quality.setVisibility(choice ? View.VISIBLE : View.GONE);
        if (choice) quality.setText(activity.getString(R.string.title_quality, media.profiles.get(picked).name));
        if (had != null && !had.isShown()) FocusRows.land(action);
    }

    private void live(TextView button, boolean on) {
        button.setAlpha(1f);
        SeerrDetail.styleAction(button, button.hasFocus(), density, on);
        button.setOnFocusChangeListener((v, focused) -> SeerrDetail.styleAction(button, focused, density, on));
    }

    private boolean fromPlex() {
        return hit.playKey != null && !hit.playKey.isEmpty();
    }

    private boolean playable() {
        return fromPlex() || hit.status == 4 || hit.status == 5;
    }

    /** A show keeps the choice while any season can still be asked for. */
    private boolean canRequest() {
        if (series && seasons != null && seasons.requestable()) return true;
        return !playable() && hit.status != 2 && hit.status != 3;
    }

    // ---- the rows

    private void fillPeople() {
        clear(people);
        for (SeerrClient.Person person : media.crew) person(person);
        for (SeerrClient.Person person : media.cast) person(person);
        settle(people);
    }

    private void person(SeerrClient.Person person) {
        if (person.id <= 0) return;
        View card = SeerrDetail.personCard(activity, person, FACE, density, face, medium);
        card.setOnClickListener(view -> {
            SeerrDetail.rememberFocus(view);
            SeerrDetail.openPerson(activity, person, onChanged);
        });
        add(people, card, dp(12));
    }

    /** Seerr's recommendations, then its similar titles, each title once. */
    private void fillLike() {
        clear(like);
        java.util.Set<Integer> have = new java.util.HashSet<>();
        List<SeerrClient.Hit> all = new ArrayList<>(media.recommendations);
        all.addAll(media.similar);
        for (SeerrClient.Hit one : all) {
            if (like.tiles.size() >= 30 || !have.add(one.id)) continue;
            add(like, PosterGrid.tile(activity, one, SeerrShelves.artWidth(density), SeerrShelves.artHeight(density),
                    density, face, (tile, chosen) -> {
                        SeerrDetail.rememberFocus(tile);
                        open(activity, chosen, onChanged, false);
                    }), SeerrShelves.artGap(density));
        }
        settle(like);
    }

    private void fillExplore() {
        clear(explore);
        for (SeerrClient.Tag tag : media.tags) {
            TextView chip = SeerrDetail.rowButton(activity, tag.name, density, face);
            chip.setTextSize(14);
            chip.setOnClickListener(view -> {
                SeerrDetail.rememberFocus(view);
                if ("genre".equals(tag.kind)) SeerrDetail.openGenre(activity, !series, tag.id, tag.name);
                else SeerrDetail.openTag(activity, hit.mediaType, tag, onChanged);
            });
            add(explore, chip, dp(4));
        }
        settle(explore);
    }

    private void clear(Section section) {
        section.strip.removeAllViews();
        section.tiles.clear();
    }

    private void add(Section section, View tile, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (!section.tiles.isEmpty()) lp.leftMargin = gap;
        section.strip.addView(tile, lp);
        section.tiles.add(tile);
        deck.listen(tile);
    }

    private static void settle(Section section) {
        section.block.setVisibility(section.tiles.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // ---- asking for it

    private SeerrClient.Profile profile() {
        return picked >= 0 && picked < media.profiles.size() ? media.profiles.get(picked) : null;
    }

    /** The picked quality is a 4K one: the seasons count Seerr's 4K status and requests. */
    private boolean fourK() {
        SeerrClient.Profile profile = profile();
        return profile != null && profile.ultra;
    }

    private void chooseQuality() {
        List<String> names = new ArrayList<>();
        for (SeerrClient.Profile profile : media.profiles) names.add(profile.name);
        SeerrDetail.rememberFocus(quality);
        SeerrDetail.choose(activity, activity.getString(R.string.seerr_quality), names, picked, index -> {
            if (gone()) return;
            picked = index;
            paintButtons();
            if (seasons != null) seasons.setSeerr(media.seasons(), media.standing.items, quiet, fourK(), hit.id > 0);
        });
    }

    /** No list of people: the request goes out at once, under Seerr's "TV" user when there is one. */
    private void request() {
        if (!ready || sending) return;
        sending = true;
        paintButtons();
        SeerrClient.request(activity, hit, profile(), (ok, error) -> {
            sending = false;
            if (activity.isDestroyed() || refused(error) || gone()) return;
            if (ok) hit.status = 2;
            else Toast.makeText(activity, "denied".equals(error) ? R.string.request_denied : R.string.seerr_failed,
                    Toast.LENGTH_LONG).show();
            paintButtons();
            if (ok) sent();
        });
    }

    private void requestSeason(int season, Runnable done) {
        SeerrClient.requestSeason(activity, hit, season, profile(), (ok, error) -> {
            if (activity.isDestroyed() || refused(error) || gone()) return;
            if (ok) seasons.markRequested(season);
            else SeasonStrip.complain(activity, error);
            done.run();
            paintButtons();
            if (ok) sent();
        });
    }

    /** Seerr no longer takes the key: every page closes, and the shelves say so. */
    private boolean refused(String error) {
        if (!"refused".equals(error)) return false;
        Toast.makeText(activity, R.string.seerr_refused, Toast.LENGTH_SHORT).show();
        SeerrDetail.dismiss(activity);
        SeerrShelves.load(activity);
        return true;
    }

    /** A request just went through: ask Seerr where it stands now, keep asking, and bring Home's rows up to date. */
    private void sent() {
        startPoll();
        SeerrDetail.POLL.removeCallbacks(poll);
        SeerrDetail.POLL.postDelayed(poll, 800);
        SeerrShelves.refreshHome(activity);
        if (onChanged != null) onChanged.run();
    }

    // ---- how it is coming along

    private boolean wanted() {
        return hit.status == 2 || hit.status == 3 || queued || (seasons != null && seasons.busy());
    }

    private void startPoll() {
        if (polling || !wanted() || gone()) return;
        polling = true;
        SeerrDetail.POLLS.add(poll);
        SeerrDetail.POLL.postDelayed(poll, POLL_MS);
    }

    private void stopPoll() {
        SeerrDetail.POLLS.remove(poll);
        polling = false;
    }

    /** Runs every few seconds while the page is open and something is on its way. It ends itself. */
    private void poll() {
        if (gone() || !wanted()) {
            stopPoll();
            return;
        }
        // Under a person or genre page, or behind another app: keep the timer, skip the request.
        if (SeerrDetail.pollStopped) return;
        if (SeerrDetail.top() != page) {
            SeerrDetail.POLL.postDelayed(poll, POLL_MS);
            return;
        }
        SeerrClient.standing(activity, hit, standing -> {
            if (gone()) {
                stopPoll();
                return;
            }
            if (standing != null) {
                if (!fromPlex() && standing.media != 0 && standing.media != hit.status) {
                    // Requested became downloading, or the download landed: the buttons follow.
                    hit.status = standing.media;
                    paint();
                }
                showDownloads(standing);
                if (seasons != null) {
                    seasons.setSeerr(standing.seasons, standing.items, quiet, fourK(), hit.id > 0);
                }
            }
            SeerrDetail.POLL.removeCallbacks(poll);
            if (!SeerrDetail.pollStopped) SeerrDetail.POLL.postDelayed(poll, POLL_MS);
        });
    }

    private void showDownloads(SeerrClient.Standing standing) {
        RequestStatus.Facts facts = SeerrClient.facts(activity, hit, standing);
        DownloadStatus.Totals totals = facts.totals;
        queued = !totals.empty();
        quiet = facts.quietMinutes;
        // In Plex with nothing on the way: the Play button says it. No line.
        if (facts.state == RequestStatus.NONE || facts.state == RequestStatus.READY
                || facts.state == RequestStatus.PARTLY) {
            downloadBox.setVisibility(View.GONE);
            return;
        }
        facts.rate = totals.empty() || !totals.downloading ? -1
                : speed.observe(totals.left, SystemClock.elapsedRealtime(), totals.seconds);
        downloadLine.setText(RequestStatus.line(facts, finish, words));
        downloadTrack.setVisibility(totals.empty() ? View.GONE : View.VISIBLE);
        ViewGroup.LayoutParams lp = downloadFill.getLayoutParams();
        int width = Math.round(downloadWidth * totals.percent() / 100f);
        if (lp.width != width) {
            lp.width = width;
            downloadFill.setLayoutParams(lp);
        }
        downloadBox.setVisibility(View.VISIBLE);
    }

    private boolean gone() {
        return !SeerrDetail.alive(gen) || activity.isDestroyed();
    }

    // ---- small things

    static void glow(TextView view, boolean focused) {
        float density = view.getResources().getDisplayMetrics().density;
        GradientDrawable glow = new GradientDrawable();
        glow.setCornerRadius(10 * density);
        glow.setColor(0x29FFFFFF);
        glow.setStroke(Math.max(1, Math.round(1.5f * density)), 0xD9FFFFFF);
        view.setBackground(focused ? glow : null);
    }

    private void shade(GradientDrawable.Orientation way, int... colors) {
        View shade = new View(activity);
        shade.setBackground(new GradientDrawable(way, colors));
        page.addView(shade, fill());
    }

    private static GradientDrawable rounded(int color, int radius) {
        GradientDrawable made = new GradientDrawable();
        made.setCornerRadius(radius);
        made.setColor(color);
        return made;
    }

    private LinearLayout column() {
        LinearLayout made = new LinearLayout(activity);
        made.setOrientation(LinearLayout.VERTICAL);
        made.setClipChildren(false);
        made.setClipToPadding(false);
        made.setFocusable(false);
        return made;
    }

    private TextView text(int size, int color, Typeface type, int lines) {
        TextView made = new TextView(activity);
        made.setTextSize(size);
        made.setTextColor(color);
        made.setTypeface(type);
        made.setMaxLines(lines);
        made.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return made;
    }

    private static FrameLayout.LayoutParams fill() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams wide(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(top);
        return lp;
    }

    private int dp(float value) {
        return Math.round(value * density);
    }
}
