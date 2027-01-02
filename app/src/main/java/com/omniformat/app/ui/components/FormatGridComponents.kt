package com.omniformat.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.UiCraftStrings

/**
 * Computes concentric inner tile corner radius that tracks the user's card corner-radius preference
 * smoothly across all 4 stops (12 / 16 / 22 / 28 dp).
 */
fun resolveAdaptiveTileCornerDp(cardCornerRadiusDp: Float, ratio: Float = 0.62f, minDp: Float = 7f, maxDp: Float = 18f): Float =
    (cardCornerRadiusDp * ratio).coerceIn(minDp, maxDp)

@Immutable
data class FormatTileMeta(
    val code: String,
    val tag: String
)

/**
 * Strategy-1 display mapping for 2A equal-width squircle format tiles:
 * uses compact canonical extension codes for long English names ("MD" + "Markdown", "PROP" + Config)
 * while pairing every format with a terse capability subtitle.
 */
fun formatTileMetaFor(format: FileFormat, craft: UiCraftStrings): FormatTileMeta = when (format) {
    // Long-name compact canonical code mapping (Strategy 1)
    FileFormat.MARKDOWN -> FormatTileMeta("MD", "Markdown")
    FileFormat.PROPERTIES -> FormatTileMeta("PROP", craft.tagConfig)

    // Image
    FileFormat.JPG -> FormatTileMeta(format.label, craft.tagUniversal)
    FileFormat.PNG -> FormatTileMeta(format.label, craft.tagLossless)
    FileFormat.WEBP -> FormatTileMeta(format.label, craft.tagCompact)
    FileFormat.HEIC, FileFormat.AVIF -> FormatTileMeta(format.label, craft.tagEfficient)
    FileFormat.BMP, FileFormat.TGA, FileFormat.PPM -> FormatTileMeta(format.label, craft.tagBitmap)
    FileFormat.ICO -> FormatTileMeta(format.label, craft.tagIcon)
    FileFormat.TIFF -> FormatTileMeta(format.label, craft.tagPrint)
    FileFormat.SVG -> FormatTileMeta(format.label, craft.tagVector)
    FileFormat.GIF, FileFormat.APNG -> FormatTileMeta(format.label, craft.tagAnimated)
    FileFormat.PSD, FileFormat.LIVP -> FormatTileMeta(format.label, craft.tagLossless)

    // Audio
    FileFormat.FLAC, FileFormat.WAV, FileFormat.AIFF, FileFormat.APE, FileFormat.WV, FileFormat.TTA ->
        FormatTileMeta(format.label, craft.tagLossless)
    FileFormat.MP3, FileFormat.AAC, FileFormat.M4A, FileFormat.AC3, FileFormat.WMA ->
        FormatTileMeta(format.label, craft.tagUniversal)
    FileFormat.OPUS, FileFormat.OGG, FileFormat.AMR ->
        FormatTileMeta(format.label, craft.tagCompact)

    // Video
    FileFormat.MP4, FileFormat.MOV, FileFormat.AVI, FileFormat.WMV, FileFormat.FLV, FileFormat.THREE_GP ->
        FormatTileMeta(format.label, craft.tagUniversal)
    FileFormat.MKV, FileFormat.WEBM, FileFormat.TS, FileFormat.OGV, FileFormat.VOB ->
        FormatTileMeta(format.label, craft.tagContainer)

    // Document
    FileFormat.PDF, FileFormat.OFD, FileFormat.TXT, FileFormat.RTF, FileFormat.ODT ->
        FormatTileMeta(format.label, craft.tagDocument)
    FileFormat.DOC, FileFormat.DOCX -> FormatTileMeta(format.label, craft.tagWord)
    FileFormat.XLS, FileFormat.XLSX, FileFormat.ODS -> FormatTileMeta(format.label, craft.tagSheet)
    FileFormat.PPT, FileFormat.PPTX, FileFormat.ODP -> FormatTileMeta(format.label, craft.tagSlide)
    FileFormat.HTML, FileFormat.MHTML -> FormatTileMeta(format.label, craft.tagWeb)
    FileFormat.EPUB, FileFormat.FB2, FileFormat.CBZ -> FormatTileMeta(format.label, craft.tagEbook)
    FileFormat.EML -> FormatTileMeta(format.label, craft.tagEmail)

    // Subtitle
    FileFormat.SRT, FileFormat.VTT, FileFormat.ASS, FileFormat.SSA, FileFormat.LRC, FileFormat.SBV, FileFormat.TTML ->
        FormatTileMeta(format.label, craft.tagSubtitle)

    // Data & Config
    FileFormat.YAML, FileFormat.TOML, FileFormat.INI ->
        FormatTileMeta(format.label, craft.tagConfig)
    FileFormat.JSON, FileFormat.JSONL, FileFormat.XML, FileFormat.CSV, FileFormat.TSV, FileFormat.VCF, FileFormat.ICS ->
        FormatTileMeta(format.label, craft.tagData)

    // Archive (TAR.GZ / TAR.BZ2 / TAR.XZ kept full and automatically get wider 3-col grid)
    FileFormat.ZIP, FileFormat.SEVEN_Z, FileFormat.RAR, FileFormat.TAR,
    FileFormat.GZ, FileFormat.TGZ, FileFormat.BZ2, FileFormat.TBZ2, FileFormat.XZ, FileFormat.TXZ ->
        FormatTileMeta(format.label, craft.tagArchive)

    // Font
    FileFormat.TTF, FileFormat.OTF -> FormatTileMeta(format.label, craft.tagLossless)
    FileFormat.WOFF, FileFormat.WOFF2 -> FormatTileMeta(format.label, craft.tagWeb)
    FileFormat.TTC -> FormatTileMeta(format.label, craft.tagContainer)
}

/**
 * Adaptive column count ensuring strictly equal-width grid geometry without cramped overflow:
 * - Any code longer than 5 chars (e.g. TAR.GZ / TAR.BZ2 / TAR.XZ / Extract action) switches to 3 cols (+33% width)
 * - Small 2-3 item lists use 2-3 balanced columns; 5-6 item lists use 3x2; 7+ short-code lists use 4-col grid.
 */
fun resolveFormatGridColumns(codes: List<String>): Int {
    if (codes.isEmpty()) return 4
    val hasLongCode = codes.any { it.length > 5 }
    return when {
        hasLongCode -> if (codes.size <= 2) codes.size.coerceAtLeast(2) else 3
        codes.size <= 3 -> codes.size.coerceAtLeast(2)
        codes.size in 5..6 -> 3
        else -> 4
    }
}

/**
 * Tiered single-line font sizing so codes never wrap or clip even under large accessibility font scales.
 */
fun resolveFormatCodeFontSp(code: String): Float = when {
    code.length <= 4 -> 14f
    code.length <= 6 -> 12.5f
    else -> 11f
}

@Immutable
data class FormatGridEntry(
    val id: String,
    val code: String,
    val tag: String,
    val selected: Boolean,
    val onClick: () -> Unit
)

/**
 * 2A Equal-Width Precision Squircle Format Grid:
 * Every tile has identical width and height regardless of text length; incomplete last rows
 * pad cleanly with weighted spacers so trailing tiles never stretch unevenly.
 */
@Composable
fun PrecisionFormatGrid(
    entries: List<FormatGridEntry>,
    modifier: Modifier = Modifier
) {
    if (entries.isEmpty()) return
    val isLargeFont = LocalDensity.current.fontScale >= 1.3f
    val columns = remember(entries, isLargeFont) {
        val base = resolveFormatGridColumns(entries.map { it.code })
        if (isLargeFont && base > 2) {
            minOf(base, if (entries.any { it.code.length > 5 }) 2 else 3)
        } else {
            base
        }
    }
    val rows = remember(entries, columns) { entries.chunked(columns) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowItems.forEach { entry ->
                    PrecisionFormatTile(
                        code = entry.code,
                        tag = entry.tag,
                        selected = entry.selected,
                        onClick = entry.onClick,
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(columns - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PrecisionFormatTile(
    code: String,
    tag: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fontSizeSp = remember(code) { resolveFormatCodeFontSp(code) }
    OmniSelectableTile(
        title = code,
        subtitle = tag,
        selected = selected,
        onClick = onClick,
        compact = false,
        minHeight = 62.dp,
        titleFontSizeSp = fontSizeSp,
        modifier = modifier
    )
}

/**
 * 2A Equal-Width Precision Squircle Option Tile for stackable image edit operations
 * (top minimal icon + centered concise label + top-right check badge when active).
 */
@Composable
fun PrecisionOptionTile(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OmniSelectableTile(
        title = label,
        topIcon = icon,
        selected = selected,
        onClick = onClick,
        minHeight = 64.dp,
        titleFontSizeSp = 11.5f,
        horizontalPaddingOverride = 6.dp,
        modifier = modifier
    )
}

/**
 * Convenience builder to convert a list of [FileFormat] targets (plus optional Archive Extract action)
 * into [FormatGridEntry] items for [PrecisionFormatGrid].
 */
@Composable
fun FormatTargetSelectorGrid(
    availableTargets: List<FileFormat>,
    selectedTarget: FileFormat?,
    onSelectTarget: (FileFormat) -> Unit,
    extractActionLabel: String? = null,
    extractActionSelected: Boolean = false,
    onSelectExtractAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalOmniStrings.current
    val visibleTargets = remember(availableTargets) {
        if (AppDistribution.hasRarSupport) {
            availableTargets
        } else {
            availableTargets.filterNot { it == FileFormat.RAR }
        }
    }
    val entries = remember(
        visibleTargets,
        selectedTarget,
        extractActionLabel,
        extractActionSelected,
        strings
    ) {
        buildList {
            if (extractActionLabel != null && onSelectExtractAction != null) {
                add(
                    FormatGridEntry(
                        id = "action_extract",
                        code = extractActionLabel,
                        tag = strings.uiCraft.tagExtract,
                        selected = extractActionSelected,
                        onClick = onSelectExtractAction
                    )
                )
            }
            visibleTargets.forEach { target ->
                val meta = formatTileMetaFor(target, strings.uiCraft)
                add(
                    FormatGridEntry(
                        id = target.id,
                        code = meta.code,
                        tag = meta.tag,
                        selected = !extractActionSelected && target == selectedTarget,
                        onClick = { onSelectTarget(target) }
                    )
                )
            }
        }
    }
    PrecisionFormatGrid(entries = entries, modifier = modifier)
}

@Immutable
data class SpecFormatCell(
    val code: String,
    val subTag: String? = null
)

/**
 * Normalizes raw display format tokens into compact canonical Strategy-1 spec cells
 * and separates any auxiliary prose notes (e.g. "* 任意文件打包", "+ SRT/VTT/ASS").
 */
fun splitSupportedInputSpecs(rawItems: List<String>): Pair<List<SpecFormatCell>, List<String>> {
    val cells = mutableListOf<SpecFormatCell>()
    val notes = mutableListOf<String>()
    rawItems.forEach { raw ->
        val trimmed = raw.trim()
        if (!AppDistribution.hasRarSupport && trimmed.equals("RAR", ignoreCase = true)) {
            return@forEach
        }
        when {
            trimmed.startsWith("*") || trimmed.startsWith("+") -> notes.add(trimmed)
            trimmed.equals("Markdown", ignoreCase = true) -> cells.add(SpecFormatCell("MD"))
            trimmed.equals("Properties", ignoreCase = true) -> cells.add(SpecFormatCell("PROP"))
            trimmed.contains("(") && trimmed.endsWith(")") -> {
                val base = trimmed.substringBefore("(").trim()
                val inner = trimmed.substringAfter("(").removeSuffix(")").trim()
                cells.add(SpecFormatCell(code = base, subTag = inner))
            }
            else -> cells.add(SpecFormatCell(trimmed))
        }
    }
    return cells to notes
}

/**
 * Adaptive equal-width column count for read-only architectural format specification grids:
 * - Long composite codes (> 5 chars, e.g. TAR.GZ / TAR.BZ2 / TAR.XZ) -> 3 equal columns
 * - Cells with cross-category sub-tags -> 4 equal columns
 * - Pure short codes (<= 5 chars) -> 5 equal columns
 */
fun resolveSpecGridColumns(cells: List<SpecFormatCell>): Int {
    if (cells.isEmpty()) return 5
    val hasLongCode = cells.any { it.code.length > 5 }
    val hasSubTag = cells.any { !it.subTag.isNullOrBlank() }
    return when {
        hasLongCode -> 3
        hasSubTag -> 4
        else -> 5
    }
}

/**
 * 1B Philatelic Letterpress Sheet Grid for read-only supported format specs
 * (used in Tool Workspace "Supported Inputs" and Tools "Supported Format Matrix").
 * Renders a single continuous editorial paper sheet subdivided into strictly equal-width cells
 * by zero-allocation dashed registration hairlines, eliminating repetitive isolated pill boxes.
 */
@Composable
fun CompactSpecFormatGrid(
    cells: List<SpecFormatCell>,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null
) {
    if (cells.isEmpty()) return
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val isLargeFont = LocalDensity.current.fontScale >= 1.3f
    val columns = remember(cells, isLargeFont) {
        val base = resolveSpecGridColumns(cells)
        if (isLargeFont) minOf(base, 3) else base
    }
    val hasAnySubTag = remember(cells) { cells.any { !it.subTag.isNullOrBlank() } }
    val cellHeight = when {
        isLargeFont && hasAnySubTag -> 56.dp
        isLargeFont -> 44.dp
        hasAnySubTag -> 44.dp
        else -> 34.dp
    }
    val sheetCornerDp = resolveAdaptiveTileCornerDp(
        omniColors.cardCornerRadiusDp,
        ratio = 0.56f,
        minDp = 10f,
        maxDp = 16f
    )
    val sheetShape = remember(sheetCornerDp) { squircleShape(sheetCornerDp) }

    val accentInk = omniColors.accentInk
    val sheetBg = if (highlighted) {
        omniColors.accentContainer
    } else {
        when {
            omniColors.isDuotoneTheme -> omniColors.secondaryCardBackground
            omniColors.isDark -> Color(0xFF21242D)
            else -> Color(0xFFFCFBF8)
        }
    }
    val sheetBorder = if (highlighted) {
        omniColors.accentOutline
    } else {
        when {
            omniColors.isDuotoneTheme -> omniColors.hairlineDivider
            omniColors.isDark -> Color.White.copy(alpha = 0.13f)
            else -> Color(0x22151C26)
        }
    }
    val dashLineColor = if (highlighted) {
        accentInk.copy(alpha = if (omniColors.isDark) 0.30f else 0.24f)
    } else {
        when {
            omniColors.isDuotoneTheme -> omniColors.hairlineDivider.copy(alpha = 0.85f)
            omniColors.isDark -> Color.White.copy(alpha = 0.11f)
            else -> Color(0x1C151C26)
        }
    }
    val codeColor = if (highlighted) accentInk else MaterialTheme.colorScheme.onSurface
    val subColor = if (highlighted) accentInk.copy(alpha = 0.78f) else MaterialTheme.colorScheme.onSurfaceVariant

    val needsFold = collapsible && cells.size > columns
    val isCollapsed = needsFold && !expanded
    val visibleCells = remember(cells, isCollapsed, columns) {
        if (isCollapsed) cells.take((columns - 1).coerceAtLeast(1)) else cells
    }
    val hiddenCount = (cells.size - visibleCells.size).coerceAtLeast(0)

    val displaySlots: List<SpecFormatCell?> = remember(visibleCells, needsFold, isCollapsed) {
        if (needsFold) {
            visibleCells + listOf(null) // null sentinel renders the "+N ▾" or "▴" toggle cell
        } else {
            visibleCells
        }
    }
    val rows = remember(displaySlots, columns) { displaySlots.chunked(columns) }
    val rowCount = rows.size

    val reducedMotion = rememberReducedMotion()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (reducedMotion) Modifier
                else Modifier.animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
            )
            .clip(sheetShape)
            .background(sheetBg)
            .border(0.8.dp, sheetBorder, sheetShape)
            .drawWithCache {
                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5.dp.toPx()))
                val strokePx = 0.75.dp.toPx()
                onDrawBehind {
                    val colW = size.width / columns.toFloat()
                    for (c in 1 until columns) {
                        val x = colW * c
                        drawLine(
                            color = dashLineColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = strokePx,
                            pathEffect = dashEffect
                        )
                    }
                    if (rowCount > 1) {
                        val rowH = size.height / rowCount.toFloat()
                        for (r in 1 until rowCount) {
                            val y = rowH * r
                            drawLine(
                                color = dashLineColor,
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = strokePx,
                                pathEffect = dashEffect
                            )
                        }
                    }
                }
            }
    ) {
        rows.forEach { rowSlots ->
            Row(modifier = Modifier.fillMaxWidth()) {
                rowSlots.forEach { slot ->
                    if (slot == null) {
                        val toggleInteraction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = cellHeight.coerceAtLeast(48.dp))
                                .background(omniColors.accentContainer)
                                .clickable(
                                    interactionSource = toggleInteraction,
                                    indication = null,
                                    role = Role.Button
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleExpanded?.invoke()
                                }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isCollapsed) {
                                Text(
                                    text = "+$hiddenCount",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum",
                                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                                    ),
                                    color = accentInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    softWrap = false
                                )
                                Icon(
                                    imageVector = OmniBrandIcons.ActionChevronDown,
                                    contentDescription = strings.uiCraft.expandFormats,
                                    tint = accentInk,
                                    modifier = Modifier.size(14.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = OmniBrandIcons.ActionChevronUp,
                                    contentDescription = strings.uiCraft.collapseFormats,
                                    tint = accentInk,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    } else {
                        val codeFontSp = when {
                            slot.code.length <= 4 -> 11.5f
                            slot.code.length <= 6 -> 10.8f
                            else -> 10f
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = cellHeight)
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = slot.code,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = codeFontSp.sp,
                                        lineHeight = (codeFontSp + 2.5f).sp,
                                        letterSpacing = if (slot.code.length >= 6) (-0.2).sp else 0.35.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum",
                                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                                    ),
                                    color = codeColor,
                                    maxLines = if (isLargeFont) 2 else 1,
                                    softWrap = isLargeFont,
                                    textAlign = TextAlign.Center,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!slot.subTag.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(1.5.dp))
                                    Text(
                                        text = slot.subTag,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 9.5.sp,
                                            lineHeight = 11.5.sp,
                                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                                        ),
                                        color = subColor,
                                        maxLines = if (isLargeFont) 2 else 1,
                                        softWrap = isLargeFont,
                                        textAlign = TextAlign.Center,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                repeat(columns - rowSlots.size) {
                    Spacer(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = cellHeight)
                    )
                }
            }
        }
    }
}

/**
 * Equal-width 4-column category selector grid (zero capsules, zero horizontal cut-off)
 * used in the Tools screen "Supported Formats Overview" matrix.
 */
@Composable
fun <T> PrecisionCategoryGrid(
    items: List<T>,
    selected: T,
    labelProvider: (T) -> String,
    onSelect: (T) -> Unit,
    columns: Int = 4,
    modifier: Modifier = Modifier
) {
    val isLargeFont = LocalDensity.current.fontScale >= 1.3f
    val effectiveColumns = remember(columns, isLargeFont) {
        if (isLargeFont) minOf(columns, 2) else columns
    }
    val rows = remember(items, effectiveColumns) { items.chunked(effectiveColumns) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                rowItems.forEach { item ->
                    val isSelected = item == selected
                    OmniSelectableTile(
                        title = labelProvider(item),
                        selected = isSelected,
                        onClick = { onSelect(item) },
                        compact = true,
                        minHeight = 48.dp,
                        titleFontSizeSp = 12f,
                        horizontalPaddingOverride = 4.dp,
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(effectiveColumns - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
