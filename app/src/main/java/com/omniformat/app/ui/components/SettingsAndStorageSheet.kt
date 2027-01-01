package com.omniformat.app.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Discrete stepped corner-radius presets for the 1A unified sliding corner-shape control.
 */
val CORNER_RADIUS_STOPS: FloatArray = floatArrayOf(12f, 16f, 22f, 28f)

/**
 * Snaps any saved or dragged corner radius dp value to the nearest discrete 1A stop index.
 */
fun snapCornerRadiusToStopIndex(radiusDp: Float): Int {
    var bestIdx = 0
    var bestDist = Float.MAX_VALUE
    for (i in CORNER_RADIUS_STOPS.indices) {
        val dist = abs(CORNER_RADIUS_STOPS[i] - radiusDp)
        if (dist < bestDist) {
            bestDist = dist
            bestIdx = i
        }
    }
    return bestIdx
}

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

@Immutable
internal data class WidgetPrivacyCopy(
    val title: String,
    val subtitle: String
)

internal fun widgetPrivacyCopy(language: AppLanguage): WidgetPrivacyCopy = when (language) {
    AppLanguage.ZH_CN -> WidgetPrivacyCopy(
        title = "小组件隐藏文件名",
        subtitle = "桌面快捷组件仅显示任务完成状态，不展示原始文件名"
    )
    AppLanguage.ZH_TW -> WidgetPrivacyCopy(
        title = "小工具隱藏檔名",
        subtitle = "桌面快捷小工具僅顯示任務完成狀態，不展示原始檔名"
    )
    AppLanguage.EN -> WidgetPrivacyCopy(
        title = "Hide Filename on Widget",
        subtitle = "Show completion status only on the home screen widget"
    )
    AppLanguage.KO -> WidgetPrivacyCopy(
        title = "위젯 파일명 숨기기",
        subtitle = "홈 화면 위젯에 파일명 대신 작업 완료 상태만 표시"
    )
    AppLanguage.JA -> WidgetPrivacyCopy(
        title = "ウィジェットでファイル名を隠す",
        subtitle = "ホーム画面ウィジェットにファイル名ではなく完了状態のみ表示"
    )
}

/**
 * Grouped 3-section appearance, optical glass, and storage settings rendered in the Settings tab.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SettingsCardsColumn(
    appLanguage: AppLanguage,
    onSelectLanguage: (AppLanguage) -> Unit,
    themeMode: ThemeMode,
    onSelectThemeMode: (ThemeMode) -> Unit,
    dynamicColorEnabled: Boolean,
    onToggleDynamicColor: (Boolean) -> Unit,
    accentPreset: AccentPreset,
    onSelectAccentPreset: (AccentPreset) -> Unit,
    colorStyle: com.omniformat.app.domain.model.ColorStyle = com.omniformat.app.domain.model.ColorStyle.VIVID,
    onSelectColorStyle: (com.omniformat.app.domain.model.ColorStyle) -> Unit = {},
    customAccentEnabled: Boolean,
    customAccentArgb: Long,
    hasSavedCustomAccent: Boolean = false,
    onSelectCustomAccentColor: (Long) -> Unit,
    duotonePreset: DuotonePreset? = null,
    duotoneSwapped: Boolean = false,
    duotoneSwappedPresets: Set<DuotonePreset> = emptySet(),
    onSelectDuotonePreset: (DuotonePreset) -> Unit = {},
    onToggleDuotoneSwap: () -> Unit = {},
    onSwitchToSingleColorTheme: () -> Unit = {},
    onSwitchToDuotoneTheme: () -> Unit = {},
    liquidGlassLevel: LiquidGlassLevel,
    onSelectLiquidGlassLevel: (LiquidGlassLevel) -> Unit,
    cornerRadiusDp: Float,
    onChangeCornerRadius: (Float) -> Unit,
    tileStyle: com.omniformat.app.domain.model.TileStyle = com.omniformat.app.domain.model.TileStyle.STAMP_SLOT,
    onSelectTileStyle: (com.omniformat.app.domain.model.TileStyle) -> Unit = {},
    sliderStyle: com.omniformat.app.domain.model.SliderStyle = com.omniformat.app.domain.model.SliderStyle.SEA_WAVE,
    onSelectSliderStyle: (com.omniformat.app.domain.model.SliderStyle) -> Unit = {},
    outputSubfolder: String,
    onSaveOutputSubfolder: (String) -> Unit,
    cacheSizeText: String,
    onClearCache: () -> Unit,
    recentTasksCount: Int,
    onClearHistory: () -> Unit,
    lifetimeConvertedCount: Long = 0L,
    lifetimeSavedBytes: Long = 0L,
    onOpenBackupExport: () -> Unit = {},
    onPickBackupImport: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    widgetHideFilename: Boolean = false,
    onToggleWidgetHideFilename: (Boolean) -> Unit = {},
    topContentPadding: Dp = 0.dp,
    listState: LazyListState = rememberLazyListState(),
    cardContainerColor: Color = LocalOmniColors.current.cardBackground,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val accentContent = if (omniColors.isDuotoneTheme) MaterialTheme.colorScheme.onPrimaryContainer else primary
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }

    var folderDraft by remember(outputSubfolder) { mutableStateOf(outputSubfolder) }
    var languageMenuExpanded by remember { mutableStateOf(false) }
    var showCustomColorDialog by remember { mutableStateOf(false) }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = topContentPadding,
            bottom = navBottom + 108.dp
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Group 1: Display & Language
        item(key = "settings_group_display", contentType = "settings_group") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsSectionLabel(text = strings.uiCraft.settingsGroupDisplay)
                OmniCard(
                    shape = cardShape,
                    containerColor = cardContainerColor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // 1.1 Language dropdown row
                        val langRowInteraction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = langRowInteraction,
                                    indication = null
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    languageMenuExpanded = true
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.settingsLanguageTitle,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = appLanguage.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Box {
                                Row(
                                    modifier = Modifier
                                        .liquidPressScale(
                                            langRowInteraction,
                                            pressedScaleX = 0.94f,
                                            pressedScaleY = 0.94f
                                        )
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer)
                                        .border(0.75.dp, accentContent.copy(alpha = 0.28f), CircleShape)
                                        .padding(horizontal = 13.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = appLanguage.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = accentContent
                                    )
                                    Icon(
                                        imageVector = OmniBrandIcons.ActionChevronDown,
                                        contentDescription = strings.settingsLanguageTitle,
                                        tint = accentContent,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }

                                DropdownMenu(
                                    expanded = languageMenuExpanded,
                                    onDismissRequest = { languageMenuExpanded = false },
                                    shape = RoundedCornerShape(omniColors.cardCornerRadiusDp.coerceAtLeast(18f).dp),
                                    containerColor = omniColors.sheetCardBackground,
                                    border = BorderStroke(0.8.dp, omniColors.sheetBorderTop)
                                ) {
                                    AppLanguage.entries.forEach { lang ->
                                        val selected = lang == appLanguage
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = lang.label,
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = if (selected) accentContent else MaterialTheme.colorScheme.onSurface
                                                )
                                            },
                                            trailingIcon = if (selected) {
                                                {
                                                    Icon(
                                                        imageVector = OmniUiIcons.Check,
                                                        contentDescription = null,
                                                        tint = accentContent,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            } else null,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                languageMenuExpanded = false
                                                onSelectLanguage(lang)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.5.dp,
                            color = omniColors.hairlineDivider
                        )

                        // 1.2 Theme Mode segmented selector
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            Text(
                                text = strings.settingsThemeModeTitle,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            LiquidGlassCapsuleSelector(
                                options = ThemeMode.entries,
                                selected = themeMode,
                                labelProvider = { strings.themeModeLabel(it) },
                                onSelect = onSelectThemeMode
                            )
                            if (duotonePreset != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = strings.settingsDuotoneOverridesMode,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // Group 2: Glass & Theme Appearance
        item(key = "settings_group_appearance", contentType = "settings_group") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsSectionLabel(text = strings.uiCraft.settingsGroupAppearance)
                OmniCard(
                    shape = cardShape,
                    containerColor = cardContainerColor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // 2.1 Liquid Glass 3-tier selector
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            Text(
                                text = strings.settingsLiquidGlassTitle,
                                style = MaterialTheme.typography.titleMedium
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
                            color = omniColors.hairlineDivider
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
                                .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            Text(
                                text = strings.mediaExtras.settingsColorThemeTitle,
                                style = MaterialTheme.typography.titleMedium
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
                                            java.util.Locale.ROOT,
                                            "#%06X",
                                            customAccentArgb.toInt() and 0xFFFFFF
                                        )
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(omniColors.secondaryCardBackground)
                                                .border(0.6.dp, omniColors.hairlineDivider, CircleShape)
                                                .clickable {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    showCustomColorDialog = true
                                                }
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(customColor)
                                                    .border(0.5.dp, omniColors.hairlineDivider, CircleShape)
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
                                Spacer(modifier = Modifier.height(10.dp))
                                // Neat 5-column balanced grid (5 swatches on row 1, 3 swatches + custom RGB wheel on row 2)
                                val singleColorSlots: List<AccentPreset?> = remember {
                                    AccentPreset.entries + listOf(null) // null = custom RGB wheel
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
                                                            animationSpec = spring(
                                                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                                                stiffness = Spring.StiffnessMediumLow
                                                            ),
                                                            label = "swatch_scale"
                                                        )
                                                        Box(
                                                            modifier = Modifier
                                                                .size(38.dp)
                                                                .semantics { this.contentDescription = slot.label }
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
                                                                            color = omniColors.hairlineDivider,
                                                                            shape = CircleShape
                                                                        )
                                                                    }
                                                                )
                                                                .clickable(
                                                                    interactionSource = swatchInteraction,
                                                                    indication = null
                                                                ) {
                                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                    onSelectAccentPreset(slot)
                                                                },
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            if (selected) {
                                                                Icon(
                                                                    imageVector = OmniUiIcons.Check,
                                                                    contentDescription = slot.label,
                                                                    tint = Color.White,
                                                                    modifier = Modifier.size(18.dp)
                                                                )
                                                            }
                                                        }
                                                    } else {
                                                        val customInteraction = remember { MutableInteractionSource() }
                                                        val customScaleState = animateFloatAsState(
                                                            targetValue = if (customSelected) 1.08f else 1f,
                                                            animationSpec = spring(
                                                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                                                stiffness = Spring.StiffnessMediumLow
                                                            ),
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
                                                                )
                                                                .combinedClickable(
                                                                    interactionSource = customInteraction,
                                                                    indication = null,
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
                                                            Icon(
                                                                imageVector = OmniUiIcons.Palette,
                                                                contentDescription = strings.settingsCustomColor,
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
                                    com.omniformat.app.domain.model.ColorStyle.entries.forEach { style ->
                                        val isStyleSelected = !dynamicColorEnabled && duotonePreset == null && colorStyle == style
                                        OmniSelectableTile(
                                            title = strings.colorStyleLabel(style),
                                            selected = isStyleSelected,
                                            onClick = { onSelectColorStyle(style) },
                                            compact = true,
                                            minHeight = 42.dp,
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
                                                color = accentContent,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (duotonePreset != null) {
                                        val swapInteraction = remember { MutableInteractionSource() }
                                        val swapShape = remember(omniColors.cardCornerRadiusDp) {
                                            RoundedCornerShape(
                                                resolveAdaptiveTileCornerDp(
                                                    omniColors.cardCornerRadiusDp,
                                                    ratio = 0.50f,
                                                    minDp = 8f,
                                                    maxDp = 16f
                                                ).dp
                                            )
                                        }
                                        Row(
                                            modifier = Modifier
                                                .liquidPressScale(swapInteraction, pressedScaleX = 0.93f, pressedScaleY = 0.93f)
                                                .clip(swapShape)
                                                .background(MaterialTheme.colorScheme.primaryContainer)
                                                .border(
                                                    width = 0.8.dp,
                                                    color = if (omniColors.primaryOutlineColor != Color.Transparent) {
                                                        omniColors.primaryOutlineColor
                                                    } else {
                                                        accentContent.copy(alpha = 0.28f)
                                                    },
                                                    shape = swapShape
                                                )
                                                .clickable(
                                                    interactionSource = swapInteraction,
                                                    indication = null
                                                ) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onToggleDuotoneSwap()
                                                }
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = OmniUiIcons.SwapHoriz,
                                                contentDescription = strings.settingsDuotoneSwap,
                                                tint = accentContent,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Text(
                                                text = strings.settingsDuotoneSwap,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = accentContent,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                // Clean 4x4 symmetric grid (zero orphan dot on row 4; every dot shows its own saved polarity!)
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
                            color = omniColors.hairlineDivider
                        )

                        // 2.3 1A Unified Sliding Stepped Visual Corner-Radius Control
                        UnifiedSlidingCornerRadiusSection(
                            cornerRadiusDp = cornerRadiusDp,
                            onChangeCornerRadius = onChangeCornerRadius
                        )

                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.5.dp,
                            color = omniColors.hairlineDivider
                        )

                        // 2.4 Option Card / Stamp Style Picker (4 options in 2x2 grid, each previews its own style!)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = strings.workflowExtras.tileStyleTitle,
                                style = MaterialTheme.typography.titleMedium
                            )
                            com.omniformat.app.domain.model.TileStyle.entries.chunked(2).forEach { pair ->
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
                            color = omniColors.hairlineDivider
                        )

                        // 2.5 Slider Style Picker (6 options in 3x2 grid + live interactive preview slider with magnetic detents!)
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
                                    style = MaterialTheme.typography.titleMedium
                                )
                                SliderValueReadout(
                                    text = "${(sliderPreviewVal * 100f).roundToInt()}%",
                                    isModified = kotlin.math.abs(sliderPreviewVal - 0.50f) > 0.01f,
                                    isSnapped = isValueAtDetent(sliderPreviewVal, previewSnaps, epsilon = 0.01f),
                                    onResetToDefault = { sliderPreviewVal = 0.50f }
                                )
                            }
                            com.omniformat.app.domain.model.SliderStyle.entries.chunked(3).forEach { rowItems ->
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
                }
            }
        }

        // Group 3: Storage & History
        item(key = "settings_group_storage", contentType = "settings_group") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsSectionLabel(text = strings.uiCraft.settingsGroupStorage)
                OmniCard(
                    shape = cardShape,
                    containerColor = cardContainerColor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // 3.0 Local Offline Lifetime Stats (zero background overhead)
                        val statTileShape = remember(omniColors.cardCornerRadiusDp) {
                            squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 16f))
                        }
                        val savedBytesText = remember(lifetimeSavedBytes) {
                            if (lifetimeSavedBytes <= 0L) "0 B"
                            else com.omniformat.app.data.io.UriCacheRepository.formatBytes(lifetimeSavedBytes)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(statTileShape)
                                    .background(omniColors.insetBackground)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = strings.mediaExtras.statsConvertedTitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = strings.mediaExtras.statsFilesUnit(lifetimeConvertedCount),
                                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentContent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(statTileShape)
                                    .background(omniColors.insetBackground)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = strings.mediaExtras.statsSavedTitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = savedBytesText,
                                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentContent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.5.dp,
                            color = omniColors.hairlineDivider
                        )

                        // 3.1 Output directory
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            Text(
                                text = strings.settingsOutputDirTitle,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Download/$outputSubfolder/",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = folderDraft,
                                    onValueChange = { folderDraft = it },
                                    singleLine = true,
                                    placeholder = { Text(strings.settingsOutputDirHint) },
                                    shape = RoundedCornerShape((omniColors.cardCornerRadiusDp - 4f).coerceIn(8f, 22f).dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = primary,
                                        unfocusedBorderColor = omniColors.hairlineDivider
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                SettingsPillActionButton(
                                    label = strings.settingsSaveAction,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = accentContent,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSaveOutputSubfolder(folderDraft)
                                    }
                                )
                            }
                        }

                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.5.dp,
                            color = omniColors.hairlineDivider
                        )

                        // 3.2 Cache Usage & Cleanup
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.settingsCacheTitle,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = cacheSizeText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            SettingsPillActionButton(
                                label = strings.settingsClearAction,
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = accentContent,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onClearCache()
                                }
                            )
                        }

                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.5.dp,
                            color = omniColors.hairlineDivider
                        )

                        // 3.3 Conversion History Clear
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.settingsHistoryTitle,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = strings.historyCountTemplate(recentTasksCount),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            SettingsPillActionButton(
                                label = strings.settingsClearHistoryButton,
                                enabled = recentTasksCount > 0,
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                                contentColor = MaterialTheme.colorScheme.error,
                                disabledContainerColor = omniColors.secondaryCardBackground.copy(alpha = 0.6f),
                                disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onClearHistory()
                                }
                            )
                        }

                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.5.dp,
                            color = omniColors.hairlineDivider
                        )

                        // 3.4 Home Screen Widget Filename Privacy Toggle
                        val widgetPrivacyText = remember(appLanguage) { widgetPrivacyCopy(appLanguage) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = widgetPrivacyText.title,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = widgetPrivacyText.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            LiquidGlassSwitch(
                                checked = widgetHideFilename,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleWidgetHideFilename(checked)
                                }
                            )
                        }

                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.5.dp,
                            color = omniColors.hairlineDivider
                        )

                        // Offline Device Migration Backup & Restore (0 INTERNET permission)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column {
                                Text(
                                    text = strings.v120.backupSectionTitle,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = strings.v120.backupSectionSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SettingsPillActionButton(
                                    label = strings.v120.backupExportAction,
                                    enabled = true,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = if (omniColors.isDuotoneTheme) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenBackupExport()
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                SettingsPillActionButton(
                                    label = strings.v120.backupImportAction,
                                    enabled = true,
                                    containerColor = omniColors.secondaryCardBackground,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onPickBackupImport()
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Group 4: About (clean single-row entry into Level-2 AboutScreen)
        item(key = "settings_group_about", contentType = "settings_group") {
            val aboutInteraction = remember { MutableInteractionSource() }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsSectionLabel(text = strings.mediaExtras.settingsAboutTitle)
                OmniCard(
                    shape = cardShape,
                    containerColor = cardContainerColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidPressScale(aboutInteraction, pressedScaleX = 0.98f, pressedScaleY = 0.98f)
                        .clip(cardShape)
                        .pressSurfaceGlow(
                            interactionSource = aboutInteraction,
                            glowColor = MaterialTheme.colorScheme.onSurface,
                            maxAlpha = 0.06f
                        )
                        .clickable(
                            interactionSource = aboutInteraction,
                            indication = null
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenAbout()
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 68.dp)
                            .padding(horizontal = 20.dp, vertical = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = strings.mediaExtras.settingsAboutTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = OmniBrandIcons.ActionChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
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

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.25.sp),
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, bottom = 2.dp)
    )
}

/**
 * 1A Unified Single-Frame Sliding Stepped Corner-Radius Control:
 * Houses all 4 visual corner-shape stops (12 / 16 / 22 / 28 dp) inside one cohesive frosted glass
 * tray with a smoothly gliding luminous selection indicator that supports both direct tap
 * and continuous horizontal finger dragging with detent haptics and commit-on-release.
 */
@Composable
private fun UnifiedSlidingCornerRadiusSection(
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

    val targetFraction = if (isDragging) {
        dragFraction.coerceIn(0f, (stops.size - 1).toFloat())
    } else {
        committedIndex.toFloat()
    }
    val animatedFractionState = animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (isDragging) {
            spring(stiffness = Spring.StiffnessHigh)
        } else {
            spring(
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
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "corner_tray_radius"
    )
    val liveThumbRadius by animateDpAsState(
        targetValue = (activeStopDp - 4f).coerceAtLeast(8f).dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "corner_thumb_radius"
    )
    val liveBadgeRadius by animateDpAsState(
        targetValue = (activeStopDp * 0.45f).coerceIn(6f, 13f).dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "corner_badge_radius"
    )
    val trayShape = RoundedCornerShape(liveTrayRadius)
    val thumbShape = RoundedCornerShape(liveThumbRadius)
    val badgeShape = RoundedCornerShape(liveBadgeRadius)
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val accentContent = if (omniColors.isDuotoneTheme) MaterialTheme.colorScheme.onPrimaryContainer else primary
    val trayBg = if (omniColors.isDuotoneTheme) {
        omniColors.secondaryCardBackground
    } else {
        omniColors.insetBackground
    }
    val trayBorder = if (omniColors.isDuotoneTheme) {
        Brush.verticalGradient(listOf(omniColors.hairlineDivider, omniColors.hairlineDivider))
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
                style = MaterialTheme.typography.titleMedium
            )
            Box(
                modifier = Modifier
                    .clip(badgeShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .border(0.6.dp, accentContent.copy(alpha = 0.24f), badgeShape)
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "$displayedDp dp",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = accentContent
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(74.dp)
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

            // Unified sliding luminous glass thumb (deferred offset read -> 0 recompositions during drag)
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

            // Foreground 4 corner-arc visual stops inside the same frame
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                stops.forEachIndexed { idx, stop ->
                    val isSelected = idx == activeIndex
                    val fgColor by animateColorAsState(
                        targetValue = when {
                            isSelected && omniColors.isDuotoneTheme -> onPrimary
                            isSelected && omniColors.isDark -> Color.White
                            isSelected -> primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "corner_stop_fg"
                    )
                    val tapInteraction = remember(stop.dp) { MutableInteractionSource() }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(thumbShape)
                            .clickable(
                                interactionSource = tapInteraction,
                                indication = null
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                previewIndex = idx
                                onChangeCornerRadius(stop.dp)
                            },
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
private fun DuotoneDiagonalSwatch(
    baseColor: Color,
    clashColor: Color,
    selected: Boolean,
    contentDescription: String,
    onClick: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val interaction = remember { MutableInteractionSource() }
    val scaleState = animateFloatAsState(
        targetValue = if (selected) 1.08f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "duotone_swatch_scale"
    )
    val selectedRingColor = if (omniColors.isDark) Color.White else MaterialTheme.colorScheme.onBackground

    Box(
        modifier = Modifier
            .size(40.dp)
            .semantics { this.contentDescription = contentDescription }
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
                color = if (selected) selectedRingColor else omniColors.hairlineDivider,
                shape = CircleShape
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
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
                    contentDescription = contentDescription,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

/**
 * Draws a crisp 90-degree top-left corner curve preview whose radius reflects the selected preset.
 * Uses [drawWithCache] to cache both [Path] and [Stroke] with zero per-frame draw allocations.
 */
@Composable
private fun CornerArcGlyph(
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

@Composable
private fun SettingsPillActionButton(
    label: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
    disabledContainerColor: Color = containerColor,
    disabledContentColor: Color = contentColor,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val omniColors = LocalOmniColors.current
    val actionShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 18f)
        )
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = actionShape,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = modifier
            .defaultMinSize(minWidth = 84.dp, minHeight = 40.dp)
            .height(40.dp)
            .liquidPressScale(
                interactionSource = interaction,
                pressedScaleX = 0.92f,
                pressedScaleY = 0.92f
            ),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = disabledContainerColor,
            disabledContentColor = disabledContentColor
        )
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
