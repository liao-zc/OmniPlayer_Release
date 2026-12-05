package com.omniplayer.magnet.engine

data class TorrentFileSelectionChange(
    val committed: Set<Int>,
    val pending: Set<Int>?
)

/** Keeps file-list selection separate from the priorities of a running torrent. */
object TorrentFileManagementPolicy {
    fun selectionRequest(
        isDownloading: Boolean,
        committed: Set<Int>,
        requested: Set<Int>
    ): TorrentFileSelectionChange {
        return if (isDownloading) TorrentFileSelectionChange(committed, requested)
        else TorrentFileSelectionChange(requested, null)
    }

    fun shouldDeleteWholeTask(
        fileSpecificRequest: Boolean,
        existingFileIndices: Set<Int>,
        requestedFileIndices: Set<Int>
    ): Boolean = !fileSpecificRequest ||
        (existingFileIndices.isNotEmpty() && existingFileIndices.all { it in requestedFileIndices })
}
