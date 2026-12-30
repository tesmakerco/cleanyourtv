package com.gathin.tvhome;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PlexLibrariesTest {

    @Test public void filmAndSeriesLibrariesAreShown() {
        assertFalse(PlexLibraries.personal("tv.plex.agents.movie", "Movies"));
        assertFalse(PlexLibraries.personal("tv.plex.agents.series", "TV Shows"));
        assertFalse(PlexLibraries.personal("com.plexapp.agents.imdb", "Films"));
        assertFalse(PlexLibraries.personal("", ""));
        assertFalse(PlexLibraries.personal(null, null));
    }

    @Test public void aPersonalMediaLibraryIsLeftOutWhateverItIsCalled() {
        assertTrue(PlexLibraries.personal("com.plexapp.agents.none", "Home Videos"));
        assertTrue(PlexLibraries.personal("com.plexapp.agents.none", "Clips"));
        assertTrue(PlexLibraries.personal("tv.plex.agents.none", "Movies"));
    }

    @Test public void aHomeVideoLibraryOnAFilmAgentIsLeftOutByItsName() {
        assertTrue(PlexLibraries.personal("tv.plex.agents.movie", "Home Videos"));
        assertTrue(PlexLibraries.personal("tv.plex.agents.movie", "home-videos"));
        assertTrue(PlexLibraries.personal("tv.plex.agents.movie", "Our Home Movies"));
        assertTrue(PlexLibraries.personal("", "Family Videos"));
    }

    @Test public void anItemFromAPersonalLibraryIsKnownByItsGuid() {
        assertTrue(PlexLibraries.personalItem("com.plexapp.agents.none://c2f0?lang=xn"));
        assertTrue(PlexLibraries.personalItem("tv.plex.agents.none://77"));
        assertFalse(PlexLibraries.personalItem("plex://movie/5d776b5f"));
        assertFalse(PlexLibraries.personalItem("com.plexapp.agents.imdb://tt0113277?lang=en"));
        assertFalse(PlexLibraries.personalItem(""));
        assertFalse(PlexLibraries.personalItem(null));
    }
}
