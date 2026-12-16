package com.omniplayer.magnet.player

import androidx.media3.common.VideoSize
import org.junit.Assert.assertEquals
import org.junit.Test

class VlcVideoGeometryTest {
    @Test fun visibleFrameDimensionsAndSampleAspectRatioDefineDisplayGeometry() {
        assertEquals(
            VideoSize(1888, 1062, 0, 4f / 3f),
            VlcVideoGeometry.toMedia3VideoSize(1920, 1080, 1888, 1062, 4, 3),
        )
    }

    @Test fun codedDimensionsAreFallbackWhenVisibleFrameIsNotReported() {
        assertEquals(
            VideoSize(720, 576, 0, 1f),
            VlcVideoGeometry.toMedia3VideoSize(720, 576, 0, 0, 0, 0),
        )
    }

    @Test fun invalidCodedDimensionsRemainUnknown() {
        assertEquals(
            VideoSize.UNKNOWN,
            VlcVideoGeometry.toMedia3VideoSize(0, 1080, 0, 0, 1, 1),
        )
    }
}
