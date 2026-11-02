package com.omniplayer

import androidx.compose.ui.graphics.toArgb
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.core.DisplaySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DisplaySettingsColorTest {
    @Test fun previewSwatchColorMatchesConfiguredThemeColorExactly() {
        assertTrue(DisplaySettings.backgroundChoices.isNotEmpty())
        DisplaySettings.backgroundChoices.forEach { (label, argb) ->
            assertEquals(label, argb.toInt(), DisplaySettings.backgroundColor(argb).toArgb())
        }
    }
}
