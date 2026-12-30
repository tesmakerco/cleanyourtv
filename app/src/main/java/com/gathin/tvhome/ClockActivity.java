package com.gathin.tvhome;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.List;

/**
 * The existing art screensaver. Home opens it after home_idle_clock_minutes, from Up on the top
 * row, or after the same wait on a quiet YouTube, Plezy, or Plex screen.
 * Left and right change the still. Up shows the title, year and the text Plex already had.
 * Down or Back leaves the screen that was underneath. Home returns Home.
 */
public class ClockActivity extends Activity {
    static final String EXTRA_AUTO = "com.gathin.tvhome.extra.ART_IDLE_AUTO";

    private static ClockActivity shown;

    static {
        // ScreensaverKeys is tested without the Android key class. These are that class's values.
        if (KeyEvent.KEYCODE_DPAD_UP != 19 || KeyEvent.KEYCODE_DPAD_DOWN != 20
                || KeyEvent.KEYCODE_DPAD_LEFT != 21 || KeyEvent.KEYCODE_DPAD_RIGHT != 22
                || KeyEvent.KEYCODE_BACK != 4 || KeyEvent.KEYCODE_HOME != 3
                || KeyEvent.KEYCODE_ESCAPE != 111 || KeyEvent.ACTION_UP != 1) {
            throw new AssertionError("screensaver key codes");
        }
    }

    private ClockScene scene;
    private ArtIdle art;
    private boolean auto;
    private boolean captionOn;

    /** Closes one that opened itself when playback starts again. A hand-opened one stays. */
    static void dismissAuto() {
        ClockActivity current = shown;
        if (current != null && current.auto) current.finish();
    }

    static boolean isUp() {
        return shown != null;
    }

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));   // locale
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.dream_clock);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE);
        auto = getIntent() != null && getIntent().getBooleanExtra(EXTRA_AUTO, false);
        List<ArtStill> stills = LibraryBackdrop.saved();
        if (!stills.isEmpty()) {
            showStills(stills, LibraryBackdrop.savedAt());
            return;
        }
        // Home may not have loaded a list yet. The clock stays up until the library art arrives.
        useWallpaper();
        new Thread(() -> {
            List<ArtStill> found = PlexClient.artwork(ClockActivity.this);
            runOnUiThread(() -> {
                if (isDestroyed() || art != null || found == null || found.isEmpty()) return;
                showStills(found, 0);
            });
        }, "plex-art").start();
    }

    private void showStills(List<ArtStill> stills, int at) {
        if (scene != null) {
            scene.stop();
            scene = null;
        }
        View content = findViewById(R.id.dreamContent);
        if (content != null) content.setVisibility(View.GONE);
        art = new ArtIdle(this, findViewById(R.id.dreamAmbient), findViewById(R.id.dreamNext),
                stills, at, new ArtIdle.Frame() {
                    @Override public void shown(ArtStill still) { if (captionOn) showCaption(still); }
                    @Override public void missed() { useWallpaper(); }
                });
        if (shown == this) art.start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        shown = this;
        PlayerIdle.artShowing(auto);
        if (art != null) art.start();
        else if (scene != null) scene.start();
    }

    @Override
    protected void onPause() {
        if (art != null) art.stop();
        else if (scene != null) scene.stop();
        super.onPause();
        finish();   // never left behind in the back stack
    }

    @Override
    protected void onDestroy() {
        if (shown == this) {
            shown = null;
            PlayerIdle.closed();
        }
        super.onDestroy();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int action = ScreensaverKeys.action(event.getKeyCode(), event.getAction());
        if (event.getAction() != KeyEvent.ACTION_UP) return true;
        switch (action) {
            case ScreensaverKeys.PREV:
                if (art != null) art.step(-1);
                return true;
            case ScreensaverKeys.NEXT:
                if (art != null) art.step(1);
                return true;
            case ScreensaverKeys.INFO:
                toggleCaption();
                return true;
            case ScreensaverKeys.EXIT:
                finish();
                return true;
            case ScreensaverKeys.HOME:
                goHome();
                return true;
            default:
                // Held here so a seek key does not reach the player under the still. It does not close it.
                return true;
        }
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        return true;
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void toggleCaption() {
        if (art == null) return;
        captionOn = !captionOn;
        if (!captionOn) {
            View box = findViewById(R.id.dreamCaption);
            if (box != null) box.setVisibility(View.GONE);
            return;
        }
        showCaption(art.current());
    }

    private void showCaption(ArtStill still) {
        View box = findViewById(R.id.dreamCaption);
        if (box == null) return;
        if (!captionOn || still == null) {
            box.setVisibility(View.GONE);
            return;
        }
        boolean any = fill(R.id.dreamTitle, still.title) | fill(R.id.dreamYear, still.year)
                | fill(R.id.dreamDetail, still.detail);
        box.setVisibility(any ? View.VISIBLE : View.GONE);
    }

    private boolean fill(int id, String text) {
        TextView view = findViewById(id);
        if (view == null) return false;
        boolean show = text != null && !text.isEmpty();
        view.setText(show ? text : "");
        view.setVisibility(show ? View.VISIBLE : View.GONE);
        return show;
    }

    /** No library still decoded. The clock and the theme wallpaper, as when Plex has no art. */
    private void useWallpaper() {
        if (scene != null || isFinishing() || isDestroyed()) return;
        ArtIdle closing = art;
        art = null;
        captionOn = false;
        if (closing != null) closing.stop();
        View caption = findViewById(R.id.dreamCaption);
        if (caption != null) caption.setVisibility(View.GONE);
        ImageView ambient = findViewById(R.id.dreamAmbient);
        if (ambient != null) {
            ambient.animate().cancel();
            ambient.setImageDrawable(null);
            ambient.setAlpha(1f);
        }
        ImageView next = findViewById(R.id.dreamNext);
        if (next != null) {
            next.animate().cancel();
            next.setImageDrawable(null);
            next.setAlpha(0f);
            next.setVisibility(View.GONE);
        }
        View content = findViewById(R.id.dreamContent);
        if (content != null) content.setVisibility(View.VISIBLE);
        scene = new ClockScene(getWindow().getDecorView());
        scene.useHomeWallpaper(this);
        if (shown == this) scene.start();
    }

    private void goHome() {
        startActivity(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .setPackage(getPackageName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
