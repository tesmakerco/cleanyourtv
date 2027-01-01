package com.gathin.tvhome;

import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.assertEquals;

/** Turkish lower-cases I to a letter no address can hold, so a typed address must not follow the TV's language. */
public class UrlCaseTest {
    @Test public void addressIgnoresTheLanguage() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            assertEquals("https://media.example.com", String.valueOf(SeerrUrl.parse("https://MEDIA.EXAMPLE.COM")));
            assertEquals("https://mini.example.com", String.valueOf(HaUrl.parse("HTTPS://MINI.EXAMPLE.COM")));
        } finally {
            Locale.setDefault(before);
        }
    }
}
