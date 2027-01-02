package com.omniformat.app.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Immutable
private data class CornerRadiusStopItem(
    val dp: Float,
    val label: String,
    val arcFraction: Float
)

private enum class SettingsColorThemeTab {
    SINGLE,
    DUOTONE
}

/**
 * Appearance customization card content (Group 2):
 * Liquid Glass intensity, Single/Duotone theme picker, corner-radius slider, tile style, and slider style.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SettingsAppearanceCardContent(
    dynamicColorEnabled: Boolean,
    onToggleDynamicColor: (Boolean) -> Unit,
    accentPreset: AccentPreset,
    onSelectAccentPreset: (AccentPreset) -> Unit,
    colorStyle: ColorStyle,
    onSelectColorStyle: (ColorStyle) -> Unit,
    customAccentEnabled: Boolean,
    customAccentArgb: Long,
    hasSavedCustomAccent: Boolean,
    onSelectCustomAccentColor: (Long) -> Unit,
    duotonePreset: DuotonePreset?,
    duotoneSwapped: Boolean,
    duotoneSwappedPresets: Set<DuotonePreset>,
    onSelectDuotonePreset: (DuotonePreset) -> Unit,
    onToggleDuotoneSwap: () -> Unit,
    onSwitchToSingleColorTheme: () -> Unit,
    onSwitchToDuotoneTheme: () -> Unit,
    liquidGlassLevel: LiquidGlassLevel,
    onSelectLiquidGlassLevel: (LiquidGlassLevel) -> Unit,
    cornerRadiusDp: Float,
    onChangeCornerRadius: (Float) -> Unit,
    tileStyle: TileStyle,
    onSelectTileStyle: (TileStyle) -> Unit,
    sliderStyle: SliderStyle,
    onSelectSliderStyle: (SliderStyle) -> Unit
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val accentInk = omniColors.accentInk
    val reducedMotion = rememberReducedMotion()
    var showCustomColorDialog by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        // 2.1 Liquid Glass 3-tier selector
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Text(
                text = strings.settingsLiquidGlassTitle,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.omniHeading()
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = strings.liquidGlassDesc(liquidGlassLevel),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            LiquidGlassCapsuleSelector(
                options = LiquidGlassLevel.entries,
                selected = liquidGlassLevel,
                labelProvider = { strings.liquidGlassLabel(it) },
                onSelect = onSelectLiquidGlassLevel
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            thickness = 0.5.dp,
            color = omniColors.subtleBorder
        )

        // 2.2 3A Unified Color Theme (Single Color | Duotone mutually exclusive 2-tab selector)
        val activeColorTab = if (duotonePreset != null) {
            SettingsColorThemeTab.DUOTONE
        } else {
            SettingsColorThemeTab.SINGLE
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(
                    animationSpec = if (reducedMotion) snap() else spring(stiffness = Spring.StiffnessMediumLow)
                )
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Text(
                text = strings.mediaExtras.settingsColorThemeTitle,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.omniHeading()
            )
            Spacer(modifier = Modifier.height(10.dp))
            LiquidGlassCapsuleSelector(
                options = SettingsColorThemeTab.entries,
                selected = activeColorTab,
                labelProvider = { tab ->
                    when (tab) {
                        SettingsColorThemeTab.SINGLE -> strings.mediaExtras.settingsThemeTabSingle
                        SettingsColorThemeTab.DUOTONE -> strings.mediaExtras.settingsThemeTabDuotone
                    }
                },
                onSelect = { tab ->
                    when (tab) {
                        SettingsColorThemeTab.SINGLE -> onSwitchToSingleColorTheme()
                        SettingsColorThemeTab.DUOTONE -> onSwitchToDuotoneTheme()
                    }
                }
            )
            Spacer(modifier = Modifier.height(14.dp))

            if (activeColorTab == SettingsColorThemeTab.SINGLE) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                        ) {
                            Text(
                                text = strings.settingsDynamicColor,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = strings.settingsDynamicColorDesc,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LiquidGlassSwitch(
                            checked = dynamicColorEnabled,
                            onCheckedChange = onToggleDynamicColor
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                }

                val customColor = Color(customAccentArgb)
                val customSelected = !dynamicColorEnabled && duotonePreset == null && customAccentEnabled
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = strings.settingsAccentTitle,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (hasSavedCustomAccent) {
                        val hexChipText = String.format(
                            Locale.ROOT,
                            "#%06X",
                            customAccentArgb.toInt() and 0xFFFFFF
                        )
                        val hexChipShape = remember(omniColors.cardCornerRadiusDp) {
                            squircleShape(
                                resolveAdaptiveTileCornerDp(
                                    omniColors.cardCornerRadiusDp,
                                    ratio = 0.45f,
                                    minDp = 6f,
                                    maxDp = 12f
                                )
                            )
                        }
                        Box(
                            modifier = Modifier
                                .omniMinTouchTarget()
                                .clickable(role = Role.Button) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showCustomColorDialog = true
                                },
                            contentAlignment = Alignment.CenterEnd
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(hexChipShape)
                                    .background(omniColors.secondaryCardBackground)
                                    .border(0.6.dp, omniColors.subtleBorder, hexChipShape)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(customColor)
                                        .border(0.5.dp, omniColors.subtleBorder, CircleShape)
                                )
                                Text(
                                    text = hexChipText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                val singleColorSlots: List<AccentPreset?> = remember {
                    AccentPreset.entries + listOf(null)
                }
                val singleRows = remember(singleColorSlots) { singleColorSlots.chunked(5) }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    singleRows.forEach { rowSlots ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            rowSlots.forEach { slot ->
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (slot != null) {
                                        val selected = !dynamicColorEnabled && duotonePreset == null && !customAccentEnabled && slot == accentPreset
                                        val swatchColor = Color(slot.swatchArgb)
                                        val swatchInteraction = remember(slot) { MutableInteractionSource() }
                                        val ringScaleState = animateFloatAsState(
                                            targetValue = if (selected) 1.08f else 1f,
                                            animationSpec = if (reducedMotion) {
                                                snap()
                                            } else {
                                                spring(
                                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                                    stiffness = Spring.StiffnessMediumLow
                                                )
                                            },
                                            label = "swatch_scale"
                                        )
                                        Box(
                                            modifier = Modifier
                                                .omniMinTouchTarget()
                                                .semantics {
                                                    this.contentDescription = slot.label
                                                    this.selected = selected
                                                }
                                                .clickable(
                                                    interactionSource = swatchInteraction,
                                                    indication = null,
                                                    role = Role.Button
                                                ) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onSelectAccentPreset(slot)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .graphicsLayer {
                                                        scaleX = ringScaleState.value
                                                        scaleY = ringScaleState.value
                                                    }
                                                    .liquidPressScale(swatchInteraction, pressedScaleX = 0.88f, pressedScaleY = 0.88f)
                                                    .clip(CircleShape)
                                                    .background(swatchColor)
                                                    .then(
                                                        if (selected) {
                                                            Modifier.border(
                                                                width = 2.5.dp,
                                                                color = if (omniColors.isDark) Color.White else MaterialTheme.colorScheme.onBackground,
                                                                shape = CircleShape
                                                            )
                                                        } else {
                                                            Modifier.border(
                                                                width = 0.8.dp,
                                                                color = omniColors.subtleBorder,
                                                                shape = CircleShape
                                                            )
                                                        }
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (selected) {
                                                    Icon(
                                                        imageVector = OmniUiIcons.Check,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        val customInteraction = remember { MutableInteractionSource() }
                                        val customScaleState = animateFloatAsState(
                                            targetValue = if (customSelected) 1.08f else 1f,
                                            animationSpec = if (reducedMotion) {
                                                snap()
                                            } else {
                                                spring(
                                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                                    stiffness = Spring.StiffnessMediumLow
                                                )
                                            },
                                            label = "custom_swatch_scale"
                                        )
                                        val rainbowBrush = remember {
                                            Brush.sweepGradient(
                                                listOf(
                                                    Color(0xFFFF3B30),
                                                    Color(0xFFFF9500),
                                                    Color(0xFFFFCC00),
                                                    Color(0xFF34C759),
                                                    Color(0xFF0A84FF),
                                                    Color(0xFFAF52DE),
                                                    Color(0xFFFF2D55),
                                                    Color(0xFFFF3B30)
                                                )
                                            )
                                        }
                                        val showCustomFill = customSelected || hasSavedCustomAccent
                                        Box(
                                            modifier = Modifier
                                                .omniMinTouchTarget()
                                                .semantics {
                                                    this.contentDescription = strings.settingsCustomColor
                                                    this.selected = customSelected
                                                }
                                                .combinedClickable(
                                                    interactionSource = customInteraction,
                                                    indication = null,
                                                    role = Role.Button,
                                                    onClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        if (hasSavedCustomAccent && !customSelected) {
                                                            onSelectCustomAccentColor(customAccentArgb)
                                                        } else {
                                                            showCustomColorDialog = true
                                                        }
                                                    },
                                                    onLongClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        showCustomColorDialog = true
                                                    }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .graphicsLayer {
                                                        scaleX = customScaleState.value
                                                        scaleY = customScaleState.value
                                                    }
                                                    .liquidPressScale(customInteraction, pressedScaleX = 0.88f, pressedScaleY = 0.88f)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (showCustomFill) customColor else omniColors.secondaryCardBackground
                                                    )
                                                    .then(
                                                        if (customSelected) {
                                                            Modifier.border(
                                                                width = 2.5.dp,
                                                                color = if (omniColors.isDark) Color.White else MaterialTheme.colorScheme.onBackground,
                                                                shape = CircleShape
                                                            )
                                                        } else {
                                                            Modifier.border(
                                                                width = 2.2.dp,
                                                                brush = rainbowBrush,
                                                                shape = CircleShape
                                                            )
                                                        }
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = OmniUiIcons.Palette,
                                                    contentDescription = null,
                                                    tint = if (showCustomFill) {
                                                        if (customColor.luminance() > 0.60f) Color(0xFF111827) else Color.White
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    },
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            repeat(5 - rowSlots.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = strings.workflowExtras.colorStyleTitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    ColorStyle.entries.forEach { style ->
                        val isStyleSelected = !dynamicColorEnabled && duotonePreset == null && colorStyle == style
                        OmniSelectableTile(
                            title = strings.colorStyleLabel(style),
                            selected = isStyleSelected,
                            onClick = { onSelectColorStyle(style) },
                            compact = true,
                            minHeight = 48.dp,
                            titleFontSizeSp = 12f,
                            horizontalPaddingOverride = 4.dp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else {
                // Duotone Mode: Active preset name + Swap button + clean 4x4 symmetric circle grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        Text(
                            text = strings.settingsDuotoneTitle,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (duotonePreset != null) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = strings.duotonePresetLabel(duotonePreset),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = accentInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (duotonePreset != null) {
                        val swapInteraction = remember { MutableInteractionSource() }
                        val swapShape = remember(omniColors.cardCornerRadiusDp) {
                            squircleShape(
                                resolveAdaptiveTileCornerDp(
                                    omniColors.cardCornerRadiusDp,
                                    ratio = 0.50f,
                                    minDp = 8f,
                                    maxDp = 16f
                                )
                            )
                        }
                        Box(
                            modifier = Modifier
                                .omniMinTouchTarget()
                                .clickable(
                                    interactionSource = swapInteraction,
                                    indication = null,
                                    role = Role.Button
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleDuotoneSwap()
                                },
                            contentAlignment = Alignment.CenterEnd
                        ) {
                            Row(
                                modifier = Modifier
                                    .liquidPressScale(swapInteraction, pressedScaleX = 0.93f, pressedScaleY = 0.93f)
                                    .clip(swapShape)
                                    .background(omniColors.accentContainer)
                                    .border(
                                        width = 0.8.dp,
                                        color = omniColors.accentOutline,
                                        shape = swapShape
                                    )
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = OmniUiIcons.SwapHoriz,
                                    contentDescription = null,
                                    tint = accentInk,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = strings.settingsDuotoneSwap,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentInk,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                val duotoneRows = remember { DuotonePreset.entries.chunked(4) }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    duotoneRows.forEach { rowPresets ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            rowPresets.forEach { preset ->
                                val isSelected = !dynamicColorEnabled && duotonePreset == preset
                                val presetSwapped = if (preset in duotoneSwappedPresets) {
                                    true
                                } else {
                                    isSelected && duotoneSwapped
                                }
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    DuotoneDiagonalSwatch(
                                        baseColor = Color(preset.resolvedBaseArgb(presetSwapped)),
                                        clashColor = Color(preset.resolvedClashArgb(presetSwapped)),
                                        selected = isSelected,
                                        contentDescription = strings.duotonePresetLabel(preset),
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSelectDuotonePreset(preset)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            thickness = 0.5.dp,
            color = omniColors.subtleBorder
        )

        // 2.3 1A Unified Sliding Stepped Visual Corner-Radius Control
        UnifiedSlidingCornerRadiusSection(
            cornerRadiusDp = cornerRadiusDp,
            onChangeCornerRadius = onChangeCornerRadius
        )

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            thickness = 0.5.dp,
            color = omniColors.subtleBorder
        )

        // 2.4 Option Card / Stamp Style Picker (4 options in 2x2 grid)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = strings.workflowExtras.tileStyleTitle,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.omniHeading()
            )
            TileStyle.entries.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pair.forEach { option ->
                        OmniSelectableTile(
                            title = strings.tileStyleLabel(option),
                            selected = tileStyle == option,
                            onClick = { onSelectTileStyle(option) },
                            styleOverride = option,
                            minHeight = 52.dp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            thickness = 0.5.dp,
            color = omniColors.subtleBorder
        )

        // 2.5 Slider Style Picker (6 options in 3x2 grid + live interactive preview slider)
        var sliderPreviewVal by remember { mutableFloatStateOf(0.50f) }
        val previewSnaps = remember { listOf(0.25f, 0.50f, 0.75f) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.workflowExtras.sliderStyleTitle,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.omniHeading()
                )
                SliderValueReadout(
                    text = "${(sliderPreviewVal * 100f).roundToInt()}%",
                    isModified = abs(sliderPreviewVal - 0.50f) > 0.01f,
                    isSnapped = isValueAtDetent(sliderPreviewVal, previewSnaps, epsilon = 0.01f),
                    onResetToDefault = { sliderPreviewVal = 0.50f }
                )
            }
            SliderStyle.entries.chunked(3).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowItems.forEach { styleOpt ->
                        OmniSelectableTile(
                            title = strings.sliderStyleLabel(styleOpt),
                            selected = sliderStyle == styleOpt,
                            onClick = { onSelectSliderStyle(styleOpt) },
                            compact = true,
                            titleFontSizeSp = 12f,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            OmniSlider(
                value = sliderPreviewVal,
                onValueChange = { sliderPreviewVal = it },
                valueRange = 0f..1f,
                styleOverride = sliderStyle,
                snapPoints = previewSnaps,
                strongSnapPoints = remember { listOf(0.50f) },
                snapRadius = 0.032f
            )
        }
    }

    if (showCustomColorDialog) {
        CustomColorPickerDialog(
            initialArgb = customAccentArgb,
            onConfirm = { newArgb ->
                showCustomColorDialog = false
                onSelectCustomAccentColor(newArgb)
            },
            onDismiss = { showCustomColorDialog = false }
        )
    }
}

/**
 * 1A Unified Single-Frame Sliding Stepped Corner-Radius Control:
 * Houses all 4 visual corner-shape stops (12 / 16 / 22 / 28 dp) inside one cohesive frosted glass
 * tray with a smoothly gliding luminous selection indicator that supports both direct tap
 * and continuous horizontal finger dragging with detent haptics and commit-on-release.
 */
@Composable
internal fun UnifiedSlidingCornerRadiusSection(
    cornerRadiusDp: Float,
    onChangeCornerRadius: (Float) -> Unit
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val glassLevel = omniColors.liquidGlassLevel

    val stops = remember(strings) {
        listOf(
            CornerRadiusStopItem(12f, strings.uiCraft.radiusCrisp, 0.22f),
            CornerRadiusStopItem(16f, strings.uiCraft.radiusBalanced, 0.46f),
            CornerRadiusStopItem(22f, strings.uiCraft.radiusSoft, 0.72f),
            CornerRadiusStopItem(28f, strings.uiCraft.radiusPebble, 0.96f)
        )
    }
    val committedIndex = remember(cornerRadiusDp) { snapCornerRadiusToStopIndex(cornerRadiusDp) }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(committedIndex.toFloat()) }
    var previewIndex by remember(committedIndex) { mutableIntStateOf(committedIndex) }

    val activeIndex = if (isDragging) previewIndex else committedIndex
    val displayedDp = stops[activeIndex].dp.roundToInt()

    val reducedMotion = rememberReducedMotion()
    val targetFraction = if (isDragging) {
        dragFraction.coerceIn(0f, (stops.size - 1).toFloat())
    } else {
        committedIndex.toFloat()
    }
    val animatedFractionState = animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = when {
            reducedMotion -> snap()
            isDragging -> spring(stiffness = Spring.StiffnessHigh)
            else -> spring(
                dampingRatio = if (glassLevel == LiquidGlassLevel.ULTRA) 0.64f else 0.76f,
                stiffness = Spring.StiffnessMediumLow
            )
        },
        label = "corner_step_fraction"
    )

    val latestStops by rememberUpdatedState(stops)
    val latestOnChange by rememberUpdatedState(onChangeCornerRadius)
    val latestIsRtl by rememberUpdatedState(isRtl)
    val latestCommittedIdx by rememberUpdatedState(committedIndex)

    val activeStopDp = stops[activeIndex].dp
    val liveTrayRadius by animateDpAsState(
        targetValue = activeStopDp.dp,
        animationSpec = if (reducedMotion) snap() else spring(stiffness = Spring.StiffnessMediumLow),
        label = "corner_tray_radius"
    )
    val liveThumbRadius by animateDpAsState(
        targetValue = (activeStopDp - 4f).coerceAtLeast(8f).dp,
        animationSpec = if (reducedMotion) snap() else spring(stiffness = Spring.StiffnessMediumLow),
        label = "corner_thumb_radius"
    )
    val liveBadgeRadius by animateDpAsState(
        targetValue = (activeStopDp * 0.45f).coerceIn(6f, 13f).dp,
        animationSpec = if (reducedMotion) snap() else spring(stiffness = Spring.StiffnessMediumLow),
        label = "corner_badge_radius"
    )
    val trayShape = SquircleShape(liveTrayRadius)
    val thumbShape = SquircleShape(liveThumbRadius)
    val badgeShape = SquircleShape(liveBadgeRadius)
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val accentInk = omniColors.accentInk
    val trayBg = if (omniColors.isDuotoneTheme) {
        omniColors.secondaryCardBackground
    } else {
        omniColors.insetBackground
    }
    val trayBorder = if (omniColors.isDuotoneTheme) {
        Brush.verticalGradient(listOf(omniColors.subtleBorder, omniColors.subtleBorder))
    } else {
        Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
    }
    val thumbBrush = remember(omniColors.isDark, omniColors.isDuotoneTheme, primary) {
        when {
            omniColors.isDuotoneTheme -> Brush.verticalGradient(listOf(primary, primary))
            omniColors.isDark -> Brush.verticalGradient(listOf(Color(0xFF383A44), Color(0xFF383A44)))
            else -> Brush.verticalGradient(listOf(Color.White, Color.White))
        }
    }
    val thumbBorderBrush = remember(omniColors.isDark, omniColors.isDuotoneTheme, omniColors.primaryOutlineColor, onPrimary) {
        when {
            omniColors.isDuotoneTheme -> {
                val c = if (omniColors.primaryOutlineColor != Color.Transparent) {
                    omniColors.primaryOutlineColor
                } else {
                    onPrimary.copy(alpha = 0.16f)
                }
                Brush.verticalGradient(listOf(c, c))
            }
            omniColors.isDark -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.03f)))
            else -> Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.04f), Color.Black.copy(alpha = 0.06f)))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.settingsCornerRadiusTitle,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.omniHeading()
            )
            Box(
                modifier = Modifier
                    .clip(badgeShape)
                    .background(omniColors.accentContainer)
                    .border(0.6.dp, omniColors.accentOutline, badgeShape)
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "$displayedDp dp",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = accentInk
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 74.dp)
                .clip(trayShape)
                .background(trayBg)
                .border(0.85.dp, trayBorder, trayShape)
                .padding(4.dp)
                .pointerInput(stops.size) {
                    val count = latestStops.size.coerceAtLeast(1)
                    val trackPx = size.width.toFloat().coerceAtLeast(1f)
                    val segPx = trackPx / count
                    var lastIdx = latestCommittedIdx
                    fun logicalX(rawX: Float): Float = if (latestIsRtl) (trackPx - rawX) else rawX

                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            lastIdx = latestCommittedIdx
                            val lx = logicalX(offset.x)
                            val idx = ((lx / trackPx) * count).toInt().coerceIn(0, count - 1)
                            dragFraction = ((lx - segPx * 0.5f) / segPx).coerceIn(0f, (count - 1).toFloat())
                            previewIndex = idx
                            if (idx != lastIdx) {
                                lastIdx = idx
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val lx = logicalX(change.position.x)
                            val idx = ((lx / trackPx) * count).toInt().coerceIn(0, count - 1)
                            dragFraction = ((lx - segPx * 0.5f) / segPx).coerceIn(0f, (count - 1).toFloat())
                            if (idx != lastIdx) {
                                lastIdx = idx
                                previewIndex = idx
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        onDragEnd = {
                            isDragging = false
                            val chosen = latestStops[lastIdx.coerceIn(0, count - 1)].dp
                            latestOnChange(chosen)
                        },
                        onDragCancel = {
                            isDragging = false
                            lastIdx = latestCommittedIdx
                            previewIndex = latestCommittedIdx
                        }
                    )
                }
        ) {
            val segmentWidth = maxWidth / stops.size
            val segmentWidthPx = with(density) { segmentWidth.toPx() }

            Box(modifier = Modifier.matchParentSize()) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset((segmentWidthPx * animatedFractionState.value).roundToInt(), 0) }
                        .width(segmentWidth)
                        .fillMaxHeight()
                        .then(
                            if (!omniColors.isDark) {
                                Modifier.shadow(
                                    elevation = 4.dp,
                                    shape = thumbShape,
                                    clip = false,
                                    ambientColor = omniColors.cardShadowColor,
                                    spotColor = omniColors.cardShadowColor
                                )
                            } else {
                                Modifier
                            }
                        )
                        .clip(thumbShape)
                        .background(thumbBrush)
                        .border(1.dp, thumbBorderBrush, thumbShape)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                stops.forEachIndexed { idx, stop ->
                    val isSelected = idx == activeIndex
                    val fgColor by animateColorAsState(
                        targetValue = when {
                            isSelected && omniColors.isDuotoneTheme -> onPrimary
                            isSelected && omniColors.isDark -> Color.White
                            isSelected -> accentInk
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = if (reducedMotion) snap() else spring(stiffness = Spring.StiffnessMediumLow),
                        label = "corner_stop_fg"
                    )
                    val tapInteraction = remember(stop.dp) { MutableInteractionSource() }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 66.dp)
                            .clip(thumbShape)
                            .clickable(
                                interactionSource = tapInteraction,
                                indication = null,
                                role = Role.Button
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                previewIndex = idx
                                onChangeCornerRadius(stop.dp)
                            }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CornerArcGlyph(
                            arcFraction = stop.arcFraction,
                            color = fgColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "${stop.label} ${stop.dp.toInt()}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                            ),
                            color = fgColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * 45-degree crisp diagonal-split circular swatch for Duotone Contrast theme presets:
 * top-left triangle displays the resolved base color, bottom-right displays the resolved clash color.
 * Uses [drawWithCache] to cache both triangle [Path] objects with zero per-frame allocations.
 */
@Composable
internal fun DuotoneDiagonalSwatch(
    baseColor: Color,
    clashColor: Color,
    selected: Boolean,
    contentDescription: String,
    onClick: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val interaction = remember { MutableInteractionSource() }
    val reducedMotion = rememberReducedMotion()
    val scaleState = animateFloatAsState(
        targetValue = if (selected) 1.08f else 1f,
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        },
        label = "duotone_swatch_scale"
    )
    val selectedRingColor = if (omniColors.isDark) Color.White else MaterialTheme.colorScheme.onBackground

    Box(
        modifier = Modifier
            .omniMinTouchTarget()
            .semantics {
                this.contentDescription = contentDescription
                this.selected = selected
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .graphicsLayer {
                    scaleX = scaleState.value
                    scaleY = scaleState.value
                }
                .liquidPressScale(interaction, pressedScaleX = 0.88f, pressedScaleY = 0.88f)
                .clip(CircleShape)
                .drawWithCache {
                    val topLeftPath = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(size.width, 0f)
                        lineTo(0f, size.height)
                        close()
                    }
                    val bottomRightPath = Path().apply {
                        moveTo(size.width, 0f)
                        lineTo(size.width, size.height)
                        lineTo(0f, size.height)
                        close()
                    }
                    onDrawBehind {
                        drawPath(path = topLeftPath, color = baseColor)
                        drawPath(path = bottomRightPath, color = clashColor)
                    }
                }
                .border(
                    width = if (selected) 2.5.dp else 0.9.dp,
                    color = if (selected) selectedRingColor else omniColors.subtleBorder,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color(0xA6111214)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = OmniUiIcons.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

/**
 * Draws a crisp 90-degree top-left corner curve preview whose radius reflects the selected preset.
 * Uses [drawWithCache] to cache both [Path] and [Stroke] with zero per-frame draw allocations.
 */
@Composable
internal fun CornerArcGlyph(
    arcFraction: Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.drawWithCache {
            val strokePx = 2.1.dp.toPx()
            val inset = strokePx / 2f + 1.dp.toPx()
            val w = size.width - inset * 2f
            val h = size.height - inset * 2f
            val r = (minOf(w, h) * arcFraction).coerceIn(2f, minOf(w, h))

            val path = Path().apply {
                moveTo(inset, inset + h)
                lineTo(inset, inset + r)
                quadraticTo(inset, inset, inset + r, inset)
                lineTo(inset + w, inset)
            }
            val stroke = Stroke(
                width = strokePx,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
            onDrawBehind {
                drawPath(path = path, color = color, style = stroke)
            }
        }
    )
}
