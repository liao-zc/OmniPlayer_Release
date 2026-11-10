package com.omniplayer

import com.omniplayer.magnet.model.*
import com.omniplayer.core.*
import com.omniplayer.live.*
import com.omniplayer.magnet.*


import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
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
            org.junit.Assert.assertTrue("$extension is recognized as video", MediaFormats.isVideo(path))
            org.junit.Assert.assertEquals("$extension fallback follows the primary decoder policy", !MediaFormats.useSoftware(path), MediaFormats.shouldRetryWithSoftware(path))
        }
        org.junit.Assert.assertFalse(MediaFormats.shouldRetryWithSoftware("archive.zip"))
        org.junit.Assert.assertFalse(MediaFormats.shouldRetryWithSoftware("captions.srt"))
    }
}
