package com.omniformat.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.omniformat.app.data.engine.ImageTargetSizeEngine
import com.omniformat.app.domain.model.VideoCropAspect
import com.omniformat.app.domain.model.VideoRotationOption
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlin.math.roundToInt

/**
 * Dual-mode Image Quality / Target Size (KB) control block for lossy image exports (JPG/WebP/HEIC).
 * Uses equal-width OmniSelectableTile presets (zero variable-width capsules) and concentric corners.
 */
@Composable
fun ImageQualityOrTargetKbSection(
    qualityPercent: Int,
    targetSizeKb: Int,
    supportsTargetKb: Boolean,
    onChangeQualityPercent: (Int) -> Unit,
    onChangeTargetSizeKb: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalOmniStrings.current
    val omniColors = LocalOmniColors.current
    val useTargetKb = supportsTargetKb && targetSizeKb > 0
    val fieldShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 18f))
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (supportsTargetKb) {
            LiquidGlassCapsuleSelector(
                options = listOf(false, true),
                selected = useTargetKb,
                labelProvider = { byKb ->
                    if (byKb) strings.v110.imgCompressModeTargetKb
                    else strings.v110.imgCompressModeQuality
                },
                onSelect = { byKb ->
                    if (byKb) {
                        if (targetSizeKb <= 0) onChangeTargetSizeKb(200)
                    } else {
                        if (targetSizeKb > 0) onChangeTargetSizeKb(0)
                    }
                }
            )
        }

        if (!useTargetKb) {
            var qualityDraft by remember(qualityPercent) {
                mutableFloatStateOf(qualityPercent.toFloat())
            }
            val qualitySnaps = remember { listOf(75f, 85f) }
            val displayQualityPct = qualityDraft.roundToInt().coerceIn(10, 100)
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = strings.imgOptQualityTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    SliderValueReadout(
                        text = "$displayQualityPct%",
                        isModified = displayQualityPct < 100,
                        isSnapped = isValueAtDetent(displayQualityPct.toFloat(), qualitySnaps, epsilon = 0.2f),
                        onResetToDefault = {
                            qualityDraft = 100f
                            onChangeQualityPercent(100)
                        }
                    )
                }
                OmniSlider(
                    value = qualityDraft,
                    onValueChange = { raw -> qualityDraft = raw.coerceIn(10f, 100f) },
                    onValueChangeFinished = {
                        val pct = qualityDraft.roundToInt().coerceIn(10, 100)
                        if (pct != qualityPercent) {
                            onChangeQualityPercent(pct)
                        }
                    },
                    valueRange = 10f..100f,
                    snapPoints = qualitySnaps,
                    strongSnapPoints = remember { listOf(85f) },
                    snapRadius = 2.0f
                )
            }
        } else {
            val presets = remember {
                listOf(100 to "100 KB", 200 to "200 KB", 500 to "500 KB", 1024 to "1 MB")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.forEach { (kb, label) ->
                    OmniSelectableTile(
                        title = label,
                        selected = targetSizeKb == kb,
                        onClick = { onChangeTargetSizeKb(kb) },
                        compact = true,
                        minHeight = 48.dp,
                        titleFontSizeSp = 12f,
                        horizontalPaddingOverride = 4.dp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            var customDraft by remember { mutableStateOf(targetSizeKb.toString()) }
            LaunchedEffect(targetSizeKb) {
                val parsed = customDraft.toIntOrNull()
                if (parsed != targetSizeKb && targetSizeKb > 0) {
                    customDraft = targetSizeKb.toString()
                }
            }
            val parsedCustom = customDraft.toIntOrNull()
            val isOutOfRange = customDraft.isEmpty() ||
                parsedCustom == null ||
                parsedCustom < ImageTargetSizeEngine.MIN_TARGET_KB ||
                parsedCustom > ImageTargetSizeEngine.MAX_TARGET_KB
            val focusManager = LocalFocusManager.current
            OutlinedTextField(
                value = customDraft,
                onValueChange = { raw ->
                    val digits = raw.filter { it.isDigit() }.take(5)
                    customDraft = digits
                    val kb = digits.toIntOrNull()
                    if (kb != null && kb >= ImageTargetSizeEngine.MIN_TARGET_KB) {
                        onChangeTargetSizeKb(kb.coerceAtMost(ImageTargetSizeEngine.MAX_TARGET_KB))
                    }
                },
                singleLine = true,
                isError = isOutOfRange,
                label = { Text(strings.v110.imgTargetKbCustomLabel) },
                placeholder = { Text("200") },
                suffix = { Text("KB") },
                supportingText = if (isOutOfRange) {
                    { Text("${ImageTargetSizeEngine.MIN_TARGET_KB} – ${ImageTargetSizeEngine.MAX_TARGET_KB} KB") }
                } else null,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                shape = fieldShape,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = strings.v110.imgTargetKbHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Clean switch card for smart A4 pagination of tall screenshots when exporting images to PDF.
 */
@Composable
fun LongImagePdfSplitSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalOmniStrings.current
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val shape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 16f))
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.56f else 0.60f))
            .border(0.65.dp, omniColors.hairlineDivider, shape)
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = strings.v110.longImagePdfSplitTitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = strings.v110.longImagePdfSplitDesc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LiquidGlassSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

/**
 * Equal-width tile matrix for Video Rotation Correction & Centered Even-Aligned Aspect Ratio Crop.
 * Strictly follows non-capsule equal-width tile grid & Duotone zero-3rd-hue rules.
 */
@Composable
fun VideoTransformOptionsPanel(
    rotation: VideoRotationOption,
    cropAspect: VideoCropAspect,
    onSelectRotation: (VideoRotationOption) -> Unit,
    onSelectCropAspect: (VideoCropAspect) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalOmniStrings.current
    val omniColors = LocalOmniColors.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
        Text(
            text = strings.v110.videoTransformSection,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // 4-column equal-width rotation row
        Text(
            text = strings.v110.videoRotateLabel,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val rotEntries = remember {
            listOf(
                VideoRotationOption.NONE,
                VideoRotationOption.ROTATE_90_CW,
                VideoRotationOption.ROTATE_90_CCW,
                VideoRotationOption.ROTATE_180
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            rotEntries.forEach { opt ->
                val label = when (opt) {
                    VideoRotationOption.NONE -> strings.v110.videoRotateOriginal
                    VideoRotationOption.ROTATE_90_CW -> strings.v110.videoRotateCw90
                    VideoRotationOption.ROTATE_90_CCW -> strings.v110.videoRotateCcw90
                    VideoRotationOption.ROTATE_180 -> strings.v110.videoRotate180
                }
                OmniSelectableTile(
                    title = label,
                    selected = rotation == opt,
                    onClick = { onSelectRotation(opt) },
                    compact = true,
                    minHeight = 48.dp,
                    titleFontSizeSp = if (label.length >= 6) 11f else 12f,
                    horizontalPaddingOverride = 4.dp,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 5-column equal-width aspect crop row
        Text(
            text = strings.v110.videoCropLabel,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val cropEntries = remember {
            listOf(
                VideoCropAspect.NONE,
                VideoCropAspect.RATIO_16_9,
                VideoCropAspect.RATIO_9_16,
                VideoCropAspect.RATIO_4_3,
                VideoCropAspect.SQUARE
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            cropEntries.forEach { aspect ->
                val label = when (aspect) {
                    VideoCropAspect.NONE -> strings.v110.videoCropOriginal
                    VideoCropAspect.RATIO_16_9 -> "16:9"
                    VideoCropAspect.RATIO_9_16 -> "9:16"
                    VideoCropAspect.RATIO_4_3 -> "4:3"
                    VideoCropAspect.SQUARE -> "1:1"
                }
                OmniSelectableTile(
                    title = label,
                    selected = cropAspect == aspect,
                    onClick = { onSelectCropAspect(aspect) },
                    compact = true,
                    minHeight = 48.dp,
                    titleFontSizeSp = if (label.length >= 4) 11.5f else 12.5f,
                    horizontalPaddingOverride = 4.dp,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
