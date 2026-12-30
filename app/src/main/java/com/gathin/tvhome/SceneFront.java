package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The front of Home's layered scene, drawn over the clock so the clock stands behind the mountains: the Blue
 * Mountains, the hills and the wheat field (bare, dusted with snow, or covered), wheat stalks that lean and sway
 * with the wind, fog, rain from a sprinkle to a downpour, snow from light to heavy, and a rare flash of lightning.
 *
 * The wind shows in the wheat. Each stalk is drawn by itself, bending from its root with a head that nods, and gusts
 * travel across the field as waves; the picture of the field is never warped. Wind also slants the rain, carries the
 * snow sideways and moves the clouds (SceneSky).
 *
 * Everything comes from one SceneState, so any light goes with any sky and any weather.
 *
 * The mountains and the ground, lit for the hour and shaded towards the dock, are painted into one picture whenever
 * the light, the weather or the snow on the ground changes. A frame copies that picture as it is, with no colour
 * filter, and draws only what moves on top of it. The wheat heads are lit at the same time, once, so the stalks
 * are drawn without a filter too.
 *
 * When focus moves, the scene holds still for a moment as one flat picture (a hardware layer), so a button's focus
 * animation is not drawn together with every stalk and raindrop.
 */
public final class SceneFront extends View implements android.view.ViewTreeObserver.OnGlobalFocusChangeListener {
    private static final float REF_W = 1920f, REF_H = 1080f;
    private static final float ART_W = SceneSky.ART_W;
    /** The land picture starts at row 350 of the 756-row art; the mountains are rows 290 to 382. */
    private static final float LAND_TOP = 350f, MOUNTAIN_TOP = 290f, MOUNTAIN_BASE = 382f;
    /** The whole land sits this far down the 1080-high screen, so the ridge crosses the lower part of the clock. */
    private static final float DROP = 36f;
    /** The mountains are raised a little about their base, to stand up into the digits. */
    private static final float RISE = 1.15f;

    private static final int EARS = 5;
    /** A head of wheat is drawn once at this size and scaled for each row. */
    private static final int EAR_W = 84, EAR_H = 210;
    private static final float[][] ROWS = SceneState.WHEAT_ROWS;
    /** The straw colour of a stalk in plain daylight. */
    private static final int STRAW = 0xFFD09C48;
    private static final int MAX_RAIN = 150, MAX_SNOW = 150, MISTS = 4;

    private final SceneState now = new SceneState();
    private final SceneState target = new SceneState();
    private boolean primed, active, particles = true, scheduled;
    private long last;
    private float s = 1f;

    private final Random random = new Random();
    private final Paint copy = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint stem = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ear = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wash = new Paint();
    private final Paint mist = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boltPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF box = new RectF();
    private final Matrix move = new Matrix();

    /** The finished land on screen, and a second picture the next one is painted into. */
    private Bitmap landShown, landSpare;
    /**
     * The wheat heads in the same light, one set for each row (row * EARS + variant): a row nearer the dock is in
     * more of its shade. And the stalks' colour in that light, before the shade.
     */
    private Bitmap[] earsShown, earsSpare;
    private int strawShown = STRAW;
    /** Where the land picture starts on screen: the top of the mountains. */
    private float landTop;
    private final SceneState painted = new SceneState();
    private boolean hasPainted, painting, stale;
    private long paintedAt;
    private final ExecutorService painter = Executors.newSingleThreadExecutor(r -> new Thread(r, "scene-land-paint"));

    private Bitmap mountains, bare, dusted, snowy;
    private boolean snowAsked;
    private final Bitmap[] ears = new Bitmap[EARS];
    private final Bitmap[] bolts = new Bitmap[2];

    /** stalk: x, root y, height, size, phase, stiffness, head, row's wave offset */
    private float[][] stalks = new float[0][];
    private final float[] seg = new float[16];
    /** Phases that run faster in more wind; kept as running sums so a change of wind never makes the field jump. */
    private float wave, flutter;

    /** rain: x, y, length, speed, alpha, width, splash, splash size, splash x, splash y */
    private final float[][] rain = new float[MAX_RAIN][10];
    /** snow: x, y, radius, fall speed, own drift, wobble, wobble speed, alpha */
    private final float[][] snow = new float[MAX_SNOW][8];
    private final float[][] fog = new float[MISTS][4];
    private RadialGradient mistShade;
    private final Paint veilPaint = new Paint();
    private LinearGradient veilShade;
    private int veilColor = -1;

    private float flash;
    /** Focus moved a moment ago: the scene is one still picture until this time. */
    private long holdUntil;
    /** The sky behind the clock: it draws its moving parts on this layer's clock. */
    private SceneSky sky;
    private final Runnable tick = () -> {
        invalidate();
        if (sky != null) sky.frame();
    };
    private final Runnable resume = () -> {
        holdUntil = 0;
        setLayerType(LAYER_TYPE_NONE, null);
        last = SystemClock.uptimeMillis();
        invalidate();
    };
    private boolean flicker;
    private long nextFlash;
    private int bolt;
    private float boltX;

    public SceneFront(Context context) {
        this(context, null);
    }

    public SceneFront(Context context, AttributeSet attrs) {
        super(context, attrs);
        setWillNotDraw(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        ring.setStyle(Paint.Style.STROKE);
        stem.setStyle(Paint.Style.STROKE);
        stem.setStrokeCap(Paint.Cap.ROUND);
        Context app = context.getApplicationContext();
        new Thread(() -> {
            Bitmap m = SceneSky.open(app, "mountains.webp", 1), land = SceneSky.open(app, "land-bare.webp", 1);
            Bitmap b1 = SceneSky.open(app, "bolt-1.webp", 1), b2 = SceneSky.open(app, "bolt-2.webp", 1);
            Bitmap[] heads = new Bitmap[EARS];
            for (int i = 0; i < EARS; i++) heads[i] = Wheat.head(EAR_W, EAR_H, i);
            post(() -> {
                mountains = m;
                bare = land;
                bolts[0] = b1;
                bolts[1] = b2;
                System.arraycopy(heads, 0, ears, 0, EARS);
                earsShown = blankEars();
                earsSpare = blankEars();
                stale = true;
                invalidate();
            });
        }, "scene-front").start();
    }

    private static Bitmap[] blankEars() {
        Bitmap[] out = new Bitmap[ROWS.length * EARS];
        for (int i = 0; i < out.length; i++) {
            out[i] = Bitmap.createBitmap(EAR_W, EAR_H, Bitmap.Config.ARGB_8888);
            out[i].setHasMipMap(true);
        }
        return out;
    }

    /** The shade towards the dock at the height where a row's heads stand: a stalk there is about 104 tall. */
    private static float headShade(int row) {
        return SceneState.dockShade((ROWS[row][0] - 104f * ROWS[row][1]) / REF_H);
    }

    /** The scene to show. The first one is shown at once; later ones fade in. */
    void setScene(SceneState next) {
        target.set(next);
        if (!primed) {
            now.set(next);
            primed = true;
        }
        if (next.ground > 0 && !snowAsked) loadSnow();
        if (next.thunder && nextFlash == 0) nextFlash = SystemClock.uptimeMillis() + (long) range(25_000, 80_000);
        if (!next.thunder) nextFlash = 0;
        wake();
    }

    /** The two snowy grounds are only loaded once there is snow to show. */
    private void loadSnow() {
        snowAsked = true;
        Context app = getContext().getApplicationContext();
        new Thread(() -> {
            Bitmap a = SceneSky.open(app, "land-dusted.webp", 1), b = SceneSky.open(app, "land-snow.webp", 1);
            post(() -> {
                dusted = a;
                snowy = b;
                stale = true;
                invalidate();
            });
        }, "scene-snow").start();
    }

    /** The sky layer, so both layers share one frame clock. */
    void setSky(SceneSky layer) {
        sky = layer;
    }

    /** Home came or went, or Background motion was switched: no frames while nothing should move. */
    void setActive(boolean on) {
        active = on;
        if (on) wake();
        else if (holdUntil != 0) {
            removeCallbacks(resume);
            resume.run();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnGlobalFocusChangeListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnGlobalFocusChangeListener(this);
        removeCallbacks(resume);
        removeCallbacks(tick);
        scheduled = false;
        if (holdUntil != 0) resume.run();
        super.onDetachedFromWindow();
    }

    /**
     * Focus moved: hold still for a moment. The scene becomes one flat picture, which costs the TV a single copy a
     * frame while the focus animation runs; then it moves on from where it stopped. A lightning flash is never
     * held, or it would hang on the screen.
     */
    @Override
    public void onGlobalFocusChanged(View oldFocus, View newFocus) {
        if (!active || !hasPainted || flash > 0f) return;
        holdUntil = SystemClock.uptimeMillis() + SceneState.FOCUS_PAUSE_MS;
        if (getLayerType() != LAYER_TYPE_HARDWARE) setLayerType(LAYER_TYPE_HARDWARE, null);
        removeCallbacks(resume);
        postDelayed(resume, SceneState.FOCUS_PAUSE_MS);
    }

    /** Weather on Home's "nothing moving": no rain, snow, mist or lightning are drawn. The wheat still follows the wind. */
    void setParticles(boolean on) {
        particles = on;
        wake();
    }

    /** A flash in three seconds, to try it: real ones are minutes apart. */
    void flashSoon() {
        nextFlash = SystemClock.uptimeMillis() + 3000;
        wake();
    }

    private void wake() {
        last = SystemClock.uptimeMillis();
        if (!scheduled) invalidate();
    }

    private float range(float min, float max) {
        return min + random.nextFloat() * (max - min);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        s = w / REF_W;
        float k = h / REF_H;
        Random r = new Random(11);
        int n = 0;
        for (float[] row : ROWS) n += (int) row[2];
        stalks = new float[n][11];
        int i = 0;
        for (int rowAt = 0; rowAt < ROWS.length; rowAt++) {
            float[] row = ROWS[rowAt];
            int count = (int) row[2];
            for (int j = 0; j < count; j++) {
                float[] d = stalks[i++];
                // Spread along the row, each a little off its even place.
                d[0] = (j + 0.15f + r.nextFloat() * 0.7f) / count * w;
                d[1] = (row[0] + (r.nextFloat() - 0.5f) * 26f * row[1]) * k;
                d[2] = (78f + r.nextFloat() * 52f) * row[1] * k;
                d[3] = row[1] * k * (0.85f + r.nextFloat() * 0.3f);
                d[4] = r.nextFloat() * 6.28f;
                d[5] = 0.75f + r.nextFloat() * 0.5f;
                d[6] = r.nextInt(EARS);
                d[7] = rowAt * 0.9f;
                d[8] = rowAt;
                // The shade towards the dock on the stalk's lower and upper halves.
                d[9] = SceneState.dockShade((d[1] - d[2] * 0.25f) / h);
                d[10] = SceneState.dockShade((d[1] - d[2] * 0.75f) / h);
            }
        }
        for (float[] d : rain) rainDrop(d, true, w, h);
        for (float[] d : snow) flake(d, true, w, h);
        for (float[] f : fog) {
            f[0] = range(0, w);
            f[1] = range(h * 0.42f, h * 0.95f);
            f[2] = range(300, 520) * s;
            f[3] = range(0.12f, 0.28f) * s * (random.nextBoolean() ? 1 : -1);
        }
        mistShade = new RadialGradient(0, 0, 1f, new int[]{0x30E0E6EE, 0x16E0E6EE, 0x00E0E6EE},
                new float[]{0.1f, 0.6f, 1f}, Shader.TileMode.CLAMP);
        // The land picture runs from the top of the mountains to the bottom of the screen, no wider than the art.
        float art = w / ART_W;
        landTop = MOUNTAIN_BASE * art + DROP * k - (MOUNTAIN_BASE - MOUNTAIN_TOP) * art * RISE;
        int bw = Math.max(1, Math.min(w, Math.round(ART_W)));
        int bh = Math.max(1, Math.round((h - landTop) * bw / (float) w));
        landShown = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        landSpare = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        hasPainted = false;
        stale = true;
    }

    /**
     * Paints the mountains and the ground for this scene, on the painter's thread, then shows them. Only one at a
     * time and at most five a second, so a fade from one weather to the next moves in small steps.
     */
    private void paint(long time) {
        if (painting || landSpare == null || bare == null || time - paintedAt < 200) return;
        painting = true;
        paintedAt = time;
        stale = false;
        SceneState scene = now.copy();
        Bitmap out = landSpare;
        Bitmap m = mountains, b = bare, d = dusted, sn = snowy;
        Bitmap[] lit = earsSpare;
        int w = getWidth(), h = getHeight();
        float top = landTop;
        painter.execute(() -> {
            paintLand(scene, out, m, b, d, sn, w, h, top);
            float[] light = scene.landLight(0f);
            if (lit != null) {
                // The heads in this light, once, instead of a filter on every head in every frame.
                Paint p = new Paint();
                float[] dim = new float[20];
                for (int row = 0; row < ROWS.length; row++) {
                    // The hour's light, then the shade towards the dock where this row's heads stand.
                    float keep = 1f - headShade(row);
                    System.arraycopy(light, 0, dim, 0, 20);
                    for (int c = 0; c < 15; c++) dim[c] *= keep;
                    p.setColorFilter(new ColorMatrixColorFilter(dim));
                    for (int i = 0; i < EARS; i++) {
                        if (ears[i] == null) continue;
                        Bitmap to = lit[row * EARS + i];
                        to.eraseColor(0);
                        new Canvas(to).drawBitmap(ears[i], 0, 0, p);
                    }
                }
            }
            int straw = SceneState.lit(light, STRAW);
            post(() -> {
                painting = false;
                if (out != landSpare) {
                    // The view changed size meanwhile: this picture is for the old one.
                    stale = true;
                } else {
                    landSpare = landShown;
                    landShown = out;
                    if (lit != null && lit == earsSpare) {
                        earsSpare = earsShown;
                        earsShown = lit;
                    }
                    strawShown = straw;
                    painted.set(scene);
                    hasPainted = true;
                }
                invalidate();
            });
        });
    }

    /**
     * The mountains, hazed by the weather, then the ground (bare, dusted or covered), all in the hour's light, then
     * the shade towards the dock. Drawn in screen coordinates, scaled down to the picture.
     */
    private static void paintLand(SceneState st, Bitmap out, Bitmap mountains, Bitmap bare, Bitmap dusted, Bitmap snowy,
            int w, int h, float landTop) {
        out.eraseColor(0);
        Canvas canvas = new Canvas(out);
        float q = out.getWidth() / (float) w;
        canvas.scale(q, q);
        canvas.translate(0, -landTop);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        RectF box = new RectF();
        float k = w / ART_W, drop = DROP * h / REF_H;
        if (mountains != null) {
            float base = MOUNTAIN_BASE * k + drop;
            p.setColorFilter(new ColorMatrixColorFilter(st.landLight(st.mountainHaze())));
            box.set(0, base - (MOUNTAIN_BASE - MOUNTAIN_TOP) * k * RISE, w, base);
            canvas.drawBitmap(mountains, null, box, p);
        }
        float top = LAND_TOP * k + drop;
        // Bare at 0, covered at 2. At 1 the snow is starting to stick: the dusted ground with about a third of the
        // covered one over it, so it reads as snow from across the room.
        float g = st.ground;
        p.setColorFilter(new ColorMatrixColorFilter(st.landLight(0f)));
        box.set(0, top, w, top + bare.getHeight() * k);
        canvas.drawBitmap(g >= 1f && dusted != null ? dusted : bare, null, box, p);
        if (g < 1f && g > 0.004f && dusted != null) {
            p.setAlpha(Math.round(255 * g));
            canvas.drawBitmap(dusted, null, box, p);
        }
        float white = g < 1f ? 0.35f * g : 0.35f + 0.65f * (g - 1f);
        if (white > 0.004f && snowy != null) {
            p.setAlpha(Math.round(255 * Math.min(1f, white)));
            canvas.drawBitmap(snowy, null, box, p);
        }
        // Towards the dock, and a little behind Continue watching, so white text reads on a bright field. Only on
        // the land: the sky above the ridge is left alone.
        Paint shade = new Paint();
        shade.setShader(new LinearGradient(0, 0, 0, h, new int[]{0x00000000, 0x00000000, 0x38000000, 0x8C000000},
                new float[]{0f, 0.42f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        shade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP));
        canvas.drawRect(0, h * 0.4f, w, h, shade);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        scheduled = false;
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0 || !primed) return;
        long time = SystemClock.uptimeMillis();
        boolean held = holdUntil != 0;
        float dt = held ? 0f : Math.min(0.1f, (time - last) / 1000f);
        last = time;
        if (!active) now.set(target);
        else if (!held) now.ease(target, dt);
        float step = active ? dt : 0f;

        boolean storm = particles && now.thunder;
        if (storm) lightning(canvas, w, h, dt, time);
        // The still land: painted again only when the light, the weather or the snow on the ground has changed.
        boolean owed = stale || !hasPainted || now.looksDifferent(painted);
        if (owed) paint(time);
        if (hasPainted) {
            box.set(0, landTop, w, h);
            canvas.drawBitmap(landShown, null, box, copy);
        }
        drawWheat(canvas, w, h, step);
        if (now.fog > 0.01f) drawFog(canvas, w, h, step);
        // Nothing hangs in the air while the scene is still (another page is up).
        boolean falling = particles && active;
        if (falling && now.rain > 0.02f) drawRain(canvas, w, h, step);
        if (falling && now.snow > 0.02f) drawSnow(canvas, w, h, step);
        if (flash > 0f) {
            wash.setColor(SceneSky.argb(flash, 226, 232, 255));
            canvas.drawRect(0, 0, w, h, wash);
        }

        if (!active && owed && !painting) {
            // The painter was busy a moment ago: look again shortly, so the last change is not left unpainted.
            scheduled = true;
            postInvalidateDelayed(220);
        }
        if (active && !held) {
            scheduled = true;
            // The wheat in a light breeze moves slowly enough for 20 frames a second; wind, rain and snow get 30.
            boolean fast = now.wind > 0.2f || (particles && (now.rain > 0.02f || now.snow > 0.02f)) || flash > 0f;
            // 30 ms, not 33: the timer is followed by a wait for the screen's next refresh, and 33 often misses it.
            long frame = fast ? 30 : 50;
            // One timer only: a draw asked for by something else (a fresh land picture) must not start a second.
            removeCallbacks(tick);
            postDelayed(tick, Math.max(0, frame - (SystemClock.uptimeMillis() - time)));
        }
    }

    // ---- the wheat ---------------------------------------------------------------------------------------------

    /**
     * Each stalk leans downwind and bends more towards its tip; gusts cross the field as two waves of different
     * lengths, so stalks next to each other move together and the far side of the field follows a moment later. In
     * calm air the heads only nod.
     */
    private void drawWheat(Canvas canvas, int w, int h, float dt) {
        if (earsShown == null || !hasPainted) return;
        float wind = now.wind;
        // The gusts' travel speed and the quick shiver of single stalks both grow with the wind.
        wave += dt * (0.35f + 3.2f * wind);
        flutter += dt * (1.3f + 5.5f * wind);
        float lean = 0.03f + 0.5f * wind;
        float swing = 0.035f + 0.34f * wind;
        float shiver = 0.012f + 0.07f * wind;
        float k1 = 6.28f / (760f * s), k2 = 6.28f / (290f * s);
        for (float[] d : stalks) {
            float x = d[0], y = d[1];
            float gust = (float) Math.sin(x * k1 - wave + d[7]) * 0.65f
                    + (float) Math.sin(x * k2 - wave * 1.7f + d[7] * 2.1f) * 0.35f;
            // A gust pushes the stalk over; between gusts it springs most of the way back.
            float bend = lean * (0.7f + 0.3f * gust) + swing * gust * d[5]
                    + shiver * (float) Math.sin(flutter * d[5] + d[4]);
            float len = d[2] / 4f;
            seg[0] = x;
            seg[1] = y;
            float px = x, py = y, a = 0f;
            for (int i = 1; i <= 4; i++) {
                // Stiff at the root, bending more towards the head.
                a = bend * (i * i) / 16f * 1.25f;
                px += len * (float) Math.sin(a);
                py -= len * (float) Math.cos(a);
                int at = (i - 1) * 4;
                seg[at + 2] = px;
                seg[at + 3] = py;
                if (i < 4) {
                    seg[at + 4] = px;
                    seg[at + 5] = py;
                }
            }
            stem.setStrokeWidth(Math.max(1f, 2.4f * d[3]));
            stem.setColor(SceneState.shaded(strawShown, d[9]));
            canvas.drawLines(seg, 0, 8, stem);
            stem.setColor(SceneState.shaded(strawShown, d[10]));
            canvas.drawLines(seg, 8, 8, stem);
            // The head hangs a little past the stalk's own angle, and nods with the shiver.
            Bitmap head = earsShown[(int) d[8] * EARS + (int) d[6]];
            float nod = a * 1.2f + 0.10f + 0.5f * shiver * (float) Math.sin(flutter * 1.3f + d[4] * 2f);
            float size = d[3] * 108f / EAR_H;
            move.setTranslate(-EAR_W / 2f, -EAR_H + 6f);
            move.postScale(size, size);
            move.postRotate((float) Math.toDegrees(nod));
            move.postTranslate(px, py);
            canvas.drawBitmap(head, move, ear);
        }
    }

    // ---- fog, rain, snow ---------------------------------------------------------------------------------------

    private void drawFog(Canvas canvas, int w, int h, float dt) {
        // A veil over the land, thickest at the foot of the mountains, then slow banks of mist.
        int veil = now.skyHorizon() & 0xFFFFFF;
        if (veil != veilColor || veilShade == null) {
            veilColor = veil;
            veilShade = new LinearGradient(0, h * 0.30f, 0, h, new int[]{veil, 0xFF000000 | veil, 0xB0000000 | veil},
                    new float[]{0f, 0.28f, 1f}, Shader.TileMode.CLAMP);
        }
        veilPaint.setShader(veilShade);
        veilPaint.setAlpha(Math.round(255 * 0.55f * now.fog));
        canvas.drawRect(0, h * 0.30f, w, h, veilPaint);
        if (!particles) return;
        mist.setShader(mistShade);
        mist.setAlpha(Math.round(255 * now.fog));
        for (float[] f : fog) {
            f[0] += f[3] * dt * 60f;
            if (f[3] > 0 && f[0] - f[2] > w) f[0] = -f[2];
            if (f[3] < 0 && f[0] + f[2] < 0) f[0] = w + f[2];
            move.setScale(f[2], f[2] * 0.6f);
            move.postTranslate(f[0], f[1]);
            mistShade.setLocalMatrix(move);
            canvas.drawRect(f[0] - f[2], f[1] - f[2], f[0] + f[2], f[1] + f[2], mist);
        }
    }

    private void rainDrop(float[] d, boolean anywhere, int w, int h) {
        float heavy = now.rain;
        d[2] = range(12, 22) * s * (1f + 2.2f * heavy);
        d[0] = range(-0.35f * w, w + 60 * s);
        d[1] = anywhere ? range(0, h) : -d[2];
        d[3] = range(13, 19) * s * (1f + 1.5f * heavy);
        d[4] = range(0.10f, 0.22f) * (1f + 0.6f * heavy);
        d[5] = range(1.0f, 1.3f) * s * (1f + 0.5f * heavy);
        d[6] = 0;
        d[7] = range(3, 6) * (1f + 1.3f * heavy);
    }

    private void drawRain(Canvas canvas, int w, int h, float dt) {
        float k = dt * 60f;
        // A sprinkle is a few short drops; a downpour is many long fast ones. Wind slants them.
        int n = Math.min(MAX_RAIN, Math.round(14 + 140 * now.rain));
        float slant = 0.05f + 0.6f * now.wind;
        for (int i = 0; i < n; i++) {
            float[] d = rain[i];
            if (d[6] > 0) {
                d[6] += dt * 30f;
                float a = Math.max(0f, (1f - d[6] / d[7]) * d[4] * 0.7f);
                ring.setColor(SceneSky.argb(a, 220, 235, 255));
                ring.setStrokeWidth(1.4f * s);
                box.set(d[8] - d[6] * 1.5f * s, d[9] - d[6] * 0.6f * s, d[8] + d[6] * 1.5f * s, d[9] + d[6] * 0.6f * s);
                canvas.drawOval(box, ring);
                if (d[6] >= d[7]) rainDrop(d, false, w, h);
            } else {
                d[1] += d[3] * k;
                d[0] += d[3] * k * slant;
                if (d[1] >= h - range(10, 80) * s) {
                    d[6] = 1;
                    d[8] = d[0];
                    d[9] = d[1];
                } else {
                    line.setColor(SceneSky.argb(d[4], 205, 225, 255));
                    line.setStrokeWidth(d[5]);
                    canvas.drawLine(d[0], d[1], d[0] - d[2] * slant, d[1] - d[2], line);
                }
            }
        }
    }

    private void flake(float[] d, boolean anywhere, int w, int h) {
        d[0] = range(-0.3f * w, w + 50 * s);
        d[1] = anywhere ? range(0, h) : -10 * s;
        d[2] = range(1.6f, 4.0f) * s;
        d[3] = range(1.0f, 2.4f) * s;
        d[4] = range(-0.4f, 0.4f) * s;
        d[5] = range(0, 6.28f);
        d[6] = range(0.015f, 0.035f);
        d[7] = range(0.35f, 0.8f);
    }

    private void drawSnow(Canvas canvas, int w, int h, float dt) {
        float k = dt * 60f;
        // Light snow is a few slow flakes; heavy snow is many, a little larger and faster. Wind carries them sideways.
        int n = Math.min(MAX_SNOW, Math.round(18 + 132 * now.snow));
        float fall = 1f + 0.8f * now.snow, carry = 7f * now.wind * s, big = 1f + 0.35f * now.snow;
        for (int i = 0; i < n; i++) {
            float[] d = snow[i];
            d[5] += d[6] * k;
            d[1] += d[3] * fall * k;
            d[0] += ((float) Math.sin(d[5]) * 0.75f * s + d[4] + carry) * k;
            if (d[1] > h + 10 * s || d[0] > w + 60 * s) flake(d, false, w, h);
            dot.setColor(SceneSky.argb(d[7], 246, 250, 255));
            canvas.drawCircle(d[0], d[1], d[2] * big, dot);
        }
    }

    // ---- lightning ---------------------------------------------------------------------------------------------

    /**
     * Rare: one flash every one to three minutes, gone in about a third of a second. The sky lights up, sometimes
     * with a second flicker, and a bolt shows over the mountains for the brightest few frames only.
     */
    private void lightning(Canvas canvas, int w, int h, float dt, long time) {
        if (nextFlash != 0 && time >= nextFlash && flash <= 0f) {
            flash = range(0.30f, 0.42f);
            flicker = random.nextFloat() < 0.5f;
            bolt = random.nextInt(bolts.length);
            boltX = random.nextBoolean() ? range(0.04f, 0.22f) : range(0.72f, 0.9f);
            nextFlash = time + (long) range(SceneState.FLASH_GAP_MIN_MS, SceneState.FLASH_GAP_MAX_MS);
        }
        if (flash <= 0f) return;
        flash = Math.max(0f, flash - dt * SceneState.FLASH_FADE_PER_SECOND);
        if (flash < 0.08f && flicker) {
            flicker = false;
            flash = range(0.16f, 0.24f);
        }
        Bitmap b = bolts[bolt];
        if (b != null && flash > 0.14f) {
            float height = h * 0.5f, width = height * b.getWidth() / b.getHeight();
            box.set(boltX * w, 0, boltX * w + width, height);
            canvas.drawBitmap(b, null, box, boltPaint);
        }
    }
}
