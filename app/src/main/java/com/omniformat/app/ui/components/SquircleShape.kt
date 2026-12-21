package com.omniformat.app.ui.components

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * Pure-Kotlin continuous-curvature Superellipse (Squircle) [Shape] inspired by hardware R-corners.
 *
 * Unlike standard circular arcs (`RoundedCornerShape`), which exhibit a curvature jump where
 * straight edges meet the arc, [SquircleShape] smoothly eases curvature into each corner via
 * symmetric extended cubic Bézier arms while preserving the visual corner footprint of [cornerRadius].
 */
@Immutable
data class SquircleShape(
    val cornerRadius: Dp,
    val smoothing: Float = DEFAULT_SQUIRCLE_SMOOTHING
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val radiusPx = with(density) { cornerRadius.toPx() }.coerceAtLeast(0f)
        return Outline.Generic(
            buildSquirclePath(
                width = size.width,
                height = size.height,
                topStart = radiusPx,
                topEnd = radiusPx,
                bottomEnd = radiusPx,
                bottomStart = radiusPx,
                smoothing = smoothing
            )
        )
    }

    companion object {
        const val DEFAULT_SQUIRCLE_SMOOTHING = 0.62f
    }
}

/**
 * Continuous-curvature Superellipse [Shape] with independent corner radii (e.g. top-rounded sheets).
 */
@Immutable
data class AsymmetricSquircleShape(
    val topStart: Dp = 0.dp,
    val topEnd: Dp = 0.dp,
    val bottomEnd: Dp = 0.dp,
    val bottomStart: Dp = 0.dp,
    val smoothing: Float = SquircleShape.DEFAULT_SQUIRCLE_SMOOTHING
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val rtl = layoutDirection == LayoutDirection.Rtl
        val tl = with(density) { (if (rtl) topEnd else topStart).toPx() }.coerceAtLeast(0f)
        val tr = with(density) { (if (rtl) topStart else topEnd).toPx() }.coerceAtLeast(0f)
        val br = with(density) { (if (rtl) bottomStart else bottomEnd).toPx() }.coerceAtLeast(0f)
        val bl = with(density) { (if (rtl) bottomEnd else bottomStart).toPx() }.coerceAtLeast(0f)
        return Outline.Generic(
            buildSquirclePath(
                width = size.width,
                height = size.height,
                topStart = tl,
                topEnd = tr,
                bottomEnd = br,
                bottomStart = bl,
                smoothing = smoothing
            )
        )
    }
}

fun squircleShape(
    radiusDp: Float,
    smoothing: Float = SquircleShape.DEFAULT_SQUIRCLE_SMOOTHING
): SquircleShape = SquircleShape(
    cornerRadius = radiusDp.coerceAtLeast(0f).dp,
    smoothing = smoothing
)

internal fun buildSquirclePath(
    width: Float,
    height: Float,
    topStart: Float,
    topEnd: Float,
    bottomEnd: Float,
    bottomStart: Float,
    smoothing: Float
): Path {
    val path = Path()
    if (width <= 0f || height <= 0f) return path

    val s = smoothing.coerceIn(0f, 1f)
    val maxArm = min(width, height) * 0.5f
    // Extended arm factor + tighter cubic handle pulls the curve into an exact superellipse profile
    // while maintaining identical diagonal corner inset to circular radius `r`.
    val armScale = 1f + 0.36f * s
    val handleFactor = 0.55228475f + 0.25f * s

    fun arm(r: Float): Float = min(r * armScale, maxArm)

    val tl = arm(topStart)
    val tr = arm(topEnd)
    val br = arm(bottomEnd)
    val bl = arm(bottomStart)

    val tlH = tl * handleFactor
    val trH = tr * handleFactor
    val brH = br * handleFactor
    val blH = bl * handleFactor

    path.moveTo(tl, 0f)

    // Top edge -> Top-right corner
    path.lineTo(width - tr, 0f)
    if (tr > 0f) {
        path.cubicTo(
            x1 = width - tr + trH, y1 = 0f,
            x2 = width, y2 = tr - trH,
            x3 = width, y3 = tr
        )
    }

    // Right edge -> Bottom-right corner
    path.lineTo(width, height - br)
    if (br > 0f) {
        path.cubicTo(
            x1 = width, y1 = height - br + brH,
            x2 = width - br + brH, y2 = height,
            x3 = width - br, y3 = height
        )
    }

    // Bottom edge -> Bottom-left corner
    path.lineTo(bl, height)
    if (bl > 0f) {
        path.cubicTo(
            x1 = bl - blH, y1 = height,
            x2 = 0f, y2 = height - bl + blH,
            x3 = 0f, y3 = height - bl
        )
    }

    // Left edge -> Top-left corner
    path.lineTo(0f, tl)
    if (tl > 0f) {
        path.cubicTo(
            x1 = 0f, y1 = tl - tlH,
            x2 = tl - tlH, y2 = 0f,
            x3 = tl, y3 = 0f
        )
    }

    path.close()
    return path
}
