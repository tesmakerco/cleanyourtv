package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ArtRedirectTest {
    private static final String BASE = "http://192.168.1.10:32400";
    private static final String SECRET = "super-secret-token";

    @Test public void sameHostRedirectDropsTheTokenParameter() {
        String location = BASE + "/photo/:/transcode?width=1280&X-Plex-Token=" + SECRET
                + "&url=%2Flibrary%2Fmetadata%2F1%2Fart%2F1";
        String next = ArtRedirect.sameHostTarget(BASE, location);
        assertEquals("/photo/:/transcode?width=1280&url=%2Flibrary%2Fmetadata%2F1%2Fart%2F1", next);
        assertFalse(next.contains(SECRET));
        assertFalse(next.toLowerCase().contains("x-plex-token"));
    }

    @Test public void anotherHostIsNotFollowed() {
        assertNull(ArtRedirect.sameHostTarget(BASE, "https://evil.example/a?X-Plex-Token=" + SECRET));
        assertNull(ArtRedirect.sameHostTarget(BASE, "http://192.168.1.10/photo"));
        assertNull(ArtRedirect.sameHostTarget(BASE, null));
    }

    @Test public void aTokenHiddenInsideAnotherParameterIsNotFollowed() {
        String location = BASE + "/photo?url=%2F%3FX-Plex-Token%3D" + SECRET;
        assertNull(ArtRedirect.sameHostTarget(BASE, location));
    }
}
