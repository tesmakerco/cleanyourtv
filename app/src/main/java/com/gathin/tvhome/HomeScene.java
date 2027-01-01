package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.TransitionDrawable;
import android.graphics.drawable.shapes.RectShape;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextClock;
import android.widget.ImageView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Calendar;
import java.util.Locale;

/**
 * Home's scenery (home_scene): five countryside scenes behind Home, picked by the sun at config.xml's latitude
 * and longitude (after Couch TV's scenery), a big glass clock with the date and the weather, and rain or snow when it is raining or snowing.
 *
 * The weather is Open-Meteo's current temperature and weather code for that place: no account, no key, and the
 * request carries nothing but the coordinates. It is asked at most every 20 minutes, only while Home is shown.
 *
 * home_scene "plex" keeps the Plex art Home showed before (LibraryBackdrop); a scene id pins that scene.
 */
final class HomeScene {
    static final String KEY = "home_scene";
    /**
     * Weather on Home: auto follows the forecast; off follows it too, but nothing moves over the scene; a weather name
     * (sunny, partly, cloudy, sprinkle, downpour, snow, storm, windy, fog) shows that weather's picture and motion, to
     * preview it. "rain" from 4.37 is downpour.
     */
    static final String FX_KEY = "home_weather_fx";
    static final String FX_AUTO = "auto", FX_OFF = "off";
    private static final long WEATHER_OK_MS = 20 * 60_000L;
    private static final long WEATHER_RETRY_MS = 2 * 60_000L;
    private static final int MAX_BODY = 64 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** The slow drift of the scene (home_scene_motion): on unless it is "off". */
    static final String MOTION_KEY = "home_scene_motion";
    static final String MOTION_ON = "on", MOTION_OFF = "off";
    /** A new scene fades in over the old one for this long. */
    private static final int FADE_MS = 1400;
    /** Drift steps: the drift is about a pixel a second, so twelve steps a second are as smooth as sixty. */
    private static final long DRIFT_STEP_MS = 83;
    private static Runnable drift;

    private static int generation;
    private static boolean live;
    private static boolean onHome = true;
    /** The scene on screen and its pictures, kept while Home is in the background so coming back is instant. */
    private static String shown;
    private static Bitmap photo, glass, cutout;
    private static int cutoutTop;
    private static int weatherCode = -1;
    private static double windKmh;
    /** More of the weather, for the layered scene; negative or NaN while unknown. */
    private static double gustKmh = -1, cloudPct = -1, precipMm = -1, snowDepthM = -1, tempC = Double.NaN;
    /** The layered scene's light: auto follows the sun; dawn, day, dusk or night previews that light. */
    static final String TIME_KEY = "home_scene_time", TIME_AUTO = "auto";
    /** A scene written out (SceneState.parse), to try a combination on a debug build. Not saved. */
    private static String demo;
    private static String weatherText = "";
    private static long weatherAt;
    private static long weatherTriedAt;
    private static boolean weatherLoading;
    private static Runnable tick;

    private HomeScene() {}

    /** The saved choice, or config.xml's home_scene. */
    static String mode(Context context) {
        SharedPreferences choices = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        return Scenery.mode(choices.getString(KEY, context.getString(R.string.home_scene)));
    }

    /** The saved Weather on Home choice: auto, off or a weather name. */
    static String fx(Context context) {
        String v = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE).getString(FX_KEY, FX_AUTO);
        if (FX_OFF.equals(v)) return FX_OFF;
        Scenery.Weather w = named(v);
        return w == null ? FX_AUTO : w.name().toLowerCase(Locale.ROOT);
    }

    /** The saved Light on Home choice: auto, dawn, day, dusk or night. */
    static String time(Context context) {
        String v = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE).getString(TIME_KEY, TIME_AUTO);
        return new SceneState().light(v) ? v : TIME_AUTO;
    }

    /**
     * A debug build takes a scene to try from an intent, so every combination can be looked at without waiting for
     * the weather: am start -n com.gathin.tvhome/.MainActivity --es scene_demo "light=dusk,cloud=0.5,wind=0.8".
     * "off" goes back to the real sun and weather; flash=1 shows one lightning flash three seconds later.
     */
    static void demoIfAsked(Activity activity, android.content.Intent intent) {
        if (intent == null || !intent.hasExtra("scene_demo")) return;
        if ((activity.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        String text = intent.getStringExtra("scene_demo");
        demo = text == null || text.trim().isEmpty() || "off".equals(text.trim()) ? null : text;
        if (!live || !Scenery.LAYERS.equals(shown)) return;
        applyLayers(activity);
        SceneFront front = activity.findViewById(R.id.sceneFront);
        if (front != null && demo != null && demo.contains("flash=1")) front.flashSoon();
    }

    /** The layered scene for now: the weather (picked to preview, or the forecast's), then the light. */
    private static SceneState scene(Context context) {
        SceneState s = new SceneState();
        Scenery.Weather picked = named(fx(context));
        if (picked != null) s.weather(picked);
        else s.weather(weatherCode, cloudPct, precipMm, snowDepthM, tempC, windKmh, gustKmh);
        Calendar now = Calendar.getInstance();
        int[] sun = WallpaperMood.sun(LocalDate.now(), context.getString(R.string.latitude),
                context.getString(R.string.longitude), ZoneId.systemDefault());
        s.light(now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE), sun[0], sun[1]);
        s.light(time(context));
        if (demo != null) s.parse(demo);
        return s;
    }

    /** Hands the scene for now to the two layers and the clock; a change fades in over a few seconds. */
    private static void applyLayers(Activity activity) {
        SceneSky sky = activity.findViewById(R.id.sceneSky);
        SceneFront front = activity.findViewById(R.id.sceneFront);
        GlassClock clock = activity.findViewById(R.id.sceneClock);
        if (sky == null || front == null) return;
        SceneState s = scene(activity);
        front.setSky(sky);
        sky.setScene(s);
        front.setScene(s);
        // Rain and snow that do not move would hang in the air, so they need both settings.
        front.setParticles(!FX_OFF.equals(fx(activity)) && motion(activity));
        if (clock != null) clock.setTone(s.clockColor());
    }

    /** A weather name from the setting, or null. */
    static Scenery.Weather named(String v) {
        if (v == null) return null;
        if ("rain".equals(v)) return Scenery.Weather.DOWNPOUR;
        for (Scenery.Weather w : Scenery.Weather.values()) {
            if (w.name().equalsIgnoreCase(v)) return w;
        }
        return null;
    }

    /** The weather now: the one picked to preview, or the forecast's. */
    private static Scenery.Weather weatherNow(Context context) {
        Scenery.Weather picked = named(fx(context));
        return picked != null ? picked : Scenery.weather(weatherCode, windKmh);
    }

    /** What the weather layer draws now, after the setting. */
    private static Scenery.Sky sky(Context context) {
        // The layered scene draws its own weather (SceneFront).
        if (FX_OFF.equals(fx(context)) || Scenery.LAYERS.equals(shown)) return Scenery.Sky.CLEAR;
        return Scenery.sky(weatherNow(context), Scenery.NIGHT.equals(shown));
    }

    static boolean motion(Context context) {
        String fallback = context.getResources().getBoolean(R.bool.home_scene_motion) ? MOTION_ON : MOTION_OFF;
        String v = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE)
                .getString(MOTION_KEY, fallback);
        return !MOTION_OFF.equals(v);
    }

    static boolean enabled(Context context) {
        return !Scenery.PLEX.equals(mode(context));
    }

    /** Home came forward. False when home_scene is plex, so the caller starts the Plex art instead. */
    static boolean start(Activity activity) {
        stop();
        if (!enabled(activity)) {
            hideAll(activity);
            return false;
        }
        live = true;
        int gen = ++generation;
        tick = () -> {
            if (gen != generation || activity.isDestroyed()) return;
            GlassClock clock = activity.findViewById(R.id.sceneClock);
            if (clock != null) clock.tick();
            choose(activity, gen);
            if (SystemClock.elapsedRealtime() - weatherAt > WEATHER_OK_MS) askWeather(activity, gen);
            MAIN.postDelayed(tick, untilNextMinute());
        };
        if (shown != null && (photo != null || Scenery.LAYERS.equals(shown))) show(activity, shown);
        choose(activity, gen);
        askWeather(activity, gen);
        MAIN.postDelayed(tick, untilNextMinute());
        return true;
    }

    static void stop() {
        generation++;
        live = false;
        if (tick != null) MAIN.removeCallbacks(tick);
        tick = null;
        stopDrift();
    }

    /** Low memory with Home in the background: the pictures load again next time. */
    static void release() {
        if (live) return;
        shown = null;
        photo = glass = cutout = null;
    }

    /** Home, Discover or Lights: the clock, the cut-out and the weather belong to Home only. */
    static void onPage(Activity activity, boolean home) {
        onHome = home;
        boolean scenery = live && shown != null;
        boolean moving = scenery && motion(activity);
        boolean layered = scenery && Scenery.LAYERS.equals(shown);
        // The layered scene moves by itself (clouds, wheat, weather) and has no drift.
        if (layered) stopDrift();
        else if (moving && home) startDrift(activity);
        else if (scenery && !moving) resetDrift(activity);
        else stopDrift();
        SceneSky skyLayer = activity.findViewById(R.id.sceneSky);
        SceneFront frontLayer = activity.findViewById(R.id.sceneFront);
        if (skyLayer != null) skyLayer.setActive(layered && home && moving);
        if (frontLayer != null) frontLayer.setActive(layered && home && moving);
        View clock = activity.findViewById(R.id.sceneClock);
        WeatherFx fx = activity.findViewById(R.id.weatherFx);
        if (clock != null) clock.setVisibility(scenery && home ? View.VISIBLE : View.GONE);
        if (fx != null) {
            fx.setVisibility(scenery && home && fx.sky() != Scenery.Sky.CLEAR ? View.VISIBLE : View.GONE);
            fx.setActive(scenery && home);
        }
        View small = activity.findViewById(R.id.leftBlock);
        if (small != null && small.getVisibility() != View.INVISIBLE) {
            small.setVisibility(scenery ? View.GONE : View.VISIBLE);
            float d = activity.getResources().getDisplayMetrics().density;
            // The pills hang from the small clock's bottom; without it they sit at the top of the bar instead.
            View pills = activity.findViewById(R.id.topButtons);
            if (pills != null && pills.getLayoutParams() instanceof android.widget.RelativeLayout.LayoutParams) {
                android.widget.RelativeLayout.LayoutParams lp =
                        (android.widget.RelativeLayout.LayoutParams) pills.getLayoutParams();
                if (scenery) {
                    lp.removeRule(android.widget.RelativeLayout.ALIGN_BOTTOM);
                    lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP);
                    lp.bottomMargin = 0;
                } else {
                    lp.removeRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP);
                    lp.addRule(android.widget.RelativeLayout.ALIGN_BOTTOM, R.id.leftBlock);
                    lp.bottomMargin = Math.round(6 * d);
                }
                pills.setLayoutParams(lp);
            }
            // And the tabs come up beside them: one row, the same on every page.
            View tabs = activity.findViewById(R.id.tabRow);
            if (tabs != null && tabs.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) tabs.getLayoutParams();
                int top = Math.round((scenery ? -PILL_DP : 2) * d);
                if (lp.topMargin != top) {
                    lp.topMargin = top;
                    tabs.setLayoutParams(lp);
                }
            }
            oneRow = scenery;
        }
        View line = activity.findViewById(R.id.pageClock);
        if (line != null) line.setVisibility(oneRow && !home ? View.VISIBLE : View.INVISIBLE);
        fitLine(activity);
    }

    /** The height of a header pill (HomePill). */
    private static final int PILL_DP = 48;
    private static boolean oneRow;

    /** True when the tabs share one row with the network and Settings buttons. */
    static boolean oneRow() {
        return oneRow;
    }

    /**
     * Discover and Lights: time, date and weather between the tabs and the buttons, where Home has them under the
     * row. The weather goes first when a long network name leaves no room, then the date.
     */
    static void fitLine(Activity activity) {
        TextClock line = activity.findViewById(R.id.pageClock);
        ViewGroup buttons = activity.findViewById(R.id.topButtons);
        View last = activity.findViewById(R.id.tabHouse);
        if (line == null || buttons == null || last == null || line.getVisibility() != View.VISIBLE) return;
        if (last.getWidth() == 0 || buttons.getWidth() == 0) return;   // laid out later: pinPageChrome asks again
        int[] at = new int[2];
        last.getLocationInWindow(at);
        int left = at[0] + last.getWidth();
        buttons.getLocationInWindow(at);
        int right = at[0];
        float d = activity.getResources().getDisplayMetrics().density;
        ((View) line.getParent()).getLocationInWindow(at);
        float middle = at[0] + ((View) line.getParent()).getWidth() / 2f + 6 * d;
        float room = 2 * Math.min(middle - left, right - middle) - 32 * d;
        String dot = "   \u00b7   ";
        String time = android.text.format.DateFormat.is24HourFormat(activity) ? "HH:mm" : "h:mm";
        String day = dot + activity.getString(R.string.date_format_home);
        String sky = weatherText.isEmpty() ? "" : dot + "'" + weatherText.replace("'", "''") + "'";
        String format = time;
        for (String more : new String[]{day + sky, day}) {
            if (line.getPaint().measureText(android.text.format.DateFormat.format(time + more, System.currentTimeMillis()).toString()) > room) continue;
            format = time + more;
            break;
        }
        if (!format.contentEquals(line.getFormat12Hour())) line.setFormat12Hour(format);
        if (!format.contentEquals(line.getFormat24Hour())) line.setFormat24Hour(format);
    }

    static boolean hidesSmallClock() {
        return live && shown != null;
    }

    /** Home scrolled: the big clock leaves with the page. */
    static void onScroll(Activity activity, int scrollY) {
        View clock = activity.findViewById(R.id.sceneClock);
        if (clock != null && clock.getTranslationY() != -scrollY) clock.setTranslationY(-scrollY);
    }

    /** Room the top of Home keeps for the clock, from the top of the pages frame; 0 without scenery. */
    static int homeGap(Activity activity) {
        if (!live || shown == null) return 0;
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        View root = activity.findViewById(R.id.root);
        int h = root != null && root.getHeight() > 0 ? root.getHeight() : dm.heightPixels;
        float k = h / 1080f;
        // The line box runs a little below the digits, so the row may start just under its bottom.
        int bottom = Scenery.LAYERS.equals(shown) ? Scenery.LAYERS_ROW_TOP : Scenery.clockBottom(shown);
        return Math.round(bottom * k - 12 * dm.density - 6 * dm.density);
    }

    private static void choose(Activity activity, int gen) {
        String mode = mode(activity);
        if (Scenery.LAYERS.equals(mode)) {
            // Nothing to load here: the layers hold their own pictures, and only the numbers change.
            if (!Scenery.LAYERS.equals(shown)) {
                shown = Scenery.LAYERS;
                photo = glass = cutout = null;
                show(activity, shown);
            } else {
                applyLayers(activity);
            }
            return;
        }
        String want = Scenery.AUTO.equals(mode) ? pick(activity) : mode;
        if (want.equals(shown) && photo != null) return;
        new Thread(() -> {
            Loaded loaded = load(activity, want);
            activity.runOnUiThread(() -> {
                if (gen != generation || activity.isDestroyed() || loaded == null) return;
                shown = want;
                photo = loaded.photo;
                glass = loaded.glass;
                cutout = loaded.cutout;
                cutoutTop = loaded.cutoutTop;
                show(activity, want);
            });
        }, "home-scene").start();
    }

    private static String pick(Context context) {
        Calendar now = Calendar.getInstance();
        int minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        int[] sun = WallpaperMood.sun(LocalDate.now(), context.getString(R.string.latitude),
                context.getString(R.string.longitude), ZoneId.systemDefault());
        // A weather picked to preview shows its own picture, whatever the time.
        Scenery.Weather picked = named(fx(context));
        if (picked != null) return Scenery.sceneFor(picked);
        return Scenery.pick(minute, sun[0], sun[1], Scenery.weather(weatherCode, windKmh));
    }

    private static void show(Activity activity, String scene) {
        ImageView image = activity.findViewById(R.id.libraryBackdrop);
        View shade = activity.findViewById(R.id.libraryShade);
        GlassClock clock = activity.findViewById(R.id.sceneClock);
        if (image == null || clock == null) return;
        boolean layered = Scenery.LAYERS.equals(scene);
        View skyLayer = activity.findViewById(R.id.sceneSky), frontLayer = activity.findViewById(R.id.sceneFront);
        if (skyLayer != null) skyLayer.setVisibility(layered ? View.VISIBLE : View.GONE);
        if (frontLayer != null) frontLayer.setVisibility(layered ? View.VISIBLE : View.GONE);
        if (layered) {
            showLayers(activity, image, shade, clock);
            return;
        }
        clock.setTopOnly(false);
        // The scenes are toned in their files (bright day and fog darker, so white text reads), so the cut-out over
        // the clock matches the photo exactly and no filter is needed.
        image.clearColorFilter();
        boolean changed = crossfade(activity, image, photo);
        image.setVisibility(View.VISIBLE);
        if (shade != null) {
            // Couch TV's scrim towards the dock, plus a light one under the tabs and behind Continue watching, so
            // the white text reads on a bright scene.
            // A bright sky gets more shade behind the clock. It fades out just above the mountains (0.39 of the
            // height), so the cut-out over the digits still matches the photo under it.
            boolean bright = Scenery.bright(scene);
            int[] colors = bright
                    ? new int[]{0x80000000, 0x4D000000, 0x1A000000, 0x00000000, 0x40000000, 0x8C000000}
                    : new int[]{0x66000000, 0x00000000, 0x00000000, 0x00000000, 0x40000000, 0x8C000000};
            float[] stops = bright
                    ? new float[]{0f, 0.2f, 0.34f, 0.39f, 0.62f, 1f}
                    : new float[]{0f, 0.24f, 0.32f, 0.4f, 0.62f, 1f};
            ShapeDrawable scrim = new ShapeDrawable(new RectShape());
            scrim.setShaderFactory(new ShapeDrawable.ShaderFactory() {
                @Override
                public Shader resize(int width, int height) {
                    return new LinearGradient(0, 0, 0, height, colors, stops, Shader.TileMode.CLAMP);
                }
            });
            shade.setBackground(scrim);
            shade.setVisibility(View.VISIBLE);
        }
        if (changed && clock.getVisibility() == View.VISIBLE && onHome) {
            // The clock's glass and cut-out belong to the new scene: dip it, swap, and bring it back as the photo fades.
            Bitmap g = glass, c = cutout;
            int top = cutoutTop;
            clock.animate().cancel();
            clock.animate().alpha(0f).setDuration(280).withEndAction(() -> {
                clock.setScene(scene, g, c, top);
                clock.animate().alpha(1f).setDuration(600).start();
            }).start();
        } else {
            clock.animate().cancel();
            clock.setAlpha(1f);
            clock.setScene(scene, glass, cutout, cutoutTop);
        }
        clock.setWeather(weatherText);
        WeatherFx fx = activity.findViewById(R.id.weatherFx);
        if (fx != null) fx.setSky(sky(activity));
        onPage(activity, onHome);
        if (activity instanceof MainActivity) ((MainActivity) activity).sceneChanged();
    }

    /** The layered scene: the photo backdrop goes, the two layers come, and the clock stands between them. */
    private static void showLayers(Activity activity, ImageView image, View shade, GlassClock clock) {
        resetDrift(activity);
        image.setImageDrawable(null);
        image.setVisibility(View.GONE);
        if (shade != null) {
            // Only under the top buttons, the tabs and the date; SceneFront shades the land towards the dock. Only
            // that part is drawn: a clear rest would still be blended over the whole screen in every frame.
            ShapeDrawable scrim = new ShapeDrawable(new RectShape() {
                @Override
                public void draw(Canvas canvas, Paint paint) {
                    canvas.drawRect(0, 0, getWidth(), getHeight() * 0.36f, paint);
                }
            });
            scrim.setShaderFactory(new ShapeDrawable.ShaderFactory() {
                @Override
                public Shader resize(int width, int height) {
                    return new LinearGradient(0, 0, 0, height, new int[]{0x70000000, 0x30000000, 0x00000000},
                            new float[]{0f, 0.2f, 0.36f}, Shader.TileMode.CLAMP);
                }
            });
            shade.setBackground(scrim);
            shade.setVisibility(View.VISIBLE);
        }
        clock.animate().cancel();
        clock.setAlpha(1f);
        clock.setTopOnly(true);
        clock.setScene(Scenery.LAYERS, null, null, 0);
        clock.setWeather(weatherText);
        WeatherFx fx = activity.findViewById(R.id.weatherFx);
        if (fx != null) fx.setSky(Scenery.Sky.CLEAR);
        applyLayers(activity);
        onPage(activity, onHome);
        if (activity instanceof MainActivity) ((MainActivity) activity).sceneChanged();
    }

    /**
     * Puts the photo in the backdrop, fading from what was there (the last scene, or Plex art). False when it was
     * already showing.
     */
    private static boolean crossfade(Activity activity, ImageView image, Bitmap next) {
        Drawable old = image.getDrawable();
        if (old instanceof TransitionDrawable) old = ((TransitionDrawable) old).getDrawable(1);
        if (old instanceof BitmapDrawable && ((BitmapDrawable) old).getBitmap() == next) return false;
        BitmapDrawable fresh = new BitmapDrawable(activity.getResources(), next);
        if (old == null) {
            image.setImageDrawable(fresh);
            return true;
        }
        TransitionDrawable fade = new TransitionDrawable(new Drawable[]{old, fresh});
        fade.setCrossFadeEnabled(true);
        image.setImageDrawable(fade);
        fade.startTransition(FADE_MS);
        // Then only the new picture, so the old bitmap can go.
        image.postDelayed(() -> {
            if (image.getDrawable() == fade) image.setImageDrawable(fresh);
        }, FADE_MS + 100);
        return true;
    }

    // ---- drift -----------------------------------------------------------------------------------------------

    /**
     * A slow drift of the scene: a little zoom and pan on two slow waves. The backdrop moves as view properties (no
     * redraw of the picture); the clock moves its glass and cut-out the same way, so they stay lined up.
     */
    private static void startDrift(Activity activity) {
        if (drift != null) return;
        int gen = generation;
        drift = new Runnable() {
            @Override
            public void run() {
                if (drift != this || gen != generation || activity.isDestroyed()) return;
                ImageView image = activity.findViewById(R.id.libraryBackdrop);
                GlassClock clock = activity.findViewById(R.id.sceneClock);
                if (image == null || image.getWidth() == 0) {
                    MAIN.postDelayed(this, 500);
                    return;
                }
                float[] m = Scenery.drift(SystemClock.uptimeMillis(), image.getWidth(), image.getHeight());
                image.setPivotX(image.getWidth() / 2f);
                image.setPivotY(image.getHeight() / 2f);
                image.setScaleX(m[0]);
                image.setScaleY(m[0]);
                image.setTranslationX(m[1]);
                image.setTranslationY(m[2]);
                if (clock != null) clock.setDrift(m[0], m[1], m[2]);
                MAIN.postDelayed(this, DRIFT_STEP_MS);
            }
        };
        MAIN.post(drift);
    }

    private static void stopDrift() {
        if (drift != null) MAIN.removeCallbacks(drift);
        drift = null;
    }

    /** Drift off, or Plex art: the backdrop and the clock go back to rest. */
    static void resetDrift(Activity activity) {
        stopDrift();
        ImageView image = activity.findViewById(R.id.libraryBackdrop);
        if (image != null) {
            image.setScaleX(1f);
            image.setScaleY(1f);
            image.setTranslationX(0f);
            image.setTranslationY(0f);
        }
        GlassClock clock = activity.findViewById(R.id.sceneClock);
        if (clock != null) clock.setDrift(1f, 0f, 0f);
    }

    private static void hideAll(Activity activity) {
        resetDrift(activity);
        View clock = activity.findViewById(R.id.sceneClock);
        if (clock != null) clock.setVisibility(View.GONE);
        WeatherFx fx = activity.findViewById(R.id.weatherFx);
        if (fx != null) {
            fx.setSky(Scenery.Sky.CLEAR);
            fx.setVisibility(View.GONE);
        }
        for (int id : new int[]{R.id.sceneSky, R.id.sceneFront}) {
            View layer = activity.findViewById(id);
            if (layer != null) layer.setVisibility(View.GONE);
        }
        View shade = activity.findViewById(R.id.libraryShade);
        if (shade != null) shade.setBackgroundResource(R.drawable.library_shade);
        View small = activity.findViewById(R.id.leftBlock);
        if (small != null) small.setVisibility(View.VISIBLE);
        ImageView image = activity.findViewById(R.id.libraryBackdrop);
        if (image != null) image.clearColorFilter();
        shown = null;
        photo = glass = cutout = null;
    }

    // ---- pictures --------------------------------------------------------------------------------------------

    private static final class Loaded {
        Bitmap photo, glass, cutout;
        int cutoutTop;
    }

    private static Loaded load(Activity activity, String scene) {
        Loaded out = new Loaded();
        boolean trueColor = activity.getResources().getBoolean(R.bool.wallpaper_true_color);
        try (InputStream in = activity.getAssets().open("scenes/scene-" + scene + ".jpg")) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = trueColor ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
            out.photo = BitmapFactory.decodeStream(in, null, o);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
        if (out.photo == null) return null;
        try (InputStream in = activity.getAssets().open("scenes/scene-" + scene + "-glass.jpg")) {
            out.glass = BitmapFactory.decodeStream(in);
        } catch (Exception | OutOfMemoryError ignored) {
            // The digits fall back to plain frosted white.
        }
        if (Scenery.hasCutout(scene)) {
            int[] c = Scenery.clock(scene);
            int top = c[0], bottom = Scenery.clockBottom(scene);
            try (InputStream in = activity.getAssets().open("scenes/scene-" + scene + "-fg.webp")) {
                BitmapRegionDecoder decoder = BitmapRegionDecoder.newInstance(in, false);
                out.cutout = decoder.decodeRegion(new Rect(0, top, decoder.getWidth(), Math.min(decoder.getHeight(), bottom)), null);
                decoder.recycle();
                out.cutoutTop = top;
            } catch (Exception | OutOfMemoryError ignored) {
                out.cutout = null;
            }
        }
        return out;
    }

    // ---- weather ---------------------------------------------------------------------------------------------

    private static void askWeather(Activity activity, int gen) {
        long now = SystemClock.elapsedRealtime();
        if (weatherLoading) return;
        if (weatherAt != 0 && now - weatherAt < WEATHER_OK_MS) return;
        if (weatherTriedAt != 0 && now - weatherTriedAt < WEATHER_RETRY_MS) return;
        String lat = activity.getString(R.string.latitude).trim();
        String lon = activity.getString(R.string.longitude).trim();
        if (lat.isEmpty() || lon.isEmpty()) return;
        weatherLoading = true;
        weatherTriedAt = now;
        boolean fahrenheit = usesFahrenheit(Locale.getDefault());
        new Thread(() -> {
            double[] got = fetch(lat, lon, fahrenheit);
            activity.runOnUiThread(() -> {
                weatherLoading = false;
                if (got == null) return;
                weatherAt = SystemClock.elapsedRealtime();
                weatherCode = (int) got[1];
                windKmh = got[2];
                gustKmh = got[3];
                cloudPct = got[4];
                precipMm = got[5];
                snowDepthM = got[6];
                tempC = fahrenheit ? (got[0] - 32) / 1.8 : got[0];
                String word = Scenery.condition(weatherCode, windKmh);
                weatherText = Math.round(got[0]) + "°" + (word.isEmpty() ? "" : " " + word);
                if (gen != generation || activity.isDestroyed()) return;
                GlassClock clock = activity.findViewById(R.id.sceneClock);
                if (clock != null) clock.setWeather(weatherText);
                fitLine(activity);
                WeatherFx fx = activity.findViewById(R.id.weatherFx);
                if (fx != null && shown != null) {
                    fx.setSky(sky(activity));
                    onPage(activity, onHome);
                }
                // The weather picks the day scene.
                choose(activity, gen);
            });
        }, "home-weather").start();
    }

    static boolean usesFahrenheit(Locale locale) {
        String c = locale == null ? "" : locale.getCountry();
        return "US".equals(c) || "LR".equals(c) || "MM".equals(c) || "BS".equals(c) || "KY".equals(c) || "PW".equals(c);
    }

    /**
     * {temperature, weather code, wind and gusts at 10 m in km/h, cloud cover in percent, precipitation in mm,
     * snow depth in metres}, or null. A value the answer lacks is -1.
     */
    private static double[] fetch(String lat, String lon, boolean fahrenheit) {
        HttpURLConnection http = null;
        try {
            URL url = new URL("https://api.open-meteo.com/v1/forecast?latitude=" + Double.parseDouble(lat)
                    + "&longitude=" + Double.parseDouble(lon)
                    + "&current=temperature_2m,weather_code,wind_speed_10m,wind_gusts_10m,cloud_cover,precipitation,snow_depth"
                    + "&wind_speed_unit=kmh&timezone=auto"
                    + (fahrenheit ? "&temperature_unit=fahrenheit" : ""));
            http = (HttpURLConnection) url.openConnection();
            http.setConnectTimeout(8000);
            http.setReadTimeout(8000);
            http.setUseCaches(false);
            if (http.getResponseCode() != 200) return null;
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (InputStream in = http.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    body.write(buf, 0, n);
                    if (body.size() > MAX_BODY) return null;
                }
            }
            JSONObject current = new JSONObject(new String(body.toByteArray(), StandardCharsets.UTF_8))
                    .getJSONObject("current");
            return new double[]{current.getDouble("temperature_2m"), current.getInt("weather_code"),
                    current.optDouble("wind_speed_10m", 0), current.optDouble("wind_gusts_10m", -1),
                    current.optDouble("cloud_cover", -1), current.optDouble("precipitation", -1),
                    current.optDouble("snow_depth", -1)};
        } catch (Exception e) {
            return null;
        } finally {
            if (http != null) http.disconnect();
        }
    }

    private static long untilNextMinute() {
        long now = System.currentTimeMillis();
        return 60_000L - now % 60_000L + 50;
    }
}
