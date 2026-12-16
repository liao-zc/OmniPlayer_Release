package com.omniplayer.magnet.engine

/** Pure selection rule shared by playback entry points. */
object PlaybackSelectionPolicy {
    fun selectedFilesAfterRequest(
        index: Int,
        download: Boolean,
        retainedCache: Boolean,
        selectedFiles: Set<Int>
    ): Set<Int> {
        if (!download && !retainedCache && selectedFiles.isEmpty()) return setOf(index)
        return selectedFiles
    }
}
