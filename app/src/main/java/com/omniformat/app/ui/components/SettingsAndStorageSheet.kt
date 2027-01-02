package com.omniformat.app.ui.components

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.stringsForLanguage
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
internal data class WidgetPrivacyCopy(
    val title: String,
    val subtitle: String
)

internal fun widgetPrivacyCopy(language: AppLanguage): WidgetPrivacyCopy {
    val v140 = stringsForLanguage(language).v140
    return WidgetPrivacyCopy(
        title = v140.widgetPrivacyTitle,
        subtitle = v140.widgetPrivacySubtitle
    )
}

/**
 * Streamlined 4-group Settings hub rendered in the Settings tab:
 * Display & Language, Appearance entry (Level-2 screen), Storage & History, and About entry.
 */
@Composable
fun SettingsCardsColumn(
    appLanguage: AppLanguage,
    onSelectLanguage: (AppLanguage) -> Unit,
    themeMode: ThemeMode,
    onSelectThemeMode: (ThemeMode) -> Unit,
    dynamicColorEnabled: Boolean,
    colorStyle: ColorStyle = ColorStyle.VIVID,
    duotonePreset: DuotonePreset? = null,
    onSwitchToSingleColorTheme: () -> Unit = {},
    liquidGlassLevel: LiquidGlassLevel,
    cornerRadiusDp: Float,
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
    onOpenAppearance: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    widgetHideFilename: Boolean = false,
    onToggleWidgetHideFilename: (Boolean) -> Unit = {},
    topContentPadding: Dp = 0.dp,
    listState: LazyListState = rememberLazyListState(),
    cardContainerColor: Color = LocalOmniColors.current.cardBackground,
    hasBottomNav: Boolean = resolveOmniWindowLayout(LocalConfiguration.current.screenWidthDp.toFloat()) != OmniWindowLayout.EXPANDED,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val accentInk = omniColors.accentInk
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val langChipShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(
                omniColors.cardCornerRadiusDp,
                ratio = 0.56f,
                minDp = 8f,
                maxDp = 16f
            )
        )
    }
    val dropdownShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp.coerceAtLeast(18f))
    }

    var languageMenuExpanded by remember { mutableStateOf(false) }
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
            bottom = navBottom + if (hasBottomNav) 108.dp else 24.dp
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
                        val langRowInteraction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = langRowInteraction,
                                    indication = null,
                                    role = Role.Button
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    languageMenuExpanded = true
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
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
                            Box(
                                modifier = Modifier.omniMinTouchTarget(),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                Row(
                                    modifier = Modifier
                                        .liquidPressScale(
                                            langRowInteraction,
                                            pressedScaleX = 0.94f,
                                            pressedScaleY = 0.94f
                                        )
                                        .clip(langChipShape)
                                        .background(omniColors.accentContainer)
                                        .border(0.75.dp, omniColors.accentOutline, langChipShape)
                                        .padding(horizontal = 13.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = appLanguage.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = accentInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Icon(
                                        imageVector = OmniBrandIcons.ActionChevronDown,
                                        contentDescription = null,
                                        tint = accentInk,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }

                                DropdownMenu(
                                    expanded = languageMenuExpanded,
                                    onDismissRequest = { languageMenuExpanded = false },
                                    shape = dropdownShape,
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
                                                    color = if (selected) accentInk else MaterialTheme.colorScheme.onSurface
                                                )
                                            },
                                            trailingIcon = if (selected) {
                                                {
                                                    Icon(
                                                        imageVector = OmniUiIcons.Check,
                                                        contentDescription = null,
                                                        tint = accentInk,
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
                            color = omniColors.subtleBorder
                        )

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
                                Spacer(modifier = Modifier.height(8.dp))
                                val switchSingleInteraction = remember { MutableInteractionSource() }
                                val actionShape = remember(omniColors.cardCornerRadiusDp) {
                                    squircleShape(
                                        resolveAdaptiveTileCornerDp(
                                            omniColors.cardCornerRadiusDp,
                                            ratio = 0.50f,
                                            minDp = 8f,
                                            maxDp = 14f
                                        )
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .omniMinTouchTarget()
                                        .liquidPressScale(
                                            switchSingleInteraction,
                                            pressedScaleX = 0.98f,
                                            pressedScaleY = 0.97f
                                        )
                                        .clip(actionShape)
                                        .background(omniColors.accentContainer)
                                        .border(0.75.dp, omniColors.accentOutline, actionShape)
                                        .clickable(
                                            interactionSource = switchSingleInteraction,
                                            indication = null,
                                            role = Role.Button
                                        ) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSwitchToSingleColorTheme()
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = strings.v140.settingsApplyThemeToSingleAction,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = accentInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        imageVector = OmniBrandIcons.ActionChevronRight,
                                        contentDescription = null,
                                        tint = accentInk,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Group 2: Appearance & Theme (clean single-row entry into Level-2 AppearanceSettingsScreen)
        item(key = "settings_group_appearance", contentType = "settings_group") {
            val appearanceInteraction = remember { MutableInteractionSource() }
            val themeModeSummary = when {
                dynamicColorEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    strings.v140.settingsAppearanceSummaryDynamic
                duotonePreset != null ->
                    "${strings.v140.settingsAppearanceSummaryDuotone} · ${strings.duotonePresetLabel(duotonePreset)}"
                else ->
                    "${strings.v140.settingsAppearanceSummarySingle} · ${strings.colorStyleLabel(colorStyle)}"
            }
            val appearanceSummary =
                "$themeModeSummary · ${strings.liquidGlassLabel(liquidGlassLevel)} · ${cornerRadiusDp.roundToInt()}dp"

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsSectionLabel(text = strings.uiCraft.settingsGroupAppearance)
                OmniCard(
                    shape = cardShape,
                    containerColor = cardContainerColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidPressScale(appearanceInteraction, pressedScaleX = 0.98f, pressedScaleY = 0.98f)
                        .clip(cardShape)
                        .pressSurfaceGlow(
                            interactionSource = appearanceInteraction,
                            glowColor = MaterialTheme.colorScheme.onSurface,
                            maxAlpha = 0.06f
                        )
                        .clickable(
                            interactionSource = appearanceInteraction,
                            indication = null,
                            role = Role.Button
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenAppearance()
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 68.dp)
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            imageVector = OmniUiIcons.Palette,
                            contentDescription = null,
                            tint = accentInk,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.v140.settingsAppearanceTitle,
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = appearanceSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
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
                        SettingsStorageStatsAndActions(
                            outputSubfolder = outputSubfolder,
                            onSaveOutputSubfolder = onSaveOutputSubfolder,
                            cacheSizeText = cacheSizeText,
                            onClearCache = onClearCache,
                            recentTasksCount = recentTasksCount,
                            onClearHistory = onClearHistory,
                            lifetimeConvertedCount = lifetimeConvertedCount,
                            lifetimeSavedBytes = lifetimeSavedBytes
                        )

                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.5.dp,
                            color = omniColors.subtleBorder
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
                    }
                }
            }
        }

        // Group 3.5: Standalone Offline Backup & Restore card (keeps Storage card visually focused)
        item(key = "settings_group_backup", contentType = "settings_group") {
            OmniCard(
                shape = cardShape,
                containerColor = cardContainerColor,
                modifier = Modifier.fillMaxWidth()
            ) {
                SettingsBackupAndRestoreRow(
                    onOpenBackupExport = onOpenBackupExport,
                    onPickBackupImport = onPickBackupImport
                )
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
                            indication = null,
                            role = Role.Button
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
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.25.sp),
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(start = 6.dp, bottom = 2.dp)
            .omniHeading()
    )
}
