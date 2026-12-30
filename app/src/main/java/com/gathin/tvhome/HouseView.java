package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The house in 3D, lit the way the real one is. Each room's light is its own picture, tinted with the light's colour,
 * dimmed to its level and added over the unlit house, so a change costs one redraw and no 3D work on the TV.
 * Arrows move between rooms, OK opens the picked room's controls, and holding OK (or Play/Pause) switches its light.
 */
final class HouseView extends View {
    interface Listener {
        void onPick(String key);
        void onOpen(String key);
        void onToggle(String key);
        /** An arrow that no room answers: the page moves focus to the tabs, the controls or the scenes. */
        void onLeave(int way);
    }

    /** What a room's light is doing now, and what is on screen on the way there. */
    static final class Lamp {
        boolean known, on, gone, auto;
        int pct;
        int color = 0xFFFFD7A8;
        String words = "";
        private float level, r = 1, g = .84f, b = .66f;
    }

    private static final long GLIDE_MS = 260;
    private final Paint photo = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint add = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF box = new RectF();
    private final float density;
    private final Typeface regular, medium;
    private final Map<String, Lamp> lamps = new HashMap<>();
    /** Lights that belong to no room in the picture: a column of names beside the house. */
    private final List<String[]> extras = new ArrayList<>();
    private HouseScene scene;
    private Listener listener;
    private String picked = "living_room";
    private boolean controlsOpen, held;
    private long lastFrame;

    HouseView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        regular = getResources().getFont(R.font.outfit_regular);
        medium = getResources().getFont(R.font.outfit_medium);
        add.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeJoin(Paint.Join.ROUND);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setDefaultFocusHighlightEnabled(false);
        setId(View.generateViewId());
        FocusRows.listen(this, (v, code, event) -> arrow(code, event));
    }

    void setListener(Listener next) { listener = next; }

    void setScene(HouseScene next) {
        scene = next;
        invalidate();
    }

    String picked() { return picked; }

    void pick(String key) {
        if (key == null || key.isEmpty() || key.equals(picked)) return;
        picked = key;
        describe();
        invalidate();
        if (listener != null) listener.onPick(key);
    }

    /** The picked room stays outlined, more quietly, while its controls have the focus. */
    void setControlsOpen(boolean open) {
        if (controlsOpen == open) return;
        controlsOpen = open;
        invalidate();
    }

    void setExtras(List<String[]> keyAndName) {
        extras.clear();
        extras.addAll(keyAndName);
        if (!isExtra(picked) && (scene == null || scene.room(picked) != null)) return;
        if (!isExtra(picked)) picked = "living_room";
    }

    Lamp lamp(String key) {
        Lamp lamp = lamps.get(key);
        if (lamp == null) lamps.put(key, lamp = new Lamp());
        return lamp;
    }

    void changed() {
        describe();
        lastFrame = SystemClock.uptimeMillis();
        invalidate();
    }

    private void describe() {
        String name = nameOf(picked);
        String words = lamp(picked).words;
        setContentDescription(words.isEmpty() ? name : name + ", " + words);
    }

    String nameOf(String key) {
        for (String[] extra : extras) if (extra[0].equals(key)) return extra[1];
        HouseScene.Room room = scene == null ? null : scene.room(key);
        return room == null ? "" : room.name;
    }

    private boolean isExtra(String key) { return extraAt(key) >= 0; }

    private int extraAt(String key) {
        for (int i = 0; i < extras.size(); i++) if (extras.get(i)[0].equals(key)) return i;
        return -1;
    }

    // ---- the remote

    private boolean arrow(int code, KeyEvent event) {
        int way = code == KeyEvent.KEYCODE_DPAD_LEFT ? HouseScene.LEFT : code == KeyEvent.KEYCODE_DPAD_UP ? HouseScene.UP
                : code == KeyEvent.KEYCODE_DPAD_RIGHT ? HouseScene.RIGHT : code == KeyEvent.KEYCODE_DPAD_DOWN ? HouseScene.DOWN : -1;
        if (way < 0) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        String next = next(way);
        if (!next.isEmpty()) pick(next);
        else if (event.getRepeatCount() == 0 && listener != null) listener.onLeave(way);
        return true;
    }

    private String next(int way) {
        int at = extraAt(picked);
        if (at >= 0) {
            if (way == HouseScene.UP) return at > 0 ? extras.get(at - 1)[0] : "";
            if (way == HouseScene.DOWN) return at + 1 < extras.size() ? extras.get(at + 1)[0] : "";
            return way == HouseScene.RIGHT ? westmost() : "";
        }
        HouseScene.Room room = scene == null ? null : scene.room(picked);
        if (room == null) return "";
        if (way == HouseScene.LEFT && room.go[way].isEmpty() && !extras.isEmpty() && picked.equals(westmost())) return extras.get(0)[0];
        return room.go[way];
    }

    /** Whether the picked room is in the far half of the picture. The controls are drawn in front of that half. */
    boolean pickedIsAtTheBack() {
        HouseScene.Room room = scene == null ? null : scene.room(picked);
        return room == null || room.labelY < scene.height / 2f;
    }

    private String westmost() {
        HouseScene.Room best = null;
        if (scene != null) for (HouseScene.Room room : scene.rooms) if (best == null || room.labelX < best.labelX) best = room;
        return best == null ? "" : best.key;
    }

    private static boolean ok(int code) {
        return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent event) {
        if (ok(code)) {
            if (event.getRepeatCount() == 0) {
                held = false;
                event.startTracking();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (event.getRepeatCount() == 0 && listener != null) listener.onToggle(picked);
            return true;
        }
        return super.onKeyDown(code, event);
    }

    @Override
    public boolean onKeyLongPress(int code, KeyEvent event) {
        if (!ok(code)) return super.onKeyLongPress(code, event);
        held = true;
        if (listener != null) listener.onToggle(picked);
        return true;
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent event) {
        if (!ok(code)) return super.onKeyUp(code, event);
        if (!held && event.isTracking() && !event.isCanceled() && listener != null) listener.onOpen(picked);
        held = false;
        return true;
    }

    @Override
    protected void onFocusChanged(boolean gained, int direction, android.graphics.Rect from) {
        super.onFocusChanged(gained, direction, from);
        invalidate();
    }

    // ---- drawing

    private float scale() { return Math.min(getWidth() / (float) scene.width, getHeight() / (float) scene.height); }

    /** Where the house ends on the left, for the column of names beside it. */
    private float originX(float k) { return getWidth() - scene.width * k; }

    @Override
    protected void onDraw(Canvas canvas) {
        if (scene == null || scene.base == null || getWidth() == 0) return;
        float k = scale(), ox = originX(k);
        long now = SystemClock.uptimeMillis();
        float step = Math.min(1f, Math.max(0f, (now - lastFrame) / (float) GLIDE_MS) * 1.6f);
        lastFrame = now;
        boolean moving = false;

        box.set(ox, 0, ox + scene.width * k, scene.height * k);
        canvas.drawBitmap(scene.base, null, box, photo);
        for (HouseScene.Room room : scene.rooms) {
            Lamp lamp = lamp(room.key);
            moving |= glide(lamp, step);
            if (lamp.level < .01f || room.glow == null) continue;
            int mul = Color.rgb(Math.round(255 * lamp.r * lamp.level), Math.round(255 * lamp.g * lamp.level), Math.round(255 * lamp.b * lamp.level));
            add.setColorFilter(new LightingColorFilter(mul, 0));
            box.set(ox + room.x * k, room.y * k, ox + (room.x + room.w) * k, (room.y + room.h) * k);
            canvas.drawBitmap(room.glow, null, box, add);
        }
        HouseScene.Room at = scene.room(picked);
        if (at != null) outline(canvas, at, k, ox);
        for (HouseScene.Room room : scene.rooms) if (room != at) label(canvas, room.name, lamp(room.key), ox + room.labelX * k, room.labelY * k, false, false);
        if (at != null) label(canvas, at.name, lamp(at.key), ox + at.labelX * k, at.labelY * k, true, false);
        float y = 24 * density;
        for (String[] extra : extras) {
            label(canvas, extra[1], lamp(extra[0]), 0, y, extra[0].equals(picked), true);
            y += 44 * density;
        }
        if (moving) postInvalidateOnAnimation();
    }

    /** One step towards what the light is really doing. True while there is further to go. */
    private static boolean glide(Lamp lamp, float step) {
        float level = lamp.on && !lamp.gone ? shown(lamp.pct) : 0f;
        float r = Color.red(lamp.color) / 255f, g = Color.green(lamp.color) / 255f, b = Color.blue(lamp.color) / 255f;
        if (lamp.level < .02f) { lamp.r = r; lamp.g = g; lamp.b = b; }     // coming on: no slide through the old colour
        float far = Math.max(Math.abs(level - lamp.level), Math.max(Math.abs(r - lamp.r), Math.max(Math.abs(g - lamp.g), Math.abs(b - lamp.b))));
        if (far < .012f) {
            lamp.level = level; lamp.r = r; lamp.g = g; lamp.b = b;
            return false;
        }
        lamp.level += (level - lamp.level) * step;
        lamp.r += (r - lamp.r) * step;
        lamp.g += (g - lamp.g) * step;
        lamp.b += (b - lamp.b) * step;
        return true;
    }

    /** A light at 10% still visibly lights its room, as it does to the eye. */
    static float shown(int pct) {
        return .26f + .74f * Math.max(0, Math.min(100, pct)) / 100f;
    }

    private void outline(Canvas canvas, HouseScene.Room room, float k, float ox) {
        path.rewind();
        for (int i = 0; i < 4; i++) {
            float x = ox + room.outline[i * 2] * k, y = room.outline[i * 2 + 1] * k;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        path.close();
        boolean strong = isFocused();
        if (strong) {
            line.setStrokeWidth(9 * density);
            line.setColor(0x38FFFFFF);
            canvas.drawPath(path, line);
        }
        line.setStrokeWidth((strong ? 3f : 2f) * density);
        line.setColor(strong ? 0xFFFFFFFF : controlsOpen ? 0xB3FFFFFF : 0x66FFFFFF);
        canvas.drawPath(path, line);
    }

    private void label(Canvas canvas, String name, Lamp lamp, float x, float y, boolean on, boolean fromLeft) {
        boolean strong = on && isFocused();
        text.setTypeface(medium);
        text.setTextSize(13 * density);
        float nameW = text.measureText(name);
        text.setTypeface(regular);
        text.setTextSize(11.5f * density);
        float wordsW = text.measureText(lamp.words);
        float padX = 9 * density, w = Math.max(nameW, wordsW) + padX * 2, h = 34 * density;
        float left = fromLeft ? x : Math.max(0, Math.min(getWidth() - w, x - w / 2f)), top = Math.max(0, Math.min(getHeight() - h, y - h / 2f));
        box.set(left, top, left + w, top + h);
        fill.setColor(strong ? 0xFFFFFFFF : on ? 0xE60B0D14 : 0xA60B0D14);
        canvas.drawRoundRect(box, 9 * density, 9 * density, fill);
        float cx = left + w / 2f;
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(medium);
        text.setTextSize(13 * density);
        text.setColor(strong ? 0xFF101018 : 0xFFFFFFFF);
        canvas.drawText(name, cx, top + 14.5f * density, text);
        text.setTypeface(regular);
        text.setTextSize(11.5f * density);
        text.setColor(strong ? 0xCC101018 : lamp.on && !lamp.gone ? 0xE6FFFFFF : 0xB3FFFFFF);
        canvas.drawText(lamp.words, cx, top + 27.5f * density, text);
        text.setTextAlign(Paint.Align.LEFT);
    }
}
