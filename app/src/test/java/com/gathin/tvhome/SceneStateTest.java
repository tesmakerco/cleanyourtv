package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SceneStateTest {
    private static final int RISE = 7 * 60 + 30, SET = 16 * 60 + 5;
    private static final double NA = -1;

    private static SceneState at(int minute) {
        return new SceneState().light(minute, RISE, SET);
    }

    private static SceneState wx(int code, double cloud, double mm, double depth, double temp, double wind, double gust) {
        return new SceneState().weather(code, cloud, mm, depth, temp, wind, gust);
    }

    @Test
    public void theLightFollowsTheSun() {
        assertEquals(0f, at(3 * 60).day, 0.001f);
        assertEquals(0f, at(3 * 60).warm, 0.001f);
        assertEquals(1f, at(12 * 60).day, 0.001f);
        assertEquals(0f, at(12 * 60).warm, 0.001f);
        // Around sunrise and sunset the sun is low and warm, and the day is between night and noon.
        SceneState dawn = at(RISE + 5), dusk = at(SET - 5);
        assertTrue(dawn.warm > 0.9f && dusk.warm > 0.9f);
        assertTrue(dawn.day > 0.2f && dawn.day < 0.9f);
        assertTrue(dawn.morning);
        assertFalse(dusk.morning);
        // It gets lighter all the way from before dawn to mid-morning, with no jump.
        float last = 0f;
        for (int m = RISE - 60; m <= RISE + 120; m++) {
            float d = at(m).day;
            assertTrue(d >= last && d - last < 0.03f);
            last = d;
        }
        // Twilight still glows after the sun is down, and is dark half an hour later.
        assertTrue(at(SET + 15).warm > 0.3f);
        assertEquals(0f, at(SET + 50).warm, 0.001f);
    }

    @Test
    public void cloudRainAndWindAreAmountsNotKinds() {
        assertEquals(0f, wx(0, 0, 0, 0, 12, 5, 8).cloud, 0.001f);
        assertEquals(0.4f, wx(2, 40, 0, 0, 12, 5, 8).cloud, 0.001f);
        // Without a cloud figure the code decides.
        assertEquals(0.5f, wx(2, NA, NA, NA, Double.NaN, 0, NA).cloud, 0.001f);
        assertEquals(1f, wx(3, NA, NA, NA, Double.NaN, 0, NA).cloud, 0.001f);
        // From a sprinkle to a downpour.
        float drizzle = wx(51, 100, NA, 0, 9, 5, 8).rain, light = wx(61, 100, NA, 0, 9, 5, 8).rain;
        float steady = wx(63, 100, NA, 0, 9, 5, 8).rain, heavy = wx(65, 100, NA, 0, 9, 5, 8).rain;
        float violent = wx(82, 100, NA, 0, 9, 5, 8).rain;
        assertTrue(drizzle > 0 && drizzle < light && light < steady && steady < heavy && heavy < violent);
        assertEquals(1f, violent, 0.001f);
        // The measured amount moves the code's word.
        assertTrue(wx(63, 100, 9, 0, 9, 5, 8).rain > steady);
        assertTrue(wx(63, 100, 0.4, 0, 9, 5, 8).rain < steady);
        // Rain is never under a clear sky.
        assertTrue(wx(80, 20, 1, 0, 9, 5, 8).cloud >= 0.85f);
        // Wind is the stronger of the wind and most of the gust.
        assertEquals(0f, wx(0, 0, 0, 0, 12, 0, 0).wind, 0.001f);
        assertTrue(wx(0, 0, 0, 0, 12, 20, 25).wind < wx(0, 0, 0, 0, 12, 20, 60).wind);
        assertEquals(1f, wx(0, 0, 0, 0, 12, 80, 100).wind, 0.001f);
        assertTrue(wx(95, 100, 4, 0, 15, 30, 50).thunder);
        assertFalse(wx(65, 100, 4, 0, 15, 30, 50).thunder);
        assertTrue(wx(45, 100, 0, 0, 3, 2, 4).fog > 0.5f);
    }

    @Test
    public void snowFallsLightOrHeavyAndTheGroundIsBareDustedOrCovered() {
        assertTrue(wx(71, 100, 0.3, 0, -2, 5, 8).snow < wx(75, 100, 3, 0, -2, 5, 8).snow);
        assertEquals(0f, wx(71, 100, 0.3, 0, -2, 5, 8).rain, 0.001f);
        // Snowing above freezing on bare ground: it falls and does not stick.
        assertEquals(0f, wx(71, 100, 0.3, 0, 3, 5, 8).ground, 0.001f);
        // Snowing in the cold: it is starting to stick.
        assertEquals(1f, wx(71, 100, 0.3, 0, -2, 5, 8).ground, 0.001f);
        // A little lying snow is a dusting, whether or not more is falling.
        assertEquals(1f, wx(3, 100, 0, 0.01, 4, 5, 8).ground, 0.001f);
        // Two centimetres or more covers the ground, also under a clear sky the day after.
        assertEquals(2f, wx(75, 100, 3, 0.05, -4, 5, 8).ground, 0.001f);
        assertEquals(2f, wx(0, 0, 0, 0.12, -6, 5, 8).ground, 0.001f);
        assertEquals(0f, wx(0, 0, 0, 0.12, -6, 5, 8).snow, 0.001f);
        // With no depth and no temperature in the answer, falling snow is taken to stick.
        assertEquals(1f, wx(73, NA, NA, NA, Double.NaN, 0, NA).ground, 0.001f);
    }

    @Test
    public void everyLightGoesWithEveryWeather() {
        String[] lights = {"dawn", "day", "dusk", "night"};
        for (String light : lights) {
            for (Scenery.Weather w : Scenery.Weather.values()) {
                for (float ground = 0; ground <= 2; ground++) {
                    SceneState s = new SceneState().weather(w);
                    assertTrue(s.light(light));
                    s.ground = ground;
                    String what = light + " " + w + " " + ground;
                    assertEquals(what, 0xFF, s.skyTop() >>> 24);
                    assertEquals(what, 0xFF, s.skyHorizon() >>> 24);
                    for (float[] m : new float[][]{s.landLight(0f), s.landLight(s.mountainHaze()), s.cloudLight()}) {
                        assertEquals(what, 20, m.length);
                        for (float v : m) assertFalse(what, Float.isNaN(v) || Float.isInfinite(v));
                        assertEquals(what, 1f, m[18], 0f);
                    }
                    assertTrue(what, s.stars() >= 0f && s.stars() <= 1f);
                    assertTrue(what, (s.clockColor() >>> 24) >= 190);
                }
            }
        }
        // Night is darker than day, and an overcast noon is greyer than a clear one.
        SceneState noon = new SceneState().weather(Scenery.Weather.SUNNY), night = noon.copy(), grey = noon.copy();
        noon.light("day");
        night.light("night");
        grey.light("day");
        grey.cloud = 1f;
        assertTrue(luma(night.skyTop()) < luma(noon.skyTop()));
        assertTrue(night.landLight(0f)[0] < noon.landLight(0f)[0]);
        assertTrue(spread(grey.skyTop()) < spread(noon.skyTop()));
        // Stars only on a clear night; the mountains fade into rain.
        assertTrue(night.stars() > 0.9f);
        assertEquals(0f, noon.stars(), 0.001f);
        night.cloud = 1f;
        assertEquals(0f, night.stars(), 0.001f);
        SceneState pour = new SceneState().weather(Scenery.Weather.DOWNPOUR);
        assertTrue(pour.mountainHaze() > new SceneState().weather(Scenery.Weather.SUNNY).mountainHaze() + 0.3f);
    }

    @Test
    public void aSceneCanBeWrittenOut() {
        SceneState s = new SceneState();
        assertTrue(s.parse("light=dusk, cloud=0.5,rain=0.2,wind=0.8,ground=2,thunder=1,snow=x,bogus=3"));
        assertEquals(0.5f, s.cloud, 0f);
        assertEquals(0.2f, s.rain, 0f);
        assertEquals(0.8f, s.wind, 0f);
        assertEquals(2f, s.ground, 0f);
        assertEquals(0f, s.snow, 0f);
        assertTrue(s.thunder);
        assertTrue(s.warm > 0.9f && !s.morning);
        assertFalse(new SceneState().parse("cloud=7"));
        assertFalse(new SceneState().light("noonish"));
    }

    @Test
    public void aChangeFadesIn() {
        SceneState from = new SceneState().weather(Scenery.Weather.SUNNY), to = new SceneState().weather(Scenery.Weather.STORM);
        from.light("day");
        to.light("dusk");
        from.ease(to, 0.033f);
        assertTrue(from.rain > 0f && from.rain < 0.05f);
        assertFalse(from.near(to));
        for (int i = 0; i < 600; i++) from.ease(to, 0.033f);
        assertTrue(from.near(to));
        assertEquals(to.rain, from.rain, 0.01f);
    }

    @Test
    public void lightningIsRareAndBrief() {
        assertTrue(SceneState.FLASH_GAP_MIN_MS >= 60_000);
        assertTrue(SceneState.FLASH_GAP_MAX_MS > SceneState.FLASH_GAP_MIN_MS);
        // The brightest flash (0.42) and one flicker (0.24) fade in well under a second.
        assertTrue((0.42f + 0.24f) / SceneState.FLASH_FADE_PER_SECOND < 0.6f);
    }

    @Test
    public void theLayeredSceneHasItsPicturesAndItsClock() {
        java.io.File dir = new java.io.File("src/main/assets/layers");
        for (String name : new String[]{"mountains.webp", "land-bare.webp", "land-dusted.webp", "land-snow.webp",
                "sky-overcast.jpg", "sky-storm.jpg", "cloud-1.webp", "cloud-2.webp", "cloud-3.webp", "bolt-1.webp",
                "bolt-2.webp"}) {
            assertTrue(name, new java.io.File(dir, name).isFile());
        }
        assertEquals(Scenery.LAYERS, Scenery.mode(" Layers "));
        assertFalse(Scenery.hasCutout(Scenery.LAYERS));
        int[] clock = Scenery.clock(Scenery.LAYERS);
        // Under the tab row, bigger than any photo scene's clock, and reaching below where the row starts: its
        // lower part is behind the mountains.
        assertTrue(clock[0] >= 205);
        assertTrue(clock[1] > Scenery.clock(Scenery.FOG)[1]);
        assertTrue(Scenery.clockBottom(Scenery.LAYERS) > Scenery.LAYERS_ROW_TOP);
        assertEquals(490, Scenery.LAYERS_ROW_TOP);
    }

    @Test
    public void theStillPartsArePaintedOnlyWhenTheLookChanges() {
        SceneState a = new SceneState().weather(Scenery.Weather.PARTLY), b = a.copy();
        a.light("day");
        b.light("day");
        assertFalse(a.looksDifferent(b));
        // Wind moves the wheat and the clouds; it colours nothing.
        b.wind = 0.9f;
        assertFalse(a.looksDifferent(b));
        b.cloud += 0.01f;
        assertTrue(a.looksDifferent(b));
        b.set(a);
        b.ground = 0.02f;
        assertTrue(a.looksDifferent(b));
        b.set(a);
        b.thunder = true;
        assertTrue(a.looksDifferent(b));
        b.set(a);
        b.light("dusk");
        assertTrue(a.looksDifferent(b));
    }

    @Test
    public void aColourLitOnceMatchesTheFilter() {
        // No change through a plain matrix, and the same sums a colour filter would make through a real one.
        float[] plain = {1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0};
        assertEquals(0xFFD09C48, SceneState.lit(plain, 0xFFD09C48));
        float[] half = {0.5f, 0, 0, 0, 10, 0, 0.5f, 0, 0, 0, 0, 0, 2f, 0, 0, 0, 0, 0, 1, 0};
        assertEquals(0xFF724EFF & 0xFFFFFFFF, SceneState.lit(half, 0xFFD09CC8));
        SceneState night = new SceneState().weather(Scenery.Weather.SUNNY), noon = night.copy();
        night.light("night");
        noon.light("day");
        assertTrue(luma(SceneState.lit(night.landLight(0f), 0xFFD09C48)) < luma(SceneState.lit(noon.landLight(0f), 0xFFD09C48)));
    }

    @Test
    public void theMovingWheatIsAboutAHundredAndEightyStalks() {
        int n = 0;
        float lastY = 0, lastSize = 0;
        for (float[] row : SceneState.WHEAT_ROWS) {
            n += (int) row[2];
            // Nearer rows are lower on the screen and larger.
            assertTrue(row[0] > lastY && row[1] > lastSize);
            lastY = row[0];
            lastSize = row[1];
        }
        assertTrue(n >= 170 && n <= 190);
    }

    @Test
    public void theWheatTakesTheShadeTowardsTheDock() {
        // The same shade the land is painted with: none above the field, 0x38 behind Continue watching, 0x8C at
        // the bottom, and never lighter lower down.
        assertEquals(0f, SceneState.dockShade(0.3f), 0.0001f);
        assertEquals(0f, SceneState.dockShade(0.42f), 0.0001f);
        assertEquals(0x38 / 255f, SceneState.dockShade(0.62f), 0.0001f);
        assertEquals(0x8C / 255f, SceneState.dockShade(1f), 0.0001f);
        assertEquals(0x8C / 255f, SceneState.dockShade(1.2f), 0.0001f);
        float last = 0f;
        for (float y = 0f; y <= 1f; y += 0.02f) {
            assertTrue(SceneState.dockShade(y) >= last);
            last = SceneState.dockShade(y);
        }
        assertEquals(0xFFD09C48, SceneState.shaded(0xFFD09C48, 0f));
        assertEquals(0xFF684E24, SceneState.shaded(0xFFD09C48, 0.5f));
        assertEquals(0xFF000000, SceneState.shaded(0xFFD09C48, 1f));
    }

    @Test
    public void theSceneHoldsStillBrieflyWhenFocusMoves() {
        // Longer than a focus animation, short enough that the wheat is moving again before the next look at it.
        assertTrue(SceneState.FOCUS_PAUSE_MS >= 300 && SceneState.FOCUS_PAUSE_MS <= 700);
    }

    private static float luma(int c) {
        return 0.213f * ((c >> 16) & 0xFF) + 0.715f * ((c >> 8) & 0xFF) + 0.072f * (c & 0xFF);
    }

    private static int spread(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
    }
}
