package com.omniformat.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings

/**
 * Shared target-format section header supporting optional single locked-target badge,
 * optional trailing action (e.g. Save as Recipe), and optional contextual hint line.
 */
@Composable
fun TargetFormatHeaderRow(
    title: String? = null,
    lockedTarget: FileFormat? = null,
    hintText: String? = null,
    hintColor: Color = MaterialTheme.colorScheme.primary,
    hintStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val resolvedTitle = title ?: strings.configTargetFormat

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = if (trailingContent != null) Modifier.weight(1f) else Modifier
            ) {
                Text(
                    text = resolvedTitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (lockedTarget != null) {
                    val lockedShape = remember(omniColors.cardCornerRadiusDp) {
                        squircleShape(
                            resolveAdaptiveTileCornerDp(
                                omniColors.cardCornerRadiusDp,
                                ratio = 0.44f,
                                minDp = 7f,
                                maxDp = 12f
                            )
                        )
                    }
                    val lockedMeta = remember(lockedTarget, strings) {
                        formatTileMetaFor(lockedTarget, strings.uiCraft)
                    }
                    val lockedFg = omniColors.accentInk
                    val lockedBg = omniColors.accentContainer
                    Box(
                        modifier = Modifier
                            .clip(lockedShape)
                            .background(lockedBg)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "${lockedMeta.code} · ${lockedMeta.tag}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = lockedFg,
                            maxLines = 1
                        )
                    }
                }
            }
            if (trailingContent != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    content = trailingContent
                )
            }
        }
        if (!hintText.isNullOrEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = hintText,
                style = hintStyle,
                color = hintColor
            )
        }
    }
}

/**
 * Shared password input field for encrypted ZIP / 7Z packing and extraction.
 */
@Composable
fun ArchivePasswordInputField(
    password: String,
    onPasswordChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    showAes256Badge: Boolean = false,
    shape: Shape? = null
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val resolvedShape = shape ?: remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(
                omniColors.cardCornerRadiusDp,
                ratio = 0.62f,
                minDp = 8f,
                maxDp = 18f
            )
        )
    }
    val badgeAccent = omniColors.accentInk
    val focusManager = LocalFocusManager.current

    OutlinedTextField(
        value = password,
        onValueChange = onPasswordChange,
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        label = { Text(strings.archivePasswordLabel) },
        placeholder = { Text(strings.archivePasswordHint) },
        supportingText = if (showAes256Badge && password.isNotBlank()) {
            {
                Text(
                    text = strings.routeC.archiveAes256Badge,
                    color = badgeAccent,
                    fontWeight = FontWeight.SemiBold
                )
            }
        } else {
            null
        },
        shape = resolvedShape,
        modifier = modifier.fillMaxWidth()
    )
}

/**
 * Shared scanned-PDF OCR toggle plus conditional offline script selector.
 */
@Composable
fun ScannedPdfOcrSection(
    enabled: Boolean,
    selectedScript: OcrScript,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectScript: (OcrScript) -> Unit,
    modifier: Modifier = Modifier
) {
    if (!AppDistribution.hasOfflineOcr) return
    Column(modifier = modifier.fillMaxWidth()) {
        ScannedPdfOcrSwitchRow(
            checked = enabled,
            onCheckedChange = onToggleEnabled
        )
        if (enabled) {
            Spacer(modifier = Modifier.height(10.dp))
            OcrScriptSelectorRow(
                selected = selectedScript,
                onSelect = onSelectScript
            )
        }
    }
}

/**
 * Shared output filename input section with optional batch template token bar and live preview.
 */
@Composable
fun OutputFileNameSection(
    customOutputName: String,
    onCustomOutputNameChange: (String) -> Unit,
    isSingleOutputNameFlow: Boolean,
    sampleDisplayName: String? = null,
    previewTargetFormat: FileFormat? = null,
    totalCount: Int = 1,
    isExtractArchive: Boolean = false,
    shape: Shape? = null,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val resolvedShape = shape ?: remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(
                omniColors.cardCornerRadiusDp,
                ratio = 0.62f,
                minDp = 8f,
                maxDp = 18f
            )
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = strings.configCustomNameLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        val focusManager = LocalFocusManager.current
        OutlinedTextField(
            value = customOutputName,
            onValueChange = onCustomOutputNameChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            placeholder = {
                Text(
                    text = if (isSingleOutputNameFlow) {
                        strings.configCustomNameSingleHint
                    } else {
                        strings.workflowExtras.batchTemplateHint
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            shape = resolvedShape,
            modifier = Modifier.fillMaxWidth()
        )
        if (!isSingleOutputNameFlow &&
            totalCount > 1 &&
            previewTargetFormat != null &&
            sampleDisplayName != null
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            BatchNameTemplateBar(
                template = customOutputName,
                sampleDisplayName = sampleDisplayName,
                targetFormat = previewTargetFormat,
                totalCount = totalCount,
                isExtractArchive = isExtractArchive,
                onTemplateChange = onCustomOutputNameChange
            )
        }
    }
}
