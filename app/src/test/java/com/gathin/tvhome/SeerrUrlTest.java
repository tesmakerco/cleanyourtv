package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class SeerrUrlTest {
    @Test
    public void addresses() {
        assertNotNull(SeerrUrl.parse("http://192.168.1.10:5055"));
        assertNotNull(SeerrUrl.parse("http://100.64.0.1:5055/"));
        assertNotNull(SeerrUrl.parse("https://seerr.example.ts.net"));
        assertNotNull(SeerrUrl.parse("https://seerr.example.com:5055"));
        assertNull(SeerrUrl.parse("http://seerr.example.com:5055"));
        assertNull(SeerrUrl.parse("http://192.168.1.10"));
        assertNull(SeerrUrl.parse("https://192.168.1.10:5055"));
        assertNull(SeerrUrl.parse("http://192.168.1.10:5055/api"));
        assertNull(SeerrUrl.parse("http://user:pass@192.168.1.10:5055"));
        assertNull(SeerrUrl.parse(""));
        assertNull(SeerrUrl.parse(null));
    }

    @Test
    public void searchPhrases() {
        assertEquals("2001%20space%20odyssey", SeerrUrl.query("2001 space odyssey"));
        assertEquals("2001%3A%20A%20Space%20Odyssey", SeerrUrl.query(" 2001: A Space Odyssey "));
        assertEquals("Am%C3%A9lie", SeerrUrl.query("Am\u00e9lie"));
        assertEquals("rock%20%26%20roll%2B", SeerrUrl.query("rock & roll+"));
        assertEquals("", SeerrUrl.query(null));
    }
}
