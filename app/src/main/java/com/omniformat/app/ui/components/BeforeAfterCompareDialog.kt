package com.omniformat.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Formats signed size delta between source and output bytes:
 * returns `Pair("-74%", true)` when smaller, `Pair("+12%", false)` when larger, or `null` when
 * sizes are unavailable or practically identical (<1%).
 */
fun formatSizeDeltaBadge(sourceBytes: Long, outputBytes: Long): Pair<String, Boolean>? {
    if (sourceBytes <= 0L || outputBytes <= 0L) return null
    val pct = (((outputBytes - sourceBytes).toDouble() / sourceBytes.toDouble()) * 100.0).roundToInt()
    if (pct == 0) return null
    return when {
        pct < 0 -> "${pct.coerceAtLeast(-99)}%" to true
        pct > 999 -> ">+999%" to false
        else -> "+$pct%" to false
    }
}

/**
 * Interactive Before/After split-slider comparator dialog for completed image conversions.
 * Drags smoothly at 120Hz via [clipRect] in the draw phase without layout thrashing.
 */
@Composable
fun BeforeAfterCompareDialog(
    task: ConversionTask,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val density = LocalDensity.current
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp.coerceAtLeast(18f))
    }
    val innerShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.65f, minDp = 10f, maxDp = 18f))
    }

    val bitmaps by produceState<Pair<ImageBitmap?, ImageBitmap?>?>(
        initialValue = null,
        key1 = task.beforePreviewPath,
        key2 = task.outputUriString
    ) {
        value = withContext(Dispatchers.IO) {
            val before = task.beforePreviewPath?.let { loadSampledFileBitmap(File(it), maxSidePx = 1280) }
            val after = task.outputUriString?.let { loadSampledUriBitmap(context, Uri.parse(it), maxSidePx = 1280) }
            before to after
        }
    }

    var splitFraction by remember { mutableFloatStateOf(0.5f) }
    var boxWidthPx by remember { mutableFloatStateOf(1f) }
    val sizeDelta = remember(task.sourceSizeBytes, task.outputSizeBytes) {
        formatSizeDeltaBadge(task.sourceSizeBytes, task.outputSizeBytes)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = cardShape,
            color = omniColors.sheetCardBackground,
            tonalElevation = 0.dp,
            shadowElevation = 12.dp,
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .border(0.8.dp, omniColors.sheetBorderTop, cardShape)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.track2.compareDialogTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val summary = if (!task.outputSizeText.isNullOrBlank()) {
                                "${task.sourceFormat.label} ${task.fileSizeText} → ${task.targetFormat.label} ${task.outputSizeText}"
                            } else {
                                "${task.sourceFormat.label} → ${task.targetFormat.label}"
                            }
                            Text(
                                text = summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (sizeDelta != null) {
                                val (deltaText, isSmaller) = sizeDelta
                                val deltaColor = when {
                                    !isSmaller -> MaterialTheme.colorScheme.onSurfaceVariant
                                    omniColors.isDuotoneTheme -> MaterialTheme.colorScheme.onPrimaryContainer
                                    else -> omniColors.success
                                }
                                Text(
                                    text = deltaText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = deltaColor,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = strings.customColorCancel
                        )
                    }
                }

                // Interactive split-view canvas
                val aspectRatio = remember(bitmaps) {
                    val sample = bitmaps?.second ?: bitmaps?.first
                    if (sample != null && sample.width > 0 && sample.height > 0) {
                        (sample.width.toFloat() / sample.height.toFloat()).coerceIn(0.72f, 1.65f)
                    } else {
                        1.15f
                    }
                }
                val canvasBg = if (omniColors.isDuotoneTheme) {
                    omniColors.secondaryCardBackground
                } else if (omniColors.isDark) {
                    Color(0xFF0E121B)
                } else {
                    Color(0xFFE9EEF6)
                }
                BoxWithConstraints(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val canvasHeight = (maxWidth / aspectRatio).coerceAtMost(400.dp)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(canvasHeight)
                            .clip(innerShape)
                            .background(canvasBg)
                            .border(0.67.dp, omniColors.hairlineDivider, innerShape)
                            .systemGestureExclusion()
                            .onSizeChanged { sz -> boxWidthPx = sz.width.toFloat().coerceAtLeast(1f) }
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    splitFraction = (offset.x / boxWidthPx).coerceIn(0f, 1f)
                                }
                            }
                            .pointerInput(Unit) {
                                detectHorizontalDragGestures { change, _ ->
                                    change.consume()
                                    splitFraction = (change.position.x / boxWidthPx).coerceIn(0f, 1f)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                    val loaded = bitmaps
                    if (loaded == null) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(30.dp))
                    } else if (loaded.first == null || loaded.second == null) {
                        Text(
                            text = strings.track2.compareUnavailable,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        val beforeBmp = loaded.first!!
                        val afterBmp = loaded.second!!

                        // After image clipped strictly to right side [splitFraction..1] (prevents bleed on crop/rotate/alpha)
                        Image(
                            bitmap = afterBmp,
                            contentDescription = strings.track2.compareAfterBadge,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .drawWithContent {
                                    val splitX = size.width * splitFraction
                                    if (splitX < size.width) {
                                        clipRect(
                                            left = splitX,
                                            top = 0f,
                                            right = size.width,
                                            bottom = size.height
                                        ) {
                                            this@drawWithContent.drawContent()
                                        }
                                    }
                                }
                        )
                        // Before image clipped strictly to left side [0..splitFraction]
                        Image(
                            bitmap = beforeBmp,
                            contentDescription = strings.track2.compareBeforeBadge,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .drawWithContent {
                                    val splitX = size.width * splitFraction
                                    if (splitX > 0f) {
                                        clipRect(
                                            left = 0f,
                                            top = 0f,
                                            right = splitX,
                                            bottom = size.height
                                        ) {
                                            this@drawWithContent.drawContent()
                                        }
                                    }
                                }
                        )

                        // Vertical crystal hairline divider + circular grip (physical LTR coordinates via absoluteOffset)
                        val lineOffsetPx = (boxWidthPx * splitFraction).roundToInt()
                        val halfLinePx = with(density) { 1.dp.roundToPx() }
                        val halfHandlePx = with(density) { 17.dp.roundToPx() }
                        val clampedHandleX = (lineOffsetPx - halfHandlePx)
                            .coerceIn(0, (boxWidthPx.roundToInt() - halfHandlePx * 2).coerceAtLeast(0))
                        if (splitFraction > 0.005f && splitFraction < 0.995f) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .absoluteOffset { IntOffset(lineOffsetPx - halfLinePx, 0) }
                                    .width(2.dp)
                                    .fillMaxHeight()
                                    .background(Color.White.copy(alpha = 0.92f))
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .absoluteOffset { IntOffset(clampedHandleX, 0) }
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(0xD9111827))
                                .border(1.2.dp, Color.White.copy(alpha = 0.92f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        // Before / After corner labels (hidden when side is completely collapsed)
                        if (splitFraction > 0.08f) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(10.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x990B0E14))
                                    .padding(horizontal = 9.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = strings.track2.compareBeforeBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        if (splitFraction < 0.92f) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x990B0E14))
                                    .padding(horizontal = 9.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = strings.track2.compareAfterBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    }
                }

                // Quick position snap buttons (equal-width Squircle tiles)
                val snapTileShape = remember(omniColors.cardCornerRadiusDp) {
                    squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f))
                }
                val activeAccent = if (omniColors.isDuotoneTheme) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.primary
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        0.0f to strings.track2.compareAfterBadge,
                        0.5f to "50 / 50",
                        1.0f to strings.track2.compareBeforeBadge
                    ).forEach { (pos, label) ->
                        val active = abs(splitFraction - pos) < 0.08f
                        val interaction = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .liquidPressScale(interaction, 0.94f, 0.94f)
                                .clip(snapTileShape)
                                .background(
                                    if (active) MaterialTheme.colorScheme.primaryContainer
                                    else omniColors.secondaryCardBackground.copy(alpha = 0.72f)
                                )
                                .border(
                                    width = if (active) 1.dp else 0.65.dp,
                                    color = if (active) activeAccent else omniColors.hairlineDivider,
                                    shape = snapTileShape
                                )
                                .clickable(interactionSource = interaction, indication = null) {
                                    splitFraction = pos
                                }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) activeAccent else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun loadSampledFileBitmap(file: File, maxSidePx: Int): ImageBitmap? {
    if (!file.exists()) return null
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = max(info.size.width, info.size.height)
                if (longest > maxSidePx && longest > 0) {
                    val ratio = maxSidePx.toFloat() / longest.toFloat()
                    decoder.setTargetSize(
                        (info.size.width * ratio).roundToInt().coerceAtLeast(1),
                        (info.size.height * ratio).roundToInt().coerceAtLeast(1)
                    )
                }
            }.asImageBitmap()
        } else {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            var sample = 1
            while (max(opts.outWidth, opts.outHeight) / sample > maxSidePx) sample *= 2
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )?.asImageBitmap()
        }
    }.getOrNull()
}

private fun loadSampledUriBitmap(context: Context, uri: Uri, maxSidePx: Int): ImageBitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > maxSidePx && longest > 0) {
                val ratio = maxSidePx.toFloat() / longest.toFloat()
                decoder.setTargetSize(
                    (info.size.width * ratio).roundToInt().coerceAtLeast(1),
                    (info.size.height * ratio).roundToInt().coerceAtLeast(1)
                )
            }
        }.asImageBitmap()
    } else {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream)?.asImageBitmap()
        }
    }
}.getOrNull()
