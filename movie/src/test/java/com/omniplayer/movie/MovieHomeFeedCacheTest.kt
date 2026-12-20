package com.omniplayer.movie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MovieHomeFeedCacheTest {
    @Test fun cachesHomeResponsePerSourceIncludingEmptyResponses() {
        val source = MovieSource("first", "First", "https://first.example/config")
        val otherSource = MovieSource("second", "Second", "https://second.example/config")
        val item = MovieItem("movie-1", "Movie", "", source.name, source.url)
        val snapshot = MovieHomeFeedSnapshot(listOf(item))

        MovieHomeFeedCache.put(source, snapshot)

        assertEquals(snapshot, MovieHomeFeedCache.get(source))
        assertNull(MovieHomeFeedCache.get(otherSource))

        val emptySnapshot = MovieHomeFeedSnapshot(emptyList(), "No recommendations")
        MovieHomeFeedCache.put(otherSource, emptySnapshot)
        assertEquals(emptySnapshot, MovieHomeFeedCache.get(otherSource))
    }

    @Test fun manualRefreshCanReplaceCachedHomeResponse() {
        val source = MovieSource("replace", "Replace", "https://replace.example/config")
        val oldSnapshot = MovieHomeFeedSnapshot(emptyList(), "Temporary error")
        val refreshedSnapshot = MovieHomeFeedSnapshot(
            listOf(MovieItem("movie-2", "Updated", "", source.name, source.url))
        )
        MovieHomeFeedCache.put(source, oldSnapshot)

        MovieHomeFeedCache.put(source, refreshedSnapshot)

        assertEquals(refreshedSnapshot, MovieHomeFeedCache.get(source))
    }
}
