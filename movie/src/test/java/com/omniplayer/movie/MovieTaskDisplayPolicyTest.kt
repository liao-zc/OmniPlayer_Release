package com.omniplayer.movie

import org.junit.Assert.assertEquals
import org.junit.Test

class MovieTaskDisplayPolicyTest {
    @Test
    fun omitsGenericEpisodeLabelFromTaskTitle() {
        assertEquals("Avatar", MovieTaskDisplayPolicy.title("\u6b63\u7247", "Avatar"))
    }

    @Test
    fun keepsNamedEpisodeInTaskTitle() {
        assertEquals("Episode 2 · Avatar", MovieTaskDisplayPolicy.title("Episode 2", "Avatar"))
    }

    @Test
    fun removesGenericEpisodeLabelFromPreviouslySavedTitles() {
        assertEquals("Avatar", MovieTaskDisplayPolicy.cleanStoredTitle("正片 · Avatar"))
        assertEquals("Avatar", MovieTaskDisplayPolicy.cleanStoredTitle("正片 Avatar"))
    }
}
