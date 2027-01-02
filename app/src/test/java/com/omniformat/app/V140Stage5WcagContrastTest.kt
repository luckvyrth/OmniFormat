package com.omniformat.app

import androidx.compose.ui.graphics.Color
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.ui.theme.IosDarkBackground
import com.omniformat.app.ui.theme.IosDarkCard
import com.omniformat.app.ui.theme.IosDarkInset
import com.omniformat.app.ui.theme.IosEmerald
import com.omniformat.app.ui.theme.IosIndigo
import com.omniformat.app.ui.theme.IosIndigoDark
import com.omniformat.app.ui.theme.IosLightBackground
import com.omniformat.app.ui.theme.IosLightCard
import com.omniformat.app.ui.theme.IosLightInset
import com.omniformat.app.ui.theme.IosOrange
import com.omniformat.app.ui.theme.IosRed
import com.omniformat.app.ui.theme.IosRedDark
import com.omniformat.app.ui.theme.TextSecondaryDark
import com.omniformat.app.ui.theme.TextSecondaryLight
import com.omniformat.app.ui.theme.buildDuotonePalette
import com.omniformat.app.ui.theme.buildStyledPalette
import com.omniformat.app.ui.theme.contrastRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V140Stage5WcagContrastTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate project file '$relativePath' from ${File("").absolutePath}")
    }

    private fun parseHexColor(hex: String): Color {
        val clean = hex.trim().removePrefix("#")
        val argb = when (clean.length) {
            6 -> 0xFF000000L or clean.toLong(16)
            8 -> clean.toLong(16)
            else -> error("Unsupported hex color: '$hex'")
        }
        return Color(argb)
    }

    private fun extractColorValue(xmlFile: File, colorName: String): Color {
        val content = xmlFile.readText(Charsets.UTF_8)
        val regex = Regex("""<color\s+name="${Regex.escape(colorName)}">\s*(#[0-9A-Fa-f]{6,8})\s*</color>""")
        val match = regex.find(content)
            ?: error("Color '$colorName' not found in ${xmlFile.path}")
        return parseHexColor(match.groupValues[1])
    }

    @Test
    fun coreSemanticTokens_meetWcagAaContrast() {
        assertTrue("IosRed on White must be >= 4.5", contrastRatio(IosRed, Color.White) >= 4.5f)
        assertTrue("IosRed on LightCard must be >= 4.5", contrastRatio(IosRed, IosLightCard) >= 4.5f)
        assertTrue("IosRed on LightBackground must be >= 4.5", contrastRatio(IosRed, IosLightBackground) >= 4.5f)
        assertTrue("IosRed on LightInset must be >= 4.5", contrastRatio(IosRed, IosLightInset) >= 4.5f)

        assertTrue("IosRedDark on DarkCard must be >= 4.5", contrastRatio(IosRedDark, IosDarkCard) >= 4.5f)
        assertTrue("IosRedDark on DarkInset must be >= 4.5", contrastRatio(IosRedDark, IosDarkInset) >= 4.5f)

        assertTrue("IosOrange on White must be >= 4.5", contrastRatio(IosOrange, Color.White) >= 4.5f)
        assertTrue("IosEmerald on White must be >= 4.5", contrastRatio(IosEmerald, Color.White) >= 4.5f)
        assertTrue("IosIndigo on White must be >= 4.5", contrastRatio(IosIndigo, Color.White) >= 4.5f)
        assertTrue("IosIndigoDark on DarkCard must be >= 4.5", contrastRatio(IosIndigoDark, IosDarkCard) >= 4.5f)

        assertTrue("TextSecondaryLight on White must be >= 4.5", contrastRatio(TextSecondaryLight, Color.White) >= 4.5f)
        assertTrue("TextSecondaryLight on LightBackground must be >= 4.5", contrastRatio(TextSecondaryLight, IosLightBackground) >= 4.5f)
        assertTrue("TextSecondaryLight on LightInset must be >= 4.5", contrastRatio(TextSecondaryLight, IosLightInset) >= 4.5f)

        assertTrue("TextSecondaryDark on DarkBackground must be >= 4.5", contrastRatio(TextSecondaryDark, IosDarkBackground) >= 4.5f)
        assertTrue("TextSecondaryDark on DarkCard must be >= 4.5", contrastRatio(TextSecondaryDark, IosDarkCard) >= 4.5f)
        assertTrue("TextSecondaryDark on DarkInset must be >= 4.5", contrastRatio(TextSecondaryDark, IosDarkInset) >= 4.5f)
    }

    @Test
    fun styledPalettes_meetWcagAaForTextSecondaryErrorAndSuccess() {
        for (style in ColorStyle.entries) {
            for (preset in AccentPreset.entries) {
                for (dark in listOf(false, true)) {
                    val seed = Color(if (dark) preset.darkPrimaryArgb else preset.lightPrimaryArgb)
                    val palette = buildStyledPalette(seed, darkTheme = dark, style = style)
                    val cs = palette.colorScheme
                    val ext = palette.extendedColors
                    val tag = "$style/${preset.name}/dark=$dark"

                    assertTrue("$tag onBackground/background", contrastRatio(cs.onBackground, cs.background) >= 4.5f)
                    assertTrue("$tag onSurface/card", contrastRatio(cs.onSurface, ext.cardBackground) >= 4.5f)
                    assertTrue("$tag onSurfaceVariant/background", contrastRatio(cs.onSurfaceVariant, cs.background) >= 4.5f)
                    assertTrue("$tag onSurfaceVariant/card", contrastRatio(cs.onSurfaceVariant, ext.cardBackground) >= 4.5f)
                    assertTrue("$tag onSurfaceVariant/inset", contrastRatio(cs.onSurfaceVariant, ext.insetBackground) >= 4.5f)
                    assertTrue("$tag secondary/onSecondary", contrastRatio(cs.secondary, cs.onSecondary) >= 4.5f)
                    assertTrue("$tag error/onError", contrastRatio(cs.error, cs.onError) >= 4.5f)
                    assertTrue("$tag dangerInk/card", contrastRatio(ext.dangerInk, ext.cardBackground) >= 4.5f)
                    if (!dark) {
                        assertTrue("$tag success/card", contrastRatio(ext.success, ext.cardBackground) >= 4.5f)
                    }
                }
            }
        }
    }

    @Test
    fun duotonePalettes_onPrimaryMeetsWcagAaAndKeepsStrictTwoColorErrorInvariant() {
        for (preset in DuotonePreset.entries) {
            for (swapped in listOf(false, true)) {
                val base = Color(preset.resolvedBaseArgb(swapped))
                val clash = Color(preset.resolvedClashArgb(swapped))
                val palette = buildDuotonePalette(base = base, clash = clash)
                val cs = palette.colorScheme
                val ext = palette.extendedColors
                val tag = "${preset.name}/swapped=$swapped"

                val primaryContrast = contrastRatio(cs.primary, cs.onPrimary)
                assertTrue("$tag primary/onPrimary too low: $primaryContrast", primaryContrast >= 4.5f)
                assertEquals("$tag error must equal onPrimaryContainer", cs.onPrimaryContainer, cs.error)
                assertEquals("$tag error must equal dangerInk", ext.dangerInk, cs.error)
                assertEquals("$tag errorContainer must equal dangerContainer", ext.dangerContainer, cs.errorContainer)
            }
        }
    }

    @Test
    fun widgetColorsLayoutAndSliderDuotoneBorder_meetAccessibilityAndFossRequirements() {
        val lightWidgetPrimary = extractColorValue(
            resolveProjectFile("src/main/res/values/colors.xml"),
            "widget_primary"
        )
        val nightWidgetPrimary = extractColorValue(
            resolveProjectFile("src/main/res/values-night/colors.xml"),
            "widget_primary"
        )
        assertTrue(
            "Light widget_primary vs White must be >= 4.5",
            contrastRatio(lightWidgetPrimary, Color.White) >= 4.5f
        )
        assertTrue(
            "Night widget_primary vs White must be >= 4.5",
            contrastRatio(nightWidgetPrimary, Color.White) >= 4.5f
        )

        val widgetLayout = resolveProjectFile("src/main/res/layout/widget_omni_quick.xml")
            .readText(Charsets.UTF_8)
        for (btnId in listOf("widget_btn_import", "widget_btn_ocr", "widget_btn_watermark")) {
            val blockRegex = Regex("""android:id="@\+id/$btnId"[\s\S]*?/>""")
            val block = blockRegex.find(widgetLayout)?.value
                ?: error("Button '$btnId' missing in widget_omni_quick.xml")
            assertTrue(
                "$btnId must use >= 48dp height",
                block.contains("""android:layout_height="48dp"""") ||
                    (block.contains("""android:layout_height="wrap_content"""") &&
                        block.contains("""android:minHeight="48dp""""))
            )
        }
        assertFalse(
            "widget_omni_quick.xml must not reference @string/widget_btn_ocr",
            widgetLayout.contains("@string/widget_btn_ocr")
        )
        assertFalse(
            "widget_omni_quick.xml must not contain hardcoded OCR label",
            Regex("""android:text="[^"]*OCR[^"]*"""").containsMatchIn(widgetLayout)
        )

        val sliderSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/OmniSlider.kt")
            .readText(Charsets.UTF_8)
        assertTrue(
            "OmniSlider must define duotone thumb border from onSurface",
            sliderSrc.contains("onSurface.copy(alpha = 0.28f)")
        )
        assertTrue(
            "OmniSlider must render border when isDuotone",
            sliderSrc.contains("duotoneThumbBorder")
        )
    }
}
