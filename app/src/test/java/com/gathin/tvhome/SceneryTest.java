package com.gathin.tvhome;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SceneryTest {
    private static final int RISE = 7 * 60 + 30, SET = 16 * 60 + 5;

    @Test
    public void theSceneFollowsTheSun() {
        assertEquals(Scenery.NIGHT, Scenery.pick(3 * 60, RISE, SET, 0));
        assertEquals(Scenery.NIGHT, Scenery.pick(RISE - 31, RISE, SET, 0));
        assertEquals(Scenery.DAWN, Scenery.pick(RISE - 30, RISE, SET, 0));
        assertEquals(Scenery.DAWN, Scenery.pick(RISE + 59, RISE, SET, 0));
        assertEquals(Scenery.SUNNY, Scenery.pick(RISE + 60, RISE, SET, 0));
        assertEquals(Scenery.DAY, Scenery.pick(12 * 60, RISE, SET, 2));
        assertEquals(Scenery.GOLDEN, Scenery.pick(SET - 60, RISE, SET, 0));
        assertEquals(Scenery.GOLDEN, Scenery.pick(SET + 29, RISE, SET, 0));
        assertEquals(Scenery.NIGHT, Scenery.pick(SET + 30, RISE, SET, 0));
    }

    @Test
    public void theWeatherPicksTheDayScene() {
        int noon = 12 * 60;
        assertEquals(Scenery.SUNNY, Scenery.pick(noon, RISE, SET, 0));
        assertEquals(Scenery.DAY, Scenery.pick(noon, RISE, SET, 1));
        assertEquals(Scenery.CLOUDY, Scenery.pick(noon, RISE, SET, 3));
        assertEquals(Scenery.FOG, Scenery.pick(noon, RISE, SET, 45));
        assertEquals(Scenery.SPRINKLE, Scenery.pick(noon, RISE, SET, 53));
        assertEquals(Scenery.SPRINKLE, Scenery.pick(noon, RISE, SET, 61));
        assertEquals(Scenery.DOWNPOUR, Scenery.pick(noon, RISE, SET, 65));
        assertEquals(Scenery.DOWNPOUR, Scenery.pick(noon, RISE, SET, 82));
        assertEquals(Scenery.SNOW, Scenery.pick(noon, RISE, SET, 73));
        assertEquals(Scenery.THUNDERSTORM, Scenery.pick(noon, RISE, SET, 95));
        assertEquals(Scenery.DAY, Scenery.pick(noon, RISE, SET, -1));
        // Wind turns a dry day windy, not a wet one.
        assertEquals(Scenery.WINDY, Scenery.pick(noon, RISE, SET, Scenery.weather(1, 40)));
        assertEquals(Scenery.WINDY, Scenery.pick(noon, RISE, SET, Scenery.weather(3, 32)));
        assertEquals(Scenery.CLOUDY, Scenery.pick(noon, RISE, SET, Scenery.weather(3, 31.9)));
        assertEquals(Scenery.DOWNPOUR, Scenery.pick(noon, RISE, SET, Scenery.weather(65, 60)));
    }

    @Test
    public void nightAndLowSunKeepTheirSceneWhenItFits() {
        // Every weather picture is by day: at night the night scene stays, with the weather drawn over it.
        assertEquals(Scenery.NIGHT, Scenery.pick(23 * 60, RISE, SET, 65));
        assertEquals(Scenery.NIGHT, Scenery.pick(23 * 60, RISE, SET, 73));
        // Dawn and golden hour stay for a clear or windy sky, and give way to grey or wet weather.
        assertEquals(Scenery.DAWN, Scenery.pick(RISE + 10, RISE, SET, Scenery.weather(0, 40)));
        assertEquals(Scenery.CLOUDY, Scenery.pick(RISE + 10, RISE, SET, 3));
        assertEquals(Scenery.SNOW, Scenery.pick(SET - 10, RISE, SET, 71));
    }

    @Test
    public void eachWeatherHasItsMotion() {
        assertEquals(Scenery.Sky.SUN, Scenery.sky(Scenery.Weather.SUNNY, false));
        assertEquals(Scenery.Sky.STARS, Scenery.sky(Scenery.Weather.SUNNY, true));
        assertEquals(Scenery.Sky.CLOUDS, Scenery.sky(Scenery.Weather.PARTLY, false));
        assertEquals(Scenery.Sky.CLEAR, Scenery.sky(Scenery.Weather.CLOUDY, true));
        assertEquals(Scenery.Sky.DRIZZLE, Scenery.sky(Scenery.Weather.SPRINKLE, false));
        assertEquals(Scenery.Sky.RAIN, Scenery.sky(Scenery.Weather.DOWNPOUR, true));
        assertEquals(Scenery.Sky.STORM, Scenery.sky(Scenery.Weather.STORM, false));
        assertEquals(Scenery.Sky.SNOW, Scenery.sky(Scenery.Weather.SNOW, false));
        assertEquals(Scenery.Sky.WIND, Scenery.sky(Scenery.Weather.WINDY, false));
        assertEquals(Scenery.Sky.FOG, Scenery.sky(Scenery.Weather.FOG, false));
        assertEquals("Drizzle", Scenery.condition(53, 0));
        assertEquals("Showers", Scenery.condition(80, 0));
        assertEquals("Heavy rain", Scenery.condition(65, 0));
        assertEquals("Snow", Scenery.condition(71, 0));
        assertEquals("Cloudy", Scenery.condition(3, 0));
        assertEquals("Windy", Scenery.condition(2, 45));
        assertEquals("", Scenery.condition(-1, 0));
        // Each weather has its own picture.
        for (Scenery.Weather w : Scenery.Weather.values()) {
            assertTrue(w.name(), java.util.Arrays.asList(Scenery.ALL).contains(Scenery.sceneFor(w)));
        }
    }

    @Test
    public void onlyKnownChoicesAreKept() {
        assertEquals(Scenery.AUTO, Scenery.mode(null));
        assertEquals(Scenery.AUTO, Scenery.mode("beach"));
        assertEquals(Scenery.PLEX, Scenery.mode(" Plex "));
        assertEquals(Scenery.GOLDEN, Scenery.mode("golden"));
        assertEquals(Scenery.THUNDERSTORM, Scenery.mode("thunderstorm"));
        assertEquals(Scenery.DAY, Scenery.mode("water"));
    }

    @Test
    public void everyClockClearsTheContinueRow() {
        for (String scene : Scenery.ALL) {
            // Under the tab row (it ends near y 200), and 490 of 1080 leaves room for a 140 dp Continue
            // watching row and the dock.
            assertTrue(scene, Scenery.clockBottom(scene) <= 490);
            assertTrue(scene, Scenery.clock(scene)[0] >= 210);
        }
        assertArrayEquals(new int[]{215, 330, -1}, Scenery.clock(Scenery.FOG));
        assertTrue(Scenery.hasCutout(Scenery.DAY));
        assertTrue(Scenery.hasCutout(Scenery.NIGHT));
        assertFalse(Scenery.hasCutout(Scenery.DAWN));
        assertFalse(Scenery.hasCutout(Scenery.FOG));
        assertFalse(Scenery.darkGlass(Scenery.FOG));
    }

    @Test
    public void everySceneHasItsPictures() {
        java.io.File dir = new java.io.File("src/main/assets/scenes");
        assertTrue(dir.getAbsolutePath(), dir.isDirectory());
        for (String scene : Scenery.ALL) {
            assertTrue(scene, new java.io.File(dir, "scene-" + scene + ".jpg").isFile());
            assertTrue(scene, new java.io.File(dir, "scene-" + scene + "-glass.jpg").isFile());
            assertEquals(scene, Scenery.hasCutout(scene), new java.io.File(dir, "scene-" + scene + "-fg.webp").isFile());
        }
    }

    @Test
    public void driftNeverShowsTheEdge() {
        int w = 1920, h = 1080;
        boolean moved = false;
        for (long t = 0; t < 2 * 770_000L; t += 997) {
            float[] m = Scenery.drift(t, w, h);
            assertTrue(m[0] >= 1.029f && m[0] <= 1.051f);
            // Scaled about the centre, the picture overhangs (scale - 1) / 2 of its size on each side.
            assertTrue("x at " + t, Math.abs(m[1]) <= (m[0] - 1f) * w / 2f);
            assertTrue("y at " + t, Math.abs(m[2]) <= (m[0] - 1f) * h / 2f);
            if (Math.abs(m[1]) > 10) moved = true;
        }
        assertTrue(moved);
        // Slow: well under two pixels between steps a twelfth of a second apart.
        float[] a = Scenery.drift(40_000, w, h), b = Scenery.drift(40_083, w, h);
        assertTrue(Math.abs(a[1] - b[1]) < 2f && Math.abs(a[2] - b[2]) < 2f);
    }
}
