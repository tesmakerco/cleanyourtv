package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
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

import java.io.InputStream;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The back of Home's layered scene, behind the clock: the sky's colour for the hour and the cloud cover, the glow of
 * a low sun, stars and the moon, separate clouds that drift with the wind, and a grey or stormy deck when it is
 * overcast. Everything comes from one SceneState, so any light goes with any sky.
 *
 * The still part (the sky's colour, the sun's glow and the cloud deck) is painted into one half-size picture
 * whenever the light or the weather changes, and the clouds are lit once at the same time. A frame then copies that
 * picture and the clouds as they are, with no colour filter: a TV's graphics chip is slow at filtering a full
 * screen, and fast at copying one.
 *
 * The land, the wheat and the weather falling in front of the clock are SceneFront.
 */
public final class SceneSky extends View {
    private static final float REF_W = 1920f;
    /** The pictures are cut from 1344x756 originals (nano-banana-layers/make-layers.py). */
    static final float ART_W = 1344f;
    private static final int STARS = 120, CLOUDS = 7;
    /** The sky ends behind the hills, a little over half way down. */
    private static final float SKY_BOTTOM = 0.56f;

    private final SceneState now = new SceneState();
    private final SceneState target = new SceneState();
    private boolean primed;
    private boolean active;
    private boolean scheduled;
    private long last;
    /** Whether something in the sky is moving, so the next frame of the scene should draw it again. */
    private boolean moving;

    private final Random random = new Random(7);
    private final Paint copy = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint puff = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix move = new Matrix();
    private final RectF box = new RectF();
    private RadialGradient moonGlow;

    /** The finished sky and the lit clouds on screen, and a second set the next ones are painted into. */
    private Bitmap skyShown, skySpare;
    private Bitmap[] cloudsShown, cloudsSpare;
    private final SceneState painted = new SceneState();
    private boolean hasPainted, painting, stale;
    private long paintedAt;
    private final ExecutorService painter = Executors.newSingleThreadExecutor(r -> new Thread(r, "scene-sky-paint"));

    /** star: x, y (shares of the width and of the sky's height), radius, phase, phase speed, alpha */
    private final float[][] stars = new float[STARS][6];
    /** cloud: x, y (share of the height), scale, speed, cloud cover at which it shows, picture */
    private final float[][] clouds = new float[CLOUDS][6];
    private Bitmap[] cloudArt;
    private Bitmap overcast, storm;
    private float s = 1f;

    public SceneSky(Context context) {
        this(context, null);
    }

    public SceneSky(Context context, AttributeSet attrs) {
        super(context, attrs);
        setWillNotDraw(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        for (float[] d : stars) {
            d[0] = random.nextFloat();
            // More stars high up than near the horizon.
            d[1] = (float) Math.pow(random.nextFloat(), 1.4);
            d[2] = 0.7f + random.nextFloat() * random.nextFloat() * 1.7f;
            d[3] = random.nextFloat() * 6.28f;
            d[4] = 0.4f + random.nextFloat() * 1.6f;
            d[5] = 0.35f + random.nextFloat() * 0.6f;
        }
        for (int i = 0; i < CLOUDS; i++) {
            float[] c = clouds[i];
            c[0] = (i * 0.37f + random.nextFloat() * 0.2f) % 1.3f - 0.15f;
            c[1] = 0.05f + ((i * 3) % CLOUDS) / (float) CLOUDS * 0.27f;
            c[2] = 0.45f + random.nextFloat() * 0.45f;
            c[3] = 0.7f + random.nextFloat() * 0.6f;
            c[4] = 0.05f + i * 0.085f;
            c[5] = i % 3;
        }
        load(context.getApplicationContext());
    }

    private void load(Context app) {
        new Thread(() -> {
            Bitmap[] art = {open(app, "cloud-1.webp", 1), open(app, "cloud-2.webp", 1), open(app, "cloud-3.webp", 2)};
            Bitmap grey = open(app, "sky-overcast.jpg", 1), dark = open(app, "sky-storm.jpg", 1);
            post(() -> {
                cloudArt = art;
                overcast = grey;
                storm = dark;
                cloudsShown = blank(art);
                cloudsSpare = blank(art);
                stale = true;
                invalidate();
            });
        }, "scene-sky").start();
    }

    /** Empty pictures the size of each cloud, for its lit copy. */
    private static Bitmap[] blank(Bitmap[] art) {
        Bitmap[] out = new Bitmap[art.length];
        for (int i = 0; i < art.length; i++) {
            if (art[i] != null) out[i] = Bitmap.createBitmap(art[i].getWidth(), art[i].getHeight(), Bitmap.Config.ARGB_8888);
        }
        return out;
    }

    /** A picture from assets/layers, or null. */
    static Bitmap open(Context context, String name, int sample) {
        try (InputStream in = context.getAssets().open("layers/" + name)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            return BitmapFactory.decodeStream(in, null, o);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    /** The scene to show. The first one is shown at once; later ones fade in. */
    void setScene(SceneState next) {
        target.set(next);
        if (!primed) {
            now.set(next);
            primed = true;
        }
        wake();
    }

    /** Home came or went, or Background motion was switched: no frames while nothing should move. */
    void setActive(boolean on) {
        active = on;
        if (on) wake();
    }

    private void wake() {
        last = SystemClock.uptimeMillis();
        if (!scheduled) invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        s = w / REF_W;
        moonGlow = new RadialGradient(0, 0, 1f, new int[]{0x66DCE6FF, 0x22C8D8FF, 0x00C8D8FF},
                new float[]{0.1f, 0.4f, 1f}, Shader.TileMode.CLAMP);
        // Half size: the sky is soft, and it is stretched back when it is copied.
        int bw = Math.max(1, w / 2), bh = Math.max(1, Math.round(h * SKY_BOTTOM / 2f));
        skyShown = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        skySpare = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        hasPainted = false;
        stale = true;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        scheduled = false;
    }

    /**
     * The scene's next frame. SceneFront keeps the one clock for both layers, so the window is drawn once for the
     * two of them and not once for each; when it holds still (focus is moving), so does the sky.
     */
    void frame() {
        if (active && moving) invalidate();
    }

    /**
     * Paints the still sky and lights the clouds for this scene, on the painter's thread, then shows them. Only one
     * at a time and at most five a second, so a fade from one weather to the next moves in small steps.
     */
    private void paint(long time) {
        if (painting || skySpare == null || time - paintedAt < 200) return;
        painting = true;
        paintedAt = time;
        stale = false;
        SceneState scene = now.copy();
        Bitmap sky = skySpare;
        Bitmap[] lit = cloudsSpare, art = cloudArt;
        Bitmap grey = overcast, dark = storm;
        painter.execute(() -> {
            paintSky(scene, sky, grey, dark);
            if (art != null && lit != null) {
                Paint p = new Paint();
                p.setColorFilter(new ColorMatrixColorFilter(scene.cloudLight()));
                for (int i = 0; i < art.length; i++) {
                    if (art[i] == null || lit[i] == null) continue;
                    lit[i].eraseColor(0);
                    new Canvas(lit[i]).drawBitmap(art[i], 0, 0, p);
                }
            }
            post(() -> {
                painting = false;
                if (sky != skySpare) {
                    // The view changed size meanwhile: this picture is for the old one.
                    stale = true;
                } else {
                    skySpare = skyShown;
                    skyShown = sky;
                    if (lit != null && lit == cloudsSpare) {
                        cloudsSpare = cloudsShown;
                        cloudsShown = lit;
                    }
                    painted.set(scene);
                    hasPainted = true;
                }
                invalidate();
            });
        });
    }

    /** The sky's colour, the low sun and the cloud deck, into a picture half the size of the sky on screen. */
    private static void paintSky(SceneState st, Bitmap out, Bitmap grey, Bitmap dark) {
        Canvas canvas = new Canvas(out);
        int w = out.getWidth(), h = out.getHeight();
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        // On screen the gradient ends half way down the view; the picture covers SKY_BOTTOM of it.
        p.setShader(new LinearGradient(0, 0, 0, h * 0.5f / SKY_BOTTOM, st.skyTop(), st.skyHorizon(), Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, p);

        // The low sun, behind the mountains in the morning; in the evening it is behind the viewer.
        float sun = st.warm * (st.morning ? 0.6f : 0.18f) * (1f - 0.75f * st.cover()) * (1f - st.fog);
        if (sun > 0.01f) {
            Matrix m = new Matrix();
            float r = w * 0.44f;
            m.setScale(r, r * 0.5f);
            m.postTranslate(w * 0.6f, h * 0.49f / SKY_BOTTOM);
            RadialGradient glow = new RadialGradient(0, 0, 1f, new int[]{0xFFFFD08A, 0x66FFB070, 0x00FF9860},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
            glow.setLocalMatrix(m);
            p.setShader(glow);
            p.setAlpha(Math.round(255 * sun));
            canvas.drawRect(0, 0, w, h, p);
        }

        // The overcast deck, and the storm deck over it as the rain grows.
        float cover = st.cover();
        if (cover > 0.01f) {
            p.setColorFilter(new ColorMatrixColorFilter(st.cloudLight()));
            float stormy = SceneState.clamp(st.rain * 1.2f + (st.thunder ? 0.5f : 0f));
            deck(canvas, p, grey, w, h, cover * (1f - 0.5f * st.fog));
            if (stormy > 0.01f) deck(canvas, p, dark, w, h, cover * stormy);
        }
    }

    private static void deck(Canvas canvas, Paint p, Bitmap art, int w, int h, float alpha) {
        if (art == null || alpha < 0.01f) return;
        BitmapShader shader = new BitmapShader(art, Shader.TileMode.MIRROR, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        m.setScale(w * 1.1f / art.getWidth(), h / (float) art.getHeight());
        shader.setLocalMatrix(m);
        p.setShader(shader);
        p.setAlpha(Math.round(255 * alpha));
        canvas.drawRect(0, 0, w, h, p);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        scheduled = false;
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0 || !primed) return;
        long time = SystemClock.uptimeMillis();
        float dt = Math.min(0.1f, (time - last) / 1000f);
        last = time;
        if (active) now.ease(target, dt);
        else now.set(target);
        float skyH = h * SKY_BOTTOM;

        // The still sky: painted again only when the light or the weather has changed.
        boolean owed = stale || !hasPainted || now.looksDifferent(painted);
        if (owed) paint(time);
        if (hasPainted) {
            box.set(0, 0, w, skyH);
            canvas.drawBitmap(skyShown, null, box, copy);
        }

        float starlight = now.stars();
        if (starlight > 0.01f) drawNight(canvas, w, skyH, starlight, time);

        float drift = active ? (4f + 70f * now.wind) * s * dt : 0f;
        float cover = now.cover();
        if (hasPainted) drawClouds(canvas, w, h, cover, drift);

        moving = active && (!now.near(target) || now.cloud > 0.03f || starlight > 0.01f);
        if (!moving && owed && !painting) {
            // The painter was busy a moment ago: look again shortly, so the last change is not left unpainted.
            scheduled = true;
            postInvalidateDelayed(220);
        }
    }

    private void drawNight(Canvas canvas, int w, float skyH, float starlight, long time) {
        float t = time / 1000f;
        for (float[] d : stars) {
            float twinkle = 0.55f + 0.45f * (float) Math.sin(d[3] + t * d[4]);
            dot.setColor(argb(d[5] * twinkle * starlight, 232, 238, 255));
            canvas.drawCircle(d[0] * w, d[1] * skyH * 0.82f, d[2] * s, dot);
        }
        // The moon, right of the clock and under the top buttons. It shows through thin cloud a little longer.
        float mx = w * 0.815f, my = skyH * 0.47f, r = 21f * s;
        move.setScale(r * 7f, r * 7f);
        move.postTranslate(mx, my);
        moonGlow.setLocalMatrix(move);
        glow.setShader(moonGlow);
        glow.setAlpha(Math.round(255 * starlight));
        canvas.drawCircle(mx, my, r * 7f, glow);
        dot.setColor(argb(0.95f * starlight, 236, 240, 250));
        canvas.drawCircle(mx, my, r, dot);
        dot.setColor(argb(0.10f * starlight, 120, 130, 160));
        canvas.drawCircle(mx - r * 0.25f, my - r * 0.2f, r * 0.28f, dot);
        canvas.drawCircle(mx + r * 0.3f, my + r * 0.3f, r * 0.2f, dot);
    }

    /** Separate clouds: more of them as the cover grows, fading into the deck when it closes. */
    private void drawClouds(Canvas canvas, int w, int h, float cover, float drift) {
        if (cloudsShown == null) return;
        float k = w / ART_W;
        for (float[] c : clouds) {
            Bitmap art = cloudsShown[(int) c[5]];
            if (art == null) continue;
            // cloud-3 is decoded at half size.
            float size = c[2] * k * ((int) c[5] == 2 ? 2f * 0.7f : 1f);
            float cw = art.getWidth() * size, ch = art.getHeight() * size;
            c[0] += drift * c[3] / w;
            if (c[0] * w > w + 20 * s) c[0] = -cw / w - 0.02f;
            float alpha = SceneState.smooth(c[4], c[4] + 0.1f, now.cloud) * (1f - 0.75f * cover) * (1f - 0.6f * now.fog);
            if (alpha < 0.01f) continue;
            puff.setAlpha(Math.round(255 * alpha));
            float x = c[0] * w, y = c[1] * h;
            box.set(x, y, x + cw, y + ch);
            canvas.drawBitmap(art, null, box, puff);
        }
    }

    static int argb(float alpha, int r, int g, int b) {
        int a = Math.round(Math.max(0f, Math.min(1f, alpha)) * 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
