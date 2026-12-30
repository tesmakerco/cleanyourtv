package com.gathin.tvhome;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Home's centre: Plex continue watching as a deck of posters.
 *
 * The current title sits large on the left with its name, episode and time left beside it. The rest of
 * the queue tiles off to the right, each a little smaller, and fades out before the screen edge. Right
 * sends the front poster away to the left, fading, and the next one glides up from the queue. Select
 * opens the title in Plex (PlexLink). Up goes to the tab row, Down to the app row.
 *
 * One view, drawn on a Canvas: no child views, no layout passes while it moves.
 */
public final class ContinueDeck extends View {

    private static final long GLIDE_MS = 360;
    private static final long ENTER_MS = 620;

    private final float dp;
    private final float sp;
    /** Smaller than the 212 dp it was drawn for (Home's scenery leaves it less room): everything scales by this. */
    private float z = 1f;
    private final List<SeerrClient.Hit> hits = new ArrayList<>();
    private final Map<String, Bitmap> art = new HashMap<>();
    private final Map<Bitmap, BitmapShader> shaders = new HashMap<>();

    private final Paint posterPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint blankPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barBack = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barFront = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint kickerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint linePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint mutedPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF from = new RectF();
    private final RectF to = new RectF();
    private final Matrix matrix = new Matrix();
    private final Rect bounds = new Rect();

    /** Fractional index of the front poster; animates between whole numbers. */
    private float position;
    private int target;
    /** 0 to 1 while the deck first deals in. */
    private float entered = 1f;
    private ValueAnimator glide;
    private ValueAnimator deal;

    private Activity host;
    private int loadGen;
    /** The first answer from Plex has arrived. Until then the deck keeps its space, so Home does not jump. */
    private boolean loaded;

    public ContinueDeck(Context context) {
        this(context, null);
    }

    public ContinueDeck(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = context.getResources().getDisplayMetrics().density;
        setFocusable(true);
        setClickable(true);
        setDefaultFocusHighlightEnabled(false);
        setWillNotDraw(false);

        blankPaint.setColor(0xFF1A1620);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(2.5f * dp);
        ringPaint.setColor(Color.WHITE);
        barBack.setColor(0x4DFFFFFF);
        barFront.setColor(0xFFFFFFFF);

        Typeface regular = UiFont.get(context, R.string.font_regular);
        Typeface medium = UiFont.get(context, R.string.font_medium);
        sp = context.getResources().getDisplayMetrics().scaledDensity;
        float shadow = 6 * dp;
        kickerPaint.setTypeface(medium);
        kickerPaint.setTextSize(13 * sp);
        kickerPaint.setLetterSpacing(0.22f);
        kickerPaint.setColor(0xB3FFFFFF);
        kickerPaint.setShadowLayer(shadow, 0, 0, 0x99000000);
        titlePaint.setTypeface(medium);
        titlePaint.setTextSize(34 * sp);
        titlePaint.setColor(Color.WHITE);
        titlePaint.setShadowLayer(shadow, 0, 0, 0x99000000);
        linePaint.setTypeface(regular);
        linePaint.setTextSize(19 * sp);
        linePaint.setColor(0xE6FFFFFF);
        linePaint.setShadowLayer(shadow, 0, 0, 0x99000000);
        mutedPaint.setTypeface(regular);
        mutedPaint.setTextSize(15 * sp);
        mutedPaint.setColor(0xA6FFFFFF);
        mutedPaint.setShadowLayer(shadow, 0, 0, 0x99000000);

        setOnClickListener(v -> open());
        setOnFocusChangeListener((v, focused) -> {
            invalidate();
            // Coming back up can leave the deck under the scroll clip.
            if (focused) v.post(() -> {
                ViewParent parent = v.getParent();
                while (parent instanceof View) {
                    if (parent instanceof ScrollView) {
                        ((ScrollView) parent).scrollTo(0, 0);
                        return;
                    }
                    parent = parent.getParent();
                }
            });
        });
    }

    // ---- wiring ----------------------------------------------------------------------------------

    /** Called once from TopTabs.bind: loads the row now. */
    static void bind(Activity activity) {
        ContinueDeck deck = activity.findViewById(R.id.continueDeck);
        if (deck == null) return;
        deck.host = activity;
        deck.setVisibility(PlexClient.ready(activity) ? INVISIBLE : GONE);
        deck.reload();
    }

    /** Home shows the deck; every other page hides it. */
    static void onPage(Activity activity, boolean home) {
        ContinueDeck deck = activity.findViewById(R.id.continueDeck);
        if (deck == null) return;
        deck.setVisibility(home ? deck.restingVisibility() : GONE);
    }

    /** Back on the deck goes up to the tab it came from. */
    static boolean consumeBack(Activity activity) {
        ContinueDeck deck = activity.findViewById(R.id.continueDeck);
        if (deck == null || !deck.isFocused()) return false;
        deck.focusTab();
        return true;
    }

    /** Coming back to Home from another app: what was being watched has probably moved on. */
    static void refresh(Activity activity) {
        ContinueDeck deck = activity.findViewById(R.id.continueDeck);
        if (deck != null) deck.reload();
    }

    static boolean showing(Activity activity) {
        View deck = activity.findViewById(R.id.continueDeck);
        return deck != null && deck.isShown();
    }

    /** Shown with titles, hidden but holding its space while the first load runs, gone when there is nothing. */
    private int restingVisibility() {
        if (!hits.isEmpty()) return VISIBLE;
        return !loaded && host != null && PlexClient.ready(host) ? INVISIBLE : GONE;
    }

    /** The deck appearing or leaving moves everything under it. Put Home back at its top unless a shelf has focus. */
    private void settleScroll() {
        post(() -> post(() -> {
            if (host == null) return;
            View shelves = host.findViewById(R.id.seerrShelves);
            if (shelves != null && shelves.findFocus() != null) return;
            ViewParent parent = getParent();
            while (parent instanceof View) {
                if (parent instanceof ScrollView) {
                    ((ScrollView) parent).scrollTo(0, 0);
                    return;
                }
                parent = parent.getParent();
            }
        }));
    }

    private void reload() {
        Activity activity = host;
        if (activity == null || !PlexClient.ready(activity)) return;
        int gen = ++loadGen;
        PlexClient.continueWatching(activity, row -> {
            if (gen != loadGen) return;
            List<SeerrClient.Hit> next = new ArrayList<>();
            if (row != null && row.hits != null) {
                for (SeerrClient.Hit hit : row.hits) {
                    if (hit != null && hit.title != null && !hit.title.isEmpty()) next.add(hit);
                }
            }
            setHits(activity, next);
        });
    }

    private void setHits(Activity activity, List<SeerrClient.Hit> next) {
        String keep = current() == null ? null : current().playKey;
        boolean first = hits.isEmpty();
        hits.clear();
        hits.addAll(next);
        int at = 0;
        for (int i = 0; keep != null && i < hits.size(); i++) {
            if (keep.equals(hits.get(i).playKey)) {
                at = i;
                break;
            }
        }
        if (glide != null) glide.cancel();
        position = target = at;
        boolean onHome = TopTabs.showingWatch(activity);
        boolean hadFocus = isFocused();
        loaded = true;
        int before = getVisibility();
        int now = onHome ? restingVisibility() : GONE;
        setVisibility(now);
        if (onHome && (before == GONE) != (now == GONE)) settleScroll();
        if (hadFocus && hits.isEmpty() && activity instanceof MainActivity) ((MainActivity) activity).focusFirstApp();
        for (SeerrClient.Hit hit : hits) {
            String path = hit.posterPath;
            if (path == null || path.isEmpty() || art.containsKey(path)) continue;
            SeerrShelves.deckPoster(activity, path, bitmap -> {
                art.put(path, bitmap);
                invalidate();
            });
        }
        if (first && !hits.isEmpty()) dealIn();
        invalidate();
    }

    private SeerrClient.Hit current() {
        if (hits.isEmpty()) return null;
        return hits.get(Math.max(0, Math.min(hits.size() - 1, target)));
    }

    // ---- keys ------------------------------------------------------------------------------------

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (target < hits.size() - 1) moveTo(target + 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (target > 0) moveTo(target - 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                focusTab();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (host instanceof MainActivity) ((MainActivity) host).focusFirstApp();
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    private void focusTab() {
        if (host == null) return;
        View tab = host.findViewById(TopTabs.focusReturnId());
        if (tab == null || !tab.isShown()) tab = host.findViewById(R.id.tabWatch);
        if (tab != null) tab.requestFocus();
    }

    private void open() {
        SeerrClient.Hit hit = current();
        if (hit != null && host != null) PlexLink.open(host, hit);
    }

    private void moveTo(int next) {
        target = next;
        if (glide != null) glide.cancel();
        glide = ValueAnimator.ofFloat(position, next);
        glide.setDuration(GLIDE_MS);
        glide.setInterpolator(new DecelerateInterpolator(1.6f));
        glide.addUpdateListener(a -> {
            position = (float) a.getAnimatedValue();
            invalidate();
        });
        glide.start();
    }

    private void dealIn() {
        if (deal != null) deal.cancel();
        entered = 0f;
        deal = ValueAnimator.ofFloat(0f, 1f);
        deal.setDuration(ENTER_MS);
        deal.setInterpolator(new DecelerateInterpolator(2f));
        deal.addUpdateListener(a -> {
            entered = (float) a.getAnimatedValue();
            invalidate();
        });
        deal.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (glide != null) glide.cancel();
        if (deal != null) deal.cancel();
        super.onDetachedFromWindow();
    }

    // ---- geometry --------------------------------------------------------------------------------

    private float frontW() { return 130 * dp * z; }
    private float frontH() { return 195 * dp * z; }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        z = Math.min(1f, h / (212f * dp));
        // Type shrinks less than the posters, so a compact deck stays readable from the couch.
        float t = Math.max(0.78f, z);
        kickerPaint.setTextSize(13 * sp * Math.max(0.9f, z));
        titlePaint.setTextSize(34 * sp * t);
        linePaint.setTextSize(19 * sp * t);
        mutedPaint.setTextSize(15 * sp * Math.max(0.9f, z));
    }
    /**
     * Room at the left of the view for the focus ring. The ring is drawn 4 dp outside the front poster
     * with a 2.5 dp stroke, and a poster at x = 0 had its left side cut off by the view's own edge.
     * The layout's start margin is 8 dp smaller to match, so the poster sits where it did.
     */
    private float edge() { return 8 * dp; }
    private float textX() { return edge() + frontW() + 34 * dp * z; }
    private float queueX() { return textX() + 390 * dp; }

    /** Where a poster sits for a whole-number slot: -1 gone left, 0 the front, 1.. the queue. */
    private float slotRect(int slot, RectF out) {
        float h = getHeight();
        if (slot <= -1) {
            float w = frontW() * 0.86f;
            float ph = frontH() * 0.86f;
            out.set(edge() - w * 0.9f, (h - ph) / 2f, edge() - w * 0.9f + w, (h - ph) / 2f + ph);
            return 0f;
        }
        if (slot == 0) {
            out.set(edge(), (h - frontH()) / 2f, edge() + frontW(), (h + frontH()) / 2f);
            return 1f;
        }
        float w = 108 * dp * z;
        float x = queueX();
        float scale = 1f;
        for (int i = 1; i < slot; i++) {
            x += w * scale + 18 * dp * z;
            scale *= 0.88f;
        }
        float pw = w * scale;
        float ph = pw * 1.5f;
        out.set(x, (h - ph) / 2f, x + pw, (h + ph) / 2f);
        return 0.92f * edgeFade(out);
    }

    /** Queue posters fade out over the last 45% of the width, before they reach the edge. */
    private float edgeFade(RectF r) {
        float width = getWidth();
        float start = width * 0.66f;
        if (r.left <= start) return 1f;
        return Math.max(0f, 1f - (r.left - start) / (width - start - 24 * dp));
    }

    // ---- drawing ---------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        if (hits.isEmpty() || getWidth() == 0) return;
        float deal = entered;
        // Far queue first, so nearer posters sit on top; the front and anything leaving last.
        for (int i = hits.size() - 1; i >= 0; i--) {
            float s = i - position;
            if (s < 0.5f) continue;
            drawPoster(canvas, i, s, deal);
        }
        drawText(canvas);
        for (int i = 0; i < hits.size(); i++) {
            float s = i - position;
            if (s >= 0.5f || s <= -1f) continue;
            drawPoster(canvas, i, s, deal);
        }
    }

    private void drawPoster(Canvas canvas, int index, float s, float deal) {
        int lo = (int) Math.floor(s);
        float t = s - lo;
        float aLo = slotRect(lo, from);
        float aHi = slotRect(lo + 1, to);
        rect.set(lerp(from.left, to.left, t), lerp(from.top, to.top, t),
                lerp(from.right, to.right, t), lerp(from.bottom, to.bottom, t));
        float alpha = lerp(aLo, aHi, t);
        if (s > 0.5f) {
            // Dealing in: the queue slides in from the right, each one a beat after the last.
            float lag = Math.max(0f, Math.min(1f, deal * 1.6f - (s - 1) * 0.12f));
            rect.offset((1f - lag) * 120 * dp, 0);
            alpha *= lag;
            alpha = Math.min(alpha, edgeFade(rect));
        } else if (deal < 1f) {
            alpha *= deal;
        }
        if (alpha <= 0.01f || rect.left > getWidth()) return;

        float radius = 8 * dp;
        SeerrClient.Hit hit = hits.get(index);
        Bitmap bitmap = hit.posterPath == null ? null : art.get(hit.posterPath);
        int a = Math.round(255 * Math.min(1f, alpha));
        if (bitmap != null) {
            BitmapShader shader = shaders.get(bitmap);
            if (shader == null) {
                shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                shaders.put(bitmap, shader);
            }
            // Centre-crop the poster into the rect.
            float scale = Math.max(rect.width() / bitmap.getWidth(), rect.height() / bitmap.getHeight());
            float dx = rect.left + (rect.width() - bitmap.getWidth() * scale) / 2f;
            float dy = rect.top + (rect.height() - bitmap.getHeight() * scale) / 2f;
            matrix.setScale(scale, scale);
            matrix.postTranslate(dx, dy);
            shader.setLocalMatrix(matrix);
            posterPaint.setShader(shader);
            posterPaint.setAlpha(a);
            canvas.drawRoundRect(rect, radius, radius, posterPaint);
        } else {
            blankPaint.setAlpha(a);
            canvas.drawRoundRect(rect, radius, radius, blankPaint);
        }

        if (hit.progress > 0 && hit.progress <= 1000 && rect.width() > 60 * dp) {
            float barH = 4 * dp;
            float inset = 8 * dp;
            float left = rect.left + inset;
            float right = rect.right - inset;
            float y = rect.bottom - inset - barH;
            barBack.setAlpha(Math.round(0.3f * a));
            barFront.setAlpha(a);
            canvas.drawRoundRect(left, y, right, y + barH, barH, barH, barBack);
            canvas.drawRoundRect(left, y, left + (right - left) * hit.progress / 1000f, y + barH, barH, barH, barFront);
        }

        if (isFocused() && Math.abs(s) < 0.5f) {
            float grow = 4 * dp;
            ringPaint.setAlpha(Math.round(255 * (1f - Math.abs(s) * 2f)));
            rect.inset(-grow, -grow);
            canvas.drawRoundRect(rect, radius + grow, radius + grow, ringPaint);
        }
    }

    private void drawText(Canvas canvas) {
        int nearest = Math.round(position);
        if (nearest < 0 || nearest >= hits.size()) return;
        float off = position - nearest;
        float fade = Math.max(0f, 1f - Math.abs(off) * 2.2f) * entered;
        if (fade <= 0.01f) return;
        SeerrClient.Hit hit = hits.get(nearest);
        float x = textX() - off * 40 * dp;
        float maxW = queueX() - textX() - 36 * dp;
        float h = getHeight();

        String kicker = getResources().getString(R.string.deck_kicker).toUpperCase(java.util.Locale.ROOT);
        if (hits.size() > 1) kicker += "   " + (nearest + 1) + " / " + hits.size();
        String title = fit(hit.title, titlePaint, maxW);
        String line = episodeLine(hit);
        String left = hit.minutesLeft > 0
                ? getResources().getString(R.string.deck_left, minutes(hit.minutesLeft)) : "";

        float t = Math.max(0.78f, z);
        float y = h / 2f - 58 * dp * t;
        withAlpha(kickerPaint, 0xB3, fade);
        canvas.drawText(kicker, x, y, kickerPaint);
        y += 46 * dp * t;
        withAlpha(titlePaint, 0xFF, fade);
        canvas.drawText(title, x, y, titlePaint);
        if (!line.isEmpty()) {
            y += 32 * dp * t;
            withAlpha(linePaint, 0xE6, fade);
            canvas.drawText(fit(line, linePaint, maxW), x, y, linePaint);
        }
        if (hit.progress > 0 && hit.progress <= 1000) {
            y += 26 * dp * t;
            float barW = Math.min(maxW, 240 * dp);
            float barH = 4 * dp;
            barBack.setAlpha(Math.round(0x4D * fade));
            barFront.setAlpha(Math.round(0xFF * fade));
            canvas.drawRoundRect(x, y, x + barW, y + barH, barH, barH, barBack);
            canvas.drawRoundRect(x, y, x + barW * hit.progress / 1000f, y + barH, barH, barH, barFront);
            if (!left.isEmpty()) {
                withAlpha(mutedPaint, 0xA6, fade);
                mutedPaint.getTextBounds("0", 0, 1, bounds);
                canvas.drawText(left, x + barW + 14 * dp, y + barH / 2f + bounds.height() / 2f, mutedPaint);
            }
        } else if (!left.isEmpty()) {
            y += 28 * dp * t;
            withAlpha(mutedPaint, 0xA6, fade);
            canvas.drawText(left, x, y, mutedPaint);
        }
        if (isFocused()) {
            y += 34 * dp * t;
            withAlpha(mutedPaint, 0xA6, fade);
            canvas.drawText(getResources().getString(R.string.deck_hint), x, y, mutedPaint);
        }
    }

    private String episodeLine(SeerrClient.Hit hit) {
        String sub = hit.subtitle == null ? "" : hit.subtitle;
        String ep = hit.episode == null ? "" : hit.episode;
        if (!sub.isEmpty() && !ep.isEmpty()) return sub + "  ·  " + ep;
        return sub.isEmpty() ? ep : sub;
    }

    private String minutes(int total) {
        if (total < 60) return total + " min";
        int h = total / 60;
        int m = total % 60;
        return m == 0 ? h + " h" : h + " h " + m + " min";
    }

    private static String fit(String text, TextPaint paint, float width) {
        if (text == null) return "";
        return TextUtils.ellipsize(text, paint, width, TextUtils.TruncateAt.END).toString();
    }

    private static void withAlpha(TextPaint paint, int base, float fade) {
        paint.setAlpha(Math.round(base * fade));
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
