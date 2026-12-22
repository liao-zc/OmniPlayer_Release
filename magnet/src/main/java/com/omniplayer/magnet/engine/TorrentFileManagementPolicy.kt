package com.omniplayer.magnet.engine

data class TorrentFileSelectionChange(
    val committed: Set<Int>,
    val pending: Set<Int>?
)

/** Keeps file-list selection separate from the priorities of a running torrent. */
object TorrentFileManagementPolicy {
    fun checkedPlaybackFileIndex(
        playingIndex: Int,
        pendingSelection: Set<Int>?,
        selectedFiles: Set<Int>,
        playableVideoFiles: Set<Int>
    ): Int? = pendingSelection?.singleOrNull()?.takeIf { it in playableVideoFiles }
        ?: playingIndex.takeIf { it in playableVideoFiles }
        ?: selectedFiles.singleOrNull()?.takeIf { it in playableVideoFiles }
        ?: selectedFiles.firstOrNull { it in playableVideoFiles }

    fun selectionRequest(
        isDownloading: Boolean,
        committed: Set<Int>,
        requested: Set<Int>
    ): TorrentFileSelectionChange {
        return if (isDownloading) TorrentFileSelectionChange(committed, requested)
        else TorrentFileSelectionChange(requested, null)
    }

    /** A file-index request always stays file-scoped, even if metadata lists no sibling files. */
    fun shouldDeleteWholeTask(
        fileSpecificRequest: Boolean
    ): Boolean = !fileSpecificRequest
}
