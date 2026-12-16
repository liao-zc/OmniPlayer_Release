package com.omniplayer.magnet

import com.omniplayer.core.MediaFormats
import com.omniplayer.magnet.model.TaskFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceFormatTest {
    private val magnet = "magnet:?xt=urn:btih:2362347540B27D8A4142AF2BBE0A071F26A3B7A1"

    @Test fun choosesLargestVideoExtensionBeforeNonVideoFiles() {
        val files = listOf(
            TaskFile(0, "release/archive.zip", 5_000_000_000),
            TaskFile(1, "release/episode-720p.mkv", 900_000_000),
            TaskFile(2, "release/episode-1080p.mp4", 2_000_000_000)
        )
        assertEquals(".MP4", torrentResourceFormat(files, magnet))
    }

    @Test fun labelsArchiveAndUsesMagnetDisplayNameWhenMetadataNameHasNoExtension() {
        assertEquals(".RAR（压缩包/镜像）", torrentResourceFormat(listOf(
            TaskFile(0, "bundle.zip", 10), TaskFile(1, "bundle.part2.rar", 20)
        ), magnet))
        assertEquals(".MP4", detectResourceFormat("资源", "$magnet&dn=episode%2Emp4"))
    }

    @Test fun retriesEveryRecognizedVideoContainerWithLibVlcAfterMedia3DecoderFailure() {
        MediaFormats.extensions.forEach { extension ->
            val path = "clip.$extension"
            assertTrue("$extension is recognized as video", MediaFormats.isVideo(path))
            assertEquals("$extension fallback follows the primary decoder policy", !MediaFormats.useSoftware(path), MediaFormats.shouldRetryWithSoftware(path))
        }
        assertFalse(MediaFormats.shouldRetryWithSoftware("archive.zip"))
        assertFalse(MediaFormats.shouldRetryWithSoftware("captions.srt"))
    }
}
