package com.omniformat.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.domainAccentFor

@Composable
fun HeroImportCard(
    onImportClick: () -> Unit,
    onCategoryClick: (Array<String>) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val isLargeFont = LocalDensity.current.fontScale >= 1.3f
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape((omniColors.cardCornerRadiusDp + 2f).coerceAtMost(30f))
    }

    OmniCard(
        modifier = modifier.fillMaxWidth(),
        shape = cardShape
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = strings.heroPrompt,
                style = MaterialTheme.typography.titleLarge.copy(
                    letterSpacing = (-0.25).sp,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (isLargeFont) 3 else 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(16.dp))

            OmniPrimaryButton(
                onClick = onImportClick,
                height = if (isLargeFont) 58.dp else 50.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = OmniBrandIcons.ActionPlus,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = strings.importButton,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (isLargeFont) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                HeroCategoryTile(
                    icon = OmniBrandIcons.AudioWave,
                    category = MediaCategory.AUDIO,
                    label = strings.categoryAudio,
                    modifier = Modifier.weight(1f),
                    onClick = { onCategoryClick(arrayOf("audio/*")) }
                )
                HeroCategoryTile(
                    icon = OmniBrandIcons.VideoFilm,
                    category = MediaCategory.VIDEO,
                    label = strings.categoryVideo,
                    modifier = Modifier.weight(1f),
                    onClick = { onCategoryClick(arrayOf("video/*")) }
                )
                HeroCategoryTile(
                    icon = OmniBrandIcons.ImageFocus,
                    category = MediaCategory.IMAGE,
                    label = strings.categoryImage,
                    modifier = Modifier.weight(1f),
                    onClick = { onCategoryClick(arrayOf("image/*")) }
                )
                HeroCategoryTile(
                    icon = OmniBrandIcons.DocumentSheet,
                    category = MediaCategory.DOCUMENT,
                    label = strings.categoryDocument,
                    modifier = Modifier.weight(1f),
                    onClick = { onCategoryClick(arrayOf("*/*")) }
                )
            }
        }
    }
}

/**
 * 4C Miniature Theme-Coordinated Quick-Import Stamp Tile:
 * Eliminates nested gray-box-in-box bulkiness by drawing a single-layer editorial stamp/postcard
 * surface synced with [TileStyle] and placing a crisp domain icon directly on paper (Duotone-pure).
 */
@Composable
private fun HeroCategoryTile(
    icon: ImageVector,
    category: MediaCategory,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val isLargeFont = LocalDensity.current.fontScale >= 1.3f
    val tileInteraction = remember { MutableInteractionSource() }
    val tileStyle = omniColors.tileStyle
    val cornerDp = resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 10f, maxDp = 15f)
    val paperColor = when {
        omniColors.isDuotoneTheme -> omniColors.secondaryCardBackground
        omniColors.isDark -> Color(0xFF232732)
        else -> Color(0xFFFCFBF8)
    }
    val paperStrokeColor = when {
        omniColors.isDuotoneTheme -> omniColors.hairlineDivider
        omniColors.isDark -> Color.White.copy(alpha = 0.14f)
        else -> Color(0x20151C26)
    }
    val slotDashColor = when {
        omniColors.isDuotoneTheme -> omniColors.hairlineDivider.copy(alpha = 0.90f)
        omniColors.isDark -> Color(0x4CA8C4E8)
        else -> Color(0x3D244C78)
    }
    val iconTint = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        domainAccentFor(category, omniColors.isDark).content
    }
    val accentRuleColor = iconTint.copy(alpha = if (omniColors.isDark) 0.56f else 0.45f)

    Column(
        modifier = modifier
            .liquidPressScale(tileInteraction, pressedScaleX = 0.94f, pressedScaleY = 0.94f)
            .drawWithCache {
                val toothR = 2.0.dp.toPx()
                val pitch = 8.4.dp.toPx()
                val rClassic = cornerDp.dp.toPx()
                val classicCorner = CornerRadius(rClassic, rClassic)
                val paperStroke = Stroke(width = 0.8.dp.toPx())
                val fineInnerStroke = Stroke(width = 0.6.dp.toPx())
                val dashStroke = Stroke(
                    width = 1.0.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.6.dp.toPx(), 2.8.dp.toPx()))
                )
                val cropStroke = Stroke(width = 0.9.dp.toPx(), cap = StrokeCap.Round)
                val fourSidePath = if (tileStyle == TileStyle.STAMP_IVORY) {
                    buildFourSideStampPath(size.width, size.height, toothR, pitch, 2.2.dp.toPx())
                } else null
                val rightPerfPath = if (tileStyle == TileStyle.POSTCARD) {
                    buildRightPerfPostcardPath(size.width, size.height, toothR, pitch, rClassic.coerceAtMost(13.dp.toPx()))
                } else null
                val innerPad = 4.2.dp.toPx()

                onDrawBehind {
                    when (tileStyle) {
                        TileStyle.POSTCARD -> {
                            val path = rightPerfPath!!
                            drawPath(path = path, color = paperColor)
                            drawPath(path = path, color = paperStrokeColor, style = paperStroke)
                            val y = size.height - 5.5.dp.toPx()
                            val startX = 9.dp.toPx()
                            val endX = (size.width * 0.52f).coerceAtLeast(startX + 12.dp.toPx())
                            drawLine(
                                color = accentRuleColor,
                                start = Offset(startX, y),
                                end = Offset(endX, y),
                                strokeWidth = 1.4.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }

                        TileStyle.STAMP_SLOT -> {
                            val inset = 1.dp.toPx()
                            val slotCorner = CornerRadius(10.dp.toPx(), 10.dp.toPx())
                            drawRoundRect(
                                color = paperColor,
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
                            val m = 5.8.dp.toPx()
                            val tLen = 3.6.dp.toPx()
                            val cropPath = Path().apply {
                                moveTo(m, m + tLen); lineTo(m, m); lineTo(m + tLen, m)
                                moveTo(size.width - m - tLen, size.height - m)
                                lineTo(size.width - m, size.height - m)
                                lineTo(size.width - m, size.height - m - tLen)
                            }
                            drawPath(cropPath, color = accentRuleColor, style = cropStroke)
                        }

                        TileStyle.STAMP_IVORY -> {
                            val path = fourSidePath!!
                            drawPath(path = path, color = paperColor)
                            drawPath(path = path, color = paperStrokeColor, style = paperStroke)
                            drawRoundRect(
                                color = paperStrokeColor.copy(alpha = paperStrokeColor.alpha * 0.78f),
                                topLeft = Offset(innerPad, innerPad),
                                size = Size((size.width - innerPad * 2f).coerceAtLeast(8f), (size.height - innerPad * 2f).coerceAtLeast(8f)),
                                cornerRadius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx()),
                                style = fineInnerStroke
                            )
                        }

                        TileStyle.CLASSIC -> {
                            drawRoundRect(color = paperColor, cornerRadius = classicCorner)
                            drawRoundRect(color = paperStrokeColor, cornerRadius = classicCorner, style = paperStroke)
                            val y = size.height - 5.5.dp.toPx()
                            val halfW = size.width * 0.22f
                            drawLine(
                                color = accentRuleColor,
                                start = Offset(size.width * 0.5f - halfW, y),
                                end = Offset(size.width * 0.5f + halfW, y),
                                strokeWidth = 1.6.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                    }
                }
            }
            .clickable(
                interactionSource = tileInteraction,
                indication = null,
                role = Role.Button
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(top = 12.dp, bottom = 13.dp, start = 5.dp, end = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = if (isLargeFont) 2 else 1,
            softWrap = isLargeFont,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
