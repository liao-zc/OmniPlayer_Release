package com.omniplayer.movie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MovieSourceRefreshRequestTest {
    @Test fun globalRefreshRequiresExplicitAction() {
        assertEquals(
            MovieSourceRefreshRequest(sourceId = null),
            MovieSourceRefreshRequest.fromIntent(MovieSourceRefreshRequest.ACTION_REFRESH_ALL, null)
        )
        assertNull(MovieSourceRefreshRequest.fromIntent(null, null))
        assertNull(MovieSourceRefreshRequest.fromIntent("", null))
    }

    @Test fun singleSourceRefreshRequiresExplicitActionAndSourceId() {
        assertEquals(
            MovieSourceRefreshRequest("source-1"),
            MovieSourceRefreshRequest.fromIntent(MovieSourceRefreshRequest.ACTION_REFRESH_SOURCE, "source-1")
        )
        assertNull(MovieSourceRefreshRequest.fromIntent(MovieSourceRefreshRequest.ACTION_REFRESH_SOURCE, null))
        assertNull(MovieSourceRefreshRequest.fromIntent(MovieSourceRefreshRequest.ACTION_REFRESH_SOURCE, "  "))
        assertNull(MovieSourceRefreshRequest.fromIntent("com.omniplayer.movie.action.UNKNOWN", "source-1"))
    }
}
