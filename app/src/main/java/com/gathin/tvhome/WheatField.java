package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.Build;

import java.util.Random;

/**
 * The wheat that moves: about 180 stalks that lean and sway with the wind, each on its own, drawn together as one
 * mesh. Drawn one at a time they were over 500 drawing commands a frame, which took a TV half of its frame just to
 * issue; the mesh is one.
 *
 * Every stem and head is a few triangles cut from one picture (the sheet), which holds a soft-edged strip of stem
 * and the five heads at each row's own size. The sheet is lit for the hour off the main thread, then swapped in.
 */
final class WheatField {
    private static final float REF_W = 1920f, REF_H = 1080f;
    private static final int EARS = 5;
    /** A head of wheat is drawn at this size, and scaled for each row. */
    private static final int EAR_W = 84, EAR_H = 210;
    /** How tall a head stands on a stalk of size 1, and how much larger than its row's size a stalk can be. */
    private static final float HEAD = 108f, LARGEST = 1.15f;
    private static final float[][] ROWS = SceneState.WHEAT_ROWS;
    /** The straw colour of a stalk in plain daylight. */
    private static final int STRAW = 0xFFD09C48;
    /** Empty pixels around each piece of the sheet, so its edges stay soft and neighbours never bleed in. */
    private static final int PAD = 2;

    /** A stem is four pieces end to end; a head is one. */
    private static final int PIECES = 4;
    static final int VERTS = (PIECES + 1) * 2 + 4, INDICES = (PIECES + 1) * 6;

    /** stalk: x, root y, height, size, phase, stiffness, head, wave offset, row */
    private final float[][] stalks;
    /** The shade towards the dock at each joint of each stem, and the stem's colour there in this light. */
    private final float[] jointShade;
    private final float s;

    private final Bitmap plain;
    private Bitmap shown, spare;
    private final Rect[] bands = new Rect[ROWS.length];
    /** Each row's head pictures: left edge of the first, top, step to the next, scale. Then the stem strip's centre. */
    private final float[][] cells = new float[ROWS.length][5];
    private int litStraw = STRAW;
    private boolean ready;

    private final float[] verts, texs;
    private final int[] colors;
    private final short[] indices;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    /** Phases that run faster in more wind; kept as running sums so a change of wind never makes the field jump. */
    private float wave, flutter;

    WheatField(int w, int h) {
        s = w / REF_W;
        float k = h / REF_H;
        int n = count();
        stalks = new float[n][];
        jointShade = new float[n * (PIECES + 1)];
        verts = new float[n * VERTS * 2];
        texs = new float[n * VERTS * 2];
        colors = new int[n * VERTS];
        indices = indices(n);

        Random r = new Random(11);
        int i = 0;
        for (int rowAt = 0; rowAt < ROWS.length; rowAt++) {
            float[] row = ROWS[rowAt];
            int count = (int) row[2];
            for (int j = 0; j < count; j++) {
                float[] d = new float[9];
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
                for (int at = 0; at <= PIECES; at++) {
                    jointShade[i * (PIECES + 1) + at] = SceneState.dockShade((d[1] - d[2] * at / PIECES) / h);
                }
                stalks[i++] = d;
            }
        }

        // Lay the sheet out: a band for each row, its stem strip first and then its five heads.
        int sheetW = 1, y = 0;
        for (int row = 0; row < ROWS.length; row++) {
            float scale = ROWS[row][1] * k * LARGEST * HEAD / EAR_H;
            int stemW = (int) Math.ceil(stemWidth(ROWS[row][1] * k)) + 1 + 2 * PAD;
            int cellW = (int) Math.ceil(EAR_W * scale) + 2 * PAD, cellH = (int) Math.ceil(EAR_H * scale) + 2 * PAD;
            bands[row] = new Rect(0, y, stemW + cellW * EARS, y + cellH);
            cells[row][0] = stemW;
            cells[row][1] = y;
            cells[row][2] = cellW;
            cells[row][3] = scale;
            cells[row][4] = stemW / 2f;
            sheetW = Math.max(sheetW, bands[row].right);
            y += cellH;
        }
        plain = Bitmap.createBitmap(sheetW, y, Bitmap.Config.ARGB_8888);
        shown = Bitmap.createBitmap(sheetW, y, Bitmap.Config.ARGB_8888);
        spare = Bitmap.createBitmap(sheetW, y, Bitmap.Config.ARGB_8888);
        placeTextures();
    }

    static int count() {
        int n = 0;
        for (float[] row : ROWS) n += (int) row[2];
        return n;
    }

    private static float stemWidth(float size) {
        return Math.max(1f, 2.4f * size);
    }

    /** Two triangles for each piece of stem, then two for the head, stalk after stalk, so nearer rows cover farther. */
    static short[] indices(int n) {
        short[] out = new short[n * INDICES];
        int at = 0;
        for (int i = 0; i < n; i++) {
            int first = i * VERTS;
            for (int p = 0; p <= PIECES; p++) {
                // The head's four corners follow the stem's ten, in the same left, right, left, right order.
                int a = first + (p < PIECES ? p * 2 : (PIECES + 1) * 2);
                out[at++] = (short) a;
                out[at++] = (short) (a + 1);
                out[at++] = (short) (a + 2);
                out[at++] = (short) (a + 1);
                out[at++] = (short) (a + 3);
                out[at++] = (short) (a + 2);
            }
        }
        return out;
    }

    /** Where each corner sits in the sheet. This never changes; only the corners on screen move. */
    private void placeTextures() {
        for (int i = 0; i < stalks.length; i++) {
            float[] cell = cells[(int) stalks[i][8]];
            int t = i * VERTS * 2;
            float half = cell[4], mid = cell[1] + (bands[(int) stalks[i][8]].height()) / 2f;
            for (int at = 0; at <= PIECES; at++) {
                texs[t++] = 0f;
                texs[t++] = mid;
                texs[t++] = half * 2f;
                texs[t++] = mid;
            }
            // One empty pixel all round comes along with the head, for a soft edge.
            float left = cell[0] + stalks[i][6] * cell[2] + PAD - 1, top = cell[1] + PAD - 1;
            float right = left + EAR_W * cell[3] + 2, bottom = top + EAR_H * cell[3] + 2;
            texs[t++] = left;
            texs[t++] = top;
            texs[t++] = right;
            texs[t++] = top;
            texs[t++] = left;
            texs[t++] = bottom;
            texs[t++] = right;
            texs[t] = bottom;
        }
    }

    /** The sheet in plain daylight. */
    private void paintPlain() {
        Canvas canvas = new Canvas(plain);
        Paint stem = new Paint(Paint.ANTI_ALIAS_FLAG);
        // White: a stem takes its colour from the mesh.
        stem.setColor(0xFFFFFFFF);
        for (int row = 0; row < ROWS.length; row++) {
            float[] cell = cells[row];
            Rect band = bands[row];
            float half = stemWidth(cell[3] * EAR_H / HEAD / LARGEST) / 2f;
            canvas.drawRect(cell[4] - half, band.top, cell[4] + half, band.bottom, stem);
            for (int i = 0; i < EARS; i++) {
                canvas.save();
                canvas.translate(cell[0] + i * cell[2] + PAD, cell[1] + PAD);
                canvas.scale(cell[3], cell[3]);
                Wheat.head(canvas, EAR_W, EAR_H, i);
                canvas.restore();
            }
        }
    }

    /**
     * Lights the spare sheet for this hour and weather: the heads once, instead of a filter on every head in every
     * frame. Called on the painter's thread; show() then swaps it in.
     */
    void light(float[] light) {
        if (!ready) {
            paintPlain();
            ready = true;
        }
        spare.eraseColor(0);
        Canvas canvas = new Canvas(spare);
        Paint p = new Paint();
        float[] dim = new float[20];
        Rect part = new Rect();
        for (int row = 0; row < ROWS.length; row++) {
            Rect band = bands[row];
            int stem = (int) cells[row][0];
            part.set(0, band.top, stem, band.bottom);
            p.setColorFilter(null);
            canvas.drawBitmap(plain, part, part, p);
            // The hour's light, then the shade towards the dock where this row's heads stand.
            float keep = 1f - headShade(row);
            System.arraycopy(light, 0, dim, 0, 20);
            for (int c = 0; c < 15; c++) dim[c] *= keep;
            p.setColorFilter(new ColorMatrixColorFilter(dim));
            part.set(stem, band.top, band.right, band.bottom);
            canvas.drawBitmap(plain, part, part, p);
        }
        litStraw = SceneState.lit(light, STRAW);
    }

    /** The shade towards the dock at the height where a row's heads stand: a stalk there is about 104 tall. */
    private static float headShade(int row) {
        return SceneState.dockShade((ROWS[row][0] - 104f * ROWS[row][1]) / REF_H);
    }

    /** Puts the sheet that was just lit on screen. Main thread. */
    void show() {
        Bitmap lit = spare;
        spare = shown;
        shown = lit;
        // A new shader each time: one made earlier keeps showing the sheet as it was then.
        paint.setShader(new BitmapShader(lit, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        for (int i = 0; i < stalks.length; i++) {
            int c = i * VERTS;
            for (int at = 0; at <= PIECES; at++) {
                int color = SceneState.shaded(litStraw, jointShade[i * (PIECES + 1) + at]);
                colors[c++] = color;
                colors[c++] = color;
            }
            for (int at = 0; at < 4; at++) colors[c++] = 0xFFFFFFFF;
        }
    }

    /**
     * Each stalk leans downwind and bends more towards its tip; gusts cross the field as two waves of different
     * lengths, so stalks next to each other move together and the far side of the field follows a moment later. In
     * calm air the heads only nod.
     */
    void draw(Canvas canvas, float wind, float dt) {
        // A window only draws meshes from Android 10 on. Before that the painted field is there without the stalks.
        if (Build.VERSION.SDK_INT < 29) return;
        // The gusts' travel speed and the quick shiver of single stalks both grow with the wind.
        wave += dt * (0.35f + 3.2f * wind);
        flutter += dt * (1.3f + 5.5f * wind);
        float lean = 0.03f + 0.5f * wind;
        float swing = 0.035f + 0.34f * wind;
        float shiver = 0.012f + 0.07f * wind;
        float k1 = 6.28f / (760f * s), k2 = 6.28f / (290f * s);
        for (int i = 0; i < stalks.length; i++) {
            float[] d = stalks[i];
            float[] cell = cells[(int) d[8]];
            float x = d[0], y = d[1];
            float gust = (float) Math.sin(x * k1 - wave + d[7]) * 0.65f
                    + (float) Math.sin(x * k2 - wave * 1.7f + d[7] * 2.1f) * 0.35f;
            // A gust pushes the stalk over; between gusts it springs most of the way back.
            float bend = lean * (0.7f + 0.3f * gust) + swing * gust * d[5]
                    + shiver * (float) Math.sin(flutter * d[5] + d[4]);
            float len = d[2] / PIECES, a = 0f;
            // The strip is as wide as its row's stems, so it is stretched or squeezed a little for this one.
            float half = cell[4] * stemWidth(d[3]) / stemWidth(cell[3] * EAR_H / HEAD / LARGEST);
            int v = i * VERTS * 2;
            for (int at = 0; at <= PIECES; at++) {
                float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
                verts[v++] = x - half * cos;
                verts[v++] = y - half * sin;
                verts[v++] = x + half * cos;
                verts[v++] = y + half * sin;
                if (at == PIECES) break;
                // Stiff at the root, bending more towards the head.
                a = bend * ((at + 1) * (at + 1)) / (float) (PIECES * PIECES) * 1.25f;
                x += len * (float) Math.sin(a);
                y -= len * (float) Math.cos(a);
            }
            // The head hangs a little past the stalk's own angle, and nods with the shiver.
            float nod = a * 1.2f + 0.10f + 0.5f * shiver * (float) Math.sin(flutter * 1.3f + d[4] * 2f);
            float cos = (float) Math.cos(nod), sin = (float) Math.sin(nod);
            float size = d[3] * HEAD / EAR_H, edge = size / cell[3];
            float side = EAR_W / 2f * size + edge, top = -(EAR_H - 6f) * size - edge, bottom = 6f * size + edge;
            v = corner(v, x, y, -side, top, cos, sin);
            v = corner(v, x, y, side, top, cos, sin);
            v = corner(v, x, y, -side, bottom, cos, sin);
            corner(v, x, y, side, bottom, cos, sin);
        }
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, verts.length, verts, 0, texs, 0, colors, 0,
                indices, 0, indices.length, paint);
    }

    private int corner(int v, float x, float y, float dx, float dy, float cos, float sin) {
        verts[v] = x + dx * cos - dy * sin;
        verts[v + 1] = y + dx * sin + dy * cos;
        return v + 2;
    }
}
