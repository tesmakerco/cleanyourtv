package com.gathin.tvhome;

/**
 * Keys while the art screensaver is up. Anything else is ignored here, not treated as "wake".
 * The numbers are android.view.KeyEvent's, so the JVM tests can see them. ClockActivity checks
 * them against the real constants when it loads on a device.
 */
final class ScreensaverKeys {
    static final int NONE = 0;
    static final int PREV = 1;
    static final int NEXT = 2;
    static final int INFO = 3;
    static final int EXIT = 4;
    static final int HOME = 5;

    /** android.view.KeyEvent.ACTION_UP */
    static final int ACTION_UP = 1;

    private ScreensaverKeys() {}

    static int action(int keyCode, int keyAction) {
        if (keyAction != ACTION_UP) return NONE;
        switch (keyCode) {
            case 21: return PREV;                 // KEYCODE_DPAD_LEFT
            case 22: return NEXT;                 // KEYCODE_DPAD_RIGHT
            case 19: return INFO;                 // KEYCODE_DPAD_UP
            case 20:                              // KEYCODE_DPAD_DOWN
            case 4:                               // KEYCODE_BACK
            case 111: return EXIT;                // KEYCODE_ESCAPE
            case 3: return HOME;                  // KEYCODE_HOME
            default: return NONE;                 // play, pause, seek, and the rest stay
        }
    }
}
