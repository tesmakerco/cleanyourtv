package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import java.util.Random;

/**
 * A head of wheat, drawn once into a small picture: two rows of kernels up a short spine, each with its awn (the
 * bristle). SceneFront puts one on every stalk and turns it with the stalk, so the wheat moves stalk by stalk.
 */
final class Wheat {
    private Wheat() {}

    /**
     * A head w by h, its stem end at the bottom centre (6 above the edge) and its tip up. Each variant differs a
     * little in length, curve, colour and bristles.
     */
    static Bitmap head(int w, int h, int variant) {
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Random r = new Random(31 + variant * 7L);
        Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint awn = new Paint(Paint.ANTI_ALIAS_FLAG);
        awn.setStyle(Paint.Style.STROKE);
        awn.setStrokeCap(Paint.Cap.ROUND);
        RectF oval = new RectF();

        float u = h / 210f;
        int levels = 9 + variant % 3;
        float stepY = 12.5f * u;
        float curve = (r.nextFloat() - 0.5f) * 0.5f * u;
        float baseY = h - 6f - 8f * u, cx = w / 2f;
        // Ripe wheat: straw gold, a little redder or paler from head to head.
        int tone = variant % 3;
        int[] gold = tone == 0 ? new int[]{226, 166, 70} : tone == 1 ? new int[]{238, 184, 88} : new int[]{212, 148, 58};

        // The short neck under the kernels.
        awn.setStrokeWidth(3f * u);
        awn.setColor(rgb(gold, 0.86f, 255));
        canvas.drawLine(cx, h - 6f, cx, baseY, awn);

        // Bristles first, so the kernels sit on top of them.
        for (int i = 0; i <= levels; i++) {
            float y = baseY - i * stepY, x = cx + curve * i * i;
            for (int side = -1; side <= 1; side += 2) {
                float angle = side * (0.08f + r.nextFloat() * 0.22f) + curve * 0.05f * i;
                float len = (50f + r.nextFloat() * 40f) * u * (0.75f + 0.25f * i / levels);
                awn.setStrokeWidth((1.2f + r.nextFloat() * 0.6f) * u);
                awn.setColor(rgb(gold, 1.12f, 170 + r.nextInt(70)));
                float sx = x + side * 5f * u, sy = y - 6f * u;
                canvas.drawLine(sx, sy, sx + (float) Math.sin(angle) * len, sy - (float) Math.cos(angle) * len, awn);
            }
        }

        // Kernels in two rows, the left one half a step above the right, smaller towards the tip.
        for (int i = 0; i < levels; i++) {
            float taper = 1f - 0.42f * i / levels;
            float x = cx + curve * i * i;
            for (int side = -1; side <= 1; side += 2) {
                float y = baseY - i * stepY - (side < 0 ? stepY * 0.5f : 0f);
                float kw = 6.2f * u * taper, kh = 10.5f * u * taper;
                float kx = x + side * 5.6f * u * taper;
                canvas.save();
                canvas.rotate(side * 24f, kx, y);
                oval.set(kx - kw, y - kh, kx + kw, y + kh);
                body.setColor(rgb(gold, side < 0 ? 1f : 0.84f, 255));
                canvas.drawOval(oval, body);
                // Shade under each kernel and a light on its upper side, so the rows read.
                oval.set(kx - kw, y + kh * 0.2f, kx + kw, y + kh);
                body.setColor(rgb(gold, 0.52f, 150));
                canvas.drawOval(oval, body);
                oval.set(kx - kw * 0.5f, y - kh * 0.8f, kx + kw * 0.2f, y - kh * 0.1f);
                body.setColor(rgb(gold, 1.25f, 170));
                canvas.drawOval(oval, body);
                canvas.restore();
            }
        }
        // The kernel at the tip.
        float tipY = baseY - levels * stepY - 2f * u, tipX = cx + curve * levels * levels;
        oval.set(tipX - 4f * u, tipY - 9f * u, tipX + 4f * u, tipY + 6f * u);
        body.setColor(rgb(gold, 0.96f, 255));
        canvas.drawOval(oval, body);
        out.setHasMipMap(true);
        return out;
    }

    private static int rgb(int[] c, float k, int alpha) {
        return (alpha << 24) | (Math.min(255, Math.round(c[0] * k)) << 16) | (Math.min(255, Math.round(c[1] * k)) << 8)
                | Math.min(255, Math.round(c[2] * k));
    }
}
