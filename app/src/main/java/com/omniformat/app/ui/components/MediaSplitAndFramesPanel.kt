package com.omniformat.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

private val EQUAL_SPLIT_PRESETS = listOf(2, 3, 4)
private val FRAME_INTERVAL_PRESETS = listOf(
    0.5f to "0.5s",
    1.0f to "1s",
    2.0f to "2s",
    5.0f to "5s",
    10.0f to "10s"
)

/**
 * Formats milliseconds into `MM:SS.SSS` (or `H:MM:SS.SSS` when >= 1 hour) for precision scrubbing.
 */
internal fun formatTimestampWithMs(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val millis = (safe % 1000L).toInt()
    val totalSec = safe / 1000L
    val sec = (totalSec % 60L).toInt()
    val min = ((totalSec / 60L) % 60L).toInt()
    val hrs = (totalSec / 3600L).toInt()
    return if (hrs > 0) {
        String.format(Locale.US, "%d:%02d:%02d.%03d", hrs, min, sec, millis)
    } else {
        String.format(Locale.US, "%02d:%02d.%03d", min, sec, millis)
    }
}

/**
 * Single-trim vs multi-segment split section for media trimming workspace.
 * Provides quick 2 / 3 / 4 equal-part actions, add-current-range button, and segment queue list.
 */
@Composable
fun MediaSplitSegmentsSection(
    multiSplitMode: Boolean,
    durationMs: Long,
    currentStartMs: Long,
    currentEndMs: Long,
    segments: List<Pair<Long, Long>>,
    onToggleMultiMode: (Boolean) -> Unit,
    onApplyEqualSplit: (Int) -> Unit,
    onAddCurrentSegment: (Long, Long) -> Unit,
    onRemoveSegment: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val itemShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(
                cardCornerRadiusDp = omniColors.cardCornerRadiusDp,
                ratio = 0.58f,
                minDp = 10f,
                maxDp = 18f
            )
        )
    }

    val safeStart = currentStartMs.coerceAtLeast(0L)
    val safeEnd = when {
        currentEndMs > safeStart -> if (durationMs > 0L) currentEndMs.coerceAtMost(durationMs) else currentEndMs
        durationMs > safeStart -> durationMs
        else -> safeStart
    }
    val canAddCurrentRange = (safeEnd - safeStart) >= 100L
    val canEqualSplit = durationMs >= 200L

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        LiquidGlassCapsuleSelector(
            options = listOf(false, true),
            selected = multiSplitMode,
            labelProvider = { isMulti ->
                if (isMulti) strings.v140.mediaSplitModeMulti else strings.v140.mediaSplitModeSingle
            },
            onSelect = onToggleMultiMode
        )

        if (multiSplitMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (canEqualSplit) 1f else 0.45f),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EQUAL_SPLIT_PRESETS.forEach { parts ->
                    val presetSegments = remember(durationMs, parts) {
                        if (durationMs >= parts * 100L) {
                            VideoToolbox.buildEqualSplitSegments(durationMs, parts)
                        } else {
                            emptyList()
                        }
                    }
                    val isPresetSelected = presetSegments.isNotEmpty() && segments == presetSegments
                    OmniSelectableTile(
                        title = strings.v140.mediaSplitEqualAction(parts),
                        selected = isPresetSelected,
                        onClick = {
                            if (durationMs >= parts * 100L) {
                                onApplyEqualSplit(parts)
                            }
                        },
                        compact = true,
                        minHeight = 48.dp,
                        titleFontSizeSp = 12f,
                        horizontalPaddingOverride = 4.dp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .omniMinTouchTarget()
                    .clip(itemShape)
                    .background(
                        if (canAddCurrentRange) omniColors.accentContainer
                        else omniColors.secondaryCardBackground
                    )
                    .border(
                        width = 0.65.dp,
                        color = if (canAddCurrentRange) omniColors.hairlineDivider else omniColors.subtleBorder,
                        shape = itemShape
                    )
                    .clickable(enabled = canAddCurrentRange, role = Role.Button) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onAddCurrentSegment(safeStart, safeEnd)
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            ) {
                Icon(
                    imageVector = OmniBrandIcons.ActionPlus,
                    contentDescription = null,
                    tint = if (canAddCurrentRange) omniColors.accentInk else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = strings.v140.mediaSplitAddSegment,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canAddCurrentRange) omniColors.accentInk else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (segments.isNotEmpty()) {
                Text(
                    text = strings.v140.mediaSplitSegmentsCount(segments.size),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = omniColors.accentInk,
                    modifier = Modifier.omniHeading()
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    segments.forEachIndexed { index, (segStart, segEnd) ->
                        val segDuration = (segEnd - segStart).coerceAtLeast(0L)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(itemShape)
                                .background(omniColors.secondaryCardBackground)
                                .border(0.65.dp, omniColors.hairlineDivider, itemShape)
                                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(omniColors.accentContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = omniColors.accentInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${VideoToolbox.formatDurationMs(segStart)} – ${VideoToolbox.formatDurationMs(segEnd)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = VideoToolbox.formatDurationMs(segDuration),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .omniMinTouchTarget()
                                    .clip(squircleShape(12f))
                                    .clickable(role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onRemoveSegment(index)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = OmniUiIcons.DeleteOutline,
                                    contentDescription = strings.taskDeleteDesc,
                                    tint = omniColors.dangerInk,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Video frame extraction options panel supporting:
 * - Interval batch mode (0.5s / 1s / 2s / 5s / 10s intervals, JPG / PNG output)
 * - Precision single-frame mode (millisecond OmniSlider scrubber, live preview bitmap, JPG / PNG output)
 */
@Composable
fun VideoFramesOptionsPanel(
    sourceVideoPath: String?,
    durationMs: Long,
    singleFrameMode: Boolean,
    timestampMs: Long,
    intervalSec: Float,
    outputPng: Boolean,
    stagedFileCount: Int = 1,
    onToggleSingleMode: (Boolean) -> Unit,
    onChangeTimestampMs: (Long) -> Unit,
    onChangeIntervalSec: (Float) -> Unit,
    onSelectOutputPng: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val previewShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(
                cardCornerRadiusDp = omniColors.cardCornerRadiusDp,
                ratio = 0.68f,
                minDp = 12f,
                maxDp = 22f
            )
        )
    }
    val tipShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(
                cardCornerRadiusDp = omniColors.cardCornerRadiusDp,
                ratio = 0.56f,
                minDp = 8f,
                maxDp = 16f
            )
        )
    }

    val safeDurationMs = if (durationMs > 0L) durationMs.coerceAtLeast(100L) else 60_000L
    var draftTimestampMs by remember(safeDurationMs) {
        mutableLongStateOf(timestampMs.coerceIn(0L, safeDurationMs))
    }
    LaunchedEffect(timestampMs, safeDurationMs) {
        val clamped = timestampMs.coerceIn(0L, safeDurationMs)
        if (clamped != draftTimestampMs) {
            draftTimestampMs = clamped
        }
    }

    var previewBitmap by remember(sourceVideoPath) { mutableStateOf<ImageBitmap?>(null) }
    var lastDecodedTimestampMs by remember(sourceVideoPath) { mutableLongStateOf(-1L) }

    LaunchedEffect(sourceVideoPath, singleFrameMode, draftTimestampMs) {
        if (!singleFrameMode || sourceVideoPath.isNullOrBlank()) return@LaunchedEffect
        val file = File(sourceVideoPath)
        if (!file.exists()) {
            previewBitmap = null
            return@LaunchedEffect
        }
        val isInitialLoad = lastDecodedTimestampMs < 0L
        if (!isInitialLoad) {
            delay(90L)
        }
        val bmp = VideoToolbox.decodeFramePreviewBitmap(file, draftTimestampMs, maxSidePx = 480)
        if (bmp != null) {
            previewBitmap = bmp.asImageBitmap()
            lastDecodedTimestampMs = draftTimestampMs
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        LiquidGlassCapsuleSelector(
            options = listOf(false, true),
            selected = singleFrameMode,
            labelProvider = { isSingle ->
                if (isSingle) strings.v140.videoFramesModeSingle else strings.v140.videoFramesModeBatch
            },
            onSelect = onToggleSingleMode
        )

        if (singleFrameMode) {
            if (stagedFileCount > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(tipShape)
                        .background(omniColors.accentContainer)
                        .border(0.65.dp, omniColors.hairlineDivider, tipShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = OmniUiIcons.Info,
                        contentDescription = null,
                        tint = omniColors.accentInk,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = strings.v140.videoFramesNeedSingleTip,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(previewShape)
                    .background(omniColors.insetBackground)
                    .border(0.65.dp, omniColors.hairlineDivider, previewShape),
                contentAlignment = Alignment.Center
            ) {
                val frame = previewBitmap
                if (frame != null) {
                    Image(
                        bitmap = frame,
                        contentDescription = strings.v140.videoFramesTimestampLabel,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = OmniBrandIcons.WfVideoFrames,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.size(36.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(omniColors.cardBackground.copy(alpha = 0.88f))
                        .border(0.5.dp, omniColors.hairlineDivider, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = formatTimestampWithMs(draftTimestampMs),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = strings.v140.videoFramesTimestampLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.omniHeading()
                    )
                    SliderValueReadout(
                        text = formatTimestampWithMs(draftTimestampMs),
                        isModified = draftTimestampMs > 0L,
                        onResetToDefault = {
                            draftTimestampMs = 0L
                            onChangeTimestampMs(0L)
                        }
                    )
                }
                OmniSlider(
                    value = draftTimestampMs.toFloat(),
                    onValueChange = { raw ->
                        val nextMs = raw.roundToLong().coerceIn(0L, safeDurationMs)
                        if (nextMs != draftTimestampMs) {
                            draftTimestampMs = nextMs
                            onChangeTimestampMs(nextMs)
                        }
                    },
                    onValueChangeFinished = {
                        onChangeTimestampMs(draftTimestampMs)
                    },
                    valueRange = 0f..safeDurationMs.toFloat(),
                    steps = 0,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else {
            val activeInterval = if (intervalSec > 0f) intervalSec else 1.0f
            val estimatedCount = if (durationMs > 0L) {
                val stepMs = max(100L, (activeInterval * 1000f).roundToLong())
                (((durationMs - 1L).coerceAtLeast(0L) / stepMs) + 1L)
                    .toInt()
                    .coerceIn(1, VideoToolbox.MAX_BATCH_FRAMES)
            } else {
                null
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = strings.v140.videoFramesIntervalLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.omniHeading()
                )
                if (estimatedCount != null) {
                    Text(
                        text = "~$estimatedCount / ${VideoToolbox.MAX_BATCH_FRAMES}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = omniColors.accentInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FRAME_INTERVAL_PRESETS.forEach { (sec, label) ->
                    OmniSelectableTile(
                        title = label,
                        selected = abs(activeInterval - sec) < 0.05f,
                        onClick = { onChangeIntervalSec(sec) },
                        compact = true,
                        minHeight = 48.dp,
                        titleFontSizeSp = 12f,
                        horizontalPaddingOverride = 2.dp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Text(
            text = strings.v140.videoFramesFormatLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.omniHeading()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OmniSelectableTile(
                title = "JPG",
                selected = !outputPng,
                onClick = { onSelectOutputPng(false) },
                compact = true,
                minHeight = 48.dp,
                titleFontSizeSp = 13f,
                modifier = Modifier.weight(1f)
            )
            OmniSelectableTile(
                title = "PNG",
                selected = outputPng,
                onClick = { onSelectOutputPng(true) },
                compact = true,
                minHeight = 48.dp,
                titleFontSizeSp = 13f,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
