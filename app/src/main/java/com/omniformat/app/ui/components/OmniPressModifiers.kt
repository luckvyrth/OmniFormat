package com.omniformat.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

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
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    private val pressProgress = Animatable(0f)
    private var collectJob: Job? = null
    private val animSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    private fun isReducedMotion(): Boolean = runCatching {
        isReducedMotionEnabled(currentValueOf(LocalContext))
    }.getOrDefault(false)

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
                    val reduced = isReducedMotion()
                    launch {
                        if (reduced) {
                            pressProgress.snapTo(0f)
                        } else {
                            pressProgress.animateTo(if (isPressed) 1f else 0f, animSpec)
                        }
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
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val glowAlpha = Animatable(0f)
    private var pressOffset: Offset = Offset.Unspecified
    private var collectJob: Job? = null

    private fun isReducedMotion(): Boolean = runCatching {
        isReducedMotionEnabled(currentValueOf(LocalContext))
    }.getOrDefault(false)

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
                        val reduced = isReducedMotion()
                        launch {
                            if (reduced) {
                                glowAlpha.snapTo(0f)
                            } else {
                                glowAlpha.animateTo(1f, tween(durationMillis = 120, easing = FastOutSlowInEasing))
                            }
                        }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        val reduced = isReducedMotion()
                        launch {
                            if (reduced) {
                                glowAlpha.snapTo(0f)
                            } else {
                                glowAlpha.animateTo(0f, tween(durationMillis = 320, easing = FastOutSlowInEasing))
                            }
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
