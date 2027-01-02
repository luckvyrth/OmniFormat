package com.omniformat.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.omniformat.app.ui.home.AppearanceUiState
import com.omniformat.app.ui.home.SettingsAction
import com.omniformat.app.ui.theme.LocalOmniColors

/**
 * Dedicated Level-2 Appearance & Material customization screen hosting:
 * Liquid Glass intensity (3 tiers), Single/Duotone theme & swatches,
 * 1A unified sliding corner-radius control, 4 tile styles, and 6 slider styles with live preview.
 */
@Composable
fun AppearanceSettingsScreen(
    appearance: AppearanceUiState,
    topContentPadding: Dp = 0.dp,
    listState: LazyListState = rememberLazyListState(),
    onAction: (SettingsAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = topContentPadding,
            bottom = navBottom + 36.dp
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item(key = "appearance_customization_card", contentType = "appearance_card") {
            OmniCard(
                shape = cardShape,
                containerColor = omniColors.cardBackground,
                modifier = Modifier.fillMaxWidth()
            ) {
                SettingsAppearanceCardContent(
                    dynamicColorEnabled = appearance.dynamicColorEnabled,
                    onToggleDynamicColor = { onAction(SettingsAction.ToggleDynamicColor(it)) },
                    accentPreset = appearance.accentPreset,
                    onSelectAccentPreset = { onAction(SettingsAction.SelectAccentPreset(it)) },
                    colorStyle = appearance.colorStyle,
                    onSelectColorStyle = { onAction(SettingsAction.SelectColorStyle(it)) },
                    customAccentEnabled = appearance.customAccentEnabled,
                    customAccentArgb = appearance.customAccentArgb,
                    hasSavedCustomAccent = appearance.hasSavedCustomAccent,
                    onSelectCustomAccentColor = { onAction(SettingsAction.SelectCustomAccentColor(it)) },
                    duotonePreset = appearance.duotonePreset,
                    duotoneSwapped = appearance.duotoneSwapped,
                    duotoneSwappedPresets = appearance.duotoneSwappedPresets,
                    onSelectDuotonePreset = { onAction(SettingsAction.SelectDuotonePreset(it)) },
                    onToggleDuotoneSwap = { onAction(SettingsAction.ToggleDuotoneSwap) },
                    onSwitchToSingleColorTheme = { onAction(SettingsAction.SwitchToSingleColorTheme) },
                    onSwitchToDuotoneTheme = { onAction(SettingsAction.SwitchToDuotoneTheme) },
                    liquidGlassLevel = appearance.liquidGlassLevel,
                    onSelectLiquidGlassLevel = { onAction(SettingsAction.SelectLiquidGlassLevel(it)) },
                    cornerRadiusDp = appearance.cornerRadiusDp,
                    onChangeCornerRadius = { onAction(SettingsAction.UpdateCornerRadius(it)) },
                    tileStyle = appearance.tileStyle,
                    onSelectTileStyle = { onAction(SettingsAction.SelectTileStyle(it)) },
                    sliderStyle = appearance.sliderStyle,
                    onSelectSliderStyle = { onAction(SettingsAction.SelectSliderStyle(it)) }
                )
            }
        }
    }
}
