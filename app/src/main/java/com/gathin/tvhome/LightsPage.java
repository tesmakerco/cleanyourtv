package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Lights tab: a house in 3D (HouseView), lit as the real one is. Arrows move between rooms. OK opens the picked
 * room's controls: Left and Right change the brightness at once, Down reaches the colours, then on or off and Auto.
 * Back returns to the house. Holding OK on a room, or Play/Pause, switches its light without opening anything.
 * The scenes sit under the house. All on and All off cover the living room, kitchen, and dining; the rest are
 * scripts in Home Assistant. Every press shows on screen at once and Home Assistant is asked what really happened after.
 * The launcher talks to Home Assistant. It does not talk to the bulbs.
 */
final class LightsPage {
    private static final String PREFS = "tv_house";
    private static final String HA_URL = "ha_base_url";
    private static final String HA_TOKEN = "ha_token";
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private static final String AREA_TEMPLATE =
            "{% for s in states.light %}{{ s.entity_id }}|{{ area_name(s.entity_id) or '' }}\n{% endfor %}";
    private static final Pattern ENTITY = Pattern.compile("^light\\.[a-z0-9_]{1,80}$");
    private static final Pattern BOOLEAN = Pattern.compile("^input_boolean\\.[a-z0-9_]{1,80}$");
    private static final Pattern DOMAIN = Pattern.compile("^[a-z_]{1,40}$");
    private static final Pattern SERVICE = Pattern.compile("^[a-z_][a-z0-9_]{0,80}$");
    private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9._\\-]{20,500}$");
    /** Presses on the brightness bar are sent as one level, this long after the last of them. */
    private static final long LEVEL_WAIT_MS = 170;
    /** A bulb's state trails the call. Read it back once it has settled, and again after a slow fade. */
    private static final long SETTLE_MS = 1300, SETTLE_AGAIN_MS = 4000;
    private static final long POLL_MS = 15_000;
    private static final ExecutorService EXEC = daemon("ha-lights");
    private static final ExecutorService PICTURES = daemon("house-pictures");
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Scenes under the house. All on and All off are the launcher's own; the others start a script. */
    private static final Object[][] SCENES = {
            {"all-on", R.string.house_all_on, null},
            {"all-off", R.string.house_all_off, null},
            {"all_auto", R.string.house_all_auto, "script.all_auto"},
            {"movie", R.string.house_movie, "script.movie"},
            {"cozy", R.string.house_cozy, "script.cozy"},
            {"goodnight", R.string.house_goodnight, "script.goodnight"},
            {"night_light", R.string.house_night_light, "script.night_light"},
    };

    /** Name, Kelvin (0 for a colour), colour. */
    private static final Object[][] SWATCHES = {
            {R.string.house_warm, 2702, 0xFFFFC58A}, {R.string.house_cool, 5500, 0xFFF3F6FF},
            {R.string.house_red, 0, 0xFFFF0000}, {R.string.house_orange, 0, 0xFFFF8000}, {R.string.house_yellow, 0, 0xFFFFDD00},
            {R.string.house_green, 0, 0xFF00FF00}, {R.string.house_cyan, 0, 0xFF00EAFF}, {R.string.house_blue, 0, 0xFF002AFF},
            {R.string.house_purple, 0, 0xFF9500FF}, {R.string.house_pink, 0, 0xFFFF40B0},
    };

    private static int generation;
    private static int sending;
    private static long touchedAt;
    private static boolean showing;
    private static Runnable poll;
    private static final Set<String> WAITING = new HashSet<>();
    private static final List<Bulb> BULBS = new ArrayList<>();
    private static Ui ui;

    /** The page's views, built once and then only updated, so the focus never has to be found again. */
    private static final class Ui {
        Activity activity;
        HouseView house;
        LinearLayout panel, swatchRow, sceneRow;
        TextView title, state, power, auto, colorName;
        LevelBar level;
        final List<Swatch> swatches = new ArrayList<>();
        final List<View> scenes = new ArrayList<>();
        boolean loading;
    }

    private LightsPage() {}

    private static ExecutorService daemon(String name) {
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        });
    }

    static void bind(Activity activity) {
        EditText url = activity.findViewById(R.id.houseUrl);
        EditText token = activity.findViewById(R.id.houseToken);
        TextView save = activity.findViewById(R.id.houseSave);
        if (url != null) {
            String saved = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE).getString(HA_URL, "");
            URI parsed = HaUrl.parse(saved);
            url.setText(parsed != null ? parsed.toString() : activity.getString(R.string.house_url_hint));
            url.setShowSoftInputOnFocus(false);
            url.setOnKeyListener((view, keyCode, event) -> fieldKey(url, keyCode, event, null, R.id.houseToken));
        }
        if (token != null) {
            token.setShowSoftInputOnFocus(false);
            token.setOnEditorActionListener((view, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    hideIme(token);
                    save(activity);
                    return true;
                }
                return false;
            });
            token.setOnKeyListener((view, keyCode, event) ->
                    fieldKey(token, keyCode, event, () -> save(activity), R.id.houseSave));
        }
        if (save != null) {
            paintChip(save, false, true);
            save.setOnFocusChangeListener((view, focused) -> paintChip(save, focused, true));
            save.setOnClickListener(v -> save(activity));
        }
        showSetup(activity, !ready(activity));
        build(activity);
    }

    static void onShow(Activity activity) {
        showing = true;
        loadPictures(activity);
        if (ready(activity) && !refusedNotice(activity)) showSetup(activity, false);
        if (ready(activity)) refresh(activity);
        startPolling(activity);
    }

    /** Another page is up: stop asking Home Assistant, and let the pictures go. */
    static void onHide() {
        showing = false;
        if (poll != null) MAIN.removeCallbacks(poll);
        poll = null;
        if (ui != null && ui.house != null) ui.house.setScene(null);
    }

    /** Back leaves the controls for the house, or closes a token form that is still up over working lights. */
    static boolean consumeBack(Activity activity) {
        if (ui != null && ui.panel != null && ui.panel.hasFocus()) {
            ui.house.requestFocus();
            return true;
        }
        EditText token = activity.findViewById(R.id.houseToken);
        if (token != null && token.isShown() && ready(activity) && !refusedNotice(activity)) {
            showSetup(activity, false);
            View first = focusTarget(activity);
            if (first != null) first.requestFocus();
            return true;
        }
        return false;
    }

    static View focusTarget(Activity activity) {
        EditText url = activity.findViewById(R.id.houseUrl);
        if (url != null && url.isShown()) return url;
        return ui != null && ui.activity == activity && ui.house != null ? ui.house : url;
    }

    private static void loadPictures(Activity activity) {
        Ui mine = ui;
        if (mine == null || mine.activity != activity || mine.loading) return;
        mine.loading = true;
        PICTURES.execute(() -> {
            HouseScene scene = null;
            try {
                scene = HouseScene.load(activity.getApplicationContext());
            } catch (Exception | OutOfMemoryError ignored) {
            }
            HouseScene got = scene;
            activity.runOnUiThread(() -> {
                mine.loading = false;
                if (activity.isDestroyed() || ui != mine || !showing) return;
                mine.house.setScene(got);
                paint();
            });
        });
    }

    private static void startPolling(Activity activity) {
        if (poll != null) MAIN.removeCallbacks(poll);
        poll = new Runnable() {
            @Override
            public void run() {
                if (!showing || activity.isDestroyed() || poll != this) return;
                if (activity.hasWindowFocus() && ready(activity)) refresh(activity);
                MAIN.postDelayed(this, POLL_MS);
            }
        };
        MAIN.postDelayed(poll, POLL_MS);
    }

    // ---- Home Assistant

    /** Reads every light. A press made while it reads wins: the answer is then too old and is dropped. */
    private static void refresh(Activity activity) {
        URI base = origin(activity);
        String token = secret(activity);
        if (base == null || token.isEmpty()) {
            showSetup(activity, true);
            return;
        }
        if (sending > 0 || !WAITING.isEmpty() || SystemClock.uptimeMillis() - touchedAt < SETTLE_MS - 50) return;
        int gen = ++generation;
        EXEC.execute(() -> {
            String error = null;
            List<Bulb> bulbs = new ArrayList<>();
            Map<String, Boolean> autos = new HashMap<>();
            try {
                loadLists(base, token, bulbs, autos);
            } catch (IllegalStateException refused) {
                error = "refused".equals(refused.getMessage()) ? "refused" : "failed";
            } catch (Exception e) {
                error = "failed";
            }
            String why = error;
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed() || gen != generation) return;
                if (why != null) {
                    failed(activity, why);
                    return;
                }
                showNotice(activity, "");
                boolean form = formOpen(activity);
                showSetup(activity, false);
                for (Bulb bulb : bulbs) {
                    Bulb before = bulb(bulb.id);
                    bulb.last = bulb.on ? bulb.pct : before == null ? 0 : before.last;
                }
                BULBS.clear();
                BULBS.addAll(bulbs);
                paint();
                if (form && showing) ui.house.requestFocus();
            });
        });
    }

    private static boolean formOpen(Activity activity) {
        View focus = activity.getCurrentFocus();
        int id = focus == null ? View.NO_ID : focus.getId();
        return id == R.id.houseUrl || id == R.id.houseToken || id == R.id.houseSave;
    }

    private static void failed(Activity activity, String why) {
        boolean refused = "refused".equals(why);
        showNotice(activity, refused ? R.string.house_refused : R.string.house_failed);
        if (refused) showSetup(activity, true);
    }

    /** Marks a press, so an older answer from Home Assistant cannot paint over it. */
    private static void touched() {
        generation++;
        touchedAt = SystemClock.uptimeMillis();
    }

    private static void send(Activity activity, Step... steps) {
        URI base = origin(activity);
        String token = secret(activity);
        if (base == null || token.isEmpty()) return;
        touched();
        sending++;
        EXEC.execute(() -> {
            String error = null;
            try {
                for (Step step : steps) {
                    if (!DOMAIN.matcher(step.domain).matches() || !SERVICE.matcher(step.service).matches()) {
                        throw new IllegalStateException("failed");
                    }
                    request(base, token, "POST", "/api/services/" + step.domain + "/" + step.service, step.body);
                }
            } catch (IllegalStateException refused) {
                error = "refused".equals(refused.getMessage()) ? "refused" : "failed";
            } catch (Exception e) {
                error = "failed";
            }
            String why = error;
            activity.runOnUiThread(() -> {
                sending--;
                if (activity.isDestroyed()) return;
                touched();
                if (why != null) failed(activity, why);
                else showNotice(activity, "");
                MAIN.postDelayed(() -> settle(activity), SETTLE_MS);
                MAIN.postDelayed(() -> settle(activity), SETTLE_AGAIN_MS);
            });
        });
    }

    private static void settle(Activity activity) {
        if (showing && !activity.isDestroyed()) refresh(activity);
    }

    private static void save(Activity activity) {
        EditText url = activity.findViewById(R.id.houseUrl);
        EditText token = activity.findViewById(R.id.houseToken);
        if (url == null || token == null) return;
        hideIme(token);
        URI uri = HaUrl.parse(url.getText().toString());
        if (uri == null) {
            showNotice(activity, R.string.house_url_rejected);
            return;
        }
        String typed = token.getText().toString().trim();
        if (typed.regionMatches(true, 0, "Bearer ", 0, 7)) typed = typed.substring(7).trim();
        String stored = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE).getString(HA_TOKEN, "");
        String next = typed.isEmpty() ? stored : typed;
        if (next == null || !TOKEN.matcher(next).matches()) {
            showNotice(activity, typed.isEmpty() ? R.string.house_token_hint : R.string.house_refused);
            return;
        }
        activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE).edit()
                .putString(HA_URL, uri.toString())
                .putString(HA_TOKEN, next)
                .apply();
        token.setText("");
        showNotice(activity, R.string.house_url_saved);
        showSetup(activity, false);
        refresh(activity);
    }

    private static boolean refusedNotice(Activity activity) {
        TextView notice = activity.findViewById(R.id.houseNotice);
        return notice != null && activity.getString(R.string.house_refused).contentEquals(notice.getText());
    }

    private static void showSetup(Activity activity, boolean open) {
        int form = open ? View.VISIBLE : View.GONE;
        setVis(activity, R.id.houseBody, form);
        setVis(activity, R.id.houseUrl, form);
        setVis(activity, R.id.houseToken, form);
        setVis(activity, R.id.houseSave, form);
        if (!open) {
            EditText token = activity.findViewById(R.id.houseToken);
            if (token != null) {
                token.setText("");
                hideIme(token);
            }
        }
        // A saved token is not asked for again. The form comes back only when
        // the token is missing or Home Assistant refuses it.
        setVis(activity, R.id.houseStage, open ? View.GONE : View.VISIBLE);
    }

    private static void readStates(String body, List<Bulb> bulbs, Map<String, Boolean> autos) throws Exception {
        JSONArray rows = new JSONArray(body == null ? "[]" : body);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String id = row.optString("entity_id", "");
            if (BOOLEAN.matcher(id).matches()) {
                autos.put(id, "on".equals(row.optString("state", "")));
                continue;
            }
            if (!ENTITY.matcher(id).matches()) continue;
            JSONObject attr = row.optJSONObject("attributes");
            if (attr != null && attr.optJSONArray("entity_id") != null) continue;
            String name = attr == null ? "" : attr.optString("friendly_name", "").trim();
            if (name.isEmpty()) name = id.substring(id.indexOf('.') + 1).replace('_', ' ');
            if (name.length() > 32) name = name.substring(0, 32);
            if (bulbs.size() >= 24) continue;
            Bulb bulb = new Bulb(id, name);
            String state = row.optString("state", "");
            bulb.unavailable = "unavailable".equals(state);
            bulb.on = "on".equals(state);
            int bright = attr == null ? 0 : attr.optInt("brightness", 0);
            bulb.pct = bulb.on ? Math.max(1, Math.min(100, (bright * 100 + 127) / 255)) : 0;
            if (bulb.on && bright <= 0) bulb.pct = 100;
            JSONArray modes = attr == null ? null : attr.optJSONArray("supported_color_modes");
            bulb.kelvin = hasMode(modes, "color_temp");
            bulb.rgb = hasMode(modes, "rgb") || hasMode(modes, "hs") || hasMode(modes, "xy")
                    || hasMode(modes, "rgbw") || hasMode(modes, "rgbww");
            bulb.glow = glowOf(attr, bulb.on);
            bulb.kelvins = attr == null ? 0 : attr.optInt("color_temp_kelvin", 0);
            String mode = attr == null ? "" : attr.optString("color_mode", "");
            if ("hs".equals(mode) || "xy".equals(mode) || "rgb".equals(mode)
                    || "rgbw".equals(mode) || "rgbww".equals(mode)) {
                bulb.tinted = true;
            }
            bulbs.add(bulb);
        }
    }

    private static void loadLists(URI base, String token, List<Bulb> bulbs, Map<String, Boolean> autos) throws Exception {
        readStates(request(base, token, "GET", "/api/states", null), bulbs, autos);
        try {
            JSONObject payload = new JSONObject();
            payload.put("template", AREA_TEMPLATE);
            applyAreas(bulbs, request(base, token, "POST", "/api/template", payload.toString()));
        } catch (Exception ignored) {
        }
        for (Bulb bulb : bulbs) attachAuto(bulb, autos);
        bulbs.sort((a, b) -> Integer.compare(
                HouseRooms.rank(a.area, a.name, a.id),
                HouseRooms.rank(b.area, b.name, b.id)));
        placeInRooms(bulbs);
    }

    private static void attachAuto(Bulb bulb, Map<String, Boolean> autos) {
        String autoId = HouseRooms.autoEntity(bulb.area, bulb.name, bulb.id);
        if (autoId.isEmpty() || autos == null || !autos.containsKey(autoId)) {
            bulb.autoId = "";
            bulb.auto = false;
            return;
        }
        bulb.autoId = autoId;
        bulb.auto = Boolean.TRUE.equals(autos.get(autoId));
    }

    private static void applyAreas(List<Bulb> bulbs, String body) {
        if (body == null || body.isEmpty()) return;
        Map<String, String> areas = new HashMap<>();
        for (String line : body.split("\n")) {
            int bar = line.indexOf('|');
            if (bar <= 0) continue;
            String id = line.substring(0, bar).trim();
            if (!id.startsWith("light.")) continue;
            areas.put(id, line.substring(bar + 1).trim());
        }
        for (Bulb bulb : bulbs) {
            String area = areas.get(bulb.id);
            if (area != null && !area.isEmpty()) bulb.area = area;
        }
    }

    /** Gives each room in the picture its light. A second light in a room, or one in no room, goes in the side list. */
    private static void placeInRooms(List<Bulb> bulbs) {
        Set<String> taken = new HashSet<>();
        for (Bulb bulb : bulbs) {
            if (!bulb.room.isEmpty()) continue;
            String room = HouseRooms.roomKey(bulb.area, bulb.name, bulb.id);
            if (!room.isEmpty() && taken.add(room)) bulb.room = room;
        }
        for (Bulb bulb : bulbs) if (bulb.room.isEmpty()) bulb.room = bulb.id;
    }

    // ---- what the presses do

    private static void toggle(Activity activity, Bulb bulb) {
        if (bulb == null || !ENTITY.matcher(bulb.id).matches()) return;
        dropLevel(bulb);
        bulb.on = !bulb.on;
        if (bulb.on) bulb.pct = bulb.last > 0 ? bulb.last : 80;
        else {
            bulb.last = bulb.pct;
            bulb.pct = 0;
            bulb.auto = false;
        }
        bulb.unavailable = false;
        paint();
        try {
            send(activity, new Step("light", bulb.on ? "turn_on" : "turn_off", new JSONObject().put("entity_id", bulb.id).toString()));
        } catch (Exception ignored) {
        }
    }

    private static void stepLevel(Activity activity, Bulb bulb, boolean up, boolean held) {
        if (bulb == null || !ENTITY.matcher(bulb.id).matches()) return;
        int next = HouseRooms.nextLevel(bulb.on, bulb.pct, up, held);
        if (next == 0 || (bulb.on && next == bulb.pct)) return;
        bulb.on = true;
        bulb.pct = next;
        bulb.last = next;
        bulb.auto = false;
        bulb.unavailable = false;
        touched();
        paint();
        WAITING.add(bulb.id);
        String id = bulb.id;
        MAIN.removeCallbacksAndMessages(id);
        MAIN.postAtTime(() -> {
            if (!WAITING.remove(id)) return;
            Bulb now = bulb(id);
            if (now == null || !now.on) return;
            try {
                send(activity, new Step("light", "turn_on", new JSONObject().put("entity_id", id).put("brightness_pct", now.pct).toString()));
            } catch (Exception ignored) {
            }
        }, id, SystemClock.uptimeMillis() + LEVEL_WAIT_MS);
    }

    /** A level still waiting to go out is overtaken by the press that follows it. */
    private static void dropLevel(Bulb bulb) {
        if (WAITING.remove(bulb.id)) MAIN.removeCallbacksAndMessages(bulb.id);
    }

    private static void applyColor(Activity activity, Bulb bulb, int kelvin, int rgb) {
        if (bulb == null || !ENTITY.matcher(bulb.id).matches()) return;
        dropLevel(bulb);
        int pct = bulb.on && bulb.pct > 0 ? bulb.pct : bulb.last > 0 ? bulb.last : 80;
        bulb.on = true;
        bulb.pct = pct;
        bulb.last = pct;
        bulb.auto = false;
        bulb.unavailable = false;
        bulb.tinted = kelvin == 0;
        bulb.kelvins = kelvin;
        bulb.glow = kelvin == 0 ? rgb : kelvinRgb(kelvin);
        paint();
        try {
            JSONObject body = new JSONObject().put("entity_id", bulb.id).put("brightness_pct", pct);
            if (kelvin == 0) body.put("rgb_color", new JSONArray().put(Color.red(rgb)).put(Color.green(rgb)).put(Color.blue(rgb)));
            else body.put("color_temp_kelvin", kelvin);
            send(activity, new Step("light", "turn_on", body.toString()));
        } catch (Exception ignored) {
        }
    }

    private static void runAuto(Activity activity, Bulb bulb) {
        if (bulb == null || !BOOLEAN.matcher(bulb.autoId).matches() || !ENTITY.matcher(bulb.id).matches()) return;
        dropLevel(bulb);
        bulb.auto = true;
        bulb.on = true;
        if (bulb.pct <= 0) bulb.pct = bulb.last > 0 ? bulb.last : 80;
        bulb.unavailable = false;
        paint();
        try {
            // The sun script skips a light whose Auto switch is off, and only_on
            // would leave an off light off. Turn Auto on first, then apply with
            // only_on false so this light comes on at the current sun level.
            JSONObject enable = new JSONObject().put("entity_id", bulb.autoId);
            JSONObject apply = new JSONObject().put("only_on", false).put("include_bedroom_office", true).put("only_lights", bulb.id);
            send(activity, new Step("input_boolean", "turn_on", enable.toString()),
                    new Step("script", "apply_interior_lighting", apply.toString()));
        } catch (Exception ignored) {
        }
    }

    private static void runScene(Activity activity, String key, String script) {
        try {
            if (script != null) {
                // turn_on answers at once; calling the script itself would wait for its last step.
                send(activity, new Step("script", "turn_on", new JSONObject().put("entity_id", script).toString()));
                return;
            }
            boolean on = "all-on".equals(key);
            JSONArray ids = new JSONArray();
            for (Bulb bulb : BULBS) {
                if (!HouseRooms.main(bulb.area, bulb.name, bulb.id) || !ENTITY.matcher(bulb.id).matches()) continue;
                dropLevel(bulb);
                ids.put(bulb.id);
                if (on && !bulb.on) bulb.pct = bulb.last > 0 ? bulb.last : 80;
                if (!on) {
                    if (bulb.on) bulb.last = bulb.pct;
                    bulb.pct = 0;
                    bulb.auto = false;
                }
                bulb.on = on;
                bulb.unavailable = false;
            }
            if (ids.length() == 0) return;
            paint();
            send(activity, new Step("light", on ? "turn_on" : "turn_off", new JSONObject().put("entity_id", ids).toString()));
        } catch (Exception ignored) {
        }
    }

    // ---- the page

    private static void build(Activity activity) {
        FrameLayout stage = activity.findViewById(R.id.houseStage);
        if (stage == null) return;
        stage.removeAllViews();
        Ui next = new Ui();
        next.activity = activity;
        ui = next;
        float d = activity.getResources().getDisplayMetrics().density;
        Typeface face = activity.getResources().getFont(R.font.outfit_regular);
        Typeface medium = activity.getResources().getFont(R.font.outfit_medium);

        next.house = new HouseView(activity);
        next.house.setListener(new HouseView.Listener() {
            @Override public void onPick(String key) { paintPanel(); }
            @Override public void onOpen(String key) { openControls(); }
            @Override public void onToggle(String key) { toggle(activity, inRoom(key)); }
            @Override public void onLeave(int way) { leaveHouse(activity, way); }
        });
        FrameLayout.LayoutParams houseLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        houseLp.bottomMargin = Math.round(50 * d);
        stage.addView(next.house, houseLp);

        next.panel = new LinearLayout(activity);
        next.panel.setOrientation(LinearLayout.VERTICAL);
        next.panel.setClipChildren(false);
        next.panel.setClipToPadding(false);
        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(Math.round(404 * d), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        panelLp.bottomMargin = Math.round(62 * d);
        stage.addView(next.panel, panelLp);

        LinearLayout heading = row(activity);
        heading.setGravity(Gravity.BOTTOM);
        next.title = words(activity, medium, 24, 0xFFFFFFFF);
        next.state = words(activity, face, 14, 0xCCFFFFFF);
        heading.addView(next.title);
        LinearLayout.LayoutParams stateLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stateLp.setMarginStart(Math.round(12 * d));
        stateLp.bottomMargin = Math.round(3 * d);
        heading.addView(next.state, stateLp);
        next.panel.addView(heading);

        next.level = new LevelBar(activity, d, medium);
        control(next.level, activity);
        next.level.setOnClickListener(v -> toggle(activity, inRoom(next.house.picked())));
        LinearLayout.LayoutParams levelLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(42 * d));
        levelLp.topMargin = Math.round(6 * d);
        next.panel.addView(next.level, levelLp);

        next.swatchRow = row(activity);
        LinearLayout.LayoutParams swatchesLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(40 * d));
        swatchesLp.topMargin = Math.round(4 * d);
        next.panel.addView(next.swatchRow, swatchesLp);
        for (Object[] spec : SWATCHES) {
            int kelvin = (Integer) spec[1], rgb = (Integer) spec[2];
            Swatch swatch = new Swatch(activity, d, kelvin, rgb);
            swatch.setContentDescription(activity.getString((Integer) spec[0]));
            control(swatch, activity);
            swatch.setOnClickListener(v -> applyColor(activity, inRoom(next.house.picked()), kelvin, rgb));
            next.swatchRow.addView(swatch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            next.swatches.add(swatch);
        }

        LinearLayout actions = row(activity);
        next.power = chip(activity, face, d, "", 112);
        next.power.setOnClickListener(v -> toggle(activity, inRoom(next.house.picked())));
        next.auto = chip(activity, face, d, activity.getString(R.string.house_auto), 92);
        next.auto.setOnClickListener(v -> runAuto(activity, inRoom(next.house.picked())));
        control(next.power, activity);
        control(next.auto, activity);
        actions.addView(next.power);
        actions.addView(next.auto);
        next.colorName = words(activity, face, 14, 0xCCFFFFFF);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nameLp.setMarginStart(Math.round(10 * d));
        actions.addView(next.colorName, nameLp);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = Math.round(4 * d);
        next.panel.addView(actions, actionsLp);

        next.sceneRow = row(activity);
        stage.addView(next.sceneRow, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(46 * d), Gravity.BOTTOM));
        for (Object[] spec : SCENES) {
            String key = (String) spec[0], script = (String) spec[2];
            TextView chip = chip(activity, face, d, activity.getString((Integer) spec[1]), 0);
            chip.setOnClickListener(v -> runScene(activity, key, script));
            FocusRows.listen(chip, (v, code, event) -> sceneKey(chip, code, event));
            next.sceneRow.addView(chip);
            next.scenes.add(chip);
        }
        TextView hint = words(activity, face, 13, 0x99FFFFFF);
        hint.setText(R.string.house_hint);
        hint.setGravity(Gravity.END);
        next.sceneRow.addView(hint, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        paint();
    }

    private static LinearLayout row(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        return row;
    }

    private static TextView words(Context context, Typeface face, int size, int color) {
        TextView view = new TextView(context);
        view.setTypeface(face);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setSingleLine(true);
        view.setIncludeFontPadding(false);
        view.setFocusable(false);
        return view;
    }

    private static TextView chip(Context context, Typeface face, float d, String label, int minDp) {
        TextView chip = words(context, face, 15, 0xFFFFFFFF);
        chip.setText(label);
        chip.setGravity(Gravity.CENTER);
        chip.setClickable(true);
        int pad = Math.round(15 * d);
        chip.setPadding(pad, 0, pad, 0);
        chip.setMinWidth(Math.round(minDp * d));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(44 * d));
        lp.setMarginEnd(Math.round(4 * d));
        chip.setLayoutParams(lp);
        paintChip(chip, false, true);
        chip.setOnFocusChangeListener((view, focused) -> paintChip(chip, focused, true));
        return chip;
    }

    /** One of the picked room's controls: the arrows go through {@link #controlKey}. */
    private static void control(View view, Activity activity) {
        view.setId(View.generateViewId());
        view.setClickable(true);
        view.setDefaultFocusHighlightEnabled(false);
        FocusRows.listen(view, (v, code, event) -> controlKey(activity, view, code, event));
        view.setOnFocusChangeListener((v, focused) -> {
            if (v instanceof TextView) paintControl((TextView) v);
            else v.invalidate();
            if (ui == null) return;
            ui.colorName.setText(focused && v instanceof Swatch ? v.getContentDescription() : "");
            ui.house.setControlsOpen(focused || ui.panel.hasFocus());
        });
    }

    private static void openControls() {
        Bulb bulb = ui == null ? null : inRoom(ui.house.picked());
        if (bulb != null) ui.level.requestFocus();
    }

    /** Down from the back rooms and Left from the front ones is where the controls are drawn. */
    private static void leaveHouse(Activity activity, int way) {
        if (ui == null) return;
        if (way == HouseScene.UP) {
            View tab = activity.findViewById(R.id.tabHouse);
            if (tab != null) tab.requestFocus();
            return;
        }
        boolean back = ui.house.pickedIsAtTheBack();
        if (way == HouseScene.DOWN && !back) ui.scenes.get(0).requestFocus();
        else if (way == HouseScene.DOWN || (way == HouseScene.LEFT && !back)) openControls();
    }

    private static List<List<View>> controlRows() {
        List<List<View>> rows = new ArrayList<>();
        List<View> level = new ArrayList<>(), colors = new ArrayList<>(), actions = new ArrayList<>();
        level.add(ui.level);
        for (Swatch swatch : ui.swatches) if (swatch.getVisibility() == View.VISIBLE) colors.add(swatch);
        actions.add(ui.power);
        if (ui.auto.getVisibility() == View.VISIBLE) actions.add(ui.auto);
        rows.add(level);
        if (!colors.isEmpty()) rows.add(colors);
        rows.add(actions);
        return rows;
    }

    private static boolean controlKey(Activity activity, View view, int code, KeyEvent event) {
        boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT, right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean up = code == KeyEvent.KEYCODE_DPAD_UP, down = code == KeyEvent.KEYCODE_DPAD_DOWN;
        if (!left && !right && !up && !down) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN || ui == null) return true;
        if (view == ui.level && (left || right)) {
            stepLevel(activity, inRoom(ui.house.picked()), right, event.getRepeatCount() > 0);
            return true;
        }
        List<List<View>> rows = controlRows();
        for (int r = 0; r < rows.size(); r++) {
            int at = rows.get(r).indexOf(view);
            if (at < 0) continue;
            if (left && at > 0) rows.get(r).get(at - 1).requestFocus();
            if (right && at + 1 < rows.get(r).size()) rows.get(r).get(at + 1).requestFocus();
            if (up) (r > 0 ? landing(rows.get(r - 1)) : ui.house).requestFocus();
            if (down) (r + 1 < rows.size() ? landing(rows.get(r + 1)) : ui.scenes.get(0)).requestFocus();
        }
        return true;
    }

    /** Coming to the colours lands on the one the light is showing. */
    private static View landing(List<View> row) {
        for (View view : row) if (view instanceof Swatch && ((Swatch) view).current) return view;
        return row.get(0);
    }

    private static boolean sceneKey(View chip, int code, KeyEvent event) {
        boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT, right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (!left && !right && code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN || ui == null) return true;
        int at = ui.scenes.indexOf(chip);
        if (left && at > 0) ui.scenes.get(at - 1).requestFocus();
        if (right && at + 1 < ui.scenes.size()) ui.scenes.get(at + 1).requestFocus();
        if (code == KeyEvent.KEYCODE_DPAD_UP) ui.house.requestFocus();
        return true;
    }

    /** Puts what BULBS says on the house and in the panel. */
    private static void paint() {
        if (ui == null) return;
        List<String[]> extras = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Bulb bulb : BULBS) {
            seen.add(bulb.room);
            if (bulb.room.equals(bulb.id)) extras.add(new String[]{bulb.id, bulb.name});
            HouseView.Lamp lamp = ui.house.lamp(bulb.room);
            lamp.known = true;
            lamp.on = bulb.on;
            lamp.gone = bulb.unavailable;
            lamp.auto = bulb.auto;
            lamp.pct = bulb.pct;
            lamp.color = seenAs(bulb);
            lamp.words = shortState(ui.activity, bulb);
        }
        for (String key : HouseRooms.KEYS) {
            if (seen.contains(key)) continue;
            HouseView.Lamp lamp = ui.house.lamp(key);
            lamp.on = false;
            lamp.known = false;
            lamp.words = BULBS.isEmpty() ? "" : ui.activity.getString(R.string.house_no_light);
        }
        ui.house.setExtras(extras);
        ui.house.changed();
        paintPanel();
    }

    private static void paintPanel() {
        if (ui == null || ui.auto == null || ui.colorName == null) return;
        Bulb bulb = inRoom(ui.house.picked());
        ui.panel.setVisibility(bulb == null ? View.INVISIBLE : View.VISIBLE);
        if (bulb == null) return;
        String name = ui.house.nameOf(ui.house.picked());
        ui.title.setText(name.isEmpty() ? bulb.name : name);
        ui.state.setText(stateOf(ui.activity, bulb));
        ui.level.set(seenAs(bulb), bulb.on ? bulb.pct : 0, bulb.on ? bulb.pct + "%" : ui.activity.getString(R.string.house_off));
        ui.level.setContentDescription(ui.activity.getString(R.string.house_brightness) + ", " + (bulb.on ? bulb.pct + "%" : ui.activity.getString(R.string.house_off)));
        boolean lost = false;
        for (Swatch swatch : ui.swatches) {
            boolean can = swatch.kelvin > 0 ? bulb.kelvin : bulb.rgb;
            lost |= !can && swatch.isFocused();
            swatch.setVisibility(can ? View.VISIBLE : View.GONE);
            swatch.current = bulb.on && !bulb.unavailable && swatch.shows(bulb);
            swatch.invalidate();
        }
        ui.swatchRow.setVisibility(bulb.kelvin || bulb.rgb ? View.VISIBLE : View.GONE);
        ui.power.setText(bulb.on ? R.string.house_turn_off : R.string.house_turn_on);
        boolean auto = !bulb.autoId.isEmpty();
        lost |= !auto && ui.auto.isFocused();
        ui.auto.setVisibility(auto ? View.VISIBLE : View.GONE);
        ui.auto.setText(bulb.auto ? R.string.house_auto_on : R.string.house_auto);
        ui.auto.setTag(bulb.auto);
        paintControl(ui.power);
        paintControl(ui.auto);
        if (lost) ui.level.requestFocus();
    }

    private static void paintControl(TextView chip) {
        Glass.paint(chip, chip.isFocused() ? Glass.FOCUSED : Boolean.TRUE.equals(chip.getTag()) ? Glass.PICKED : Glass.REST, 18);
    }

    private static void paintChip(TextView chip, boolean focused, boolean filled) {
        Glass.paint(chip, focused ? Glass.FOCUSED : Glass.REST, 18);
    }

    /** The colour to draw. A white is drawn paler than its RGB, and a pure colour keeps a little of the furniture. */
    private static int seenAs(Bulb bulb) {
        float white = bulb.tinted ? .03f : .5f;
        int c = bulb.glow;
        return Color.rgb(Math.round(Color.red(c) + (255 - Color.red(c)) * white), Math.round(Color.green(c) + (255 - Color.green(c)) * white),
                Math.round(Color.blue(c) + (255 - Color.blue(c)) * white));
    }

    private static String shortState(Activity activity, Bulb bulb) {
        if (bulb.unavailable) return activity.getString(R.string.house_unavailable);
        String level = bulb.on ? bulb.pct + "%" : activity.getString(R.string.house_off);
        return bulb.auto ? level + " \u00b7 " + activity.getString(R.string.house_auto) : level;
    }

    private static String stateOf(Activity activity, Bulb bulb) {
        if (bulb.unavailable) return activity.getString(R.string.house_unavailable);
        String state = activity.getString(bulb.on ? R.string.house_on : R.string.house_off);
        if (bulb.autoId.isEmpty()) return state;
        return state + " \u00b7 " + activity.getString(bulb.auto ? R.string.house_follows_sun : R.string.house_by_hand);
    }

    private static Bulb inRoom(String key) {
        for (Bulb bulb : BULBS) if (bulb.room.equals(key)) return bulb;
        return null;
    }

    private static Bulb bulb(String id) {
        for (Bulb bulb : BULBS) if (bulb.id.equals(id)) return bulb;
        return null;
    }

    private static int glowOf(JSONObject attr, boolean on) {
        if (!on || attr == null) return kelvinRgb(2700);
        JSONArray rgb = attr.optJSONArray("rgb_color");
        if (rgb != null && rgb.length() >= 3) {
            return 0xFF000000 | ((rgb.optInt(0) & 0xFF) << 16) | ((rgb.optInt(1) & 0xFF) << 8) | (rgb.optInt(2) & 0xFF);
        }
        int kelvin = attr.optInt("color_temp_kelvin", 0);
        if (kelvin <= 0) kelvin = 2700;
        return kelvinRgb(kelvin);
    }

    /** Approximate glow for a warm or cool white. */
    private static int kelvinRgb(int kelvin) {
        int temp = Math.max(1000, Math.min(40000, kelvin)) / 100;
        double red = temp <= 66 ? 255 : 329.698727446 * Math.pow(temp - 60, -0.1332047592);
        double green = temp <= 66
                ? 99.4708025861 * Math.log(temp) - 161.1195681661
                : 288.1221695283 * Math.pow(temp - 60, -0.0755148492);
        double blue = temp >= 66 ? 255 : temp <= 19 ? 0 : 138.5177312231 * Math.log(temp - 10) - 305.0447927307;
        return 0xFF000000 | (clamp(red) << 16) | (clamp(green) << 8) | clamp(blue);
    }

    private static int clamp(double channel) {
        if (channel < 0) return 0;
        if (channel > 255) return 255;
        return (int) channel;
    }

    private static boolean hasMode(JSONArray modes, String mode) {
        if (modes == null) return false;
        for (int i = 0; i < modes.length(); i++) {
            if (mode.equals(modes.optString(i))) return true;
        }
        return false;
    }

    private static String request(URI base, String token, String method, String path, String body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(base.toString() + path).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(4000);
        conn.setReadTimeout(8000);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Content-Type", "application/json");
        if (body != null) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(bytes);
            }
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String text = read(in);
        conn.disconnect();
        if (code == 401 || code == 403) throw new IllegalStateException("refused");
        if (code < 200 || code >= 300) throw new IllegalStateException("failed");
        return text;
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        byte[] buf = new byte[4096];
        int total = 0;
        byte[] all = new byte[MAX_BODY];
        int n;
        while ((n = in.read(buf)) >= 0 && total < MAX_BODY) {
            int take = Math.min(n, MAX_BODY - total);
            System.arraycopy(buf, 0, all, total, take);
            total += take;
        }
        in.close();
        return new String(all, 0, total, StandardCharsets.UTF_8);
    }

    private static boolean fieldKey(EditText field, int keyCode, KeyEvent event, Runnable done, int downId) {
        if (event == null) return false;
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
            hideIme(field);
            int id = keyCode == KeyEvent.KEYCODE_DPAD_DOWN ? downId : field.getNextFocusUpId();
            View dest = ((Activity) field.getContext()).findViewById(id);
            if (dest != null) dest.requestFocus();
            return true;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            showIme(field);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            hideIme(field);
            if (done != null) done.run();
            return true;
        }
        return false;
    }

    private static void showIme(View view) {
        InputMethodManager imm = (InputMethodManager) view.getContext().getSystemService(Activity.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
    }

    private static void hideIme(View view) {
        InputMethodManager imm = (InputMethodManager) view.getContext().getSystemService(Activity.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private static void setVis(Activity activity, int id, int vis) {
        View view = activity.findViewById(id);
        if (view != null) view.setVisibility(vis);
    }

    /** An empty notice is hidden so it does not push the lights down a row. */
    private static void showNotice(Activity activity, int text) {
        TextView notice = activity.findViewById(R.id.houseNotice);
        if (notice == null) return;
        notice.setText(text);
        notice.setVisibility(View.VISIBLE);
    }

    private static void showNotice(Activity activity, CharSequence text) {
        TextView notice = activity.findViewById(R.id.houseNotice);
        if (notice == null) return;
        boolean show = text != null && text.length() > 0;
        notice.setText(show ? text : "");
        notice.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private static boolean ready(Activity activity) {
        return origin(activity) != null && !secret(activity).isEmpty();
    }

    private static URI origin(Activity activity) {
        String saved = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE).getString(HA_URL, "");
        return HaUrl.parse(saved);
    }

    private static String secret(Activity activity) {
        String token = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE).getString(HA_TOKEN, "");
        if (token == null || !TOKEN.matcher(token).matches()) return "";
        return token;
    }

    /** Brightness: a wide bar in the light's own colour with the level written in it. Left and Right move it. */
    private static final class LevelBar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        private int color = 0xFFFFD7A8;
        private int pct;
        private String label = "";

        LevelBar(Context context, float density, Typeface face) {
            super(context);
            d = density;
            paint.setTypeface(face);
        }

        void set(int color, int pct, String label) {
            this.color = color;
            this.pct = pct;
            this.label = label;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float in = 4 * d, w = getWidth() - in, h = getHeight() - in, r = (h - in) / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x33FFFFFF);
            canvas.drawRoundRect(in, in, w, h, r, r, paint);
            float end = in + (w - in) * pct / 100f;
            if (pct > 0) {
                canvas.save();
                canvas.clipRect(in, 0, Math.max(end, in + 6 * d), getHeight());
                paint.setColor(color);
                canvas.drawRoundRect(in, in, w, h, r, r, paint);
                canvas.restore();
            }
            paint.setTextSize(17 * d);
            float x = in + 16 * d, y = getHeight() / 2f + 6 * d, wide = paint.measureText(label);
            // The number sits on the filled part when that is wide enough, dark on a pale light and white on a deep one.
            boolean on = end > x + wide + 8 * d;
            if (!on) x = Math.max(x, end + 10 * d);
            double light = .299 * Color.red(color) + .587 * Color.green(color) + .114 * Color.blue(color);
            paint.setColor(on && light > 130 ? 0xFF14121A : 0xFFFFFFFF);
            canvas.drawText(label, x, y, paint);
            if (isFocused()) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3 * d);
                paint.setColor(0xFFFFFFFF);
                canvas.drawRoundRect(in / 2, in / 2, getWidth() - in / 2, getHeight() - in / 2, r + in / 2, r + in / 2, paint);
            }
        }
    }

    /** One white or colour. OK sets the light to it; the one it shows now has a ring. */
    private static final class Swatch extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        final int kelvin, rgb;
        boolean current;

        Swatch(Context context, float density, int kelvin, int rgb) {
            super(context);
            d = density;
            this.kelvin = kelvin;
            this.rgb = rgb;
        }

        boolean shows(Bulb bulb) {
            if (kelvin > 0) return !bulb.tinted && bulb.kelvins > 0 && Math.abs(bulb.kelvins - kelvin) < 200;
            if (!bulb.tinted) return false;
            float[] a = new float[3], b = new float[3];
            Color.colorToHSV(rgb, a);
            Color.colorToHSV(bulb.glow, b);
            float far = Math.abs(a[0] - b[0]);
            return Math.min(far, 360 - far) < 8;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            boolean focused = isFocused();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(rgb);
            canvas.drawCircle(cx, cy, (focused ? 14 : 12) * d, paint);
            if (!focused && !current) return;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth((focused ? 3f : 1.5f) * d);
            paint.setColor(0xFFFFFFFF);
            canvas.drawCircle(cx, cy, (focused ? 17.5f : 15.5f) * d, paint);
        }
    }

    private static final class Step {
        final String domain;
        final String service;
        final String body;

        Step(String domain, String service, String body) {
            this.domain = domain;
            this.service = service;
            this.body = body;
        }
    }

    private static final class Bulb {
        final String id;
        final String name;
        String area = "";
        String autoId = "";
        /** The room of the picture it lights, or its own id when it has none there. */
        String room = "";
        boolean on;
        boolean auto;
        int pct;
        /** The level it had when it was last on. */
        int last;
        boolean kelvin;
        boolean rgb;
        /** Showing a colour rather than a white. */
        boolean tinted;
        int kelvins;
        int glow = kelvinRgb(2700);
        boolean unavailable;

        Bulb(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }
}
