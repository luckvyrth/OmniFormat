package com.omniformat.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings

/**
 * Storage statistics, output directory configuration, cache cleanup, and history clear rows
 * rendered inside Group 3 of the Settings tab.
 */
@Composable
internal fun SettingsStorageStatsAndActions(
    outputSubfolder: String,
    onSaveOutputSubfolder: (String) -> Unit,
    cacheSizeText: String,
    onClearCache: () -> Unit,
    recentTasksCount: Int,
    onClearHistory: () -> Unit,
    lifetimeConvertedCount: Long,
    lifetimeSavedBytes: Long
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val accentInk = omniColors.accentInk
    var folderDraft by remember(outputSubfolder) { mutableStateOf(outputSubfolder) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    val dialogShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }

    // 3.0 Local Offline Lifetime Stats (zero background overhead)
    val statTileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 16f))
    }
    val savedBytesText = remember(lifetimeSavedBytes) {
        if (lifetimeSavedBytes <= 0L) "0 B"
        else UriCacheRepository.formatBytes(lifetimeSavedBytes)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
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
                color = accentInk,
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
                color = accentInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.5.dp,
        color = omniColors.subtleBorder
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
            val focusManager = LocalFocusManager.current
            OutlinedTextField(
                value = folderDraft,
                onValueChange = { folderDraft = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                placeholder = { Text(strings.settingsOutputDirHint) },
                shape = squircleShape((omniColors.cardCornerRadiusDp - 4f).coerceIn(8f, 22f)),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accentInk,
                    unfocusedBorderColor = omniColors.subtleBorder
                ),
                modifier = Modifier.weight(1f)
            )
            SettingsPillActionButton(
                label = strings.settingsSaveAction,
                containerColor = omniColors.accentContainer,
                contentColor = accentInk,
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
        color = omniColors.subtleBorder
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
            containerColor = omniColors.accentContainer,
            contentColor = accentInk,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                showClearCacheConfirm = true
            }
        )
    }

    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.5.dp,
        color = omniColors.subtleBorder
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
            containerColor = omniColors.dangerContainer,
            contentColor = omniColors.dangerInk,
            disabledContainerColor = omniColors.secondaryCardBackground.copy(alpha = 0.6f),
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                showClearHistoryConfirm = true
            }
        )
    }

    if (showClearCacheConfirm) {
        AlertDialog(
            onDismissRequest = { showClearCacheConfirm = false },
            containerColor = omniColors.sheetCardBackground,
            shape = dialogShape,
            title = { Text(strings.v140.confirmClearCacheTitle) },
            text = { Text(strings.v140.confirmClearCacheDesc) },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showClearCacheConfirm = false
                        onClearCache()
                    }
                ) {
                    Text(
                        text = strings.settingsClearAction,
                        color = accentInk,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheConfirm = false }) {
                    Text(strings.customColorCancel)
                }
            }
        )
    }

    if (showClearHistoryConfirm && recentTasksCount > 0) {
        AlertDialog(
            onDismissRequest = { showClearHistoryConfirm = false },
            containerColor = omniColors.sheetCardBackground,
            shape = dialogShape,
            title = { Text(strings.v140.confirmClearHistoryTitle) },
            text = { Text(strings.v140.confirmClearHistoryDesc) },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showClearHistoryConfirm = false
                        onClearHistory()
                    }
                ) {
                    Text(
                        text = strings.settingsClearHistoryButton,
                        color = omniColors.dangerInk,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryConfirm = false }) {
                    Text(strings.customColorCancel)
                }
            }
        )
    }
}

/**
 * Offline device migration backup & restore section (zero INTERNET permission).
 */
@Composable
internal fun SettingsBackupAndRestoreRow(
    onOpenBackupExport: () -> Unit,
    onPickBackupImport: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current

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
                containerColor = omniColors.accentContainer,
                contentColor = omniColors.accentInk,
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

@Composable
internal fun SettingsPillActionButton(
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
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        modifier = modifier
            .omniMinTouchTarget()
            .defaultMinSize(minWidth = 84.dp, minHeight = 44.dp)
            .heightIn(min = 44.dp)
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
