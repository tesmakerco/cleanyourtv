package com.gathin.tvhome;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TrailerActivityTest {

    @Test
    public void onlyAnElevenCharacterKeyIsAccepted() {
        assertTrue(TrailerActivity.validKey("oR_e9y-bka0"));
        assertFalse(TrailerActivity.validKey("oR_e9y-bka"));
        assertFalse(TrailerActivity.validKey("oR_e9y-bka0x"));
        assertFalse(TrailerActivity.validKey("oR_e9y'bka0"));
        assertFalse(TrailerActivity.validKey(null));
    }

    @Test
    public void thePageUsesTheNoCookieHostAndRefusesABadKey() {
        String page = TrailerActivity.page("oR_e9y-bka0", false);
        assertNotNull(page);
        assertTrue(page.contains("videoId:'oR_e9y-bka0'"));
        assertTrue(page.contains("https://www.youtube-nocookie.com"));
        assertNull(TrailerActivity.page("');alert(1);//", false));
    }

    @Test
    public void trailersStartWithCaptionsOffAndUnloadTheCaptionsModule() {
        String page = TrailerActivity.page("oR_e9y-bka0", false);
        assertTrue(page.contains("cc_load_policy:0"));
        assertTrue(page.contains("want=false"));
        assertTrue(page.contains("unloadModule('captions')"));
        assertTrue(page.contains("unloadModule('cc')"));
        assertTrue(page.contains("setOption('captions','track',{})"));
        // The captions module can load after the player is ready: onApiChange clears it again.
        assertTrue(page.contains("onApiChange:function(){if(want)ccTrack();else ccOff();"));
    }

    @Test
    public void captionsCanBeAskedForAndSwitchedFromTheRemote() {
        String page = TrailerActivity.page("oR_e9y-bka0", true);
        assertTrue(page.contains("cc_load_policy:1"));
        assertTrue(page.contains("want=true"));
        assertTrue(page.contains("function cc(on)"));
        assertTrue(page.contains("loadModule('captions')"));
    }
}
