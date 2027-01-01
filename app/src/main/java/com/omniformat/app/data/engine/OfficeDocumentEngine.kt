package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Pure offline OOXML Office document engine (`DOCX`, `XLSX`, `PPTX`) using standard `ZipFile` +
 * DOM XML parsing, with zero heavy desktop dependencies.
 */
@Singleton
class OfficeDocumentEngine @Inject constructor(
    private val documentConverter: DocumentConverter
) {

    data class TextRun(
        val text: String,
        val isBold: Boolean = false,
        val isItalic: Boolean = false,
        val isUnderline: Boolean = false,
        val isStrike: Boolean = false,
        val isCode: Boolean = false,
        val fontSizePt: Float? = null,
        val colorHex: String? = null,
        val fontFamily: String? = null
    )

    data class DocxBlock(
        val text: String = "",
        val runs: List<TextRun> = emptyList(),
        val headingLevel: Int = 0,
        val isBullet: Boolean = false,
        val listMarker: String? = null,
        val isQuote: Boolean = false,
        val isCode: Boolean = false,
        val isRule: Boolean = false,
        val isBold: Boolean = false,
        val isItalic: Boolean = false,
        val isUnderline: Boolean = false,
        val fontSizePt: Float? = null,
        val textColorHex: String? = null,
        val fontFamily: String? = null,
        val alignment: Int = 0, // 0 = left/normal, 1 = center, 2 = right, 3 = justify
        val spaceBeforePt: Float? = null,
        val spaceAfterPt: Float? = null,
        val lineSpacingMult: Float? = null,
        val leftIndentPt: Float = 0f,
        val firstLineIndentPt: Float = 0f,
        val tabStopsPt: List<Float> = emptyList(),
        val keepNext: Boolean = false,
        val pageBreakBefore: Boolean = false,
        val pageWidthPt: Float? = null,
        val pageHeightPt: Float? = null,
        val pageMarginH: Float? = null,
        val pageMarginV: Float? = null,
        val tableRows: List<List<String>> = emptyList(),
        val tableColWidthFractions: List<Float> = emptyList(),
        val imageBytes: ByteArray? = null,
        val imageMime: String = "image/png",
        val imageName: String = "",
        val imageWidthPt: Float? = null,
        val imageHeightPt: Float? = null,
        val imageAlignment: Int = 1 // 0 = left, 1 = center, 2 = right
    )

    data class XlsxSheet(
        val name: String,
        val rows: List<List<String>>
    )

    data class PptxSlide(
        val index: Int,
        val lines: List<String>,
        val notes: String,
        val images: List<Pair<ByteArray, String>> = emptyList(),
        val tables: List<List<List<String>>> = emptyList()
    )

    suspend fun convertOffice(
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
        onProgress(0.15f)
        when {
            sourceFormat == FileFormat.DOC -> convertFromDoc(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.DOCX -> convertFromDocx(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.XLS -> convertFromXls(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.XLSX -> convertFromXlsx(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.PPT -> convertFromPpt(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.PPTX -> convertFromPptx(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            targetFormat == FileFormat.DOCX -> convertToDocx(sourceFile, sourceFormat, quality, outputFile, enableScannedPdfOcr, ocrScript, onProgress)
            targetFormat == FileFormat.XLSX -> convertToXlsx(sourceFile, sourceFormat, quality, baseTitle, outputFile, enableScannedPdfOcr, ocrScript, onProgress)
            else -> throw UnsupportedOperationException("办公引擎暂不支持 ${sourceFormat.label} → ${targetFormat.label}")
        }
    }

    // ---------------------------------------------------------------- DOC (Legacy MS-DOC)

    private suspend fun convertFromDoc(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val blocks = LegacyDocParser.extractBlocks(
            sourceFile = sourceFile,
            documentConverter = documentConverter,
            docxBlockParser = ::parseDocxBlocks
        )
        onProgress(0.50f)
        exportDocBlocks(blocks, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    // ---------------------------------------------------------------- DOCX

    private suspend fun convertFromDocx(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        if (targetFormat == FileFormat.ZIP) {
            extractZipMediaEntries(sourceFile, "word/media/", outputFile, onProgress)
            return
        }
        val blocks = parseDocxBlocks(sourceFile)
        onProgress(0.50f)
        exportDocBlocks(blocks, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    private suspend fun exportDocBlocks(
        blocks: List<DocxBlock>,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        when (targetFormat) {
            FileFormat.DOCX -> {
                writeDocxBlocks(blocks, outputFile)
                onProgress(0.95f)
            }
            FileFormat.MARKDOWN -> {
                outputFile.writeText(docxBlocksToMarkdown(blocks), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.TXT -> {
                outputFile.writeText(docxBlocksToPlainText(blocks), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.HTML -> {
                outputFile.writeText(documentConverter.renderRichBlocksToHtml(blocks, baseTitle), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.PDF -> {
                documentConverter.renderRichBlocksToPdf(
                    blocks = blocks,
                    quality = quality,
                    outputFile = outputFile,
                    landscape = false,
                    onProgress = onProgress
                )
            }
            else -> throw UnsupportedOperationException("Word 文档暂不支持导出为 ${targetFormat.label}")
        }
    }

    private suspend fun convertToDocx(
        sourceFile: File,
        sourceFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        enableScannedPdfOcr: Boolean = false,
        ocrScript: com.omniformat.app.domain.model.OcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
        onProgress: (Float) -> Unit
    ) {
        if (sourceFormat == FileFormat.PDF) {
            val richBlocks = documentConverter.extractRichBlocksFromPdf(
                sourceFile = sourceFile,
                quality = quality,
                enableScannedPdfOcr = enableScannedPdfOcr,
                ocrScript = ocrScript,
                onProgress = onProgress
            )
            writeDocxBlocks(richBlocks, outputFile)
            onProgress(0.95f)
            return
        }

        val isHtml = sourceFormat == FileFormat.HTML
        val raw = documentConverter.readTextWithCharsetFallback(sourceFile, isHtml = isHtml)
        onProgress(0.45f)
        when (sourceFormat) {
            FileFormat.HTML -> {
                val richBlocks = documentConverter.parseHtmlToRichBlocks(raw, baseDir = sourceFile.parentFile)
                writeDocxBlocks(richBlocks, outputFile)
            }
            FileFormat.MARKDOWN -> {
                val richBlocks = documentConverter.markdownToRichBlocks(raw, baseDir = sourceFile.parentFile)
                writeDocxBlocks(richBlocks, outputFile)
            }
            else -> {
                val plainLines = documentConverter.extractPlainParagraphsForBlocks(raw).map { it.trimEnd() }
                writeMinimalDocx(plainLines, outputFile)
            }
        }
        onProgress(0.95f)
    }

    // ---------------------------------------------------------------- XLS / XLSX

    private suspend fun convertFromXls(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val sheets = LegacyXlsParser.extractSheets(sourceFile, documentConverter, ::parseXlsxSheets)
        require(sheets.isNotEmpty()) { "XLS 文件不包含任何工作表" }
        onProgress(0.45f)
        exportSheets(sheets, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    private suspend fun convertFromXlsx(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val sheets = parseXlsxSheets(sourceFile)
        require(sheets.isNotEmpty()) { "XLSX 文件不包含任何工作表" }
        onProgress(0.45f)
        exportSheets(sheets, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    internal suspend fun exportSheets(
        sheets: List<XlsxSheet>,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val firstRows = sheets.first().rows
        when (targetFormat) {
            FileFormat.XLSX -> {
                writeMultiSheetXlsx(sheets, outputFile)
                onProgress(0.95f)
            }
            FileFormat.CSV -> {
                outputFile.writeText(rowsToDelimited(firstRows, ','), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.TSV -> {
                outputFile.writeText(rowsToDelimited(firstRows, '\t'), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.JSON -> {
                val root = JSONArray()
                sheets.forEach { sheet ->
                    root.put(
                        JSONObject().apply {
                            put("sheet", sheet.name)
                            put("rows", JSONArray(sheet.rows.map { JSONArray(it) }))
                        }
                    )
                }
                outputFile.writeText(root.toString(2), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.ZIP -> {
                ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                    val used = mutableSetOf<String>()
                    sheets.forEachIndexed { idx, sheet ->
                        val cleanName = sheet.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "sheet_${idx + 1}" }
                        var entryName = "$cleanName.csv"
                        var suffix = 2
                        while (!used.add(entryName)) {
                            entryName = "${cleanName}_$suffix.csv"
                            suffix++
                        }
                        zos.putNextEntry(ZipEntry(entryName))
                        zos.write(rowsToDelimited(sheet.rows, ',').toByteArray(Charsets.UTF_8))
                        zos.closeEntry()
                    }
                    zos.flush()
                }
                onProgress(0.95f)
            }
            FileFormat.MARKDOWN -> {
                outputFile.writeText(xlsxToMarkdown(sheets), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.HTML -> {
                val htmlBody = buildString {
                    sheets.forEach { sheet ->
                        append("<h2>").append(documentConverter.escapeHtmlPublic(sheet.name)).append("</h2>\n")
                        append("<table>\n")
                        sheet.rows.forEachIndexed { rIdx, row ->
                            append("<tr>")
                            val tag = if (rIdx == 0) "th" else "td"
                            row.forEach { cell ->
                                append("<$tag>").append(documentConverter.escapeHtmlPublic(cell)).append("</$tag>")
                            }
                            append("</tr>\n")
                        }
                        append("</table>\n")
                    }
                }
                outputFile.writeText(documentConverter.wrapStyledHtmlPublic(baseTitle, htmlBody), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.PDF -> {
                val maxCols = sheets.maxOfOrNull { s -> s.rows.maxOfOrNull { it.size } ?: 0 } ?: 0
                val richBlocks = buildList {
                    sheets.forEachIndexed { idx, sheet ->
                        add(DocxBlock(text = sheet.name, headingLevel = 2, pageBreakBefore = idx > 0))
                        if (sheet.rows.isNotEmpty()) {
                            add(DocxBlock(tableRows = sheet.rows))
                        }
                    }
                }
                documentConverter.renderRichBlocksToPdf(
                    blocks = richBlocks,
                    quality = quality,
                    outputFile = outputFile,
                    landscape = maxCols > 5,
                    onProgress = onProgress
                )
            }
            else -> throw UnsupportedOperationException("XLSX 暂不支持导出为 ${targetFormat.label}")
        }
    }

    private suspend fun convertToXlsx(
        sourceFile: File,
        sourceFormat: FileFormat,
        quality: QualityPreset,
        baseTitle: String,
        outputFile: File,
        enableScannedPdfOcr: Boolean = false,
        ocrScript: com.omniformat.app.domain.model.OcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
        onProgress: (Float) -> Unit
    ) {
        if (sourceFormat == FileFormat.PDF) {
            val richBlocks = documentConverter.extractRichBlocksFromPdf(
                sourceFile = sourceFile,
                quality = quality,
                enableScannedPdfOcr = enableScannedPdfOcr,
                ocrScript = ocrScript,
                onProgress = { p -> onProgress(0.15f + p * 0.72f) }
            )
            val sheets = extractSheetsFromPdfBlocks(richBlocks, baseTitle.ifBlank { "Sheet1" })
            writeMultiSheetXlsx(sheets, outputFile)
            onProgress(0.95f)
            return
        }
        val raw = documentConverter.readTextWithCharsetFallback(sourceFile)
        onProgress(0.40f)
        val rows: List<List<String>> = when (sourceFormat) {
            FileFormat.CSV -> parseDelimitedRows(raw, ',')
            FileFormat.TSV -> parseDelimitedRows(raw, '\t')
            FileFormat.JSON -> parseJsonToRows(raw)
            else -> throw UnsupportedOperationException("${sourceFormat.label} 暂不支持直接转为 XLSX")
        }
        writeMinimalXlsx(baseTitle.ifBlank { "Sheet1" }, rows, outputFile)
        onProgress(0.95f)
    }

    internal fun extractSheetsFromPdfBlocks(
        blocks: List<DocxBlock>,
        fallbackSheetName: String = "Sheet1"
    ): List<XlsxSheet> {
        val tables = blocks.mapNotNull { block ->
            val cleanedRows = block.tableRows
                .map { row -> row.map { it.trim() } }
                .filter { row -> row.any { it.isNotEmpty() } }
            cleanedRows.takeIf { it.isNotEmpty() }
        }
        if (tables.isNotEmpty()) {
            return tables.mapIndexed { idx, rows ->
                XlsxSheet(name = "Table ${idx + 1}", rows = rows)
            }
        }
        val fallbackRows = buildList {
            blocks.forEach { block ->
                val rawText = if (block.runs.isNotEmpty()) {
                    block.runs.joinToString("") { it.text }
                } else {
                    block.text
                }
                rawText.lines().forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) {
                        val cells = when {
                            '\t' in trimmed -> trimmed.split('\t').map { it.trim() }
                            Regex("\\s{2,}").containsMatchIn(trimmed) ->
                                trimmed.split(Regex("\\s{2,}")).map { it.trim() }.filter { it.isNotEmpty() }
                            else -> listOf(trimmed)
                        }
                        if (cells.any { it.isNotEmpty() }) {
                            add(cells)
                        }
                    }
                }
            }
        }
        return listOf(XlsxSheet(name = fallbackSheetName.ifBlank { "Sheet1" }, rows = fallbackRows))
    }

    // ---------------------------------------------------------------- PPT / PPTX

    private suspend fun convertFromPpt(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val slides = LegacyPptParser.extractSlides(sourceFile, ::parsePptxSlides)
        require(slides.isNotEmpty()) { "PPT 文件不包含任何幻灯片内容" }
        onProgress(0.50f)
        exportSlides(slides, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    private suspend fun convertFromPptx(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        if (targetFormat == FileFormat.ZIP) {
            extractZipMediaEntries(sourceFile, "ppt/media/", outputFile, onProgress)
            return
        }
        val needImages = targetFormat !in setOf(FileFormat.TXT, FileFormat.MARKDOWN)
        val slides = parsePptxSlides(sourceFile, includeImages = needImages)
        require(slides.isNotEmpty()) { "PPTX 文件不包含任何幻灯片内容" }
        onProgress(0.50f)
        exportSlides(slides, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    private suspend fun exportSlides(
        slides: List<PptxSlide>,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val md = buildString {
            slides.forEach { slide ->
                append("## Slide ${slide.index}\n\n")
                slide.lines.forEach { line ->
                    append("- ").append(line).append('\n')
                }
                slide.tables.forEach { tableRows ->
                    if (tableRows.isNotEmpty()) {
                        append('\n')
                        val cols = tableRows.maxOf { it.size }.coerceAtLeast(1)
                        tableRows.forEachIndexed { rIdx, row ->
                            val padded = List(cols) { c -> row.getOrElse(c) { "" }.replace("|", "\\|") }
                            append("| ").append(padded.joinToString(" | ")).append(" |\n")
                            if (rIdx == 0) {
                                append("| ").append(List(cols) { "---" }.joinToString(" | ")).append(" |\n")
                            }
                        }
                    }
                }
                if (slide.notes.isNotBlank()) {
                    append("\n> Notes: ").append(slide.notes.replace('\n', ' ')).append('\n')
                }
                append('\n')
            }
        }.trim()

        when (targetFormat) {
            FileFormat.MARKDOWN -> {
                outputFile.writeText(md, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.TXT -> {
                val txt = buildString {
                    slides.forEach { slide ->
                        append("=== Slide ${slide.index} ===\n")
                        slide.lines.forEach { append(it).append('\n') }
                        slide.tables.forEach { tableRows ->
                            tableRows.forEach { row -> append(row.joinToString("\t")).append('\n') }
                        }
                        if (slide.notes.isNotBlank()) {
                            append("[Notes] ").append(slide.notes).append('\n')
                        }
                        append('\n')
                    }
                }.trim()
                outputFile.writeText(txt, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.HTML -> {
                val richBlocks = slidesToRichBlocks(slides)
                outputFile.writeText(documentConverter.renderRichBlocksToHtml(richBlocks, baseTitle), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.PDF -> {
                val richBlocks = slidesToRichBlocks(slides)
                documentConverter.renderRichBlocksToPdf(
                    blocks = richBlocks,
                    quality = quality,
                    outputFile = outputFile,
                    landscape = true,
                    onProgress = onProgress
                )
            }
            else -> throw UnsupportedOperationException("演示文稿暂不支持导出为 ${targetFormat.label}")
        }
    }

    private fun slidesToRichBlocks(slides: List<PptxSlide>): List<DocxBlock> = buildList {
        slides.forEachIndexed { idx, slide ->
            val firstLine = slide.lines.firstOrNull()?.takeIf { it.length <= 72 }
            val title = if (firstLine != null) "Slide ${slide.index} · $firstLine" else "Slide ${slide.index}"
            add(DocxBlock(text = title, headingLevel = 2, pageBreakBefore = idx > 0))
            val bodyLines = if (firstLine != null) slide.lines.drop(1) else slide.lines
            bodyLines.forEach { line ->
                add(DocxBlock(text = line, isBullet = true))
            }
            slide.tables.forEach { tableRows ->
                if (tableRows.isNotEmpty()) {
                    add(DocxBlock(tableRows = tableRows))
                }
            }
            slide.images.forEachIndexed { imgIdx, (bytes, mime) ->
                add(
                    DocxBlock(
                        imageBytes = bytes,
                        imageMime = mime,
                        imageName = "slide_${slide.index}_img_${imgIdx + 1}"
                    )
                )
            }
            if (slide.notes.isNotBlank()) {
                add(DocxBlock(text = "Notes: ${slide.notes.replace('\n', ' ')}", isQuote = true))
            }
        }
    }

    // ---------------------------------------------------------------- shared OOXML parsers & writers

    private data class DocxStyleDef(
        val styleId: String = "",
        val basedOn: String? = null,
        val headingLevel: Int = 0,
        val fontSizePt: Float? = null,
        val fontFamily: String? = null,
        val colorHex: String? = null,
        val isBold: Boolean? = null,
        val isItalic: Boolean? = null,
        val isUnderline: Boolean? = null,
        val alignment: Int? = null,
        val spaceBeforePt: Float? = null,
        val spaceAfterPt: Float? = null,
        val lineSpacingMult: Float? = null,
        val leftIndentPt: Float? = null,
        val firstLineIndentPt: Float? = null
    )

    private data class ParsedDocxImageRef(
        val relId: String,
        val widthPt: Float?,
        val heightPt: Float?,
        val explicitAlign: Int?
    )

    internal fun parseDocxBlocks(file: File): List<DocxBlock> {
        val blocks = mutableListOf<DocxBlock>()
        ZipFile(file).use { zip ->
            val docEntry = zip.getEntry("word/document.xml")
                ?: throw IllegalArgumentException("无效的 DOCX 文件（缺少 word/document.xml）")
            val relMap = parseOoxmlRels(zip, "word/_rels/document.xml.rels", "word")
            val (defaultStyle, styleMap) = parseDocxStyles(zip)
            val dom = zip.getInputStream(docEntry).use { parseXml(it) }
            val body = findFirstChildByLocalName(dom.documentElement, "body") ?: dom.documentElement

            fun attrVal(el: Element, localAttrName: String = "val"): String {
                val attrs = el.attributes
                for (j in 0 until attrs.length) {
                    val attr = attrs.item(j)
                    if (localName(attr).equals(localAttrName, ignoreCase = true) && attr.nodeValue.isNotBlank()) {
                        return attr.nodeValue
                    }
                }
                return ""
            }

            // Parse <w:sectPr> page size & margins (twips -> points: 1 pt = 20 twips)
            var docPageW: Float? = null
            var docPageH: Float? = null
            var docMarginH: Float? = null
            var docMarginV: Float? = null
            val sectPr = findFirstChildByLocalName(body, "sectPr")
            if (sectPr != null) {
                findFirstChildByLocalName(sectPr, "pgSz")?.let { pgSz ->
                    val wTw = attrVal(pgSz, "w").toFloatOrNull()
                    val hTw = attrVal(pgSz, "h").toFloatOrNull()
                    val orient = attrVal(pgSz, "orient").lowercase()
                    if (wTw != null && hTw != null && wTw > 1000f && hTw > 1000f) {
                        var wPt = wTw / 20f
                        var hPt = hTw / 20f
                        if (orient == "landscape" && wPt < hPt) {
                            val tmp = wPt; wPt = hPt; hPt = tmp
                        }
                        docPageW = wPt.coerceIn(200f, 1684f)
                        docPageH = hPt.coerceIn(200f, 2384f)
                    }
                }
                findFirstChildByLocalName(sectPr, "pgMar")?.let { pgMar ->
                    val leftTw = attrVal(pgMar, "left").toFloatOrNull()
                    val rightTw = attrVal(pgMar, "right").toFloatOrNull()
                    val topTw = attrVal(pgMar, "top").toFloatOrNull()
                    val bottomTw = attrVal(pgMar, "bottom").toFloatOrNull()
                    val avgH = listOfNotNull(leftTw, rightTw).takeIf { it.isNotEmpty() }?.average()?.toFloat()
                    val avgV = listOfNotNull(topTw, bottomTw).takeIf { it.isNotEmpty() }?.average()?.toFloat()
                    if (avgH != null) docMarginH = (avgH / 20f).coerceIn(24f, 108f)
                    if (avgV != null) docMarginV = (avgV / 20f).coerceIn(24f, 108f)
                }
            }

            fun parseColorHex(el: Element?): String? {
                if (el == null) return null
                val raw = attrVal(el, "val").trim().removePrefix("#").uppercase()
                if (raw.length != 6 || raw == "AUTO") return null
                return if (raw.all { it in '0'..'9' || it in 'A'..'F' }) raw else null
            }

            fun parseFontFamily(rPr: Element?): String? {
                val rFonts = rPr?.let { findFirstChildByLocalName(it, "rFonts") } ?: return null
                val eastAsia = attrVal(rFonts, "eastAsia").trim()
                val ascii = attrVal(rFonts, "ascii").trim()
                val hAnsi = attrVal(rFonts, "hAnsi").trim()
                val chosen = eastAsia.ifBlank { ascii.ifBlank { hAnsi } }
                return chosen.takeIf { it.isNotBlank() }
            }

            fun parseBoolProp(rPr: Element?, tag: String): Boolean? {
                val el = rPr?.let { findFirstChildByLocalName(it, tag) } ?: return null
                val v = attrVal(el, "val").lowercase()
                return v != "0" && v != "false" && v != "none"
            }

            fun parseHalfPtSize(rPr: Element?): Float? {
                val sz = rPr?.let { findFirstChildByLocalName(it, "sz") }
                    ?: rPr?.let { findFirstChildByLocalName(it, "szCs") }
                    ?: return null
                val halfPts = attrVal(sz, "val").toFloatOrNull() ?: return null
                return (halfPts / 2f).takeIf { it in 5f..120f }
            }

            fun extractDrawingImages(container: Element): List<ParsedDocxImageRef> {
                val refs = mutableListOf<ParsedDocxImageRef>()
                fun parseCssLengthPt(style: String, prop: String): Float? {
                    val m = Regex("""(?:^|;)\s*$prop\s*:\s*([0-9]+(?:\.[0-9]+)?)\s*(pt|px|in|cm|mm)""", RegexOption.IGNORE_CASE)
                        .find(style) ?: return null
                    val v = m.groupValues[1].toFloatOrNull() ?: return null
                    return when (m.groupValues[2].lowercase()) {
                        "pt" -> v
                        "px" -> v * 0.75f
                        "in" -> v * 72f
                        "cm" -> v * (72f / 2.54f)
                        "mm" -> v * (72f / 25.4f)
                        else -> v
                    }
                }
                fun walk(n: Node, curW: Float?, curH: Float?, curAlign: Int?) {
                    if (n is Element) {
                        val ln = localName(n)
                        if (ln == "Fallback") return
                        var nextW = curW
                        var nextH = curH
                        var nextAlign = curAlign
                        if (ln == "inline" || ln == "anchor") {
                            findFirstChildByLocalName(n, "extent")?.let { extEl ->
                                val cx = attrVal(extEl, "cx").toLongOrNull()
                                val cy = attrVal(extEl, "cy").toLongOrNull()
                                if (cx != null && cy != null && cx > 0L && cy > 0L) {
                                    nextW = (cx / 12700.0).toFloat()
                                    nextH = (cy / 12700.0).toFloat()
                                }
                            }
                            if (ln == "anchor") {
                                val posH = findFirstChildByLocalName(n, "positionH")
                                val alignTxt = posH?.let { findFirstChildByLocalName(it, "align") }?.textContent?.trim()?.lowercase()
                                nextAlign = when (alignTxt) {
                                    "left" -> 0
                                    "center" -> 1
                                    "right" -> 2
                                    else -> nextAlign
                                }
                            }
                        } else if (ln == "shape") {
                            val styleAttr = n.getAttribute("style")
                            if (styleAttr.isNotBlank()) {
                                nextW = parseCssLengthPt(styleAttr, "width") ?: nextW
                                nextH = parseCssLengthPt(styleAttr, "height") ?: nextH
                            }
                        } else if (ln == "blip") {
                            val rId = attrVal(n, "embed").ifBlank { attrVal(n, "link") }
                            if (rId.isNotBlank()) {
                                refs += ParsedDocxImageRef(rId, nextW, nextH, nextAlign)
                            }
                            return
                        } else if (ln == "imagedata") {
                            val rId = attrVal(n, "id")
                            if (rId.isNotBlank()) {
                                refs += ParsedDocxImageRef(rId, nextW, nextH, nextAlign)
                            }
                            return
                        }
                        val children = n.childNodes
                        for (k in 0 until children.length) {
                            walk(children.item(k), nextW, nextH, nextAlign)
                        }
                    }
                }
                walk(container, null, null, null)
                return refs
            }

            fun emitImageRef(ref: ParsedDocxImageRef, defaultAlign: Int, pageBreak: Boolean): Boolean {
                val zipPath = relMap[ref.relId] ?: return false
                val imgEntry = zip.getEntry(zipPath) ?: return false
                val bytes = try {
                    zip.getInputStream(imgEntry).use {
                        BoundedStreamReader.readBoundedBytes(it, MAX_DOCX_IMAGE_BYTES, "DOCX 图片 $zipPath")
                    }
                } catch (e: IllegalArgumentException) {
                    throw e
                } catch (_: Exception) {
                    return false
                }
                if (bytes.isEmpty()) return false
                val ext = zipPath.substringAfterLast('.', "png").lowercase()
                val mime = extToImageMime(ext)
                blocks += DocxBlock(
                    imageBytes = bytes,
                    imageMime = mime,
                    imageName = zipPath.substringAfterLast('/'),
                    imageWidthPt = ref.widthPt?.takeIf { it in 12f..1200f },
                    imageHeightPt = ref.heightPt?.takeIf { it in 12f..1600f },
                    imageAlignment = ref.explicitAlign ?: defaultAlign,
                    pageBreakBefore = pageBreak
                )
                return true
            }

            var pendingPageBreak = false

            fun parseContainer(container: Element) {
                val children = container.childNodes
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    val ln = localName(node)
                    if (ln == "Fallback") continue
                    when (ln) {
                        "p" -> {
                            val pPr = findFirstChildByLocalName(node, "pPr")
                            val pStyleId = pPr?.let { findFirstChildByLocalName(it, "pStyle") }
                                ?.let { attrVal(it, "val") }
                                ?.trim()
                                ?.lowercase()
                                .orEmpty()
                            val resolvedStyle = styleMap[pStyleId] ?: defaultStyle
                            val outlineLvl = pPr?.let { findFirstChildByLocalName(it, "outlineLvl") }
                                ?.let { attrVal(it, "val").toIntOrNull() }
                                ?.takeIf { it in 0..5 }
                                ?.plus(1)
                            val heading = outlineLvl ?: resolvedStyle.headingLevel.takeIf { it > 0 } ?: when {
                                pStyleId == "1" || pStyleId == "title" || pStyleId == "heading1" || pStyleId == "heading 1" ||
                                    pStyleId.contains("标题 1") || pStyleId.contains("标题1") -> 1
                                pStyleId == "2" || pStyleId == "subtitle" || pStyleId == "heading2" || pStyleId == "heading 2" ||
                                    pStyleId.contains("标题 2") || pStyleId.contains("标题2") -> 2
                                pStyleId == "3" || pStyleId == "heading3" || pStyleId == "heading 3" ||
                                    pStyleId.contains("标题 3") || pStyleId.contains("标题3") -> 3
                                else -> 0
                            }
                            val isBullet = pPr?.let { findFirstChildByLocalName(it, "numPr") } != null
                            val jcRaw = pPr?.let { findFirstChildByLocalName(it, "jc") }
                                ?.let { attrVal(it, "val") }
                                ?.lowercase()
                                .orEmpty()
                            val alignment = when (jcRaw) {
                                "center" -> 1
                                "right", "end" -> 2
                                "both", "distribute" -> 3
                                "left", "start" -> 0
                                else -> resolvedStyle.alignment ?: 0
                            }
                            val spacingEl = pPr?.let { findFirstChildByLocalName(it, "spacing") }
                            val spaceBeforePt = spacingEl?.let { attrVal(it, "before").toFloatOrNull()?.div(20f) }
                                ?: resolvedStyle.spaceBeforePt
                            val spaceAfterPt = spacingEl?.let { attrVal(it, "after").toFloatOrNull()?.div(20f) }
                                ?: resolvedStyle.spaceAfterPt
                            val lineSpacingMult = spacingEl?.let { sp ->
                                val lineVal = attrVal(sp, "line").toFloatOrNull()
                                val rule = attrVal(sp, "lineRule").lowercase()
                                if (lineVal != null && lineVal > 0f && (rule.isEmpty() || rule == "auto")) {
                                    (lineVal / 240f).coerceIn(0.9f, 2.5f)
                                } else null
                            } ?: resolvedStyle.lineSpacingMult

                            val indEl = pPr?.let { findFirstChildByLocalName(it, "ind") }
                            val leftIndentPt = indEl?.let {
                                attrVal(it, "left").ifBlank { attrVal(it, "start") }.toFloatOrNull()?.div(20f)
                            } ?: resolvedStyle.leftIndentPt ?: 0f
                            val firstLineIndentPt = indEl?.let {
                                val firstLine = attrVal(it, "firstLine").toFloatOrNull()?.div(20f)
                                val firstChars = attrVal(it, "firstLineChars").toFloatOrNull()?.let { ch ->
                                    (ch / 100f) * (resolvedStyle.fontSizePt ?: 11f)
                                }
                                firstLine ?: firstChars
                            } ?: resolvedStyle.firstLineIndentPt ?: 0f
                            val tabStopsPt = pPr?.let { findFirstChildByLocalName(it, "tabs") }?.let { tabsEl ->
                                directChildrenByLocalName(tabsEl, "tab").mapNotNull { tabEl ->
                                    val tVal = attrVal(tabEl, "val").lowercase()
                                    if (tVal == "clear") null
                                    else attrVal(tabEl, "pos").toFloatOrNull()?.div(20f)?.takeIf { it > 4f }
                                }.sorted()
                            }.orEmpty()
                            val keepNext = pPr?.let { findFirstChildByLocalName(it, "keepNext") } != null

                            val hasPPrPageBreak = pPr?.let { findFirstChildByLocalName(it, "pageBreakBefore") } != null
                            if (hasPPrPageBreak) pendingPageBreak = true

                            val pRPr = pPr?.let { findFirstChildByLocalName(it, "rPr") }
                            val baseBold = parseBoolProp(pRPr, "b") ?: resolvedStyle.isBold ?: false
                            val baseItalic = parseBoolProp(pRPr, "i") ?: resolvedStyle.isItalic ?: false
                            val baseUnderline = parseBoolProp(pRPr, "u") ?: resolvedStyle.isUnderline ?: false
                            val baseSize = parseHalfPtSize(pRPr) ?: resolvedStyle.fontSizePt
                            val baseColor = parseColorHex(pRPr?.let { findFirstChildByLocalName(it, "color") }) ?: resolvedStyle.colorHex
                            val baseFamily = parseFontFamily(pRPr) ?: resolvedStyle.fontFamily

                            // Walk paragraph runs in EXACT document order so images & page breaks stay at their exact flow position
                            val currentRuns = mutableListOf<TextRun>()
                            val emittedImageRelIds = HashSet<String>()

                            fun flushRuns() {
                                val rawJoined = currentRuns.joinToString("") { it.text }
                                val trimmedEnd = rawJoined.trimEnd()
                                // Preserve leading full-width Chinese indent spaces (\u3000), only strip plain ASCII leading spaces
                                val cleanText = trimmedEnd.trimStart(' ', '\t', '\r', '\n')
                                if (cleanText.isNotEmpty()) {
                                    val merged = mergeDocxRuns(currentRuns)
                                    val nonSpaceTotal = merged.sumOf { r -> r.text.count { !it.isWhitespace() } }.coerceAtLeast(1)
                                    val boldCount = merged.filter { it.isBold }.sumOf { r -> r.text.count { !it.isWhitespace() } }
                                    val italicCount = merged.filter { it.isItalic }.sumOf { r -> r.text.count { !it.isWhitespace() } }

                                    val sizeWeights = HashMap<Float, Int>()
                                    val colorWeights = HashMap<String, Int>()
                                    val familyWeights = HashMap<String, Int>()
                                    for (r in merged) {
                                        val w = r.text.count { !it.isWhitespace() }
                                        if (w <= 0) continue
                                        r.fontSizePt?.let { sizeWeights[it] = (sizeWeights[it] ?: 0) + w }
                                        r.colorHex?.let { colorWeights[it] = (colorWeights[it] ?: 0) + w }
                                        r.fontFamily?.let { familyWeights[it] = (familyWeights[it] ?: 0) + w }
                                    }
                                    val dominantSize = sizeWeights.maxByOrNull { it.value }?.key ?: baseSize
                                    val topColor = colorWeights.maxByOrNull { it.value }
                                    val dominantColor = if (topColor != null && topColor.value * 10 >= nonSpaceTotal * 6) {
                                        topColor.key
                                    } else {
                                        baseColor
                                    }
                                    val topFamily = familyWeights.maxByOrNull { it.value }
                                    val dominantFamily = if (topFamily != null && topFamily.value * 10 >= nonSpaceTotal * 6) {
                                        topFamily.key
                                    } else {
                                        baseFamily
                                    }
                                    blocks += DocxBlock(
                                        text = cleanText,
                                        runs = merged,
                                        headingLevel = heading,
                                        isBullet = isBullet,
                                        isBold = heading == 0 && boldCount * 2 >= nonSpaceTotal,
                                        isItalic = italicCount * 2 >= nonSpaceTotal,
                                        isUnderline = merged.all { it.isUnderline || it.text.isBlank() },
                                        fontSizePt = dominantSize,
                                        textColorHex = dominantColor,
                                        fontFamily = dominantFamily,
                                        alignment = alignment,
                                        spaceBeforePt = spaceBeforePt,
                                        spaceAfterPt = spaceAfterPt,
                                        lineSpacingMult = lineSpacingMult,
                                        leftIndentPt = leftIndentPt.coerceIn(0f, 180f),
                                        firstLineIndentPt = firstLineIndentPt.coerceIn(0f, 120f),
                                        tabStopsPt = tabStopsPt,
                                        keepNext = keepNext,
                                        pageBreakBefore = pendingPageBreak
                                    )
                                    pendingPageBreak = false
                                }
                                currentRuns.clear()
                            }

                            fun walkParagraphFlow(parent: Node) {
                                val kids = parent.childNodes
                                for (k in 0 until kids.length) {
                                    val child = kids.item(k) as? Element ?: continue
                                    val cln = localName(child)
                                    if (cln == "Fallback" || cln == "pPr") continue
                                    if (cln == "r") {
                                        val rPr = findFirstChildByLocalName(child, "rPr")
                                        val rBold = parseBoolProp(rPr, "b") ?: baseBold
                                        val rItalic = parseBoolProp(rPr, "i") ?: baseItalic
                                        val rUnderline = parseBoolProp(rPr, "u") ?: baseUnderline
                                        val rStrike = parseBoolProp(rPr, "strike") ?: false
                                        val rSize = parseHalfPtSize(rPr) ?: baseSize
                                        val rColor = parseColorHex(rPr?.let { findFirstChildByLocalName(it, "color") }) ?: baseColor
                                        val rFamily = parseFontFamily(rPr) ?: baseFamily

                                        val runKids = child.childNodes
                                        for (rk in 0 until runKids.length) {
                                            val rNode = runKids.item(rk) as? Element ?: continue
                                            val rln = localName(rNode)
                                            if (rln == "Fallback" || rln == "rPr") continue
                                            when (rln) {
                                                "t" -> {
                                                    val txt = DocumentConverter.sanitizeXmlText(rNode.textContent.orEmpty())
                                                    if (txt.isNotEmpty()) {
                                                        currentRuns += TextRun(
                                                            text = txt,
                                                            isBold = rBold,
                                                            isItalic = rItalic,
                                                            isUnderline = rUnderline,
                                                            isStrike = rStrike,
                                                            fontSizePt = rSize,
                                                            colorHex = rColor,
                                                            fontFamily = rFamily
                                                        )
                                                    }
                                                }
                                                "tab" -> currentRuns += TextRun(text = "\t", fontSizePt = rSize, fontFamily = rFamily)
                                                "br" -> {
                                                    if (attrVal(rNode, "type").equals("page", ignoreCase = true)) {
                                                        flushRuns()
                                                        pendingPageBreak = true
                                                    } else {
                                                        currentRuns += TextRun(text = "\n", fontSizePt = rSize, fontFamily = rFamily)
                                                    }
                                                }
                                                "drawing", "pict", "object", "AlternateContent" -> {
                                                    val imgs = extractDrawingImages(rNode)
                                                    if (imgs.isNotEmpty()) {
                                                        flushRuns()
                                                        val imgDefaultAlign = if (jcRaw.isNotEmpty()) alignment else 1
                                                        for (imgRef in imgs) {
                                                            if (emittedImageRelIds.add("${imgRef.relId}_${blocks.size}")) {
                                                                if (emitImageRef(imgRef, imgDefaultAlign, pendingPageBreak)) {
                                                                    pendingPageBreak = false
                                                                }
                                                            }
                                                        }
                                                    } else if (rln == "AlternateContent") {
                                                        walkParagraphFlow(rNode)
                                                    }
                                                }
                                            }
                                        }
                                    } else if (cln == "drawing" || cln == "pict") {
                                        val imgs = extractDrawingImages(child)
                                        if (imgs.isNotEmpty()) {
                                            flushRuns()
                                            val imgDefaultAlign = if (jcRaw.isNotEmpty()) alignment else 1
                                            for (imgRef in imgs) {
                                                if (emitImageRef(imgRef, imgDefaultAlign, pendingPageBreak)) {
                                                    pendingPageBreak = false
                                                }
                                            }
                                        }
                                    } else {
                                        walkParagraphFlow(child) // AlternateContent (skips Fallback), hyperlink, sdt, ins, smartTag
                                    }
                                }
                            }

                            walkParagraphFlow(node)
                            flushRuns()
                        }
                        "tbl" -> {
                            val gridCols = findFirstChildByLocalName(node, "tblGrid")
                                ?.let { grid ->
                                    directChildrenByLocalName(grid, "gridCol")
                                        .mapNotNull { attrVal(it, "w").toFloatOrNull()?.takeIf { w -> w > 0f } }
                                }
                                .orEmpty()
                            val colFractions = if (gridCols.size >= 2) {
                                val sum = gridCols.sum().coerceAtLeast(1f)
                                gridCols.map { it / sum }
                            } else emptyList()

                            val rows = mutableListOf<List<String>>()
                            val tableImages = mutableListOf<ParsedDocxImageRef>()
                            val trList = directChildrenByLocalName(node, "tr")
                            for (tr in trList) {
                                val cells = mutableListOf<String>()
                                for (tc in directChildrenByLocalName(tr, "tc")) {
                                    tableImages += extractDrawingImages(tc)
                                    val cellText = directChildrenByLocalName(tc, "p")
                                        .map { p -> collectDescendantText(p, setOf("t", "tab", "br")).trim() }
                                        .filter { it.isNotEmpty() }
                                        .joinToString("\n")
                                        .ifBlank { collectDescendantText(tc, setOf("t", "tab", "br")).trim() }
                                    cells += cellText
                                    val span = findFirstChildByLocalName(tc, "tcPr")
                                        ?.let { findFirstChildByLocalName(it, "gridSpan") }
                                        ?.let { attrVal(it, "val").toIntOrNull() }
                                        ?.coerceIn(1, 16) ?: 1
                                    repeat(span - 1) { cells += "" }
                                }
                                if (cells.isNotEmpty()) rows += cells
                            }
                            if (rows.isNotEmpty() && rows.any { r -> r.any { it.isNotBlank() } }) {
                                blocks += DocxBlock(
                                    text = "",
                                    tableRows = rows,
                                    tableColWidthFractions = colFractions,
                                    pageBreakBefore = pendingPageBreak
                                )
                                pendingPageBreak = false
                            }
                            for (imgRef in tableImages.distinctBy { it.relId }) {
                                if (emitImageRef(imgRef, 1, pendingPageBreak)) {
                                    pendingPageBreak = false
                                }
                            }
                        }
                        else -> parseContainer(node) // Traverse <w:sdt>, <w:sdtContent>, <w:txbxContent>, etc.
                    }
                }
            }
            parseContainer(body)

            // Attach document page geometry onto the first emitted block so downstream PDF/DOCX keeps exact layout
            if (blocks.isNotEmpty() && (docPageW != null || docMarginH != null)) {
                blocks[0] = blocks[0].copy(
                    pageWidthPt = docPageW,
                    pageHeightPt = docPageH,
                    pageMarginH = docMarginH,
                    pageMarginV = docMarginV
                )
            }
        }
        return blocks
    }

    private fun mergeDocxRuns(runs: List<TextRun>): List<TextRun> {
        if (runs.isEmpty()) return emptyList()
        val out = mutableListOf<TextRun>()
        for (run in runs) {
            if (run.text.isEmpty()) continue
            val prev = out.lastOrNull()
            if (prev != null &&
                prev.isBold == run.isBold &&
                prev.isItalic == run.isItalic &&
                prev.isUnderline == run.isUnderline &&
                prev.isStrike == run.isStrike &&
                prev.isCode == run.isCode &&
                prev.fontSizePt == run.fontSizePt &&
                prev.colorHex == run.colorHex &&
                prev.fontFamily == run.fontFamily
            ) {
                out[out.lastIndex] = prev.copy(text = prev.text + run.text)
            } else {
                out += run
            }
        }
        // Trim leading plain ASCII spaces & trailing whitespace on outer runs while preserving \u3000 indent
        while (out.isNotEmpty() && out.last().text.isBlank()) out.removeAt(out.lastIndex)
        if (out.isNotEmpty()) {
            out[0] = out.first().copy(text = out.first().text.trimStart(' ', '\t', '\r', '\n'))
            out[out.lastIndex] = out.last().copy(text = out.last().text.trimEnd())
        }
        return out.filter { it.text.isNotEmpty() }
    }

    private fun parseOoxmlRels(zip: ZipFile, relsEntryPath: String, baseDir: String): Map<String, String> {
        val entry = zip.getEntry(relsEntryPath) ?: return emptyMap()
        val dom = try {
            zip.getInputStream(entry).use { parseXml(it) }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (_: Exception) {
            return emptyMap()
        }
        val map = mutableMapOf<String, String>()
        val children = dom.documentElement.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            if (localName(el).equals("Relationship", ignoreCase = true)) {
                val id = el.getAttribute("Id")
                val target = el.getAttribute("Target")
                if (id.isNotBlank() && target.isNotBlank() && !target.startsWith("http", ignoreCase = true)) {
                    map[id] = resolveOoxmlPath(baseDir, target)
                }
            }
        }
        return map
    }

    private fun resolveOoxmlPath(baseDir: String, relativeTarget: String): String {
        val cleanTarget = relativeTarget.replace('\\', '/').trimStart('/')
        if (relativeTarget.startsWith("/")) return cleanTarget
        val segments = mutableListOf<String>()
        if (baseDir.isNotBlank()) {
            segments += baseDir.split('/').filter { it.isNotBlank() }
        }
        for (part in cleanTarget.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments += part
            }
        }
        return segments.joinToString("/")
    }

    private fun extToImageMime(ext: String): String = when (ext.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        else -> "image/png"
    }

    private fun mimeToImageExt(mime: String): String = when {
        mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
        mime.contains("gif") -> "gif"
        mime.contains("webp") -> "webp"
        mime.contains("bmp") -> "bmp"
        else -> "png"
    }

    private fun parseDocxStyles(zip: ZipFile): Pair<DocxStyleDef, Map<String, DocxStyleDef>> {
        val entry = zip.getEntry("word/styles.xml") ?: return DocxStyleDef() to emptyMap()
        val dom = try {
            zip.getInputStream(entry).use { parseXml(it) }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (_: Exception) {
            return DocxStyleDef() to emptyMap()
        }

        fun attr(el: Element, localAttr: String = "val"): String {
            val attrs = el.attributes
            for (j in 0 until attrs.length) {
                val a = attrs.item(j)
                if (localName(a).equals(localAttr, ignoreCase = true) && a.nodeValue.isNotBlank()) {
                    return a.nodeValue
                }
            }
            return ""
        }

        fun extractStyleProps(styleId: String, pPr: Element?, rPr: Element?, nameVal: String, basedOn: String?): DocxStyleDef {
            val outlineLvl = pPr?.let { findFirstChildByLocalName(it, "outlineLvl") }?.let { attr(it, "val").toIntOrNull() }
            val heading = when {
                outlineLvl != null && outlineLvl in 0..5 -> outlineLvl + 1
                nameVal == "title" || nameVal == "heading 1" || nameVal == "heading1" ||
                    nameVal.contains("标题 1") || nameVal.contains("标题1") -> 1
                nameVal == "subtitle" || nameVal == "heading 2" || nameVal == "heading2" ||
                    nameVal.contains("标题 2") || nameVal.contains("标题2") -> 2
                nameVal == "heading 3" || nameVal == "heading3" ||
                    nameVal.contains("标题 3") || nameVal.contains("标题3") -> 3
                nameVal == "heading 4" || nameVal == "heading4" -> 4
                else -> 0
            }
            val jc = pPr?.let { findFirstChildByLocalName(it, "jc") }?.let { attr(it, "val").lowercase() }.orEmpty()
            val align = when (jc) {
                "left", "start" -> 0
                "center" -> 1
                "right", "end" -> 2
                "both", "distribute" -> 3
                else -> null
            }
            val spacingEl = pPr?.let { findFirstChildByLocalName(it, "spacing") }
            val spaceBefore = spacingEl?.let { attr(it, "before").toFloatOrNull()?.div(20f) }
            val spaceAfter = spacingEl?.let { attr(it, "after").toFloatOrNull()?.div(20f) }
            val lineMult = spacingEl?.let { sp ->
                val v = attr(sp, "line").toFloatOrNull()
                val r = attr(sp, "lineRule").lowercase()
                if (v != null && v > 0f && (r.isEmpty() || r == "auto")) (v / 240f).coerceIn(0.9f, 2.5f) else null
            }
            val indEl = pPr?.let { findFirstChildByLocalName(it, "ind") }
            val leftInd = indEl?.let { attr(it, "left").ifBlank { attr(it, "start") }.toFloatOrNull()?.div(20f) }
            val firstInd = indEl?.let { attr(it, "firstLine").toFloatOrNull()?.div(20f) }

            val szPt = rPr?.let { findFirstChildByLocalName(it, "sz") ?: findFirstChildByLocalName(it, "szCs") }
                ?.let { attr(it, "val").toFloatOrNull()?.div(2f) }
                ?.takeIf { it in 5f..120f }
            val rFonts = rPr?.let { findFirstChildByLocalName(it, "rFonts") }
            val fontFam = rFonts?.let {
                attr(it, "eastAsia").trim().ifBlank { attr(it, "ascii").trim().ifBlank { attr(it, "hAnsi").trim() } }
            }?.takeIf { it.isNotBlank() }
            val colorHex = rPr?.let { findFirstChildByLocalName(it, "color") }
                ?.let { attr(it, "val").trim().removePrefix("#").uppercase() }
                ?.takeIf { it.length == 6 && it != "AUTO" && it.all { ch -> ch in '0'..'9' || ch in 'A'..'F' } }
            val bVal = rPr?.let { findFirstChildByLocalName(it, "b") }?.let {
                attr(it, "val").lowercase().let { v -> v != "0" && v != "false" }
            }
            val iVal = rPr?.let { findFirstChildByLocalName(it, "i") }?.let {
                attr(it, "val").lowercase().let { v -> v != "0" && v != "false" }
            }
            val uVal = rPr?.let { findFirstChildByLocalName(it, "u") }?.let {
                attr(it, "val").lowercase().let { v -> v != "none" && v != "0" && v != "false" }
            }
            return DocxStyleDef(
                styleId = styleId,
                basedOn = basedOn,
                headingLevel = heading,
                fontSizePt = szPt,
                fontFamily = fontFam,
                colorHex = colorHex,
                isBold = bVal,
                isItalic = iVal,
                isUnderline = uVal,
                alignment = align,
                spaceBeforePt = spaceBefore,
                spaceAfterPt = spaceAfter,
                lineSpacingMult = lineMult,
                leftIndentPt = leftInd,
                firstLineIndentPt = firstInd
            )
        }

        val docDefaultsEl = findFirstChildByLocalName(dom.documentElement, "docDefaults")
        val defPPr = docDefaultsEl?.let { findFirstChildByLocalName(it, "pPrDefault") }
            ?.let { findFirstChildByLocalName(it, "pPr") }
        val defRPr = docDefaultsEl?.let { findFirstChildByLocalName(it, "rPrDefault") }
            ?.let { findFirstChildByLocalName(it, "rPr") }
        var defaultStyle = extractStyleProps("__default__", defPPr, defRPr, "", null)

        val rawMap = LinkedHashMap<String, DocxStyleDef>()
        for (styleEl in directChildrenByLocalName(dom.documentElement, "style")) {
            val styleId = attr(styleEl, "styleId").trim().lowercase()
            if (styleId.isBlank()) continue
            val nameVal = findFirstChildByLocalName(styleEl, "name")?.let { attr(it, "val") }?.trim()?.lowercase().orEmpty()
            val basedOn = findFirstChildByLocalName(styleEl, "basedOn")?.let { attr(it, "val") }?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            val def = extractStyleProps(
                styleId = styleId,
                pPr = findFirstChildByLocalName(styleEl, "pPr"),
                rPr = findFirstChildByLocalName(styleEl, "rPr"),
                nameVal = nameVal,
                basedOn = basedOn
            )
            rawMap[styleId] = def
            if (attr(styleEl, "default") == "1" && attr(styleEl, "type").equals("paragraph", ignoreCase = true)) {
                defaultStyle = mergeStyleDef(defaultStyle, def)
            }
        }

        // Resolve basedOn inheritance chain (guarded against cycles)
        val resolved = HashMap<String, DocxStyleDef>()
        fun resolveStyle(id: String, visited: MutableSet<String>): DocxStyleDef {
            resolved[id]?.let { return it }
            val raw = rawMap[id] ?: return defaultStyle
            val parent = if (raw.basedOn != null && visited.add(raw.basedOn)) {
                resolveStyle(raw.basedOn, visited)
            } else {
                defaultStyle
            }
            return mergeStyleDef(parent, raw).also { resolved[id] = it }
        }
        for (id in rawMap.keys) {
            resolveStyle(id, mutableSetOf(id))
        }
        return defaultStyle to resolved
    }

    private fun mergeStyleDef(base: DocxStyleDef, child: DocxStyleDef): DocxStyleDef = DocxStyleDef(
        styleId = child.styleId,
        basedOn = child.basedOn,
        headingLevel = if (child.headingLevel > 0) child.headingLevel else base.headingLevel,
        fontSizePt = child.fontSizePt ?: base.fontSizePt,
        fontFamily = child.fontFamily ?: base.fontFamily,
        colorHex = child.colorHex ?: base.colorHex,
        isBold = child.isBold ?: base.isBold,
        isItalic = child.isItalic ?: base.isItalic,
        isUnderline = child.isUnderline ?: base.isUnderline,
        alignment = child.alignment ?: base.alignment,
        spaceBeforePt = child.spaceBeforePt ?: base.spaceBeforePt,
        spaceAfterPt = child.spaceAfterPt ?: base.spaceAfterPt,
        lineSpacingMult = child.lineSpacingMult ?: base.lineSpacingMult,
        leftIndentPt = child.leftIndentPt ?: base.leftIndentPt,
        firstLineIndentPt = child.firstLineIndentPt ?: base.firstLineIndentPt
    )

    internal fun parseXlsxSheets(file: File): List<XlsxSheet> {
        ZipFile(file).use { zip ->
            val sharedStrings = zip.getEntry("xl/sharedStrings.xml")?.let { entry ->
                zip.getInputStream(entry).use { parseSharedStrings(it) }
            }.orEmpty()
            val dateStyleIndices = parseXlsxDateStyleIndices(zip)
            val relMap = parseOoxmlRels(zip, "xl/_rels/workbook.xml.rels", "xl")

            var use1904Dates = false
            val declaredSheets = zip.getEntry("xl/workbook.xml")?.let { entry ->
                zip.getInputStream(entry).use { input ->
                    val dom = parseXml(input)
                    val wbPr = findFirstChildByLocalName(dom.documentElement, "workbookPr")
                    val d1904 = wbPr?.getAttribute("date1904").orEmpty()
                    use1904Dates = d1904 == "1" || d1904.equals("true", ignoreCase = true)
                    parseWorkbookSheetRefs(dom.documentElement)
                }
            }.orEmpty()

            if (declaredSheets.isNotEmpty()) {
                val resolved = declaredSheets.mapIndexedNotNull { idx, (name, rId) ->
                    val targetPath = rId?.let { relMap[it] } ?: "xl/worksheets/sheet${idx + 1}.xml"
                    val entry = zip.getEntry(targetPath) ?: return@mapIndexedNotNull null
                    val rows = zip.getInputStream(entry).use {
                        parseWorksheetRows(it, sharedStrings, dateStyleIndices, use1904Dates)
                    }
                    XlsxSheet(name = name.ifBlank { "Sheet${idx + 1}" }, rows = rows)
                }
                if (resolved.isNotEmpty()) return resolved
            }

            val sheetEntries = zip.entries().toList()
                .filter { !it.isDirectory && Regex("^xl/worksheets/sheet\\d+\\.xml$").matches(it.name) }
                .sortedBy {
                    Regex("\\d+").find(it.name)?.value?.toIntOrNull() ?: Int.MAX_VALUE
                }

            return sheetEntries.mapIndexed { idx, entry ->
                val rows = zip.getInputStream(entry).use {
                    parseWorksheetRows(it, sharedStrings, dateStyleIndices, use1904Dates)
                }
                val name = declaredSheets.getOrNull(idx)?.first ?: "Sheet${idx + 1}"
                XlsxSheet(name = name, rows = rows)
            }
        }
    }

    internal fun parsePptxSlides(file: File, includeImages: Boolean = true): List<PptxSlide> {
        ZipFile(file).use { zip ->
            val presRelMap = parseOoxmlRels(zip, "ppt/_rels/presentation.xml.rels", "ppt")
            val orderedSlidePaths = zip.getEntry("ppt/presentation.xml")?.let { presEntry ->
                try {
                    val presDom = zip.getInputStream(presEntry).use { parseXml(it) }
                    val sldIdLst = findFirstChildByLocalName(presDom.documentElement, "sldIdLst")
                    sldIdLst?.let { lst ->
                        directChildrenByLocalName(lst, "sldId").mapNotNull { el ->
                            val rId = el.getAttributeNS(
                                "http://schemas.openxmlformats.org/officeDocument/2006/relationships",
                                "id"
                            ).ifBlank { el.getAttribute("r:id") }.takeIf { it.isNotBlank() }
                            rId?.let { presRelMap[it] }?.takeIf { path -> zip.getEntry(path) != null }
                        }
                    }
                } catch (e: IllegalArgumentException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }.orEmpty()

            val slideEntries = if (orderedSlidePaths.isNotEmpty()) {
                orderedSlidePaths.mapNotNull { zip.getEntry(it) }
            } else {
                zip.entries().toList()
                    .filter { !it.isDirectory && Regex("^ppt/slides/slide\\d+\\.xml$").matches(it.name) }
                    .sortedBy {
                        Regex("\\d+").find(it.name)?.value?.toIntOrNull() ?: Int.MAX_VALUE
                    }
            }

            return slideEntries.mapIndexed { idx, entry ->
                val slideFileName = entry.name.substringAfterLast('/')
                val slideNum = Regex("\\d+").find(slideFileName)?.value?.toIntOrNull() ?: (idx + 1)
                val dom = zip.getInputStream(entry).use { parseXml(it) }

                // Extract native <a:tbl> tables separately so cells don't flatten into bullet lines
                val tables = mutableListOf<List<List<String>>>()
                fun collectSlideTables(n: Node) {
                    if (n is Element) {
                        val ln = localName(n)
                        if (ln == "Fallback") return
                        if (ln == "tbl") {
                            val rows = directChildrenByLocalName(n, "tr").map { tr ->
                                directChildrenByLocalName(tr, "tc").map { tc ->
                                    collectParagraphLines(tc, "p", "t").joinToString(" ").trim()
                                }
                            }.filter { row -> row.any { it.isNotBlank() } }
                            if (rows.isNotEmpty()) tables += rows
                            return
                        }
                    }
                    val children = n.childNodes
                    for (k in 0 until children.length) collectSlideTables(children.item(k))
                }
                collectSlideTables(dom.documentElement)

                val lines = collectParagraphLines(dom.documentElement, "p", "t", skipTags = setOf("tbl", "Fallback"))
                val relMap = parseOoxmlRels(zip, "ppt/slides/_rels/$slideFileName.rels", "ppt/slides")
                val slideImages = mutableListOf<Pair<ByteArray, String>>()
                fun collectSlideBlips(n: Node) {
                    if (n is Element) {
                        if (localName(n) == "Fallback") return
                        if (localName(n) == "blip") {
                            val attrs = n.attributes
                            for (j in 0 until attrs.length) {
                                val a = attrs.item(j)
                                if (localName(a) == "embed" && a.nodeValue.isNotBlank()) {
                                    val targetPath = relMap[a.nodeValue]
                                    val imgEntry = targetPath?.let { zip.getEntry(it) }
                                    if (imgEntry != null) {
                                        val bytes = try {
                                            zip.getInputStream(imgEntry).use {
                                                BoundedStreamReader.readBoundedBytes(it, MAX_PPTX_IMAGE_BYTES, "PPTX 图片 $targetPath")
                                            }
                                        } catch (e: IllegalArgumentException) {
                                            throw e
                                        } catch (_: Exception) {
                                            null
                                        }
                                        if (bytes != null && bytes.isNotEmpty()) {
                                            val ext = targetPath.substringAfterLast('.', "png")
                                            slideImages += bytes to extToImageMime(ext)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val children = n.childNodes
                    for (k in 0 until children.length) collectSlideBlips(children.item(k))
                }
                if (includeImages) {
                    collectSlideBlips(dom.documentElement)
                }

                val notesPathFromRel = relMap.values.firstOrNull { it.contains("notesSlides/", ignoreCase = true) }
                val notesEntry = notesPathFromRel?.let { zip.getEntry(it) }
                    ?: zip.getEntry("ppt/notesSlides/notesSlide$slideNum.xml")
                val notes = if (notesEntry != null) {
                    val notesDom = zip.getInputStream(notesEntry).use { parseXml(it) }
                    collectParagraphLines(notesDom.documentElement, "p", "t")
                        .filterNot { it == slideNum.toString() || it == (idx + 1).toString() }
                        .joinToString("\n")
                } else ""
                PptxSlide(
                    index = idx + 1,
                    lines = lines,
                    notes = notes,
                    images = slideImages,
                    tables = tables
                )
            }
        }
    }

    internal fun writeMinimalDocx(lines: List<String>, outputFile: File) {
        val effectiveLines = if (lines.isEmpty()) listOf("") else lines
        val blocks = effectiveLines.map { line ->
            val trimmed = line.trim()
            when {
                trimmed.startsWith("### ") -> DocxBlock(trimmed.removePrefix("### ").trim(), headingLevel = 3)
                trimmed.startsWith("## ") -> DocxBlock(trimmed.removePrefix("## ").trim(), headingLevel = 2)
                trimmed.startsWith("# ") -> DocxBlock(trimmed.removePrefix("# ").trim(), headingLevel = 1)
                trimmed.startsWith("- ") || trimmed.startsWith("• ") ->
                    DocxBlock(trimmed.drop(2).trim(), isBullet = true)
                else -> DocxBlock(line)
            }
        }
        writeDocxBlocks(blocks, outputFile)
    }

    private data class DocxMediaItem(
        val index: Int,
        val relId: String,
        val fileName: String,
        val ext: String,
        val mime: String,
        val bytes: ByteArray,
        val cxEmu: Long,
        val cyEmu: Long
    )

    internal fun writeDocxBlocks(blocks: List<DocxBlock>, outputFile: File) {
        val effectiveBlocks = if (blocks.isEmpty()) listOf(DocxBlock("")) else blocks
        val mediaItems = mutableListOf<DocxMediaItem>()

        // Preserve page dimensions & margins from source document (defaults: A4 595.3 x 841.9 pt, 56.7pt = 20mm margins)
        val firstGeo = effectiveBlocks.firstOrNull { it.pageWidthPt != null && it.pageHeightPt != null }
        val pageWidthPt = (firstGeo?.pageWidthPt ?: 595.3f).coerceIn(280f, 1684f)
        val pageHeightPt = (firstGeo?.pageHeightPt ?: 841.9f).coerceIn(280f, 2384f)
        val marginHPt = (firstGeo?.pageMarginH ?: 56.7f).coerceIn(28f, 96f)
        val marginVPt = (firstGeo?.pageMarginV ?: 56.7f).coerceIn(28f, 96f)

        val pageWidthTwips = (pageWidthPt * 20f).toInt()
        val pageHeightTwips = (pageHeightPt * 20f).toInt()
        val marginHTwips = (marginHPt * 20f).toInt()
        val marginVTwips = (marginVPt * 20f).toInt()
        val contentWidthTwips = (pageWidthTwips - marginHTwips * 2).coerceAtLeast(3600)
        val contentWidthPt = (pageWidthPt - marginHPt * 2f).coerceAtLeast(180f)
        val contentHeightPt = (pageHeightPt - marginVPt * 2f).coerceAtLeast(220f)
        val maxWidthEmu = (contentWidthPt * 12700.0).toLong()
        val maxHeightEmu = (contentHeightPt * 0.88 * 12700.0).toLong()

        fun mapOoxmlFonts(familyHint: String?, isCode: Boolean): Pair<String, String> {
            val lower = familyHint?.lowercase().orEmpty()
            return when {
                isCode || lower.contains("mono") || lower.contains("courier") || lower.contains("consola") ->
                    "Consolas" to "Microsoft YaHei"
                lower.contains("song") || lower.contains("simsun") || lower.contains("serif") ||
                    lower.contains("times") || lower.contains("georgia") ->
                    "Times New Roman" to "SimSun"
                lower.contains("kai") -> "Times New Roman" to "KaiTi"
                lower.contains("fangsong") -> "Times New Roman" to "FangSong"
                else -> "Calibri" to "Microsoft YaHei"
            }
        }

        fun appendRunTextXml(sb: StringBuilder, text: String) {
            val lines = text.split('\n')
            lines.forEachIndexed { lineIdx, linePart ->
                if (lineIdx > 0) sb.append("<w:br/>")
                val tabParts = linePart.split('\t')
                tabParts.forEachIndexed { tIdx, seg ->
                    if (tIdx > 0) sb.append("<w:tab/>")
                    if (seg.isNotEmpty()) {
                        sb.append("<w:t xml:space=\"preserve\">")
                        sb.append(escapeXml(seg))
                        sb.append("</w:t>")
                    }
                }
            }
        }

        fun appendRunXml(sb: StringBuilder, run: TextRun, suppressBold: Boolean = false) {
            sb.append("<w:r>")
            val hasBold = run.isBold && !suppressBold
            val explicitNoBold = !run.isBold && suppressBold
            val hasFonts = run.isCode || !run.fontFamily.isNullOrBlank()
            val halfPt = run.fontSizePt?.takeIf { it in 6f..96f }?.let { kotlin.math.round(it * 2f).toInt() }
            val hasColor = !run.colorHex.isNullOrBlank() && run.colorHex.length == 6
            if (hasBold || explicitNoBold || run.isItalic || run.isUnderline || run.isStrike || hasFonts || halfPt != null || hasColor) {
                sb.append("<w:rPr>")
                if (hasFonts) {
                    val (latin, cjk) = mapOoxmlFonts(run.fontFamily, run.isCode)
                    sb.append("<w:rFonts w:ascii=\"$latin\" w:hAnsi=\"$latin\" w:eastAsia=\"$cjk\" w:cs=\"$latin\"/>")
                }
                if (hasBold) sb.append("<w:b/>")
                else if (explicitNoBold) sb.append("<w:b w:val=\"0\"/>")
                if (run.isItalic) sb.append("<w:i/>")
                if (run.isUnderline) sb.append("<w:u w:val=\"single\"/>")
                if (run.isStrike) sb.append("<w:strike/>")
                if (hasColor) sb.append("<w:color w:val=\"${run.colorHex}\"/>")
                if (halfPt != null) sb.append("<w:sz w:val=\"$halfPt\"/><w:szCs w:val=\"$halfPt\"/>")
                sb.append("</w:rPr>")
            }
            appendRunTextXml(sb, run.text)
            sb.append("</w:r>")
        }

        val bodyXml = buildString {
            for (block in effectiveBlocks) {
                val imgBytes = block.imageBytes
                if (imgBytes != null && imgBytes.isNotEmpty()) {
                    val idx = mediaItems.size + 1
                    val relId = "rIdImg$idx"
                    val ext = mimeToImageExt(block.imageMime)
                    val fileName = "image$idx.$ext"
                    val (rawCx, rawCy) = if (block.imageWidthPt != null && block.imageHeightPt != null &&
                        block.imageWidthPt > 4f && block.imageHeightPt > 4f
                    ) {
                        (block.imageWidthPt * 12700.0).toLong() to (block.imageHeightPt * 12700.0).toLong()
                    } else {
                        val (pxW, pxH) = probeImagePixelDimensions(imgBytes)
                        (pxW.toLong() * 9525L) to (pxH.toLong() * 9525L)
                    }
                    val scale = kotlin.math.min(
                        1.0,
                        kotlin.math.min(
                            maxWidthEmu.toDouble() / rawCx.coerceAtLeast(1L),
                            maxHeightEmu.toDouble() / rawCy.coerceAtLeast(1L)
                        )
                    )
                    val cx = (rawCx * scale).toLong().coerceAtLeast(120_000L)
                    val cy = (rawCy * scale).toLong().coerceAtLeast(120_000L)
                    mediaItems += DocxMediaItem(
                        index = idx,
                        relId = relId,
                        fileName = fileName,
                        ext = ext,
                        mime = extToImageMime(ext),
                        bytes = imgBytes,
                        cxEmu = cx,
                        cyEmu = cy
                    )
                    val imgJc = when (block.imageAlignment) {
                        0 -> "left"
                        2 -> "right"
                        else -> "center"
                    }
                    append(buildOoxmlImageParagraph(idx, relId, fileName, cx, cy, imgJc, block.pageBreakBefore))
                } else if (block.tableRows.isNotEmpty()) {
                    if (block.pageBreakBefore) {
                        append("<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\"/></w:pPr><w:r><w:br w:type=\"page\"/></w:r></w:p>")
                    }
                    val colCount = block.tableRows.maxOf { it.size }.coerceAtLeast(1)
                    val fractions = if (block.tableColWidthFractions.size == colCount) {
                        val sum = block.tableColWidthFractions.sum().coerceAtLeast(0.01f)
                        block.tableColWidthFractions.map { it / sum }
                    } else {
                        val weights = FloatArray(colCount) { col ->
                            var maxUnits = 4.0
                            for (row in block.tableRows.take(30)) {
                                val u = row.getOrNull(col).orEmpty().sumOf { ch -> if (ch.code > 0x7F) 2.0 else 1.0 }
                                if (u > maxUnits) maxUnits = u
                            }
                            kotlin.math.sqrt(maxUnits.coerceIn(4.0, 96.0)).toFloat()
                        }
                        val wSum = weights.sum().coerceAtLeast(1f)
                        weights.map { it / wSum }
                    }
                    val colTwips = fractions.map { (contentWidthTwips * it).toInt().coerceAtLeast(480) }

                    append("<w:tbl><w:tblPr><w:tblW w:w=\"$contentWidthTwips\" w:type=\"dxa\"/>")
                    append("<w:tblLayout w:type=\"fixed\"/>")
                    append("<w:tblBorders><w:top w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"CBD5E1\"/>")
                    append("<w:left w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"CBD5E1\"/>")
                    append("<w:bottom w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"CBD5E1\"/>")
                    append("<w:right w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"CBD5E1\"/>")
                    append("<w:insideH w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"CBD5E1\"/>")
                    append("<w:insideV w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"CBD5E1\"/></w:tblBorders>")
                    append("<w:tblCellMar><w:top w:w=\"80\" w:type=\"dxa\"/><w:left w:w=\"120\" w:type=\"dxa\"/>")
                    append("<w:bottom w:w=\"80\" w:type=\"dxa\"/><w:right w:w=\"120\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr>")
                    append("<w:tblGrid>")
                    colTwips.forEach { w -> append("<w:gridCol w:w=\"$w\"/>") }
                    append("</w:tblGrid>")

                    block.tableRows.forEachIndexed { rIdx, row ->
                        append("<w:tr><w:trPr><w:cantSplit/>")
                        if (rIdx == 0 && block.tableRows.size > 1) append("<w:tblHeader/>")
                        append("</w:trPr>")
                        for (cIdx in 0 until colCount) {
                            val cell = row.getOrNull(cIdx).orEmpty()
                            val cellW = colTwips[cIdx]
                            append("<w:tc><w:tcPr><w:tcW w:w=\"$cellW\" w:type=\"dxa\"/>")
                            if (rIdx == 0) {
                                append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F1F5F9\"/>")
                            }
                            append("</w:tcPr><w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"40\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr><w:r><w:rPr>")
                            if (rIdx == 0) append("<w:b/>")
                            append("<w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/></w:rPr>")
                            appendRunTextXml(this, cell)
                            append("</w:r></w:p></w:tc>")
                        }
                        append("</w:tr>")
                    }
                    append("</w:tbl>")
                } else if (block.isRule) {
                    append("<w:p><w:pPr>")
                    if (block.pageBreakBefore) append("<w:pageBreakBefore/>")
                    append("<w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"1\" w:color=\"CBD5E1\"/></w:pBdr></w:pPr></w:p>")
                } else {
                    val headingStyle = when (block.headingLevel) {
                        1 -> "Heading1"
                        2 -> "Heading2"
                        in 3..6 -> "Heading3"
                        else -> null
                    }
                    val jcVal = when (block.alignment) {
                        1 -> "center"
                        2 -> "right"
                        3 -> "both"
                        else -> null
                    }
                    val beforeTw = block.spaceBeforePt?.let { (it * 20f).toInt().coerceIn(0, 720) }
                    val afterTw = block.spaceAfterPt?.let { (it * 20f).toInt().coerceIn(0, 720) }
                    val lineVal = block.lineSpacingMult?.let { (it * 240f).toInt().coerceIn(216, 600) }
                    val leftIndTw = (block.leftIndentPt * 20f).toInt().coerceIn(0, 3600)
                    val firstIndTw = (block.firstLineIndentPt * 20f).toInt().coerceIn(0, 2400)

                    append("<w:p>")
                    val validTabsTw = block.tabStopsPt
                        .map { (it * 20f).toInt().coerceIn(240, contentWidthTwips) }
                        .distinct()
                        .sorted()
                    val needsPPr = headingStyle != null || jcVal != null || block.pageBreakBefore ||
                        block.keepNext || beforeTw != null || afterTw != null || lineVal != null ||
                        leftIndTw > 0 || firstIndTw > 0 || validTabsTw.isNotEmpty() || block.isCode || block.isQuote
                    if (needsPPr) {
                        append("<w:pPr>")
                        if (headingStyle != null) append("<w:pStyle w:val=\"$headingStyle\"/>")
                        if (block.pageBreakBefore) append("<w:pageBreakBefore/>")
                        if (headingStyle != null || block.keepNext) append("<w:keepNext/>")
                        if (validTabsTw.isNotEmpty()) {
                            append("<w:tabs>")
                            for (posTw in validTabsTw) {
                                append("<w:tab w:val=\"left\" w:pos=\"$posTw\"/>")
                            }
                            append("</w:tabs>")
                        }
                        if (block.isCode) {
                            append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F3F4F6\"/>")
                            append("<w:ind w:left=\"180\" w:right=\"180\"/>")
                        } else if (block.isQuote) {
                            append("<w:pBdr><w:left w:val=\"single\" w:sz=\"18\" w:space=\"8\" w:color=\"94A3B8\"/></w:pBdr>")
                            append("<w:ind w:left=\"240\"/>")
                        } else if (leftIndTw > 0 || firstIndTw > 0) {
                            append("<w:ind")
                            if (leftIndTw > 0) append(" w:left=\"$leftIndTw\"")
                            if (firstIndTw > 0) append(" w:firstLine=\"$firstIndTw\"")
                            append("/>")
                        }
                        if (beforeTw != null || afterTw != null || lineVal != null) {
                            append("<w:spacing")
                            if (beforeTw != null) append(" w:before=\"$beforeTw\"")
                            if (afterTw != null) append(" w:after=\"$afterTw\"")
                            if (lineVal != null) append(" w:line=\"$lineVal\" w:lineRule=\"auto\"")
                            append("/>")
                        }
                        if (jcVal != null) append("<w:jc w:val=\"$jcVal\"/>")
                        append("</w:pPr>")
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
                    if (block.runs.isNotEmpty()) {
                        if (markerPrefix.isNotEmpty()) {
                            appendRunXml(
                                this,
                                TextRun(
                                    text = markerPrefix,
                                    isBold = block.runs.first().isBold,
                                    fontSizePt = block.runs.first().fontSizePt ?: block.fontSizePt,
                                    colorHex = block.runs.first().colorHex ?: block.textColorHex,
                                    fontFamily = block.runs.first().fontFamily ?: block.fontFamily
                                ),
                                suppressBold = headingStyle != null && !block.runs.first().isBold
                            )
                        }
                        for (run in block.runs) {
                            appendRunXml(this, run, suppressBold = headingStyle != null && !run.isBold)
                        }
                    } else {
                        val fullText = markerPrefix + block.text
                        appendRunXml(
                            this,
                            TextRun(
                                text = fullText,
                                isBold = block.isBold,
                                isItalic = block.isItalic || block.isQuote,
                                isUnderline = block.isUnderline,
                                isCode = block.isCode,
                                fontSizePt = block.fontSizePt,
                                colorHex = block.textColorHex,
                                fontFamily = block.fontFamily
                            ),
                            suppressBold = headingStyle != null && !block.isBold
                        )
                    }
                    append("</w:p>")
                }
            }
        }

        val imageExtDefaults = mediaItems.map { it.ext to it.mime }.distinct()
            .joinToString("\n  ") { (ext, mime) -> """<Default Extension="$ext" ContentType="$mime"/>""" }
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  ${if (imageExtDefaults.isNotEmpty()) "$imageExtDefaults\n  " else ""}<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
  <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
</Types>"""

        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

        val imageRelsXml = mediaItems.joinToString("\n  ") { item ->
            """<Relationship Id="${item.relId}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/${item.fileName}"/>"""
        }
        val docRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rIdStyles" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
  ${if (imageRelsXml.isNotEmpty()) imageRelsXml else ""}
</Relationships>"""

        val stylesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:docDefaults>
    <w:rPrDefault>
      <w:rPr>
        <w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="Microsoft YaHei" w:cs="Calibri"/>
        <w:sz w:val="22"/>
        <w:szCs w:val="22"/>
      </w:rPr>
    </w:rPrDefault>
    <w:pPrDefault>
      <w:pPr>
        <w:spacing w:after="120" w:line="276" w:lineRule="auto"/>
      </w:pPr>
    </w:pPrDefault>
  </w:docDefaults>
  <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
    <w:name w:val="Normal"/>
    <w:pPr><w:spacing w:after="120" w:line="276" w:lineRule="auto"/></w:pPr>
    <w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="Microsoft YaHei" w:cs="Calibri"/><w:sz w:val="22"/><w:szCs w:val="22"/></w:rPr>
  </w:style>
  <w:style w:type="paragraph" w:styleId="Heading1">
    <w:name w:val="heading 1"/>
    <w:basedOn w:val="Normal"/>
    <w:pPr><w:keepNext/><w:spacing w:before="240" w:after="120"/><w:outlineLvl w:val="0"/></w:pPr>
    <w:rPr><w:b/><w:sz w:val="36"/><w:szCs w:val="36"/></w:rPr>
  </w:style>
  <w:style w:type="paragraph" w:styleId="Heading2">
    <w:name w:val="heading 2"/>
    <w:basedOn w:val="Normal"/>
    <w:pPr><w:keepNext/><w:spacing w:before="200" w:after="100"/><w:outlineLvl w:val="1"/></w:pPr>
    <w:rPr><w:b/><w:sz w:val="30"/><w:szCs w:val="30"/></w:rPr>
  </w:style>
  <w:style w:type="paragraph" w:styleId="Heading3">
    <w:name w:val="heading 3"/>
    <w:basedOn w:val="Normal"/>
    <w:pPr><w:keepNext/><w:spacing w:before="160" w:after="80"/><w:outlineLvl w:val="2"/></w:pPr>
    <w:rPr><w:b/><w:sz w:val="26"/><w:szCs w:val="26"/></w:rPr>
  </w:style>
</w:styles>"""

        val orientAttr = if (pageWidthTwips > pageHeightTwips) """ w:orient="landscape"""" else ""
        val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
            xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
            xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
            xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture">
  <w:body>
    $bodyXml
    <w:sectPr>
      <w:pgSz w:w="$pageWidthTwips" w:h="$pageHeightTwips"$orientAttr/>
      <w:pgMar w:top="$marginVTwips" w:right="$marginHTwips" w:bottom="$marginVTwips" w:left="$marginHTwips" w:header="708" w:footer="708" w:gutter="0"/>
    </w:sectPr>
  </w:body>
</w:document>"""

        ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
            zos.setLevel(Deflater.DEFAULT_COMPRESSION)
            putZipText(zos, "[Content_Types].xml", contentTypes)
            putZipText(zos, "_rels/.rels", rels)
            putZipText(zos, "word/_rels/document.xml.rels", docRels)
            putZipText(zos, "word/styles.xml", stylesXml)
            putZipText(zos, "word/document.xml", documentXml)
            mediaItems.forEach { item ->
                zos.putNextEntry(ZipEntry("word/media/${item.fileName}"))
                zos.write(item.bytes)
                zos.closeEntry()
            }
            zos.flush()
        }
    }

    private fun buildOoxmlImageParagraph(
        index: Int,
        relId: String,
        fileName: String,
        cx: Long,
        cy: Long,
        jcVal: String = "center",
        pageBreakBefore: Boolean = false
    ): String {
        val pbXml = if (pageBreakBefore) "<w:pageBreakBefore/>" else ""
        return """<w:p><w:pPr>$pbXml<w:spacing w:before="80" w:after="120"/><w:jc w:val="$jcVal"/></w:pPr><w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="$cx" cy="$cy"/><wp:docPr id="$index" name="Picture $index" descr="${escapeXml(fileName)}"/><wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect="1"/></wp:cNvGraphicFramePr><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic><pic:nvPicPr><pic:cNvPr id="$index" name="${escapeXml(fileName)}"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="$relId"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"""
    }

    /**
     * Pure-Kotlin header dimension probe for PNG / JPEG / GIF / BMP so [writeDocxBlocks]
     * computes exact image aspect ratios in both JVM unit tests and Android runtime.
     */
    internal fun probeImagePixelDimensions(bytes: ByteArray): Pair<Int, Int> {
        if (bytes.size >= 24 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) {
            val w = ((bytes[16].toInt() and 0xFF) shl 24) or ((bytes[17].toInt() and 0xFF) shl 16) or
                ((bytes[18].toInt() and 0xFF) shl 8) or (bytes[19].toInt() and 0xFF)
            val h = ((bytes[20].toInt() and 0xFF) shl 24) or ((bytes[21].toInt() and 0xFF) shl 16) or
                ((bytes[22].toInt() and 0xFF) shl 8) or (bytes[23].toInt() and 0xFF)
            if (w in 1..32768 && h in 1..32768) return w to h
        }
        if (bytes.size >= 10 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()) {
            val w = (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8)
            val h = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
            if (w in 1..32768 && h in 1..32768) return w to h
        }
        if (bytes.size >= 26 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()) {
            val w = (bytes[18].toInt() and 0xFF) or ((bytes[19].toInt() and 0xFF) shl 8) or
                ((bytes[20].toInt() and 0xFF) shl 16) or ((bytes[21].toInt() and 0xFF) shl 24)
            val h = kotlin.math.abs(
                (bytes[22].toInt() and 0xFF) or ((bytes[23].toInt() and 0xFF) shl 8) or
                    ((bytes[24].toInt() and 0xFF) shl 16) or ((bytes[25].toInt() and 0xFF) shl 24)
            )
            if (w in 1..32768 && h in 1..32768) return w to h
        }
        if (bytes.size >= 12 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
            var pos = 2
            while (pos + 8 < bytes.size) {
                if (bytes[pos] != 0xFF.toByte()) {
                    pos++
                    continue
                }
                while (pos < bytes.size && bytes[pos] == 0xFF.toByte()) pos++
                if (pos >= bytes.size) break
                val marker = bytes[pos++].toInt() and 0xFF
                if (marker == 0xD8 || marker == 0xD9 || marker in 0xD0..0xD7) continue
                if (pos + 1 >= bytes.size) break
                val segLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                if (segLen < 2 || pos + segLen > bytes.size) break
                if (marker in listOf(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF) &&
                    pos + 6 < bytes.size
                ) {
                    val h = ((bytes[pos + 3].toInt() and 0xFF) shl 8) or (bytes[pos + 4].toInt() and 0xFF)
                    val w = ((bytes[pos + 5].toInt() and 0xFF) shl 8) or (bytes[pos + 6].toInt() and 0xFF)
                    if (w in 1..32768 && h in 1..32768) return w to h
                }
                pos += segLen
            }
        }
        return 480 to 320
    }

    internal fun writeMinimalXlsx(sheetName: String, rows: List<List<String>>, outputFile: File) {
        writeMultiSheetXlsx(listOf(XlsxSheet(name = sheetName, rows = rows)), outputFile)
    }

    internal fun writeMultiSheetXlsx(sheets: List<XlsxSheet>, outputFile: File) {
        val effectiveSheets = sheets.ifEmpty { listOf(XlsxSheet("Sheet1", emptyList())) }
        val usedSheetNames = mutableSetOf<String>()
        val sanitizedSheets = effectiveSheets.mapIndexed { idx, sheet ->
            val sanitized = sanitizeXlsxSheetName(sheet.name, fallbackIndex = idx + 1, usedNames = usedSheetNames)
            sanitized to sheet.rows
        }

        val worksheetOverrides = sanitizedSheets.indices.joinToString("\n  ") { idx ->
            """<Override PartName="/xl/worksheets/sheet${idx + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
        }
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  $worksheetOverrides
</Types>"""

        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

        val workbookRelEntries = sanitizedSheets.indices.joinToString("\n  ") { idx ->
            """<Relationship Id="rId${idx + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${idx + 1}.xml"/>"""
        }
        val workbookRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  $workbookRelEntries
</Relationships>"""

        val sheetDeclEntries = sanitizedSheets.mapIndexed { idx, (name, _) ->
            """<sheet name="${escapeXml(name)}" sheetId="${idx + 1}" r:id="rId${idx + 1}"/>"""
        }.joinToString("\n    ")
        val workbookXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    $sheetDeclEntries
  </sheets>
</workbook>"""

        ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
            zos.setLevel(Deflater.DEFAULT_COMPRESSION)
            putZipText(zos, "[Content_Types].xml", contentTypes)
            putZipText(zos, "_rels/.rels", rels)
            putZipText(zos, "xl/workbook.xml", workbookXml)
            putZipText(zos, "xl/_rels/workbook.xml.rels", workbookRels)
            sanitizedSheets.forEachIndexed { idx, (_, rows) ->
                val sheetDataXml = buildString {
                    rows.forEachIndexed { rIdx, row ->
                        val rowNum = rIdx + 1
                        append("<row r=\"$rowNum\">")
                        row.forEachIndexed { cIdx, cellValue ->
                            val ref = "${columnIndexToName(cIdx)}$rowNum"
                            if (isSafeXlsxNumericLiteral(cellValue)) {
                                append("<c r=\"$ref\"><v>${escapeXml(cellValue)}</v></c>")
                            } else {
                                append("<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${escapeXml(cellValue)}</t></is></c>")
                            }
                        }
                        append("</row>")
                    }
                }
                val sheetXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>$sheetDataXml</sheetData>
</worksheet>"""
                putZipText(zos, "xl/worksheets/sheet${idx + 1}.xml", sheetXml)
            }
            zos.flush()
        }
    }

    private fun sanitizeXlsxSheetName(raw: String, fallbackIndex: Int, usedNames: MutableSet<String>): String {
        val cleaned = raw
            .replace(Regex("[:\\\\/?*\\[\\]\\u0000-\\u001F]"), "_")
            .trim()
            .trim('\'')
            .take(31)
            .ifBlank { "Sheet$fallbackIndex" }
        var candidate = cleaned
        var suffix = 2
        while (!usedNames.add(candidate.lowercase())) {
            val tag = "_$suffix"
            candidate = cleaned.take((31 - tag.length).coerceAtLeast(1)) + tag
            suffix++
        }
        return candidate
    }

    private fun isSafeXlsxNumericLiteral(raw: String): Boolean {
        if (raw.isEmpty() || raw.length > 24) return false
        if (!STRICT_XLSX_NUMBER_REGEX.matches(raw)) return false
        // Preserve long IDs (>15 significant digits) as text so Excel doesn't truncate precision.
        if (raw.count { it.isDigit() } > 15) return false
        val parsed = raw.toDoubleOrNull() ?: return false
        return parsed.isFinite()
    }

    internal fun extractZipMediaEntries(
        sourceFile: File,
        mediaPrefix: String,
        outputZip: File,
        onProgress: (Float) -> Unit
    ) {
        ZipFile(sourceFile).use { zip ->
            val mediaEntries = zip.entries().toList()
                .filter { !it.isDirectory && it.name.startsWith(mediaPrefix) }
            require(mediaEntries.isNotEmpty()) { "该文档内未找到可提取的媒体/图片文件" }

            ZipOutputStream(BufferedOutputStream(outputZip.outputStream(), 64 * 1024)).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                val usedNames = HashSet<String>()
                var totalCopied = 0L
                mediaEntries.forEachIndexed { idx, entry ->
                    val rawName = entry.name.substringAfterLast('/').ifBlank { "media_${idx + 1}" }
                    var uniqueName = rawName
                    var seq = 2
                    val dot = rawName.lastIndexOf('.')
                    val base = if (dot > 0) rawName.substring(0, dot) else rawName
                    val ext = if (dot > 0) rawName.substring(dot) else ""
                    while (!usedNames.add(uniqueName.lowercase())) {
                        uniqueName = "${base}_${seq++}$ext"
                    }
                    val remainingBudget = MAX_MEDIA_TOTAL_COPY_BYTES - totalCopied
                    if (remainingBudget <= 0L) {
                        throw IllegalArgumentException(
                            "媒体总解压体积超过安全上限（${MAX_MEDIA_TOTAL_COPY_BYTES} 字节），已中止"
                        )
                    }
                    val entryCap = min(MAX_MEDIA_ENTRY_COPY_BYTES, remainingBudget)
                    zos.putNextEntry(ZipEntry(uniqueName))
                    totalCopied += zip.getInputStream(entry).use {
                        BoundedStreamReader.copyBounded(it, zos, entryCap, "媒体条目 ${entry.name}")
                    }
                    zos.closeEntry()
                    onProgress(0.25f + 0.70f * ((idx + 1).toFloat() / mediaEntries.size))
                }
                zos.flush()
            }
        }
    }

    private fun parseSharedStrings(input: InputStream): List<String> {
        val dom = parseXml(input)
        val siList = directChildrenByLocalName(dom.documentElement, "si")
        return siList.map { si -> collectDescendantText(si, setOf("t"), skipTags = setOf("rPh")) }
    }

    private fun parseWorkbookSheetRefs(workbookRoot: Element): List<Pair<String, String?>> {
        val sheets = findFirstChildByLocalName(workbookRoot, "sheets") ?: return emptyList()
        return directChildrenByLocalName(sheets, "sheet").map { el ->
            val name = el.getAttribute("name")
            val rId = elementAttrByLocalName(el, "id")
            name to rId
        }
    }

    private fun parseXlsxDateStyleIndices(zip: ZipFile): Set<Int> {
        val entry = zip.getEntry("xl/styles.xml") ?: return emptySet()
        val dom = try {
            zip.getInputStream(entry).use { parseXml(it) }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (_: Exception) {
            return emptySet()
        }
        val customDateFmtIds = mutableSetOf<Int>()
        val numFmts = findFirstChildByLocalName(dom.documentElement, "numFmts")
        if (numFmts != null) {
            for (nf in directChildrenByLocalName(numFmts, "numFmt")) {
                val id = nf.getAttribute("numFmtId").toIntOrNull() ?: continue
                val code = nf.getAttribute("formatCode")
                if (isExcelDateFormatCode(code)) customDateFmtIds += id
            }
        }
        val cellXfs = findFirstChildByLocalName(dom.documentElement, "cellXfs") ?: return emptySet()
        val dateXfs = mutableSetOf<Int>()
        directChildrenByLocalName(cellXfs, "xf").forEachIndexed { idx, xf ->
            val numFmtId = xf.getAttribute("numFmtId").toIntOrNull() ?: return@forEachIndexed
            if (numFmtId in BUILTIN_EXCEL_DATE_FMT_IDS || numFmtId in customDateFmtIds) {
                dateXfs += idx
            }
        }
        return dateXfs
    }

    private fun isExcelDateFormatCode(rawCode: String): Boolean {
        if (rawCode.isBlank()) return false
        val stripped = rawCode
            .replace(Regex("\"[^\"]*\""), "")
            .replace(Regex("\\[[^\\]]*\\]"), "")
            .replace(Regex("\\\\."), "")
            .lowercase()
        return stripped.contains('y') || stripped.contains('d') ||
            (stripped.contains('m') && (stripped.contains('/') || stripped.contains('-') || stripped.contains(':')))
    }

    private fun formatExcelSerialDate(serial: Double, use1904: Boolean): String? {
        if (!serial.isFinite() || serial < 1.0 || serial > 2958465.0) return null
        val epoch = if (use1904) {
            java.time.LocalDate.of(1904, 1, 1)
        } else {
            // Excel 1900 system counts 1900-02-29 as serial 60; 1899-12-30 aligns all dates >= 61.
            java.time.LocalDate.of(1899, 12, 30)
        }
        val wholeDays = serial.toLong()
        val fracDay = serial - wholeDays.toDouble()
        val date = epoch.plusDays(wholeDays)
        return if (fracDay >= 0.0005) {
            val totalSecs = (fracDay * 86400.0).toLong().coerceIn(0L, 86399L)
            val hh = totalSecs / 3600L
            val mm = (totalSecs % 3600L) / 60L
            String.format(java.util.Locale.US, "%s %02d:%02d", date.toString(), hh, mm)
        } else {
            date.toString()
        }
    }

    private fun parseWorksheetRows(
        input: InputStream,
        sharedStrings: List<String>,
        dateStyleIndices: Set<Int> = emptySet(),
        use1904Dates: Boolean = false
    ): List<List<String>> {
        val dom = parseXml(input)
        val sheetData = findFirstChildByLocalName(dom.documentElement, "sheetData") ?: return emptyList()
        val parsedRows = mutableListOf<List<String>>()
        for (rowEl in directChildrenByLocalName(sheetData, "row")) {
            val cells = mutableMapOf<Int, String>()
            var maxCol = -1
            for (cEl in directChildrenByLocalName(rowEl, "c")) {
                val ref = cEl.getAttribute("r")
                val colIdx = if (ref.isNotBlank()) cellRefToColIndex(ref) else maxCol + 1
                if (colIdx > maxCol) maxCol = colIdx
                val type = cEl.getAttribute("t")
                val styleIdx = cEl.getAttribute("s").toIntOrNull()
                val value = when (type) {
                    "s" -> {
                        val idx = findFirstChildByLocalName(cEl, "v")?.textContent?.trim()?.toIntOrNull()
                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
                    }
                    "inlineStr" -> {
                        val isEl = findFirstChildByLocalName(cEl, "is")
                        if (isEl != null) collectDescendantText(isEl, setOf("t"), skipTags = setOf("rPh")) else ""
                    }
                    "b" -> if (findFirstChildByLocalName(cEl, "v")?.textContent?.trim() == "1") "true" else "false"
                    else -> {
                        val rawVal = findFirstChildByLocalName(cEl, "v")?.textContent?.trim().orEmpty()
                        if ((type.isBlank() || type == "n") && styleIdx != null && styleIdx in dateStyleIndices) {
                            rawVal.toDoubleOrNull()?.let { formatExcelSerialDate(it, use1904Dates) } ?: rawVal
                        } else {
                            rawVal
                        }
                    }
                }
                cells[colIdx] = value
            }
            if (maxCol >= 0) {
                parsedRows += List(maxCol + 1) { col -> cells[col].orEmpty() }
            }
        }
        return parsedRows
    }

    private fun docxBlocksToMarkdown(blocks: List<DocxBlock>): String = buildString {
        blocks.forEach { block ->
            if (block.imageBytes != null && block.imageBytes.isNotEmpty()) {
                val b64 = java.util.Base64.getEncoder().encodeToString(block.imageBytes)
                val alt = block.imageName.ifBlank { "image" }
                append("![$alt](data:${block.imageMime};base64,$b64)\n\n")
            } else if (block.tableRows.isNotEmpty()) {
                val cols = block.tableRows.maxOf { it.size }.coerceAtLeast(1)
                block.tableRows.forEachIndexed { rIdx, row ->
                    val padded = List(cols) { c -> row.getOrElse(c) { "" }.replace("|", "\\|") }
                    append("| ").append(padded.joinToString(" | ")).append(" |\n")
                    if (rIdx == 0) {
                        append("| ").append(List(cols) { "---" }.joinToString(" | ")).append(" |\n")
                    }
                }
                append('\n')
            } else if (block.text.isNotBlank()) {
                when {
                    block.headingLevel in 1..6 -> append("#".repeat(block.headingLevel)).append(' ').append(block.text).append("\n\n")
                    block.isBullet -> append("- ").append(block.text).append('\n')
                    else -> append(block.text).append("\n\n")
                }
            }
        }
    }.trim()

    private fun docxBlocksToPlainText(blocks: List<DocxBlock>): String = buildString {
        blocks.forEach { block ->
            if (block.tableRows.isNotEmpty()) {
                block.tableRows.forEach { row -> append(row.joinToString("\t")).append('\n') }
                append('\n')
            } else if (block.text.isNotBlank()) {
                append(block.text).append("\n\n")
            }
        }
    }.trim()

    private fun xlsxToMarkdown(sheets: List<XlsxSheet>): String = buildString {
        sheets.forEach { sheet ->
            append("## ").append(sheet.name).append("\n\n")
            if (sheet.rows.isNotEmpty()) {
                val cols = sheet.rows.maxOf { it.size }.coerceAtLeast(1)
                sheet.rows.forEachIndexed { rIdx, row ->
                    val padded = List(cols) { c -> row.getOrElse(c) { "" }.replace("|", "\\|") }
                    append("| ").append(padded.joinToString(" | ")).append(" |\n")
                    if (rIdx == 0) {
                        append("| ").append(List(cols) { "---" }.joinToString(" | ")).append(" |\n")
                    }
                }
            }
            append('\n')
        }
    }.trim()

    private fun rowsToDelimited(rows: List<List<String>>, delimiter: Char): String = buildString {
        rows.forEach { row ->
            append(
                row.joinToString(delimiter.toString()) { cell ->
                    if (delimiter in cell || '"' in cell || '\n' in cell || '\r' in cell) {
                        "\"${cell.replace("\"", "\"\"")}\""
                    } else {
                        cell
                    }
                }
            ).append('\n')
        }
    }

    private fun parseJsonToRows(raw: String): List<List<String>> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return listOf(listOf("value"))
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            if (arr.length() == 0) return listOf(listOf("value"))
            val first = arr.opt(0)
            if (first is JSONObject) {
                val headers = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.keys()?.forEach { headers.add(it) }
                }
                val headerList = headers.toList()
                val out = mutableListOf(headerList)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i)
                    out += headerList.map { key -> obj?.opt(key)?.toString().orEmpty() }
                }
                return out
            }
            if (first is JSONArray) {
                return List(arr.length()) { r ->
                    val rowArr = arr.optJSONArray(r) ?: JSONArray()
                    List(rowArr.length()) { c -> rowArr.opt(c)?.toString().orEmpty() }
                }
            }
            return listOf(listOf("value")) + List(arr.length()) { idx -> listOf(arr.opt(idx)?.toString().orEmpty()) }
        }
        if (trimmed.startsWith("{")) {
            val obj = JSONObject(trimmed)
            val keys = obj.keys().asSequence().toList()
            return listOf(listOf("key", "value")) + keys.map { k -> listOf(k, obj.opt(k)?.toString().orEmpty()) }
        }
        return listOf(listOf("value"), listOf(trimmed))
    }

    private fun parseDelimitedRows(raw: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < raw.length && raw[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delimiter && !inQuotes -> {
                    currentRow += cell.toString()
                    cell.clear()
                }
                (ch == '\n' || ch == '\r') && !inQuotes -> {
                    if (ch == '\r' && i + 1 < raw.length && raw[i + 1] == '\n') i++
                    currentRow += cell.toString()
                    cell.clear()
                    if (currentRow.any { it.isNotEmpty() }) {
                        rows += currentRow.toList()
                    }
                    currentRow.clear()
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow += cell.toString()
            rows += currentRow.toList()
        }
        return rows
    }

    // ---------------------------------------------------------------- XML DOM helpers

    private fun parseXml(input: InputStream): org.w3c.dom.Document {
        val bytes = BoundedStreamReader.readBoundedBytes(input, MAX_OOXML_XML_BYTES, "OOXML XML")
        SafeXmlGuards.rejectEntityDeclarations(bytes)
        return SafeXmlGuards.newSafeDocumentBuilder(
            namespaceAware = true,
            disallowDoctype = true
        ).parse(ByteArrayInputStream(bytes))
    }

    private fun localName(node: Node): String =
        node.localName ?: node.nodeName.substringAfter(':')

    private fun findFirstChildByLocalName(parent: Element, name: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            if (localName(el) == name) return el
        }
        return null
    }

    private fun directChildrenByLocalName(parent: Element, name: String): List<Element> {
        val out = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            if (localName(el) == name) out += el
        }
        return out
    }

    private fun elementAttrByLocalName(el: Element, localAttrName: String): String? {
        val attrs = el.attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            if (localName(attr).equals(localAttrName, ignoreCase = true) && attr.nodeValue.isNotBlank()) {
                return attr.nodeValue
            }
        }
        return null
    }

    private fun collectDescendantText(
        root: Element,
        textTags: Set<String>,
        skipTags: Set<String> = setOf("Fallback")
    ): String {
        val sb = StringBuilder()
        fun walk(node: Node) {
            if (node is Element) {
                val ln = localName(node)
                if (ln in skipTags) return
                when (ln) {
                    "tab" -> sb.append('\t')
                    "br" -> sb.append('\n')
                    in textTags -> sb.append(node.textContent)
                    else -> {
                        val children = node.childNodes
                        for (i in 0 until children.length) walk(children.item(i))
                    }
                }
            }
        }
        walk(root)
        return sb.toString()
    }

    private fun collectParagraphLines(
        root: Element,
        paraTag: String,
        textTag: String,
        skipTags: Set<String> = setOf("Fallback")
    ): List<String> {
        val lines = mutableListOf<String>()
        fun walk(node: Node) {
            if (node is Element) {
                val ln = localName(node)
                if (ln in skipTags) return
                if (ln == paraTag) {
                    val line = collectDescendantText(node, setOf(textTag, "tab", "br"), skipTags = skipTags).trim()
                    if (line.isNotEmpty()) lines += line
                } else {
                    val children = node.childNodes
                    for (i in 0 until children.length) walk(children.item(i))
                }
            }
        }
        walk(root)
        return lines
    }

    private fun putZipText(zos: ZipOutputStream, entryName: String, content: String) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun escapeXml(raw: String): String = DocumentConverter.escapeXmlSafe(raw)

    private fun cellRefToColIndex(ref: String): Int {
        var col = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch - 'a' + 1)
            } else {
                break
            }
        }
        return (col - 1).coerceAtLeast(0)
    }

    private fun columnIndexToName(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.append(('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        }
        return sb.reverse().toString()
    }

    companion object {
        private const val MAX_OOXML_XML_BYTES = 32L * 1024L * 1024L
        private const val MAX_DOCX_IMAGE_BYTES = 24L * 1024L * 1024L
        private const val MAX_PPTX_IMAGE_BYTES = 16L * 1024L * 1024L
        private const val MAX_MEDIA_ENTRY_COPY_BYTES = 64L * 1024L * 1024L
        private const val MAX_MEDIA_TOTAL_COPY_BYTES = 256L * 1024L * 1024L
        private val STRICT_XLSX_NUMBER_REGEX = Regex("^-?(?:0|[1-9]\\d*)(?:\\.\\d+)?(?:[eE][+-]?\\d+)?$")
        private val BUILTIN_EXCEL_DATE_FMT_IDS = setOf(14, 15, 16, 17, 18, 19, 20, 21, 22, 45, 46, 47)
    }
}
