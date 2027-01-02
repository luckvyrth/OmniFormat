package com.omniformat.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.contrastRatio
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Builds an exact four-side perforated postage stamp vector [Path] with inward semicircular
 * tooth cutouts along all four edges.
 */
internal fun buildFourSideStampPath(
    width: Float,
    height: Float,
    toothRadiusPx: Float,
    pitchPx: Float,
    cornerRadiusPx: Float
): Path {
    val path = Path()
    val w = width.coerceAtLeast(16f)
    val h = height.coerceAtLeast(16f)
    val r = toothRadiusPx.coerceIn(1.5f, minOf(w, h) * 0.14f)
    val margin = r * 1.45f
    val countX = floor(((w - margin * 2f) / pitchPx).toDouble()).toInt().coerceAtLeast(3)
    val countY = floor(((h - margin * 2f) / pitchPx).toDouble()).toInt().coerceAtLeast(2)
    val stepX = (w - margin * 2f) / countX
    val stepY = (h - margin * 2f) / countY
    val cr = cornerRadiusPx.coerceIn(1f, margin * 0.8f)

    path.moveTo(cr, 0f)
    // Top edge: left -> right (inward downward semicircle: start 180 deg, sweep -180 deg)
    for (i in 0 until countX) {
        val cx = margin + (i + 0.5f) * stepX
        path.lineTo(cx - r, 0f)
        path.arcTo(
            rect = Rect(cx - r, -r, cx + r, r),
            startAngleDegrees = 180f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false
        )
    }
    path.lineTo(w - cr, 0f)
    path.quadraticTo(w, 0f, w, cr)

    // Right edge: top -> bottom (inward leftward semicircle: start 270 deg, sweep -180 deg)
    for (i in 0 until countY) {
        val cy = margin + (i + 0.5f) * stepY
        path.lineTo(w, cy - r)
        path.arcTo(
            rect = Rect(w - r, cy - r, w + r, cy + r),
            startAngleDegrees = 270f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false
        )
    }
    path.lineTo(w, h - cr)
    path.quadraticTo(w, h, w - cr, h)

    // Bottom edge: right -> left (inward upward semicircle: start 0 deg, sweep -180 deg)
    for (i in countX - 1 downTo 0) {
        val cx = margin + (i + 0.5f) * stepX
        path.lineTo(cx + r, h)
        path.arcTo(
            rect = Rect(cx - r, h - r, cx + r, h + r),
            startAngleDegrees = 0f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false
        )
    }
    path.lineTo(cr, h)
    path.quadraticTo(0f, h, 0f, h - cr)

    // Left edge: bottom -> top (inward rightward semicircle: start 90 deg, sweep -180 deg)
    for (i in countY - 1 downTo 0) {
        val cy = margin + (i + 0.5f) * stepY
        path.lineTo(0f, cy + r)
        path.arcTo(
            rect = Rect(-r, cy - r, r, cy + r),
            startAngleDegrees = 90f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false
        )
    }
    path.lineTo(0f, cr)
    path.quadraticTo(0f, 0f, cr, 0f)
    path.close()
    return path
}

/**
 * Builds a Sea-Breeze Postcard [Path] with smooth rounded left corners and fine semicircular
 * postage perforations carved along the right edge.
 */
internal fun buildRightPerfPostcardPath(
    width: Float,
    height: Float,
    toothRadiusPx: Float,
    pitchPx: Float,
    leftCornerPx: Float
): Path {
    val path = Path()
    val w = width.coerceAtLeast(16f)
    val h = height.coerceAtLeast(16f)
    val r = toothRadiusPx.coerceIn(1.5f, minOf(w, h) * 0.14f)
    val cr = leftCornerPx.coerceIn(4f, minOf(w, h) * 0.38f)
    val rightMargin = (r * 2.2f).coerceAtLeast(6f)
    val usable = (h - rightMargin * 2f).coerceAtLeast(pitchPx)
    val countY = (usable / pitchPx).roundToInt().coerceAtLeast(2)
    val stepY = usable / countY
    val rCorner = 3.5f

    path.moveTo(cr, 0f)
    path.lineTo(w - rCorner, 0f)
    path.quadraticTo(w, 0f, w, rCorner)

    for (i in 0 until countY) {
        val cy = rightMargin + (i + 0.5f) * stepY
        path.lineTo(w, cy - r)
        path.arcTo(
            rect = Rect(w - r, cy - r, w + r, cy + r),
            startAngleDegrees = 270f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false
        )
    }
    path.lineTo(w, h - rCorner)
    path.quadraticTo(w, h, w - rCorner, h)
    path.lineTo(cr, h)
    path.quadraticTo(0f, h, 0f, h - cr)
    path.lineTo(0f, cr)
    path.quadraticTo(0f, 0f, cr, 0f)
    path.close()
    return path
}

/**
 * Draws a subtle circular postal cancel ring + 3 coastal sea-breeze wave lines in the bottom-right corner.
 */
private fun DrawScope.drawCoastalWavePostmark(
    color: Color,
    alpha: Float
) {
    if (alpha <= 0.01f) return
    val c = color.copy(alpha = alpha)
    val ringR = (minOf(size.width, size.height) * 0.21f).coerceIn(7.5.dp.toPx(), 14.5.dp.toPx())
    val cx = size.width - ringR * 1.05f
    val cy = size.height - ringR * 0.88f
    val ringStroke = Stroke(width = 1.05.dp.toPx())
    val innerDashStroke = Stroke(
        width = 0.85.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.4.dp.toPx(), 2.4.dp.toPx()))
    )
    drawCircle(color = c, radius = ringR, center = Offset(cx, cy), style = ringStroke)
    drawCircle(color = c, radius = ringR * 0.64f, center = Offset(cx, cy), style = innerDashStroke)

    val waveStroke = Stroke(width = 0.95.dp.toPx(), cap = StrokeCap.Round)
    val startX = (cx - ringR - 15.dp.toPx()).coerceAtLeast(6.dp.toPx())
    val waveLen = (cx - ringR - startX).coerceAtLeast(8.dp.toPx())
    val seg = waveLen / 2f
    val amp = 2.0.dp.toPx()
    val spacing = 4.2.dp.toPx()
    for (row in -1..1) {
        val wy = cy + row * spacing
        val wp = Path().apply {
            moveTo(startX, wy)
            quadraticTo(startX + seg * 0.5f, wy - amp, startX + seg, wy)
            quadraticTo(startX + seg * 1.5f, wy + amp, startX + waveLen, wy)
        }
        drawPath(path = wp, color = c, style = waveStroke)
    }
}

/**
 * Unified, zero-allocation selectable option tile supporting all 4 user-selectable [TileStyle] designs:
 * - [TileStyle.POSTCARD] (Default): Spacious coastal postcard -> right-edge perforated postcard + wave postmark + mini corner stamp & dot
 * - [TileStyle.STAMP_SLOT]: Blank dashed postage slot + corner ticks -> 4-side perforated white-border postage stamp + dot
 * - [TileStyle.STAMP_IVORY]: Embossed ivory perforated stamp -> primary-printed perforated stamp + dot
 * - [TileStyle.CLASSIC]: Crisp adaptive-corner squircle tile + top-right selection dot
 */
@Composable
fun OmniSelectableTile(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    topIcon: ImageVector? = null,
    topColorSwatch: Color? = null,
    compact: Boolean = false,
    minHeight: Dp = if (compact) 48.dp else if (subtitle != null || topIcon != null) 62.dp else if (topColorSwatch != null) 54.dp else 48.dp,
    titleFontSizeSp: Float = if (compact) 13f else 13.5f,
    horizontalPaddingOverride: Dp? = null,
    styleOverride: TileStyle? = null,
    role: Role = Role.RadioButton
) {
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val isLargeFont = LocalDensity.current.fontScale >= 1.3f
    val tileStyle = styleOverride ?: omniColors.tileStyle
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val interaction = remember { MutableInteractionSource() }

    val paperColor = when {
        omniColors.isDuotoneTheme -> omniColors.cardBackground
        omniColors.isDark -> Color(0xFF262D3B)
        else -> Color(0xFFFCFBF8)
    }

    // Postcard style always uses the signature soft coastal card wash with crisp primary ink/outline
    // across every size (spacious cards show the mini corner stamp; narrow/compact tiles show a clean dot),
    // falling back to solid primary fill only on strict 2-color Duotone themes.
    val postcardSoftSelected = tileStyle == TileStyle.POSTCARD && !omniColors.isDuotoneTheme
    // Engraved White Stamp keeps its crisp ivory/paper ground when selected, printed with double primary
    // engraving frames and primary wave postmark so it is unmistakably distinct from STAMP_SLOT's solid pasted stamp.
    val ivoryEngravedInk = if (contrastRatio(paperColor, primary) >= 3.0f) primary else onSurface

    val targetTitleColor = when {
        !selected -> onSurface
        tileStyle == TileStyle.STAMP_IVORY -> ivoryEngravedInk
        postcardSoftSelected -> onSurface
        else -> onPrimary
    }
    val targetSubColor = when {
        !selected -> onSurfaceVariant
        tileStyle == TileStyle.STAMP_IVORY -> ivoryEngravedInk.copy(alpha = 0.84f)
        postcardSoftSelected -> if (contrastRatio(omniColors.cardBackground, primary) >= 3.0f) primary else onSurfaceVariant
        else -> onPrimary.copy(alpha = 0.86f)
    }
    val reducedMotion = rememberReducedMotion()
    val titleColor by animateColorAsState(
        targetValue = targetTitleColor,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 160),
        label = "tile_title_color"
    )
    val subColor by animateColorAsState(
        targetValue = targetSubColor,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 160),
        label = "tile_sub_color"
    )
    val selectAnim by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "tile_sel_anim"
    )

    val cornerDp = resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.60f, minDp = 10f, maxDp = 16f)
    val paperStrokeColor = when {
        omniColors.isDuotoneTheme -> omniColors.hairlineDivider
        omniColors.isDark -> Color.White.copy(alpha = 0.14f)
        else -> Color(0x20151C26)
    }
    val slotDashColor = when {
        omniColors.isDuotoneTheme -> omniColors.hairlineDivider.copy(alpha = 0.85f)
        omniColors.isDark -> Color(0x44A8C4E8)
        else -> Color(0x3A244C78)
    }
    val slotFillColor = when {
        omniColors.isDuotoneTheme -> omniColors.secondaryCardBackground.copy(alpha = 0.55f)
        omniColors.isDark -> omniColors.secondaryCardBackground.copy(alpha = 0.72f)
        else -> omniColors.secondaryCardBackground.copy(alpha = 0.65f)
    }
    val postcardSelectedBg = when {
        omniColors.isDuotoneTheme -> primary
        omniColors.isDark -> Color(0xFF1D2738)
        else -> primary.copy(alpha = 0.08f)
    }
    val restFillColor = omniColors.secondaryCardBackground

    val horizontalPad = horizontalPaddingOverride ?: when (tileStyle) {
        TileStyle.STAMP_SLOT, TileStyle.STAMP_IVORY -> if (compact) 7.dp else 9.dp
        TileStyle.POSTCARD -> if (compact) 7.dp else 9.dp
        TileStyle.CLASSIC -> if (compact) 7.dp else 9.dp
    }
    val verticalPad = when (tileStyle) {
        TileStyle.STAMP_SLOT, TileStyle.STAMP_IVORY -> if (compact) 7.dp else 9.dp
        else -> if (compact) 6.dp else 8.dp
    }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = minHeight.coerceAtLeast(48.dp))
            .liquidPressScale(interaction, pressedScaleX = 0.95f, pressedScaleY = 0.94f)
            .drawWithCache {
                val isNarrowTile = size.width < 92.dp.toPx()
                val isSpaciousPostcard = size.width >= 116.dp.toPx() && size.height >= 48.dp.toPx()
                val toothR = (if (compact || isNarrowTile) 2.2.dp else 2.8.dp).toPx()
                val pitch = (if (compact || isNarrowTile) 8.8.dp else 10.5.dp).toPx()
                val stampCorner = 2.5.dp.toPx()
                val rClassic = cornerDp.dp.toPx()
                val classicCorner = CornerRadius(rClassic, rClassic)
                val fourSidePath = if (tileStyle == TileStyle.STAMP_IVORY) {
                    buildFourSideStampPath(size.width, size.height, toothR, pitch, stampCorner)
                } else null
                val slotInsetPx = 1.6.dp.toPx()
                val slotPastedPath = if (tileStyle == TileStyle.STAMP_SLOT) {
                    buildFourSideStampPath(
                        (size.width - slotInsetPx * 2f).coerceAtLeast(16f),
                        (size.height - slotInsetPx * 2f).coerceAtLeast(16f),
                        toothR,
                        pitch,
                        stampCorner
                    )
                } else null
                val rightPerfPath = if (tileStyle == TileStyle.POSTCARD) {
                    buildRightPerfPostcardPath(size.width, size.height, toothR, pitch, rClassic.coerceAtMost(14.dp.toPx()))
                } else null
                val stampPad = (if (compact || isNarrowTile) 3.8.dp else 5.2.dp).toPx()
                val innerStampCorner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                val paperStroke = Stroke(width = 0.7.dp.toPx())
                val fineInnerStroke = Stroke(width = 0.65.dp.toPx())
                val engravedOuterStroke = Stroke(width = 1.2.dp.toPx())
                val engravedInnerDash = Stroke(
                    width = 0.7.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.6.dp.toPx(), 2.0.dp.toPx()))
                )
                val dashStroke = Stroke(
                    width = 1.05.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                )
                val ghostSlotDash = Stroke(
                    width = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.5.dp.toPx(), 3.0.dp.toPx()))
                )
                val cropStroke = Stroke(width = 0.95.dp.toPx(), cap = StrokeCap.Round)
                val postcardStroke = Stroke(width = 1.15.dp.toPx())
                val dotRadius = (if (isNarrowTile) 2.1.dp else 2.6.dp).toPx()
                val dotInset = (if (isNarrowTile) 4.2.dp else 5.dp).toPx()
                val duotoneOutline = if (omniColors.isDuotoneTheme && omniColors.primaryOutlineColor != Color.Transparent) {
                    omniColors.primaryOutlineColor
                } else Color.Transparent

                onDrawBehind {
                    val s = selectAnim.coerceIn(0f, 1f)
                    when (tileStyle) {
                        TileStyle.CLASSIC -> {
                            val bg = if (selected) primary else restFillColor
                            drawRoundRect(color = bg, cornerRadius = classicCorner)
                            if (!selected) {
                                drawRoundRect(color = paperStrokeColor, cornerRadius = classicCorner, style = paperStroke)
                            } else if (duotoneOutline != Color.Transparent) {
                                drawRoundRect(color = duotoneOutline, cornerRadius = classicCorner, style = paperStroke)
                            }
                            if (s > 0.05f) {
                                drawCircle(
                                    color = onPrimary.copy(alpha = 0.94f * s),
                                    radius = dotRadius * (0.4f + 0.6f * s),
                                    center = Offset(size.width - 8.dp.toPx(), 8.dp.toPx())
                                )
                            }
                        }

                        TileStyle.STAMP_SLOT -> {
                            if (!selected) {
                                val inset = 1.dp.toPx()
                                val slotCorner = CornerRadius(11.dp.toPx(), 11.dp.toPx())
                                drawRoundRect(
                                    color = slotFillColor,
                                    topLeft = Offset(inset, inset),
                                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                                    cornerRadius = slotCorner
                                )
                                drawRoundRect(
                                    color = slotDashColor,
                                    topLeft = Offset(inset, inset),
                                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                                    cornerRadius = slotCorner,
                                    style = dashStroke
                                )
                                // Subtle top-left & bottom-right postal registration corner ticks
                                val m = 6.5.dp.toPx()
                                val tLen = 4.dp.toPx()
                                val cropPath = Path().apply {
                                    moveTo(m, m + tLen); lineTo(m, m); lineTo(m + tLen, m)
                                    moveTo(size.width - m - tLen, size.height - m)
                                    lineTo(size.width - m, size.height - m)
                                    lineTo(size.width - m, size.height - m - tLen)
                                }
                                drawPath(cropPath, color = slotDashColor, style = cropStroke)
                            } else {
                                // Subtle outer dashed postage slot ghost + slightly tilted solid stamp pasted inside
                                val ghostCorner = CornerRadius(10.dp.toPx(), 10.dp.toPx())
                                drawRoundRect(
                                    color = slotDashColor.copy(alpha = slotDashColor.alpha * 0.72f),
                                    topLeft = Offset(0.8.dp.toPx(), 0.8.dp.toPx()),
                                    size = Size(size.width - 1.6.dp.toPx(), size.height - 1.6.dp.toPx()),
                                    cornerRadius = ghostCorner,
                                    style = ghostSlotDash
                                )
                                val path = slotPastedPath!!
                                val pw = (size.width - slotInsetPx * 2f).coerceAtLeast(16f)
                                val ph = (size.height - slotInsetPx * 2f).coerceAtLeast(16f)
                                val inW = (pw - stampPad * 2f).coerceAtLeast(8f)
                                val inH = (ph - stampPad * 2f).coerceAtLeast(8f)
                                withTransform({
                                    translate(left = slotInsetPx, top = slotInsetPx)
                                    rotate(degrees = -1.1f * s, pivot = Offset(pw * 0.5f, ph * 0.5f))
                                }) {
                                    drawPath(path = path, color = paperColor)
                                    drawPath(path = path, color = paperStrokeColor, style = paperStroke)
                                    drawRoundRect(
                                        color = primary,
                                        topLeft = Offset(stampPad, stampPad),
                                        size = Size(inW, inH),
                                        cornerRadius = innerStampCorner
                                    )
                                    val innerClip = Path().apply {
                                        addRoundRect(
                                            androidx.compose.ui.geometry.RoundRect(
                                                stampPad, stampPad, stampPad + inW, stampPad + inH, innerStampCorner
                                            )
                                        )
                                    }
                                    clipPath(innerClip) {
                                        drawCoastalWavePostmark(color = onPrimary, alpha = 0.22f * s)
                                    }
                                    drawRoundRect(
                                        color = onPrimary.copy(alpha = 0.28f),
                                        topLeft = Offset(stampPad + 1.5.dp.toPx(), stampPad + 1.5.dp.toPx()),
                                        size = Size((inW - 3.dp.toPx()).coerceAtLeast(4f), (inH - 3.dp.toPx()).coerceAtLeast(4f)),
                                        cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
                                        style = fineInnerStroke
                                    )
                                    drawCircle(
                                        color = onPrimary.copy(alpha = 0.96f * s),
                                        radius = dotRadius * (0.4f + 0.6f * s),
                                        center = Offset(pw - stampPad - dotInset, stampPad + dotInset)
                                    )
                                }
                            }
                        }

                        TileStyle.STAMP_IVORY -> {
                            val path = fourSidePath!!
                            drawPath(path = path, color = paperColor)
                            val inW = (size.width - stampPad * 2f).coerceAtLeast(8f)
                            val inH = (size.height - stampPad * 2f).coerceAtLeast(8f)
                            if (!selected) {
                                drawPath(path = path, color = paperStrokeColor, style = paperStroke)
                                drawRoundRect(
                                    color = restFillColor,
                                    topLeft = Offset(stampPad, stampPad),
                                    size = Size(inW, inH),
                                    cornerRadius = innerStampCorner
                                )
                                drawRoundRect(
                                    color = paperStrokeColor,
                                    topLeft = Offset(stampPad, stampPad),
                                    size = Size(inW, inH),
                                    cornerRadius = innerStampCorner,
                                    style = fineInnerStroke
                                )
                            } else {
                                // Crisp engraved white/ivory paper stamp: tinted paper wash + double engraved primary frame + primary postmark & dot
                                drawPath(path = path, color = ivoryEngravedInk.copy(alpha = 0.56f), style = engravedOuterStroke)
                                drawRoundRect(
                                    color = ivoryEngravedInk.copy(alpha = if (omniColors.isDark) 0.14f else 0.08f),
                                    topLeft = Offset(stampPad, stampPad),
                                    size = Size(inW, inH),
                                    cornerRadius = innerStampCorner
                                )
                                val innerClip = Path().apply {
                                    addRoundRect(
                                        androidx.compose.ui.geometry.RoundRect(
                                            stampPad, stampPad, stampPad + inW, stampPad + inH, innerStampCorner
                                        )
                                    )
                                }
                                clipPath(innerClip) {
                                    drawCoastalWavePostmark(color = ivoryEngravedInk, alpha = 0.16f * s)
                                }
                                drawRoundRect(
                                    color = ivoryEngravedInk.copy(alpha = 0.88f),
                                    topLeft = Offset(stampPad, stampPad),
                                    size = Size(inW, inH),
                                    cornerRadius = innerStampCorner,
                                    style = engravedOuterStroke
                                )
                                val innerInset = 2.4.dp.toPx()
                                if (inW > innerInset * 2f + 6f && inH > innerInset * 2f + 6f) {
                                    drawRoundRect(
                                        color = ivoryEngravedInk.copy(alpha = 0.36f),
                                        topLeft = Offset(stampPad + innerInset, stampPad + innerInset),
                                        size = Size(inW - innerInset * 2f, inH - innerInset * 2f),
                                        cornerRadius = CornerRadius(2.4.dp.toPx(), 2.4.dp.toPx()),
                                        style = engravedInnerDash
                                    )
                                }
                                drawCircle(
                                    color = ivoryEngravedInk.copy(alpha = 0.96f * s),
                                    radius = dotRadius * (0.4f + 0.6f * s),
                                    center = Offset(size.width - stampPad - dotInset, stampPad + dotInset)
                                )
                            }
                        }

                        TileStyle.POSTCARD -> {
                            if (!selected) {
                                drawRoundRect(color = restFillColor, cornerRadius = classicCorner)
                                drawRoundRect(color = paperStrokeColor, cornerRadius = classicCorner, style = paperStroke)
                                // Delicate editorial bottom postal rule line
                                val lineY = size.height - 6.dp.toPx()
                                val lineStart = (if (isNarrowTile) 7.dp else 10.dp).toPx()
                                val lineEnd = (size.width * 0.36f).coerceAtLeast(lineStart + 8.dp.toPx())
                                drawLine(
                                    color = paperStrokeColor,
                                    start = Offset(lineStart, lineY),
                                    end = Offset(lineEnd, lineY),
                                    strokeWidth = 0.9.dp.toPx(),
                                    cap = StrokeCap.Round
                                )
                            } else {
                                val path = rightPerfPath!!
                                val fill = if (postcardSoftSelected) postcardSelectedBg else primary
                                drawPath(path = path, color = fill)
                                clipPath(path) {
                                    drawCoastalWavePostmark(
                                        color = if (postcardSoftSelected) primary else onPrimary,
                                        alpha = (if (postcardSoftSelected) 0.11f else 0.18f) * s
                                    )
                                }
                                if (postcardSoftSelected) {
                                    drawPath(path = path, color = primary.copy(alpha = 0.78f), style = postcardStroke)
                                    if (isSpaciousPostcard) {
                                        // Spacious 2-3 column cards: miniature corner stamp badge + bright dot
                                        val sw = 11.dp.toPx()
                                        val sh = 13.dp.toPx()
                                        val sx = size.width - sw - 6.dp.toPx()
                                        val sy = 5.5.dp.toPx()
                                        drawRoundRect(
                                            color = primary,
                                            topLeft = Offset(sx, sy),
                                            size = Size(sw, sh),
                                            cornerRadius = CornerRadius(2.6.dp.toPx(), 2.6.dp.toPx())
                                        )
                                        drawCircle(
                                            color = onPrimary.copy(alpha = 0.96f * s),
                                            radius = 2.0.dp.toPx() * (0.4f + 0.6f * s),
                                            center = Offset(sx + sw - 3.4.dp.toPx(), sy + 3.4.dp.toPx())
                                        )
                                    } else {
                                        // Narrow 4-5 column tiles: crisp tucked postage dot (zero text collision!)
                                        drawCircle(
                                            color = primary.copy(alpha = 0.96f * s),
                                            radius = 2.6.dp.toPx() * (0.4f + 0.6f * s),
                                            center = Offset(size.width - 7.5.dp.toPx(), 7.dp.toPx())
                                        )
                                    }
                                } else {
                                    if (duotoneOutline != Color.Transparent) {
                                        drawPath(path = path, color = duotoneOutline, style = paperStroke)
                                    }
                                    drawCircle(
                                        color = onPrimary.copy(alpha = 0.95f * s),
                                        radius = dotRadius * (0.4f + 0.6f * s),
                                        center = Offset(size.width - (if (isNarrowTile) 7.5.dp else 9.dp).toPx(), 7.5.dp.toPx())
                                    )
                                }
                            }
                        }
                    }
                }
            }
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = role,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            )
            .padding(horizontal = horizontalPad, vertical = verticalPad),
        contentAlignment = Alignment.Center
    ) {
        if (topIcon != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = topIcon,
                    contentDescription = null,
                    tint = titleColor,
                    modifier = Modifier.size(19.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = titleFontSizeSp.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = titleColor,
                    maxLines = if (isLargeFont) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = isLargeFont,
                    textAlign = TextAlign.Center
                )
            }
        } else if (topColorSwatch != null) {
            val swatchBorder = if (selected && !postcardSoftSelected) {
                onPrimary.copy(alpha = 0.72f)
            } else {
                onSurfaceVariant.copy(alpha = 0.35f)
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(topColorSwatch)
                        .border(1.dp, swatchBorder, CircleShape)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = titleFontSizeSp.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = titleColor,
                    maxLines = if (isLargeFont) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = isLargeFont,
                    textAlign = TextAlign.Center
                )
            }
        } else if (subtitle != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (leadingIcon != null) {
                        Icon(
                            imageVector = leadingIcon,
                            contentDescription = null,
                            tint = titleColor,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = titleFontSizeSp.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold
                        ),
                        color = titleColor,
                        maxLines = if (isLargeFont) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = isLargeFont,
                        textAlign = TextAlign.Center
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp
                    ),
                    color = subColor,
                    maxLines = if (isLargeFont) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = isLargeFont,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = titleColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = titleFontSizeSp.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold
                    ),
                    color = titleColor,
                    maxLines = if (isLargeFont) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = isLargeFont,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
