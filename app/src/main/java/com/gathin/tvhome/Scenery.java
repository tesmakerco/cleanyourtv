package com.gathin.tvhome;

/**
 * Home's scenery: which countryside scene fits the time and the weather now, what moves over it, and where the
 * glass clock sits. Pure logic, no Android types, so it runs in JVM tests.
 *
 * Night, dawn and golden hour follow Couch TV's sunTargetBuiltIn (tv-home/web/app.js). By day the weather picks the
 * scene: sunny, partly cloudy, cloudy, sprinkle, downpour, snow, thunderstorm, windy or fog. Every weather picture
 * is a daytime one, so at night the night scene stays and the weather is only drawn over it. The clock places come
 * from Couch TV's app.css (.s-&lt;scene&gt; .gclock), fitted to the space above our Continue watching row. Couch TV is
 * MIT licensed, Copyright (c) 2026 Seagey; see assets/scenes/NOTICE.txt.
 */
final class Scenery {
    static final String NIGHT = "night", DAWN = "dawn", GOLDEN = "golden", DAY = "day", FOG = "fog";
    static final String SUNNY = "sunny", CLOUDY = "cloudy", SPRINKLE = "sprinkle", DOWNPOUR = "downpour",
            SNOW = "snow", THUNDERSTORM = "thunderstorm", WINDY = "windy";
    static final String[] ALL = {NIGHT, DAWN, GOLDEN, DAY, FOG, SUNNY, CLOUDY, SPRINKLE, DOWNPOUR, SNOW, THUNDERSTORM,
            WINDY};
    /**
     * home_scene values besides a scene id: the layered scene (sky, clock, mountains, wheat and weather as separate
     * layers, SceneState), the photo scenes following the sun and the weather, or the Plex art Home showed before.
     */
    static final String LAYERS = "layers", AUTO = "auto", PLEX = "plex";
    /** Where Continue watching starts under the layered scene's clock, on a 1080-high screen. */
    static final int LAYERS_ROW_TOP = 490;

    /** Civil twilight (the sun 6 degrees down) is about half an hour from sunrise or sunset here. */
    private static final int TWILIGHT = 30;
    /** The sun is under 10 degrees for roughly the first and last hour of the day. */
    private static final int LOW_SUN = 60;
    /** A dry day this windy (km/h, at 10 m) is the windy scene: about 20 mph, a day that bends the wheat. */
    static final double WINDY_KMH = 32;

    /** The weather as Home shows it. */
    enum Weather { SUNNY, PARTLY, CLOUDY, SPRINKLE, DOWNPOUR, SNOW, STORM, WINDY, FOG }

    /** What the effect layer draws over the scene. CLEAR draws nothing and runs no frames. */
    enum Sky { CLEAR, SUN, CLOUDS, DRIZZLE, RAIN, STORM, SNOW, WIND, FOG, STARS }

    private Scenery() {}

    /** The weather for a WMO code (Open-Meteo's weather_code, -1 when unknown) and the wind in km/h. */
    static Weather weather(int code, double windKmh) {
        Weather w;
        switch (code) {
            case 0: w = Weather.SUNNY; break;
            case 3: w = Weather.CLOUDY; break;
            case 45: case 48: w = Weather.FOG; break;
            // Drizzle, light rain and light showers.
            case 51: case 53: case 55: case 56: case 57: case 61: case 80: w = Weather.SPRINKLE; break;
            // Moderate and heavy rain, freezing rain, and the heavier showers.
            case 63: case 65: case 66: case 67: case 81: case 82: w = Weather.DOWNPOUR; break;
            case 71: case 73: case 75: case 77: case 85: case 86: w = Weather.SNOW; break;
            case 95: case 96: case 99: w = Weather.STORM; break;
            default: w = Weather.PARTLY; break;
        }
        boolean dry = w == Weather.SUNNY || w == Weather.PARTLY || w == Weather.CLOUDY;
        return dry && windKmh >= WINDY_KMH ? Weather.WINDY : w;
    }

    /** The day scene for a weather. */
    static String sceneFor(Weather w) {
        switch (w) {
            case SUNNY: return SUNNY;
            case CLOUDY: return CLOUDY;
            case SPRINKLE: return SPRINKLE;
            case DOWNPOUR: return DOWNPOUR;
            case SNOW: return SNOW;
            case STORM: return THUNDERSTORM;
            case WINDY: return WINDY;
            case FOG: return FOG;
            default: return DAY;
        }
    }

    /**
     * The scene for this minute of the day, given sunrise and sunset in minutes of the day and the weather. Night is
     * the night scene whatever the weather; dawn and golden hour keep their own scene unless the sky is grey or wet.
     */
    static String pick(int minute, int sunrise, int sunset, Weather w) {
        if (minute < sunrise - TWILIGHT || minute >= sunset + TWILIGHT) return NIGHT;
        boolean bright = w == Weather.SUNNY || w == Weather.PARTLY || w == Weather.WINDY;
        if (minute < sunrise + LOW_SUN && bright) return DAWN;
        if (minute >= sunset - LOW_SUN && bright) return GOLDEN;
        return sceneFor(w);
    }

    /** As above, from a WMO code with no wind. */
    static String pick(int minute, int sunrise, int sunset, int weatherCode) {
        return pick(minute, sunrise, sunset, weather(weatherCode, 0));
    }

    /** What moves over the scene: the weather, and at night the stars when the sky is clear. */
    static Sky sky(Weather w, boolean night) {
        switch (w) {
            case SUNNY: case PARTLY: return night ? Sky.STARS : w == Weather.SUNNY ? Sky.SUN : Sky.CLOUDS;
            case CLOUDY: return night ? Sky.CLEAR : Sky.CLOUDS;
            case SPRINKLE: return Sky.DRIZZLE;
            case DOWNPOUR: return Sky.RAIN;
            case STORM: return Sky.STORM;
            case SNOW: return Sky.SNOW;
            case WINDY: return Sky.WIND;
            case FOG: return Sky.FOG;
            default: return Sky.CLEAR;
        }
    }

    /** A short word for the date line. */
    static String condition(int code, double windKmh) {
        Weather w = weather(code, windKmh);
        if (w == Weather.WINDY) return "Windy";
        if (code == 0) return "Clear";
        if (code == 1) return "Mostly clear";
        if (code == 2) return "Partly cloudy";
        if (code == 3) return "Cloudy";
        switch (w) {
            case SPRINKLE: return code >= 80 ? "Showers" : code <= 57 ? "Drizzle" : "Light rain";
            case DOWNPOUR: return code >= 80 ? "Heavy showers" : code == 63 ? "Rain" : "Heavy rain";
            case SNOW: return "Snow";
            case STORM: return "Thunderstorms";
            case FOG: return "Fog";
            default: return "";
        }
    }

    /** A home_scene value we can show: a scene id, auto or plex; anything else is auto. */
    static String mode(String value) {
        if (value == null) return AUTO;
        String v = value.trim().toLowerCase(java.util.Locale.ROOT);
        if (PLEX.equals(v)) return PLEX;
        if (LAYERS.equals(v)) return LAYERS;
        if ("water".equals(v)) return DAY;
        for (String id : ALL) if (id.equals(v)) return id;
        return AUTO;
    }

    /**
     * Where a scene's clock goes on a 1920x1080 screen: {top of the line box, font size, left edge or -1 to
     * centre}. Smaller than Couch TV's and under our tab row, so the clock, a compact Continue watching row and the
     * dock fit one screen; the scene's skyline still rises into the bottom of the digits.
     */
    static int[] clock(String scene) {
        switch (scene) {
            // Big, and standing behind the mountains: the digits run from about 228 to 500 and the ridge crosses
            // their lowest fifth, so the line box may reach below where Continue watching starts.
            case LAYERS: return new int[]{207, 383, -1};
            case DAY: case DAWN: return new int[]{222, 320, -1};
            case GOLDEN: return new int[]{215, 320, -1};
            default: return new int[]{215, 330, -1};
        }
    }

    /** The date and weather line's baseline: under the top row, over the clock. */
    static final int DATE_BASELINE = 178;

    /** The bottom of a scene's clock line box on a 1080-high screen. */
    static int clockBottom(String scene) {
        int[] c = clock(scene);
        return c[0] + Math.round(c[1] * LINE);
    }

    /** The drift's slow waves: 70 s for the zoom, 110 s for the pan, so the two rarely line up the same way. */
    private static final double ZOOM_MS = 70_000, PAN_MS = 110_000;

    /**
     * The scene's drift at this time: {scale, x shift, y shift} for a w by h backdrop scaled about its centre. The
     * zoom stays between 1.03 and 1.05 and the shift inside what that zoom hides, so no edge ever shows.
     */
    static float[] drift(long millis, int w, int h) {
        double zoom = Math.sin(2 * Math.PI * (millis % (long) ZOOM_MS) / ZOOM_MS);
        double pan = Math.sin(2 * Math.PI * (millis % (long) PAN_MS) / PAN_MS);
        double lift = Math.cos(2 * Math.PI * (millis % (long) PAN_MS) / PAN_MS);
        float scale = (float) (1.04 + 0.01 * zoom);
        return new float[]{scale, (float) (0.012 * w * pan), (float) (0.006 * h * lift)};
    }

    /** Couch TV's line-height for the glass digits, as a share of the font size. */
    static final float LINE = 0.82f;

    /**
     * Whether the scene has a cut-out to draw over the clock: the mountains rise into the digits. At dawn and in
     * fog the ridge sits below the clock, and in snow the white peaks cannot be told from the white sky.
     */
    static boolean hasCutout(String scene) {
        return !DAWN.equals(scene) && !FOG.equals(scene) && !SNOW.equals(scene) && !LAYERS.equals(scene);
    }

    /** A bright sky: Home shades it more behind the clock and the tabs. */
    static boolean bright(String scene) {
        switch (scene) {
            case DAY: case SUNNY: case CLOUDY: case SPRINKLE: case SNOW: case WINDY:
                return true;
            default:
                return false;
        }
    }

    /**
     * Couch TV draws the fog scene's clock as dark glass. Here the fog scene is toned down so the white tabs read,
     * and light glass reads better on it, so no scene uses dark glass.
     */
    static boolean darkGlass(String scene) {
        return false;
    }
}
