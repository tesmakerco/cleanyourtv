package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ScreensaverKeysTest {
    @Test public void directionsBrowseInfoAndLeave() {
        assertEquals(ScreensaverKeys.PREV, ScreensaverKeys.action(21, ScreensaverKeys.ACTION_UP));
        assertEquals(ScreensaverKeys.NEXT, ScreensaverKeys.action(22, ScreensaverKeys.ACTION_UP));
        assertEquals(ScreensaverKeys.INFO, ScreensaverKeys.action(19, ScreensaverKeys.ACTION_UP));
        assertEquals(ScreensaverKeys.EXIT, ScreensaverKeys.action(20, ScreensaverKeys.ACTION_UP));
        assertEquals(ScreensaverKeys.EXIT, ScreensaverKeys.action(4, ScreensaverKeys.ACTION_UP));
        assertEquals(ScreensaverKeys.EXIT, ScreensaverKeys.action(111, ScreensaverKeys.ACTION_UP));
        assertEquals(ScreensaverKeys.HOME, ScreensaverKeys.action(3, ScreensaverKeys.ACTION_UP));
    }

    @Test public void seekAndOtherKeysDoNotDismiss() {
        assertEquals(ScreensaverKeys.NONE, ScreensaverKeys.action(85, ScreensaverKeys.ACTION_UP));
        assertEquals(ScreensaverKeys.NONE, ScreensaverKeys.action(89, ScreensaverKeys.ACTION_UP));
        assertEquals(ScreensaverKeys.NONE, ScreensaverKeys.action(90, ScreensaverKeys.ACTION_UP));
        assertEquals(ScreensaverKeys.NONE, ScreensaverKeys.action(23, ScreensaverKeys.ACTION_UP));
        assertEquals(ScreensaverKeys.NONE, ScreensaverKeys.action(19, 0));
    }
}
