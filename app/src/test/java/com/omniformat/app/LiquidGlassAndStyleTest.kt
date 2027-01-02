package com.omniformat.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.ui.components.OmniLiquidGlassShader
import com.omniformat.app.ui.components.SquircleShape
import com.omniformat.app.ui.components.squircleShape
import com.omniformat.app.ui.home.AppearanceUiState
import com.omniformat.app.ui.home.HomeUiState
import com.omniformat.app.ui.theme.buildStyledPalette
import com.omniformat.app.ui.theme.contrastRatio
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassAndStyleTest {

    @Test
    fun `G4 all 4 ColorStyles across 8 AccentPresets in Light and Dark satisfy WCAG AA text contrast`() {
        for (style in ColorStyle.entries) {
            for (preset in AccentPreset.entries) {
                for (dark in listOf(false, true)) {
                    val seed = Color(if (dark) preset.darkPrimaryArgb else preset.lightPrimaryArgb)
                    val palette = buildStyledPalette(seed, darkTheme = dark, style = style)
                    val bgContrast = contrastRatio(palette.colorScheme.background, palette.colorScheme.onBackground)
                    val cardContrast = contrastRatio(palette.extendedColors.cardBackground, palette.colorScheme.onSurface)
                    val btnContrast = contrastRatio(palette.colorScheme.primary, palette.colorScheme.onPrimary)

                    assertTrue(
                        "$style/${preset.name}/dark=$dark bg contrast too low: $bgContrast",
                        bgContrast >= 7.0f
                    )
                    assertTrue(
                        "$style/${preset.name}/dark=$dark card contrast too low: $cardContrast",
                        cardContrast >= 7.0f
                    )
                    assertTrue(
                        "$style/${preset.name}/dark=$dark primary button contrast too low: $btnContrast",
                        btnContrast >= 3.0f
                    )
                    assertEquals(style == ColorStyle.MONOCHROME, palette.extendedColors.isMonochromeStyle)
                    assertFalse(palette.extendedColors.isDuotoneTheme)
                }
            }
        }
    }

    @Test
    fun `G4 Tinted style genuinely shifts canvas hue while Monochrome keeps strictly neutral channels`() {
        val blue = Color(AccentPreset.IOS_BLUE.lightPrimaryArgb)
        val vivid = buildStyledPalette(blue, darkTheme = false, style = ColorStyle.VIVID)
        val tinted = buildStyledPalette(blue, darkTheme = false, style = ColorStyle.TINTED)
        val monoLight = buildStyledPalette(blue, darkTheme = false, style = ColorStyle.MONOCHROME)
        val monoDark = buildStyledPalette(blue, darkTheme = true, style = ColorStyle.MONOCHROME)

        assertNotEquals("Tinted background must differ from Vivid background", vivid.colorScheme.background, tinted.colorScheme.background)
        assertTrue("Tinted blue light canvas should have higher blue channel than red", tinted.colorScheme.background.blue > tinted.colorScheme.background.red)

        // Monochrome primary must be strictly near-neutral (max RGB channel delta < 0.08)
        fun channelSpan(c: Color): Float = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
        assertTrue("Light monochrome primary should be achromatic", channelSpan(monoLight.colorScheme.primary) < 0.08f)
        assertTrue("Dark monochrome primary should be achromatic", channelSpan(monoDark.colorScheme.primary) < 0.08f)
        assertEquals("Classic iOS Blue CTA must keep crisp white foreground", Color.White, vivid.colorScheme.onPrimary)
        assertNotEquals("Dark monochrome light-porcelain CTA must use dark ink", Color.White, monoDark.colorScheme.onPrimary)
    }

    @Test
    fun `G4 applying ColorStyle cleanly exits Duotone and DynamicColor`() {
        val inDuotone = HomeUiState(
            appearance = AppearanceUiState(
                duotonePreset = DuotonePreset.SEA_SALT_COCOA,
                dynamicColorEnabled = false,
                colorStyle = ColorStyle.VIVID
            )
        )
        val switched = inDuotone.applyColorStyle(ColorStyle.TINTED)
        assertEquals(ColorStyle.TINTED, switched.appearance.colorStyle)
        assertNull(switched.appearance.duotonePreset)
        assertFalse(switched.appearance.dynamicColorEnabled)
    }

    @Test
    fun `G1 AGSL optical glass shader declares all required uniforms and entry point`() {
        val src = OmniLiquidGlassShader.AGSL_SOURCE
        val requiredTokens = listOf(
            "uniform shader uContent;",
            "uniform float2 uSize;",
            "uniform float uCornerRadius;",
            "uniform float uBevelWidth;",
            "uniform float uRefractionPx;",
            "uniform float uSaturation;",
            "uniform float uRimIntensity;",
            "uniform float uMagnify;",
            "uniform float uFresnelWidth;",
            "uniform float uIsDark;",
            "uniform float4 uTint;",
            "half4 main(float2 fragCoord)"
        )
        for (token in requiredTokens) {
            assertTrue("AGSL source missing required token: $token", src.contains(token))
        }
        assertFalse("AGSL source must not retain dead uDispersionPx uniform", src.contains("uDispersionPx"))
    }

    @Test
    fun `G3 SquircleShape equality and 5-language ColorStyle strings are complete`() {
        assertEquals(squircleShape(22f), squircleShape(22f))
        assertNotEquals(squircleShape(12f), squircleShape(28f))
        assertEquals(SquircleShape.DEFAULT_SQUIRCLE_SMOOTHING, squircleShape(16f).smoothing, 0.001f)

        for (lang in AppLanguage.entries) {
            val s = stringsForLanguage(lang)
            assertTrue("${lang.name} missing colorStyleTitle", s.workflowExtras.colorStyleTitle.isNotBlank())
            for (style in ColorStyle.entries) {
                assertTrue("${lang.name} missing label for $style", s.colorStyleLabel(style).isNotBlank())
            }
        }
    }

    @Test
    fun `prism_ui 4-level SurfaceLevel hierarchy maintains distinct tonal steps in Light and Dark`() {
        val blue = Color(AccentPreset.IOS_BLUE.lightPrimaryArgb)
        for (style in ColorStyle.entries) {
            val light = buildStyledPalette(blue, darkTheme = false, style = style)
            // Light mode: card is brightest white/porcelain, page & inset step progressively deeper
            assertTrue(
                "$style light card must be brighter than page",
                light.extendedColors.cardBackground.luminance() > light.colorScheme.background.luminance()
            )
            assertTrue(
                "$style light inset track must be darker than card",
                light.extendedColors.insetBackground.luminance() < light.extendedColors.cardBackground.luminance()
            )

            val dark = buildStyledPalette(blue, darkTheme = true, style = style)
            // Dark mode: strictly ascending luminance page < card < block < inset (never steps back down)
            val lPage = dark.colorScheme.background.luminance()
            val lCard = dark.extendedColors.cardBackground.luminance()
            val lBlock = dark.extendedColors.secondaryCardBackground.luminance()
            val lInset = dark.extendedColors.insetBackground.luminance()
            assertTrue("$style dark card ($lCard) must exceed page ($lPage)", lCard > lPage)
            assertTrue("$style dark block ($lBlock) must exceed card ($lCard)", lBlock > lCard)
            assertTrue("$style dark inset ($lInset) must exceed block ($lBlock)", lInset > lBlock)
        }
    }

    @Test
    fun `TileStyle and SliderStyle defaults and 5-language labels are complete`() {
        val state = HomeUiState()
        assertNull(state.appearance.duotonePreset)
        assertFalse(state.appearance.duotoneSwapped)
        assertEquals(DuotonePreset.EBONY_TEA_ROSE, state.appearance.lastDuotonePreset)
        assertEquals(setOf(DuotonePreset.EBONY_TEA_ROSE), state.appearance.duotoneSwappedPresets)
        assertEquals(28f, state.appearance.cornerRadiusDp, 0.001f)
        assertEquals(com.omniformat.app.domain.model.TileStyle.STAMP_SLOT, state.appearance.tileStyle)
        assertEquals(com.omniformat.app.domain.model.SliderStyle.SEA_WAVE, state.appearance.sliderStyle)
        assertEquals(4, com.omniformat.app.domain.model.TileStyle.entries.size)
        assertEquals(6, com.omniformat.app.domain.model.SliderStyle.entries.size)

        for (lang in AppLanguage.entries) {
            val s = stringsForLanguage(lang)
            assertTrue(s.workflowExtras.tileStyleTitle.isNotBlank())
            assertTrue(s.workflowExtras.sliderStyleTitle.isNotBlank())
            for (ts in com.omniformat.app.domain.model.TileStyle.entries) {
                assertTrue("${lang.name} missing label for $ts", s.tileStyleLabel(ts).isNotBlank())
            }
            for (ss in com.omniformat.app.domain.model.SliderStyle.entries) {
                assertTrue("${lang.name} missing label for $ss", s.sliderStyleLabel(ss).isNotBlank())
            }
        }
    }

    @Test
    fun `resolveQualityUiMode hides lossless formats and keeps genuinely lossy or compressed targets`() {
        val losslessTargets = listOf(
            com.omniformat.app.domain.model.FileFormat.PNG,
            com.omniformat.app.domain.model.FileFormat.BMP,
            com.omniformat.app.domain.model.FileFormat.ICO,
            com.omniformat.app.domain.model.FileFormat.TIFF,
            com.omniformat.app.domain.model.FileFormat.WAV,
            com.omniformat.app.domain.model.FileFormat.FLAC,
            com.omniformat.app.domain.model.FileFormat.DOCX,
            com.omniformat.app.domain.model.FileFormat.PDF,
            com.omniformat.app.domain.model.FileFormat.TTF,
            com.omniformat.app.domain.model.FileFormat.OTF,
            com.omniformat.app.domain.model.FileFormat.TAR
        )
        for (fmt in losslessTargets) {
            assertEquals(
                "Expected HIDDEN quality mode for lossless $fmt",
                com.omniformat.app.ui.components.QualityUiMode.HIDDEN,
                com.omniformat.app.ui.components.resolveQualityUiMode(fmt, isExtractArchive = false, hasImageSlider = false)
            )
        }
        assertEquals(
            com.omniformat.app.ui.components.QualityUiMode.VIDEO_OR_IMAGE,
            com.omniformat.app.ui.components.resolveQualityUiMode(
                com.omniformat.app.domain.model.FileFormat.JPG, isExtractArchive = false, hasImageSlider = false
            )
        )
        assertEquals(
            com.omniformat.app.ui.components.QualityUiMode.AUDIO,
            com.omniformat.app.ui.components.resolveQualityUiMode(
                com.omniformat.app.domain.model.FileFormat.MP3, isExtractArchive = false, hasImageSlider = false
            )
        )
        assertEquals(
            com.omniformat.app.ui.components.QualityUiMode.ARCHIVE,
            com.omniformat.app.ui.components.resolveQualityUiMode(
                com.omniformat.app.domain.model.FileFormat.ZIP, isExtractArchive = false, hasImageSlider = false
            )
        )
    }

    @Test
    fun `resolveMagneticSliderValue snaps cleanly inside radius and breaks free outside`() {
        val angleRange = -60f..60f
        val angleSnaps = listOf(-45f, -30f, 0f, 30f, 45f)
        val radius = 2.8f

        // Inside capture radius -> snaps to exact detent
        val snapNeg30 = com.omniformat.app.ui.components.resolveMagneticSliderValue(-28.1f, angleRange, angleSnaps, radius)
        assertEquals(-30f, snapNeg30.value, 1e-4f)
        assertEquals(-30f, snapNeg30.snappedDetent)

        val snapZero = com.omniformat.app.ui.components.resolveMagneticSliderValue(2.4f, angleRange, angleSnaps, radius)
        assertEquals(0f, snapZero.value, 1e-4f)
        assertEquals(0f, snapZero.snappedDetent)

        val snapPos45 = com.omniformat.app.ui.components.resolveMagneticSliderValue(43.0f, angleRange, angleSnaps, radius)
        assertEquals(45f, snapPos45.value, 1e-4f)
        assertEquals(45f, snapPos45.snappedDetent)

        // Outside capture radius -> smooth continuous value with null detent
        val freeVal = com.omniformat.app.ui.components.resolveMagneticSliderValue(-17.5f, angleRange, angleSnaps, radius)
        assertEquals(-17.5f, freeVal.value, 1e-4f)
        assertNull(freeVal.snappedDetent)

        // Clamping out-of-range inputs
        val clampedHigh = com.omniformat.app.ui.components.resolveMagneticSliderValue(95f, angleRange, angleSnaps, radius)
        assertEquals(60f, clampedHigh.value, 1e-4f)
        assertNull(clampedHigh.snappedDetent)

        // Detent check helper
        assertTrue(com.omniformat.app.ui.components.isValueAtDetent(-30f, angleSnaps))
        assertFalse(com.omniformat.app.ui.components.isValueAtDetent(-24f, angleSnaps))
    }
}
