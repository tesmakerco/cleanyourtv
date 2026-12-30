package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class PlexArtworkTest {

    @Test public void stillUsesRealFieldsAndDropsAnythingElse() {
        MapMeta meta = new MapMeta()
                .put("art", "/library/metadata/12/art/12")
                .put("title", "Heat")
                .put("summary", "A thief and a cop.")
                .put("tagline", "Ignore me")
                .put("studio", "Warner")
                .put("trivia", "won an oscar")
                .put("X-Plex-Token", "super-secret-token")
                .year(1995)
                .genres("Drama", "Crime");
        ArtStill still = PlexArtwork.still(meta);
        assertEquals("/library/metadata/12/art/12", still.path);
        assertEquals("Heat", still.title);
        assertEquals("1995", still.year);
        assertEquals("A thief and a cop.", still.detail);
        assertFalse(still.detail.contains("super-secret-token"));
        assertFalse(still.detail.toLowerCase().contains("oscar"));
        assertFalse(still.title.contains("super-secret-token"));
    }

    @Test public void emptySummaryFallsThroughToTheTaglineThenToRealFields() {
        MapMeta tagline = new MapMeta()
                .put("art", "/library/metadata/4/art/4")
                .put("title", "Alien")
                .put("originallyAvailableAt", "1979-05-25")
                .put("tagline", "In space no one can hear you scream.");
        ArtStill fromTag = PlexArtwork.still(tagline);
        assertEquals("1979", fromTag.year);
        assertEquals("In space no one can hear you scream.", fromTag.detail);

        MapMeta fields = new MapMeta()
                .put("art", "/library/metadata/5/art/5")
                .put("title", "")
                .put("studio", "A24")
                .put("contentRating", "R")
                .genres("Drama");
        ArtStill fromFields = PlexArtwork.still(fields);
        assertEquals("", fromFields.title);
        assertEquals("A24 · R · Drama", fromFields.detail);
    }

    @Test public void aRouteThatIsNotArtIsDropped() {
        MapMeta thumb = new MapMeta()
                .put("title", "Heat")
                .put("art", "/library/metadata/1/thumb/1?x=1");
        assertNull(PlexArtwork.still(thumb));
        assertNull(PlexArtwork.still((PlexArtwork.Fields) null));
        assertNull(PlexArtwork.still((org.json.JSONObject) null));
    }

    /** The field names PlexArtwork.still asks for. Extra keys are ignored. */
    private static final class MapMeta implements PlexArtwork.Fields {
        private final Map<String, String> text = new HashMap<>();
        private final Map<String, Integer> numbers = new HashMap<>();
        private final List<String> genres = new ArrayList<>();

        MapMeta put(String key, String value) {
            text.put(key, value);
            return this;
        }

        MapMeta year(int year) {
            numbers.put("year", year);
            return this;
        }

        MapMeta genres(String... tags) {
            genres.addAll(Arrays.asList(tags));
            return this;
        }

        @Override public String text(String key) {
            return text.containsKey(key) ? text.get(key) : "";
        }

        @Override public int number(String key) {
            return numbers.containsKey(key) ? numbers.get(key) : 0;
        }

        @Override public List<String> tags(String arrayKey, String field) {
            if (!"Genre".equals(arrayKey) || !"tag".equals(field)) return Collections.emptyList();
            return genres;
        }
    }
}
