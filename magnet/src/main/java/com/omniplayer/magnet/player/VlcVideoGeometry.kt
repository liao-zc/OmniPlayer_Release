package com.omniplayer.magnet.player

import androidx.media3.common.VideoSize

/** Converts LibVLC's coded and visible frame dimensions into Media3 display geometry. */
internal object VlcVideoGeometry {
    fun toMedia3VideoSize(
        width: Int,
        height: Int,
        visibleWidth: Int,
        visibleHeight: Int,
        sarNum: Int,
        sarDen: Int,
    ): VideoSize {
        if (width <= 0 || height <= 0) return VideoSize.UNKNOWN
        val displayWidth = visibleWidth.takeIf { it > 0 } ?: width
        val displayHeight = visibleHeight.takeIf { it > 0 } ?: height
        val pixelRatio = if (sarNum > 0 && sarDen > 0) sarNum.toFloat() / sarDen else 1f
        return VideoSize(displayWidth, displayHeight, 0, pixelRatio)
    }
}
