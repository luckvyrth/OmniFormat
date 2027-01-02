package com.omniformat.app.data.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.ListItem
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import org.commonmark.renderer.text.TextContentRenderer
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Singleton
class DocumentConverter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val offlineOcrEngine: OfflineOcrEngine
) {
    constructor(context: Context) : this(context, OfflineOcrEngine(context, ImageConverter()))

    private val markdownParser: Parser = Parser.builder().build()
    private val htmlRenderer: HtmlRenderer = HtmlRenderer.builder()
        .escapeHtml(true)
        .sanitizeUrls(true)
        .build()
    private val textRenderer: TextContentRenderer = TextContentRenderer.builder().build()

    suspend fun convertDocument(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        enableScannedPdfOcr: Boolean = false,
        ocrScript: com.omniformat.app.domain.model.OcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        onProgress(0.2f)

        if (sourceFormat == FileFormat.PDF) {
            when (targetFormat) {
                FileFormat.TXT -> {
                    val extracted = readPdfText(sourceFile, onProgress, enableScannedPdfOcr, ocrScript)
                    outputFile.writeText(extracted, Charsets.UTF_8)
                    onProgress(0.95f)
                    return@withContext
                }
                FileFormat.MARKDOWN -> {
                    val extracted = readPdfText(sourceFile, onProgress, enableScannedPdfOcr, ocrScript)
                    outputFile.writeText(recoverMarkdownFromPdfText(extracted), Charsets.UTF_8)
                    onProgress(0.95f)
                    return@withContext
                }
                FileFormat.HTML -> {
                    val richBlocks = extractRichBlocksFromPdf(sourceFile, quality, enableScannedPdfOcr, ocrScript, onProgress)
                    val html = renderRichBlocksToHtml(richBlocks, baseTitle)
                    outputFile.writeText(html, Charsets.UTF_8)
                    onProgress(0.95f)
                    return@withContext
                }
                else -> {}
            }
        }

        if (sourceFormat == FileFormat.HTML && targetFormat == FileFormat.PDF) {
            val rawHtml = readTextWithCharsetFallback(sourceFile, isHtml = true)
            onProgress(0.40f)
            val richBlocks = parseHtmlToRichBlocks(rawHtml, baseDir = sourceFile.parentFile)
            renderRichBlocksToPdf(richBlocks, quality, outputFile, landscape = false, onProgress = onProgress)
            return@withContext
        }

        val rawText = readTextWithCharsetFallback(sourceFile, isHtml = sourceFormat == FileFormat.HTML)
        onProgress(0.45f)
        convertTextContent(rawText, sourceFormat, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    internal suspend fun convertTextContent(
        rawText: String,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        when (targetFormat) {
            FileFormat.HTML -> {
                val htmlBody = when (sourceFormat) {
                    FileFormat.MARKDOWN -> htmlRenderer.render(markdownParser.parse(rawText))
                    FileFormat.TXT -> {
                        val safeBody = extractPlainParagraphs(rawText)
                            .joinToString("\n") { block -> "<p>${escapeHtml(block.text).replace("\n", "<br/>")}</p>" }
                        safeBody
                    }
                    FileFormat.HTML -> normalizeHtmlUtf8Meta(sanitizeUntrustedHtml(rawText))
                    else -> "<pre style=\"white-space:pre-wrap;word-break:break-word;\">${escapeHtml(rawText)}</pre>"
                }
                val wrapped = if (sourceFormat == FileFormat.HTML) {
                    htmlBody
                } else {
                    wrapStyledHtml(baseTitle, htmlBody)
                }
                outputFile.writeText(wrapped, Charsets.UTF_8)
                onProgress(0.95f)
            }

            FileFormat.TXT -> {
                val plainText = when (sourceFormat) {
                    FileFormat.MARKDOWN -> textRenderer.render(markdownParser.parse(rawText))
                    FileFormat.HTML -> stripHtmlTags(rawText)
                    else -> rawText
                }
                outputFile.writeText(plainText, Charsets.UTF_8)
                onProgress(0.95f)
            }

            FileFormat.MARKDOWN -> {
                val mdOut = when (sourceFormat) {
                    FileFormat.MARKDOWN -> sanitizeXmlText(rawText)
                    FileFormat.HTML -> extractPlainParagraphsForBlocks(stripHtmlTags(rawText)).joinToString("\n\n")
                    else -> extractPlainParagraphsForBlocks(rawText).joinToString("\n\n")
                }
                outputFile.writeText(mdOut, Charsets.UTF_8)
                onProgress(0.95f)
            }

            FileFormat.PDF -> {
                if (sourceFormat == FileFormat.HTML) {
                    val richBlocks = parseHtmlToRichBlocks(rawText)
                    renderRichBlocksToPdf(richBlocks, quality, outputFile, landscape = false, onProgress = onProgress)
                    return@withContext
                }
                if (sourceFormat == FileFormat.MARKDOWN && (rawText.contains("| ---") || rawText.contains("!["))) {
                    val richBlocks = markdownToRichBlocks(rawText)
                    renderRichBlocksToPdf(richBlocks, quality, outputFile, landscape = false, onProgress = onProgress)
                    return@withContext
                }
                val blocks = when (sourceFormat) {
                    FileFormat.MARKDOWN -> extractMarkdownBlocks(rawText)
                    FileFormat.HTML -> extractPlainParagraphs(stripHtmlTags(rawText))
                    else -> extractPlainParagraphs(rawText)
                }
                renderBlocksToPdf(blocks, quality, outputFile, onProgress)
            }

            else -> throw ConversionException(ConversionError.UnsupportedConversion(targetLabel = targetFormat.label))
        }
    }

    private data class PdfTextBlock(
        val text: String,
        val kind: BlockKind,
        val headingLevel: Int = 0
    )

    private enum class BlockKind {
        HEADING,
        PARAGRAPH,
        CODE,
        QUOTE,
        RULE
    }

    private fun extractMarkdownBlocks(markdown: String): List<PdfTextBlock> {
        val doc = markdownParser.parse(markdown)
        val blocks = mutableListOf<PdfTextBlock>()

        doc.accept(object : AbstractVisitor() {
            override fun visit(heading: Heading) {
                val content = collectPlainText(heading).trim()
                if (content.isNotEmpty()) {
                    blocks += PdfTextBlock(content, BlockKind.HEADING, heading.level)
                }
            }

            override fun visit(paragraph: Paragraph) {
                val parent = paragraph.parent
                if (parent is ListItem) {
                    val grand = parent.parent
                    val prefix = when (grand) {
                        is OrderedList -> "${grand.markerStartNumber}. "
                        is BulletList -> "• "
                        else -> "• "
                    }
                    val content = collectPlainText(paragraph).trim()
                    if (content.isNotEmpty()) {
                        blocks += PdfTextBlock("$prefix$content", BlockKind.PARAGRAPH)
                    }
                } else if (parent is BlockQuote) {
                    val content = collectPlainText(paragraph).trim()
                    if (content.isNotEmpty()) {
                        blocks += PdfTextBlock(content, BlockKind.QUOTE)
                    }
                } else {
                    val content = collectPlainText(paragraph).trim()
                    if (content.isNotEmpty()) {
                        blocks += PdfTextBlock(content, BlockKind.PARAGRAPH)
                    }
                }
            }

            override fun visit(fencedCodeBlock: FencedCodeBlock) {
                val code = fencedCodeBlock.literal?.trimEnd() ?: ""
                if (code.isNotEmpty()) {
                    blocks += PdfTextBlock(code, BlockKind.CODE)
                }
            }

            override fun visit(indentedCodeBlock: IndentedCodeBlock) {
                val code = indentedCodeBlock.literal?.trimEnd() ?: ""
                if (code.isNotEmpty()) {
                    blocks += PdfTextBlock(code, BlockKind.CODE)
                }
            }

            override fun visit(thematicBreak: ThematicBreak) {
                blocks += PdfTextBlock("", BlockKind.RULE)
            }
        })

        if (blocks.isEmpty() && markdown.isNotBlank()) {
            return extractPlainParagraphs(markdown)
        }
        return blocks
    }

    private fun collectPlainText(node: org.commonmark.node.Node): String {
        return textRenderer.render(node)
    }

    internal fun extractPlainParagraphsForBlocks(text: String): List<String> {
        val normalized = sanitizeXmlText(text)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val doubleBreakParas = normalized.split(Regex("\n\\s*\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val nonEmptyLines = normalized.lines()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }

        // If double-newline blocks are very few while there are many single-newline lines (typical CN TXT novel),
        // treat each non-empty line as an independent paragraph so text never turns into a single wall of prose.
        val rawParas = if (nonEmptyLines.size >= 4 && nonEmptyLines.size > doubleBreakParas.size * 2) {
            nonEmptyLines.map { it.trimStart(' ', '\t', '\u3000').trimEnd() }
        } else if (doubleBreakParas.isNotEmpty()) {
            doubleBreakParas
        } else {
            nonEmptyLines
        }
        return rawParas.filter { it.isNotBlank() }
    }

    private fun extractPlainParagraphs(text: String): List<PdfTextBlock> {
        return extractPlainParagraphsForBlocks(text)
            .map { PdfTextBlock(it, BlockKind.PARAGRAPH) }
            .ifEmpty { listOf(PdfTextBlock(" ", BlockKind.PARAGRAPH)) }
    }

    private suspend fun renderBlocksToPdf(
        blocks: List<PdfTextBlock>,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) {
        // Always emit standard A4 PostScript points (595x842 pt) so PDF viewers and Word converters
        // see real A4 pages with true 11pt-20pt vector typography instead of oversized poster canvases.
        val scale = 1.0f
        val pageWidth = 595
        val pageHeight = 842
        val marginH = 48f
        val marginV = 52f
        val contentWidth = (pageWidth - marginH * 2f).toInt().coerceAtLeast(100)

        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1C1C1E")
            textSize = 11.5f * scale
            typeface = Typeface.SANS_SERIF
        }
        val headingPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val codePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2C2C2E")
            textSize = 9.8f * scale
            typeface = Typeface.MONOSPACE
        }
        val quotePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#48484A")
            textSize = 11f * scale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
        }
        val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D1D1D6")
            strokeWidth = 1f * scale
        }
        val codeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F2F2F7")
        }

        val pdfDocument = PdfDocument()
        try {
            var pageIndex = 1
            var page = pdfDocument.startPage(
                PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex).create()
            )
            page.canvas.drawColor(Color.WHITE)
            var cursorY = marginV

            fun nextPage() {
                pdfDocument.finishPage(page)
                pageIndex++
                page = pdfDocument.startPage(
                    PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex).create()
                )
                page.canvas.drawColor(Color.WHITE)
                cursorY = marginV
            }

            val totalBlocks = blocks.size.coerceAtLeast(1).toFloat()
            blocks.forEachIndexed { idx, block ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (block.kind == BlockKind.RULE) {
                    if (cursorY + 16f * scale > pageHeight - marginV) nextPage()
                    val lineY = cursorY + 8f * scale
                    page.canvas.drawLine(marginH, lineY, pageWidth - marginH, lineY, rulePaint)
                    cursorY += 18f * scale
                    return@forEachIndexed
                }

                val paint = when (block.kind) {
                    BlockKind.HEADING -> headingPaint.apply {
                        textSize = when (block.headingLevel) {
                            1 -> 20f * scale
                            2 -> 16f * scale
                            3 -> 13.5f * scale
                            else -> 12f * scale
                        }
                    }
                    BlockKind.CODE -> codePaint
                    BlockKind.QUOTE -> quotePaint
                    else -> bodyPaint
                }

                val indent = if (block.kind == BlockKind.QUOTE || block.kind == BlockKind.CODE) {
                    12f * scale
                } else 0f

                val layoutWidth = (contentWidth - indent * 2).toInt().coerceAtLeast(60)
                val layout = StaticLayout.Builder
                    .obtain(block.text, 0, block.text.length, paint, layoutWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(4f * scale, 1.18f)
                    .build()

                val codePad = if (block.kind == BlockKind.CODE) 10f * scale else 0f
                val maxBottom = pageHeight - marginV
                var startLine = 0

                while (startLine < layout.lineCount) {
                    val isFirstSlice = startLine == 0
                    val padTop = if (isFirstSlice) codePad else 0f
                    val firstLineHeight =
                        (layout.getLineBottom(startLine) - layout.getLineTop(startLine)).toFloat()

                    // Start a fresh page if not even the first line of this slice fits on the current page.
                    if (cursorY + padTop + firstLineHeight > maxBottom && cursorY > marginV) {
                        nextPage()
                    }

                    val sliceOriginTop = layout.getLineTop(startLine).toFloat()
                    var endLine = startLine
                    while (endLine + 1 < layout.lineCount) {
                        val candidateSliceHeight = layout.getLineBottom(endLine + 1) - sliceOriginTop
                        val isLastIfIncluded = (endLine + 1) == layout.lineCount - 1
                        val extraBottom = if (isLastIfIncluded) codePad else 0f
                        if (cursorY + padTop + candidateSliceHeight + extraBottom <= maxBottom) {
                            endLine++
                        } else {
                            break
                        }
                    }

                    val isLastSlice = endLine == layout.lineCount - 1
                    val padBottom = if (isLastSlice) codePad else 0f
                    val sliceHeight = layout.getLineBottom(endLine) - sliceOriginTop
                    val totalSliceHeight = padTop + sliceHeight + padBottom

                    if (block.kind == BlockKind.CODE) {
                        page.canvas.drawRoundRect(
                            marginH,
                            cursorY,
                            pageWidth - marginH,
                            cursorY + totalSliceHeight,
                            6f * scale,
                            6f * scale,
                            codeBgPaint
                        )
                    } else if (block.kind == BlockKind.QUOTE) {
                        page.canvas.drawRect(
                            marginH,
                            cursorY,
                            marginH + 3f * scale,
                            cursorY + sliceHeight,
                            rulePaint
                        )
                    }

                    page.canvas.save()
                    page.canvas.clipRect(
                        marginH + indent,
                        cursorY + padTop,
                        pageWidth - marginH,
                        cursorY + padTop + sliceHeight
                    )
                    page.canvas.translate(marginH + indent, cursorY + padTop - sliceOriginTop)
                    layout.draw(page.canvas)
                    page.canvas.restore()

                    cursorY += totalSliceHeight
                    startLine = endLine + 1
                    if (!isLastSlice) {
                        nextPage()
                    }
                }

                cursorY += if (block.kind == BlockKind.HEADING) 10f * scale else 8f * scale
                onProgress(0.50f + 0.40f * ((idx + 1) / totalBlocks))
            }

            pdfDocument.finishPage(page)

            outputFile.outputStream().use { out ->
                pdfDocument.writeTo(out)
                out.flush()
            }
            onProgress(0.95f)
        } finally {
            pdfDocument.close()
        }
    }

    private fun ensurePdfBoxReady() {
        PdfBoxInitializer.ensureReady(context)
    }

    private suspend fun readPdfText(
        sourceFile: File,
        onProgress: (Float) -> Unit,
        enableScannedPdfOcr: Boolean = false,
        ocrScript: com.omniformat.app.domain.model.OcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE
    ): String {
        ensurePdfBoxReady()
        onProgress(0.22f)
        val perPageText: MutableList<String>
        val scannedPageIndices = mutableListOf<Int>()

        PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly()).use { document ->
            if (document.isEncrypted) {
                throw ConversionException(ConversionError.PasswordRequired)
            }
            val stripper = PDFTextStripper().apply {
                sortByPosition = true
                addMoreFormatting = true
            }
            val pageCount = document.numberOfPages.coerceAtLeast(1)
            perPageText = MutableList(pageCount) { "" }
            for (pageIndex in 1..pageCount) {
                currentCoroutineContext().ensureActive()
                stripper.startPage = pageIndex
                stripper.endPage = pageIndex
                val pageText = PdfLayoutExtractor.normalizePdfCjkRadicals(
                    stripper.getText(document).trimEnd()
                )
                val nonSpaceLen = pageText.count { !it.isWhitespace() }
                if (nonSpaceLen >= 4) {
                    perPageText[pageIndex - 1] = pageText
                } else if (enableScannedPdfOcr) {
                    scannedPageIndices += (pageIndex - 1)
                } else if (pageText.isNotBlank()) {
                    perPageText[pageIndex - 1] = pageText
                }
                onProgress(0.25f + 0.35f * (pageIndex.toFloat() / pageCount))
            }
        }

        if (enableScannedPdfOcr && scannedPageIndices.isNotEmpty()) {
            try {
                ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        scannedPageIndices.forEachIndexed { idx, pageIdx ->
                            currentCoroutineContext().ensureActive()
                            if (pageIdx in 0 until renderer.pageCount) {
                                renderer.openPage(pageIdx).use { pdfPage ->
                                    val (w, h) = ImageConverter.computeSafePdfPageSize(pdfPage.width, pdfPage.height, 2.2f)
                                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                    try {
                                        bmp.eraseColor(Color.WHITE)
                                        pdfPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        val ocrPage = offlineOcrEngine.recognizeBitmap(bmp, pageIndex = pageIdx, script = ocrScript)
                                        val ocrText = OcrLayoutBuilder.buildPlainText(listOf(ocrPage))
                                        if (ocrText.isNotBlank()) {
                                            perPageText[pageIdx] = ocrText
                                        }
                                    } finally {
                                        bmp.recycle()
                                    }
                                }
                            }
                            onProgress(0.60f + 0.30f * ((idx + 1).toFloat() / scannedPageIndices.size))
                        }
                    }
                }
            } finally {
                offlineOcrEngine.releaseRecognizer()
            }
        }

        val extracted = perPageText.filter { it.isNotBlank() }.joinToString("\n\n").trim()
        if (extracted.isEmpty()) {
            throw ConversionException(
                if (enableScannedPdfOcr) ConversionError.EmptyOcrResult else ConversionError.EmptyDocument
            )
        }
        return extracted
    }

    /**
     * High-fidelity PDF -> Rich Blocks extractor backed by [PdfLayoutExtractor]:
     * 1. Extracts coordinate-aware text lines with true font sizes, bold/italic/family, live colors,
     *    alignment, indentation, headings, lists, and multi-column tables.
     * 2. Extracts every drawn image via `PDFGraphicsStreamEngine` with exact CTM display size and
     *    alignment, interleaving images and text in true vertical reading order.
     * 3. Automatically renders pure scanned / vector-only pages via [PdfRenderer], or runs local
     *    offline OCR into editable blocks when [enableScannedPdfOcr] is enabled.
     */
    internal suspend fun extractRichBlocksFromPdf(
        sourceFile: File,
        quality: QualityPreset,
        enableScannedPdfOcr: Boolean = false,
        ocrScript: com.omniformat.app.domain.model.OcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
        onProgress: (Float) -> Unit
    ): List<OfficeDocumentEngine.DocxBlock> {
        ensurePdfBoxReady()
        val recognizer: (suspend (Bitmap) -> OcrLayoutBuilder.OcrPageResult)? = if (enableScannedPdfOcr) {
            { bmp -> offlineOcrEngine.recognizeBitmap(bmp, script = ocrScript) }
        } else {
            null
        }
        return try {
            PdfLayoutExtractor.extractRichBlocks(
                sourceFile = sourceFile,
                quality = quality,
                ocrPageRecognizer = recognizer,
                onProgress = onProgress
            )
        } finally {
            if (enableScannedPdfOcr) {
                offlineOcrEngine.releaseRecognizer()
            }
        }
    }

    /**
     * Converts Markdown text (including GFM pipe tables and inline data-URI images) into
     * structured [OfficeDocumentEngine.DocxBlock] items.
     */
    internal fun markdownToRichBlocks(markdown: String, baseDir: File? = null): List<OfficeDocumentEngine.DocxBlock> {
        val clean = sanitizeXmlText(markdown).replace("\r\n", "\n").replace('\r', '\n')
        val lines = clean.lines()
        val blocks = mutableListOf<OfficeDocumentEngine.DocxBlock>()
        val paraBuffer = mutableListOf<String>()
        var i = 0

        fun flushPara() {
            if (paraBuffer.isEmpty()) return
            val joined = paraBuffer.joinToString("\n").trim()
            paraBuffer.clear()
            if (joined.isNotEmpty()) {
                blocks += OfficeDocumentEngine.DocxBlock(text = joined)
            }
        }

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // Fenced code block
            if (trimmed.startsWith("```")) {
                flushPara()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines += lines[i]
                    i++
                }
                if (codeLines.isNotEmpty()) {
                    blocks += OfficeDocumentEngine.DocxBlock(
                        text = codeLines.joinToString("\n"),
                        isCode = true
                    )
                }
                i++
                continue
            }

            // GFM pipe table (supports |---|---|, |:---|---:|, and optional outer pipes)
            if (trimmed.contains("|") && i + 1 < lines.size &&
                GFM_TABLE_SEPARATOR_REGEX.matches(lines[i + 1].trim())
            ) {
                flushPara()
                val tableRows = mutableListOf<List<String>>()
                tableRows += parseGfmPipeRow(trimmed).map(::stripInlineMarkdown)
                i += 2 // skip header and separator row
                while (i < lines.size) {
                    val r = lines[i].trim()
                    if (r.contains("|") && r.isNotEmpty()) {
                        tableRows += parseGfmPipeRow(r).map(::stripInlineMarkdown)
                        i++
                    } else {
                        break
                    }
                }
                if (tableRows.isNotEmpty()) {
                    blocks += OfficeDocumentEngine.DocxBlock(tableRows = tableRows)
                }
                continue
            }

            // Markdown image: ![alt](src)
            val imgMatch = MD_IMAGE_REGEX.matchEntire(trimmed)
            if (imgMatch != null) {
                flushPara()
                val src = imgMatch.groupValues[2].trim()
                val resolved = resolveImageSrcBytes(src, baseDir, emptyMap())
                if (resolved != null) {
                    blocks += OfficeDocumentEngine.DocxBlock(
                        imageBytes = resolved.first,
                        imageMime = resolved.second,
                        imageName = "md_img_${blocks.size + 1}.${mimeToExtension(resolved.second)}"
                    )
                }
                i++
                continue
            }

            when {
                trimmed.isEmpty() -> flushPara()
                trimmed == "---" || trimmed == "***" || trimmed == "___" -> {
                    flushPara()
                    blocks += OfficeDocumentEngine.DocxBlock(isRule = true)
                }
                trimmed.startsWith("#") -> {
                    val m = Regex("^(#{1,6})\\s+(.+)$").find(trimmed)
                    if (m != null) {
                        flushPara()
                        blocks += OfficeDocumentEngine.DocxBlock(
                            text = stripInlineMarkdown(m.groupValues[2].trim()),
                            headingLevel = m.groupValues[1].length.coerceIn(1, 6)
                        )
                    } else {
                        paraBuffer += stripInlineMarkdown(trimmed)
                    }
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                    flushPara()
                    blocks += OfficeDocumentEngine.DocxBlock(
                        text = stripInlineMarkdown(trimmed.drop(2).trim()),
                        isBullet = true
                    )
                }
                trimmed.startsWith("> ") || trimmed == ">" -> {
                    flushPara()
                    blocks += OfficeDocumentEngine.DocxBlock(
                        text = stripInlineMarkdown(trimmed.removePrefix(">").trim()),
                        isQuote = true
                    )
                }
                else -> paraBuffer += stripInlineMarkdown(line.trimEnd())
            }
            i++
        }
        flushPara()
        return blocks
    }

    private fun parseGfmPipeRow(rawRow: String): List<String> {
        var s = rawRow.trim()
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.dropLast(1)
        val cells = mutableListOf<String>()
        val cur = StringBuilder()
        var idx = 0
        while (idx < s.length) {
            val ch = s[idx]
            if (ch == '\\' && idx + 1 < s.length && s[idx + 1] == '|') {
                cur.append('|')
                idx += 2
            } else if (ch == '|') {
                cells += cur.toString().trim()
                cur.setLength(0)
                idx++
            } else {
                cur.append(ch)
                idx++
            }
        }
        cells += cur.toString().trim()
        return cells
    }

    internal fun stripInlineMarkdown(text: String): String = text
        .replace(Regex("""!\[([^\]]*)\]\([^)]+\)"""), "$1")
        .replace(Regex("""\[([^\]]+)\]\([^)]+\)"""), "$1")
        .replace(Regex("""`([^`]+)`"""), "$1")
        .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
        .replace(Regex("""__(.+?)__"""), "$1")
        .replace(Regex("""~~(.+?)~~"""), "$1")
        .replace(Regex("""(?<!\*)\*(?!\s)([^*]+?)(?<!\s)\*(?!\*)"""), "$1")
        .replace(Regex("""\\([\\`*_{}\[\]()#+\-.!|])"""), "$1")

    /**
     * Parses HTML (from `.html`, `.mhtml`, `.eml`, or `.epub` chapters) into rich blocks
     * preserving headings, paragraphs, list items, blockquotes, `<pre>`, `<table>`, and `<img>`
     * (`data:image/...;base64,...`, `cid:...`, relative paths, or inline attachment maps).
     */
    internal fun parseHtmlToRichBlocks(
        html: String,
        baseDir: File? = null,
        inlineImages: Map<String, Pair<ByteArray, String>> = emptyMap()
    ): List<OfficeDocumentEngine.DocxBlock> {
        val cleaned = sanitizeXmlText(html)
            .replace(Regex("<(style|script|head|noscript)[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), "")
        val blocks = mutableListOf<OfficeDocumentEngine.DocxBlock>()

        // Match top-level balanced <table>...</table> ranges first so nested email layout tables never truncate prematurely.
        val tableRanges = findBalancedTagRanges(cleaned, "table")
        val nonTableTokenRegex = Regex(
            """(<img\b[^>]*>)|(<h([1-6])\b[^>]*>[\s\S]*?</h\3>)|(<pre\b[^>]*>[\s\S]*?</pre>)|(<blockquote\b[^>]*>[\s\S]*?</blockquote>)|(<li\b[^>]*>[\s\S]*?</li>)|(<hr\b[^>]*>)""",
            RegexOption.IGNORE_CASE
        )

        fun parseHtmlAlign(tagHtml: String): Int {
            val lower = tagHtml.lowercase()
            return when {
                lower.contains("text-align:center") || lower.contains("text-align: center") || lower.contains("align=\"center\"") -> 1
                lower.contains("text-align:right") || lower.contains("text-align: right") || lower.contains("align=\"right\"") -> 2
                lower.contains("text-align:justify") || lower.contains("text-align: justify") -> 3
                else -> 0
            }
        }

        fun parseHtmlImgDims(imgTag: String): Pair<Float?, Float?> {
            fun dimFromAttr(attr: String): Float? {
                val m = Regex("""\b$attr\s*=\s*["']?(\d+(?:\.\d+)?)(pt|px)?["']?""", RegexOption.IGNORE_CASE).find(imgTag)
                    ?: Regex("""\b$attr\s*:\s*(\d+(?:\.\d+)?)\s*(pt|px)""", RegexOption.IGNORE_CASE).find(imgTag)
                    ?: return null
                val v = m.groupValues[1].toFloatOrNull() ?: return null
                return if (m.groupValues[2].equals("pt", ignoreCase = true)) v else v * 0.75f
            }
            return dimFromAttr("width")?.takeIf { it in 12f..1200f } to dimFromAttr("height")?.takeIf { it in 12f..1600f }
        }

        fun parseInlineHtmlToRuns(fragment: String): List<OfficeDocumentEngine.TextRun> {
            val tagRegex = Regex("""<(/?)([a-zA-Z0-9]+)(\s[^>]*)?>""")
            val runs = mutableListOf<OfficeDocumentEngine.TextRun>()
            var bold = 0
            var italic = 0
            var underline = 0
            var strike = 0
            var code = 0
            val colorStack = ArrayDeque<String?>()
            val sizeStack = ArrayDeque<Float?>()
            var pos = 0

            fun emitText(rawChunk: String) {
                val decoded = unescapeHtmlEntitiesFull(rawChunk)
                if (decoded.isEmpty()) return
                runs += OfficeDocumentEngine.TextRun(
                    text = decoded,
                    isBold = bold > 0,
                    isItalic = italic > 0,
                    isUnderline = underline > 0,
                    isStrike = strike > 0,
                    isCode = code > 0,
                    fontSizePt = sizeStack.lastOrNull(),
                    colorHex = colorStack.lastOrNull(),
                    fontFamily = if (code > 0) "monospace" else null
                )
            }

            for (m in tagRegex.findAll(fragment)) {
                if (m.range.first > pos) emitText(fragment.substring(pos, m.range.first))
                val closing = m.groupValues[1] == "/"
                val tag = m.groupValues[2].lowercase()
                val attrs = m.groupValues[3]
                when (tag) {
                    "b", "strong" -> bold = (bold + if (closing) -1 else 1).coerceAtLeast(0)
                    "i", "em" -> italic = (italic + if (closing) -1 else 1).coerceAtLeast(0)
                    "u" -> underline = (underline + if (closing) -1 else 1).coerceAtLeast(0)
                    "s", "del", "strike" -> strike = (strike + if (closing) -1 else 1).coerceAtLeast(0)
                    "code" -> code = (code + if (closing) -1 else 1).coerceAtLeast(0)
                    "br" -> if (!closing) emitText("\n")
                    "span", "font" -> {
                        if (!closing) {
                            val colorHex = Regex("""color\s*:\s*#([0-9a-fA-F]{6})""", RegexOption.IGNORE_CASE)
                                .find(attrs)?.groupValues?.get(1)?.uppercase()
                            val sizePt = Regex("""font-size\s*:\s*(\d+(?:\.\d+)?)\s*(pt|px)""", RegexOption.IGNORE_CASE)
                                .find(attrs)?.let { sm ->
                                    val v = sm.groupValues[1].toFloatOrNull()
                                    if (v != null) if (sm.groupValues[2].equals("pt", ignoreCase = true)) v else v * 0.75f else null
                                }?.takeIf { it in 6f..72f }
                            colorStack.addLast(colorHex ?: colorStack.lastOrNull())
                            sizeStack.addLast(sizePt ?: sizeStack.lastOrNull())
                        } else {
                            if (colorStack.isNotEmpty()) colorStack.removeLast()
                            if (sizeStack.isNotEmpty()) sizeStack.removeLast()
                        }
                    }
                }
                pos = m.range.last + 1
            }
            if (pos < fragment.length) emitText(fragment.substring(pos))
            return runs
        }

        fun emitStyledHtmlParagraph(rawHtmlPara: String, align: Int = 0) {
            val runs = parseInlineHtmlToRuns(rawHtmlPara)
            val fullText = runs.joinToString("") { it.text }.replace(Regex("[ \\t]+"), " ").trim()
            if (fullText.isEmpty()) return
            val hasRichInline = runs.any { it.isBold || it.isItalic || it.isUnderline || it.isStrike || it.isCode || it.colorHex != null || it.fontSizePt != null }
            val nonSpace = runs.sumOf { r -> r.text.count { !it.isWhitespace() } }.coerceAtLeast(1)
            val boldChars = runs.filter { it.isBold }.sumOf { r -> r.text.count { !it.isWhitespace() } }
            val italicChars = runs.filter { it.isItalic }.sumOf { r -> r.text.count { !it.isWhitespace() } }
            blocks += OfficeDocumentEngine.DocxBlock(
                text = fullText,
                runs = if (hasRichInline) runs else emptyList(),
                isBold = boldChars * 2 >= nonSpace && runs.all { it.isBold || it.text.isBlank() },
                isItalic = italicChars * 2 >= nonSpace && runs.all { it.isItalic || it.text.isBlank() },
                alignment = align
            )
        }

        fun appendPlainSegment(segmentHtml: String) {
            // Split on <p>...</p> / <div>...</div> blocks while preserving inline formatting & nested <img> in flow order
            var cursor = 0
            for (imgMatch in HTML_IMG_TAG_REGEX.findAll(segmentHtml)) {
                val before = segmentHtml.substring(cursor, imgMatch.range.first)
                emitHtmlTextChunk(before, ::parseHtmlAlign, ::emitStyledHtmlParagraph)
                val src = HTML_IMG_SRC_REGEX.find(imgMatch.value)?.let { m ->
                    m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] }
                }?.trim().orEmpty()
                if (src.isNotEmpty()) {
                    val resolved = resolveImageSrcBytes(src, baseDir, inlineImages)
                    if (resolved != null) {
                        val (wPt, hPt) = parseHtmlImgDims(imgMatch.value)
                        blocks += OfficeDocumentEngine.DocxBlock(
                            imageBytes = resolved.first,
                            imageMime = resolved.second,
                            imageName = "html_img_${blocks.size + 1}.${mimeToExtension(resolved.second)}",
                            imageWidthPt = wPt,
                            imageHeightPt = hPt,
                            imageAlignment = 1
                        )
                    }
                }
                cursor = imgMatch.range.last + 1
            }
            val tail = segmentHtml.substring(cursor)
            emitHtmlTextChunk(tail, ::parseHtmlAlign, ::emitStyledHtmlParagraph)
        }

        fun processNonTableFragment(fragment: String) {
            var lastPos = 0
            for (m in nonTableTokenRegex.findAll(fragment)) {
                if (m.range.first > lastPos) {
                    appendPlainSegment(fragment.substring(lastPos, m.range.first))
                }
                val token = m.value
                when {
                    m.groups[1] != null -> {
                        val src = HTML_IMG_SRC_REGEX.find(token)?.let { sm ->
                            sm.groupValues[1].ifEmpty { sm.groupValues[2] }.ifEmpty { sm.groupValues[3] }
                        }?.trim().orEmpty()
                        if (src.isNotEmpty()) {
                            val resolved = resolveImageSrcBytes(src, baseDir, inlineImages)
                            if (resolved != null) {
                                val (wPt, hPt) = parseHtmlImgDims(token)
                                blocks += OfficeDocumentEngine.DocxBlock(
                                    imageBytes = resolved.first,
                                    imageMime = resolved.second,
                                    imageName = "html_img_${blocks.size + 1}.${mimeToExtension(resolved.second)}",
                                    imageWidthPt = wPt,
                                    imageHeightPt = hPt,
                                    imageAlignment = 1
                                )
                            }
                        }
                    }
                    m.groups[2] != null -> {
                        val level = m.groupValues[3].toIntOrNull()?.coerceIn(1, 6) ?: 2
                        val align = parseHtmlAlign(token.substringBefore('>'))
                        val text = stripHtmlTags(token).replace('\n', ' ').trim()
                        if (text.isNotEmpty()) {
                            blocks += OfficeDocumentEngine.DocxBlock(text = text, headingLevel = level, alignment = align)
                        }
                    }
                    m.groups[4] != null -> {
                        val code = unescapeHtmlEntitiesFull(
                            token.replace(Regex("^<pre[^>]*>|<\\/pre>$", RegexOption.IGNORE_CASE), "")
                                .replace(Regex("<[^>]+>"), "")
                        ).trimEnd()
                        if (code.isNotEmpty()) {
                            blocks += OfficeDocumentEngine.DocxBlock(text = code, isCode = true)
                        }
                    }
                    m.groups[5] != null -> {
                        val quote = stripHtmlTags(token)
                        if (quote.isNotEmpty()) {
                            blocks += OfficeDocumentEngine.DocxBlock(text = quote, isQuote = true)
                        }
                    }
                    m.groups[6] != null -> {
                        val item = stripHtmlTags(token).replace('\n', ' ').trim()
                        if (item.isNotEmpty()) {
                            blocks += OfficeDocumentEngine.DocxBlock(text = item, isBullet = true)
                        }
                    }
                    m.groups[7] != null -> {
                        blocks += OfficeDocumentEngine.DocxBlock(isRule = true)
                    }
                }
                lastPos = m.range.last + 1
            }
            if (lastPos < fragment.length) {
                appendPlainSegment(fragment.substring(lastPos))
            }
        }

        var cursor = 0
        for (tblRange in tableRanges) {
            if (tblRange.first > cursor) {
                processNonTableFragment(cleaned.substring(cursor, tblRange.first))
            }
            val tblHtml = cleaned.substring(tblRange.first, tblRange.last + 1)
            val rows = parseHtmlTableToGrid(tblHtml)
            if (rows.isNotEmpty()) {
                blocks += OfficeDocumentEngine.DocxBlock(tableRows = rows)
            } else {
                processNonTableFragment(tblHtml)
            }
            cursor = tblRange.last + 1
        }
        if (cursor < cleaned.length) {
            processNonTableFragment(cleaned.substring(cursor))
        }
        return blocks.ifEmpty {
            val fallback = stripHtmlTags(cleaned)
            extractPlainParagraphsForBlocks(fallback).map { OfficeDocumentEngine.DocxBlock(text = it) }
        }
    }

    private fun emitHtmlTextChunk(
        chunkHtml: String,
        parseAlign: (String) -> Int,
        emitPara: (String, Int) -> Unit
    ) {
        val paraRegex = Regex("""<(p|div)\b([^>]*)>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE)
        var pos = 0
        var matchedAny = false
        for (m in paraRegex.findAll(chunkHtml)) {
            matchedAny = true
            if (m.range.first > pos) {
                val gap = chunkHtml.substring(pos, m.range.first)
                if (stripHtmlTags(gap).isNotBlank()) emitPara(gap, 0)
            }
            emitPara(m.groupValues[3], parseAlign(m.groupValues[2]))
            pos = m.range.last + 1
        }
        if (!matchedAny) {
            if (stripHtmlTags(chunkHtml).isNotBlank()) emitPara(chunkHtml, 0)
        } else if (pos < chunkHtml.length) {
            val tail = chunkHtml.substring(pos)
            if (stripHtmlTags(tail).isNotBlank()) emitPara(tail, 0)
        }
    }

    private fun findBalancedTagRanges(html: String, tagName: String): List<IntRange> {
        val tagRegex = Regex("""<(/?)$tagName(?:\s[^>]*)?>""", RegexOption.IGNORE_CASE)
        val ranges = mutableListOf<IntRange>()
        var depth = 0
        var startIdx = -1
        for (m in tagRegex.findAll(html)) {
            val isClosing = m.groupValues[1] == "/"
            val isSelfClosing = !isClosing && m.value.trimEnd().endsWith("/>")
            if (isSelfClosing) continue
            if (!isClosing) {
                if (depth == 0) startIdx = m.range.first
                depth++
            } else if (depth > 0) {
                depth--
                if (depth == 0 && startIdx >= 0) {
                    ranges += startIdx..m.range.last
                    startIdx = -1
                }
            }
        }
        return ranges
    }

    private fun parseHtmlTableToGrid(tableHtml: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        for (trMatch in Regex("<tr\\b[^>]*>([\\s\\S]*?)</tr>", RegexOption.IGNORE_CASE).findAll(tableHtml)) {
            val rowHtml = trMatch.groupValues[1]
            val cells = Regex("<t[hd]\\b[^>]*>([\\s\\S]*?)</t[hd]>", RegexOption.IGNORE_CASE)
                .findAll(rowHtml)
                .map { cellMatch ->
                    stripHtmlTags(cellMatch.groupValues[1]).replace(Regex("\\s+"), " ").trim()
                }
                .toList()
            if (cells.isNotEmpty()) {
                rows += cells
            }
        }
        return rows
    }

    internal fun resolveImageSrcBytes(
        rawSrc: String,
        baseDir: File?,
        inlineImages: Map<String, Pair<ByteArray, String>>
    ): Pair<ByteArray, String>? {
        val src = unescapeHtmlEntitiesFull(rawSrc.trim())
        if (src.startsWith("data:", ignoreCase = true)) {
            return decodeSafeDataImageUri(src, MAX_INLINE_DATA_IMAGE_BYTES)
        }
        inlineImages[src]?.let { return it }
        val normalizedKey = src.removePrefix("cid:").removePrefix("./").removePrefix("/")
        inlineImages[normalizedKey]?.let { return it }
        inlineImages.entries.firstOrNull { (k, _) ->
            k.equals(src, ignoreCase = true) || k.equals(normalizedKey, ignoreCase = true) ||
                k.substringAfterLast('/').equals(normalizedKey.substringAfterLast('/'), ignoreCase = true)
        }?.value?.let { return it }

        if (baseDir != null) {
            val cleanRel = src.substringBefore('?').substringBefore('#').removePrefix("file://")
            if (cleanRel.indexOf('\u0000') >= 0) return null
            val candidate = File(baseDir, cleanRel)
            val canonicalBase = runCatching { baseDir.canonicalPath }.getOrNull()
            val canonicalCand = runCatching { candidate.canonicalPath }.getOrNull()
            val basePrefix = canonicalBase?.trimEnd(File.separatorChar)?.plus(File.separator)
            if (basePrefix != null && canonicalCand != null &&
                canonicalCand.startsWith(basePrefix) &&
                candidate.isFile && candidate.length() in 1..(16L * 1024L * 1024L)
            ) {
                val ext = candidate.extension.lowercase()
                val mime = when (ext) {
                    "jpg", "jpeg" -> "image/jpeg"
                    "gif" -> "image/gif"
                    "webp" -> "image/webp"
                    "bmp" -> "image/bmp"
                    else -> "image/png"
                }
                return runCatching { candidate.readBytes() to mime }.getOrNull()
            }
        }
        return null
    }

    private fun mimeToExtension(mime: String): String = when {
        mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
        mime.contains("gif") -> "gif"
        mime.contains("webp") -> "webp"
        mime.contains("bmp") -> "bmp"
        else -> "png"
    }

    /**
     * Renders rich blocks (headings, styled paragraphs with mixed inline runs, lists, quotes,
     * code blocks, bordered tables, and inline Base64 images with exact alignment/sizing) into a
     * complete standalone HTML5 document.
     */
    internal fun renderRichBlocksToHtml(
        blocks: List<OfficeDocumentEngine.DocxBlock>,
        title: String
    ): String {
        fun runsToHtml(block: OfficeDocumentEngine.DocxBlock): String {
            if (block.runs.isEmpty()) {
                var inner = escapeHtml(block.text).replace("\n", "<br/>")
                if (block.isBold && block.headingLevel == 0) inner = "<strong>$inner</strong>"
                if (block.isItalic) inner = "<em>$inner</em>"
                if (block.isUnderline) inner = "<u>$inner</u>"
                val spanStyles = buildList {
                    block.textColorHex?.let { add("color:#$it") }
                    block.fontSizePt?.takeIf { block.headingLevel == 0 }?.let { add("font-size:${"%.1f".format(java.util.Locale.US, it)}pt") }
                    block.fontFamily?.let { add("font-family:${mapHtmlFontStack(it)}") }
                }
                return if (spanStyles.isNotEmpty()) "<span style=\"${spanStyles.joinToString(";")};\">$inner</span>" else inner
            }
            return buildString {
                for (run in block.runs) {
                    var part = escapeHtml(run.text).replace("\n", "<br/>")
                    if (run.isCode) part = "<code>$part</code>"
                    if (run.isBold && block.headingLevel == 0) part = "<strong>$part</strong>"
                    if (run.isItalic) part = "<em>$part</em>"
                    if (run.isUnderline) part = "<u>$part</u>"
                    if (run.isStrike) part = "<s>$part</s>"
                    val styles = buildList {
                        run.colorHex?.let { add("color:#$it") }
                        run.fontSizePt?.takeIf { block.headingLevel == 0 }?.let { add("font-size:${"%.1f".format(java.util.Locale.US, it)}pt") }
                        run.fontFamily?.takeIf { !run.isCode }?.let { add("font-family:${mapHtmlFontStack(it)}") }
                    }
                    if (styles.isNotEmpty()) {
                        append("<span style=\"").append(styles.joinToString(";")).append(";\">").append(part).append("</span>")
                    } else {
                        append(part)
                    }
                }
            }
        }

        val body = buildString {
            for (block in blocks) {
                when {
                    block.imageBytes != null && block.imageBytes.isNotEmpty() -> {
                        val safeMime = normalizeAllowedDataImageMime(block.imageMime)
                        if (safeMime != null && block.imageBytes.size <= MAX_INLINE_DATA_IMAGE_BYTES) {
                            val b64 = java.util.Base64.getEncoder().encodeToString(block.imageBytes)
                            val alignCss = when (block.imageAlignment) {
                                0 -> "left"
                                2 -> "right"
                                else -> "center"
                            }
                            val widthCss = block.imageWidthPt?.takeIf { it in 24f..900f }
                                ?.let { "width:${"%.1f".format(java.util.Locale.US, it)}pt;max-width:100%;" }
                                ?: "max-width:100%;"
                            append("<div style=\"text-align:$alignCss;margin:12px 0;\">")
                            append("<img src=\"data:$safeMime;base64,$b64\" alt=\"${escapeHtml(block.imageName)}\" style=\"${widthCss}height:auto;border-radius:4px;\"/>")
                            append("</div>\n")
                        }
                    }
                    block.tableRows.isNotEmpty() -> {
                        append("<table>\n")
                        block.tableRows.forEachIndexed { rIdx, row ->
                            append("  <tr>")
                            val tag = if (rIdx == 0) "th" else "td"
                            row.forEach { cell ->
                                append("<$tag>").append(escapeHtml(cell).replace("\n", "<br/>")).append("</$tag>")
                            }
                            append("</tr>\n")
                        }
                        append("</table>\n")
                    }
                    block.isRule -> append("<hr/>\n")
                    block.isCode -> append("<pre><code>").append(escapeHtml(block.text)).append("</code></pre>\n")
                    block.isQuote -> append("<blockquote>").append(runsToHtml(block)).append("</blockquote>\n")
                    block.headingLevel in 1..6 -> {
                        val h = block.headingLevel
                        val hStyles = buildList {
                            when (block.alignment) {
                                1 -> add("text-align:center")
                                2 -> add("text-align:right")
                            }
                            block.textColorHex?.let { add("color:#$it") }
                        }
                        val styleAttr = if (hStyles.isNotEmpty()) " style=\"${hStyles.joinToString(";")};\"" else ""
                        append("<h$h$styleAttr>").append(runsToHtml(block)).append("</h$h>\n")
                    }
                    block.isBullet -> {
                        val marker = block.listMarker?.takeIf { it != "•" }
                        if (marker != null) {
                            append("<p style=\"padding-left:1.2em;\">").append(escapeHtml(marker)).append(' ').append(runsToHtml(block)).append("</p>\n")
                        } else {
                            append("<ul><li>").append(runsToHtml(block)).append("</li></ul>\n")
                        }
                    }
                    block.text.isNotBlank() || block.runs.isNotEmpty() -> {
                        val pStyles = buildList {
                            when (block.alignment) {
                                1 -> add("text-align:center")
                                2 -> add("text-align:right")
                                3 -> add("text-align:justify")
                            }
                            if (block.firstLineIndentPt >= 4f) {
                                add("text-indent:${"%.1f".format(java.util.Locale.US, block.firstLineIndentPt)}pt")
                            }
                            if (block.leftIndentPt >= 4f) {
                                add("padding-left:${"%.1f".format(java.util.Locale.US, block.leftIndentPt)}pt")
                            }
                        }
                        val styleAttr = if (pStyles.isNotEmpty()) " style=\"${pStyles.joinToString(";")};\"" else ""
                        append("<p$styleAttr>").append(runsToHtml(block)).append("</p>\n")
                    }
                }
            }
        }
        return wrapStyledHtml(title, body)
    }

    private fun mapHtmlFontStack(familyHint: String): String {
        val lower = familyHint.lowercase()
        return when {
            lower.contains("mono") || lower.contains("courier") || lower.contains("consola") ->
                "ui-monospace, Consolas, Menlo, monospace"
            lower.contains("serif") || lower.contains("song") || lower.contains("simsun") || lower.contains("times") ->
                "Georgia, 'Times New Roman', SimSun, serif"
            else -> "-apple-system, BlinkMacSystemFont, 'Microsoft YaHei', sans-serif"
        }
    }

    /**
     * High-fidelity PDF layout engine for rich documents (`DOCX`, `PPTX`, `XLSX`, `HTML`, `MHTML`,
     * `EML`, `EPUB`, `ODT`, `ODP`, `RTF`, `Markdown`).
     *
     * Renders at true PostScript point dimensions (`595x842 pt` A4 or exact source document page size
     * & margins) with high-DPI embedded bitmaps, per-run rich typography (`SpannableStringBuilder`),
     * exact image display dimensions & alignment, CJK indentation, heading anti-orphan keep-with-next,
     * and native bordered grid tables preserving column width proportions.
     */
    internal suspend fun renderRichBlocksToPdf(
        blocks: List<OfficeDocumentEngine.DocxBlock>,
        quality: QualityPreset,
        outputFile: File,
        landscape: Boolean = false,
        onProgress: (Float) -> Unit
    ) {
        val effectiveBlocks = blocks.ifEmpty { listOf(OfficeDocumentEngine.DocxBlock(text = " ")) }
        val firstGeo = effectiveBlocks.firstOrNull { it.pageWidthPt != null && it.pageHeightPt != null }
        val pageWidth = (firstGeo?.pageWidthPt ?: if (landscape) 842f else 595f).roundToInt().coerceIn(240, 1684)
        val pageHeight = (firstGeo?.pageHeightPt ?: if (landscape) 595f else 842f).roundToInt().coerceIn(240, 2384)
        val marginH = (firstGeo?.pageMarginH ?: 48f).coerceIn(24f, 96f)
        val marginV = (firstGeo?.pageMarginV ?: 50f).coerceIn(24f, 96f)
        val contentWidth = (pageWidth - marginH * 2f).toInt().coerceAtLeast(120)
        val maxBottom = pageHeight - marginV
        val scale = 1.0f
        val imageDpiMultiplier = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1.5f
            QualityPreset.RECOMMENDED -> 2.2f
            QualityPreset.LOSSLESS -> 3.0f
        }

        val defaultBodyColor = Color.parseColor("#1C1C1E")
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = defaultBodyColor
            textSize = 11f
            typeface = Typeface.SANS_SERIF
        }
        val codePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2C2C2E")
            textSize = 9.5f
            typeface = Typeface.MONOSPACE
        }
        val quotePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#48484A")
            textSize = 10.8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
        }
        val tableHeaderPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 9.8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val tableCellPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            textSize = 9.4f
            typeface = Typeface.SANS_SERIF
        }
        val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            strokeWidth = 1f
        }
        val tableBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            style = Paint.Style.STROKE
            strokeWidth = 0.75f
        }
        val tableHeaderBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            style = Paint.Style.FILL
        }
        val tableAltRowBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F8FAFC")
            style = Paint.Style.FILL
        }
        val codeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F2F2F7")
        }
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        fun resolveTypefaceFamily(familyHint: String?, isCode: Boolean): Pair<Typeface, String> {
            val lower = familyHint?.lowercase().orEmpty()
            return when {
                isCode || lower.contains("mono") || lower.contains("courier") || lower.contains("consola") ->
                    Typeface.MONOSPACE to "monospace"
                lower.contains("serif") || lower.contains("song") || lower.contains("simsun") ||
                    lower.contains("times") || lower.contains("georgia") || lower.contains("kai") ||
                    lower.contains("fangsong") ->
                    Typeface.SERIF to "serif"
                else -> Typeface.SANS_SERIF to "sans-serif"
            }
        }

        fun parseHexColorOr(hex: String?, fallback: Int): Int {
            if (hex.isNullOrBlank() || hex.length != 6) return fallback
            return runCatching { Color.parseColor("#$hex") }.getOrDefault(fallback)
        }

        fun buildStyledParagraphLayout(block: OfficeDocumentEngine.DocxBlock, layoutWidth: Int): StaticLayout {
            val isHeading = block.headingLevel in 1..6
            val defaultSize = when {
                isHeading -> when (block.headingLevel) {
                    1 -> 18f
                    2 -> 15f
                    3 -> 13f
                    else -> 11.8f
                }
                block.isCode -> 9.5f
                block.isQuote -> 10.8f
                else -> 11f
            }
            val baseSize = (block.fontSizePt ?: defaultSize).coerceIn(7f, 48f)
            val (baseFamilyTf, _) = resolveTypefaceFamily(block.fontFamily, block.isCode)
            val baseStyle = when {
                isHeading || (block.isBold && block.isItalic) -> if (block.isItalic) Typeface.BOLD_ITALIC else Typeface.BOLD
                block.isBold -> Typeface.BOLD
                block.isItalic || block.isQuote -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            val basePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = parseHexColorOr(
                    block.textColorHex,
                    when {
                        isHeading -> Color.BLACK
                        block.isCode -> codePaint.color
                        block.isQuote -> quotePaint.color
                        else -> defaultBodyColor
                    }
                )
                textSize = baseSize
                typeface = Typeface.create(baseFamilyTf, baseStyle)
                isUnderlineText = block.isUnderline
            }

            val markerPrefix = when {
                !block.isBullet -> ""
                !block.listMarker.isNullOrBlank() && !block.text.startsWith(block.listMarker) -> {
                    val m = block.listMarker
                    if (m.endsWith('．') || m.endsWith('、') || m.endsWith('）')) m else "$m "
                }
                block.listMarker.isNullOrBlank() && !block.text.startsWith("• ") -> "• "
                else -> ""
            }

            val ssb = SpannableStringBuilder()
            if (block.runs.isNotEmpty() && !block.isCode) {
                if (markerPrefix.isNotEmpty()) {
                    ssb.append(markerPrefix)
                }
                for (run in block.runs) {
                    val start = ssb.length
                    ssb.append(run.text)
                    val end = ssb.length
                    if (end <= start) continue

                    val rBold = run.isBold || isHeading
                    val rItalic = run.isItalic || block.isQuote
                    val styleFlag = when {
                        rBold && rItalic -> Typeface.BOLD_ITALIC
                        rBold -> Typeface.BOLD
                        rItalic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    }
                    if (styleFlag != baseStyle) {
                        ssb.setSpan(StyleSpan(styleFlag), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    if (run.isUnderline && !block.isUnderline) {
                        ssb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    if (run.isStrike) {
                        ssb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    val targetColor = if (run.colorHex != null) {
                        parseHexColorOr(run.colorHex, basePaint.color)
                    } else if (block.textColorHex != null && block.runs.any { it.colorHex != null }) {
                        if (isHeading) Color.BLACK else defaultBodyColor
                    } else {
                        basePaint.color
                    }
                    if (targetColor != basePaint.color) {
                        ssb.setSpan(ForegroundColorSpan(targetColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    val runSize = run.fontSizePt?.coerceIn(7f, 48f)
                    if (runSize != null && kotlin.math.abs(runSize - baseSize) >= 0.4f) {
                        ssb.setSpan(AbsoluteSizeSpan(runSize.roundToInt(), false), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    if (run.isCode || (!run.fontFamily.isNullOrBlank() && run.fontFamily != block.fontFamily)) {
                        val (_, famName) = resolveTypefaceFamily(run.fontFamily, run.isCode)
                        ssb.setSpan(TypefaceSpan(famName), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            } else {
                ssb.append(markerPrefix).append(block.text)
            }

            if (block.firstLineIndentPt >= 2f && ssb.isNotEmpty() && block.alignment != 1 && block.alignment != 2) {
                val firstPx = block.firstLineIndentPt.coerceAtMost(layoutWidth * 0.35f).roundToInt()
                ssb.setSpan(LeadingMarginSpan.Standard(firstPx, 0), 0, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (block.tabStopsPt.isNotEmpty() && ssb.isNotEmpty()) {
                for (stopPt in block.tabStopsPt) {
                    val stopPx = stopPt.coerceIn(16f, (layoutWidth - 8).coerceAtLeast(24).toFloat()).roundToInt()
                    ssb.setSpan(android.text.style.TabStopSpan.Standard(stopPx), 0, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }

            val layoutAlign = when (block.alignment) {
                1 -> Layout.Alignment.ALIGN_CENTER
                2 -> Layout.Alignment.ALIGN_OPPOSITE
                else -> Layout.Alignment.ALIGN_NORMAL
            }
            val lineMult = (block.lineSpacingMult ?: if (isHeading) 1.15f else 1.24f).coerceIn(1.0f, 2.2f)
            val builder = StaticLayout.Builder
                .obtain(ssb, 0, ssb.length, basePaint, layoutWidth)
                .setAlignment(layoutAlign)
                .setLineSpacing(2.2f, lineMult)
            if (block.alignment == 3 && !isHeading) {
                builder.setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD)
            }
            return builder.build()
        }

        val pdfDocument = PdfDocument()
        try {
            var pageIndex = 1
            var page = pdfDocument.startPage(
                PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex).create()
            )
            page.canvas.drawColor(Color.WHITE)
            var cursorY = marginV

            fun nextPage() {
                pdfDocument.finishPage(page)
                pageIndex++
                page = pdfDocument.startPage(
                    PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex).create()
                )
                page.canvas.drawColor(Color.WHITE)
                cursorY = marginV
            }

            val totalBlocks = effectiveBlocks.size.coerceAtLeast(1).toFloat()
            effectiveBlocks.forEachIndexed { idx, block ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (block.pageBreakBefore && cursorY > marginV + 2f) {
                    nextPage()
                }
                val spaceBefore = block.spaceBeforePt?.coerceIn(0f, 28f) ?: 0f
                if (spaceBefore > 0f && cursorY > marginV + 2f) {
                    cursorY = (cursorY + spaceBefore).coerceAtMost(maxBottom)
                }

                // 1. Embedded Image Block (uses true pt display size or un-downsampled pixel dims + real alignment)
                val imgBytes = block.imageBytes
                if (imgBytes != null && imgBytes.isNotEmpty()) {
                    val maxW = contentWidth.toFloat()
                    val maxH = (pageHeight - marginV * 2f) * 0.86f
                    val (rawW, rawH) = if (block.imageWidthPt != null && block.imageHeightPt != null &&
                        block.imageWidthPt > 4f && block.imageHeightPt > 4f
                    ) {
                        block.imageWidthPt to block.imageHeightPt
                    } else {
                        val (origPxW, origPxH) = probeHeaderDimensionsForPdf(imgBytes)
                        (origPxW * 0.75f) to (origPxH * 0.75f)
                    }
                    val fitRatio = min(1f, min(maxW / rawW.coerceAtLeast(1f), maxH / rawH.coerceAtLeast(1f)))
                    val drawW = (rawW * fitRatio).coerceAtLeast(24f)
                    val drawH = (rawH * fitRatio).coerceAtLeast(24f)
                    val decodeTargetSide = (max(drawW, drawH) * imageDpiMultiplier).roundToInt().coerceIn(256, 2400)
                    val bmp = decodeBoundedBitmapForPdf(imgBytes, decodeTargetSide)
                    if (bmp != null) {
                        try {
                            if (cursorY + drawH > maxBottom && cursorY > marginV + 2f) {
                                nextPage()
                            }
                            val left = when (block.imageAlignment) {
                                0 -> marginH
                                2 -> marginH + (contentWidth - drawW)
                                else -> marginH + (contentWidth - drawW) / 2f
                            }
                            val dst = RectF(left, cursorY, left + drawW, cursorY + drawH)
                            page.canvas.drawBitmap(bmp, null, dst, bitmapPaint)
                            cursorY += drawH + (block.spaceAfterPt ?: 9f).coerceIn(4f, 24f)
                        } finally {
                            bmp.recycle()
                        }
                    }
                    onProgress(0.50f + 0.42f * ((idx + 1) / totalBlocks))
                    return@forEachIndexed
                }

                // 2. Native Bordered Grid Table Block (preserves DOCX/PDF column fractions or CJK-weighted auto widths)
                if (block.tableRows.isNotEmpty()) {
                    val colCount = block.tableRows.maxOf { it.size }.coerceAtLeast(1)
                    val colWidths = if (block.tableColWidthFractions.size == colCount) {
                        val fSum = block.tableColWidthFractions.sum().coerceAtLeast(0.01f)
                        FloatArray(colCount) { c ->
                            (contentWidth * (block.tableColWidthFractions[c] / fSum)).coerceAtLeast(28f)
                        }
                    } else {
                        val colWeights = FloatArray(colCount) { col ->
                            var maxVisualUnits = 4.0
                            for (row in block.tableRows.take(40)) {
                                val cellText = row.getOrNull(col).orEmpty()
                                val units = cellText.sumOf { ch -> if (ch.code > 0x7F) 2.0 else 1.0 }
                                if (units > maxVisualUnits) maxVisualUnits = units
                            }
                            sqrt(maxVisualUnits.coerceIn(4.0, 96.0)).toFloat()
                        }
                        val weightSum = colWeights.sum().coerceAtLeast(1f)
                        FloatArray(colCount) { col ->
                            (contentWidth * (colWeights[col] / weightSum)).coerceAtLeast(28f)
                        }
                    }
                    val widthScale = contentWidth.toFloat() / colWidths.sum().coerceAtLeast(1f)
                    for (c in 0 until colCount) colWidths[c] *= widthScale

                    val cellPadH = 5f
                    val cellPadV = 5f
                    val adaptiveFontScale = when {
                        colCount >= 10 -> 0.76f
                        colCount >= 7 -> 0.86f
                        else -> 1.0f
                    }
                    tableHeaderPaint.textSize = 9.8f * adaptiveFontScale
                    tableCellPaint.textSize = 9.4f * adaptiveFontScale

                    fun buildRowLayouts(row: List<String>, paint: TextPaint): Array<StaticLayout> =
                        Array(colCount) { cIdx ->
                            val text = row.getOrNull(cIdx).orEmpty()
                            val availW = (colWidths[cIdx] - cellPadH * 2f).toInt().coerceAtLeast(16)
                            StaticLayout.Builder
                                .obtain(text, 0, text.length, paint, availW)
                                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                                .setLineSpacing(2f, 1.14f)
                                .build()
                        }

                    fun drawRowSlice(
                        cellLayouts: Array<StaticLayout>,
                        isHeader: Boolean,
                        altStripe: Boolean,
                        sliceOffsetY: Float,
                        sliceContentH: Float
                    ) {
                        val rowH = sliceContentH + cellPadV * 2f
                        var cellX = marginH
                        val rowRect = RectF(marginH, cursorY, marginH + contentWidth, cursorY + rowH)
                        if (isHeader) {
                            page.canvas.drawRect(rowRect, tableHeaderBgPaint)
                        } else if (altStripe) {
                            page.canvas.drawRect(rowRect, tableAltRowBgPaint)
                        }
                        for (cIdx in 0 until colCount) {
                            val cellW = colWidths[cIdx]
                            val cellRect = RectF(cellX, cursorY, cellX + cellW, cursorY + rowH)
                            page.canvas.drawRect(cellRect, tableBorderPaint)

                            val layout = cellLayouts[cIdx]
                            page.canvas.save()
                            page.canvas.clipRect(
                                cellX + cellPadH,
                                cursorY + cellPadV,
                                cellX + cellW - cellPadH,
                                cursorY + rowH - cellPadV
                            )
                            page.canvas.translate(cellX + cellPadH, cursorY + cellPadV - sliceOffsetY)
                            layout.draw(page.canvas)
                            page.canvas.restore()

                            cellX += cellW
                        }
                        cursorY += rowH
                    }

                    val headerLayouts = if (block.tableRows.size > 1) {
                        buildRowLayouts(block.tableRows.first(), tableHeaderPaint)
                    } else null
                    val headerContentH = headerLayouts?.maxOfOrNull { it.height.toFloat() }
                        ?.coerceAtMost((pageHeight - marginV * 2f) * 0.35f) ?: 0f

                    val maxSliceContentH = ((pageHeight - marginV * 2f) - headerContentH - cellPadV * 4f)
                        .coerceAtLeast(60f)

                    block.tableRows.forEachIndexed { rIdx, row ->
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val isHeader = rIdx == 0
                        val cellLayouts = if (isHeader && headerLayouts != null) {
                            headerLayouts
                        } else {
                            buildRowLayouts(row, if (isHeader) tableHeaderPaint else tableCellPaint)
                        }
                        val fullTextH = (cellLayouts.maxOfOrNull { it.height.toFloat() } ?: 14f)
                            .coerceAtLeast(12f)

                        var offsetY = 0f
                        while (offsetY < fullTextH - 0.5f) {
                            val remainingTextH = fullTextH - offsetY
                            val availNow = (maxBottom - cursorY) - cellPadV * 2f
                            if (availNow < minOf(remainingTextH, 28f) && cursorY > marginV + 2f) {
                                nextPage()
                                if (!isHeader && headerLayouts != null) {
                                    drawRowSlice(
                                        cellLayouts = headerLayouts,
                                        isHeader = true,
                                        altStripe = false,
                                        sliceOffsetY = 0f,
                                        sliceContentH = headerContentH
                                    )
                                }
                            }
                            val sliceH = minOf(remainingTextH, ((maxBottom - cursorY) - cellPadV * 2f).coerceAtLeast(24f), maxSliceContentH)
                            drawRowSlice(
                                cellLayouts = cellLayouts,
                                isHeader = isHeader,
                                altStripe = !isHeader && rIdx % 2 == 1,
                                sliceOffsetY = offsetY,
                                sliceContentH = sliceH
                            )
                            offsetY += sliceH
                            if (offsetY < fullTextH - 0.5f) {
                                nextPage()
                                if (!isHeader && headerLayouts != null) {
                                    drawRowSlice(
                                        cellLayouts = headerLayouts,
                                        isHeader = true,
                                        altStripe = false,
                                        sliceOffsetY = 0f,
                                        sliceContentH = headerContentH
                                    )
                                }
                            }
                        }
                    }
                    cursorY += (block.spaceAfterPt ?: 10f).coerceIn(4f, 24f)
                    onProgress(0.50f + 0.42f * ((idx + 1) / totalBlocks))
                    return@forEachIndexed
                }

                // 3. Horizontal Rule
                if (block.isRule) {
                    if (cursorY + 16f > maxBottom) nextPage()
                    val lineY = cursorY + 8f
                    page.canvas.drawLine(marginH, lineY, pageWidth - marginH, lineY, rulePaint)
                    cursorY += 18f
                    return@forEachIndexed
                }

                // 4. Paragraph / Heading / Bullet / Quote / Code
                if (block.text.isBlank() && block.runs.isEmpty()) {
                    cursorY += 6f
                    return@forEachIndexed
                }

                val leftIndent = when {
                    block.isQuote || block.isCode -> 12f
                    block.leftIndentPt > 0f -> block.leftIndentPt.coerceAtMost(contentWidth * 0.35f)
                    else -> 0f
                }
                val rightIndent = if (block.isCode) 12f else 0f
                val layoutWidth = (contentWidth - leftIndent - rightIndent).toInt().coerceAtLeast(60)
                val layout = buildStyledParagraphLayout(block, layoutWidth)

                // Heading / section label keep-with-next: avoid leaving orphaned at page bottom
                if ((block.headingLevel in 1..6 || block.keepNext) && cursorY > marginV + 2f) {
                    val headingPlusFollow = layout.height.toFloat() + 36f
                    if (cursorY + headingPlusFollow > maxBottom) {
                        nextPage()
                    }
                }

                val codePad = if (block.isCode) 9f else 0f
                var startLine = 0
                while (startLine < layout.lineCount) {
                    val isFirstSlice = startLine == 0
                    val padTop = if (isFirstSlice) codePad else 0f
                    val firstLineHeight =
                        (layout.getLineBottom(startLine) - layout.getLineTop(startLine)).toFloat()

                    if (cursorY + padTop + firstLineHeight > maxBottom && cursorY > marginV) {
                        nextPage()
                    }

                    val sliceOriginTop = layout.getLineTop(startLine).toFloat()
                    var endLine = startLine
                    while (endLine + 1 < layout.lineCount) {
                        val candidateSliceHeight = layout.getLineBottom(endLine + 1) - sliceOriginTop
                        val isLastIfIncluded = (endLine + 1) == layout.lineCount - 1
                        val extraBottom = if (isLastIfIncluded) codePad else 0f
                        if (cursorY + padTop + candidateSliceHeight + extraBottom <= maxBottom) {
                            endLine++
                        } else {
                            break
                        }
                    }

                    val isLastSlice = endLine == layout.lineCount - 1
                    val padBottom = if (isLastSlice) codePad else 0f
                    val sliceHeight = layout.getLineBottom(endLine) - sliceOriginTop
                    val totalSliceHeight = padTop + sliceHeight + padBottom

                    if (block.isCode) {
                        page.canvas.drawRoundRect(
                            marginH,
                            cursorY,
                            pageWidth - marginH,
                            cursorY + totalSliceHeight,
                            6f * scale,
                            6f * scale,
                            codeBgPaint
                        )
                    } else if (block.isQuote) {
                        page.canvas.drawRect(
                            marginH,
                            cursorY,
                            marginH + 3f * scale,
                            cursorY + sliceHeight,
                            rulePaint
                        )
                    }

                    page.canvas.save()
                    page.canvas.clipRect(
                        marginH + leftIndent,
                        cursorY + padTop,
                        pageWidth - marginH - rightIndent,
                        cursorY + padTop + sliceHeight
                    )
                    page.canvas.translate(marginH + leftIndent, cursorY + padTop - sliceOriginTop)
                    layout.draw(page.canvas)
                    page.canvas.restore()

                    cursorY += totalSliceHeight
                    startLine = endLine + 1
                    if (!isLastSlice) {
                        nextPage()
                    }
                }

                val defaultAfter = when {
                    block.headingLevel in 1..2 -> 8f
                    block.headingLevel in 3..6 -> 6f
                    block.isBullet -> 4f
                    else -> 6.5f
                }
                cursorY += (block.spaceAfterPt ?: defaultAfter).coerceIn(0f, 24f)
                onProgress(0.50f + 0.42f * ((idx + 1) / totalBlocks))
            }

            pdfDocument.finishPage(page)
            outputFile.outputStream().use { out ->
                pdfDocument.writeTo(out)
                out.flush()
            }
            onProgress(0.95f)
        } finally {
            pdfDocument.close()
        }
    }

    private fun probeHeaderDimensionsForPdf(bytes: ByteArray): Pair<Int, Int> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }
        if (opts.outWidth > 0 && opts.outHeight > 0) return opts.outWidth to opts.outHeight
        return 480 to 320
    }

    private fun decodeBoundedBitmapForPdf(bytes: ByteArray, targetMaxSide: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = computePdfBitmapSampleSize(bounds.outWidth, bounds.outHeight, targetMaxSide)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }.getOrNull()

    /**
     * Reads text honoring UTF BOMs first, then trying strict UTF-8 decoding, and falling back to
     * GB18030 (superset of GBK/GB2312) so legacy Chinese plain-text files do not turn into mojibake.
     */
    internal fun readTextWithCharsetFallback(file: File, isHtml: Boolean = false): String {
        if (file.length() > MAX_TEXT_DOCUMENT_BYTES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("48 MB"))
        }
        return decodeBytesWithCharsetFallback(file.readBytes(), preferHtmlMetaCharset = isHtml)
    }

    private fun wrapStyledHtml(title: String, bodyHtml: String): String {
        val safeTitle = escapeHtml(title)
        return """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>$safeTitle</title>
              <style>
                :root { color-scheme: light dark; }
                body {
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                  max-width: 780px;
                  margin: 32px auto;
                  padding: 0 20px;
                  line-height: 1.65;
                  color: #1c1c1e;
                  background: #ffffff;
                }
                @media (prefers-color-scheme: dark) {
                  body { color: #f2f2f7; background: #000000; }
                  pre, code { background: #1c1c1e; }
                  blockquote { border-left-color: #3a3a3c; color: #aeaeb2; }
                  th { background: #1c1c1e; }
                  th, td { border-color: #3a3a3c; }
                }
                pre { padding: 14px; border-radius: 12px; background: #f2f2f7; overflow-x: auto; }
                code { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 0.92em; }
                blockquote { margin: 16px 0; padding-left: 14px; border-left: 3px solid #d1d1d6; color: #6c6c70; }
                table { border-collapse: collapse; width: 100%; margin: 16px 0; font-size: 0.94em; }
                th, td { border: 1px solid #d1d1d6; padding: 8px 10px; text-align: left; }
                th { background: #f2f2f7; font-weight: 600; }
                h1, h2, h3 { line-height: 1.3; margin-top: 1.5em; }
              </style>
            </head>
            <body>
            $bodyHtml
            </body>
            </html>
        """.trimIndent()
    }

    internal fun wrapStyledHtmlPublic(title: String, bodyHtml: String): String =
        wrapStyledHtml(title, bodyHtml)

    internal fun escapeHtmlPublic(text: String): String = escapeHtml(text)

    private fun normalizeHtmlUtf8Meta(html: String): String {
        val withUtf8Meta = Regex(
            "<meta\\s+[^>]*charset\\s*=\\s*['\"]?([a-zA-Z0-9._-]+)['\"]?[^>]*>",
            RegexOption.IGNORE_CASE
        ).replace(html) { "<meta charset=\"utf-8\" />" }
        return sanitizeXmlText(withUtf8Meta)
    }

    private fun escapeHtml(text: String): String {
        val clean = sanitizeXmlText(text)
        return buildString(clean.length) {
            for (ch in clean) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    else -> append(ch)
                }
            }
        }
    }

    private fun stripHtmlTags(html: String): String {
        val stripped = html
            .replace(Regex("<(style|script|head)[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</(p|div|li|h[1-6]|tr)>", RegexOption.IGNORE_CASE), "\n\n")
            .replace(Regex("<[^>]+>"), "")
        return unescapeHtmlEntitiesFull(stripped)
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    companion object {
        private const val MAX_TEXT_DOCUMENT_BYTES = 48L * 1024L * 1024L
        private const val MAX_HTML_SANITIZE_PASSES = 32
        internal const val MAX_INLINE_DATA_IMAGE_BYTES = 16 * 1024 * 1024
        private const val MAX_PDF_EMBED_IMAGE_PIXELS = 8_000_000L
        internal val ALLOWED_DATA_IMAGE_MIMES = setOf("image/png", "image/jpeg", "image/gif", "image/webp")
        private val MD_IMAGE_REGEX = Regex("^!\\[([^\\]]*)\\]\\(([^)]+)\\)$")
        private val GFM_TABLE_SEPARATOR_REGEX = Regex("^\\|?\\s*:?-{3,}:?\\s*(?:\\|\\s*:?-{3,}:?\\s*)*\\|?$")
        private val HTML_IMG_TAG_REGEX = Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE)
        private val HTML_IMG_SRC_REGEX = Regex(
            """\bsrc\s*=\s*(?:"([^"]+)"|'([^']+)'|([^\s>"']+))""",
            RegexOption.IGNORE_CASE
        )
        private val UNTRUSTED_BLOCK_TAG_REGEX = Regex(
            """<(script|iframe|object|applet|svg|math|style|form)\b[^>]*>[\s\S]*?</\1\s*>""",
            RegexOption.IGNORE_CASE
        )
        private val UNTRUSTED_VOID_OR_OPEN_TAG_REGEX = Regex(
            """</?(script|iframe|object|applet|embed|base|svg|math|style|form|meta|link)\b[^>]*>""",
            RegexOption.IGNORE_CASE
        )
        private val INLINE_EVENT_ATTR_REGEX = Regex(
            """(?<=[\s/"'])on[a-z0-9_-]+\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>"']+)""",
            RegexOption.IGNORE_CASE
        )
        private val OPTIONAL_SEMI_NAMED_ENTITY_REGEX = Regex(
            """&(colon|tab|newline)(?:;|(?=[^a-zA-Z0-9]))""",
            RegexOption.IGNORE_CASE
        )
        private val HEX_ENTITY_OPT_SEMI_REGEX = Regex("""&#x([0-9a-fA-F]+);?""")
        private val DEC_ENTITY_OPT_SEMI_REGEX = Regex("""&#(\d+);?""")
        private val HTML_URL_ATTR_REGEX = Regex(
            """(\b(?:href|src|srcset|background|action|formaction|data|poster|xlink:href)\s*=\s*)(?:"([^"]*)"|'([^']*)'|([^\s>"']+))""",
            RegexOption.IGNORE_CASE
        )
        private val HTML_STYLE_ATTR_REGEX = Regex(
            """(\bstyle\s*=\s*)(?:"([^"]*)"|'([^']*)'|([^\s>"']+))""",
            RegexOption.IGNORE_CASE
        )
        private val UNSAFE_STYLE_EXPR_REGEX = Regex(
            """(?:javascript\s*:|vbscript\s*:|expression\s*\(|url\s*\(\s*['"]?\s*(?:javascript|vbscript|data(?!\s*:\s*image/(?:png|jpeg|gif|webp)\s*;base64,))[^)]*\))""",
            RegexOption.IGNORE_CASE
        )
        private val STRIP_WS_AND_CTRL_REGEX = Regex("""[\u0000-\u0020\u007F]+""")

        internal fun computePdfBitmapSampleSize(
            srcWidth: Int,
            srcHeight: Int,
            targetMaxSide: Int
        ): Int {
            if (srcWidth <= 0 || srcHeight <= 0) return 1
            val safeMaxSide = targetMaxSide.coerceAtLeast(256)
            return SafeBitmapDecoder.computeBoundedSampleSize(
                srcWidth = srcWidth,
                srcHeight = srcHeight,
                maxSidePx = safeMaxSide,
                maxPixels = MAX_PDF_EMBED_IMAGE_PIXELS
            )
        }

        internal fun normalizeAllowedDataImageMime(rawMime: String?): String? {
            val cleaned = rawMime?.trim()?.lowercase(java.util.Locale.ROOT)?.substringBefore(';')?.trim()
                ?: return null
            val canonical = if (cleaned == "image/jpg") "image/jpeg" else cleaned
            return canonical.takeIf { it in ALLOWED_DATA_IMAGE_MIMES }
        }

        internal fun decodeSafeDataImageUri(
            rawSrc: String,
            maxBytes: Int = MAX_INLINE_DATA_IMAGE_BYTES
        ): Pair<ByteArray, String>? {
            if (maxBytes <= 0) return null
            val src = rawSrc.trim()
            if (!src.startsWith("data:", ignoreCase = true)) return null
            val comma = src.indexOf(',')
            if (comma <= 5) return null
            val meta = src.substring(5, comma).trim().lowercase(java.util.Locale.ROOT)
            val params = meta.split(';').map { it.trim() }
            if ("base64" !in params.drop(1)) return null
            val mime = normalizeAllowedDataImageMime(params.firstOrNull()) ?: return null

            val maxEncodedChars = ((maxBytes.toLong() + 2L) / 3L) * 4L
            var nonWsCount = 0L
            for (idx in (comma + 1) until src.length) {
                if (!src[idx].isWhitespace()) {
                    nonWsCount++
                    if (nonWsCount > maxEncodedChars) return null
                }
            }
            if (nonWsCount == 0L) return null
            val payload = src.substring(comma + 1).trim()
            val decoded = runCatching { java.util.Base64.getMimeDecoder().decode(payload) }.getOrNull()
                ?: return null
            if (decoded.isEmpty() || decoded.size > maxBytes) return null
            return decoded to mime
        }

        private fun unescapeHtmlEntitiesForSecurityCheck(input: String): String {
            var cur = input
            repeat(MAX_HTML_SANITIZE_PASSES) {
                var next = unescapeHtmlEntitiesFull(cur)
                next = OPTIONAL_SEMI_NAMED_ENTITY_REGEX.replace(next) { m ->
                    when (m.groupValues[1].lowercase(java.util.Locale.ROOT)) {
                        "colon" -> ":"
                        "tab" -> "\t"
                        "newline" -> "\n"
                        else -> m.value
                    }
                }
                next = HEX_ENTITY_OPT_SEMI_REGEX.replace(next) { m ->
                    val hex = m.groupValues[1].trimStart('0').ifEmpty { "0" }
                    val cp = if (hex.length <= 6) hex.toIntOrNull(16) else null
                    if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
                }
                next = DEC_ENTITY_OPT_SEMI_REGEX.replace(next) { m ->
                    val dec = m.groupValues[1].trimStart('0').ifEmpty { "0" }
                    val cp = if (dec.length <= 7) dec.toIntOrNull() else null
                    if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
                }
                if (next == cur) return cur
                cur = next
            }
            return cur
        }

        internal fun sanitizeUntrustedHtml(html: String): String {
            var current = sanitizeXmlText(html)
            repeat(MAX_HTML_SANITIZE_PASSES) {
                val prev = current
                current = UNTRUSTED_BLOCK_TAG_REGEX.replace(current, "")
                current = UNTRUSTED_VOID_OR_OPEN_TAG_REGEX.replace(current, "")
                current = INLINE_EVENT_ATTR_REGEX.replace(current, "")
                current = HTML_URL_ATTR_REGEX.replace(current) { match ->
                    val prefix = match.groupValues[1]
                    val rawVal = when {
                        match.groups[2] != null -> match.groupValues[2]
                        match.groups[3] != null -> match.groupValues[3]
                        else -> match.groupValues[4]
                    }
                    val quote = when {
                        match.groups[2] != null -> "\""
                        match.groups[3] != null -> "'"
                        else -> "\""
                    }
                    val unescaped = unescapeHtmlEntitiesForSecurityCheck(rawVal).trim()
                    val compactLower = STRIP_WS_AND_CTRL_REGEX.replace(unescaped, "").lowercase(java.util.Locale.ROOT)
                    val isDangerous = when {
                        compactLower.startsWith("javascript:") || compactLower.startsWith("vbscript:") -> true
                        compactLower.startsWith("data:") -> decodeSafeDataImageUri(unescaped) == null
                        else -> false
                    }
                    if (isDangerous) "${prefix}${quote}#${quote}" else match.value
                }
                current = HTML_STYLE_ATTR_REGEX.replace(current) { match ->
                    val prefix = match.groupValues[1]
                    val rawStyle = when {
                        match.groups[2] != null -> match.groupValues[2]
                        match.groups[3] != null -> match.groupValues[3]
                        else -> match.groupValues[4]
                    }
                    val quote = if (match.groups[3] != null) "'" else "\""
                    val decoded = unescapeHtmlEntitiesForSecurityCheck(rawStyle)
                    val compactDecoded = STRIP_WS_AND_CTRL_REGEX.replace(decoded, "")
                    val hasUnsafeRaw = UNSAFE_STYLE_EXPR_REGEX.containsMatchIn(decoded)
                    val hasUnsafeCompact = UNSAFE_STYLE_EXPR_REGEX.containsMatchIn(compactDecoded)
                    if (hasUnsafeRaw || hasUnsafeCompact) {
                        val cleanedStyle = if (hasUnsafeRaw) {
                            val partial = UNSAFE_STYLE_EXPR_REGEX.replace(decoded, "none")
                            if (UNSAFE_STYLE_EXPR_REGEX.containsMatchIn(STRIP_WS_AND_CTRL_REGEX.replace(partial, ""))) {
                                ""
                            } else {
                                partial
                            }
                        } else {
                            ""
                        }
                        "${prefix}${quote}${escapeXmlSafe(cleanedStyle)}${quote}"
                    } else {
                        match.value
                    }
                }
                if (current == prev) return current
            }
            return current
        }
        internal fun sanitizeXmlText(raw: String): String {
            if (raw.isEmpty()) return raw
            val sb = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (Character.isHighSurrogate(c)) {
                    if (i + 1 < raw.length && Character.isLowSurrogate(raw[i + 1])) {
                        sb.append(c).append(raw[i + 1])
                        i += 2
                        continue
                    }
                    // Skip unpaired high surrogate so XML writers never corrupt output
                    i++
                    continue
                }
                if (Character.isLowSurrogate(c)) {
                    i++
                    continue
                }
                val code = c.code
                val validXml = code == 0x09 || code == 0x0A || code == 0x0D ||
                    (code in 0x20..0xD7FF) || (code in 0xE000..0xFFFD)
                if (validXml) {
                    sb.append(c)
                }
                i++
            }
            return sb.toString()
        }

        internal fun escapeXmlSafe(raw: String): String {
            val clean = sanitizeXmlText(raw)
            return buildString(clean.length) {
                for (ch in clean) {
                    when (ch) {
                        '&' -> append("&amp;")
                        '<' -> append("&lt;")
                        '>' -> append("&gt;")
                        '"' -> append("&quot;")
                        '\'' -> append("&apos;")
                        else -> append(ch)
                    }
                }
            }
        }

        internal fun unescapeHtmlEntitiesFull(input: String): String {
            var out = input
                .replace("&nbsp;", " ")
                .replace("&ensp;", " ")
                .replace("&emsp;", "　")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&mdash;", "—")
                .replace("&ndash;", "–")
                .replace("&hellip;", "…")
                .replace("&ldquo;", "“")
                .replace("&rdquo;", "”")
                .replace("&lsquo;", "‘")
                .replace("&rsquo;", "’")
                .replace("&middot;", "·")
                .replace("&colon;", ":", ignoreCase = true)
                .replace("&tab;", "\t", ignoreCase = true)
                .replace("&newline;", "\n", ignoreCase = true)
                .replace("&copy;", "©")
                .replace("&reg;", "®")
                .replace("&times;", "×")
                .replace("&divide;", "÷")
                .replace("&plusmn;", "±")
            out = Regex("&#x([0-9a-fA-F]+);").replace(out) { m ->
                val hex = m.groupValues[1].trimStart('0').ifEmpty { "0" }
                val cp = if (hex.length <= 6) hex.toIntOrNull(16) else null
                if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
            }
            out = Regex("&#(\\d+);").replace(out) { m ->
                val dec = m.groupValues[1].trimStart('0').ifEmpty { "0" }
                val cp = if (dec.length <= 7) dec.toIntOrNull() else null
                if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
            }
            return out.replace("&amp;", "&")
        }

        private fun isCjkOrFullwidth(ch: Char): Boolean {
            val code = ch.code
            return (code in 0x4E00..0x9FFF) ||
                (code in 0x3400..0x4DBF) ||
                (code in 0x3000..0x303F) ||
                (code in 0xFF00..0xFFEF) ||
                (code in 0x2000..0x206F)
        }

        internal fun recoverMarkdownFromPdfText(rawText: String): String {
            val lines = sanitizeXmlText(rawText.replace("\u00AD", ""))
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .split('\n')
            val out = mutableListOf<String>()
            val paraBuf = StringBuilder()

            fun flushPara() {
                if (paraBuf.isNotEmpty()) {
                    out += paraBuf.toString().trim()
                    paraBuf.clear()
                }
            }

            val bulletRegex = Regex("^[•·●▪◦\\-*]\\s+(.+)$")
            val numberedHeadingRegex = Regex("^(第[零〇一二两三四五六七八九十百0-9]+[章节条款回]|\\d+(?:\\.\\d+){0,2}[\\s、.])\\s*\\S{2,36}$")
            val sentenceEndChars = setOf('。', '！', '？', '!', '?', '；', ';', '”', '’', '.', '…')

            for (rawLine in lines) {
                val line = rawLine.trim()
                if (line.isEmpty()) {
                    flushPara()
                    continue
                }
                val bulletMatch = bulletRegex.matchEntire(line)
                if (bulletMatch != null) {
                    flushPara()
                    out += "- ${bulletMatch.groupValues[1].trim()}"
                    continue
                }
                if (numberedHeadingRegex.matches(line) && !line.endsWith("。") && !line.endsWith(".")) {
                    flushPara()
                    val level = if (line.count { it == '.' } >= 2) "###" else "##"
                    out += "$level $line"
                    continue
                }
                if (paraBuf.isEmpty()) {
                    paraBuf.append(line)
                } else {
                    val last = paraBuf.last()
                    val first = line.first()
                    if (!isCjkOrFullwidth(last) && !isCjkOrFullwidth(first)) {
                        paraBuf.append(' ')
                    }
                    paraBuf.append(line)
                }
                if (line.last() in sentenceEndChars && line.length < 36) {
                    flushPara()
                }
            }
            flushPara()
            return out.joinToString("\n\n")
        }

        internal fun decodeLegacy8BitText(bytes: ByteArray, offset: Int, length: Int, lidHint: Int? = null): String {
            if (length <= 0 || offset !in bytes.indices) return ""
            val safeLen = minOf(length, bytes.size - offset)
            val slice = bytes.copyOfRange(offset, offset + safeLen)

            val preferredCharset = when (lidHint) {
                0x0804, 0x1004 -> runCatching { Charset.forName("GB18030") }.getOrNull()
                0x0404, 0x0C04, 0x1404 -> runCatching { Charset.forName("Big5") }.getOrNull()
                0x0411 -> runCatching { Charset.forName("Shift_JIS") }.getOrNull()
                0x0412 -> runCatching { Charset.forName("EUC-KR") }.getOrNull()
                else -> null
            }
            if (preferredCharset != null && tryDecodeStrict(slice, preferredCharset) != null) {
                return tryDecodeStrict(slice, preferredCharset)!!
            }

            // Detect genuine CJK double-byte GBK sequences vs single-byte Western punctuation (0x91..0x97 / 0xA0..0xFF)
            if (looksLikeGbkBytes(slice)) {
                val gb = runCatching { Charset.forName("GB18030") }.getOrNull()
                if (gb != null) {
                    tryDecodeStrict(slice, gb)?.let { return it }
                }
            }
            return tryDecodeStrict(slice, Charset.forName("windows-1252"))
                ?: decodeBytesWithCharsetFallback(slice)
        }

        private fun looksLikeGbkBytes(bytes: ByteArray): Boolean {
            var i = 0
            var gbkPairs = 0
            var highBytes = 0
            while (i < bytes.size) {
                val b1 = bytes[i].toInt() and 0xFF
                if (b1 >= 0x80) {
                    highBytes++
                    if (b1 in 0x81..0xFE && i + 1 < bytes.size) {
                        val b2 = bytes[i + 1].toInt() and 0xFF
                        if (b2 in 0x40..0xFE && b2 != 0x7F) {
                            gbkPairs++
                            i += 2
                            continue
                        }
                    }
                    return false
                }
                i++
            }
            return highBytes > 0 && gbkPairs > 0
        }

        internal fun decodeBytesWithCharsetFallback(
            bytes: ByteArray,
            preferHtmlMetaCharset: Boolean = false
        ): String {
            if (bytes.isEmpty()) return ""
            if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
                return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            }
            if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            }
            if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            }

            // Detect BOM-less UTF-16LE / UTF-16BE by null-byte parity on ASCII intervals
            detectBomlessUtf16(bytes)?.let { charset ->
                return String(bytes, charset)
            }

            val headAscii = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1)
            val declaredCharset = if (preferHtmlMetaCharset) {
                Regex("charset\\s*=\\s*['\"]?([a-zA-Z0-9._-]+)", RegexOption.IGNORE_CASE)
                    .find(headAscii)?.groupValues?.get(1)?.trim()?.uppercase()
            } else if (headAscii.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("<?xml", ignoreCase = true)) {
                Regex("""<\?xml[^>]*encoding\s*=\s*['"]([a-zA-Z0-9._-]+)['"]""", RegexOption.IGNORE_CASE)
                    .find(headAscii)?.groupValues?.get(1)?.trim()?.uppercase()
            } else {
                null
            }
            if (!declaredCharset.isNullOrBlank() && declaredCharset != "UTF-8" && declaredCharset != "UTF8") {
                val mapped = when (declaredCharset) {
                    "GB2312", "GBK", "CP936", "X-GBK" -> runCatching { Charset.forName("GB18030") }.getOrNull()
                    "BIG5", "BIG-5", "CP950" -> runCatching { Charset.forName("Big5") }.getOrNull()
                    else -> runCatching { Charset.forName(declaredCharset) }.getOrNull()
                }
                if (mapped != null) {
                    tryDecodeStrict(bytes, mapped)?.let { return it }
                }
            }

            tryDecodeStrict(bytes, Charsets.UTF_8)?.let { return it }

            val gb = runCatching { Charset.forName("GB18030") }.getOrNull()
            val big5 = runCatching { Charset.forName("Big5") }.getOrNull()
            val sjis = runCatching { Charset.forName("Shift_JIS") }.getOrNull()
            val eucKr = runCatching { Charset.forName("EUC-KR") }.getOrNull()

            val candidates = listOfNotNull(
                gb?.let { tryDecodeStrict(bytes, it)?.let { txt -> "GB" to txt } },
                big5?.let { tryDecodeStrict(bytes, it)?.let { txt -> "BIG5" to txt } },
                sjis?.let { tryDecodeStrict(bytes, it)?.let { txt -> "SJIS" to txt } },
                eucKr?.let { tryDecodeStrict(bytes, it)?.let { txt -> "EUCKR" to txt } }
            )
            if (candidates.isNotEmpty()) {
                val best = candidates.maxByOrNull { (tag, txt) ->
                    scoreDecodedLegacyScript(tag, txt)
                }
                if (best != null) return best.second
            }
            return String(bytes, gb ?: Charsets.ISO_8859_1)
        }

        private fun scoreDecodedLegacyScript(tag: String, text: String): Int {
            val sampleLen = minOf(text.length, 4096)
            var cjk = 0
            var hiragana = 0
            var fullWidthKatakana = 0
            var halfWidthKana = 0
            var commonHangul = 0
            var rareHangul = 0
            var weird = 0
            for (i in 0 until sampleLen) {
                val ch = text[i]
                val c = ch.code
                when {
                    c in 0x3041..0x309F -> hiragana++
                    c in 0x30A0..0x30FF -> fullWidthKatakana++
                    c in 0xAC00..0xD7AF -> {
                        if (ch in COMMON_KOREAN_HANGUL) commonHangul++ else rareHangul++
                    }
                    c in 0x4E00..0x9FA5 -> cjk++
                    c in 0xFF61..0xFF9F -> halfWidthKana++ // Half-width Katakana is classic GBK-as-SJIS mojibake
                    c > 0x7F && c !in 0x3000..0x303F && c !in 0xFF00..0xFF60 && c !in 0x2000..0x206F -> weird++
                }
            }
            return when (tag) {
                "SJIS" -> hiragana * 12 + fullWidthKatakana * 6 + cjk * 2 - halfWidthKana * 8 - weird * 4
                "EUCKR" -> commonHangul * 10 + rareHangul * 1 + cjk * 1 - halfWidthKana * 6 - weird * 4
                "BIG5" -> cjk * 3 - halfWidthKana * 6 - weird * 4 - (if (hiragana == 0 && commonHangul == 0) 2 else 0)
                else -> cjk * 5 + 4 - halfWidthKana * 6 - weird * 4 // Prefer GB18030 on pure Hanzi ties
            }
        }

        // Top high-frequency modern Korean Hangul syllables (particles, endings, common roots)
        // to distinguish real EUC-KR text from GBK byte sequences that coincidentally map to rare Hangul.
        private val COMMON_KOREAN_HANGUL =
            "이다는은을를의에가로한하고서기수도지리어인대사정스트문국요습니있합되것들보나만자전시무우아오여유야예와위워의입출입코테디파버전작성정확인안내"
                .toHashSet()

        private fun detectBomlessUtf16(bytes: ByteArray): Charset? {
            if (bytes.size < 4 || bytes.size % 2 != 0) return null
            val samplePairs = minOf(512, bytes.size / 2)
            var evenZeros = 0
            var oddZeros = 0
            for (i in 0 until samplePairs) {
                if (bytes[i * 2] == 0.toByte() && bytes[i * 2 + 1] != 0.toByte()) evenZeros++
                if (bytes[i * 2 + 1] == 0.toByte() && bytes[i * 2] != 0.toByte()) oddZeros++
            }
            if (oddZeros == 0 && evenZeros == 0) return null
            val threshold = maxOf(2, samplePairs / 6)
            return when {
                oddZeros >= threshold && oddZeros > evenZeros * 3 -> Charsets.UTF_16LE
                evenZeros >= threshold && evenZeros > oddZeros * 3 -> Charsets.UTF_16BE
                else -> null
            }
        }

        private fun cjkCommonScore(text: String): Int {
            var score = 0
            val sampleLen = minOf(text.length, 4096)
            for (i in 0 until sampleLen) {
                val c = text[i].code
                if (c in 0x4E00..0x9FA5) score++
            }
            return score
        }

        private fun tryDecodeStrict(bytes: ByteArray, charset: Charset): String? = runCatching {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
    }
}
