package com.omniformat.app.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class MagneticSnapResult(
    val value: Float,
    val snappedDetent: Float?
)

/**
 * Pure magnetic-detent snap solver: snaps [rawValue] cleanly to the closest entry in [snapPoints]
 * when within [snapRadius], otherwise returns the clamped continuous value unchanged.
 */
internal fun resolveMagneticSliderValue(
    rawValue: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    snapPoints: List<Float>,
    snapRadius: Float
): MagneticSnapResult {
    val clamped = rawValue.coerceIn(valueRange.start, valueRange.endInclusive)
    if (snapPoints.isEmpty() || snapRadius <= 0f) {
        return MagneticSnapResult(clamped, null)
    }
    var bestPoint: Float? = null
    var bestDist = Float.MAX_VALUE
    for (pt in snapPoints) {
        if (pt < valueRange.start - 1e-4f || pt > valueRange.endInclusive + 1e-4f) continue
        val d = abs(clamped - pt)
        if (d <= snapRadius && d < bestDist) {
            bestDist = d
            bestPoint = pt
        }
    }
    return if (bestPoint != null) {
        MagneticSnapResult(bestPoint.coerceIn(valueRange.start, valueRange.endInclusive), bestPoint)
    } else {
        MagneticSnapResult(clamped, null)
    }
}

internal fun isValueAtDetent(value: Float, snapPoints: List<Float>, epsilon: Float = 1e-3f): Boolean =
    snapPoints.any { abs(it - value) <= epsilon }

/**
 * Interactive right-side numeric readout paired with [OmniSlider]:
 * - Pulses subtly (`1.07x`) whenever the user clicks into a magnetic detent
 * - Supports one-tap reset back to default when modified (with crisp `CONTEXT_CLICK` haptic)
 */
@Composable
fun SliderValueReadout(
    text: String,
    isModified: Boolean,
    modifier: Modifier = Modifier,
    isSnapped: Boolean = false,
    onResetToDefault: (() -> Unit)? = null
) {
    val omniColors = LocalOmniColors.current
    val view = LocalView.current
    val reducedMotion = rememberReducedMotion()
    val accent = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.primary
    }
    val popScale = remember { Animatable(1f) }
    LaunchedEffect(text, isSnapped, reducedMotion) {
        if (isSnapped && !reducedMotion) {
            popScale.snapTo(1.08f)
            popScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMedium)
            )
        } else {
            popScale.snapTo(1f)
        }
    }
    val canReset = isModified && onResetToDefault != null
    val interaction = remember { MutableInteractionSource() }
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = if (isModified || isSnapped) accent else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .graphicsLayer {
                scaleX = popScale.value
                scaleY = popScale.value
            }
            .then(
                if (canReset) {
                    Modifier
                        .clickable(
                            interactionSource = interaction,
                            indication = null
                        ) {
                            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            onResetToDefault?.invoke()
                        }
                        .padding(vertical = 2.dp, horizontal = 2.dp)
                } else {
                    Modifier
                }
            )
    )
}

/**
 * Unified 6-style skinnable slider powering all continuous controls across OmniFormat,
 * now with optional hardware-grade magnetic detents ([snapPoints] / [snapRadius] / [strongSnapPoints])
 * and bidirectional center-zero expansion ([centerOrigin]):
 * - [SliderStyle.DEFAULT_M3] (Default): Material 3 Expressive slider + detent ticks & magnetic haptics
 * - [SliderStyle.IOS_BALL]: 5dp track + crisp white ball lifting to a translucent glass pill on drag
 * - [SliderStyle.FLUID_PILL]: iOS volume-bar style full-capsule track with smooth drag swell
 * - [SliderStyle.SWISS_RULER]: 3dp precision track + 20-tick graduation ruler + vertical cursor
 * - [SliderStyle.PRISM_CAPSULE]: 7dp track + horizontal white capsule handle with accent center bar
 * - [SliderStyle.SEA_WAVE]: Flowing animated sine-wave active track + straight inactive track
 */
@Composable
fun OmniSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    enabled: Boolean = true,
    styleOverride: SliderStyle? = null,
    snapPoints: List<Float> = emptyList(),
    snapRadius: Float = 0f,
    strongSnapPoints: List<Float> = emptyList(),
    centerOrigin: Float? = null
) {
    val omniColors = LocalOmniColors.current
    val resolvedStyle = styleOverride ?: omniColors.sliderStyle
    val primary = MaterialTheme.colorScheme.primary
    val inactiveTrack = if (omniColors.isDuotoneTheme) {
        omniColors.secondaryCardBackground
    } else {
        omniColors.insetBackground
    }
    val view = LocalView.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinish by rememberUpdatedState(onValueChangeFinished)
    val latestRange by rememberUpdatedState(valueRange)
    val latestSteps by rememberUpdatedState(steps)
    val latestIsRtl by rememberUpdatedState(isRtl)
    val latestEnabled by rememberUpdatedState(enabled)
    val latestSnapPoints by rememberUpdatedState(snapPoints)
    val latestSnapRadius by rememberUpdatedState(snapRadius)
    val latestStrongSnaps by rememberUpdatedState(strongSnapPoints)
    val latestValue by rememberUpdatedState(value)

    var lastSnappedDetent by remember(valueRange, snapPoints) {
        mutableStateOf(
            resolveMagneticSliderValue(value, valueRange, snapPoints, snapRadius).snappedDetent
        )
    }

    fun fireDetentHaptic(detent: Float) {
        val isStrong = latestStrongSnaps.any { abs(it - detent) <= 1e-3f }
        val constant = if (isStrong) {
            HapticFeedbackConstants.CONTEXT_CLICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(constant)
    }

    fun applyMagneticValue(rawValue: Float, forceTapClickIfUnsnapped: Boolean = false): Float {
        val res = resolveMagneticSliderValue(
            rawValue = rawValue,
            valueRange = latestRange,
            snapPoints = latestSnapPoints,
            snapRadius = latestSnapRadius
        )
        val prev = lastSnappedDetent
        val next = res.snappedDetent
        if (next != null && (prev == null || abs(next - prev) > 1e-3f)) {
            fireDetentHaptic(next)
        } else if (forceTapClickIfUnsnapped && next == null) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        lastSnappedDetent = next
        return res.value
    }

    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-6f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val originFraction = if (centerOrigin != null) {
        ((centerOrigin - valueRange.start) / span).coerceIn(0f, 1f)
    } else {
        0f
    }
    val cardBg = omniColors.cardBackground
    val isDark = omniColors.isDark
    val isDuotone = omniColors.isDuotoneTheme
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val duotoneThumbBorder = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
    val tickColor = if (isDark) Color.White.copy(alpha = 0.24f) else Color(0x3E151C26)
    val accentTickColor = if (isDuotone) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
    } else {
        primary.copy(alpha = 0.65f)
    }

    if (resolvedStyle == SliderStyle.DEFAULT_M3) {
        Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            if (snapPoints.isNotEmpty()) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                ) {
                    val pad = 12.dp.toPx()
                    val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                    val visualFrac = if (isRtl) (1f - fraction) else fraction
                    val thumbX = pad + visualFrac * usable
                    drawDetentNotches(
                        snapPoints = snapPoints,
                        strongSnapPoints = strongSnapPoints,
                        valueRange = valueRange,
                        span = span,
                        isRtl = isRtl,
                        pad = pad,
                        usable = usable,
                        thumbX = thumbX,
                        notchY = size.height / 2f + 12.dp.toPx(),
                        baseColor = tickColor,
                        strongColor = accentTickColor
                    )
                }
            }
            Slider(
                value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                onValueChange = { raw ->
                    val snapped = applyMagneticValue(raw)
                    latestOnChange(snapped)
                },
                valueRange = valueRange,
                steps = steps,
                onValueChangeFinished = onValueChangeFinished,
                enabled = enabled,
                colors = SliderDefaults.colors(
                    thumbColor = primary,
                    activeTrackColor = primary,
                    inactiveTrackColor = inactiveTrack
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
        return
    }

    val reducedMotion = rememberReducedMotion()
    var isDragging by remember { mutableStateOf(false) }
    val dragLift by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "omni_slider_drag_lift"
    )

    // Only run the infinite wave phase transition when SEA_WAVE is actively dragging and reduced motion is off
    val wavePhase = if (resolvedStyle == SliderStyle.SEA_WAVE && !reducedMotion && isDragging) {
        val infinite = rememberInfiniteTransition(label = "sea_wave_slider")
        val phase by infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "wave_phase"
        )
        phase
    } else {
        0f
    }

    fun rawValueForFraction(rawFraction: Float): Float {
        val clamped = rawFraction.coerceIn(0f, 1f)
        val range = latestRange
        val s = latestSteps
        return if (s > 0) {
            val idx = (clamped * (s + 1)).roundToInt().coerceIn(0, s + 1)
            range.start + (idx.toFloat() / (s + 1).toFloat()) * (range.endInclusive - range.start)
        } else {
            range.start + clamped * (range.endInclusive - range.start)
        }
    }

    val wavePath = remember { Path() }
    val hasDetents = snapPoints.isNotEmpty()
    val sliderHeight = when {
        resolvedStyle == SliderStyle.SWISS_RULER -> 42.dp
        hasDetents -> 42.dp
        else -> 38.dp
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) {
                if (!latestEnabled) disabled()
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = latestValue.coerceIn(latestRange.start, latestRange.endInclusive),
                    range = latestRange,
                    steps = latestSteps.coerceAtLeast(0)
                )
                setProgress { targetValue ->
                    if (!latestEnabled) {
                        false
                    } else {
                        val span = (latestRange.endInclusive - latestRange.start).coerceAtLeast(1e-6f)
                        val rawFrac = ((targetValue - latestRange.start) / span).coerceIn(0f, 1f)
                        val next = applyMagneticValue(
                            rawValue = rawValueForFraction(rawFrac),
                            forceTapClickIfUnsnapped = false
                        )
                        if (next != latestValue) {
                            latestOnChange(next)
                            latestOnFinish?.invoke()
                        }
                        true
                    }
                }
            }
            .pointerInput(resolvedStyle, valueRange, steps) {
                val padPx = 14.dp.toPx()
                fun fractionForX(rawX: Float): Float {
                    val usable = (size.width - padPx * 2f).coerceAtLeast(1f)
                    val x = if (latestIsRtl) (size.width - rawX) else rawX
                    return ((x - padPx) / usable).coerceIn(0f, 1f)
                }
                detectTapGestures { offset ->
                    if (!latestEnabled) return@detectTapGestures
                    val next = applyMagneticValue(
                        rawValue = rawValueForFraction(fractionForX(offset.x)),
                        forceTapClickIfUnsnapped = true
                    )
                    latestOnChange(next)
                    latestOnFinish?.invoke()
                }
            }
            .pointerInput(resolvedStyle, valueRange, steps) {
                val padPx = 14.dp.toPx()
                fun fractionForX(rawX: Float): Float {
                    val usable = (size.width - padPx * 2f).coerceAtLeast(1f)
                    val x = if (latestIsRtl) (size.width - rawX) else rawX
                    return ((x - padPx) / usable).coerceIn(0f, 1f)
                }
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (!latestEnabled) return@detectHorizontalDragGestures
                        isDragging = true
                        // Sync initial detent state from current resting value so pressing down doesn't false-fire
                        lastSnappedDetent = resolveMagneticSliderValue(
                            rawValue = latestValue,
                            valueRange = latestRange,
                            snapPoints = latestSnapPoints,
                            snapRadius = latestSnapRadius
                        ).snappedDetent
                        latestOnChange(applyMagneticValue(rawValueForFraction(fractionForX(offset.x))))
                    },
                    onHorizontalDrag = { change, _ ->
                        if (!latestEnabled) return@detectHorizontalDragGestures
                        change.consume()
                        latestOnChange(applyMagneticValue(rawValueForFraction(fractionForX(change.position.x))))
                    },
                    onDragEnd = {
                        if (isDragging) {
                            isDragging = false
                            latestOnFinish?.invoke()
                        }
                    },
                    onDragCancel = {
                        if (isDragging) {
                            isDragging = false
                            latestOnFinish?.invoke()
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(sliderHeight)) {
            val pad = 14.dp.toPx()
            val usable = (size.width - pad * 2f).coerceAtLeast(1f)
            val visualFraction = if (isRtl) (1f - fraction) else fraction
            val visualOrigin = if (isRtl) (1f - originFraction) else originFraction
            val thumbX = pad + visualFraction * usable
            val originX = pad + visualOrigin * usable
            val isBidirectional = centerOrigin != null
            val cy = if (hasDetents && resolvedStyle != SliderStyle.SWISS_RULER) {
                size.height * 0.43f
            } else {
                size.height / 2f
            }
            val activeAlpha = if (enabled) 1f else 0.42f
            val accent = primary.copy(alpha = activeAlpha)
            val inactive = inactiveTrack.copy(alpha = activeAlpha)

            when (resolvedStyle) {
                SliderStyle.IOS_BALL -> {
                    val trackH = 5.dp.toPx()
                    val r = CornerRadius(trackH / 2f, trackH / 2f)
                    drawRoundRect(
                        color = inactive,
                        topLeft = Offset(pad, cy - trackH / 2f),
                        size = Size(usable, trackH),
                        cornerRadius = r
                    )
                    val fillStart = min(originX, thumbX)
                    val fillW = abs(thumbX - originX)
                    if (fillW > 0.5f) {
                        drawRoundRect(
                            color = accent,
                            topLeft = Offset(fillStart, cy - trackH / 2f),
                            size = Size(fillW, trackH),
                            cornerRadius = r
                        )
                    }
                    if (isBidirectional && abs(thumbX - originX) > 10.dp.toPx()) {
                        drawCircle(color = accent.copy(alpha = 0.55f), radius = 2.6.dp.toPx(), center = Offset(originX, cy))
                    }
                    if (hasDetents) {
                        drawDetentNotches(
                            snapPoints, strongSnapPoints, valueRange, span, isRtl, pad, usable, thumbX,
                            notchY = cy + 14.5.dp.toPx(), baseColor = tickColor, strongColor = accentTickColor
                        )
                    }
                    val tw = (22f + 10f * dragLift).dp.toPx()
                    val th = (22f + 2f * dragLift).dp.toPx()
                    val thumbCorner = CornerRadius(th / 2f, th / 2f)
                    val thumbTopLeft = Offset(thumbX - tw / 2f, cy - th / 2f)
                    drawRoundRect(
                        color = Color(0x24000000),
                        topLeft = Offset(thumbTopLeft.x, thumbTopLeft.y + 1.5.dp.toPx()),
                        size = Size(tw, th),
                        cornerRadius = thumbCorner
                    )
                    val thumbColor = if (isDuotone) {
                        onPrimary
                    } else if (dragLift > 0.05f) {
                        Color.White.copy(alpha = 1f - 0.52f * dragLift)
                    } else {
                        Color.White
                    }
                    drawRoundRect(
                        color = thumbColor,
                        topLeft = thumbTopLeft,
                        size = Size(tw, th),
                        cornerRadius = thumbCorner
                    )
                    if (isDuotone) {
                        drawRoundRect(
                            color = duotoneThumbBorder.copy(alpha = 0.28f * activeAlpha),
                            topLeft = thumbTopLeft,
                            size = Size(tw, th),
                            cornerRadius = thumbCorner,
                            style = Stroke(width = 1.dp.toPx())
                        )
                    } else if (dragLift > 0.05f) {
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.90f * dragLift),
                            topLeft = thumbTopLeft,
                            size = Size(tw, th),
                            cornerRadius = thumbCorner,
                            style = Stroke(width = 1.dp.toPx())
                        )
                    }
                }

                SliderStyle.FLUID_PILL -> {
                    val pillH = (19f + 4f * dragLift).dp.toPx()
                    val outerPad = (pad - 6.dp.toPx()).coerceAtLeast(2.dp.toPx())
                    val totalW = (size.width - outerPad * 2f).coerceAtLeast(pillH)
                    val corner = CornerRadius(pillH / 2f, pillH / 2f)
                    drawRoundRect(
                        color = inactive,
                        topLeft = Offset(outerPad, cy - pillH / 2f),
                        size = Size(totalW, pillH),
                        cornerRadius = corner
                    )
                    if (!isBidirectional) {
                        val fillW = (pillH + fraction * (totalW - pillH)).coerceIn(pillH, totalW)
                        val fillLeft = if (isRtl) (size.width - outerPad - fillW) else outerPad
                        drawRoundRect(
                            color = accent,
                            topLeft = Offset(fillLeft, cy - pillH / 2f),
                            size = Size(fillW, pillH),
                            cornerRadius = corner
                        )
                        val gripW = 3.dp.toPx()
                        val gripH = pillH * 0.46f
                        val gripX = if (isRtl) (fillLeft + 8.dp.toPx()) else (fillLeft + fillW - 11.dp.toPx())
                        drawRoundRect(
                            color = onPrimary.copy(alpha = 0.72f),
                            topLeft = Offset(gripX, cy - gripH / 2f),
                            size = Size(gripW, gripH),
                            cornerRadius = CornerRadius(gripW / 2f, gripW / 2f)
                        )
                    } else {
                        val halfH = pillH / 2f
                        val minX = outerPad + halfH
                        val maxX = outerPad + totalW - halfH
                        val pOrigin = minX + visualOrigin * (maxX - minX)
                        val pThumb = minX + visualFraction * (maxX - minX)
                        val segL = min(pOrigin, pThumb) - halfH
                        val segR = max(pOrigin, pThumb) + halfH
                        drawRoundRect(
                            color = accent,
                            topLeft = Offset(segL, cy - halfH),
                            size = Size((segR - segL).coerceAtLeast(pillH), pillH),
                            cornerRadius = corner
                        )
                        // Subtle center anchor line & grip on active thumb end
                        val gripW = 3.dp.toPx()
                        val gripH = pillH * 0.46f
                        drawRoundRect(
                            color = onPrimary.copy(alpha = 0.78f),
                            topLeft = Offset(pThumb - gripW / 2f, cy - gripH / 2f),
                            size = Size(gripW, gripH),
                            cornerRadius = CornerRadius(gripW / 2f, gripW / 2f)
                        )
                    }
                    if (hasDetents) {
                        drawDetentNotches(
                            snapPoints, strongSnapPoints, valueRange, span, isRtl, pad, usable, thumbX,
                            notchY = cy + pillH / 2f + 5.5.dp.toPx(), baseColor = tickColor, strongColor = accentTickColor
                        )
                    }
                }

                SliderStyle.SWISS_RULER -> {
                    val ty = 13.dp.toPx()
                    val trackH = 3.dp.toPx()
                    val r = CornerRadius(trackH / 2f, trackH / 2f)
                    drawRoundRect(
                        color = inactive,
                        topLeft = Offset(pad, ty - trackH / 2f),
                        size = Size(usable, trackH),
                        cornerRadius = r
                    )
                    val fillStart = min(originX, thumbX)
                    val fillW = abs(thumbX - originX)
                    if (fillW > 0.5f) {
                        drawRoundRect(
                            color = accent,
                            topLeft = Offset(fillStart, ty - trackH / 2f),
                            size = Size(fillW, trackH),
                            cornerRadius = r
                        )
                    }
                    // Precision graduation ruler below track
                    val tickBaseY = 36.dp.toPx()
                    val tickW = 1.3.dp.toPx()
                    for (i in 0..20) {
                        val x = pad + (i / 20f) * usable
                        val major = i % 5 == 0
                        val th = (if (major) 9.dp else 5.5.dp).toPx()
                        drawLine(
                            color = tickColor,
                            start = Offset(x, tickBaseY - th),
                            end = Offset(x, tickBaseY),
                            strokeWidth = tickW,
                            cap = StrokeCap.Round
                        )
                    }
                    // Accent detent indicators directly on the ruler
                    if (hasDetents) {
                        for (pt in snapPoints) {
                            if (pt < valueRange.start - 1e-4f || pt > valueRange.endInclusive + 1e-4f) continue
                            val pf = ((pt - valueRange.start) / span).coerceIn(0f, 1f)
                            val px = pad + (if (isRtl) (1f - pf) else pf) * usable
                            val isStrong = strongSnapPoints.any { abs(it - pt) <= 1e-3f }
                            val th = (if (isStrong) 11.dp else 8.5.dp).toPx()
                            drawLine(
                                color = if (isStrong) accent else accentTickColor,
                                start = Offset(px, tickBaseY - th),
                                end = Offset(px, tickBaseY),
                                strokeWidth = if (isStrong) 2.dp.toPx() else 1.6.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                    }
                    // Precision vertical cursor
                    val cw = (9.5f + 1.5f * dragLift).dp.toPx()
                    val ch = (17f + 2f * dragLift).dp.toPx()
                    val cCorner = CornerRadius(cw / 2f, cw / 2f)
                    drawRoundRect(
                        color = cardBg,
                        topLeft = Offset(thumbX - cw / 2f, ty - ch / 2f),
                        size = Size(cw, ch),
                        cornerRadius = cCorner
                    )
                    drawRoundRect(
                        color = accent,
                        topLeft = Offset(thumbX - cw / 2f, ty - ch / 2f),
                        size = Size(cw, ch),
                        cornerRadius = cCorner,
                        style = Stroke(width = 2.dp.toPx())
                    )
                }

                SliderStyle.PRISM_CAPSULE -> {
                    val trackH = 7.dp.toPx()
                    val r = CornerRadius(trackH / 2f, trackH / 2f)
                    drawRoundRect(
                        color = inactive,
                        topLeft = Offset(pad, cy - trackH / 2f),
                        size = Size(usable, trackH),
                        cornerRadius = r
                    )
                    val fillStart = min(originX, thumbX)
                    val fillW = abs(thumbX - originX)
                    if (fillW > 0.5f) {
                        drawRoundRect(
                            color = accent,
                            topLeft = Offset(fillStart, cy - trackH / 2f),
                            size = Size(fillW, trackH),
                            cornerRadius = r
                        )
                    }
                    if (hasDetents) {
                        drawDetentNotches(
                            snapPoints, strongSnapPoints, valueRange, span, isRtl, pad, usable, thumbX,
                            notchY = cy + 14.5.dp.toPx(), baseColor = tickColor, strongColor = accentTickColor
                        )
                    }
                    val cw = (30f + 3f * dragLift).dp.toPx()
                    val ch = (18f + 2f * dragLift).dp.toPx()
                    val cCorner = CornerRadius(ch / 2f, ch / 2f)
                    val topLeft = Offset(thumbX - cw / 2f, cy - ch / 2f)
                    drawRoundRect(
                        color = Color(0x22000000),
                        topLeft = Offset(topLeft.x, topLeft.y + 1.5.dp.toPx()),
                        size = Size(cw, ch),
                        cornerRadius = cCorner
                    )
                    drawRoundRect(
                        color = if (isDuotone) onPrimary else Color.White,
                        topLeft = topLeft,
                        size = Size(cw, ch),
                        cornerRadius = cCorner
                    )
                    if (isDuotone) {
                        drawRoundRect(
                            color = duotoneThumbBorder.copy(alpha = 0.28f * activeAlpha),
                            topLeft = topLeft,
                            size = Size(cw, ch),
                            cornerRadius = cCorner,
                            style = Stroke(width = 1.dp.toPx())
                        )
                    }
                    val barW = 10.dp.toPx()
                    val barH = 2.4.dp.toPx()
                    drawRoundRect(
                        color = accent.copy(alpha = 0.80f),
                        topLeft = Offset(thumbX - barW / 2f, cy - barH / 2f),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barH / 2f, barH / 2f)
                    )
                }

                SliderStyle.SEA_WAVE -> {
                    val strokeW = 4.2.dp.toPx()
                    val gap = 9.dp.toPx()
                    val amp = (3.2f + 1.1f * dragLift).dp.toPx()
                    val wavelength = 22.dp.toPx()
                    val taper = 9.dp.toPx()
                    val stepPx = 2.dp.toPx()

                    if (!isBidirectional) {
                        // Calm straight line on inactive side
                        if (!isRtl) {
                            if (thumbX + gap < size.width - pad) {
                                drawLine(
                                    color = inactive,
                                    start = Offset(thumbX + gap, cy),
                                    end = Offset(size.width - pad, cy),
                                    strokeWidth = strokeW,
                                    cap = StrokeCap.Round
                                )
                            }
                        } else {
                            if (thumbX - gap > pad) {
                                drawLine(
                                    color = inactive,
                                    start = Offset(pad, cy),
                                    end = Offset(thumbX - gap, cy),
                                    strokeWidth = strokeW,
                                    cap = StrokeCap.Round
                                )
                            }
                        }

                        // Flowing sine wave on active side
                        val wStart = if (isRtl) (thumbX + gap) else pad
                        val wEnd = if (isRtl) (size.width - pad) else (thumbX - gap)
                        drawSineWaveSegment(wavePath, wStart, wEnd, cy, amp, wavelength, taper, stepPx, wavePhase, reverseFlow = isRtl, accent, strokeW)
                    } else {
                        // Bidirectional center-zero mode (e.g., -60° .. 0° .. +60°):
                        // 1. Calm inactive baseline across full track excluding handle gap
                        val leftInactiveEnd = min(originX, thumbX) - (if (thumbX < originX) gap else 0f)
                        if (leftInactiveEnd > pad + 1.dp.toPx()) {
                            drawLine(
                                color = inactive,
                                start = Offset(pad, cy),
                                end = Offset(leftInactiveEnd, cy),
                                strokeWidth = strokeW,
                                cap = StrokeCap.Round
                            )
                        }
                        val rightInactiveStart = max(originX, thumbX) + (if (thumbX > originX) gap else 0f)
                        if (rightInactiveStart < size.width - pad - 1.dp.toPx()) {
                            drawLine(
                                color = inactive,
                                start = Offset(rightInactiveStart, cy),
                                end = Offset(size.width - pad, cy),
                                strokeWidth = strokeW,
                                cap = StrokeCap.Round
                            )
                        }
                        // If thumb sits right at centerOrigin, draw calm baseline on both sides cleanly
                        if (abs(thumbX - originX) < 1.dp.toPx()) {
                            if (originX - gap > pad) {
                                drawLine(color = inactive, start = Offset(pad, cy), end = Offset(originX - gap, cy), strokeWidth = strokeW, cap = StrokeCap.Round)
                            }
                            if (originX + gap < size.width - pad) {
                                drawLine(color = inactive, start = Offset(originX + gap, cy), end = Offset(size.width - pad, cy), strokeWidth = strokeW, cap = StrokeCap.Round)
                            }
                        } else if (thumbX > originX) {
                            // Growing rightward from center
                            drawSineWaveSegment(wavePath, originX, thumbX - gap, cy, amp, wavelength, taper, stepPx, wavePhase, reverseFlow = false, accent, strokeW)
                        } else {
                            // Growing leftward from center
                            drawSineWaveSegment(wavePath, thumbX + gap, originX, cy, amp, wavelength, taper, stepPx, wavePhase, reverseFlow = true, accent, strokeW)
                        }
                        // Subtle center anchor dot when thumb is away from center
                        if (abs(thumbX - originX) > 10.dp.toPx()) {
                            drawCircle(color = accent.copy(alpha = 0.60f), radius = 2.8.dp.toPx(), center = Offset(originX, cy))
                        }
                    }

                    if (hasDetents) {
                        drawDetentNotches(
                            snapPoints, strongSnapPoints, valueRange, span, isRtl, pad, usable, thumbX,
                            notchY = cy + 13.5.dp.toPx(), baseColor = tickColor, strongColor = accentTickColor
                        )
                    }

                    // Crisp vertical wave handle
                    val hw = (5f + 1.5f * dragLift).dp.toPx()
                    val hh = (20f + 4f * dragLift).dp.toPx()
                    drawRoundRect(
                        color = accent,
                        topLeft = Offset(thumbX - hw / 2f, cy - hh / 2f),
                        size = Size(hw, hh),
                        cornerRadius = CornerRadius(hw / 2f, hw / 2f)
                    )
                }

                SliderStyle.DEFAULT_M3 -> Unit
            }
        }
    }
}

private fun DrawScope.drawSineWaveSegment(
    wavePath: Path,
    wStart: Float,
    wEnd: Float,
    cy: Float,
    amp: Float,
    wavelength: Float,
    taper: Float,
    stepPx: Float,
    wavePhase: Float,
    reverseFlow: Boolean,
    color: Color,
    strokeW: Float
) {
    if (wEnd - wStart <= 3.dp.toPx()) return
    wavePath.reset()
    val phaseSign = if (reverseFlow) 1f else -1f
    var x = wStart
    var first = true
    while (x <= wEnd) {
        val fade = minOf(1f, (x - wStart) / taper, (wEnd - x) / taper).coerceAtLeast(0f)
        val angle = ((x - wStart) / wavelength) * (2.0 * PI).toFloat() + phaseSign * wavePhase
        val y = cy + sin(angle) * amp * fade
        if (first) {
            wavePath.moveTo(x, y)
            first = false
        } else {
            wavePath.lineTo(x, y)
        }
        x += stepPx
    }
    drawPath(
        path = wavePath,
        color = color,
        style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

private fun DrawScope.drawDetentNotches(
    snapPoints: List<Float>,
    strongSnapPoints: List<Float>,
    valueRange: ClosedFloatingPointRange<Float>,
    span: Float,
    isRtl: Boolean,
    pad: Float,
    usable: Float,
    thumbX: Float,
    notchY: Float,
    baseColor: Color,
    strongColor: Color
) {
    val strongR = 2.4.dp.toPx()
    val normalR = 1.7.dp.toPx()
    for (pt in snapPoints) {
        if (pt < valueRange.start - 1e-4f || pt > valueRange.endInclusive + 1e-4f) continue
        val pf = ((pt - valueRange.start) / span).coerceIn(0f, 1f)
        val px = pad + (if (isRtl) (1f - pf) else pf) * usable
        val isStrong = strongSnapPoints.any { abs(it - pt) <= 1e-3f }
        val isActive = abs(px - thumbX) <= 4.dp.toPx()
        drawCircle(
            color = when {
                isActive -> strongColor
                isStrong -> strongColor.copy(alpha = 0.85f)
                else -> baseColor
            },
            radius = if (isStrong || isActive) strongR else normalR,
            center = Offset(px, notchY)
        )
    }
}

/**
 * Custom dual-thumb range slider replacing the last raw Material3 RangeSlider in Media Trim.
 * Matches [OmniSlider]'s visual language, lifts the active thumb on drag, supports RTL & Duotone,
 * and delivers subtle [HapticFeedbackConstants.CLOCK_TICK] clicks when scrubbing across [tickInterval] boundaries.
 */
@Composable
fun OmniRangeSlider(
    value: ClosedFloatingPointRange<Float>,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    minGap: Float = 100f,
    tickInterval: Float = 1000f,
    onValueChangeFinished: (() -> Unit)? = null,
    enabled: Boolean = true,
    startContentDescription: String? = null,
    endContentDescription: String? = null
) {
    val omniColors = LocalOmniColors.current
    val v140 = LocalOmniStrings.current.v140
    val resolvedStartDesc = startContentDescription ?: v140.rangeSliderStartDesc
    val resolvedEndDesc = endContentDescription ?: v140.rangeSliderEndDesc
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val isDuotone = omniColors.isDuotoneTheme
    val duotoneThumbBorder = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
    val inactiveTrack = if (isDuotone) omniColors.secondaryCardBackground else omniColors.insetBackground
    val view = LocalView.current
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    val latestRange by rememberUpdatedState(valueRange)
    val latestValue by rememberUpdatedState(value)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinish by rememberUpdatedState(onValueChangeFinished)
    val latestIsRtl by rememberUpdatedState(isRtl)
    val latestEnabled by rememberUpdatedState(enabled)
    val latestMinGap by rememberUpdatedState(minGap)
    val latestTick by rememberUpdatedState(tickInterval)

    val reducedMotion = rememberReducedMotion()
    var activeThumb by remember { androidx.compose.runtime.mutableIntStateOf(0) } // 0 = none, 1 = start, 2 = end
    val startLift by animateFloatAsState(
        targetValue = if (activeThumb == 1) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "range_start_lift"
    )
    val endLift by animateFloatAsState(
        targetValue = if (activeThumb == 2) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "range_end_lift"
    )

    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-6f)
    val startFrac = ((value.start - valueRange.start) / span).coerceIn(0f, 1f)
    val endFrac = ((value.endInclusive - valueRange.start) / span).coerceIn(startFrac, 1f)
    val effectiveGap = minGap.coerceAtMost(span * 0.5f)
    val a11yStep = (span * 0.05f).coerceAtLeast(effectiveGap.coerceAtLeast(1e-4f))

    fun applyStart(targetValue: Float): Boolean {
        if (!latestEnabled) return false
        val rangeSpan = (latestRange.endInclusive - latestRange.start).coerceAtLeast(1e-6f)
        val gap = latestMinGap.coerceAtMost(rangeSpan * 0.5f)
        val cur = latestValue
        val nextStart = targetValue.coerceIn(
            latestRange.start,
            (cur.endInclusive - gap).coerceAtLeast(latestRange.start)
        )
        if (nextStart != cur.start) {
            latestOnChange(nextStart..cur.endInclusive)
            latestOnFinish?.invoke()
        }
        return true
    }

    fun applyEnd(targetValue: Float): Boolean {
        if (!latestEnabled) return false
        val rangeSpan = (latestRange.endInclusive - latestRange.start).coerceAtLeast(1e-6f)
        val gap = latestMinGap.coerceAtMost(rangeSpan * 0.5f)
        val cur = latestValue
        val nextEnd = targetValue.coerceIn(
            (cur.start + gap).coerceAtMost(latestRange.endInclusive),
            latestRange.endInclusive
        )
        if (nextEnd != cur.endInclusive) {
            latestOnChange(cur.start..nextEnd)
            latestOnFinish?.invoke()
        }
        return true
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics {
                if (!latestEnabled) disabled()
                stateDescription = "${(startFrac * 100f).roundToInt()}% – ${(endFrac * 100f).roundToInt()}%"
                if (latestEnabled) {
                    customActions = listOf(
                        CustomAccessibilityAction(v140.rangeSliderDecreaseStart) { applyStart(latestValue.start - a11yStep) },
                        CustomAccessibilityAction(v140.rangeSliderIncreaseStart) { applyStart(latestValue.start + a11yStep) },
                        CustomAccessibilityAction(v140.rangeSliderDecreaseEnd) { applyEnd(latestValue.endInclusive - a11yStep) },
                        CustomAccessibilityAction(v140.rangeSliderIncreaseEnd) { applyEnd(latestValue.endInclusive + a11yStep) }
                    )
                }
            }
            .pointerInput(valueRange) {
                val padPx = 14.dp.toPx()
                fun valueForX(rawX: Float): Float {
                    val usable = (size.width - padPx * 2f).coerceAtLeast(1f)
                    val logicalX = if (latestIsRtl) (size.width - rawX) else rawX
                    val frac = ((logicalX - padPx) / usable).coerceIn(0f, 1f)
                    return latestRange.start + frac * (latestRange.endInclusive - latestRange.start)
                }
                var lastTickBucket = Int.MIN_VALUE
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (!latestEnabled) return@detectHorizontalDragGestures
                        val v = valueForX(offset.x)
                        val cur = latestValue
                        activeThumb = if (abs(v - cur.start) <= abs(v - cur.endInclusive)) 1 else 2
                        lastTickBucket = if (latestTick > 0f) (v / latestTick).toInt() else Int.MIN_VALUE
                        val gap = latestMinGap.coerceAtMost((latestRange.endInclusive - latestRange.start) * 0.5f)
                        val next = if (activeThumb == 1) {
                            v.coerceIn(latestRange.start, (cur.endInclusive - gap).coerceAtLeast(latestRange.start))..cur.endInclusive
                        } else {
                            cur.start..v.coerceIn((cur.start + gap).coerceAtMost(latestRange.endInclusive), latestRange.endInclusive)
                        }
                        latestOnChange(next)
                    },
                    onHorizontalDrag = { change, _ ->
                        if (!latestEnabled || activeThumb == 0) return@detectHorizontalDragGestures
                        change.consume()
                        val v = valueForX(change.position.x)
                        val cur = latestValue
                        val gap = latestMinGap.coerceAtMost((latestRange.endInclusive - latestRange.start) * 0.5f)
                        val clamped = if (activeThumb == 1) {
                            v.coerceIn(latestRange.start, (cur.endInclusive - gap).coerceAtLeast(latestRange.start))
                        } else {
                            v.coerceIn((cur.start + gap).coerceAtMost(latestRange.endInclusive), latestRange.endInclusive)
                        }
                        if (latestTick > 0f) {
                            val bucket = (clamped / latestTick).toInt()
                            if (bucket != lastTickBucket) {
                                lastTickBucket = bucket
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                        val next = if (activeThumb == 1) clamped..cur.endInclusive else cur.start..clamped
                        latestOnChange(next)
                    },
                    onDragEnd = {
                        if (activeThumb != 0) {
                            activeThumb = 0
                            latestOnFinish?.invoke()
                        }
                    },
                    onDragCancel = {
                        if (activeThumb != 0) {
                            activeThumb = 0
                            latestOnFinish?.invoke()
                        }
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val totalWidthPx = with(density) { maxWidth.toPx() }
        val padPx = with(density) { 14.dp.toPx() }
        val halfThumbPx = with(density) { 24.dp.toPx() }
        val usablePx = (totalWidthPx - padPx * 2f).coerceAtLeast(1f)
        val startThumbX = padPx + (if (isRtl) (1f - startFrac) else startFrac) * usablePx
        val endThumbX = padPx + (if (isRtl) (1f - endFrac) else endFrac) * usablePx
        val maxStartRange = (value.endInclusive - effectiveGap).coerceAtLeast(valueRange.start)
        val minEndRange = (value.start + effectiveGap).coerceAtMost(valueRange.endInclusive)

        Canvas(modifier = Modifier.fillMaxWidth().height(40.dp)) {
            val pad = 14.dp.toPx()
            val usable = (size.width - pad * 2f).coerceAtLeast(1f)
            val cy = size.height / 2f
            val trackH = 6.dp.toPx()
            val trackR = CornerRadius(trackH / 2f, trackH / 2f)
            val alpha = if (enabled) 1f else 0.42f
            val accent = primary.copy(alpha = alpha)

            drawRoundRect(
                color = inactiveTrack.copy(alpha = alpha),
                topLeft = Offset(pad, cy - trackH / 2f),
                size = Size(usable, trackH),
                cornerRadius = trackR
            )

            val sx = pad + (if (isRtl) (1f - startFrac) else startFrac) * usable
            val ex = pad + (if (isRtl) (1f - endFrac) else endFrac) * usable
            val activeL = min(sx, ex)
            val activeW = abs(ex - sx).coerceAtLeast(1f)
            drawRoundRect(
                color = accent,
                topLeft = Offset(activeL, cy - trackH / 2f),
                size = Size(activeW, trackH),
                cornerRadius = trackR
            )

            fun drawHandle(cx: Float, lift: Float) {
                val hw = (14f + 3f * lift).dp.toPx()
                val hh = (22f + 4f * lift).dp.toPx()
                val cCorner = CornerRadius(hw / 2f, hw / 2f)
                val tl = Offset(cx - hw / 2f, cy - hh / 2f)
                drawRoundRect(
                    color = Color(0x26000000),
                    topLeft = Offset(tl.x, tl.y + 1.5.dp.toPx()),
                    size = Size(hw, hh),
                    cornerRadius = cCorner
                )
                drawRoundRect(
                    color = if (isDuotone) onPrimary else Color.White,
                    topLeft = tl,
                    size = Size(hw, hh),
                    cornerRadius = cCorner
                )
                drawRoundRect(
                    color = if (isDuotone && omniColors.primaryOutlineColor != Color.Transparent) {
                        duotoneThumbBorder.copy(alpha = 0.28f * alpha)
                    } else {
                        accent.copy(alpha = 0.85f)
                    },
                    topLeft = tl,
                    size = Size(hw, hh),
                    cornerRadius = cCorner,
                    style = Stroke(width = (1.6f + 0.5f * lift).dp.toPx())
                )
                val barW = 2.2.dp.toPx()
                val barH = 8.dp.toPx()
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(cx - barW / 2f, cy - barH / 2f),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                )
            }

            drawHandle(sx, startLift)
            drawHandle(ex, endLift)
        }

        // Dual independent TalkBack thumb nodes positioned over the rendered start & end handles.
        Box(
            modifier = Modifier
                .absoluteOffset {
                    IntOffset(
                        x = (startThumbX - halfThumbPx).coerceIn(0f, (totalWidthPx - halfThumbPx * 2f).coerceAtLeast(0f)).roundToInt(),
                        y = 0
                    )
                }
                .size(48.dp)
                .semantics {
                    contentDescription = resolvedStartDesc
                    stateDescription = "${(startFrac * 100f).roundToInt()}%"
                    if (!latestEnabled) disabled()
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = value.start.coerceIn(valueRange.start, maxStartRange),
                        range = valueRange.start..maxStartRange
                    )
                    setProgress { target -> applyStart(target) }
                }
        )
        Box(
            modifier = Modifier
                .absoluteOffset {
                    IntOffset(
                        x = (endThumbX - halfThumbPx).coerceIn(0f, (totalWidthPx - halfThumbPx * 2f).coerceAtLeast(0f)).roundToInt(),
                        y = 0
                    )
                }
                .size(48.dp)
                .semantics {
                    contentDescription = resolvedEndDesc
                    stateDescription = "${(endFrac * 100f).roundToInt()}%"
                    if (!latestEnabled) disabled()
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = value.endInclusive.coerceIn(minEndRange, valueRange.endInclusive),
                        range = minEndRange..valueRange.endInclusive
                    )
                    setProgress { target -> applyEnd(target) }
                }
        )
    }
}
