package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class PlexLinkTest {

    private static final String SERVER = "0123456789abcdef0123456789abcdef01234567";

    @Test
    public void movieAndEpisodeUseTheItemForm() {
        assertEquals("plex://libraries/" + SERVER + "/unmatched/%2Flibrary%2Fmetadata%2F3494",
                PlexLink.build(SERVER, "3494", false));
    }

    @Test
    public void showAddsTheTvSegment() {
        assertEquals("plex://libraries/" + SERVER + "/unmatched/tv/%2Flibrary%2Fmetadata%2F1465",
                PlexLink.build(SERVER, "1465", true));
    }

    @Test
    public void refusesAnythingOutOfShape() {
        assertNull(PlexLink.build("", "1", false));
        assertNull(PlexLink.build(SERVER, "", false));
        assertNull(PlexLink.build(SERVER, "12a", false));
        assertNull(PlexLink.build("bad/server", "12", false));
        assertNull(PlexLink.build(null, "12", false));
    }

    @Test
    public void aHomeRowTitleUsesItsMarkKey() {
        SeerrClient.Hit movie = new SeerrClient.Hit(0, "movie", "A film", "2020", 5);
        movie.plexType = "movie";
        movie.markKey = "4242";
        assertEquals("4242", PlexLink.ownKey(movie));
        SeerrClient.Hit show = new SeerrClient.Hit(0, "tv", "A show", "", 5);
        show.plexType = "show";
        show.markKey = "77";
        assertEquals("77", PlexLink.ownKey(show));
    }

    @Test
    public void playKeyWinsAndSeerrTitlesHaveNone() {
        SeerrClient.Hit episode = new SeerrClient.Hit(0, "tv", "A show", "", 5);
        episode.plexType = "episode";
        episode.playKey = "900";
        episode.markKey = "77";
        assertEquals("900", PlexLink.ownKey(episode));
        assertEquals("", PlexLink.ownKey(new SeerrClient.Hit(62, "movie", "A film", "1968", 5)));
    }
}
