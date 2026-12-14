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
        assertEquals(0xFFDCEBFA.toInt(), DisplaySettings.backgroundChoices.values.elementAt(0).toInt())
        assertEquals(0xFFFFEFD1.toInt(), DisplaySettings.backgroundChoices.values.elementAt(1).toInt())
        assertEquals(0xFFDDF1DF.toInt(), DisplaySettings.backgroundChoices.values.elementAt(2).toInt())
        assertEquals(0xFFE5E8EE.toInt(), DisplaySettings.backgroundChoices.values.elementAt(3).toInt())
        assertEquals(0xFFEBDDF7.toInt(), DisplaySettings.backgroundChoices.values.elementAt(4).toInt())
        assertEquals(5, DisplaySettings.backgroundChoices.values.map { it.toInt() }.distinct().size)
    }
}
