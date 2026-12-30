package com.gathin.tvhome;

/*
 * Rain, snow, storm and fog ported from Couch TV's tv-home/web/ambient-weather.js (https://github.com/Seagey/couch-tv).
 * Sprinkle, downpour, wind, cloud shadows, sunlit motes and stars added for this launcher in the same way.
 *
 * MIT License
 *
 * Copyright (c) 2026 Seagey
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
 * documentation files (the "Software"), to deal in the Software without restriction, including without limitation
 * the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and
 * to permit persons to whom the Software is furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or substantial portions of
 * the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
 * THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF
 * CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS
 * IN THE SOFTWARE.
 */

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import java.util.Random;

/**
 * The weather moving over Home's scene (Scenery.Sky), drawn on a Canvas like an animated picture but sharp at any
 * size: a light sprinkle, a downpour with splashes, a storm's rain and lightning, snow, drifting fog, cloud shadows
 * sliding over the fields, sunlit motes, wind streaks with chaff, or stars that twinkle with a shooting star now and
 * then.
 *
 * At most 140 small shapes a frame; 30 frames a second for rain, snow and wind, 20 for the slow ones. Only while Home
 * is on screen; CLEAR draws nothing and schedules no frames.
 */
public final class WeatherFx extends View {
    private static final int MAX = 140, MAX_FOG = 4;
    private static final long FAST_MS = 32, SLOW_MS = 50;
    /** Couch TV works in a 1920x1080 page; sizes are scaled from that. */
    private static final float REF_W = 1920f;

    private final Random random = new Random();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wash = new Paint();
    private final Paint mist = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final float[][] p = new float[MAX][10];
    private final float[][] fog = new float[MAX_FOG][5];
    /** One gradient per mist or cloud shadow, centred on the origin and built in reset(): a frame only moves it. */
    private final RadialGradient[] mists = new RadialGradient[MAX_FOG];
    private final Matrix move = new Matrix();

    private Scenery.Sky sky = Scenery.Sky.CLEAR;
    private boolean running;
    private long last;
    private float flash;
    private boolean flicker;
    private long nextFlash;
    /** A shooting star: x, y, progress 0..1 (negative while waiting), speed. */
    private final float[] meteor = new float[4];
    private long nextMeteor;
    private float s = 1f;

    public WeatherFx(Context context) {
        this(context, null);
    }

    public WeatherFx(Context context, AttributeSet attrs) {
        super(context, attrs);
        setWillNotDraw(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        ring.setStyle(Paint.Style.STROKE);
    }

    /** The weather to draw. CLEAR stops the frames. */
    void setSky(Scenery.Sky next) {
        if (next == null) next = Scenery.Sky.CLEAR;
        if (next == sky && (running || next == Scenery.Sky.CLEAR)) return;
        sky = next;
        reset();
        setVisibility(sky == Scenery.Sky.CLEAR ? GONE : VISIBLE);
        if (sky == Scenery.Sky.CLEAR) running = false;
        else start();
    }

    Scenery.Sky sky() {
        return sky;
    }

    /** Home went away or came back: no frames while it is hidden. */
    void setActive(boolean active) {
        if (!active) {
            running = false;
        } else if (sky != Scenery.Sky.CLEAR) {
            start();
        }
    }

    private void start() {
        if (running) return;
        running = true;
        last = SystemClock.uptimeMillis();
        if (sky == Scenery.Sky.STORM) nextFlash = last + (long) range(5000, 12000);
        if (sky == Scenery.Sky.STARS) nextMeteor = last + (long) range(12000, 30000);
        postInvalidateOnAnimation();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        s = w / REF_W;
        reset();
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        super.onDetachedFromWindow();
    }

    private float range(float min, float max) {
        return min + random.nextFloat() * (max - min);
    }

    /** How many shapes this weather draws. */
    private int count() {
        switch (sky) {
            case DRIZZLE: return 36;
            case RAIN: return 120;
            case STORM: return 130;
            case SNOW: return 60;
            case SUN: return 28;
            case WIND: return 40;
            case STARS: return 70;
            default: return 0;
        }
    }

    private void reset() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        for (int i = 0; i < MAX; i++) {
            float[] d = p[i];
            switch (sky) {
                case SNOW: snow(d, true, w, h); break;
                case SUN: mote(d, true, w, h); break;
                case WIND: gust(d, i, true, w, h); break;
                case STARS: star(d, w, h); break;
                default: rain(d, true, w, h); break;
            }
        }
        boolean clouds = sky == Scenery.Sky.CLOUDS;
        for (int i = 0; i < MAX_FOG; i++) {
            float[] f = fog[i];
            f[0] = range(0, w);
            if (clouds) {
                // A cloud's shadow on the fields: wide, soft and dark, sliding with the wind.
                f[1] = range(h * 0.58f, h * 0.95f);
                f[2] = range(380, 620) * s;
                f[3] = range(0.35f, 0.6f) * s;
                f[4] = range(0.12f, 0.2f);
            } else {
                f[1] = range(h * 0.35f, h * 0.95f);
                f[2] = range(260, 480) * s;
                f[3] = range(0.12f, 0.28f) * s * (random.nextBoolean() ? 1 : -1);
                f[4] = range(0.04f, 0.08f);
            }
            int r = clouds ? 10 : 220, g = clouds ? 12 : 230, b = clouds ? 20 : 240;
            mists[i] = new RadialGradient(0, 0, f[2], new int[]{argb(f[4], r, g, b), argb(f[4] * 0.45f, r, g, b),
                    argb(0, r, g, b)}, new float[]{0.1f, 0.6f, 1f}, Shader.TileMode.CLAMP);
        }
        flash = 0;
        flicker = false;
        meteor[2] = -1;
    }

    private float slant() {
        return sky == Scenery.Sky.DRIZZLE ? 0.08f : sky == Scenery.Sky.STORM ? 0.26f : 0.16f;
    }

    // rain: x, y, len, speed, alpha, width, splash, splashMax, splashX, splashY
    private void rain(float[] d, boolean anywhere, int w, int h) {
        boolean light = sky == Scenery.Sky.DRIZZLE;
        d[2] = (light ? range(12, 22) : range(34, 62)) * s;
        d[0] = range(-200 * s, w + 150 * s);
        d[1] = anywhere ? range(0, h) : -d[2];
        d[3] = (light ? range(13, 19) : range(30, 44)) * s;
        d[4] = light ? range(0.10f, 0.22f) : range(0.14f, 0.34f);
        d[5] = (light ? range(1.0f, 1.3f) : range(1.3f, 2.0f)) * s;
        d[6] = 0;
        d[7] = light ? range(3, 6) : range(6, 14);
    }

    // snow: x, y, radius, speedY, speedX, wobble, wobbleSpeed, alpha
    private void snow(float[] d, boolean anywhere, int w, int h) {
        d[0] = range(-50 * s, w + 50 * s);
        d[1] = anywhere ? range(0, h) : -10 * s;
        d[2] = range(1.8f, 4.2f) * s;
        d[3] = range(1.0f, 2.6f) * s;
        d[4] = range(-0.4f, 0.4f) * s;
        d[5] = range(0, (float) (Math.PI * 2));
        d[6] = range(0.015f, 0.035f);
        d[7] = range(0.3f, 0.75f);
    }

    // sunlit mote: x, y, radius, speedX, speedY, phase, phaseSpeed, alpha
    private void mote(float[] d, boolean anywhere, int w, int h) {
        d[0] = anywhere ? range(0, w) : -10 * s;
        d[1] = range(h * 0.3f, h * 0.98f);
        d[2] = range(1.4f, 3.4f) * s;
        d[3] = range(0.25f, 0.7f) * s;
        d[4] = range(-0.25f, 0.05f) * s;
        d[5] = range(0, (float) (Math.PI * 2));
        d[6] = range(0.02f, 0.06f);
        d[7] = range(0.25f, 0.6f);
    }

    // wind: x, y, length (0 for chaff), speed, alpha, phase, phaseSpeed, radius
    private void gust(float[] d, int i, boolean anywhere, int w, int h) {
        boolean streak = i < 18;
        d[0] = anywhere ? range(-200 * s, w) : range(-400 * s, -40 * s);
        d[1] = streak ? range(h * 0.05f, h * 0.9f) : range(h * 0.45f, h * 0.98f);
        d[2] = streak ? range(90, 240) * s : 0;
        d[3] = (streak ? range(18, 30) : range(12, 22)) * s;
        d[4] = streak ? range(0.05f, 0.12f) : range(0.35f, 0.65f);
        d[5] = range(0, (float) (Math.PI * 2));
        d[6] = range(0.04f, 0.1f);
        d[7] = range(1.3f, 2.6f) * s;
    }

    // star: x, y, radius, phase, phaseSpeed, alpha
    private void star(float[] d, int w, int h) {
        d[0] = range(0, w);
        d[1] = range(0, h * 0.4f);
        d[2] = range(0.8f, 2.0f) * s;
        d[3] = range(0, (float) (Math.PI * 2));
        d[4] = range(0.02f, 0.07f);
        d[5] = range(0.35f, 0.85f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!running || sky == Scenery.Sky.CLEAR) return;
        int w = getWidth(), h = getHeight();
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.1f, (now - last) / 1000f);
        last = now;
        float k = dt * 60f;
        int n = count();
        switch (sky) {
            case DRIZZLE: case RAIN: case STORM: drawRain(canvas, n, w, h, k, dt, now); break;
            case SNOW: drawSnow(canvas, n, w, h, k); break;
            case SUN: drawMotes(canvas, n, w, h, k); break;
            case WIND: drawWind(canvas, n, w, h, k); break;
            case STARS: drawStars(canvas, n, w, h, k, dt, now); break;
            case CLOUDS: case FOG: drawMists(canvas, w, k, sky == Scenery.Sky.CLOUDS); break;
            default: break;
        }
        long frame = sky == Scenery.Sky.SUN || sky == Scenery.Sky.STARS || sky == Scenery.Sky.CLOUDS
                || sky == Scenery.Sky.FOG ? SLOW_MS : FAST_MS;
        long wait = Math.max(0, frame - (SystemClock.uptimeMillis() - now));
        postInvalidateDelayed(wait);
    }

    private void drawRain(Canvas canvas, int n, int w, int h, float k, float dt, long now) {
        float wind = slant();
        for (int i = 0; i < n; i++) {
            float[] d = p[i];
            if (d[6] > 0) {
                d[6] += dt * 30f;
                float a = Math.max(0f, (1f - d[6] / d[7]) * d[4] * 0.7f);
                ring.setColor(argb(a, 220, 235, 255));
                ring.setStrokeWidth(1.4f * s);
                oval.set(d[8] - d[6] * 1.5f * s, d[9] - d[6] * 0.6f * s,
                        d[8] + d[6] * 1.5f * s, d[9] + d[6] * 0.6f * s);
                canvas.drawOval(oval, ring);
                if (d[6] >= d[7]) rain(d, false, w, h);
            } else {
                d[1] += d[3] * k;
                d[0] += d[3] * k * wind;
                if (d[1] >= h - range(10, 80) * s) {
                    d[6] = 1;
                    d[8] = d[0];
                    d[9] = d[1];
                } else {
                    line.setColor(argb(d[4], 205, 225, 255));
                    line.setStrokeWidth(d[5]);
                    canvas.drawLine(d[0], d[1], d[0] - d[2] * wind, d[1] - d[2], line);
                }
            }
        }
        if (sky != Scenery.Sky.STORM) return;
        // Lightning: a bright flash, often a second flicker just after, then quiet for a while.
        if (now >= nextFlash && flash <= 0) {
            flash = range(0.28f, 0.42f);
            flicker = random.nextFloat() < 0.6f;
            nextFlash = now + (long) range(7000, 18000);
        }
        if (flash > 0) {
            flash = Math.max(0f, flash - dt * 1.6f);
            if (flash < 0.08f && flicker) {
                flicker = false;
                flash = range(0.18f, 0.28f);
            }
            wash.setColor(argb(flash, 225, 232, 255));
            canvas.drawRect(0, 0, w, h, wash);
        }
    }

    private void drawSnow(Canvas canvas, int n, int w, int h, float k) {
        for (int i = 0; i < n; i++) {
            float[] d = p[i];
            d[5] += d[6] * k;
            d[1] += d[3] * k;
            d[0] += ((float) Math.sin(d[5]) * 0.75f * s + d[4]) * k;
            if (d[1] > h + 10 * s || d[0] < -20 * s || d[0] > w + 20 * s) snow(d, false, w, h);
            dot.setColor(argb(d[7], 245, 250, 255));
            canvas.drawCircle(d[0], d[1], d[2], dot);
        }
    }

    private void drawMotes(Canvas canvas, int n, int w, int h, float k) {
        for (int i = 0; i < n; i++) {
            float[] d = p[i];
            d[5] += d[6] * k;
            d[0] += d[3] * k;
            d[1] += (d[4] + (float) Math.sin(d[5]) * 0.18f * s) * k;
            if (d[0] > w + 10 * s || d[1] < h * 0.2f) mote(d, false, w, h);
            float glint = 0.45f + 0.55f * (0.5f + 0.5f * (float) Math.sin(d[5] * 2.3f));
            dot.setColor(argb(d[7] * glint, 255, 244, 214));
            canvas.drawCircle(d[0], d[1], d[2], dot);
        }
    }

    private void drawWind(Canvas canvas, int n, int w, int h, float k) {
        line.setStrokeWidth(1.2f * s);
        for (int i = 0; i < n; i++) {
            float[] d = p[i];
            d[5] += d[6] * k;
            d[0] += d[3] * k;
            float sway = (float) Math.sin(d[5]) * 6f * s;
            if (d[0] - d[2] > w + 20 * s) gust(d, i, false, w, h);
            if (d[2] > 0) {
                line.setColor(argb(d[4], 255, 250, 238));
                canvas.drawLine(d[0] - d[2], d[1] + sway * 0.5f, d[0], d[1] + sway, line);
            } else {
                // Chaff off the wheat, tumbling as it goes.
                d[1] += (float) Math.cos(d[5] * 1.7f) * 1.2f * s * k;
                dot.setColor(argb(d[4], 232, 196, 132));
                canvas.drawCircle(d[0], d[1] + sway, d[7], dot);
            }
        }
    }

    private void drawStars(Canvas canvas, int n, int w, int h, float k, float dt, long now) {
        for (int i = 0; i < n; i++) {
            float[] d = p[i];
            d[3] += d[4] * k;
            float twinkle = 0.3f + 0.7f * (0.5f + 0.5f * (float) Math.sin(d[3]));
            dot.setColor(argb(d[5] * twinkle, 235, 240, 255));
            canvas.drawCircle(d[0], d[1], d[2], dot);
        }
        if (meteor[2] < 0 && now >= nextMeteor) {
            meteor[0] = range(w * 0.15f, w * 0.75f);
            meteor[1] = range(h * 0.03f, h * 0.2f);
            meteor[2] = 0;
            meteor[3] = range(0.9f, 1.4f);
            nextMeteor = now + (long) range(20000, 45000);
        }
        if (meteor[2] >= 0) {
            meteor[2] += dt * meteor[3];
            float t = meteor[2];
            if (t >= 1f) {
                meteor[2] = -1;
            } else {
                float travel = 360 * s, tail = 140 * s;
                float hx = meteor[0] + travel * t, hy = meteor[1] + travel * 0.35f * t;
                float fade = t < 0.2f ? t / 0.2f : 1f - (t - 0.2f) / 0.8f;
                line.setStrokeWidth(1.6f * s);
                line.setColor(argb(0.75f * fade, 240, 245, 255));
                canvas.drawLine(hx - tail, hy - tail * 0.35f, hx, hy, line);
            }
        }
    }

    private void drawMists(Canvas canvas, int w, float k, boolean clouds) {
        for (int i = 0; i < MAX_FOG; i++) {
            float[] f = fog[i];
            if (mists[i] == null) continue;
            if (clouds && i == MAX_FOG - 1) continue;
            f[0] += f[3] * k;
            float span = f[2] * (clouds ? 1.9f : 1f);
            if (f[3] > 0 && f[0] - span > w) f[0] = -span;
            if (f[3] < 0 && f[0] + span < 0) f[0] = w + span;
            move.setScale(clouds ? 1.9f : 1f, clouds ? 0.55f : 1f);
            move.postTranslate(f[0], f[1]);
            mists[i].setLocalMatrix(move);
            mist.setShader(mists[i]);
            canvas.drawRect(f[0] - span, f[1] - f[2], f[0] + span, f[1] + f[2], mist);
        }
    }

    private static int argb(float alpha, int r, int g, int b) {
        int a = Math.round(Math.max(0f, Math.min(1f, alpha)) * 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
