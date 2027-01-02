package com.omniformat.app.ui.components

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.OmniExtendedColors
import com.omniformat.app.ui.theme.contrastRatio
import com.omniformat.app.ui.theme.domainAccentFor

/**
 * Clean solid SurfaceLevel.card Squircle container matching prism_ui's zero-glass card hierarchy.
 * Relies on crisp tonal contrast against the page surface rather than heavy shadows or glossy rims.
 */
@Composable
fun OmniCard(
    modifier: Modifier = Modifier,
    shape: Shape = squircleShape(LocalOmniColors.current.cardCornerRadiusDp),
    containerColor: Color = LocalOmniColors.current.cardBackground,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    borderColor: Color = LocalOmniColors.current.hairlineDivider,
    @Suppress("UNUSED_PARAMETER") elevated: Boolean = true,
    content: @Composable () -> Unit
) {
    val omniColors = LocalOmniColors.current
    // Keep standard cards 100% pure & borderless like prism_ui; preserve explicit custom borders & Duotone outlines
    val borderStroke = remember(omniColors.isDuotoneTheme, borderColor, omniColors.hairlineDivider) {
        when {
            omniColors.isDuotoneTheme -> BorderStroke(0.65.dp, borderColor)
            borderColor != omniColors.hairlineDivider -> BorderStroke(0.65.dp, borderColor)
            else -> null
        }
    }

    Surface(
        modifier = modifier,
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        border = borderStroke,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        content = content
    )
}

/**
 * Frameless architectural I2 monoline glyph with automatic semantic & duotone contrast tinting
 * (zero outer box/tray clutter, matching the airy sea-breeze editorial visual system).
 */
@Composable
fun DomainIconBadge(
    icon: ImageVector,
    category: MediaCategory,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    iconSize: Dp = 24.dp
) {
    val omniColors = LocalOmniColors.current
    val primary = MaterialTheme.colorScheme.primary
    val onPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer
    val onSurface = MaterialTheme.colorScheme.onSurface
    val accent = remember(category, omniColors.isDark) {
        domainAccentFor(category, omniColors.isDark)
    }
    val resolvedContent = when {
        omniColors.isDuotoneTheme -> when {
            contrastRatio(omniColors.cardBackground, onPrimaryContainer) >= 3.0f -> onPrimaryContainer
            contrastRatio(omniColors.cardBackground, primary) >= 2.8f -> primary
            else -> onSurface
        }
        omniColors.isMonochromeStyle -> onSurface
        else -> accent.content
    }

    Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = resolvedContent,
        modifier = modifier.size(iconSize)
    )
}

/**
 * Clean architectural prism_ui primary CTA button: pure solid accent fill, continuous squircle corners,
 * crisp spring press scale, and zero glowing neon shadows or glossy gradients.
 */
@Composable
fun OmniPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 50.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp),
    content: @Composable RowScope.() -> Unit
) {
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val interaction = remember { MutableInteractionSource() }
    val buttonShape = remember { SquircleShape(16.dp) }

    val bgColor = if (enabled) primary else omniColors.insetBackground
    val outlineColor = if (enabled && omniColors.isDuotoneTheme && omniColors.primaryOutlineColor != Color.Transparent) {
        omniColors.primaryOutlineColor
    } else {
        Color.Transparent
    }

    Box(
        modifier = modifier
            .heightIn(min = height.coerceAtLeast(48.dp))
            .then(
                if (enabled) {
                    Modifier.liquidPressScale(interaction, pressedScaleX = 0.975f, pressedScaleY = 0.965f)
                } else {
                    Modifier
                }
            )
            .clip(buttonShape)
            .background(bgColor)
            .pressSurfaceGlow(
                interactionSource = interaction,
                glowColor = onPrimary,
                maxAlpha = if (enabled) 0.14f else 0f
            )
            .then(
                if (outlineColor != Color.Transparent) {
                    Modifier.border(0.75.dp, outlineColor, buttonShape)
                } else {
                    Modifier
                }
            )
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(contentPadding),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(
            LocalContentColor provides if (enabled) {
                onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
            }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                content = content
            )
        }
    }
}

/**
 * Restrained prism_ui floating frosted circle button with crisp 0.67dp corner-weighted specular rim.
 */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdropLayer: GraphicsLayer? = null
) {
    val omniColors = LocalOmniColors.current
    val glassLevel = omniColors.liquidGlassLevel
    val interactionSource = remember { MutableInteractionSource() }
    val buttonOrigin = remember { mutableStateOf(Offset.Zero) }
    val hasOpticalLens = backdropLayer != null &&
        glassLevel != LiquidGlassLevel.NONE &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    val surfaceColor = remember(glassLevel, omniColors.isDark, omniColors.isDuotoneTheme, omniColors.cardBackground, hasOpticalLens) {
        when {
            omniColors.isDuotoneTheme || glassLevel == LiquidGlassLevel.NONE -> omniColors.cardBackground
            hasOpticalLens -> Color.Transparent
            omniColors.isDark -> Color(0xFF22242C).copy(alpha = 0.86f)
            else -> Color.White.copy(alpha = 0.88f)
        }
    }
    val rimWidth = if (glassLevel == LiquidGlassLevel.NONE) 0.55.dp else 0.67.dp
    val rimBrush = remember(glassLevel, omniColors.isDark, omniColors.isDuotoneTheme, omniColors.hairlineDivider) {
        if (omniColors.isDuotoneTheme || glassLevel == LiquidGlassLevel.NONE) {
            Brush.verticalGradient(listOf(omniColors.hairlineDivider, omniColors.hairlineDivider))
        } else {
            Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = if (omniColors.isDark) 0.24f else 0.92f),
                    Color.White.copy(alpha = if (omniColors.isDark) 0.06f else 0.18f),
                    Color.White.copy(alpha = if (omniColors.isDark) 0.14f else 0.56f)
                )
            )
        }
    }

    Box(
        modifier = modifier
            .omniMinTouchTarget()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .liquidPressScale(interactionSource, pressedScaleX = 0.91f, pressedScaleY = 0.91f)
                .shadow(
                    elevation = if (omniColors.isDark) 8.dp else 6.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = if (omniColors.isDark) Color(0x80000000) else Color(0x16000000),
                    spotColor = if (omniColors.isDark) Color(0x80000000) else Color(0x14000000)
                )
                .onGloballyPositioned { coords ->
                    val pos = coords.positionInRoot()
                    if (buttonOrigin.value != pos) {
                        buttonOrigin.value = pos
                    }
                }
                .clip(CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (hasOpticalLens) {
                val buttonOpticalTint = remember(omniColors.isDark, omniColors.isDuotoneTheme, omniColors.cardBackground) {
                    when {
                        omniColors.isDuotoneTheme -> omniColors.cardBackground.copy(alpha = 0.78f)
                        omniColors.isDark -> Color(0xFF22242C).copy(alpha = 0.72f)
                        else -> Color.White.copy(alpha = 0.74f)
                    }
                }
                OpticalLiquidGlassBackdrop(
                    backdropLayer = backdropLayer!!,
                    glassLevel = glassLevel,
                    isDark = omniColors.isDark,
                    isDuotoneTheme = omniColors.isDuotoneTheme,
                    isMonochromeStyle = omniColors.isMonochromeStyle,
                    tintColor = buttonOpticalTint,
                    cornerRadius = 20.dp,
                    bevelWidth = 8.dp,
                    refraction = 3.dp,
                    magnification = 1.0f,
                    blurOverride = 12.dp,
                    dispersionScale = 0f,
                    originProvider = { buttonOrigin.value },
                    modifier = Modifier.matchParentSize()
                )
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(surfaceColor)
                    .pressSurfaceGlow(
                        interactionSource = interactionSource,
                        glowColor = MaterialTheme.colorScheme.onSurface,
                        maxAlpha = 0.08f
                    )
                    .border(rimWidth, rimBrush, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

/**
 * Refined pill drag handle for ModalBottomSheets matching OmniFormat's optical glass language.
 */
@Composable
fun OmniSheetDragHandle(modifier: Modifier = Modifier) {
    val omniColors = LocalOmniColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(38.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(
                    if (omniColors.isDark) {
                        Color.White.copy(alpha = 0.26f)
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
                    }
                )
        )
    }
}

/**
 * Subtle curved highlight outline along the top arch of bottom sheets so the sheet boundary
 * remains crisp and distinct from underlying cards in both Dark and Light themes.
 */
fun Modifier.sheetBoundaryBorder(
    omniColors: OmniExtendedColors,
    topCornerRadius: Dp = 28.dp
): Modifier = this.drawWithCache {
    val strokeWidthPx = 1.05.dp.toPx()
    val cornerPx = topCornerRadius.toPx()
    val cornerRadius = CornerRadius(cornerPx, cornerPx)
    val stroke = Stroke(width = strokeWidthPx)
    val topPeak = if (omniColors.isDark) {
        Color.White.copy(alpha = if (omniColors.liquidGlassLevel == LiquidGlassLevel.ULTRA) 0.28f else 0.18f)
    } else {
        omniColors.sheetBorderTop
    }
    val borderBrush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to topPeak,
            0.16f to topPeak.copy(alpha = topPeak.alpha * 0.28f),
            1.0f to Color.Transparent
        )
    )
    onDrawWithContent {
        drawContent()
        drawRoundRect(
            brush = borderBrush,
            cornerRadius = cornerRadius,
            style = stroke
        )
    }
}
