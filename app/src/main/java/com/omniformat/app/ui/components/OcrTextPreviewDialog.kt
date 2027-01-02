package com.omniformat.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.omniformat.app.ui.theme.LocalOmniColors

/**
 * Adaptive concentric-squircle OCR text preview dialog with a balanced 2x2 action grid
 * (Copy / Share / Save TXT / Save MD) and full-width Close button.
 * Strictly avoids Material icon imports and introduces zero third hues in Duotone theme mode.
 */
@Composable
fun OcrTextPreviewDialog(
    title: String,
    text: String?,
    isLoading: Boolean,
    isTruncated: Boolean,
    isExporting: Boolean,
    copyLabel: String,
    shareLabel: String,
    saveTxtLabel: String,
    saveMdLabel: String,
    closeLabel: String,
    truncatedNote: String,
    readFailedText: String,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onSaveTxt: (String) -> Unit,
    onSaveMd: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val outerShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp.coerceAtLeast(18f))
    }
    val innerShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.65f, minDp = 10f, maxDp = 18f))
    }
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f))
    }
    val iconTileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.52f, minDp = 9f, maxDp = 14f))
    }

    val accentColor = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.primary
    }
    val actionsEnabled = !isLoading && !isExporting && !text.isNullOrEmpty()
    val errorColor = if (omniColors.isDuotoneTheme) accentColor else MaterialTheme.colorScheme.error

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = outerShape,
            color = omniColors.sheetCardBackground,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(0.85.dp, omniColors.sheetBorderTop),
            tonalElevation = 0.dp,
            shadowElevation = 12.dp,
            modifier = Modifier
                .imePadding()
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = OmniBrandIcons.WfOcr,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (isExporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.2.dp,
                            color = accentColor
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.omniMinTouchTarget()
                    ) {
                        Icon(
                            imageVector = OmniBrandIcons.ActionClose,
                            contentDescription = closeLabel,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp)
                                .clip(innerShape)
                                .background(omniColors.cardBackground)
                                .border(0.65.dp, omniColors.hairlineDivider, innerShape),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp,
                                color = accentColor
                            )
                        }
                    }
                    text == null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp)
                                .clip(innerShape)
                                .background(omniColors.cardBackground)
                                .border(0.65.dp, omniColors.hairlineDivider, innerShape)
                                .padding(horizontal = 16.dp, vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = readFailedText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = errorColor,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    else -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 140.dp, max = 320.dp)
                                    .clip(innerShape)
                                    .background(omniColors.cardBackground)
                                    .border(0.65.dp, omniColors.hairlineDivider, innerShape)
                                    .verticalScroll(rememberScrollState())
                                    .padding(14.dp)
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            if (isTruncated) {
                                Text(
                                    text = truncatedNote,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Equal-width 2x2 concentric squircle action tiles (zero variable-width pills)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OcrActionTile(
                            label = copyLabel,
                            icon = OmniUiIcons.ContentCopy,
                            shape = tileShape,
                            enabled = actionsEnabled,
                            containerColor = if (actionsEnabled) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                omniColors.secondaryCardBackground.copy(alpha = 0.55f)
                            },
                            contentColor = if (actionsEnabled) {
                                accentColor
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.52f)
                            },
                            borderColor = if (actionsEnabled && omniColors.isDuotoneTheme) {
                                accentColor
                            } else {
                                omniColors.hairlineDivider
                            },
                            borderWidthDp = if (actionsEnabled && omniColors.isDuotoneTheme) 0.9f else 0.7f,
                            onClick = { text?.let(onCopy) },
                            modifier = Modifier.weight(1f)
                        )
                        OcrActionTile(
                            label = shareLabel,
                            icon = OmniUiIcons.Share,
                            shape = tileShape,
                            enabled = actionsEnabled,
                            containerColor = if (actionsEnabled) {
                                omniColors.secondaryCardBackground
                            } else {
                                omniColors.secondaryCardBackground.copy(alpha = 0.55f)
                            },
                            contentColor = if (actionsEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.52f)
                            },
                            borderColor = omniColors.hairlineDivider,
                            borderWidthDp = 0.65f,
                            onClick = { text?.let(onShare) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OcrActionTile(
                            label = saveTxtLabel,
                            icon = OmniBrandIcons.WfPdfText,
                            shape = tileShape,
                            enabled = actionsEnabled,
                            containerColor = if (actionsEnabled) {
                                omniColors.secondaryCardBackground
                            } else {
                                omniColors.secondaryCardBackground.copy(alpha = 0.55f)
                            },
                            contentColor = if (actionsEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.52f)
                            },
                            borderColor = omniColors.hairlineDivider,
                            borderWidthDp = 0.65f,
                            onClick = { text?.let(onSaveTxt) },
                            modifier = Modifier.weight(1f)
                        )
                        OcrActionTile(
                            label = saveMdLabel,
                            icon = OmniBrandIcons.DocumentSheet,
                            shape = tileShape,
                            enabled = actionsEnabled,
                            containerColor = if (actionsEnabled) {
                                omniColors.secondaryCardBackground
                            } else {
                                omniColors.secondaryCardBackground.copy(alpha = 0.55f)
                            },
                            contentColor = if (actionsEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.52f)
                            },
                            borderColor = omniColors.hairlineDivider,
                            borderWidthDp = 0.65f,
                            onClick = { text?.let(onSaveMd) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    val closeInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .liquidPressScale(closeInteraction, pressedScaleX = 0.97f, pressedScaleY = 0.96f)
                            .clip(tileShape)
                            .background(omniColors.cardBackground)
                            .border(0.65.dp, omniColors.hairlineDivider, tileShape)
                            .clickable(
                                interactionSource = closeInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = onDismiss
                            )
                            .padding(vertical = 11.dp, horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = closeLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OcrActionTile(
    label: String,
    icon: ImageVector,
    shape: Shape,
    enabled: Boolean,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color,
    borderWidthDp: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(
                if (enabled) {
                    Modifier.liquidPressScale(interaction, pressedScaleX = 0.96f, pressedScaleY = 0.96f)
                } else {
                    Modifier
                }
            )
            .clip(shape)
            .background(containerColor)
            .border(borderWidthDp.dp, borderColor, shape)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(vertical = 11.dp, horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
