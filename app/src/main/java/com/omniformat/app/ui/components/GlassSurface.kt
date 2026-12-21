package com.omniformat.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.OmniExtendedColors
import com.omniformat.app.ui.theme.contrastRatio
import com.omniformat.app.ui.theme.domainAccentFor
import kotlin.math.roundToInt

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
    val resolvedShape = remember(shape, omniColors.cardCornerRadiusDp) {
        if (shape is RoundedCornerShape) squircleShape(omniColors.cardCornerRadiusDp) else shape
    }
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
        shape = resolvedShape,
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
            .height(height)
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
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(contentPadding),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides if (enabled) {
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
 * Translucent glassmorphism container with hairline border.
 */
@Composable
fun GlassContainer(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    content: @Composable BoxScope.() -> Unit
) {
    val omniColors = LocalOmniColors.current
    Box(
        modifier = modifier
            .clip(shape)
            .background(omniColors.glassSurface)
            .border(0.5.dp, omniColors.glassBorder, shape),
        content = content
    )
}

/**
 * Seamless radial ambient glow layer without hard bounding-box clipping seams.
 */
@Composable
fun AmbientBlurGlow(
    color: Color,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") blurRadius: Dp = 42.dp
) {
    Box(
        modifier = modifier.background(
            brush = Brush.radialGradient(
                colors = listOf(
                    color,
                    color.copy(alpha = color.alpha * 0.45f),
                    Color.Transparent
                )
            ),
            shape = CircleShape
        )
    )
}

/**
 * Tactile spring press bounce shared across interactive buttons & liquid glass controls.
 * Implemented via [ModifierNodeElement] + [LayoutModifierNode] so list scrolling skips cleanly
 * without subcomposition overhead.
 */
fun Modifier.liquidPressScale(
    interactionSource: InteractionSource,
    pressedScaleX: Float = 0.96f,
    pressedScaleY: Float = 0.94f
): Modifier = this then LiquidPressScaleElement(interactionSource, pressedScaleX, pressedScaleY)

private data class LiquidPressScaleElement(
    val interactionSource: InteractionSource,
    val pressedScaleX: Float,
    val pressedScaleY: Float
) : ModifierNodeElement<LiquidPressScaleNode>() {
    override fun create(): LiquidPressScaleNode =
        LiquidPressScaleNode(interactionSource, pressedScaleX, pressedScaleY)

    override fun update(node: LiquidPressScaleNode) {
        node.updateParams(interactionSource, pressedScaleX, pressedScaleY)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "liquidPressScale"
        properties["pressedScaleX"] = pressedScaleX
        properties["pressedScaleY"] = pressedScaleY
    }
}

private class LiquidPressScaleNode(
    private var interactionSource: InteractionSource,
    private var pressedScaleX: Float,
    private var pressedScaleY: Float
) : Modifier.Node(), LayoutModifierNode {
    private val pressProgress = Animatable(0f)
    private var collectJob: Job? = null
    private val animSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
    }

    fun updateParams(source: InteractionSource, sx: Float, sy: Float) {
        pressedScaleX = sx
        pressedScaleY = sy
        if (interactionSource !== source) {
            interactionSource = source
            if (isAttached) startCollecting()
        }
    }

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob = coroutineScope.launch {
            val activePresses = mutableListOf<PressInteraction.Press>()
            var wasPressed = false
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> activePresses.add(interaction)
                    is PressInteraction.Release -> activePresses.remove(interaction.press)
                    is PressInteraction.Cancel -> activePresses.remove(interaction.press)
                }
                val isPressed = activePresses.isNotEmpty()
                if (isPressed != wasPressed) {
                    wasPressed = isPressed
                    launch {
                        pressProgress.animateTo(if (isPressed) 1f else 0f, animSpec)
                    }
                }
            }
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val p = pressProgress.value
                scaleX = 1f - (1f - pressedScaleX) * p
                scaleY = 1f - (1f - pressedScaleY) * p
            }
        }
    }
}

/**
 * Fingertip-anchored optical press glow (G5) implemented as a zero-recomposition [ModifierNodeElement].
 * Emits a whisper-soft radial crystal bloom at the exact tap coordinate without triggering layout.
 */
fun Modifier.pressSurfaceGlow(
    interactionSource: InteractionSource,
    glowColor: Color = Color.White,
    maxAlpha: Float = 0.16f
): Modifier = this then PressSurfaceGlowElement(interactionSource, glowColor, maxAlpha)

private data class PressSurfaceGlowElement(
    val interactionSource: InteractionSource,
    val glowColor: Color,
    val maxAlpha: Float
) : ModifierNodeElement<PressSurfaceGlowNode>() {
    override fun create(): PressSurfaceGlowNode =
        PressSurfaceGlowNode(interactionSource, glowColor, maxAlpha)

    override fun update(node: PressSurfaceGlowNode) {
        node.updateParams(interactionSource, glowColor, maxAlpha)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "pressSurfaceGlow"
        properties["maxAlpha"] = maxAlpha
    }
}

private class PressSurfaceGlowNode(
    private var interactionSource: InteractionSource,
    private var glowColor: Color,
    private var maxAlpha: Float
) : Modifier.Node(), DrawModifierNode {
    private val glowAlpha = Animatable(0f)
    private var pressOffset: Offset = Offset.Unspecified
    private var collectJob: Job? = null

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
    }

    fun updateParams(source: InteractionSource, color: Color, alpha: Float) {
        glowColor = color
        maxAlpha = alpha
        if (interactionSource !== source) {
            interactionSource = source
            if (isAttached) startCollecting()
        }
        invalidateDraw()
    }

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob = coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        pressOffset = interaction.pressPosition
                        launch {
                            glowAlpha.animateTo(1f, tween(durationMillis = 120, easing = FastOutSlowInEasing))
                        }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        launch {
                            glowAlpha.animateTo(0f, tween(durationMillis = 320, easing = FastOutSlowInEasing))
                        }
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val a = glowAlpha.value * maxAlpha
        if (a <= 0.004f) return
        val center = if (pressOffset != Offset.Unspecified) {
            pressOffset
        } else {
            Offset(size.width * 0.5f, size.height * 0.5f)
        }
        val radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.72f
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(glowColor.copy(alpha = a), Color.Transparent),
                center = center,
                radius = radius
            )
        )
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
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU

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
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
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

/**
 * Draws curved specular liquid-glass reflections cleanly clipped inside a capsule without any
 * boxy shadow or rectangular blur clipping. Uses [drawWithCache] to avoid per-frame Brush churn.
 */
private fun Modifier.liquidGlassLensSurface(
    glassLevel: LiquidGlassLevel,
    @Suppress("UNUSED_PARAMETER") primary: Color,
    isDark: Boolean,
    pressIntensityProvider: () -> Float,
    shimmerProgressProvider: () -> Float
): Modifier = this.drawWithCache {
    if (glassLevel == LiquidGlassLevel.NONE) {
        return@drawWithCache onDrawWithContent { drawContent() }
    }
    val w = size.width
    val h = size.height
    val corner = CornerRadius(h / 2f, h / 2f)
    val baseTopAlpha = if (glassLevel == LiquidGlassLevel.ULTRA) 0.44f else 0.26f
    val topBaseBrush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to Color.White.copy(alpha = baseTopAlpha),
            0.35f to Color.White.copy(alpha = baseTopAlpha * 0.35f),
            0.72f to Color.Transparent
        ),
        startY = 0f,
        endY = h
    )
    val bottomTint = if (isDark) Color(0xFFBAE6FD) else Color.White
    val bottomBaseBrush = if (glassLevel == LiquidGlassLevel.ULTRA) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.62f to Color.Transparent,
                0.90f to bottomTint.copy(alpha = 0.20f),
                1.0f to Color.White.copy(alpha = 0.34f)
            ),
            startY = 0f,
            endY = h
        )
    } else null
    val radialBloomBrush = Brush.radialGradient(
        colors = listOf(
            Color.White.copy(alpha = if (glassLevel == LiquidGlassLevel.ULTRA) 0.32f else 0.18f),
            Color.Transparent
        ),
        center = Offset(w / 2f, h / 2f),
        radius = (w * 0.65f).coerceAtLeast(1f)
    )
    onDrawWithContent {
        drawContent()
        val pressIntensity = pressIntensityProvider()
        val shimmerProgress = shimmerProgressProvider()
        drawRoundRect(brush = topBaseBrush, cornerRadius = corner)
        if (bottomBaseBrush != null) {
            drawRoundRect(brush = bottomBaseBrush, cornerRadius = corner)
        }
        if (pressIntensity > 0.01f) {
            drawRoundRect(brush = radialBloomBrush, cornerRadius = corner, alpha = pressIntensity.coerceIn(0f, 1f))
        }
        if (glassLevel == LiquidGlassLevel.ULTRA && shimmerProgress in 0.01f..0.99f) {
            val sweepX = w * (-0.3f + 1.6f * shimmerProgress)
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = 0.34f),
                        Color.Transparent
                    ),
                    start = Offset(sweepX - w * 0.35f, 0f),
                    end = Offset(sweepX + w * 0.35f, h)
                ),
                cornerRadius = corner
            )
        }
    }
}

/**
 * Shared MD3 Expressive + tactile iOS 26 Liquid Glass sliding capsule selector.
 * Supports tap press-squish bounce, horizontal drag scrubbing across options, and seamless
 * curved specular refraction with zero rectangular shadow artifacts.
 */
@Composable
fun <T> LiquidGlassCapsuleSelector(
    options: List<T>,
    selected: T,
    labelProvider: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val glassLevel = omniColors.liquidGlassLevel
    val primary = MaterialTheme.colorScheme.primary
    val count = options.size.coerceAtLeast(1)
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    var isAnyPressed by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(selectedIndex.toFloat()) }

    val targetFraction = if (isDragging) {
        dragFraction.coerceIn(0f, (count - 1).toFloat())
    } else {
        selectedIndex.toFloat()
    }

    val animatedFractionState = animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (isDragging) {
            spring(stiffness = Spring.StiffnessHigh)
        } else {
            spring(
                dampingRatio = when (glassLevel) {
                    LiquidGlassLevel.ULTRA -> 0.58f
                    LiquidGlassLevel.STANDARD -> 0.72f
                    LiquidGlassLevel.NONE -> 0.88f
                },
                stiffness = Spring.StiffnessMediumLow
            )
        },
        label = "capsule_slide_fraction"
    )

    val pressIntensityState = animateFloatAsState(
        targetValue = if (isAnyPressed || isDragging) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "capsule_press_intensity"
    )

    val shimmer = remember { Animatable(0f) }
    val impactBounce = remember { Animatable(1f) }
    var lastCommittedIndex by remember { mutableIntStateOf(selectedIndex) }
    var wasPressed by remember { mutableStateOf(false) }
    LaunchedEffect(selectedIndex, glassLevel) {
        if (selectedIndex != lastCommittedIndex) {
            if (glassLevel != LiquidGlassLevel.NONE) {
                impactBounce.snapTo(if (glassLevel == LiquidGlassLevel.ULTRA) 1.07f else 1.03f)
                impactBounce.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            } else {
                impactBounce.snapTo(1f)
            }
        }
    }
    LaunchedEffect(selectedIndex, isAnyPressed, glassLevel) {
        val indexChanged = selectedIndex != lastCommittedIndex
        val justPressed = isAnyPressed && !wasPressed
        lastCommittedIndex = selectedIndex
        wasPressed = isAnyPressed
        if (glassLevel == LiquidGlassLevel.ULTRA && (indexChanged || justPressed)) {
            shimmer.snapTo(0f)
            shimmer.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing)
            )
        }
    }

    val trackBgColor = if (omniColors.isDuotoneTheme) {
        omniColors.secondaryCardBackground
    } else {
        omniColors.insetBackground
    }

    val latestOptions by rememberUpdatedState(options)
    val latestSelected by rememberUpdatedState(selected)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latestIsRtl by rememberUpdatedState(isRtl)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(CircleShape)
            .background(trackBgColor)
            .then(
                if (omniColors.isDuotoneTheme) {
                    Modifier.border(0.5.dp, omniColors.hairlineDivider, CircleShape)
                } else {
                    Modifier
                }
            )
            .padding(4.dp)
            .pointerInput(count) {
                val trackPx = size.width.toFloat().coerceAtLeast(1f)
                val segPx = trackPx / count
                var lastDraggedIdx = -1
                fun logicalX(rawX: Float): Float = if (latestIsRtl) (trackPx - rawX) else rawX
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        lastDraggedIdx = latestOptions.indexOf(latestSelected).coerceIn(0, count - 1)
                        val lx = logicalX(offset.x)
                        dragFraction = ((lx - segPx * 0.5f) / segPx).coerceIn(0f, (count - 1).toFloat())
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val opts = latestOptions
                        val activeCount = opts.size.coerceAtLeast(1)
                        val lx = logicalX(change.position.x)
                        val nextIdx = ((lx / trackPx) * activeCount)
                            .toInt()
                            .coerceIn(0, activeCount - 1)
                        dragFraction = ((lx - segPx * 0.5f) / segPx)
                            .coerceIn(0f, (activeCount - 1).toFloat())
                        if (nextIdx != lastDraggedIdx) {
                            lastDraggedIdx = nextIdx
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            latestOnSelect(opts[nextIdx])
                        }
                    },
                    onDragEnd = {
                        isDragging = false
                        lastDraggedIdx = -1
                    },
                    onDragCancel = {
                        isDragging = false
                        lastDraggedIdx = -1
                    }
                )
            }
    ) {
        val segmentWidth = maxWidth / count
        val segmentWidthPx = with(density) { segmentWidth.toPx() }
        val allowLiftGlass = glassLevel != LiquidGlassLevel.NONE && !omniColors.isDuotoneTheme
        val calcScaleX = {
            val lift = pressIntensityState.value
            val dist = kotlin.math.abs(animatedFractionState.value - targetFraction).coerceIn(0f, 1f)
            if (!allowLiftGlass) {
                1f - 0.015f * lift
            } else {
                impactBounce.value + 0.035f * lift + 0.055f * dist
            }
        }
        val calcScaleY = {
            val lift = pressIntensityState.value
            val dist = kotlin.math.abs(animatedFractionState.value - targetFraction).coerceIn(0f, 1f)
            if (!allowLiftGlass) {
                1f - 0.015f * lift
            } else {
                1f + 0.07f * lift - 0.03f * dist
            }
        }

        val onPrimary = MaterialTheme.colorScheme.onPrimary
        // Exact prism_ui behavior: solid elevated white/graphite thumb at rest,
        // morphing into a clear translucent glass lens ONLY while pressed or dragged.
        val restThumbColor = remember(primary, omniColors.isDark, omniColors.isDuotoneTheme, omniColors.cardBackground) {
            when {
                omniColors.isDuotoneTheme -> primary
                !omniColors.isDark -> Color.White
                else -> Color(0xFF383A44)
            }
        }
        val liftedThumbColor = remember(omniColors.isDark) {
            if (omniColors.isDark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.48f)
        }
        val liftedRimColor = remember(omniColors.isDark) {
            Color.White.copy(alpha = if (omniColors.isDark) 0.42f else 0.90f)
        }

        // Sliding thumb: crisp solid at rest -> lifted clear glass lens during interaction
        Box(
            modifier = Modifier
                .offset { IntOffset((segmentWidthPx * animatedFractionState.value).roundToInt(), 0) }
                .width(segmentWidth)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleX = calcScaleX()
                    scaleY = calcScaleY()
                }
                .then(
                    if (!omniColors.isDark && !omniColors.isDuotoneTheme) {
                        Modifier.shadow(
                            elevation = 2.dp,
                            shape = CircleShape,
                            clip = false,
                            ambientColor = Color(0x18000000),
                            spotColor = Color(0x14000000)
                        )
                    } else {
                        Modifier
                    }
                )
                .clip(CircleShape)
                .drawWithCache {
                    val corner = CornerRadius(size.height / 2f, size.height / 2f)
                    val liftedStroke = Stroke(width = 0.85.dp.toPx())
                    val duotoneOutline = if (omniColors.isDuotoneTheme && omniColors.primaryOutlineColor != Color.Transparent) {
                        omniColors.primaryOutlineColor
                    } else {
                        Color.Transparent
                    }
                    val duotoneStroke = Stroke(width = 0.75.dp.toPx())
                    onDrawBehind {
                        val lift = if (allowLiftGlass) pressIntensityState.value.coerceIn(0f, 1f) else 0f
                        val fillColor = if (lift > 0.01f) lerp(restThumbColor, liftedThumbColor, lift) else restThumbColor
                        drawRoundRect(color = fillColor, cornerRadius = corner)
                        if (lift > 0.02f) {
                            drawRoundRect(
                                color = liftedRimColor.copy(alpha = liftedRimColor.alpha * lift),
                                cornerRadius = corner,
                                style = liftedStroke
                            )
                        } else if (duotoneOutline != Color.Transparent) {
                            drawRoundRect(
                                color = duotoneOutline,
                                cornerRadius = corner,
                                style = duotoneStroke
                            )
                        }
                    }
                }
        )

        // Foreground crisp text labels
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                val segmentInteraction = remember { MutableInteractionSource() }
                val segPressed by segmentInteraction.collectIsPressedAsState()
                LaunchedEffect(segPressed) {
                    if (segPressed) isAnyPressed = true
                    else isAnyPressed = false
                }

                val textColor by animateColorAsState(
                    targetValue = if (isSelected) {
                        if (omniColors.isDuotoneTheme) onPrimary
                        else MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "capsule_text_color"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = segmentInteraction,
                            indication = null
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(option)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = labelProvider(option),
                        style = MaterialTheme.typography.labelLarge,
                        color = textColor,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                }
            }
        }
    }
}

/**
 * Uniform-sized capsule toggle pill participating in the 3-tier Liquid Glass system
 * with spring squish & specular lens feedback on press.
 */
@Composable
fun LiquidGlassFormatPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val glassLevel = omniColors.liquidGlassLevel
    val primary = MaterialTheme.colorScheme.primary
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressIntensityState = animateFloatAsState(
        targetValue = if (isPressed) 1f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "pill_press_intensity"
    )
    val shimmer = remember { Animatable(0f) }
    LaunchedEffect(selected, glassLevel) {
        if (selected && glassLevel == LiquidGlassLevel.ULTRA) {
            shimmer.snapTo(0f)
            shimmer.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
            )
        }
    }

    val targetContainer = when {
        selected && glassLevel == LiquidGlassLevel.NONE -> primary
        selected && glassLevel == LiquidGlassLevel.STANDARD -> primary.copy(alpha = 0.86f)
        selected && glassLevel == LiquidGlassLevel.ULTRA -> primary.copy(alpha = 0.76f)
        !selected && glassLevel == LiquidGlassLevel.NONE -> Color.Transparent
        !selected && glassLevel == LiquidGlassLevel.STANDARD -> if (omniColors.isDark) {
            Color.White.copy(alpha = 0.06f)
        } else {
            Color.White.copy(alpha = 0.62f)
        }
        else -> if (omniColors.isDark) {
            Color.White.copy(alpha = 0.10f)
        } else {
            Color.White.copy(alpha = 0.80f)
        }
    }

    val containerColor by animateColorAsState(
        targetValue = targetContainer,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "pill_container"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "pill_content"
    )

    val borderStroke = when {
        glassLevel == LiquidGlassLevel.NONE -> BorderStroke(
            width = 0.8.dp,
            color = if (selected) primary else omniColors.hairlineDivider
        )
        glassLevel == LiquidGlassLevel.STANDARD -> BorderStroke(
            width = if (selected) 1.dp else 0.8.dp,
            brush = Brush.linearGradient(
                colors = if (selected) {
                    listOf(Color.White.copy(alpha = 0.62f), primary.copy(alpha = 0.6f))
                } else {
                    listOf(
                        Color.White.copy(alpha = if (omniColors.isDark) 0.24f else 0.9f),
                        omniColors.hairlineDivider
                    )
                }
            )
        )
        else -> BorderStroke(
            width = if (selected) 1.25.dp else 1.dp,
            brush = Brush.linearGradient(
                colors = if (selected) {
                    listOf(
                        Color.White.copy(alpha = 0.88f),
                        Color(0xFF7DD3FC).copy(alpha = 0.65f),
                        Color.White.copy(alpha = 0.30f)
                    )
                } else {
                    listOf(
                        Color.White.copy(alpha = if (omniColors.isDark) 0.40f else 0.98f),
                        primary.copy(alpha = 0.30f),
                        omniColors.hairlineDivider
                    )
                }
            )
        )
    }

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier
            .widthIn(min = 78.dp)
            .height(38.dp)
            .liquidPressScale(
                interactionSource = interactionSource,
                pressedScaleX = if (glassLevel == LiquidGlassLevel.ULTRA) 0.91f else 0.95f,
                pressedScaleY = if (glassLevel == LiquidGlassLevel.ULTRA) 0.91f else 0.95f
            ),
        shape = CircleShape,
        color = containerColor,
        border = borderStroke,
        shadowElevation = 0.dp
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .then(
                    if (selected) {
                        Modifier.liquidGlassLensSurface(
                            glassLevel = glassLevel,
                            primary = primary,
                            isDark = omniColors.isDark,
                            pressIntensityProvider = { pressIntensityState.value },
                            shimmerProgressProvider = { shimmer.value }
                        )
                    } else if (glassLevel != LiquidGlassLevel.NONE) {
                        Modifier.drawWithContent {
                            val press = pressIntensityState.value
                            if (press > 0.01f) {
                                drawRect(Color.White.copy(alpha = 0.14f * press))
                            }
                            drawContent()
                        }
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Faithful prism_ui binary Switch (52x32dp):
 * Crisp solid white circular thumb at rest on a borderless solid track;
 * lifts and stretches into a clear translucent liquid-glass lens ONLY while pressed.
 */
@Composable
fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val glassLevel = omniColors.liquidGlassLevel
    val primary = MaterialTheme.colorScheme.primary
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val allowLiftGlass = glassLevel != LiquidGlassLevel.NONE && !omniColors.isDuotoneTheme

    val trackColorState = animateColorAsState(
        targetValue = when {
            checked -> primary
            omniColors.isDuotoneTheme -> omniColors.secondaryCardBackground
            else -> omniColors.insetBackground
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "switch_track"
    )
    val liftProgressState = animateFloatAsState(
        targetValue = if (isPressed && allowLiftGlass) 1f else 0f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "switch_lift"
    )
    val thumbWidthDpState = animateFloatAsState(
        targetValue = if (isPressed && allowLiftGlass) 36f else 24f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "switch_thumb_stretch"
    )
    val thumbHeightDpState = animateFloatAsState(
        targetValue = if (isPressed && allowLiftGlass) 28f else 24f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "switch_thumb_height"
    )
    val thumbOffsetDpState = animateFloatAsState(
        targetValue = when {
            checked && isPressed && allowLiftGlass -> 12f
            checked -> 24f
            else -> 4f
        },
        animationSpec = spring(
            dampingRatio = 0.74f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "switch_thumb"
    )

    Box(
        modifier = modifier
            .width(52.dp)
            .height(32.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            }
            .drawWithCache {
                val trackRadius = CornerRadius(size.height / 2f, size.height / 2f)
                val duotoneStroke = if (omniColors.isDuotoneTheme) Stroke(width = 0.65.dp.toPx()) else null
                val duotoneBorderColor = if (checked && omniColors.primaryOutlineColor != Color.Transparent) {
                    omniColors.primaryOutlineColor
                } else {
                    omniColors.hairlineDivider
                }
                val restThumbColor = if (omniColors.isDuotoneTheme) {
                    if (checked) onPrimary else onSurface
                } else {
                    Color.White
                }
                val liftedThumbColor = Color.White.copy(alpha = 0.42f)
                val liftedRimStroke = Stroke(width = 1.dp.toPx())
                val liftedRimColor = Color.White.copy(alpha = 0.90f)
                val shadowColor = Color(0x22000000)
                val shadowOffsetY = 1.5.dp.toPx()

                onDrawBehind {
                    drawRoundRect(color = trackColorState.value, cornerRadius = trackRadius)
                    if (duotoneStroke != null) {
                        drawRoundRect(
                            color = duotoneBorderColor,
                            cornerRadius = trackRadius,
                            style = duotoneStroke
                        )
                    }
                    val lift = liftProgressState.value.coerceIn(0f, 1f)
                    val wPx = thumbWidthDpState.value.dp.toPx()
                    val hPx = thumbHeightDpState.value.dp.toPx()
                    val thumbY = (size.height - hPx) / 2f
                    val xRaw = thumbOffsetDpState.value.dp.toPx()
                    val xPx = if (isRtl) size.width - xRaw - wPx else xRaw
                    val thumbCorner = CornerRadius(hPx / 2f, hPx / 2f)

                    // Whisper resting drop shadow beneath the crisp white thumb
                    if (!omniColors.isDuotoneTheme) {
                        drawRoundRect(
                            color = shadowColor.copy(alpha = shadowColor.alpha * (1f - 0.3f * lift)),
                            topLeft = Offset(xPx, thumbY + shadowOffsetY),
                            size = Size(wPx, hPx),
                            cornerRadius = thumbCorner
                        )
                    }

                    val thumbColor = if (lift > 0.01f) {
                        lerp(restThumbColor, liftedThumbColor, lift)
                    } else {
                        restThumbColor
                    }
                    drawRoundRect(
                        color = thumbColor,
                        topLeft = Offset(xPx, thumbY),
                        size = Size(wPx, hPx),
                        cornerRadius = thumbCorner
                    )
                    if (lift > 0.02f) {
                        drawRoundRect(
                            color = liftedRimColor.copy(alpha = liftedRimColor.alpha * lift),
                            topLeft = Offset(xPx, thumbY),
                            size = Size(wPx, hPx),
                            cornerRadius = thumbCorner,
                            style = liftedRimStroke
                        )
                    }
                }
            }
    )
}

private fun liquidGlassShellBrush(
    glassLevel: LiquidGlassLevel,
    isDark: Boolean,
    primary: Color,
    cardBackground: Color,
    hasBackdropBlur: Boolean = false,
    isDuotoneTheme: Boolean = false
): Brush = if (isDuotoneTheme) {
    val a = if (hasBackdropBlur && glassLevel != LiquidGlassLevel.NONE) 0.86f else 0.96f
    Brush.verticalGradient(listOf(cardBackground.copy(alpha = a), cardBackground.copy(alpha = a)))
} else when (glassLevel) {
    LiquidGlassLevel.NONE -> Brush.verticalGradient(
        listOf(cardBackground, cardBackground)
    )
    LiquidGlassLevel.STANDARD -> if (isDark) {
        val aTop = if (hasBackdropBlur) 0.76f else 0.93f
        val aBot = if (hasBackdropBlur) 0.84f else 0.96f
        Brush.verticalGradient(
            listOf(
                Color(0xFF171D2B).copy(alpha = aTop),
                Color(0xFF101521).copy(alpha = aBot)
            )
        )
    } else {
        val aTop = if (hasBackdropBlur) 0.78f else 0.95f
        val aBot = if (hasBackdropBlur) 0.74f else 0.92f
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = aTop),
                Color(0xFFF3F6FC).copy(alpha = aBot)
            )
        )
    }
    LiquidGlassLevel.ULTRA -> if (isDark) {
        val a = if (hasBackdropBlur) 0.70f else 0.90f
        Brush.linearGradient(
            listOf(
                Color(0xFF1A2234).copy(alpha = a),
                Color(0xFF111623).copy(alpha = a + 0.06f),
                Color(0xFF162235).copy(alpha = a + 0.04f)
            )
        )
    } else {
        val a = if (hasBackdropBlur) 0.76f else 0.94f
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = a + 0.04f),
                Color(0xFFEAF2FF).copy(alpha = a - 0.04f),
                Color.White.copy(alpha = a)
            )
        )
    }
}

private fun liquidGlassShellBorderBrush(
    glassLevel: LiquidGlassLevel,
    isDark: Boolean,
    primary: Color,
    hairlineDivider: Color,
    isDuotoneTheme: Boolean = false
): Brush = if (isDuotoneTheme) {
    Brush.verticalGradient(listOf(hairlineDivider, hairlineDivider))
} else when (glassLevel) {
    LiquidGlassLevel.NONE -> Brush.verticalGradient(
        listOf(hairlineDivider, hairlineDivider)
    )
    LiquidGlassLevel.STANDARD -> Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (isDark) 0.34f else 0.98f),
            primary.copy(alpha = 0.16f),
            Color.White.copy(alpha = if (isDark) 0.10f else 0.60f)
        )
    )
    LiquidGlassLevel.ULTRA -> Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (isDark) 0.56f else 1f),
            primary.copy(alpha = 0.38f),
            Color(0xFF7DD3FC).copy(alpha = if (isDark) 0.32f else 0.42f),
            Color.White.copy(alpha = if (isDark) 0.18f else 0.72f)
        )
    )
}

private fun liquidGlassShellBorderWidth(glassLevel: LiquidGlassLevel): Dp = when (glassLevel) {
    LiquidGlassLevel.NONE -> 0.6.dp
    LiquidGlassLevel.STANDARD -> 0.95.dp
    LiquidGlassLevel.ULTRA -> 1.25.dp
}

/**
 * Full-width frosted Liquid Glass top bar that blurs underlying scrolling content via a recorded
 * backdrop [GraphicsLayer], with crisp large-title typography and zero dark scroll flicker.
 */
@Composable
fun FloatingLiquidGlassTopBar(
    title: String,
    isSecondaryTitle: Boolean,
    showBackButton: Boolean,
    backDescription: String,
    onBackClick: () -> Unit,
    backdropLayer: GraphicsLayer?,
    modifier: Modifier = Modifier,
    isScrolled: Boolean = false,
    startContentPadding: Dp = 20.dp,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val glassLevel = omniColors.liquidGlassLevel
    val isDark = omniColors.isDark
    val primary = MaterialTheme.colorScheme.primary
    val bgColor = MaterialTheme.colorScheme.background
    val hasRealBlur = backdropLayer != null &&
        glassLevel != LiquidGlassLevel.NONE &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S

    val scrollProgressState = animateFloatAsState(
        targetValue = if (isScrolled || isSecondaryTitle) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "topbar_scroll_progress"
    )
    val verticalPadding by animateDpAsState(
        targetValue = if (isScrolled || isSecondaryTitle) 7.dp else 11.dp,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "topbar_vpad"
    )

    val tintBrush = remember(bgColor, isScrolled, hasRealBlur) {
        if (!isScrolled) {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to bgColor,
                    0.78f to bgColor.copy(alpha = 0.92f),
                    1.0f to Color.Transparent
                )
            )
        } else if (hasRealBlur) {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to bgColor.copy(alpha = 0.90f),
                    1.0f to bgColor.copy(alpha = 0.82f)
                )
            )
        } else {
            Brush.verticalGradient(
                listOf(bgColor.copy(alpha = 0.97f), bgColor.copy(alpha = 0.95f))
            )
        }
    }
    val bottomFeatherBrush = remember(bgColor) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to bgColor.copy(alpha = 0.72f),
                0.55f to bgColor.copy(alpha = 0.24f),
                1.0f to Color.Transparent
            )
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
        ) {
        // Restrained frosted top backdrop ONLY when content scrolls underneath (zero edge distortion)
        if (hasRealBlur && isScrolled) {
            OpticalLiquidGlassBackdrop(
                backdropLayer = backdropLayer!!,
                glassLevel = glassLevel,
                isDark = isDark,
                isDuotoneTheme = omniColors.isDuotoneTheme,
                isMonochromeStyle = omniColors.isMonochromeStyle,
                tintColor = bgColor.copy(alpha = if (isDark) 0.62f else 0.66f),
                cornerRadius = 0.dp,
                bevelWidth = 4.dp,
                refraction = 0.dp,
                magnification = 1.0f,
                blurOverride = 14.dp,
                dispersionScale = 0f,
                modifier = Modifier.matchParentSize()
            )
        }

        // Seamless progressive top-edge wash
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(tintBrush)
        )

        // Subtle 0.5dp hairline divider appearing smoothly ONLY when scrolled
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(0.5.dp)
                .graphicsLayer {
                    alpha = scrollProgressState.value
                }
                .background(omniColors.hairlineDivider)
        )

        // Original clean top bar typography & icons directly on top of the frosted glass bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(
                    start = startContentPadding,
                    end = 20.dp,
                    top = verticalPadding,
                    bottom = verticalPadding
                )
                .defaultMinSize(minHeight = 42.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AnimatedVisibility(
                    visible = showBackButton,
                    enter = expandHorizontally(
                        animationSpec = tween(240, easing = FastOutSlowInEasing),
                        expandFrom = Alignment.Start
                    ) + fadeIn(tween(200)),
                    exit = shrinkHorizontally(
                        animationSpec = tween(220, easing = FastOutSlowInEasing),
                        shrinkTowards = Alignment.Start
                    ) + fadeOut(tween(140))
                ) {
                    val backInteraction = remember { MutableInteractionSource() }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 40.dp)
                                .liquidPressScale(
                                    backInteraction,
                                    pressedScaleX = 0.85f,
                                    pressedScaleY = 0.85f
                                )
                                .clickable(
                                    interactionSource = backInteraction,
                                    indication = null
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onBackClick()
                                },
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Icon(
                                imageVector = OmniBrandIcons.NavBackArrow,
                                contentDescription = backDescription,
                                tint = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(2.dp))
                    }
                }

                val isTopBarRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                AnimatedContent(
                    targetState = title to isSecondaryTitle,
                    transitionSpec = {
                        (fadeIn(tween(200)) togetherWith fadeOut(tween(150)))
                            .using(SizeTransform(clip = false))
                    },
                    label = "top_bar_title"
                ) { (resolvedTitle, resolvedSecondary) ->
                    Text(
                        text = resolvedTitle,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontSize = if (resolvedSecondary) 21.sp else 26.sp,
                            lineHeight = if (resolvedSecondary) 26.sp else 32.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.4).sp,
                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                        ),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.graphicsLayer {
                            if (!resolvedSecondary) {
                                val s = 1f - 0.14f * scrollProgressState.value
                                scaleX = s
                                scaleY = s
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(
                                    pivotFractionX = if (isTopBarRtl) 1f else 0f,
                                    pivotFractionY = 0.5f
                                )
                            }
                        }
                    )
                }
            }

            if (trailingContent != null) {
                Spacer(modifier = Modifier.width(12.dp))
                trailingContent()
            }
        }
        }
        // Silky downward feather scrim right below scrolled top bar so text dissolves instead of hard-clipping
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .graphicsLayer {
                    alpha = scrollProgressState.value
                }
                .background(bottomFeatherBrush)
        )
    }
}

/**
 * High-efficiency real frosted backdrop blur for Android 12+ (API 31+).
 * Renders the sampled strip of [backdropLayer] at 1/4 linear resolution (1/16th pixel area)
 * with a proportionally scaled blur kernel, then hardware-upscales 4x with GPU bilinear filtering.
 * Cuts Gaussian RenderEffect GPU cost by ~64x while producing smoother liquid-glass frosting.
 */
@Composable
private fun FrostedBackdropBlur(
    backdropLayer: GraphicsLayer,
    blurRadius: Dp,
    modifier: Modifier = Modifier,
    originProvider: () -> Offset = { Offset.Zero }
) {
    val downscale = 4
    val invScale = 1f / downscale.toFloat()
    val downscaledRadius = (blurRadius * invScale).coerceAtLeast(1.dp)
    Box(
        modifier = modifier
            .layout { measurable, constraints ->
                val fullW = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth
                val fullH = if (constraints.hasBoundedHeight) constraints.maxHeight else constraints.minHeight
                val smallW = ((fullW + downscale - 1) / downscale).coerceAtLeast(1)
                val smallH = ((fullH + downscale - 1) / downscale).coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(smallW, smallH))
                layout(fullW, fullH) {
                    placeable.placeWithLayer(0, 0) {
                        scaleX = downscale.toFloat()
                        scaleY = downscale.toFloat()
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
                }
            }
            .blur(radius = downscaledRadius, edgeTreatment = BlurredEdgeTreatment.Rectangle)
            .drawWithContent {
                scale(scaleX = invScale, scaleY = invScale, pivot = Offset.Zero) {
                    val origin = originProvider()
                    translate(left = -origin.x, top = -origin.y) {
                        drawLayer(backdropLayer)
                    }
                }
            }
    )
}

/**
 * Floating Google Material Design 3 + Apple Liquid Glass large-pill Bottom Navigation Bar.
 * Supports tap press-squish bounce and smooth horizontal drag scrubbing across tabs.
 */
@Composable
fun FloatingGlassNavBar(
    selectedTab: OmniTab,
    onSelectTab: (OmniTab) -> Unit,
    backdropLayer: GraphicsLayer? = null,
    modifier: Modifier = Modifier
) {
    val tabs = OmniTab.entries
    val count = tabs.size
    val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)
    val omniColors = LocalOmniColors.current
    val glassLevel = omniColors.liquidGlassLevel
    val isDark = omniColors.isDark
    val primary = MaterialTheme.colorScheme.primary
    val bgColor = MaterialTheme.colorScheme.background
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val hasRealBlur = backdropLayer != null &&
        glassLevel != LiquidGlassLevel.NONE &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    val hasOpticalAgsl = hasRealBlur && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
    // Stored as raw holder read exclusively inside drawWithContent -> zero recomposition on layout pass
    val pillRootOrigin = remember { mutableStateOf(Offset.Zero) }

    var isAnyPressed by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(selectedIndex.toFloat()) }

    fun rubberBandOverdrag(raw: Float, maxIdx: Float): Float = when {
        raw < 0f -> {
            val over = -raw
            -(over / (1f + over * 2.6f)) * 0.28f
        }
        raw > maxIdx -> {
            val over = raw - maxIdx
            maxIdx + (over / (1f + over * 2.6f)) * 0.28f
        }
        else -> raw
    }

    val targetFraction = if (isDragging) {
        rubberBandOverdrag(dragFraction, (count - 1).toFloat())
    } else {
        selectedIndex.toFloat()
    }

    val animatedFractionState = animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (isDragging) {
            spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessHigh)
        } else {
            spring(
                dampingRatio = when (glassLevel) {
                    LiquidGlassLevel.ULTRA -> 0.56f
                    LiquidGlassLevel.STANDARD -> 0.68f
                    LiquidGlassLevel.NONE -> 0.86f
                },
                stiffness = Spring.StiffnessMediumLow
            )
        },
        label = "nav_pill_fraction"
    )

    val pressIntensityState = animateFloatAsState(
        targetValue = if (isAnyPressed || isDragging) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "nav_press_intensity"
    )

    val shimmer = remember { Animatable(0f) }
    val impactBounce = remember { Animatable(1f) }
    var lastNavIndex by remember { mutableIntStateOf(selectedIndex) }
    var wasNavPressed by remember { mutableStateOf(false) }
    LaunchedEffect(selectedIndex, glassLevel) {
        if (selectedIndex != lastNavIndex) {
            if (glassLevel != LiquidGlassLevel.NONE) {
                impactBounce.snapTo(if (glassLevel == LiquidGlassLevel.ULTRA) 1.06f else 1.03f)
                impactBounce.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            } else {
                impactBounce.snapTo(1f)
            }
        }
    }
    LaunchedEffect(selectedIndex, isAnyPressed, glassLevel) {
        val indexChanged = selectedIndex != lastNavIndex
        val justPressed = isAnyPressed && !wasNavPressed
        lastNavIndex = selectedIndex
        wasNavPressed = isAnyPressed
        if (glassLevel == LiquidGlassLevel.ULTRA && (indexChanged || justPressed)) {
            shimmer.snapTo(0f)
            shimmer.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing)
            )
        }
    }

    val shellBrush = remember(glassLevel, isDark, omniColors.isDuotoneTheme, omniColors.cardBackground, hasRealBlur, hasOpticalAgsl) {
        when {
            omniColors.isDuotoneTheme -> Brush.verticalGradient(
                listOf(omniColors.cardBackground.copy(alpha = if (hasRealBlur) 0.84f else 0.96f), omniColors.cardBackground.copy(alpha = if (hasRealBlur) 0.84f else 0.96f))
            )
            hasOpticalAgsl && glassLevel != LiquidGlassLevel.NONE ->
                Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
            glassLevel == LiquidGlassLevel.NONE ->
                Brush.verticalGradient(listOf(omniColors.cardBackground, omniColors.cardBackground))
            isDark ->
                Brush.verticalGradient(listOf(Color(0xFF22242C).copy(alpha = if (hasRealBlur) 0.72f else 0.92f), Color(0xFF1B1C22).copy(alpha = if (hasRealBlur) 0.76f else 0.94f)))
            else ->
                Brush.verticalGradient(listOf(Color.White.copy(alpha = if (hasRealBlur) 0.74f else 0.94f), Color.White.copy(alpha = if (hasRealBlur) 0.72f else 0.92f)))
        }
    }
    val shellBorderBrush = remember(glassLevel, isDark, omniColors.isDuotoneTheme, omniColors.hairlineDivider) {
        if (omniColors.isDuotoneTheme || glassLevel == LiquidGlassLevel.NONE) {
            Brush.verticalGradient(listOf(omniColors.hairlineDivider, omniColors.hairlineDivider))
        } else {
            // Whisper-fine prism_ui 0.67dp corner-weighted specular hairline
            Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = if (isDark) 0.20f else 0.90f),
                    Color.White.copy(alpha = if (isDark) 0.05f else 0.16f),
                    Color.White.copy(alpha = if (isDark) 0.14f else 0.52f)
                )
            )
        }
    }
    val bottomGestureFloor = remember(bgColor) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.Transparent,
                0.45f to bgColor.copy(alpha = 0.45f),
                1.0f to bgColor.copy(alpha = 0.88f)
            )
        )
    }
    val shellBorderWidth = if (glassLevel == LiquidGlassLevel.NONE) 0.55.dp else 0.67.dp
    val latestTabs by rememberUpdatedState(tabs)
    val latestSelectedTab by rememberUpdatedState(selectedTab)
    val latestOnSelectTab by rememberUpdatedState(onSelectTab)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latestIsRtl by rememberUpdatedState(isRtl)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(bottomGestureFloor)
            .navigationBarsPadding()
            .padding(start = 26.dp, end = 26.dp, top = 6.dp, bottom = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 324.dp)
                .height(62.dp)
                .shadow(
                    elevation = if (isDark) 14.dp else 10.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = if (isDark) Color(0x99000000) else Color(0x1A000000),
                    spotColor = if (isDark) Color(0x99000000) else Color(0x16000000)
                )
                .onGloballyPositioned { coords ->
                    val pos = coords.positionInRoot()
                    if (pillRootOrigin.value != pos) {
                        pillRootOrigin.value = pos
                    }
                }
                .clip(CircleShape)
        ) {
            // Calm prism_ui frosted glass backdrop (smooth blur, zero rainbow dispersion, zero fish-eye)
            if (hasRealBlur) {
                val dockOpticalTint = remember(isDark, omniColors.isDuotoneTheme, omniColors.cardBackground) {
                    when {
                        omniColors.isDuotoneTheme -> omniColors.cardBackground.copy(alpha = 0.78f)
                        isDark -> Color(0xFF22242C).copy(alpha = 0.72f)
                        else -> Color.White.copy(alpha = 0.74f)
                    }
                }
                OpticalLiquidGlassBackdrop(
                    backdropLayer = backdropLayer!!,
                    glassLevel = glassLevel,
                    isDark = isDark,
                    isDuotoneTheme = omniColors.isDuotoneTheme,
                    isMonochromeStyle = omniColors.isMonochromeStyle,
                    tintColor = dockOpticalTint,
                    cornerRadius = 31.dp,
                    bevelWidth = 10.dp,
                    refraction = 3.dp,
                    magnification = 1.0f,
                    blurOverride = 16.dp,
                    dispersionScale = 0f,
                    originProvider = { pillRootOrigin.value },
                    modifier = Modifier.matchParentSize()
                )
            }

        BoxWithConstraints(
            modifier = Modifier
                .matchParentSize()
                .background(shellBrush)
                .border(shellBorderWidth, shellBorderBrush, CircleShape)
                .padding(5.dp)
                .pointerInput(count) {
                    val trackPx = size.width.toFloat().coerceAtLeast(1f)
                    val segPx = trackPx / count
                    var lastDraggedIdx = -1
                    fun logicalX(rawX: Float): Float = if (latestIsRtl) (trackPx - rawX) else rawX
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            lastDraggedIdx = latestTabs.indexOf(latestSelectedTab).coerceIn(0, count - 1)
                            val lx = logicalX(offset.x)
                            dragFraction = (lx - segPx * 0.5f) / segPx
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val currentTabs = latestTabs
                            val activeCount = currentTabs.size.coerceAtLeast(1)
                            val lx = logicalX(change.position.x)
                            val nextIdx = ((lx / trackPx) * activeCount)
                                .toInt()
                                .coerceIn(0, activeCount - 1)
                            dragFraction = (lx - segPx * 0.5f) / segPx
                            if (nextIdx != lastDraggedIdx) {
                                lastDraggedIdx = nextIdx
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                latestOnSelectTab(currentTabs[nextIdx])
                            }
                        },
                        onDragEnd = {
                            isDragging = false
                            lastDraggedIdx = -1
                        },
                        onDragCancel = {
                            isDragging = false
                            lastDraggedIdx = -1
                        }
                    )
                }
        ) {
            val segmentWidth = maxWidth / count
            val segmentWidthPx = with(density) { segmentWidth.toPx() }
            val allowLiftLens = glassLevel != LiquidGlassLevel.NONE && !omniColors.isDuotoneTheme
            val calcPillScaleX = {
                val lift = pressIntensityState.value
                val dist = kotlin.math.abs(animatedFractionState.value - targetFraction).coerceIn(0f, 1.2f)
                val overPull = when {
                    animatedFractionState.value < 0f -> -animatedFractionState.value
                    animatedFractionState.value > (count - 1).toFloat() -> animatedFractionState.value - (count - 1).toFloat()
                    else -> 0f
                }.coerceIn(0f, 0.3f)
                if (!allowLiftLens) {
                    1f - 0.015f * lift
                } else {
                    impactBounce.value + 0.055f * lift + 0.085f * dist + 0.14f * overPull
                }
            }
            val calcPillScaleY = {
                val lift = pressIntensityState.value
                val dist = kotlin.math.abs(animatedFractionState.value - targetFraction).coerceIn(0f, 1.2f)
                if (!allowLiftLens) {
                    1f - 0.015f * lift
                } else {
                    1f + 0.055f * lift - 0.045f * dist
                }
            }

            val onPrimary = MaterialTheme.colorScheme.onPrimary
            val restPillColor = remember(isDark, omniColors.isDuotoneTheme, primary) {
                when {
                    omniColors.isDuotoneTheme -> primary
                    isDark -> Color.White.copy(alpha = 0.10f)
                    else -> Color.Black.copy(alpha = 0.065f)
                }
            }
            val liftedPillColor = remember(isDark) {
                if (isDark) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.46f)
            }
            val liftedRimColor = remember(isDark) {
                Color.White.copy(alpha = if (isDark) 0.45f else 0.90f)
            }

            // Faithful prism_ui indicator: understated flat pill at rest,
            // lifting into a clear translucent droplet lens ONLY while pressing/dragging.
            Box(
                modifier = Modifier
                    .offset { IntOffset((segmentWidthPx * animatedFractionState.value).roundToInt(), 0) }
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .graphicsLayer {
                        scaleX = calcPillScaleX()
                        scaleY = calcPillScaleY()
                    }
                    .clip(CircleShape)
                    .drawWithCache {
                        val corner = CornerRadius(size.height / 2f, size.height / 2f)
                        val liftedStroke = Stroke(width = 0.9.dp.toPx())
                        val duotoneStroke = Stroke(width = 0.75.dp.toPx())
                        val duotoneOutline = if (omniColors.isDuotoneTheme && omniColors.primaryOutlineColor != Color.Transparent) {
                            omniColors.primaryOutlineColor
                        } else {
                            Color.Transparent
                        }
                        onDrawBehind {
                            val lift = if (allowLiftLens) pressIntensityState.value.coerceIn(0f, 1f) else 0f
                            val fillColor = if (lift > 0.01f) lerp(restPillColor, liftedPillColor, lift) else restPillColor
                            drawRoundRect(color = fillColor, cornerRadius = corner)
                            if (lift > 0.02f) {
                                drawRoundRect(
                                    color = liftedRimColor.copy(alpha = liftedRimColor.alpha * lift),
                                    cornerRadius = corner,
                                    style = liftedStroke
                                )
                            } else if (duotoneOutline != Color.Transparent) {
                                drawRoundRect(
                                    color = duotoneOutline,
                                    cornerRadius = corner,
                                    style = duotoneStroke
                                )
                            }
                        }
                    }
            )

            Row(modifier = Modifier.fillMaxSize()) {
                tabs.forEach { tab ->
                    val isSelected = tab == selectedTab
                    val itemInteraction = remember { MutableInteractionSource() }
                    val itemPressed by itemInteraction.collectIsPressedAsState()
                    LaunchedEffect(itemPressed) {
                        if (itemPressed) isAnyPressed = true
                        else if (!isDragging) isAnyPressed = false
                    }

                    val activeTint = when {
                        omniColors.isDuotoneTheme -> onPrimary
                        else -> primary
                    }
                    val inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                        alpha = if (isDark) 0.80f else 0.86f
                    )
                    val contentTint by animateColorAsState(
                        targetValue = if (isSelected) activeTint else inactiveTint,
                        animationSpec = tween(durationMillis = 180),
                        label = "nav_item_tint"
                    )
                    val iconScaleState = animateFloatAsState(
                        targetValue = when {
                            itemPressed -> 0.88f
                            isSelected -> 1.06f
                            else -> 1f
                        },
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "nav_icon_scale"
                    )

                    val strings = LocalOmniStrings.current
                    val tabLabel = when (tab) {
                        OmniTab.HOME -> strings.tabHome
                        OmniTab.TOOLS -> strings.tabTools
                        OmniTab.SETTINGS -> strings.tabSettings
                    }
                    val iconVector = when (tab) {
                        OmniTab.HOME -> Icons.Rounded.Home
                        OmniTab.TOOLS -> if (isSelected) OmniBrandIcons.NavToolsGridFilled else OmniBrandIcons.NavToolsGridOutlined
                        OmniTab.SETTINGS -> Icons.Rounded.Settings
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = itemInteraction,
                                indication = null
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectTab(tab)
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = iconVector,
                            contentDescription = tabLabel,
                            tint = contentTint,
                            modifier = Modifier
                                .size(21.dp)
                                .graphicsLayer {
                                    scaleX = iconScaleState.value
                                    scaleY = iconScaleState.value
                                }
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = tabLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                            ),
                            color = contentTint,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        }
    }
}

