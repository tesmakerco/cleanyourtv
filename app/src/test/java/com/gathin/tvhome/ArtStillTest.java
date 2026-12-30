package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class ArtStillTest {

    @Test public void summaryIsUsedAndOtherFieldsAreNotMixedIn() {
        String detail = ArtStill.detailOf("A thief and a cop.", "Ignore this tagline.", "Warner", "R",
                Arrays.asList("Drama", "Crime"));
        assertEquals("A thief and a cop.", detail);
        assertFalse(detail.contains("Warner"));
        assertFalse(detail.contains("Oscar"));
    }

    @Test public void taglineIsUsedOnlyWhenTheSummaryIsEmpty() {
        assertEquals("Don't let go.", ArtStill.detailOf("  ", "Don't let go.", "A24", "PG-13", null));
    }

    @Test public void leftoverFieldsAreJoinedWithoutAddedWords() {
        String detail = ArtStill.detailOf(null, "", "A24", "R", Arrays.asList("Drama", "Crime", "Thriller", "Extra"));
        assertEquals("A24 · R · Drama, Crime, Thriller", detail);
        assertFalse(detail.contains("From"));
        assertFalse(detail.contains("filmed"));
        assertFalse(detail.toLowerCase().contains("oscar"));
    }

    @Test public void nothingRealLeavesTheDetailEmpty() {
        assertEquals("", ArtStill.detailOf(null, "  ", "", null, Collections.emptyList()));
    }

    @Test public void summaryNewlinesCollapseAndALongOneStopsOnAWord() {
        assertEquals("Line one line two.", ArtStill.detailOf("Line one\nline two.", "", "", "", null));
        StringBuilder raw = new StringBuilder();
        for (int i = 0; i < 80; i++) raw.append("word ");
        raw.append("TAILWORD");
        String clipped = ArtStill.detailOf(raw.toString(), "tagline that must not appear", "", "", null);
        assertTrue(clipped.length() <= 280);
        assertFalse(clipped.contains("TAILWORD"));
        assertFalse(clipped.contains("tagline"));
    }

    @Test public void yearComesFromTheYearOrTheReleaseDateOnly() {
        assertEquals("1995", ArtStill.yearOf(1995, "1888-01-01"));
        assertEquals("1999", ArtStill.yearOf(0, "1999-05-01"));
        assertEquals("", ArtStill.yearOf(0, ""));
        assertEquals("", ArtStill.yearOf(1800, ""));
        assertEquals("", ArtStill.yearOf(0, "May 1999"));
    }

    @Test public void artRoutesStayOnLibraryPaths() {
        assertTrue(ArtStill.artPath("/library/metadata/12/art/12"));
        assertFalse(ArtStill.artPath("/library/metadata/12/art/12?X-Plex-Token=secret"));
        assertFalse(ArtStill.artPath("/library/../etc/passwd"));
        assertFalse(ArtStill.artPath("http://192.168.1.10:32400/photo"));
        assertFalse(ArtStill.artPath(null));
    }
}
