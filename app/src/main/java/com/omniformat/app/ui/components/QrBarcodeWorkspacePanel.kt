package com.omniformat.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniformat.app.data.engine.BarcodeCodecEngine
import com.omniformat.app.domain.model.BarcodeFormatOption
import com.omniformat.app.domain.model.QrEccLevel
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * High-contrast foreground color presets guaranteed to scan reliably on a white matte.
 */
object BarcodeColorPresets {
    const val BLACK: Long = 0xFF000000L
    const val NAVY: Long = 0xFF0F2C59L
    const val FOREST: Long = 0xFF14532DL
    const val WINE: Long = 0xFF7F1D1DL
}

private val BARCODE_EXPORT_SIZES = listOf(512, 1024, 2048)

private fun barcodeFormatDisplayName(format: BarcodeFormatOption): String = when (format) {
    BarcodeFormatOption.QR_CODE -> "QR Code"
    BarcodeFormatOption.CODE_128 -> "Code 128"
    BarcodeFormatOption.EAN_13 -> "EAN-13"
    BarcodeFormatOption.PDF_417 -> "PDF417"
}

/**
 * Offline workspace panel for generating QR / Code 128 / EAN-13 / PDF417 codes
 * with live scannable preview, or displaying decoded results from imported images/PDFs.
 */
@Composable
fun QrBarcodeWorkspacePanel(
    decodeMode: Boolean,
    format: BarcodeFormatOption,
    payload: String,
    qrEcc: QrEccLevel,
    sizePx: Int,
    fgArgb: Long,
    bgArgb: Long = 0xFFFFFFFFL,
    hasStagedFile: Boolean = false,
    decodedText: String? = null,
    decodedFormat: String? = null,
    isDecoding: Boolean = false,
    onToggleDecodeMode: (Boolean) -> Unit,
    onSelectFormat: (BarcodeFormatOption) -> Unit,
    onUpdatePayload: (String) -> Unit,
    onSelectQrEcc: (QrEccLevel) -> Unit,
    onSelectSizePx: (Int) -> Unit,
    onSelectFgArgb: (Long) -> Unit,
    onCopyDecodedText: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val v140 = strings.v140

    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.64f, minDp = 10f, maxDp = 20f))
    }
    val fieldShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f))
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        LiquidGlassCapsuleSelector(
            options = listOf(false, true),
            selected = decodeMode,
            labelProvider = { isDecode ->
                if (isDecode) v140.barcodeModeScan else v140.barcodeModeGenerate
            },
            onSelect = onToggleDecodeMode
        )

        if (!decodeMode) {
            BarcodeGenerateSection(
                format = format,
                payload = payload,
                qrEcc = qrEcc,
                sizePx = sizePx,
                fgArgb = fgArgb,
                bgArgb = bgArgb,
                cardShape = cardShape,
                fieldShape = fieldShape,
                onSelectFormat = onSelectFormat,
                onUpdatePayload = onUpdatePayload,
                onSelectQrEcc = onSelectQrEcc,
                onSelectSizePx = onSelectSizePx,
                onSelectFgArgb = onSelectFgArgb
            )
        } else {
            BarcodeScanResultSection(
                hasStagedFile = hasStagedFile,
                decodedText = decodedText,
                decodedFormat = decodedFormat,
                isDecoding = isDecoding,
                cardShape = cardShape,
                buttonShape = fieldShape,
                onCopyDecodedText = onCopyDecodedText
            )
        }
    }
}

@Composable
private fun BarcodeGenerateSection(
    format: BarcodeFormatOption,
    payload: String,
    qrEcc: QrEccLevel,
    sizePx: Int,
    fgArgb: Long,
    bgArgb: Long,
    cardShape: androidx.compose.ui.graphics.Shape,
    fieldShape: androidx.compose.ui.graphics.Shape,
    onSelectFormat: (BarcodeFormatOption) -> Unit,
    onUpdatePayload: (String) -> Unit,
    onSelectQrEcc: (QrEccLevel) -> Unit,
    onSelectSizePx: (Int) -> Unit,
    onSelectFgArgb: (Long) -> Unit
) {
    val omniColors = LocalOmniColors.current
    val v140 = LocalOmniStrings.current.v140
    val focusManager = LocalFocusManager.current

    val hasInput = payload.isNotEmpty()
    val isValidPayload = remember(payload, format, qrEcc) {
        BarcodeCodecEngine.validatePayload(payload, format, qrEcc)
    }
    val showPayloadError = hasInput && !isValidPayload
    val errorText = if (format == BarcodeFormatOption.EAN_13) {
        v140.barcodeInvalidEan13
    } else {
        v140.barcodeInvalidPayload
    }

    // 1. Format selector (2x2 balanced grid for readable names in all locales)
    Text(
        text = v140.barcodeFormatLabel,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.omniHeading()
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val formatRows = remember { BarcodeFormatOption.entries.chunked(2) }
        formatRows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowItems.forEach { option ->
                    OmniSelectableTile(
                        title = barcodeFormatDisplayName(option),
                        selected = format == option,
                        onClick = { onSelectFormat(option) },
                        compact = true,
                        minHeight = 48.dp,
                        titleFontSizeSp = 13f,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    // 2. Payload input with inline format validation
    val isSingleLine = format == BarcodeFormatOption.EAN_13 || format == BarcodeFormatOption.CODE_128
    OutlinedTextField(
        value = payload,
        onValueChange = onUpdatePayload,
        singleLine = isSingleLine,
        maxLines = if (isSingleLine) 1 else 4,
        isError = showPayloadError,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (format == BarcodeFormatOption.EAN_13) {
                KeyboardType.Number
            } else {
                KeyboardType.Text
            },
            imeAction = if (isSingleLine) ImeAction.Done else ImeAction.Default
        ),
        keyboardActions = KeyboardActions(
            onDone = { focusManager.clearFocus() }
        ),
        label = { Text(v140.barcodePayloadLabel) },
        placeholder = { Text(v140.barcodePayloadHint) },
        supportingText = if (showPayloadError) {
            {
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = omniColors.dangerInk
                )
            }
        } else {
            null
        },
        shape = fieldShape,
        modifier = Modifier.fillMaxWidth()
    )

    // 3. QR Error Correction Level (visible only for QR_CODE)
    if (format == BarcodeFormatOption.QR_CODE) {
        Text(
            text = v140.barcodeEccLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.omniHeading()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QrEccLevel.entries.forEach { level ->
                OmniSelectableTile(
                    title = level.name,
                    selected = qrEcc == level,
                    onClick = { onSelectQrEcc(level) },
                    compact = true,
                    minHeight = 48.dp,
                    titleFontSizeSp = 13f,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    // 4. Output size selector
    Text(
        text = v140.barcodeSizeLabel,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.omniHeading()
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        BARCODE_EXPORT_SIZES.forEach { px ->
            OmniSelectableTile(
                title = "$px px",
                selected = sizePx == px,
                onClick = { onSelectSizePx(px) },
                compact = true,
                minHeight = 48.dp,
                titleFontSizeSp = 13f,
                modifier = Modifier.weight(1f)
            )
        }
    }

    // 5. High-contrast foreground ink presets (2x2 grid prevents label clipping across languages)
    Text(
        text = v140.barcodeColorLabel,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.omniHeading()
    )
    val colorOptions = remember(v140) {
        listOf(
            BarcodeColorPresets.BLACK to v140.barcodeColorBlack,
            BarcodeColorPresets.NAVY to v140.barcodeColorNavy,
            BarcodeColorPresets.FOREST to v140.barcodeColorForest,
            BarcodeColorPresets.WINE to v140.barcodeColorWine
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        colorOptions.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowItems.forEach { (argb, label) ->
                    val isSelected = (fgArgb and 0xFFFFFFL) == (argb and 0xFFFFFFL)
                    OmniSelectableTile(
                        title = label,
                        selected = isSelected,
                        onClick = { onSelectFgArgb(argb) },
                        topColorSwatch = Color(0xFF000000L or (argb and 0xFFFFFFL)),
                        minHeight = 58.dp,
                        titleFontSizeSp = 12.5f,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    // 6. Live scannable preview card with pure white matte backing
    Text(
        text = v140.barcodePreviewLabel,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.omniHeading()
    )

    val previewState by produceState<BarcodePreviewState>(
        initialValue = BarcodePreviewState.Loading,
        key1 = Triple(payload, format, qrEcc),
        key2 = Triple(fgArgb, bgArgb, isValidPayload)
    ) {
        if (!isValidPayload) {
            value = BarcodePreviewState.Failed
            return@produceState
        }
        value = BarcodePreviewState.Loading
        value = withContext(Dispatchers.IO) {
            val (w, h) = BarcodeCodecEngine.recommendedDimensions(format, 480)
            runCatching {
                val matrix = BarcodeCodecEngine.encodeToBitMatrix(payload, format, qrEcc, w, h)
                BarcodePreviewState.Ready(BarcodeCodecEngine.bitMatrixToBitmap(matrix, fgArgb, bgArgb).asImageBitmap())
            }.getOrElse { BarcodePreviewState.Failed }
        }
    }

    val normalizedEan13 = remember(payload, format, isValidPayload) {
        if (format == BarcodeFormatOption.EAN_13 && isValidPayload) {
            runCatching { BarcodeCodecEngine.normalizeEan13(payload) }.getOrNull()
        } else {
            null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(Color.White)
            .border(0.75.dp, omniColors.hairlineDivider, cardShape)
            .padding(horizontal = 20.dp, vertical = 22.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            !hasInput -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 18.dp)
                ) {
                    Icon(
                        imageVector = OmniBrandIcons.WfQrBarcode,
                        contentDescription = null,
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = v140.barcodePayloadHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF64748B),
                        textAlign = TextAlign.Center
                    )
                }
            }

            !isValidPayload || previewState is BarcodePreviewState.Failed -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 18.dp)
                ) {
                    Icon(
                        imageVector = OmniUiIcons.ErrorOutline,
                        contentDescription = null,
                        tint = Color(0xFFB91C1C),
                        modifier = Modifier.size(32.dp)
                    )
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF991B1B),
                        textAlign = TextAlign.Center
                    )
                }
            }

            previewState is BarcodePreviewState.Ready -> {
                val bmp = (previewState as BarcodePreviewState.Ready).bitmap
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val imageModifier = if (format == BarcodeFormatOption.QR_CODE) {
                        Modifier
                            .fillMaxWidth(0.68f)
                            .aspectRatio(1f)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 110.dp, max = 176.dp)
                    }
                    Image(
                        bitmap = bmp,
                        contentDescription = "${barcodeFormatDisplayName(format)} ${v140.barcodePreviewLabel}",
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.None,
                        modifier = imageModifier
                    )
                    if (normalizedEan13 != null) {
                        Text(
                            text = normalizedEan13,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFamily = FontFamily.Monospace,
                                fontFeatureSettings = "tnum"
                            ),
                            color = Color(0xFF1E293B),
                            maxLines = 1
                        )
                    }
                }
            }

            else -> {
                CircularProgressIndicator(
                    color = Color(0xFF334155),
                    strokeWidth = 2.5.dp,
                    modifier = Modifier
                        .padding(vertical = 24.dp)
                        .size(28.dp)
                )
            }
        }
    }
}

private sealed interface BarcodePreviewState {
    data object Loading : BarcodePreviewState
    data class Ready(val bitmap: ImageBitmap) : BarcodePreviewState
    data object Failed : BarcodePreviewState
}

@Composable
private fun BarcodeScanResultSection(
    hasStagedFile: Boolean,
    decodedText: String?,
    decodedFormat: String?,
    isDecoding: Boolean,
    cardShape: androidx.compose.ui.graphics.Shape,
    buttonShape: androidx.compose.ui.graphics.Shape,
    onCopyDecodedText: ((String) -> Unit)?
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val omniColors = LocalOmniColors.current
    val v140 = LocalOmniStrings.current.v140
    val focusManager = LocalFocusManager.current
    val accentInk = omniColors.accentInk

    var copied by remember(decodedText) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2000L)
            copied = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.72f else 0.85f))
            .border(0.67.dp, omniColors.hairlineDivider, cardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when {
            isDecoding -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        color = accentInk,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = v140.barcodeScanResultTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            !decodedText.isNullOrBlank() -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = v140.barcodeScanResultTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.omniHeading()
                    )
                    if (!decodedFormat.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(omniColors.accentContainer)
                                .border(0.5.dp, omniColors.hairlineDivider, CircleShape)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = decodedFormat,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = accentInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(buttonShape)
                        .background(omniColors.cardBackground)
                        .border(0.6.dp, omniColors.hairlineDivider, buttonShape)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    SelectionContainer {
                        Text(
                            text = decodedText,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                val copyInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .omniMinTouchTarget()
                        .heightIn(min = 48.dp)
                        .liquidPressScale(copyInteraction, pressedScaleX = 0.97f, pressedScaleY = 0.97f)
                        .clip(buttonShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .border(
                            width = if (omniColors.isDuotoneTheme) 0.9.dp else 0.7.dp,
                            color = if (omniColors.isDuotoneTheme) accentInk else omniColors.hairlineDivider,
                            shape = buttonShape
                        )
                        .clickable(
                            interactionSource = copyInteraction,
                            indication = null,
                            role = Role.Button
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val wrote = runCatching {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    ?: return@runCatching false
                                cm.setPrimaryClip(
                                    ClipData.newPlainText(decodedFormat ?: v140.barcodeScanResultTitle, decodedText)
                                )
                                true
                            }.getOrDefault(false)
                            if (wrote) {
                                copied = true
                            }
                            onCopyDecodedText?.invoke(decodedText)
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = if (copied) OmniUiIcons.Check else OmniUiIcons.ContentCopy,
                            contentDescription = null,
                            tint = accentInk,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (copied) v140.inspectionCopied else v140.barcodeScanCopyAction,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = accentInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            hasStagedFile -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = OmniUiIcons.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = v140.barcodeScanNotFound,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = OmniBrandIcons.WfQrBarcode,
                        contentDescription = null,
                        tint = accentInk,
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = v140.barcodeScanEmptyHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
