package com.omniformat.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.omniformat.app.data.engine.FileInspectionField
import com.omniformat.app.data.engine.FileInspectionReport
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.LocalAppLanguage
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.ui.theme.domainAccentFor
import com.omniformat.app.ui.theme.stringsForLanguage
import kotlinx.coroutines.delay

@Immutable
internal data class InspectionDialogCopy(
    val title: String,
    val emptyFields: String,
    val copySummary: String,
    val copied: String,
    val close: String,
    val formatLabel: String,
    val fileSizeLabel: String
)

internal fun inspectionDialogCopy(strings: OmniStrings): InspectionDialogCopy {
    val v140 = strings.v140
    return InspectionDialogCopy(
        title = v140.inspectionTitle,
        emptyFields = v140.inspectionEmptyFields,
        copySummary = v140.inspectionCopySummary,
        copied = v140.inspectionCopied,
        close = v140.inspectionClose,
        formatLabel = v140.inspectionFormatLabel,
        fileSizeLabel = v140.inspectionFileSizeLabel
    )
}

internal fun inspectionDialogCopy(language: AppLanguage): InspectionDialogCopy =
    inspectionDialogCopy(stringsForLanguage(language))

/**
 * Forwarding wrapper backed by `OmniStrings.v140.inspectionFieldLabels` for [FileInspectionField.labelKey].
 */
fun inspectionFieldLabel(labelKey: String, strings: OmniStrings): String =
    strings.v140.inspectionFieldLabels[labelKey] ?: fallbackFieldLabel(labelKey)

fun inspectionFieldLabel(labelKey: String, language: AppLanguage): String =
    inspectionFieldLabel(labelKey, stringsForLanguage(language))

fun inspectionFieldValue(field: FileInspectionField, strings: OmniStrings): String {
    val raw = field.value
    val v140 = strings.v140
    if (raw.startsWith("Blocked unsafe ")) {
        val part = raw.removePrefix("Blocked unsafe ").trim()
        if (part.isNotEmpty()) {
            return v140.inspectionUnsafeBlocked(part)
        }
    }
    return v140.inspectionValueLabels[raw] ?: raw
}

fun inspectionFieldValue(field: FileInspectionField, language: AppLanguage): String =
    inspectionFieldValue(field, stringsForLanguage(language))

private fun fallbackFieldLabel(labelKey: String): String =
    labelKey.split('_').filter { it.isNotBlank() }
        .joinToString(" ") { part -> part.replaceFirstChar { it.uppercaseChar() } }
        .ifBlank { labelKey }

fun formatInspectionSummary(report: FileInspectionReport, strings: OmniStrings): String {
    val copy = inspectionDialogCopy(strings)
    val lines = ArrayList<String>(report.fields.size + 3)
    lines += report.fileName
    lines += "${copy.formatLabel}: ${report.format.label}"
    lines += "${copy.fileSizeLabel}: ${UriCacheRepository.formatBytes(report.fileSizeBytes)}"
    for (field in report.fields) {
        lines += "${inspectionFieldLabel(field.labelKey, strings)}: ${inspectionFieldValue(field, strings)}"
    }
    return lines.joinToString("\n")
}

fun formatInspectionSummary(report: FileInspectionReport, language: AppLanguage): String =
    formatInspectionSummary(report, stringsForLanguage(language))

/**
 * Clean concentric-squircle inspection report dialog displaying file header,
 * tabular technical fields, and one-click summary copy.
 * Strictly uses [OmniBrandIcons] (zero Material icon imports) and introduces
 * zero third hues in Duotone theme mode.
 */
@Composable
fun FileInspectionDialog(
    report: FileInspectionReport,
    onDismiss: () -> Unit,
    onCopySummary: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val copy = remember(strings) { inspectionDialogCopy(strings) }
    val summaryText = remember(report, strings) { formatInspectionSummary(report, strings) }

    var copied by remember(report) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2000L)
            copied = false
        }
    }

    val outerShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp.coerceAtLeast(18f))
    }
    val innerShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.65f, minDp = 10f, maxDp = 18f))
    }
    val buttonShape = remember(omniColors.cardCornerRadiusDp) {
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
    val badgeBg = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        domainAccentFor(report.format.category, omniColors.isDark).container
    }
    val badgeFg = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        domainAccentFor(report.format.category, omniColors.isDark).content
    }
    val badgeBorder = if (omniColors.isDuotoneTheme) {
        omniColors.hairlineDivider
    } else {
        domainAccentFor(report.format.category, omniColors.isDark).border
    }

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
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header with category icon badge, file name, format/size meta, and close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(iconTileShape)
                            .background(badgeBg)
                            .border(0.7.dp, badgeBorder, iconTileShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = OmniBrandIcons.forCategory(report.format.category),
                            contentDescription = report.format.label,
                            tint = badgeFg,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = copy.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                        Text(
                            text = report.fileName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${report.format.label} · ${UriCacheRepository.formatBytes(report.fileSizeBytes)}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.omniMinTouchTarget()
                    ) {
                        Icon(
                            imageVector = OmniBrandIcons.ActionClose,
                            contentDescription = copy.close,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Hairline-divided key-value technical fields container
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(innerShape)
                        .background(omniColors.cardBackground)
                        .border(0.65.dp, omniColors.hairlineDivider, innerShape)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    if (report.fields.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = copy.emptyFields,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        report.fields.forEachIndexed { idx, field ->
                            val isWarning = field.labelKey == "security_warning"
                            val valueColor = when {
                                isWarning && omniColors.isDuotoneTheme -> accentColor
                                isWarning -> omniColors.warning
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = inspectionFieldLabel(field.labelKey, strings),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(0.42f)
                                )
                                Text(
                                    text = inspectionFieldValue(field, strings),
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    fontWeight = if (isWarning) FontWeight.SemiBold else FontWeight.Medium,
                                    color = valueColor,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.weight(0.58f)
                                )
                            }
                            if (idx < report.fields.lastIndex) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = omniColors.hairlineDivider
                                )
                            }
                        }
                    }
                }

                // Equal-width concentric squircle action buttons (zero variable-width pills)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val copyInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .liquidPressScale(copyInteraction, pressedScaleX = 0.96f, pressedScaleY = 0.96f)
                            .clip(buttonShape)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .border(
                                width = if (omniColors.isDuotoneTheme) 0.9.dp else 0.7.dp,
                                color = if (omniColors.isDuotoneTheme) accentColor else omniColors.hairlineDivider,
                                shape = buttonShape
                            )
                            .clickable(
                                interactionSource = copyInteraction,
                                indication = null,
                                role = Role.Button
                            ) {
                                val wrote = runCatching {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        ?: return@runCatching false
                                    cm.setPrimaryClip(ClipData.newPlainText(report.fileName, summaryText))
                                    true
                                }.getOrDefault(false)
                                if (wrote) {
                                    copied = true
                                }
                                onCopySummary?.invoke(summaryText)
                            }
                            .padding(vertical = 11.dp, horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (copied) OmniUiIcons.Check else OmniUiIcons.ContentCopy,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (copied) copy.copied else copy.copySummary,
                                style = MaterialTheme.typography.labelLarge,
                                color = accentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    val closeInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .liquidPressScale(closeInteraction, pressedScaleX = 0.96f, pressedScaleY = 0.96f)
                            .clip(buttonShape)
                            .background(omniColors.secondaryCardBackground)
                            .border(0.65.dp, omniColors.hairlineDivider, buttonShape)
                            .clickable(
                                interactionSource = closeInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = onDismiss
                            )
                            .padding(vertical = 11.dp, horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = copy.close,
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
