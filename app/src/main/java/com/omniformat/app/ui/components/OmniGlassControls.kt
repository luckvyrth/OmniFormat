package com.omniformat.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.ui.theme.LocalOmniColors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Computes whether any segment in a multi-segment selector or navigation dock is currently pressed.
 * Tracking press state per index prevents releasing one segment from clearing another pressed segment.
 */
internal fun computeAnySegmentPressed(pressedStates: Map<Int, Boolean>): Boolean =
    pressedStates.values.any { it }

internal fun rubberBandNavOverdrag(raw: Float, maxIdx: Float): Float = when {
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

/**
 * Draws curved specular liquid-glass reflections cleanly clipped inside a capsule without any
 * boxy shadow or rectangular blur clipping. Uses [drawWithCache] to avoid per-frame Brush churn.
 */
internal fun Modifier.liquidGlassLensSurface(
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
    val reducedMotion = rememberReducedMotion()

    val pressedSegments = remember(options.size) { mutableStateMapOf<Int, Boolean>() }
    val isAnyPressed by remember(pressedSegments) {
        derivedStateOf { computeAnySegmentPressed(pressedSegments) }
    }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(selectedIndex.toFloat()) }
    var rowHeightPx by remember { mutableIntStateOf(with(density) { 40.dp.roundToPx() }) }

    val targetFraction = if (isDragging) {
        dragFraction.coerceIn(0f, (count - 1).toFloat())
    } else {
        selectedIndex.toFloat()
    }

    val animatedFractionState = animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (reducedMotion) {
            snap()
        } else if (isDragging) {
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
        targetValue = if (!reducedMotion && (isAnyPressed || isDragging)) 1f else 0f,
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            )
        },
        label = "capsule_press_intensity"
    )

    val shimmer = remember { Animatable(0f) }
    val impactBounce = remember { Animatable(1f) }
    var lastCommittedIndex by remember { mutableIntStateOf(selectedIndex) }
    var wasPressed by remember { mutableStateOf(false) }
    LaunchedEffect(selectedIndex, isAnyPressed, glassLevel, reducedMotion) {
        val indexChanged = selectedIndex != lastCommittedIndex
        val justPressed = isAnyPressed && !wasPressed
        lastCommittedIndex = selectedIndex
        wasPressed = isAnyPressed
        if (reducedMotion) {
            impactBounce.snapTo(1f)
            shimmer.snapTo(0f)
            return@LaunchedEffect
        }
        if (indexChanged) {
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
            .heightIn(min = 48.dp)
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
        val thumbHeightDp = with(density) { rowHeightPx.toDp() }.coerceAtLeast(40.dp)
        val allowLiftGlass = !reducedMotion && glassLevel != LiquidGlassLevel.NONE && !omniColors.isDuotoneTheme
        val calcScaleX = {
            val lift = pressIntensityState.value
            val dist = abs(animatedFractionState.value - targetFraction).coerceIn(0f, 1f)
            if (reducedMotion) {
                1f
            } else if (!allowLiftGlass) {
                1f - 0.015f * lift
            } else {
                impactBounce.value + 0.035f * lift + 0.055f * dist
            }
        }
        val calcScaleY = {
            val lift = pressIntensityState.value
            val dist = abs(animatedFractionState.value - targetFraction).coerceIn(0f, 1f)
            if (reducedMotion) {
                1f
            } else if (!allowLiftGlass) {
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
                .height(thumbHeightDp)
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
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .onSizeChanged { if (it.height > 0 && it.height != rowHeightPx) rowHeightPx = it.height }
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEachIndexed { index, option ->
                val isSelected = option == selected
                val segmentInteraction = remember(options.size, index) { MutableInteractionSource() }
                val segPressed by segmentInteraction.collectIsPressedAsState()
                LaunchedEffect(index, segPressed) {
                    pressedSegments[index] = segPressed
                }
                DisposableEffect(pressedSegments, index) {
                    onDispose { pressedSegments.remove(index) }
                }

                val textColor by animateColorAsState(
                    targetValue = if (isSelected) {
                        if (omniColors.isDuotoneTheme) onPrimary
                        else MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = if (reducedMotion) snap() else spring(stiffness = Spring.StiffnessMediumLow),
                    label = "capsule_text_color"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .clip(CircleShape)
                        .selectable(
                            selected = isSelected,
                            interactionSource = segmentInteraction,
                            indication = null,
                            role = Role.Tab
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
 * Faithful prism_ui binary Switch (52x32dp):
 * Crisp solid white circular thumb at rest on a borderless solid track;
 * lifts and stretches into a clear translucent liquid-glass lens ONLY while pressed.
 */
@Composable
fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    decorativeOnly: Boolean = false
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
    val reducedMotion = rememberReducedMotion()
    val allowLiftGlass = !reducedMotion && glassLevel != LiquidGlassLevel.NONE && !omniColors.isDuotoneTheme

    val trackColorState = animateColorAsState(
        targetValue = when {
            checked -> primary
            omniColors.isDuotoneTheme -> omniColors.secondaryCardBackground
            else -> omniColors.insetBackground
        },
        animationSpec = if (reducedMotion) snap() else spring(stiffness = Spring.StiffnessMediumLow),
        label = "switch_track"
    )
    val liftProgressState = animateFloatAsState(
        targetValue = if (isPressed && allowLiftGlass) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "switch_lift"
    )
    val thumbWidthDpState = animateFloatAsState(
        targetValue = if (isPressed && allowLiftGlass) 36f else 24f,
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = 0.72f,
                stiffness = Spring.StiffnessMedium
            )
        },
        label = "switch_thumb_stretch"
    )
    val thumbHeightDpState = animateFloatAsState(
        targetValue = if (isPressed && allowLiftGlass) 28f else 24f,
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = 0.72f,
                stiffness = Spring.StiffnessMedium
            )
        },
        label = "switch_thumb_height"
    )
    val thumbOffsetDpState = animateFloatAsState(
        targetValue = when {
            checked && isPressed && allowLiftGlass -> 12f
            checked -> 24f
            else -> 4f
        },
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = 0.74f,
                stiffness = Spring.StiffnessMediumLow
            )
        },
        label = "switch_thumb"
    )

    Box(
        modifier = modifier
            .then(
                if (decorativeOnly) {
                    Modifier
                } else {
                    Modifier
                        .omniMinTouchTarget()
                        .clip(CircleShape)
                        .toggleable(
                            value = checked,
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Switch
                        ) { next ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onCheckedChange(next)
                        }
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(52.dp)
                .height(32.dp)
                .clip(CircleShape)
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
}

internal fun liquidGlassShellBrush(
    glassLevel: LiquidGlassLevel,
    isDark: Boolean,
    @Suppress("UNUSED_PARAMETER") primary: Color,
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

internal fun liquidGlassShellBorderBrush(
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

internal fun liquidGlassShellBorderWidth(glassLevel: LiquidGlassLevel): Dp = when (glassLevel) {
    LiquidGlassLevel.NONE -> 0.6.dp
    LiquidGlassLevel.STANDARD -> 0.95.dp
    LiquidGlassLevel.ULTRA -> 1.25.dp
}

internal fun resolveNavShellBrush(
    glassLevel: LiquidGlassLevel,
    isDark: Boolean,
    isDuotoneTheme: Boolean,
    cardBackground: Color,
    hasRealBlur: Boolean,
    hasOpticalAgsl: Boolean
): Brush = when {
    isDuotoneTheme -> {
        val alpha = if (hasRealBlur) 0.84f else 0.96f
        Brush.verticalGradient(listOf(cardBackground.copy(alpha = alpha), cardBackground.copy(alpha = alpha)))
    }
    hasOpticalAgsl && glassLevel != LiquidGlassLevel.NONE ->
        Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
    glassLevel == LiquidGlassLevel.NONE ->
        Brush.verticalGradient(listOf(cardBackground, cardBackground))
    isDark -> Brush.verticalGradient(
        listOf(
            Color(0xFF22242C).copy(alpha = if (hasRealBlur) 0.72f else 0.92f),
            Color(0xFF1B1C22).copy(alpha = if (hasRealBlur) 0.76f else 0.94f)
        )
    )
    else -> Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (hasRealBlur) 0.74f else 0.94f),
            Color.White.copy(alpha = if (hasRealBlur) 0.72f else 0.92f)
        )
    )
}

internal fun resolveNavShellBorderBrush(
    glassLevel: LiquidGlassLevel,
    isDark: Boolean,
    isDuotoneTheme: Boolean,
    hairlineDivider: Color
): Brush = if (isDuotoneTheme || glassLevel == LiquidGlassLevel.NONE) {
    Brush.verticalGradient(listOf(hairlineDivider, hairlineDivider))
} else {
    Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (isDark) 0.20f else 0.90f),
            Color.White.copy(alpha = if (isDark) 0.05f else 0.16f),
            Color.White.copy(alpha = if (isDark) 0.14f else 0.52f)
        )
    )
}

internal fun resolveBottomGestureFloorBrush(bgColor: Color): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to Color.Transparent,
        0.45f to bgColor.copy(alpha = 0.45f),
        1.0f to bgColor.copy(alpha = 0.88f)
    )
)

internal fun resolveDockOpticalTint(
    isDark: Boolean,
    isDuotoneTheme: Boolean,
    cardBackground: Color
): Color = when {
    isDuotoneTheme -> cardBackground.copy(alpha = 0.78f)
    isDark -> Color(0xFF22242C).copy(alpha = 0.72f)
    else -> Color.White.copy(alpha = 0.74f)
}
