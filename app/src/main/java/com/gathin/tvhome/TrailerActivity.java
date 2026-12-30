package com.gathin.tvhome;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Plays one trailer inside the launcher, in YouTube's embedded player on the no-cookie host.
 *
 * It is not the YouTube app and it is not signed in, so the trailer does not land in anyone's watch
 * history, and whatever the YouTube app was doing is left alone. Cookies are refused and site storage
 * is cleared when it closes. Select or Play/Pause pauses, Left and Right skip ten seconds, Back closes.
 * Subtitles start off. Down (or Up, Menu or the remote's CC key) shows a small Subtitles button at the
 * top left; Select on it turns them on or off, and the choice is kept for the next trailer.
 * It closes by itself at the end. A video that refuses to be embedded, or a player that has not started
 * after a short wait, falls back to the YouTube app the way trailers opened before.
 */
public class TrailerActivity extends Activity {

    static final String EXTRA_KEY = "key";
    private static final long START_WAIT_MS = 12_000;
    private static final long BAR_MS = 5_000;
    static final String PREFS = "trailer";
    static final String CAPTIONS_KEY = "captions";

    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView web;
    private String key;
    private boolean started;
    private boolean handedOff;
    private boolean captions;
    /** Caption tracks YouTube listed, or -1 before it said; only known while the captions module is loaded. */
    private int trackCount = -1;
    private LinearLayout bar;
    private TextView ccButton;
    private TextView hint;
    private final Runnable hideBar = this::hideBar;

    static boolean validKey(String key) {
        return key != null && key.matches("[A-Za-z0-9_-]{11}");
    }

    /**
     * The page the player runs in. The key is checked before it is put into the markup.
     *
     * Captions: cc_load_policy only forces them on, so off is done through the player API as well. While
     * they are wanted off, every time YouTube loads its captions module (onApiChange) the track is cleared
     * and the captions and cc modules are unloaded again. cc(true) loads the module and picks an English
     * track, or the first one. Subtitles that are part of the picture itself cannot be turned off here.
     */
    static String page(String key, boolean captions) {
        if (!validKey(key)) return null;
        return "<!doctype html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}"
                + "#p{position:absolute;top:0;left:0;width:100%;height:100%}</style></head>"
                + "<body><div id=\"p\"></div>"
                + "<script src=\"https://www.youtube.com/iframe_api\"></script><script>"
                + "var player,want=" + captions + ";function onYouTubeIframeAPIReady(){player=new YT.Player('p',{"
                + "width:'100%',height:'100%',videoId:'" + key + "',host:'https://www.youtube-nocookie.com',"
                + "playerVars:{autoplay:1,controls:0,rel:0,playsinline:1,fs:0,iv_load_policy:3,disablekb:1,"
                + "cc_load_policy:" + (captions ? 1 : 0) + "},"
                + "events:{onReady:function(e){if(!want)ccOff();e.target.playVideo();},"
                + "onApiChange:function(){if(want)ccTrack();else ccOff();report();},"
                + "onStateChange:function(e){if(e.data==1){if(!want)ccOff();App.playing();}if(e.data==0)App.ended();},"
                + "onError:function(e){App.failed(e.data);}}});}"
                + "function ccOff(){if(!player||!player.setOption)return;"
                + "try{player.setOption('captions','track',{});}catch(x){}"
                + "try{player.unloadModule('captions');}catch(x){}try{player.unloadModule('cc');}catch(x){}}"
                + "function tracks(){try{return player.getOption('captions','tracklist')||[];}catch(x){return [];}}"
                + "function ccTrack(){var l=tracks(),t=null;for(var i=0;i<l.length;i++)"
                + "if((l[i].languageCode||'').indexOf('en')==0){t=l[i];break;}if(!t&&l.length)t=l[0];"
                + "if(t)try{player.setOption('captions','track',{languageCode:t.languageCode});}catch(x){}}"
                + "function cc(on){want=on;if(!player||!player.setOption)return;"
                + "if(on){try{player.loadModule('captions');}catch(x){}ccTrack();}else ccOff();report();}"
                + "function report(){App.captions(want,tracks().length);}"
                + "function toggle(){if(!player||!player.getPlayerState)return;"
                + "if(player.getPlayerState()==1)player.pauseVideo();else player.playVideo();}"
                + "function skip(s){if(!player||!player.getCurrentTime)return;"
                + "player.seekTo(Math.max(0,player.getCurrentTime()+s),true);}"
                + "</script></body></html>";
    }

    /** Trailers start with subtitles off unless they were last turned on here. */
    static boolean captionsWanted(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(CAPTIONS_KEY, false);
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        key = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_KEY);
        captions = captionsWanted(this);
        String html = page(key, captions);
        if (html == null) {
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
        try {
            CookieManager.getInstance().setAcceptCookie(false);
            web = new WebView(this);
        } catch (RuntimeException noWebView) {
            // No WebView on this set, or it is mid-update.
            handOff();
            return;
        }
        web.setBackgroundColor(Color.BLACK);
        web.setFocusable(false);
        web.setFocusableInTouchMode(false);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setGeolocationEnabled(false);
        settings.setSaveFormData(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        web.addJavascriptInterface(new Bridge(), "App");
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        addBar(root);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.requestFocus();
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        web.loadDataWithBaseURL("https://www.youtube-nocookie.com/", html, "text/html", "utf-8", null);
        main.postDelayed(() -> {
            if (!started) handOff();
        }, START_WAIT_MS);
    }

    /** The embedded player could not play this one: open it in the YouTube app, as before. */
    private void handOff() {
        if (handedOff || isFinishing()) return;
        handedOff = true;
        SeerrDetail.openTrailerInYouTube(this, key);
        finish();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (web == null) return super.dispatchKeyEvent(event);
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = down && event.getRepeatCount() == 0;
        boolean barShown = bar != null && bar.getVisibility() == View.VISIBLE;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (first) {
                    if (barShown) setCaptions(!captions);
                    else web.evaluateJavascript("toggle()", null);
                }
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (first) web.evaluateJavascript("toggle()", null);
                return true;
            case KeyEvent.KEYCODE_CAPTIONS:
                if (first) setCaptions(!captions);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                if (down) web.evaluateJavascript("skip(-10)", null);
                if (barShown) showBar();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (down) web.evaluateJavascript("skip(10)", null);
                if (barShown) showBar();
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (first) {
                    if (barShown) hideBar();
                    else showBar();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_MENU:
                if (first) showBar();
                return true;
            case KeyEvent.KEYCODE_BACK:
                // Back hides the subtitle bar first, then closes the trailer.
                if (barShown) {
                    if (event.getAction() == KeyEvent.ACTION_UP) hideBar();
                    return true;
                }
                return super.dispatchKeyEvent(event);
            default:
                return super.dispatchKeyEvent(event);
        }
    }

    /** The subtitle bar: one pill button and a hint, top left, over the video. */
    private void addBar(FrameLayout root) {
        float d = getResources().getDisplayMetrics().density;
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setVisibility(View.GONE);
        ccButton = new TextView(this);
        ccButton.setTextSize(16);
        ccButton.setTypeface(UiFont.get(this, R.string.font_medium));
        ccButton.setPadding((int) (18 * d), (int) (9 * d), (int) (18 * d), (int) (9 * d));
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(24 * d);
        pill.setColor(0xF2FFFFFF);
        ccButton.setBackground(pill);
        ccButton.setTextColor(0xFF101010);
        bar.addView(ccButton);
        hint = new TextView(this);
        hint.setTextSize(14);
        hint.setTextColor(0xCCFFFFFF);
        hint.setShadowLayer(6 * d, 0, 0, 0xCC000000);
        hint.setText(R.string.trailer_cc_hint);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.leftMargin = (int) (16 * d);
        bar.addView(hint, hintLp);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        // Top left, so it never sits on the captions it controls.
        lp.leftMargin = (int) (48 * d);
        lp.topMargin = (int) (36 * d);
        root.addView(bar, lp);
        labelBar();
    }

    private void labelBar() {
        if (ccButton == null) return;
        ccButton.setText(captions ? R.string.trailer_cc_on : R.string.trailer_cc_off);
        if (captions && trackCount == 0) hint.setText(R.string.trailer_cc_none);
        else hint.setText(R.string.trailer_cc_hint);
    }

    private void showBar() {
        if (bar == null) return;
        labelBar();
        bar.setVisibility(View.VISIBLE);
        main.removeCallbacks(hideBar);
        main.postDelayed(hideBar, BAR_MS);
    }

    private void hideBar() {
        main.removeCallbacks(hideBar);
        if (bar != null) bar.setVisibility(View.GONE);
    }

    private void setCaptions(boolean on) {
        captions = on;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(CAPTIONS_KEY, on).apply();
        if (web != null) web.evaluateJavascript(on ? "cc(true)" : "cc(false)", null);
        showBar();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Home, or another app coming forward: a trailer does not keep playing behind it.
        if (!isFinishing()) finish();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (web != null) {
            ViewGroup parent = (ViewGroup) web.getParent();
            if (parent != null) parent.removeView(web);
            web.loadUrl("about:blank");
            web.clearHistory();
            web.clearCache(false);
            web.removeJavascriptInterface("App");
            web.destroy();
            web = null;
            try {
                WebStorage.getInstance().deleteAllData();
                CookieManager.getInstance().removeAllCookies(null);
            } catch (RuntimeException ignored) {
                // Nothing was kept in the first place.
            }
        }
        super.onDestroy();
    }

    private final class Bridge {
        @JavascriptInterface
        public void playing() {
            main.post(() -> started = true);
        }

        @JavascriptInterface
        public void ended() {
            main.post(TrailerActivity.this::finish);
        }

        @JavascriptInterface
        public void captions(boolean on, int tracks) {
            main.post(() -> {
                if (on == captions) trackCount = tracks;
                if (bar != null && bar.getVisibility() == View.VISIBLE) labelBar();
            });
        }

        @JavascriptInterface
        public void failed(int code) {
            main.post(TrailerActivity.this::handOff);
        }
    }

    static Intent intent(Activity from, String key) {
        return new Intent(from, TrailerActivity.class).putExtra(EXTRA_KEY, key);
    }
}
