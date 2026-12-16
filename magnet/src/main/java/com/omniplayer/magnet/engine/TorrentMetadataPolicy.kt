package com.omniplayer.magnet

/** Shared readiness checks for torrent metadata callbacks and live playback reads. */
internal object TorrentMetadataPolicy {
    fun shouldAttachMetadata(isCurrentSession: Boolean, isCancelled: Boolean, handleValid: Boolean): Boolean =
        isCurrentSession && !isCancelled && handleValid

    fun isReadable(handleValid: Boolean, metadataAvailable: Boolean): Boolean =
        handleValid && metadataAvailable
}
