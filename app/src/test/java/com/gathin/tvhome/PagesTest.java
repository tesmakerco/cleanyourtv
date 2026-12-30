package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import org.junit.Test;

/** The sums behind the Seerr pages: where an arrow goes, where a page and a row rest, and who made a title. */
public class PagesTest {
    private static final int L = KeyEvent.KEYCODE_DPAD_LEFT, R = KeyEvent.KEYCODE_DPAD_RIGHT;
    private static final int U = KeyEvent.KEYCODE_DPAD_UP, D = KeyEvent.KEYCODE_DPAD_DOWN;

    @Test
    public void aRowStopsAtItsEndsAndIsLeftUpAndDown() {
        assertEquals(0, FocusDeck.step(0, 3, 0, L));
        assertEquals(1, FocusDeck.step(0, 3, 0, R));
        assertEquals(2, FocusDeck.step(2, 3, 0, R));
        assertEquals(FocusDeck.UP, FocusDeck.step(1, 3, 0, U));
        assertEquals(FocusDeck.DOWN, FocusDeck.step(1, 3, 0, D));
    }

    @Test
    public void aGridKeepsTheColumn() {
        assertEquals(8, FocusDeck.step(1, 17, 7, D));
        assertEquals(1, FocusDeck.step(8, 17, 7, U));
        assertEquals(FocusDeck.UP, FocusDeck.step(6, 17, 7, U));
        // Left and right do not run on to the next line.
        assertEquals(7, FocusDeck.step(7, 17, 7, L));
        assertEquals(6, FocusDeck.step(6, 17, 7, R));
    }

    @Test
    public void aShortLastLineIsStillReached() {
        // 17 tiles: the last line holds 14, 15 and 16.
        assertEquals(16, FocusDeck.step(12, 17, 7, D));
        assertEquals(FocusDeck.DOWN, FocusDeck.step(15, 17, 7, D));
        assertEquals(FocusDeck.DOWN, FocusDeck.step(3, 7, 7, D));
        assertEquals(16, FocusDeck.step(16, 17, 7, R));
    }

    @Test
    public void thePageStaysAtItsTopWhileTheBlockFits() {
        assertEquals(0, PageScroll.rest(300, 200, 540, 1400, 28));
        assertEquals(472, PageScroll.rest(500, 200, 540, 1400, 28));
        assertEquals(860, PageScroll.rest(1300, 90, 540, 1400, 28));
        assertEquals(0, PageScroll.rest(10, 700, 540, 720, 28));
    }

    @Test
    public void theFocusedPosterLeadsTheRowUntilTheEnd() {
        // 20 posters of 104 with 14 between them, in 884.
        assertEquals(0, DiscoverPage.shift(0, 20, 118, 14, 884));
        assertEquals(354, DiscoverPage.shift(3, 20, 118, 14, 884));
        assertEquals(20 * 118 - 14 - 884, DiscoverPage.shift(19, 20, 118, 14, 884));
        assertEquals(0, DiscoverPage.shift(4, 5, 118, 14, 884));
    }

    @Test
    public void aWriterDirectorIsOneCardWithBothJobs() {
        Crew crew = new Crew();
        crew.add(1, "Ann", "Screenplay", null);
        crew.add(2, "Bo", "Writer", "/b.jpg");
        crew.add(1, "Ann", "Director", null);
        crew.add(1, "Ann", "Writer", null);
        crew.add(3, "Cy", "Original Music Composer", null);
        assertEquals(3, crew.list().size());
        assertEquals("Ann", crew.list().get(0).name);
        assertEquals("Director, Writer", crew.list().get(0).jobs);
        assertEquals("Bo", crew.list().get(1).name);
        assertEquals("Music", crew.list().get(2).jobs);
        assertTrue(crew.led());
    }

    @Test
    public void crewLeavesOutOtherJobsAndPeopleWithNoPage() {
        Crew crew = new Crew();
        crew.add(4, "Di", "Gaffer", null);
        crew.add(0, "Ed", "Director", null);
        crew.add(5, " ", "Director", null);
        crew.add(6, null, "Director", null);
        assertFalse(crew.led());
        for (int i = 10; i < 16; i++) crew.add(i, "Person " + i, "Director", null);
        assertEquals(3, crew.list().size());
    }
}
