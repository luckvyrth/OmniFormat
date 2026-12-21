package com.omniformat.app.data.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin OCR geometry models and layout reconstruction engine (100% JVM-testable).
 *
 * Reconstructs natural reading order (distinguishing genuine 2-column prose from multi-column
 * tables/invoices), detects aligned multi-row tabular regions (exporting native Word tables &
 * GFM Markdown tables), groups visual lines into headings, numbered/bulleted lists, centered
 * titles, and paragraphs with smart CJK vs Latin line joining.
 */
object OcrLayoutBuilder {

    data class OcrWord(
        val text: String,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    )

    data class OcrLine(
        val text: String,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val angle: Float = 0f,
        val elements: List<OcrWord> = emptyList()
    ) {
        val width: Float get() = (right - left).coerceAtLeast(1f)
        val height: Float get() = (bottom - top).coerceAtLeast(1f)
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    data class OcrPageResult(
        val pageIndex: Int,
        val widthPx: Int,
        val heightPx: Int,
        val lines: List<OcrLine>,
        val detectedRotationDegrees: Int = 0,
        val stripHalfWidthKatakana: Boolean = true
    )

    internal enum class ReconstructedKind {
        HEADING,
        LIST_ITEM,
        PARAGRAPH,
        TABLE
    }

    internal data class ReconstructedBlock(
        val kind: ReconstructedKind,
        val text: String = "",
        val headingLevel: Int = 0,
        val listMarker: String? = null,
        val alignment: Int = 0, // 0 = left, 1 = center, 2 = right
        val estimatedFontSizePt: Float? = null,
        val firstLineIndent: Boolean = false,
        val tableRows: List<List<String>> = emptyList()
    )

    private data class VisualRow(
        val top: Float,
        val bottom: Float,
        val cells: List<OcrLine>
    )

    private val NUMBERED_LIST_REGEX = Regex(
        """^((?:\d{1,3}[.、．)）])|(?:[（(]\d{1,3}[)）])|(?:[一二三四五六七八九十]+[、.．])|(?:[•·●▪◦\-*]))\s*(.+)$"""
    )
    private val CN_CHAPTER_HEADING_REGEX = Regex(
        """^(第[零〇一二两三四五六七八九十百0-9]+[章节条款回部分]|[一二三四五六七八九十]+、|\d+(?:\.\d+){0,2}\s+\S).*"""
    )
    private val SENTENCE_END_CHARS = setOf('。', '！', '？', '!', '?', '；', ';', '”', '’', '.', '…', '：', ':')

    /**
     * Cleans OCR-hallucinated half-width Katakana artifacts (`U+FF66..U+FF9D`, disabled when
     * recognizing Japanese) and invalid XML control chars while preserving genuine CJK, Kana,
     * Hangul, Latin, and punctuation.
     */
    fun sanitizeOcrLineText(raw: String, stripHalfWidthKatakana: Boolean = true): String {
        val xmlSafe = DocumentConverter.sanitizeXmlText(raw)
        if (xmlSafe.isEmpty()) return ""
        if (!stripHalfWidthKatakana) return xmlSafe.trim()
        val sb = StringBuilder(xmlSafe.length)
        for (ch in xmlSafe) {
            val code = ch.code
            // Half-width Katakana never appears in Chinese/Korean/English documents and is a common stroke artifact
            if (code in 0xFF66..0xFF9D) continue
            sb.append(ch)
        }
        return sb.toString().trim()
    }

    /**
     * Sorts raw OCR lines into natural reading order:
     * - Detects genuine 2-column prose regions (clear central vertical gutter with >= 3 wide prose
     *   lines on each side, without misclassifying narrow key-value/invoice tables as 2-column prose)
     *   and reads full-width/centered headers -> left column -> right column -> footers.
     * - Merges fragments that clearly sit on the same horizontal visual row with small inline gaps.
     */
    fun sortLinesInReadingOrder(
        rawLines: List<OcrLine>,
        pageWidthPx: Int,
        stripHalfWidthKatakana: Boolean = true
    ): List<OcrLine> {
        val valid = rawLines.mapNotNull { line ->
            val cleaned = sanitizeOcrLineText(line.text, stripHalfWidthKatakana)
            if (cleaned.isEmpty()) null else line.copy(text = cleaned)
        }
        if (valid.size <= 1) return valid
        val pageW = pageWidthPx.toFloat().coerceAtLeast(valid.maxOf { it.right })

        val medianH = computeMedianHeight(valid)
        val rowSorted = mergeSameRowFragments(valid, medianH, pageW)
        if (rowSorted.size < 6) return rowSorted

        // Check for a clear 2-column prose split around page horizontal center (46%..54% of width)
        val splitX = detectTwoColumnProseSplitX(rowSorted, pageW) ?: return rowSorted

        val spanning = mutableListOf<OcrLine>()
        val leftCol = mutableListOf<OcrLine>()
        val rightCol = mutableListOf<OcrLine>()

        for (line in rowSorted) {
            val crossesSplit = line.left < splitX - pageW * 0.02f && line.right > splitX + pageW * 0.02f
            val isWide = line.width > pageW * 0.54f
            when {
                crossesSplit || isWide -> spanning += line
                line.centerX < splitX -> leftCol += line
                else -> rightCol += line
            }
        }

        if (leftCol.size < 3 || rightCol.size < 3) return rowSorted

        val colTopY = min(leftCol.minOf { it.top }, rightCol.minOf { it.top })
        val colBottomY = max(leftCol.maxOf { it.bottom }, rightCol.maxOf { it.bottom })

        val topSpan = spanning.filter { it.centerY < colTopY }.sortedWith(compareBy({ it.top }, { it.left }))
        val midSpan = spanning.filter { it.centerY in colTopY..colBottomY }.sortedWith(compareBy({ it.top }, { it.left }))
        val bottomSpan = spanning.filter { it.centerY > colBottomY }.sortedWith(compareBy({ it.top }, { it.left }))

        // If too many spanning lines interrupt the middle of columns, fall back to standard top-to-bottom order
        if (midSpan.size > 2) return rowSorted

        val orderedLeft = leftCol.sortedWith(compareBy({ it.top }, { it.left }))
        val orderedRight = rightCol.sortedWith(compareBy({ it.top }, { it.left }))

        return buildList(rowSorted.size) {
            addAll(topSpan)
            addAll(orderedLeft)
            addAll(midSpan)
            addAll(orderedRight)
            addAll(bottomSpan)
        }
    }

    private fun detectTwoColumnProseSplitX(lines: List<OcrLine>, pageW: Float): Float? {
        if (pageW <= 100f) return null
        val candidateX = listOf(0.46f, 0.48f, 0.50f, 0.52f, 0.54f).map { pageW * it }
        val gutterHalf = pageW * 0.015f

        var bestSplit: Float? = null
        var bestScore = 0
        for (x in candidateX) {
            val leftLines = mutableListOf<OcrLine>()
            val rightLines = mutableListOf<OcrLine>()
            var crossNarrowCount = 0
            for (line in lines) {
                if (line.width > pageW * 0.55f) continue // header/title/footer spanning both columns
                when {
                    line.right <= x + gutterHalf -> leftLines += line
                    line.left >= x - gutterHalf -> rightLines += line
                    else -> crossNarrowCount++
                }
            }
            val leftCount = leftLines.size
            val rightCount = rightLines.size
            if (leftCount >= 3 && rightCount >= 3 && crossNarrowCount <= 2 && crossNarrowCount < min(leftCount, rightCount)) {
                // Distinguish 2-column prose (substantial line widths/lengths on BOTH columns) from
                // 2-column invoices/tables (where right column has short numeric/unit values like "¥88.00" or "2台").
                val avgLeftW = leftLines.map { it.width }.average().toFloat()
                val avgRightW = rightLines.map { it.width }.average().toFloat()
                val avgLeftChars = leftLines.map { it.text.length }.average()
                val avgRightChars = rightLines.map { it.text.length }.average()
                val rightMostlyShortNumeric = rightLines.count { looksLikeShortTableValue(it.text) } * 2 >= rightCount
                val looksLikeProse = !rightMostlyShortNumeric &&
                    ((avgLeftW >= pageW * 0.22f && avgRightW >= pageW * 0.22f) ||
                        (avgLeftChars >= 7.0 && avgRightChars >= 7.0))
                if (!looksLikeProse) continue

                val balance = min(leftCount, rightCount) * 2 - crossNarrowCount * 2
                if (balance > bestScore) {
                    bestScore = balance
                    bestSplit = x
                }
            }
        }
        return bestSplit
    }

    private fun looksLikeShortTableValue(text: String): Boolean {
        val t = text.trim()
        if (t.length <= 4) return true
        return t.length <= 12 && Regex("""^[¥$€￥]?\s*\d[\d,.\s/%元台件个套张本kgmML]*$""").matches(t)
    }

    /**
     * Sorts lines visually top-to-bottom and left-to-right; merges horizontally adjacent fragments
     * on the exact same row ONLY when the gap is small (preserving 2-column & table separation).
     */
    private fun mergeSameRowFragments(
        lines: List<OcrLine>,
        medianH: Float,
        pageW: Float
    ): List<OcrLine> {
        val sorted = lines.sortedWith(compareBy({ it.top }, { it.left }))
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (line in sorted) {
            val matchingRow = rows.lastOrNull { row ->
                val ref = row.first()
                val overlap = min(ref.bottom, line.bottom) - max(ref.top, line.top)
                val minH = min(ref.height, line.height).coerceAtLeast(1f)
                overlap >= minH * 0.45f && abs(ref.centerY - line.centerY) <= medianH * 0.55f
            }
            if (matchingRow != null) {
                matchingRow += line
            } else {
                rows += mutableListOf(line)
            }
        }

        val out = mutableListOf<OcrLine>()
        val maxInlineMergeGap = max(medianH * 1.4f, pageW * 0.035f)
        for (row in rows) {
            row.sortBy { it.left }
            var current = row.first()
            for (i in 1 until row.size) {
                val next = row[i]
                val gap = next.left - current.right
                if (gap <= maxInlineMergeGap) {
                    val joinedText = joinHorizontalTokens(current.text, next.text, gap, medianH)
                    current = OcrLine(
                        text = joinedText,
                        left = min(current.left, next.left),
                        top = min(current.top, next.top),
                        right = max(current.right, next.right),
                        bottom = max(current.bottom, next.bottom),
                        angle = current.angle,
                        elements = current.elements + next.elements
                    )
                } else {
                    out += current
                    current = next
                }
            }
            out += current
        }
        return out
    }

    private fun joinHorizontalTokens(leftText: String, rightText: String, gapPx: Float, medianH: Float): String {
        val l = leftText.trimEnd()
        val r = rightText.trimStart()
        if (l.isEmpty()) return r
        if (r.isEmpty()) return l
        val needSpace = gapPx > medianH * 0.35f || (!isCjkChar(l.last()) && !isCjkChar(r.first()))
        return if (needSpace) "$l $r" else "$l$r"
    }

    /**
     * Groups already-reading-ordered lines into visual horizontal rows without re-sorting across
     * column jumps (so 2-column prose stays separated while genuine multi-column table rows group).
     */
    private fun groupAdjacentVisualRows(ordered: List<OcrLine>, medianH: Float): List<VisualRow> {
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (line in ordered) {
            val prevRow = rows.lastOrNull()
            if (prevRow != null) {
                val ref = prevRow.last()
                val overlap = min(ref.bottom, line.bottom) - max(ref.top, line.top)
                val minH = min(ref.height, line.height).coerceAtLeast(1f)
                val isSameRowRight = overlap >= minH * 0.45f &&
                    abs(ref.centerY - line.centerY) <= medianH * 0.65f &&
                    line.left >= ref.right - medianH * 0.25f
                if (isSameRowRight) {
                    prevRow += line
                    continue
                }
            }
            rows += mutableListOf(line)
        }
        return rows.map { cells ->
            VisualRow(
                top = cells.minOf { it.top },
                bottom = cells.maxOf { it.bottom },
                cells = cells
            )
        }
    }

    /**
     * Attempts to build a normalized multi-column table from consecutive multi-cell visual rows.
     * Clusters cell horizontal anchors into `K` (2..8) columns and verifies clean alignment so
     * regular prose is never falsely converted into a table.
     */
    private fun tryBuildAlignedTable(
        rows: List<VisualRow>,
        pageW: Float,
        medianH: Float
    ): List<List<String>>? {
        if (rows.size < 2) return null
        val maxCols = rows.maxOf { it.cells.size }
        if (maxCols !in 2..8) return null

        // Build column clusters from all cell horizontal bounds
        val anchors = mutableListOf<Pair<Float, Float>>() // (minLeft, maxRight) per column
        val allCells = rows.flatMap { it.cells }.sortedBy { it.left }
        val colMergeTol = max(medianH * 0.8f, pageW * 0.025f)

        for (cell in allCells) {
            val matchIdx = anchors.indexOfFirst { (cLeft, cRight) ->
                val overlap = min(cRight, cell.right) - max(cLeft, cell.left)
                overlap > -colMergeTol && abs(cLeft - cell.left) <= max(pageW * 0.14f, medianH * 4f)
            }
            if (matchIdx >= 0) {
                val (cLeft, cRight) = anchors[matchIdx]
                anchors[matchIdx] = min(cLeft, cell.left) to max(cRight, cell.right)
            } else {
                anchors += cell.left to cell.right
            }
        }
        anchors.sortBy { it.first }

        // If clustering collapsed into < 2 columns or exploded into > 8 columns, not a structured table
        if (anchors.size !in 2..8) return null
        val colCount = anchors.size

        val normalizedRows = mutableListOf<List<String>>()
        var multiColRowCount = 0
        for (row in rows) {
            val gridRow = MutableList(colCount) { "" }
            for (cell in row.cells) {
                // Assign cell to the column with maximum horizontal overlap (or nearest left anchor)
                var bestCol = 0
                var bestScore = Float.NEGATIVE_INFINITY
                for (cIdx in anchors.indices) {
                    val (cLeft, cRight) = anchors[cIdx]
                    val overlap = min(cRight, cell.right) - max(cLeft, cell.left)
                    val score = if (overlap > 0f) overlap else -abs(cell.left - cLeft)
                    if (score > bestScore) {
                        bestScore = score
                        bestCol = cIdx
                    }
                }
                gridRow[bestCol] = if (gridRow[bestCol].isEmpty()) {
                    cell.text.trim()
                } else {
                    "${gridRow[bestCol]} ${cell.text.trim()}"
                }
            }
            if (gridRow.count { it.isNotEmpty() } >= 2) multiColRowCount++
            normalizedRows += gridRow
        }
        // Require at least 2 genuine multi-column rows and >= 75% multi-column density
        if (multiColRowCount < 2 || multiColRowCount * 4 < normalizedRows.size * 3) return null
        return normalizedRows
    }

    internal fun reconstructPageBlocks(page: OcrPageResult): List<ReconstructedBlock> {
        val ordered = sortLinesInReadingOrder(page.lines, page.widthPx, page.stripHalfWidthKatakana)
        if (ordered.isEmpty()) return emptyList()

        val pageW = page.widthPx.toFloat().coerceAtLeast(ordered.maxOf { it.right })
        val medianH = computeMedianHeight(ordered)
        val contentLeft = ordered.map { it.left }.sorted().let { it[(it.size * 0.15f).toInt().coerceIn(0, it.lastIndex)] }
        val contentRight = ordered.map { it.right }.sorted().let { it[(it.size * 0.85f).toInt().coerceIn(0, it.lastIndex)] }
        val contentWidth = (contentRight - contentLeft).coerceAtLeast(pageW * 0.35f)

        val visualRows = groupAdjacentVisualRows(ordered, medianH)
        val blocks = mutableListOf<ReconstructedBlock>()
        val paraLines = mutableListOf<OcrLine>()

        fun estimateFontPt(lineHeightPx: Float): Float {
            if (medianH <= 0f) return 11f
            return (11f * (lineHeightPx / medianH)).coerceIn(8.5f, 28f)
        }

        fun detectAlignment(line: OcrLine): Int {
            val leftMargin = line.left
            val rightMargin = (pageW - line.right).coerceAtLeast(0f)
            val widthRatio = line.width / pageW
            if (widthRatio < 0.72f) {
                val centerOffset = abs(line.centerX - pageW * 0.5f)
                if (centerOffset <= pageW * 0.06f && abs(leftMargin - rightMargin) <= pageW * 0.10f) {
                    return 1 // center
                }
                if (leftMargin > pageW * 0.45f && rightMargin < pageW * 0.16f) {
                    return 2 // right
                }
            }
            return 0
        }

        fun flushParagraph() {
            if (paraLines.isEmpty()) return
            val mergedText = joinVisualParagraphLines(paraLines, medianH)
            if (mergedText.isNotBlank()) {
                val first = paraLines.first()
                val indented = first.left - contentLeft >= medianH * 1.15f &&
                    (paraLines.size == 1 || paraLines.drop(1).any { it.left < first.left - medianH * 0.6f })
                val align = if (paraLines.size == 1) detectAlignment(first) else 0
                val avgH = paraLines.map { it.height }.average().toFloat()
                blocks += ReconstructedBlock(
                    kind = ReconstructedKind.PARAGRAPH,
                    text = mergedText,
                    alignment = align,
                    estimatedFontSizePt = estimateFontPt(avgH),
                    firstLineIndent = indented && align == 0
                )
            }
            paraLines.clear()
        }

        var rowIdx = 0
        while (rowIdx < visualRows.size) {
            val row = visualRows[rowIdx]

            // Detect consecutive multi-cell rows that form a structured table / invoice / schedule
            if (row.cells.size >= 2) {
                var endRow = rowIdx
                while (endRow + 1 < visualRows.size) {
                    val nextRow = visualRows[endRow + 1]
                    val gap = nextRow.top - visualRows[endRow].bottom
                    if (nextRow.cells.size >= 2 && gap in (-medianH * 0.5f)..(medianH * 3.2f)) {
                        endRow++
                    } else {
                        break
                    }
                }
                if (endRow > rowIdx) {
                    val candidateRows = visualRows.subList(rowIdx, endRow + 1)
                    val tableGrid = tryBuildAlignedTable(candidateRows, pageW, medianH)
                    if (tableGrid != null) {
                        flushParagraph()
                        blocks += ReconstructedBlock(
                            kind = ReconstructedKind.TABLE,
                            tableRows = tableGrid
                        )
                        rowIdx = endRow + 1
                        continue
                    }
                }
            }

            // Single-line (or non-tabular multi-cell) row processing
            for (line in row.cells) {
                val trimmed = line.text.trim()
                if (trimmed.isEmpty()) continue

                val align = detectAlignment(line)
                val isTallLine = line.height >= medianH * 1.32f
                val isShortLine = trimmed.length <= 42 && !trimmed.endsWith("。") && !trimmed.endsWith("，") && !trimmed.endsWith(",")
                val prevRowBottom = if (rowIdx > 0) visualRows[rowIdx - 1].bottom else 0f
                val looksCenteredTitle = row.cells.size == 1 && align == 1 && isShortLine &&
                    (isTallLine || rowIdx == 0 || (rowIdx > 0 && line.top - prevRowBottom > medianH * 0.8f))
                val looksChapterHeading = row.cells.size == 1 && isShortLine &&
                    (isTallLine || (CN_CHAPTER_HEADING_REGEX.matches(trimmed) && line.height >= medianH * 1.08f))

                if (looksCenteredTitle || (row.cells.size == 1 && isTallLine && isShortLine) || looksChapterHeading) {
                    flushParagraph()
                    val level = when {
                        line.height >= medianH * 1.60f || (looksCenteredTitle && rowIdx == 0) -> 1
                        line.height >= medianH * 1.28f || looksCenteredTitle -> 2
                        else -> 3
                    }
                    blocks += ReconstructedBlock(
                        kind = ReconstructedKind.HEADING,
                        text = trimmed,
                        headingLevel = level,
                        alignment = align,
                        estimatedFontSizePt = estimateFontPt(line.height)
                    )
                    continue
                }

                val listMatch = if (row.cells.size == 1) NUMBERED_LIST_REGEX.matchEntire(trimmed) else null
                if (listMatch != null && !looksLikeDateOrDecimal(trimmed)) {
                    flushParagraph()
                    blocks += ReconstructedBlock(
                        kind = ReconstructedKind.LIST_ITEM,
                        text = listMatch.groupValues[2].trim(),
                        listMarker = listMatch.groupValues[1].trim(),
                        alignment = 0,
                        estimatedFontSizePt = estimateFontPt(line.height)
                    )
                    continue
                }

                if (paraLines.isEmpty()) {
                    paraLines += line
                } else {
                    val prev = paraLines.last()
                    val verticalGap = line.top - prev.bottom
                    val sameRowOverlap = min(prev.bottom, line.bottom) - max(prev.top, line.top)
                    val isSameVisualRow = sameRowOverlap >= min(prev.height, line.height) * 0.45f && line.left > prev.right
                    val jumpedColumn = !isSameVisualRow && verticalGap < -medianH * 1.5f
                    val largeVerticalGap = !isSameVisualRow && verticalGap > medianH * 0.68f
                    val newParagraphIndent = !isSameVisualRow && (line.left - contentLeft) >= medianH * 1.25f &&
                        (line.left - prev.left) >= medianH * 0.85f
                    val prevWasShortCompleteSentence = !isSameVisualRow && prev.text.trimEnd().lastOrNull() in SENTENCE_END_CHARS &&
                        (prev.right - contentLeft) < contentWidth * 0.78f
                    val alignChanged = !isSameVisualRow && align != 0

                    if (jumpedColumn || largeVerticalGap || newParagraphIndent || prevWasShortCompleteSentence || alignChanged) {
                        flushParagraph()
                    }
                    paraLines += line
                }
            }
            rowIdx++
        }
        flushParagraph()
        return blocks
    }

    /**
     * Joins lines inside one paragraph, inserting wide tabular separation (`    `) when two
     * segments sit on the same horizontal visual row separated by a column gap, while wrapping
     * normal multi-line prose seamlessly.
     */
    private fun joinVisualParagraphLines(lines: List<OcrLine>, medianH: Float): String {
        if (lines.size <= 1) return DocumentConverter.sanitizeXmlText(lines.firstOrNull()?.text?.trim().orEmpty())
        val sb = StringBuilder()
        var prevLine: OcrLine? = null
        for (line in lines) {
            val part = line.text.trim()
            if (part.isEmpty()) continue
            val prev = prevLine
            if (prev == null) {
                sb.append(part)
                prevLine = line
                continue
            }
            val rowOverlap = min(prev.bottom, line.bottom) - max(prev.top, line.top)
            val isSameRowTabular = rowOverlap >= min(prev.height, line.height) * 0.45f &&
                (line.left - prev.right) > medianH * 0.8f
            if (isSameRowTabular) {
                sb.append("    ").append(part)
            } else {
                val prevLast = sb.last()
                val nextFirst = part.first()
                if (prevLast == '-' && sb.length >= 2 && sb[sb.length - 2].isLetter() && nextFirst.isLetter()) {
                    sb.deleteCharAt(sb.length - 1)
                    sb.append(part)
                } else if (isCjkChar(prevLast) || isCjkChar(nextFirst)) {
                    sb.append(part)
                } else {
                    sb.append(' ').append(part)
                }
            }
            prevLine = line
        }
        return DocumentConverter.sanitizeXmlText(sb.toString().trim())
    }

    /**
     * Joins wrapped text lines cleanly:
     * - CJK-to-CJK boundary: direct concatenation without stray spaces.
     * - English trailing hyphen (`exam-` + `ple`): de-hyphenates into `example`.
     * - Latin/number boundary: inserts a single ASCII space.
     */
    fun joinWrappedLines(lines: List<String>, stripHalfWidthKatakana: Boolean = true): String {
        val sb = StringBuilder()
        for (raw in lines) {
            val part = sanitizeOcrLineText(raw, stripHalfWidthKatakana)
            if (part.isEmpty()) continue
            if (sb.isEmpty()) {
                sb.append(part)
                continue
            }
            val prevLast = sb.last()
            val nextFirst = part.first()
            if (prevLast == '-' && sb.length >= 2 && sb[sb.length - 2].isLetter() && nextFirst.isLetter()) {
                sb.deleteCharAt(sb.length - 1)
                sb.append(part)
            } else if (isCjkChar(prevLast) || isCjkChar(nextFirst)) {
                sb.append(part)
            } else {
                sb.append(' ').append(part)
            }
        }
        return DocumentConverter.sanitizeXmlText(sb.toString().trim())
    }

    fun buildPlainText(pages: List<OcrPageResult>): String {
        val pageTexts = pages.mapNotNull { page ->
            val blocks = reconstructPageBlocks(page)
            if (blocks.isEmpty()) return@mapNotNull null
            blocks.joinToString("\n\n") { block ->
                when (block.kind) {
                    ReconstructedKind.TABLE -> block.tableRows.joinToString("\n") { row ->
                        row.joinToString("    ") { it.trim() }.trimEnd()
                    }
                    ReconstructedKind.LIST_ITEM -> {
                        val m = block.listMarker.orEmpty()
                        if (m.isEmpty()) block.text
                        else if (m.endsWith('、') || m.endsWith('．') || m.endsWith('）')) "$m${block.text}"
                        else "$m ${block.text}"
                    }
                    else -> block.text
                }
            }
        }
        return pageTexts.joinToString("\n\n")
    }

    fun buildMarkdown(pages: List<OcrPageResult>): String {
        val sections = pages.mapNotNull { page ->
            val blocks = reconstructPageBlocks(page)
            if (blocks.isEmpty()) return@mapNotNull null
            blocks.joinToString("\n\n") { block ->
                when (block.kind) {
                    ReconstructedKind.HEADING -> {
                        val hashes = "#".repeat(block.headingLevel.coerceIn(1, 3))
                        "$hashes ${block.text}"
                    }
                    ReconstructedKind.LIST_ITEM -> {
                        val marker = block.listMarker.orEmpty()
                        if (marker == "•" || marker == "·" || marker == "●" || marker == "▪" || marker == "◦" || marker == "-" || marker == "*") {
                            "- ${block.text}"
                        } else {
                            val sep = if (marker.endsWith('、') || marker.endsWith('．') || marker.endsWith('）')) "" else " "
                            "$marker$sep${block.text}"
                        }
                    }
                    ReconstructedKind.TABLE -> renderGfmTable(block.tableRows)
                    ReconstructedKind.PARAGRAPH -> block.text
                }
            }
        }
        return sections.joinToString("\n\n---\n\n")
    }

    private fun renderGfmTable(rows: List<List<String>>): String {
        if (rows.isEmpty()) return ""
        val cols = rows.maxOf { it.size }.coerceAtLeast(1)
        fun esc(cell: String): String = cell.replace("|", "\\|").replace("\n", " ").trim()
        val header = rows.first()
        val sb = StringBuilder()
        sb.append("| ")
        for (c in 0 until cols) {
            if (c > 0) sb.append(" | ")
            sb.append(esc(header.getOrElse(c) { "" }))
        }
        sb.append(" |\n| ")
        for (c in 0 until cols) {
            if (c > 0) sb.append(" | ")
            sb.append("---")
        }
        sb.append(" |")
        for (rIdx in 1 until rows.size) {
            val row = rows[rIdx]
            sb.append("\n| ")
            for (c in 0 until cols) {
                if (c > 0) sb.append(" | ")
                sb.append(esc(row.getOrElse(c) { "" }))
            }
            sb.append(" |")
        }
        return sb.toString()
    }

    fun buildDocxBlocks(
        pages: List<OcrPageResult>,
        pageWidthPt: Float? = null,
        pageHeightPt: Float? = null,
        pageBreakBeforeFirst: Boolean = false
    ): List<OfficeDocumentEngine.DocxBlock> {
        val out = mutableListOf<OfficeDocumentEngine.DocxBlock>()
        pages.forEachIndexed { idx, page ->
            val pageBlocks = reconstructPageBlocks(page)
            if (pageBlocks.isEmpty()) return@forEachIndexed
            val targetPageBreak = if (idx == 0) pageBreakBeforeFirst else out.isNotEmpty()
            pageBlocks.forEachIndexed { bIdx, block ->
                val isFirstOnPage = bIdx == 0
                if (block.kind == ReconstructedKind.TABLE && block.tableRows.isNotEmpty()) {
                    out += OfficeDocumentEngine.DocxBlock(
                        tableRows = block.tableRows,
                        pageBreakBefore = isFirstOnPage && targetPageBreak,
                        pageWidthPt = if (isFirstOnPage) pageWidthPt else null,
                        pageHeightPt = if (isFirstOnPage) pageHeightPt else null
                    )
                } else {
                    out += OfficeDocumentEngine.DocxBlock(
                        text = block.text,
                        headingLevel = if (block.kind == ReconstructedKind.HEADING) block.headingLevel else 0,
                        isBullet = block.kind == ReconstructedKind.LIST_ITEM,
                        listMarker = block.listMarker,
                        isBold = block.kind == ReconstructedKind.HEADING,
                        fontSizePt = block.estimatedFontSizePt,
                        alignment = block.alignment,
                        firstLineIndentPt = if (block.firstLineIndent) 22f else 0f,
                        keepNext = block.kind == ReconstructedKind.HEADING,
                        pageBreakBefore = isFirstOnPage && targetPageBreak,
                        pageWidthPt = if (isFirstOnPage) pageWidthPt else null,
                        pageHeightPt = if (isFirstOnPage) pageHeightPt else null
                    )
                }
            }
        }
        return out
    }

    private fun computeMedianHeight(lines: List<OcrLine>): Float {
        if (lines.isEmpty()) return 20f
        val heights = lines.map { it.height }.sorted()
        return heights[heights.size / 2].coerceAtLeast(8f)
    }

    private fun looksLikeDateOrDecimal(text: String): Boolean =
        Regex("""^\d{4}[.\-/年]\d{1,2}""").containsMatchIn(text) ||
            Regex("""^\d+\.\d+""").containsMatchIn(text)

    private fun isCjkChar(ch: Char): Boolean {
        val code = ch.code
        // Note: Korean Hangul (U+AC00..U+D7AF) is intentionally excluded here because Korean uses spaces between words.
        return (code in 0x4E00..0x9FFF) ||
            (code in 0x3400..0x4DBF) ||
            (code in 0x3040..0x30FF) || // Hiragana & Katakana (Japanese joins without spaces)
            (code in 0x3000..0x303F) ||
            (code in 0xFF00..0xFFEF) ||
            (code in 0x2000..0x206F)
    }
}
