package com.omniplayer

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import com.omniplayer.core.DisplaySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test fun cardSurfacesFollowSelectedBackgroundWithSubtleContrast() {
        DisplaySettings.backgroundChoices.values.forEach { argb ->
            val background = DisplaySettings.backgroundColor(argb)
            val surface = DisplaySettings.cardColor(background)
            val variant = DisplaySettings.cardVariantColor(background)

            assertTrue("Card surface must be lighter than its canvas", surface.luminance() > background.luminance())
            assertTrue("Secondary card must sit between canvas and main card", variant.luminance() > background.luminance())
            assertTrue("Main and secondary cards need visible hierarchy", surface.luminance() > variant.luminance())
        }
        assertEquals(
            DisplaySettings.backgroundChoices.values.size,
            DisplaySettings.backgroundChoices.values.map {
                DisplaySettings.cardColor(DisplaySettings.backgroundColor(it)).toArgb()
            }.distinct().size
        )
    }

    @Test fun actionSurfacesFollowEachBackgroundPreset() {
        val presetColors = DisplaySettings.backgroundChoices.values.map { argb ->
            val background = DisplaySettings.backgroundColor(argb)
            val action = DisplaySettings.actionColor(background)
            val secondary = DisplaySettings.secondaryActionColor(background)
            val primary = DisplaySettings.primaryColor(background, androidx.compose.ui.graphics.Color(0xFF087F79))

            assertNotEquals("Action surface must adapt to its canvas", background.toArgb(), action.toArgb())
            assertNotEquals("Secondary action surface must adapt to its canvas", background.toArgb(), secondary.toArgb())
            assertNotEquals("Filled button color must adapt to its canvas", 0xFF087F79.toInt(), primary.toArgb())
            assertTrue("Action surface must stay light and readable", action.luminance() > 0.75f)
            assertTrue("Filled button must keep white text readable", 1.05f / (primary.luminance() + 0.05f) >= 4.5f)
            action.toArgb() to primary.toArgb()
        }

        assertEquals(presetColors.size, presetColors.map { it.first }.distinct().size)
        assertEquals(presetColors.size, presetColors.map { it.second }.distinct().size)
    }
}
