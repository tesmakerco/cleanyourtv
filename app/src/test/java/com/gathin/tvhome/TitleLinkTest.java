package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class TitleLinkTest {

    @Test
    public void movieAndShowLinksParse() {
        TitleLink movie = TitleLink.parse("tvhome://title/movie/62");
        assertNotNull(movie);
        assertEquals("movie", movie.type);
        assertEquals(62, movie.id);
        TitleLink show = TitleLink.parse("tvhome://title/tv/1399");
        assertNotNull(show);
        assertEquals("tv", show.type);
        assertEquals(1399, show.id);
    }

    @Test
    public void anythingElseIsRefused() {
        String[] bad = {
                null, "", "tvhome://title/movie/", "tvhome://title/movie/0", "tvhome://title/movie/062",
                "tvhome://title/movie/62/", "tvhome://title/movie/62?x=1", "tvhome://title/movie/62#x",
                "tvhome://title/person/62", "tvhome://title/movie/-1", "tvhome://title/movie/6a",
                "tvhome://title/movie/1234567890", "tvhome://other/movie/62", "TVHOME://title/movie/62",
                "tvhome://title/movie/62 ", "http://title/movie/62", "tvhome://title/movie/62/../../x",
                "tvhome://title/tv/%31", "tvhome://user@title/movie/62",
        };
        for (String uri : bad) assertNull(uri, TitleLink.parse(uri));
    }

    @Test
    public void extrasGetTheSameCheck() {
        assertNotNull(TitleLink.of("tv", 5));
        assertNull(TitleLink.of("person", 5));
        assertNull(TitleLink.of(null, 5));
        assertNull(TitleLink.of("movie", 0));
        assertNull(TitleLink.of("movie", -3));
    }
}
