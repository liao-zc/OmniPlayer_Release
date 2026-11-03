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

    @Test fun namedBackgroundPresetsUseVisuallyDistinctMatchingColors() {
        assertEquals(0xFFE4F0F7.toInt(), DisplaySettings.backgroundChoices.getValue("雾蓝").toInt())
        assertEquals(0xFFFFF4DF.toInt(), DisplaySettings.backgroundChoices.getValue("暖白").toInt())
        assertEquals(0xFFE5F4E8.toInt(), DisplaySettings.backgroundChoices.getValue("浅绿").toInt())
        assertEquals(0xFFECEFF3.toInt(), DisplaySettings.backgroundChoices.getValue("浅灰").toInt())
        assertEquals(0xFFF0E7F8.toInt(), DisplaySettings.backgroundChoices.getValue("淡紫").toInt())
        assertEquals(5, DisplaySettings.backgroundChoices.values.map { it.toInt() }.distinct().size)
    }
}
