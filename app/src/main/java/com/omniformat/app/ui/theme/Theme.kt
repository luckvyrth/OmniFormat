package com.omniformat.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.ui.components.rememberReducedMotion

@Immutable
data class OmniThemeState(
    val appLanguage: AppLanguage = AppLanguage.ZH_CN,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColorEnabled: Boolean = false,
    val accentPreset: AccentPreset = AccentPreset.IOS_BLUE,
    val colorStyle: ColorStyle = ColorStyle.VIVID,
    val customAccentEnabled: Boolean = false,
    val customAccentArgb: Long = 0xFF0A84FFL,
    val duotonePreset: DuotonePreset? = DuotonePreset.EBONY_TEA_ROSE,
    val duotoneSwapped: Boolean = true,
    val liquidGlassLevel: LiquidGlassLevel = LiquidGlassLevel.STANDARD,
    val cornerRadiusDp: Float = 28f,
    val tileStyle: TileStyle = TileStyle.STAMP_SLOT,
    val sliderStyle: SliderStyle = SliderStyle.SEA_WAVE
)

@Immutable
data class OmniExtendedColors(
    val cardBackground: Color,
    val secondaryCardBackground: Color,
    val insetBackground: Color = IosLightInset,
    val glassSurface: Color,
    val glassBorder: Color,
    val hairlineDivider: Color,
    val cardShadowColor: Color,
    val sheetBackground: Color,
    val sheetCardBackground: Color,
    val sheetBorderTop: Color,
    val sheetScrim: Color,
    val success: Color,
    val warning: Color,
    val isDark: Boolean,
    val isDuotoneTheme: Boolean = false,
    val isMonochromeStyle: Boolean = false,
    val primaryOutlineColor: Color = Color.Transparent,
    val liquidGlassLevel: LiquidGlassLevel,
    val cardCornerRadiusDp: Float,
    val tileStyle: TileStyle = TileStyle.STAMP_SLOT,
    val sliderStyle: SliderStyle = SliderStyle.SEA_WAVE,
    val accentInk: Color = IosBlue,
    val accentContainer: Color = IosBlue.copy(alpha = 0.14f),
    val accentOutline: Color = Color.Transparent,
    val dangerInk: Color = IosRed,
    val dangerContainer: Color = IosRed.copy(alpha = 0.12f),
    val subtleBorder: Color = HairlineLight
)

val LocalOmniColors = staticCompositionLocalOf {
    OmniExtendedColors(
        cardBackground = IosLightCard,
        secondaryCardBackground = IosLightSecondaryCard,
        insetBackground = IosLightInset,
        glassSurface = IosLightCard.copy(alpha = 0.78f),
        glassBorder = GlassBorderLight,
        hairlineDivider = HairlineLight,
        cardShadowColor = Color(0x140E1118),
        sheetBackground = IosLightSheet,
        sheetCardBackground = IosLightSheetCard,
        sheetBorderTop = Color(0x1C3C3C43),
        sheetScrim = Color(0x33000000),
        success = IosEmerald,
        warning = IosOrange,
        isDark = false,
        liquidGlassLevel = LiquidGlassLevel.STANDARD,
        cardCornerRadiusDp = 28f,
        accentInk = IosBlue,
        accentContainer = IosBlue.copy(alpha = 0.13f),
        accentOutline = Color.Transparent,
        dangerInk = IosRed,
        dangerContainer = IosRed.copy(alpha = 0.12f),
        subtleBorder = HairlineLight
    )
}

private fun accessibleOnColor(background: Color, darkInk: Color = Color(0xFF10131A)): Color =
    if (contrastRatio(background, Color.White) >= contrastRatio(background, darkInk)) {
        Color.White
    } else {
        darkInk
    }

private fun buildLightColorScheme(primary: Color) = run {
    val onPrimary = if (primary.luminance() > 0.60f) Color(0xFF111827) else Color.White
    lightColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primary.copy(alpha = 0.14f),
        onPrimaryContainer = primary,
        secondary = IosIndigo,
        onSecondary = accessibleOnColor(IosIndigo),
        secondaryContainer = IosIndigo.copy(alpha = 0.12f),
        onSecondaryContainer = IosIndigo,
        background = IosLightBackground,
        onBackground = TextPrimaryLight,
        surface = IosLightCard,
        onSurface = TextPrimaryLight,
        surfaceVariant = IosLightSecondaryCard,
        onSurfaceVariant = TextSecondaryLight,
        error = IosRed,
        onError = accessibleOnColor(IosRed),
        outline = HairlineLight
    )
}

private fun buildDarkColorScheme(primary: Color) = run {
    val onPrimary = if (primary.luminance() > 0.65f) Color(0xFF111827) else Color.White
    darkColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primary.copy(alpha = 0.22f),
        onPrimaryContainer = primary,
        secondary = IosIndigoDark,
        onSecondary = accessibleOnColor(IosIndigoDark),
        secondaryContainer = IosIndigoDark.copy(alpha = 0.22f),
        onSecondaryContainer = IosIndigoDark,
        background = IosDarkBackground,
        onBackground = TextPrimaryDark,
        surface = IosDarkCard,
        onSurface = TextPrimaryDark,
        surfaceVariant = IosDarkSecondaryCard,
        onSurfaceVariant = TextSecondaryDark,
        error = IosRedDark,
        onError = accessibleOnColor(IosRedDark),
        outline = HairlineDark
    )
}

@Immutable
data class DuotonePalette(
    val colorScheme: ColorScheme,
    val extendedColors: OmniExtendedColors,
    val effectiveIsDark: Boolean
)

/**
 * WCAG 2.1 contrast ratio between two opaque colors (1.0 .. 21.0).
 */
fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    val lighter = maxOf(la, lb)
    val darker = minOf(la, lb)
    return (lighter + 0.05f) / (darker + 0.05f)
}

/**
 * Pure two-color duotone theme derivation engine:
 * - Every surface hierarchy derives exclusively from [base] blended toward pure white or pure black
 *   (zero third-hue contamination).
 * - [clash] is bound to both primary and secondary roles so default indigo/emerald hues never leak.
 * - Guarantees WCAG AA (>= 4.5) text readability on both page background and card surfaces across
 *   all 32 (16 presets x normal/swapped) polarity combinations, plus outline fallback for low-contrast pairs.
 */
fun buildDuotonePalette(
    base: Color,
    clash: Color,
    liquidGlassLevel: LiquidGlassLevel = LiquidGlassLevel.STANDARD,
    cardCornerRadiusDp: Float = 22f
): DuotonePalette {
    val baseLum = base.luminance()
    val useWhiteInk = contrastRatio(base, Color.White) >= contrastRatio(base, Color(0xFF121316))
    val effectiveIsDark = useWhiteInk

    val onSurface = if (effectiveIsDark) {
        if (baseLum >= 0.12f) Color.White else Color(0xFFF7F8FA)
    } else {
        if (baseLum <= 0.26f) Color(0xFF0A0B0D) else Color(0xFF14161A)
    }
    val onSurfaceVariant = onSurface.copy(alpha = if (effectiveIsDark) 0.76f else 0.68f)

    val card: Color
    val secondaryCard: Color
    val sheet: Color
    val sheetCard: Color

    when {
        base == Color.White -> {
            card = Color(0xFFF4F4F5)
            secondaryCard = Color(0xFFEAEAEF)
            sheet = Color(0xFFFAFAFB)
            sheetCard = Color(0xFFF1F1F4)
        }
        base == Color.Black -> {
            card = Color(0xFF141416)
            secondaryCard = Color(0xFF1F1F23)
            sheet = Color(0xFF121214)
            sheetCard = Color(0xFF1C1C20)
        }
        effectiveIsDark -> {
            val lightenedCard = lerp(base, Color.White, if (baseLum < 0.06f) 0.08f else 0.11f)
            if (contrastRatio(lightenedCard, onSurface) >= 4.55f) {
                card = lightenedCard
                val lightenedSecondary = lerp(base, Color.White, if (baseLum < 0.06f) 0.15f else 0.18f)
                secondaryCard = if (contrastRatio(lightenedSecondary, onSurface) >= 4.5f) {
                    lightenedSecondary
                } else {
                    lerp(base, Color.Black, 0.16f)
                }
                sheet = lerp(base, Color.White, 0.09f)
                sheetCard = if (contrastRatio(lerp(base, Color.White, 0.15f), onSurface) >= 4.5f) {
                    lerp(base, Color.White, 0.15f)
                } else {
                    lightenedCard
                }
            } else {
                // Mid-dark saturated bases (e.g. #C54874 pink or #567B50 meadow): deepen cards to stay >= 4.5:1
                card = lerp(base, Color.Black, 0.16f)
                secondaryCard = lerp(base, Color.Black, 0.26f)
                sheet = lerp(base, Color.Black, 0.12f)
                sheetCard = lerp(base, Color.Black, 0.22f)
            }
        }
        else -> {
            card = lerp(base, Color.White, if (baseLum > 0.72f) 0.52f else 0.32f)
            val darkenedSecondary = lerp(base, Color.Black, 0.07f)
            secondaryCard = if (contrastRatio(darkenedSecondary, onSurface) >= 4.5f) {
                darkenedSecondary
            } else {
                lerp(base, Color.White, 0.16f)
            }
            sheet = lerp(base, Color.White, 0.62f)
            sheetCard = lerp(base, Color.White, 0.38f)
        }
    }

    val onPrimary = if (contrastRatio(clash, base) >= 4.5f) {
        base
    } else if (contrastRatio(clash, Color.White) >= contrastRatio(clash, Color(0xFF111214))) {
        Color.White
    } else {
        Color(0xFF111214)
    }

    val primaryContainer = clash.copy(alpha = if (effectiveIsDark) 0.24f else 0.16f)
    val onPrimaryContainer = if (
        contrastRatio(card, clash) >= 4.5f &&
        contrastRatio(primaryContainer.compositeOver(card), clash) >= 4.5f
    ) {
        clash
    } else {
        onSurface
    }
    val primaryOutlineColor = if (contrastRatio(card, clash) < 2.0f) {
        onSurface.copy(alpha = 0.28f)
    } else {
        Color.Transparent
    }

    val hairline = onSurface.copy(alpha = if (effectiveIsDark) 0.16f else 0.13f)
    val glassBorder = onSurface.copy(alpha = if (effectiveIsDark) 0.22f else 0.16f)
    val sheetBorderTop = onSurface.copy(alpha = if (effectiveIsDark) 0.28f else 0.18f)
    val errorColor = onPrimaryContainer
    val onErrorColor = accessibleOnColor(errorColor)

    val scheme = if (effectiveIsDark) {
        darkColorScheme(
            primary = clash,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = clash,
            onSecondary = onPrimary,
            secondaryContainer = primaryContainer,
            onSecondaryContainer = onPrimaryContainer,
            background = base,
            onBackground = onSurface,
            surface = card,
            onSurface = onSurface,
            surfaceVariant = secondaryCard,
            onSurfaceVariant = onSurfaceVariant,
            error = errorColor,
            onError = onErrorColor,
            errorContainer = primaryContainer,
            onErrorContainer = onPrimaryContainer,
            outline = hairline
        )
    } else {
        lightColorScheme(
            primary = clash,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = clash,
            onSecondary = onPrimary,
            secondaryContainer = primaryContainer,
            onSecondaryContainer = onPrimaryContainer,
            background = base,
            onBackground = onSurface,
            surface = card,
            onSurface = onSurface,
            surfaceVariant = secondaryCard,
            onSurfaceVariant = onSurfaceVariant,
            error = errorColor,
            onError = onErrorColor,
            errorContainer = primaryContainer,
            onErrorContainer = onPrimaryContainer,
            outline = hairline
        )
    }

    val extended = OmniExtendedColors(
        cardBackground = card,
        secondaryCardBackground = secondaryCard,
        insetBackground = secondaryCard,
        glassSurface = card.copy(alpha = 0.86f),
        glassBorder = glassBorder,
        hairlineDivider = hairline,
        cardShadowColor = if (effectiveIsDark) Color(0x66000000) else Color(0x22000000),
        sheetBackground = sheet,
        sheetCardBackground = sheetCard,
        sheetBorderTop = sheetBorderTop,
        sheetScrim = Color(0x88000000),
        success = onPrimaryContainer,
        warning = onPrimaryContainer,
        isDark = effectiveIsDark,
        isDuotoneTheme = true,
        primaryOutlineColor = primaryOutlineColor,
        liquidGlassLevel = liquidGlassLevel,
        cardCornerRadiusDp = cardCornerRadiusDp,
        accentInk = onPrimaryContainer,
        accentContainer = primaryContainer,
        accentOutline = if (primaryOutlineColor != Color.Transparent) {
            primaryOutlineColor
        } else {
            onPrimaryContainer.copy(alpha = 0.45f)
        },
        dangerInk = onPrimaryContainer,
        dangerContainer = primaryContainer,
        subtleBorder = hairline
    )

    return DuotonePalette(
        colorScheme = scheme,
        extendedColors = extended,
        effectiveIsDark = effectiveIsDark
    )
}

/**
 * Derives a complete Light or Dark palette for any seed color across all 4 [ColorStyle] flavors:
 * - [ColorStyle.VIVID]: crisp neutral canvas + high-clarity accent
 * - [ColorStyle.TINTED]: atmospheric canvas & cards gently infused with the seed hue
 * - [ColorStyle.SOFT]: gentle muted low-saturation accent on calm paper/charcoal surfaces
 * - [ColorStyle.MONOCHROME]: pure achromatic editorial ink/porcelain tones
 */
internal fun buildStyledPalette(
    seedPrimary: Color,
    darkTheme: Boolean,
    style: ColorStyle,
    liquidGlassLevel: LiquidGlassLevel = LiquidGlassLevel.STANDARD,
    cardCornerRadiusDp: Float = 22f
): DuotonePalette {
    val isMono = style == ColorStyle.MONOCHROME
    val primary = when (style) {
        ColorStyle.VIVID -> seedPrimary
        ColorStyle.TINTED -> seedPrimary
        ColorStyle.SOFT -> lerp(
            seedPrimary,
            if (darkTheme) Color(0xFF9EA8BC) else Color(0xFF5D667A),
            0.30f
        )
        ColorStyle.MONOCHROME -> if (darkTheme) Color(0xFFECEFF6) else Color(0xFF14171F)
    }
    val darkInk = Color(0xFF10131A)
    val onPrimary = accessibleOnColor(primary, darkInk)

    val bg: Color
    val card: Color
    val secondaryCard: Color
    val insetBg: Color
    val sheetBg: Color
    val sheetCard: Color
    val divider: Color
    val shadowColor: Color
    val onBg: Color
    val onSurfaceVar: Color
    val secondary: Color

    if (darkTheme) {
        onBg = TextPrimaryDark
        onSurfaceVar = TextSecondaryDark
        when (style) {
            ColorStyle.VIVID -> {
                bg = IosDarkBackground
                card = IosDarkCard
                secondaryCard = IosDarkSecondaryCard
                insetBg = IosDarkInset
                sheetBg = IosDarkSheet
                sheetCard = IosDarkSheetCard
                divider = HairlineDark
                secondary = IosIndigoDark
            }
            ColorStyle.TINTED -> {
                bg = lerp(Color(0xFF0E1015), seedPrimary, 0.085f)
                card = lerp(Color(0xFF191B22), seedPrimary, 0.105f)
                secondaryCard = lerp(Color(0xFF232630), seedPrimary, 0.125f)
                insetBg = lerp(Color(0xFF2D313D), seedPrimary, 0.14f)
                sheetBg = lerp(Color(0xFF15171F), seedPrimary, 0.095f)
                sheetCard = lerp(Color(0xFF20232D), seedPrimary, 0.115f)
                divider = Color.White.copy(alpha = 0.095f)
                secondary = lerp(seedPrimary, Color.White, 0.18f)
            }
            ColorStyle.SOFT -> {
                bg = Color(0xFF121318)
                card = Color(0xFF1C1D24)
                secondaryCard = Color(0xFF262830)
                insetBg = Color(0xFF31333D)
                sheetBg = Color(0xFF181920)
                sheetCard = Color(0xFF23252E)
                divider = Color.White.copy(alpha = 0.085f)
                secondary = lerp(primary, Color(0xFFAEB7C8), 0.25f)
            }
            ColorStyle.MONOCHROME -> {
                bg = Color(0xFF0B0B0E)
                card = Color(0xFF16161A)
                secondaryCard = Color(0xFF212228)
                insetBg = Color(0xFF2C2D35)
                sheetBg = Color(0xFF131317)
                sheetCard = Color(0xFF1E1F25)
                divider = Color.White.copy(alpha = 0.095f)
                secondary = Color(0xFFC9CFD9)
            }
        }
        shadowColor = Color(0x70000000)
    } else {
        onBg = TextPrimaryLight
        onSurfaceVar = TextSecondaryLight
        when (style) {
            ColorStyle.VIVID -> {
                bg = IosLightBackground
                card = IosLightCard
                secondaryCard = IosLightSecondaryCard
                insetBg = IosLightInset
                sheetBg = IosLightSheet
                sheetCard = IosLightSheetCard
                divider = HairlineLight
                secondary = IosIndigo
            }
            ColorStyle.TINTED -> {
                bg = lerp(Color(0xFFF2F2F7), seedPrimary, 0.07f)
                card = lerp(Color.White, seedPrimary, 0.018f)
                secondaryCard = lerp(Color(0xFFECEEF3), seedPrimary, 0.08f)
                insetBg = lerp(Color(0xFFE3E5EC), seedPrimary, 0.10f)
                sheetBg = lerp(Color(0xFFF6F7FB), seedPrimary, 0.05f)
                sheetCard = lerp(Color.White, seedPrimary, 0.02f)
                divider = lerp(Color(0x193C3C43), seedPrimary, 0.20f)
                secondary = lerp(seedPrimary, Color(0xFF111216), 0.15f)
            }
            ColorStyle.SOFT -> {
                bg = Color(0xFFF4F4F6)
                card = Color(0xFFFFFFFF)
                secondaryCard = Color(0xFFEEEEF1)
                insetBg = Color(0xFFE4E4E8)
                sheetBg = Color(0xFFF7F7F9)
                sheetCard = Color(0xFFFFFFFF)
                divider = Color(0x163C3C43)
                secondary = lerp(primary, Color(0xFF5A6478), 0.22f)
            }
            ColorStyle.MONOCHROME -> {
                bg = Color(0xFFF2F2F4)
                card = Color(0xFFFFFFFF)
                secondaryCard = Color(0xFFECECEF)
                insetBg = Color(0xFFE3E3E7)
                sheetBg = Color(0xFFF6F6F8)
                sheetCard = Color(0xFFFFFFFF)
                divider = Color(0x183C3C43)
                secondary = Color(0xFF474D59)
            }
        }
        shadowColor = Color(0x140E1118)
    }

    val primaryContainer = when {
        isMono && darkTheme -> Color.White.copy(alpha = 0.16f)
        isMono && !darkTheme -> Color(0xFF14171F).copy(alpha = 0.10f)
        darkTheme -> primary.copy(alpha = 0.22f)
        else -> primary.copy(alpha = 0.13f)
    }
    val onPrimaryContainer = if (
        isMono ||
        contrastRatio(card, primary) < 4.5f ||
        contrastRatio(primaryContainer.compositeOver(card), primary) < 4.5f
    ) {
        onBg
    } else {
        primary
    }
    val onSecondaryContainer = if (contrastRatio(card, secondary) >= 4.5f) secondary else onBg

    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = accessibleOnColor(secondary, darkInk),
            secondaryContainer = secondary.copy(alpha = 0.20f),
            onSecondaryContainer = onSecondaryContainer,
            background = bg,
            onBackground = onBg,
            surface = card,
            onSurface = onBg,
            surfaceVariant = secondaryCard,
            onSurfaceVariant = onSurfaceVar,
            error = IosRedDark,
            onError = accessibleOnColor(IosRedDark, darkInk),
            outline = divider
        )
    } else {
        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = accessibleOnColor(secondary, darkInk),
            secondaryContainer = secondary.copy(alpha = 0.12f),
            onSecondaryContainer = onSecondaryContainer,
            background = bg,
            onBackground = onBg,
            surface = card,
            onSurface = onBg,
            surfaceVariant = secondaryCard,
            onSurfaceVariant = onSurfaceVar,
            error = IosRed,
            onError = accessibleOnColor(IosRed, darkInk),
            outline = divider
        )
    }

    val extended = OmniExtendedColors(
        cardBackground = card,
        secondaryCardBackground = secondaryCard,
        insetBackground = insetBg,
        glassSurface = card.copy(alpha = if (darkTheme) 0.74f else 0.76f),
        glassBorder = if (darkTheme) GlassBorderDark else GlassBorderLight,
        hairlineDivider = divider,
        cardShadowColor = shadowColor,
        sheetBackground = sheetBg,
        sheetCardBackground = sheetCard,
        sheetBorderTop = if (darkTheme) Color(0x28FFFFFF) else Color(0x1C3C3C43),
        sheetScrim = if (darkTheme) Color(0x7A000000) else Color(0x33000000),
        success = if (isMono) onBg else if (darkTheme) IosEmeraldDark else IosEmerald,
        warning = if (isMono) onSurfaceVar else if (darkTheme) IosOrangeDark else IosOrange,
        isDark = darkTheme,
        isDuotoneTheme = false,
        isMonochromeStyle = isMono,
        primaryOutlineColor = Color.Transparent,
        liquidGlassLevel = liquidGlassLevel,
        cardCornerRadiusDp = cardCornerRadiusDp,
        accentInk = onPrimaryContainer,
        accentContainer = primaryContainer,
        accentOutline = if (isMono) {
            onBg.copy(alpha = if (darkTheme) 0.32f else 0.24f)
        } else {
            primary.copy(alpha = if (darkTheme) 0.42f else 0.32f)
        },
        dangerInk = if (isMono) onBg else if (darkTheme) IosRedDark else IosRed,
        dangerContainer = if (isMono) {
            onBg.copy(alpha = if (darkTheme) 0.14f else 0.08f)
        } else {
            (if (darkTheme) IosRedDark else IosRed).copy(alpha = if (darkTheme) 0.20f else 0.12f)
        },
        subtleBorder = divider
    )

    return DuotonePalette(
        colorScheme = scheme,
        extendedColors = extended,
        effectiveIsDark = darkTheme
    )
}

@Composable
fun OmniFormatTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = false,
    accentPreset: AccentPreset = AccentPreset.IOS_BLUE,
    colorStyle: ColorStyle = ColorStyle.VIVID,
    customAccentEnabled: Boolean = false,
    customAccentArgb: Long = 0xFF0A84FFL,
    duotonePreset: DuotonePreset? = DuotonePreset.EBONY_TEA_ROSE,
    duotoneSwapped: Boolean = true,
    liquidGlassLevel: LiquidGlassLevel = LiquidGlassLevel.STANDARD,
    cardCornerRadiusDp: Float = 28f,
    tileStyle: TileStyle = TileStyle.STAMP_SLOT,
    sliderStyle: SliderStyle = SliderStyle.SEA_WAVE,
    appLanguage: AppLanguage = AppLanguage.ZH_CN,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val modeDarkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val context = LocalContext.current
    val useDynamicColor = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val duotonePalette = remember(
        useDynamicColor,
        duotonePreset,
        duotoneSwapped,
        liquidGlassLevel,
        cardCornerRadiusDp
    ) {
        if (!useDynamicColor && duotonePreset != null) {
            buildDuotonePalette(
                base = Color(duotonePreset.resolvedBaseArgb(duotoneSwapped)),
                clash = Color(duotonePreset.resolvedClashArgb(duotoneSwapped)),
                liquidGlassLevel = liquidGlassLevel,
                cardCornerRadiusDp = cardCornerRadiusDp
            )
        } else {
            null
        }
    }

    val effectiveIsDark = duotonePalette?.effectiveIsDark ?: modeDarkTheme

    val resolvedPrimary = remember(customAccentEnabled, customAccentArgb, modeDarkTheme, accentPreset) {
        val raw = if (customAccentEnabled) {
            Color(customAccentArgb)
        } else {
            Color(if (modeDarkTheme) accentPreset.darkPrimaryArgb else accentPreset.lightPrimaryArgb)
        }
        if (customAccentEnabled) ensureAccessiblePrimary(raw, modeDarkTheme) else raw
    }

    val styledPalette = remember(useDynamicColor, duotonePalette, modeDarkTheme, resolvedPrimary, colorStyle, liquidGlassLevel, cardCornerRadiusDp) {
        if (!useDynamicColor && duotonePalette == null) {
            buildStyledPalette(
                seedPrimary = resolvedPrimary,
                darkTheme = modeDarkTheme,
                style = colorStyle,
                liquidGlassLevel = liquidGlassLevel,
                cardCornerRadiusDp = cardCornerRadiusDp
            )
        } else {
            null
        }
    }

    val targetColorScheme = remember(useDynamicColor, duotonePalette, styledPalette, modeDarkTheme, context) {
        when {
            useDynamicColor -> {
                if (modeDarkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            duotonePalette != null -> duotonePalette.colorScheme
            styledPalette != null -> styledPalette.colorScheme
            modeDarkTheme -> buildDarkColorScheme(resolvedPrimary)
            else -> buildLightColorScheme(resolvedPrimary)
        }
    }

    val targetExtended = remember(useDynamicColor, duotonePalette, styledPalette, modeDarkTheme, targetColorScheme, liquidGlassLevel, cardCornerRadiusDp) {
        when {
            duotonePalette != null -> duotonePalette.extendedColors
            styledPalette != null -> styledPalette.extendedColors
            modeDarkTheme -> OmniExtendedColors(
                cardBackground = targetColorScheme.surfaceContainer,
                secondaryCardBackground = targetColorScheme.surfaceContainerHigh,
                insetBackground = targetColorScheme.surfaceContainerHighest,
                glassSurface = targetColorScheme.surface.copy(alpha = 0.74f),
                glassBorder = GlassBorderDark,
                hairlineDivider = HairlineDark,
                cardShadowColor = Color(0x70000000),
                sheetBackground = targetColorScheme.surfaceContainerHigh,
                sheetCardBackground = targetColorScheme.surfaceContainerHighest,
                sheetBorderTop = Color(0x28FFFFFF),
                sheetScrim = Color(0x7A000000),
                success = IosEmeraldDark,
                warning = IosOrange,
                isDark = true,
                isDuotoneTheme = false,
                isMonochromeStyle = false,
                primaryOutlineColor = Color.Transparent,
                liquidGlassLevel = liquidGlassLevel,
                cardCornerRadiusDp = cardCornerRadiusDp,
                accentInk = targetColorScheme.onPrimaryContainer,
                accentContainer = targetColorScheme.primaryContainer,
                accentOutline = targetColorScheme.primary.copy(alpha = 0.42f),
                dangerInk = targetColorScheme.error,
                dangerContainer = targetColorScheme.errorContainer,
                subtleBorder = HairlineDark
            )
            else -> OmniExtendedColors(
                cardBackground = targetColorScheme.surface,
                secondaryCardBackground = targetColorScheme.surfaceContainerLow,
                insetBackground = targetColorScheme.surfaceContainerHighest,
                glassSurface = targetColorScheme.surface.copy(alpha = 0.76f),
                glassBorder = GlassBorderLight,
                hairlineDivider = HairlineLight,
                cardShadowColor = Color(0x140E1118),
                sheetBackground = targetColorScheme.surfaceContainerLowest,
                sheetCardBackground = targetColorScheme.surfaceContainerLow,
                sheetBorderTop = Color(0x1C3C3C43),
                sheetScrim = Color(0x33000000),
                success = IosEmerald,
                warning = IosOrange,
                isDark = false,
                isDuotoneTheme = false,
                isMonochromeStyle = false,
                primaryOutlineColor = Color.Transparent,
                liquidGlassLevel = liquidGlassLevel,
                cardCornerRadiusDp = cardCornerRadiusDp,
                accentInk = targetColorScheme.onPrimaryContainer,
                accentContainer = targetColorScheme.primaryContainer,
                accentOutline = targetColorScheme.primary.copy(alpha = 0.32f),
                dangerInk = targetColorScheme.error,
                dangerContainer = targetColorScheme.errorContainer,
                subtleBorder = HairlineLight
            )
        }
    }

    // G5 smooth theme crossfade for primary, background, and surface transitions
    val reducedMotion = rememberReducedMotion()
    val animSpec = remember(reducedMotion) {
        if (reducedMotion) snap<Color>() else tween<Color>(durationMillis = 220, easing = FastOutSlowInEasing)
    }
    val animBg by animateColorAsState(targetColorScheme.background, animSpec, label = "theme_bg")
    val animSurface by animateColorAsState(targetColorScheme.surface, animSpec, label = "theme_surface")
    val animPrimary by animateColorAsState(targetColorScheme.primary, animSpec, label = "theme_primary")
    val animCardBg by animateColorAsState(targetExtended.cardBackground, animSpec, label = "theme_card")
    val animSecCardBg by animateColorAsState(targetExtended.secondaryCardBackground, animSpec, label = "theme_sec_card")
    val animInsetBg by animateColorAsState(targetExtended.insetBackground, animSpec, label = "theme_inset")

    val colorScheme = targetColorScheme.copy(
        background = animBg,
        surface = animSurface,
        primary = animPrimary
    )
    val extendedColors = targetExtended.copy(
        cardBackground = animCardBg,
        secondaryCardBackground = animSecCardBg,
        insetBackground = animInsetBg,
        tileStyle = tileStyle,
        sliderStyle = sliderStyle
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        androidx.compose.runtime.SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !effectiveIsDark
                isAppearanceLightNavigationBars = !effectiveIsDark
            }
        }
    }

    val strings = stringsForLanguage(appLanguage)
    CompositionLocalProvider(
        LocalOmniColors provides extendedColors,
        LocalOmniStrings provides strings
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = OmniTypography,
            content = content
        )
    }
}

/**
 * Clamps extreme custom accent colors (e.g. pure white in Light mode or pure black in Dark mode)
 * so primary text, icons, and filled buttons remain readable against theme surfaces.
 */
internal fun ensureAccessiblePrimary(color: Color, darkTheme: Boolean): Color {
    val r = color.red.coerceIn(0f, 1f)
    val g = color.green.coerceIn(0f, 1f)
    val b = color.blue.coerceIn(0f, 1f)
    val lum = color.luminance()
    if (!darkTheme && lum <= 0.55f) return color
    if (darkTheme && lum >= 0.14f) return color

    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    val delta = maxC - minC
    var h = when {
        delta <= 1e-6f -> 0f
        maxC == r -> 60f * (((g - b) / delta) % 6f)
        maxC == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    if (h < 0f) h += 360f
    val s = if (maxC <= 1e-6f) 0f else delta / maxC
    var v = maxC
    if (!darkTheme && lum > 0.55f) {
        v = v.coerceAtMost(0.58f)
        if (s < 0.15f) v = v.coerceAtMost(0.42f)
    } else if (darkTheme && lum < 0.14f) {
        v = v.coerceAtLeast(0.56f)
    }

    val c = v * s
    val x = c * (1f - kotlin.math.abs((h / 60f) % 2f - 1f))
    val m = v - c
    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = color.alpha
    )
}
