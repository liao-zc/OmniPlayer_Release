package com.omniplayer.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkParserUiStateTest {
    @Test fun lateResultCannotReplaceNewExtraction() {
        val oldSession = NetworkParserUiState.beginExtraction()
        val currentSession = NetworkParserUiState.beginExtraction()

        NetworkParserUiState.complete(ScriptExtractionResult.Empty(oldSession, "stale"))
        assertNull(NetworkParserUiState.result.value)

        val video = ScriptExtractionResult.Video(currentSession, "https://media.example/video.mp4",
            "https://www.youku.com/", "", "agent", emptyList())
        NetworkParserUiState.complete(video)
        NetworkParserUiState.complete(ScriptExtractionResult.Empty(currentSession, "late failure"))
        assertEquals(video, NetworkParserUiState.result.value)
    }

    @Test fun retryCanReplaceEmptyResultWithVideo() {
        val session = NetworkParserUiState.beginExtraction()
        NetworkParserUiState.complete(ScriptExtractionResult.Empty(session, "no public media"))

        NetworkParserUiState.retryExtraction(session)
        assertNull(NetworkParserUiState.result.value)

        val video = ScriptExtractionResult.Video(session, "https://media.example/video.mp4",
            "https://www.youku.com/", "", "agent", emptyList())
        NetworkParserUiState.complete(video)
        assertEquals(video, NetworkParserUiState.result.value)
    }
}
