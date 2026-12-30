package com.gathin.tvhome;

import java.util.Locale;

/**
 * What Home's layered scene shows, as numbers that mix freely: how much daylight, how warm the low sun is, how much
 * cloud, rain, falling snow, snow on the ground, wind and fog, and whether there is thunder. Any light goes with
 * any sky and any weather, so a windy, half-cloudy dusk with a sprinkle is just five of these values.
 *
 * The layers (SceneSky behind the clock, SceneFront in front of it) read their colours from here. Pure logic, no
 * Android types, so it runs in JVM tests.
 */
final class SceneState {
    /** 0 at night, 1 in full daylight. */
    float day;
    /** 0 to 1: the low, warm sun around sunrise and sunset. */
    float warm;
    /** Before noon. The mountains are taken to be in the east, so the morning glow is behind them. */
    boolean morning;
    /** 0 clear, 0.5 partly cloudy, 1 overcast. */
    float cloud;
    /** 0 dry, about 0.15 a sprinkle, 0.5 steady rain, 1 a downpour. */
    float rain;
    /** Falling snow: 0 none, about 0.25 light, 1 heavy. */
    float snow;
    /** Snow on the ground: 0 bare, 1 a dusting that is starting to stick, 2 covered. */
    float ground;
    /** 0 calm, 1 about 55 km/h. */
    float wind;
    float fog;
    boolean thunder;

    SceneState copy() {
        SceneState s = new SceneState();
        s.set(this);
        return s;
    }

    void set(SceneState o) {
        day = o.day;
        warm = o.warm;
        morning = o.morning;
        cloud = o.cloud;
        rain = o.rain;
        snow = o.snow;
        ground = o.ground;
        wind = o.wind;
        fog = o.fog;
        thunder = o.thunder;
    }

    // ---- the light ---------------------------------------------------------------------------------------------

    /** Sets the light for this minute of the day, given sunrise and sunset in minutes of the day. */
    SceneState light(int minute, int sunrise, int sunset) {
        int noon = (sunrise + sunset) / 2;
        morning = minute < noon;
        // Minutes of sun above the horizon; negative before sunrise and after sunset.
        float up = morning ? minute - sunrise : sunset - minute;
        day = smooth(-40, 45, up);
        warm = up < 8 ? smooth(-45, 8, up) : 1f - smooth(8, 100, up);
        return this;
    }

    /** A fixed light to preview: dawn, day, dusk or night. Anything else leaves the light alone and returns false. */
    boolean light(String name) {
        if (name == null) return false;
        switch (name.trim().toLowerCase(Locale.ROOT)) {
            case "dawn": day = 0.5f; warm = 1f; morning = true; return true;
            case "day": day = 1f; warm = 0f; morning = false; return true;
            case "dusk": day = 0.45f; warm = 1f; morning = false; return true;
            case "night": day = 0f; warm = 0f; morning = false; return true;
            default: return false;
        }
    }

    // ---- the weather -------------------------------------------------------------------------------------------

    /**
     * The weather from Open-Meteo's current values: WMO code, cloud cover in percent, precipitation in mm an hour,
     * snow depth in metres, temperature in Celsius, wind and gusts in km/h. A negative or NaN value is unknown and
     * the code alone decides. The light is left alone.
     */
    SceneState weather(int code, double cloudPct, double precipMm, double snowDepthM, double tempC, double windKmh,
            double gustKmh) {
        float byCode;
        switch (code) {
            case 0: byCode = 0f; break;
            case 1: byCode = 0.2f; break;
            case 2: byCode = 0.5f; break;
            case 3: byCode = 1f; break;
            case 45: case 48: byCode = 0.7f; break;
            case -1: byCode = 0.3f; break;
            default: byCode = 0.9f; break;
        }
        boolean wet = code >= 51;
        cloud = known(cloudPct) ? clamp((float) cloudPct / 100f) : byCode;
        if (wet) cloud = Math.max(cloud, 0.85f);
        fog = code == 45 || code == 48 ? 0.8f : 0f;
        thunder = code == 95 || code == 96 || code == 99;

        float r = 0f, sn = 0f;
        switch (code) {
            case 51: r = 0.10f; break;
            case 53: case 56: r = 0.18f; break;
            case 55: case 57: r = 0.28f; break;
            case 61: case 66: r = 0.30f; break;
            case 80: r = 0.35f; break;
            case 63: r = 0.55f; break;
            case 81: r = 0.65f; break;
            case 65: case 67: r = 0.85f; break;
            case 82: r = 1f; break;
            case 95: r = 0.7f; break;
            case 96: case 99: r = 0.9f; break;
            case 77: sn = 0.2f; break;
            case 71: sn = 0.25f; break;
            case 85: sn = 0.4f; break;
            case 73: sn = 0.55f; break;
            case 75: case 86: sn = 0.9f; break;
            default: break;
        }
        // The measured amount nudges the code's word: 6 mm an hour is already a downpour.
        if (r > 0 && known(precipMm) && precipMm > 0) r = clamp(0.5f * r + 0.5f * (float) (precipMm / 6.0));
        rain = r;
        snow = sn;

        // Covered from about 2 cm. Under that, snow is sticking when it lies at all, or falls at 1 C or colder.
        boolean lying = known(snowDepthM) && snowDepthM > 0.002;
        boolean cold = known(tempC) ? tempC <= 1.0 : sn > 0;
        if (known(snowDepthM) && snowDepthM >= 0.02) ground = 2f;
        else if (lying || (sn > 0 && cold)) ground = 1f;
        else ground = 0f;

        double blow = Math.max(known(windKmh) ? windKmh : 0, known(gustKmh) ? gustKmh * 0.7 : 0);
        wind = clamp((float) (blow / 55.0));
        return this;
    }

    /** One of Weather on Home's named weathers, to preview it. */
    SceneState weather(Scenery.Weather w) {
        cloud = rain = snow = ground = fog = 0f;
        wind = 0.12f;
        thunder = false;
        switch (w) {
            case SUNNY: break;
            case PARTLY: cloud = 0.45f; break;
            case CLOUDY: cloud = 1f; break;
            case SPRINKLE: cloud = 0.85f; rain = 0.15f; break;
            case DOWNPOUR: cloud = 1f; rain = 0.95f; wind = 0.4f; break;
            case SNOW: cloud = 1f; snow = 0.6f; ground = 2f; break;
            case STORM: cloud = 1f; rain = 0.8f; wind = 0.6f; thunder = true; break;
            case WINDY: cloud = 0.3f; wind = 0.9f; break;
            case FOG: cloud = 0.7f; fog = 0.8f; wind = 0.03f; break;
            default: break;
        }
        return this;
    }

    /**
     * A scene written out, for trying combinations: "light=dusk,cloud=0.5,rain=0.2,wind=0.8,snow=0,ground=2,fog=0,
     * thunder=1". Unknown keys and bad numbers are skipped. Returns whether a light was named.
     */
    boolean parse(String text) {
        boolean lit = false;
        if (text == null) return false;
        for (String part : text.split(",")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String key = part.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String value = part.substring(eq + 1).trim();
            if ("light".equals(key)) {
                lit |= light(value);
                continue;
            }
            float v;
            try {
                v = Float.parseFloat(value);
            } catch (NumberFormatException e) {
                continue;
            }
            switch (key) {
                case "cloud": cloud = clamp(v); break;
                case "rain": rain = clamp(v); break;
                case "snow": snow = clamp(v); break;
                case "ground": ground = Math.max(0f, Math.min(2f, v)); break;
                case "wind": wind = clamp(v); break;
                case "fog": fog = clamp(v); break;
                case "thunder": thunder = v > 0; break;
                case "day": day = clamp(v); lit = true; break;
                case "warm": warm = clamp(v); lit = true; break;
                default: break;
            }
        }
        return lit;
    }

    /** Moves each value a step towards the target, so a change of weather or light fades over a few seconds. */
    void ease(SceneState to, float seconds) {
        float k = 1f - (float) Math.exp(-seconds / 1.6f);
        day += (to.day - day) * k;
        warm += (to.warm - warm) * k;
        cloud += (to.cloud - cloud) * k;
        rain += (to.rain - rain) * k;
        snow += (to.snow - snow) * k;
        ground += (to.ground - ground) * k;
        wind += (to.wind - wind) * k;
        fog += (to.fog - fog) * k;
        morning = to.morning;
        thunder = to.thunder;
    }

    /**
     * Whether this scene's light, sky or ground looks different from another's. The layers keep their still parts
     * (sky, mountains, ground) as finished pictures and only paint them again when this says so. Wind is left out:
     * it moves things and colours nothing.
     */
    boolean looksDifferent(SceneState o) {
        return morning != o.morning || thunder != o.thunder
                || Math.abs(day - o.day) + Math.abs(warm - o.warm) + Math.abs(cloud - o.cloud)
                + Math.abs(rain - o.rain) + Math.abs(snow - o.snow) + Math.abs(ground - o.ground)
                + Math.abs(fog - o.fog) > 0.003f;
    }

    /** Whether the values are close enough to the target that nothing visible is still changing. */
    boolean near(SceneState to) {
        return Math.abs(day - to.day) + Math.abs(warm - to.warm) + Math.abs(cloud - to.cloud)
                + Math.abs(rain - to.rain) + Math.abs(snow - to.snow) + Math.abs(ground - to.ground)
                + Math.abs(wind - to.wind) + Math.abs(fog - to.fog) < 0.004f;
    }

    /**
     * The scene holds still this long after focus moves, so the frames of a button's focus animation are not shared
     * with the wheat and the rain. Each new move starts the wait again.
     */
    static final long FOCUS_PAUSE_MS = 450;

    /** Lightning is rare: one flash, then at least a minute and up to three before the next. */
    static final long FLASH_GAP_MIN_MS = 60_000, FLASH_GAP_MAX_MS = 180_000;
    /** A flash is over in about a third of a second, a flicker included. */
    static final float FLASH_FADE_PER_SECOND = 1.5f;

    // ---- colours -----------------------------------------------------------------------------------------------

    /** How grey and heavy the sky is, 0 to 1: an overcast deck, more so with rain or thunder. */
    float gloom() {
        return clamp(0.55f * cover() + 0.45f * rain + (thunder ? 0.2f : 0f));
    }

    /** 0 until the sky is more than half cloud, 1 at overcast: how much of the grey deck shows. */
    float cover() {
        return smooth(0.55f, 0.95f, cloud);
    }

    /** The sky's colour overhead. */
    int skyTop() {
        return sky(true);
    }

    /** The sky's colour at the horizon, behind the mountains. */
    int skyHorizon() {
        return sky(false);
    }

    private int sky(boolean top) {
        float[] c = top ? mix(rgb(5, 9, 22), rgb(34, 98, 180), day) : mix(rgb(13, 21, 42), rgb(132, 180, 222), day);
        // The low sun: orange behind the mountains in the morning, pink and violet in the evening.
        float lit = 0.3f + 0.7f * day;
        float[] glow = top
                ? (morning ? rgb(58, 86, 150) : rgb(74, 66, 132))
                : (morning ? rgb(246, 172, 108) : rgb(238, 138, 112));
        c = mix(c, scale(glow, lit), warm * (top ? 0.6f : 0.9f));
        // Cloud: towards a grey that is as light as the hour, darker with rain.
        float[] grey = scale(mix(rgb(15, 17, 23), rgb(142, 150, 160), day), 1f - 0.4f * rain - (thunder ? 0.15f : 0f));
        // A grey deck keeps a little of the low sun's colour.
        grey = mix(grey, scale(glow, 0.7f * lit), warm * 0.25f);
        c = mix(c, scale(grey, top ? 0.85f : 1.08f), cover() * 0.92f);
        float[] mist = mix(rgb(26, 30, 38), rgb(172, 180, 188), day);
        c = mix(c, mist, fog * 0.8f);
        return pack(c);
    }

    /**
     * The light on the land, as a colour matrix (4 rows of 5, as android.graphics.ColorMatrix takes it): the hour's
     * colour, greyer and darker under cloud and rain, and paler under snow. haze 0 to 1 mixes in the sky's horizon
     * colour, for things far away: the mountains fade into rain, snow and fog.
     */
    float[] landLight(float haze) {
        // The land brightens faster than the sky at first light.
        float[] m = mix(rgb(30, 40, 74), rgb(224, 224, 224), (float) Math.pow(day, 0.7));
        float[] low = morning ? rgb(255, 204, 170) : rgb(255, 196, 142);
        m = mix(m, multiply(m, low), warm * 0.85f);
        float dim = 1f - 0.26f * cover() - 0.2f * rain - (thunder ? 0.08f : 0f);
        m = scale(m, dim);
        float sat = clamp(1f - 0.3f * cover() - 0.2f * rain - 0.35f * fog - 0.25f * (1f - day));
        return matrix(m, sat, unpack(skyHorizon()), clamp(haze));
    }

    /** How far the mountains fade into the weather. */
    float mountainHaze() {
        return clamp(0.06f + 0.5f * rain + 0.55f * snow + 0.75f * fog + 0.1f * cover());
    }

    /** The light on the clouds: white by day, lit pink or orange by a low sun, dark at night. */
    float[] cloudLight() {
        float[] m = mix(rgb(34, 40, 62), rgb(255, 255, 255), day);
        float[] low = morning ? rgb(255, 206, 176) : rgb(255, 178, 150);
        m = mix(m, multiply(m, low), warm * 0.8f);
        m = scale(m, 1f - 0.3f * gloom());
        return matrix(m, 1f, null, 0f);
    }

    /** The clock's digits: white by day, a cooler and dimmer white at night. */
    int clockColor() {
        float[] c = mix(rgb(206, 216, 244), rgb(255, 255, 255), day);
        int alpha = Math.round(255 * (0.80f + 0.14f * day));
        return (alpha << 24) | (pack(c) & 0xFFFFFF);
    }

    /** How strongly the stars and the moon show. */
    float stars() {
        float dark = 1f - smooth(0f, 0.35f, day);
        return dark * (1f - cover()) * (1f - 0.6f * cloud) * (1f - fog);
    }

    /**
     * The wheat that moves: rows of stalks from the far edge of the field to the bottom of the screen, as {root y
     * on a 1080-high screen, size, how many}. About 180 in all, most of them small and far: enough to read as part
     * of the field, and few enough for a TV to draw every frame.
     */
    static final float[][] WHEAT_ROWS = {
            {676, 0.30f, 41}, {716, 0.40f, 33}, {768, 0.52f, 28}, {832, 0.66f, 23}, {908, 0.84f, 19},
            {1000, 1.06f, 15}, {1104, 1.34f, 12}, {1220, 1.7f, 8}};

    /**
     * How dark the shade towards the dock is at a height on the screen (0 the top, 1 the bottom), 0 to 1: nothing
     * above the field, about a fifth behind Continue watching, over half at the bottom edge. The land is painted
     * with it and every stalk is darkened by it at its own height. Without that the wheat keeps its full daylight
     * colour over ground that has been darkened, and looks stuck on.
     */
    static float dockShade(float y) {
        if (y <= 0.42f) return 0f;
        if (y <= 0.62f) return (y - 0.42f) / 0.20f * DOCK_SHADE_MID;
        return DOCK_SHADE_MID + (Math.min(1f, y) - 0.62f) / 0.38f * (DOCK_SHADE_END - DOCK_SHADE_MID);
    }

    static final float DOCK_SHADE_MID = 0x38 / 255f, DOCK_SHADE_END = 0x8C / 255f;

    /** A colour darkened by a shade of 0 to 1, as black drawn over it at that strength would leave it. */
    static int shaded(int color, float shade) {
        float keep = 1f - shade;
        return (color & 0xFF000000) | Math.round(((color >> 16) & 0xFF) * keep) << 16
                | Math.round(((color >> 8) & 0xFF) * keep) << 8 | Math.round((color & 0xFF) * keep);
    }

    /** A colour as it looks through a colour matrix (landLight, cloudLight): what a filter would have drawn. */
    static int lit(float[] m, int color) {
        float r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
        int out = color & 0xFF000000;
        for (int row = 0; row < 3; row++) {
            float v = m[row * 5] * r + m[row * 5 + 1] * g + m[row * 5 + 2] * b + m[row * 5 + 4];
            out |= Math.round(Math.max(0f, Math.min(255f, v))) << (16 - 8 * row);
        }
        return out;
    }

    // ---- small maths -------------------------------------------------------------------------------------------

    static float clamp(float v) {
        return v < 0f ? 0f : v > 1f ? 1f : v;
    }

    /** 0 at or below a, 1 at or above b, an S-curve between. */
    static float smooth(float a, float b, float v) {
        float t = clamp((v - a) / (b - a));
        return t * t * (3f - 2f * t);
    }

    private static boolean known(double v) {
        return !Double.isNaN(v) && v >= 0;
    }

    private static float[] rgb(int r, int g, int b) {
        return new float[]{r / 255f, g / 255f, b / 255f};
    }

    private static float[] mix(float[] a, float[] b, float t) {
        t = clamp(t);
        return new float[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t};
    }

    private static float[] scale(float[] a, float k) {
        return new float[]{a[0] * k, a[1] * k, a[2] * k};
    }

    private static float[] multiply(float[] a, float[] b) {
        return new float[]{a[0] * b[0], a[1] * b[1], a[2] * b[2]};
    }

    private static float[] unpack(int color) {
        return rgb((color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF);
    }

    private static int pack(float[] c) {
        return 0xFF000000 | (Math.round(clamp(c[0]) * 255) << 16) | (Math.round(clamp(c[1]) * 255) << 8)
                | Math.round(clamp(c[2]) * 255);
    }

    /** Saturation, then a multiply per channel, then a mix towards a colour. */
    private static float[] matrix(float[] mul, float sat, float[] towards, float mixIn) {
        float lr = 0.213f, lg = 0.715f, lb = 0.072f, inv = 1f - sat, keep = 1f - mixIn;
        float[] m = new float[20];
        for (int row = 0; row < 3; row++) {
            float k = mul[row] * keep;
            m[row * 5] = k * (lr * inv + (row == 0 ? sat : 0f));
            m[row * 5 + 1] = k * (lg * inv + (row == 1 ? sat : 0f));
            m[row * 5 + 2] = k * (lb * inv + (row == 2 ? sat : 0f));
            m[row * 5 + 4] = towards == null ? 0f : towards[row] * mixIn * 255f;
        }
        m[18] = 1f;
        return m;
    }
}
