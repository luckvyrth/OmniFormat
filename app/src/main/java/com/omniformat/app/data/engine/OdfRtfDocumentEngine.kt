package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipFile
import kotlin.math.min

/**
 * Legacy RTF and OpenDocument (ODT, ODS, ODP) converter extracted from [SpecializedDocumentEngine].
 */
internal class OdfRtfDocumentEngine(
    private val documentConverter: DocumentConverter,
    private val officeDocumentEngine: OfficeDocumentEngine
) {
    suspend fun convertRtf(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        if (sourceFile.length() > SpecializedDocSupport.MAX_SPECIALIZED_TEXT_BYTES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("48 MB"))
        }
        val raw = sourceFile.readBytes()
        val plainText = parseRtfToPlainText(raw)
        onProgress(0.55f)
        when (targetFormat) {
            FileFormat.TXT -> {
                outputFile.writeText(plainText, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.MARKDOWN -> {
                val md = documentConverter.extractPlainParagraphsForBlocks(plainText).joinToString("\n\n")
                outputFile.writeText(md, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.HTML, FileFormat.PDF -> {
                documentConverter.convertTextContent(
                    rawText = plainText,
                    sourceFormat = FileFormat.TXT,
                    targetFormat = targetFormat,
                    quality = quality,
                    outputFile = outputFile,
                    baseTitle = baseTitle,
                    onProgress = onProgress
                )
            }
            FileFormat.DOCX -> {
                officeDocumentEngine.writeMinimalDocx(plainText.lines(), outputFile)
                onProgress(0.95f)
            }
            else -> throw ConversionException(ConversionError.UnsupportedConversion("RTF", targetFormat.label))
        }
    }

    fun parseRtfToPlainText(bytes: ByteArray): String =
        parseRtfBytesToPlainText(bytes)

    // ---------------------------------------------------------------- ODT / ODS / ODP

    suspend fun convertOdt(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        if (targetFormat == FileFormat.ZIP) {
            officeDocumentEngine.extractZipMediaEntries(sourceFile, "Pictures/", outputFile, onProgress)
            return
        }
        val richBlocks = mutableListOf<OfficeDocumentEngine.DocxBlock>()
        val mdLines = mutableListOf<String>()
        ZipFile(sourceFile).use { zip ->
            val entry = zip.getEntry("content.xml") ?: throw ConversionException(ConversionError.MissingRequiredContent("ODT content.xml"))
            val dom = zip.getInputStream(entry).use { SpecializedDocSupport.parseXml(it) }
            onProgress(0.45f)

            data class OdfStyleInfo(
                val isBold: Boolean = false,
                val isItalic: Boolean = false,
                val fontSizePt: Float? = null,
                val colorHex: String? = null,
                val alignment: Int = 0
            )
            fun parseOdfLengthPt(raw: String): Float? {
                val m = Regex("""^([0-9]+(?:\.[0-9]+)?)\s*(pt|cm|mm|in|px)$""", RegexOption.IGNORE_CASE).find(raw.trim()) ?: return null
                val v = m.groupValues[1].toFloatOrNull() ?: return null
                return when (m.groupValues[2].lowercase()) {
                    "pt" -> v
                    "cm" -> v * (72f / 2.54f)
                    "mm" -> v * (72f / 25.4f)
                    "in" -> v * 72f
                    "px" -> v * 0.75f
                    else -> v
                }
            }
            val odfStyles = HashMap<String, OdfStyleInfo>()
            SpecializedDocSupport.findAllDescendantsByLocalName(dom.documentElement, "style").forEach { stEl ->
                val name = stEl.getAttribute("style:name").ifBlank { stEl.getAttribute("name") }.trim()
                if (name.isBlank()) return@forEach
                val tp = SpecializedDocSupport.findFirstChildByLocalName(stEl, "text-properties")
                val pp = SpecializedDocSupport.findFirstChildByLocalName(stEl, "paragraph-properties")
                val bold = tp?.getAttribute("fo:font-weight").equals("bold", ignoreCase = true)
                val italic = tp?.getAttribute("fo:font-style").equals("italic", ignoreCase = true)
                val sizePt = tp?.getAttribute("fo:font-size")?.let(::parseOdfLengthPt)?.takeIf { it in 6f..72f }
                val colorHex = tp?.getAttribute("fo:color")?.trim()?.removePrefix("#")?.uppercase()
                    ?.takeIf { it.length == 6 && it.all { ch -> ch in '0'..'9' || ch in 'A'..'F' } }
                val align = when (pp?.getAttribute("fo:text-align")?.lowercase()) {
                    "center" -> 1
                    "right", "end" -> 2
                    "justify" -> 3
                    else -> 0
                }
                odfStyles[name] = OdfStyleInfo(bold, italic, sizePt, colorHex, align)
            }

            fun extractOdfImages(root: Element, defaultAlign: Int = 1) {
                SpecializedDocSupport.findAllDescendantsByLocalName(root, "image").forEach { imgEl ->
                    val href = imgEl.getAttribute("xlink:href").ifBlank { imgEl.getAttribute("href") }.trim()
                    if (href.isNotBlank()) {
                        val imgEntry = zip.getEntry(href.trimStart('/'))
                        if (imgEntry != null) {
                            val bytes = try {
                                zip.getInputStream(imgEntry).use {
                                    BoundedStreamReader.readBoundedBytes(it, SpecializedDocSupport.MAX_ODF_IMAGE_BYTES, "ODT 图片 $href")
                                }
                            } catch (e: ConversionException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            if (bytes != null && bytes.isNotEmpty()) {
                                val frame = imgEl.parentNode as? Element
                                val wPt = frame?.getAttribute("svg:width")?.let(::parseOdfLengthPt)?.takeIf { it in 12f..1200f }
                                val hPt = frame?.getAttribute("svg:height")?.let(::parseOdfLengthPt)?.takeIf { it in 12f..1600f }
                                val ext = href.substringAfterLast('.', "png").lowercase()
                                val mime = SpecializedDocSupport.mimeForImageExt(ext)
                                richBlocks += OfficeDocumentEngine.DocxBlock(
                                    imageBytes = bytes,
                                    imageMime = mime,
                                    imageName = href.substringAfterLast('/'),
                                    imageWidthPt = wPt,
                                    imageHeightPt = hPt,
                                    imageAlignment = defaultAlign
                                )
                            }
                        }
                    }
                }
            }

            val body = SpecializedDocSupport.findAllDescendantsByLocalName(dom.documentElement, "text").firstOrNull() ?: dom.documentElement
            val children = SpecializedDocSupport.elementChildren(body)
            children.forEach { el ->
                val st = odfStyles[el.getAttribute("text:style-name")]
                when (el.localName ?: el.nodeName.substringAfter(':')) {
                    "h" -> {
                        val level = el.getAttribute("text:outline-level").toIntOrNull()?.coerceIn(1, 6) ?: 1
                        val text = el.textContent.trim()
                        if (text.isNotBlank()) {
                            mdLines += "${"#".repeat(level)} $text"
                            richBlocks += OfficeDocumentEngine.DocxBlock(
                                text = text,
                                headingLevel = level,
                                fontSizePt = st?.fontSizePt,
                                textColorHex = st?.colorHex,
                                alignment = st?.alignment ?: 0
                            )
                        }
                        extractOdfImages(el, st?.alignment ?: 1)
                    }
                    "p" -> {
                        val text = el.textContent.trim()
                        if (text.isNotBlank()) {
                            mdLines += text
                            richBlocks += OfficeDocumentEngine.DocxBlock(
                                text = text,
                                isBold = st?.isBold == true,
                                isItalic = st?.isItalic == true,
                                fontSizePt = st?.fontSizePt,
                                textColorHex = st?.colorHex,
                                alignment = st?.alignment ?: 0
                            )
                        }
                        extractOdfImages(el, st?.alignment ?: 1)
                    }
                    "list" -> {
                        SpecializedDocSupport.findAllDescendantsByLocalName(el, "list-item").forEach { item ->
                            val text = item.textContent.trim().replace(Regex("\\s+"), " ")
                            if (text.isNotBlank()) {
                                mdLines += "- $text"
                                richBlocks += OfficeDocumentEngine.DocxBlock(text = text, isBullet = true)
                            }
                            extractOdfImages(item)
                        }
                    }
                    "table" -> {
                        val rows = parseOdfTableRows(el)
                        if (rows.isNotEmpty()) {
                            mdLines += SpecializedDocSupport.formatMarkdownTable(rows)
                            richBlocks += OfficeDocumentEngine.DocxBlock(tableRows = rows)
                        }
                        extractOdfImages(el)
                    }
                    else -> extractOdfImages(el)
                }
            }
        }
        val md = mdLines.joinToString("\n\n")
        when (targetFormat) {
            FileFormat.MARKDOWN -> {
                outputFile.writeText(md, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.TXT -> {
                val plain = mdLines.joinToString("\n\n") { it.removePrefix("#").trimStart('#', ' ') }
                outputFile.writeText(plain, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.HTML -> {
                outputFile.writeText(documentConverter.renderRichBlocksToHtml(richBlocks, baseTitle), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.PDF -> {
                documentConverter.renderRichBlocksToPdf(
                    blocks = richBlocks,
                    quality = quality,
                    outputFile = outputFile,
                    landscape = false,
                    onProgress = onProgress
                )
            }
            FileFormat.DOCX -> {
                officeDocumentEngine.writeDocxBlocks(richBlocks, outputFile)
                onProgress(0.95f)
            }
            else -> throw ConversionException(ConversionError.UnsupportedConversion("ODT", targetFormat.label))
        }
    }

    suspend fun convertOds(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val dom = ZipFile(sourceFile).use { zip ->
            val entry = zip.getEntry("content.xml") ?: throw ConversionException(ConversionError.MissingRequiredContent("ODS content.xml"))
            zip.getInputStream(entry).use { SpecializedDocSupport.parseXml(it) }
        }
        val sheets = SpecializedDocSupport.findAllDescendantsByLocalName(dom.documentElement, "table").mapIndexed { idx, tableEl ->
            val name = tableEl.getAttribute("table:name").ifBlank { "Sheet${idx + 1}" }
            OfficeDocumentEngine.XlsxSheet(name = name, rows = parseOdfTableRows(tableEl))
        }.filter { it.rows.isNotEmpty() }
        if (sheets.isEmpty()) throw ConversionException(ConversionError.EmptyDocument)
        onProgress(0.45f)
        officeDocumentEngine.exportSheets(sheets, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    suspend fun convertOdp(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        if (targetFormat == FileFormat.ZIP) {
            officeDocumentEngine.extractZipMediaEntries(sourceFile, "Pictures/", outputFile, onProgress)
            return
        }
        val richBlocks = mutableListOf<OfficeDocumentEngine.DocxBlock>()
        val mdBuilder = StringBuilder()
        val plainSlides = mutableListOf<String>()
        ZipFile(sourceFile).use { zip ->
            val entry = zip.getEntry("content.xml") ?: throw ConversionException(ConversionError.MissingRequiredContent("ODP content.xml"))
            val dom = zip.getInputStream(entry).use { SpecializedDocSupport.parseXml(it) }
            val pages = SpecializedDocSupport.findAllDescendantsByLocalName(dom.documentElement, "page")
            if (pages.isEmpty()) throw ConversionException(ConversionError.EmptyDocument)
            onProgress(0.45f)

            pages.forEachIndexed { idx, page ->
                val title = page.getAttribute("draw:name").ifBlank { "第 ${idx + 1} 页" }
                val headingText = "幻灯片 ${idx + 1} · $title"
                mdBuilder.append("## ").append(headingText).append("\n\n")
                richBlocks += OfficeDocumentEngine.DocxBlock(
                    text = headingText,
                    headingLevel = 2,
                    pageBreakBefore = idx > 0
                )
                val paragraphs = SpecializedDocSupport.findAllDescendantsByLocalName(page, "p")
                    .map { it.textContent.trim() }
                    .filter { it.isNotBlank() }
                paragraphs.forEach { line ->
                    mdBuilder.append("- ").append(line).append('\n')
                    richBlocks += OfficeDocumentEngine.DocxBlock(text = line, isBullet = true)
                }
                SpecializedDocSupport.findAllDescendantsByLocalName(page, "image").forEach { imgEl ->
                    val href = imgEl.getAttribute("xlink:href").ifBlank { imgEl.getAttribute("href") }.trim()
                    val imgEntry = if (href.isNotBlank()) zip.getEntry(href.trimStart('/')) else null
                    if (imgEntry != null) {
                        val bytes = try {
                            zip.getInputStream(imgEntry).use {
                                BoundedStreamReader.readBoundedBytes(it, SpecializedDocSupport.MAX_ODF_IMAGE_BYTES, "ODP 图片 $href")
                            }
                        } catch (e: ConversionException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        if (bytes != null && bytes.isNotEmpty()) {
                            val ext = href.substringAfterLast('.', "png").lowercase()
                            richBlocks += OfficeDocumentEngine.DocxBlock(
                                imageBytes = bytes,
                                imageMime = SpecializedDocSupport.mimeForImageExt(ext),
                                imageName = href.substringAfterLast('/')
                            )
                        }
                    }
                }
                mdBuilder.append('\n')
                plainSlides += "=== 幻灯片 ${idx + 1} ===\n${paragraphs.joinToString("\n")}"
            }
        }
        val md = mdBuilder.toString().trim()

        when (targetFormat) {
            FileFormat.MARKDOWN -> {
                outputFile.writeText(md, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.TXT -> {
                outputFile.writeText(plainSlides.joinToString("\n\n"), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.HTML -> {
                outputFile.writeText(documentConverter.renderRichBlocksToHtml(richBlocks, baseTitle), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.PDF -> {
                documentConverter.renderRichBlocksToPdf(
                    blocks = richBlocks,
                    quality = quality,
                    outputFile = outputFile,
                    landscape = true,
                    onProgress = onProgress
                )
            }
            else -> throw ConversionException(ConversionError.UnsupportedConversion("ODP", targetFormat.label))
        }
    }

    private fun parseOdfTableRows(tableEl: Element): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        SpecializedDocSupport.directChildrenByLocalName(tableEl, "table-row").forEach { rowEl ->
            val rowCells = mutableListOf<String>()
            SpecializedDocSupport.elementChildren(rowEl).forEach { cellEl ->
                val ln = cellEl.localName ?: cellEl.nodeName.substringAfter(':')
                if (ln != "table-cell" && ln != "covered-table-cell") return@forEach
                val repeat = cellEl.getAttribute("table:number-columns-repeated").toIntOrNull()?.coerceIn(1, 32) ?: 1
                val text = if (ln == "covered-table-cell") {
                    ""
                } else {
                    SpecializedDocSupport.findAllDescendantsByLocalName(cellEl, "p")
                        .joinToString(" ") { it.textContent.trim() }
                        .ifBlank { cellEl.textContent.trim() }
                }
                // Preserve leading and intermediate empty / covered cells so columns never shift left;
                // trailing empty cells are trimmed once the whole row finishes.
                val cappedRepeat = if (text.isBlank()) min(repeat, 32) else repeat
                repeat(cappedRepeat) { rowCells += text }
            }
            while (rowCells.isNotEmpty() && rowCells.last().isBlank()) {
                rowCells.removeAt(rowCells.lastIndex)
            }
            if (rowCells.isNotEmpty()) {
                val rowRepeat = rowEl.getAttribute("table:number-rows-repeated").toIntOrNull()?.coerceIn(1, 20) ?: 1
                repeat(rowRepeat) { rows += rowCells.toList() }
            }
        }
        return rows
    }

    companion object {
        internal fun parseRtfBytesToPlainText(bytes: ByteArray): String {
            val rtf = String(bytes, Charsets.ISO_8859_1)
            data class RtfGroup(var uc: Int, var skip: Boolean)

            val stack = ArrayDeque<RtfGroup>()
            var currentUc = 1
            var skip = false
            var codePageCharset: Charset = Charset.forName("GB18030")
            var hasExplicitCodePage = false
            val skipDestinations = setOf(
                "fonttbl", "colortbl", "stylesheet", "info", "pict", "object",
                "header", "footer", "headerl", "headerr", "headerf",
                "footerl", "footerr", "footerf", "listtable", "listoverridetable",
                "revtbl", "rsidtbl", "xmlnstbl", "datastore", "themedata", "colorschememapping"
            )

            val out = StringBuilder()
            val hexBuf = ByteArrayOutputStream()
            fun flushHex() {
                if (hexBuf.size() > 0) {
                    val rawBytes = hexBuf.toByteArray()
                    val decoded = if (hasExplicitCodePage) {
                        String(rawBytes, codePageCharset)
                    } else {
                        DocumentConverter.decodeLegacy8BitText(rawBytes, 0, rawBytes.size)
                    }
                    out.append(decoded)
                    hexBuf.reset()
                }
            }

            var i = 0
            var ignorableDestination = false
            while (i < rtf.length) {
                val ch = rtf[i]
                when (ch) {
                    '{' -> {
                        flushHex()
                        stack.addLast(RtfGroup(currentUc, skip))
                        ignorableDestination = false
                        i++
                    }
                    '}' -> {
                        flushHex()
                        if (stack.isNotEmpty()) {
                            val prev = stack.removeLast()
                            currentUc = prev.uc
                            skip = prev.skip
                        }
                        ignorableDestination = false
                        i++
                    }
                    '\\' -> {
                        if (i + 1 >= rtf.length) break
                        val next = rtf[i + 1]
                        when {
                            next == '*' -> {
                                ignorableDestination = true
                                i += 2
                            }
                            next == '\'' && i + 3 < rtf.length -> {
                                val byteVal = rtf.substring(i + 2, i + 4).toIntOrNull(16)
                                if (!skip && byteVal != null) hexBuf.write(byteVal)
                                i += 4
                            }
                            next == '\\' || next == '{' || next == '}' -> {
                                flushHex()
                                if (!skip) out.append(next)
                                i += 2
                            }
                            next == '~' -> {
                                flushHex()
                                if (!skip) out.append(' ')
                                i += 2
                            }
                            next == '-' -> i += 2
                            next == '_' -> {
                                flushHex()
                                if (!skip) out.append('-')
                                i += 2
                            }
                            next == '\r' || next == '\n' -> {
                                flushHex()
                                if (!skip) out.append('\n')
                                i += 2
                            }
                            next.isLetter() -> {
                                flushHex()
                                var j = i + 1
                                while (j < rtf.length && rtf[j].isLetter()) j++
                                val word = rtf.substring(i + 1, j)
                                var k = j
                                if (k < rtf.length && (rtf[k] == '-' || rtf[k].isDigit())) {
                                    if (rtf[k] == '-') k++
                                    while (k < rtf.length && rtf[k].isDigit()) k++
                                }
                                val param = if (k > j) rtf.substring(j, k).toIntOrNull() else null
                                if (k < rtf.length && rtf[k] == ' ') k++

                                if (ignorableDestination || word in skipDestinations) {
                                    skip = true
                                    ignorableDestination = false
                                } else if (word == "ansicpg" && param != null) {
                                    hasExplicitCodePage = true
                                    codePageCharset = when (param) {
                                        65001 -> Charsets.UTF_8
                                        936 -> Charset.forName("GB18030")
                                        950 -> Charset.forName("Big5")
                                        932 -> Charset.forName("Shift_JIS")
                                        949 -> Charset.forName("EUC-KR")
                                        else -> runCatching { Charset.forName("windows-$param") }.getOrDefault(Charsets.UTF_8)
                                    }
                                } else if (word == "uc" && param != null) {
                                    currentUc = param.coerceAtLeast(0)
                                } else if (!skip) {
                                    when (word) {
                                        "par", "line" -> out.append('\n')
                                        "tab" -> out.append('\t')
                                        "emdash" -> out.append('—')
                                        "endash" -> out.append('–')
                                        "lquote" -> out.append('‘')
                                        "rquote" -> out.append('’')
                                        "ldblquote" -> out.append('“')
                                        "rdblquote" -> out.append('”')
                                        "bullet" -> out.append("• ")
                                        "u" -> if (param != null) {
                                            val codePoint = if (param < 0) param + 65536 else param
                                            out.append(codePoint.toChar())
                                            var skipped = 0
                                            while (skipped < currentUc && k < rtf.length) {
                                                if (rtf[k] == '\\' && k + 3 < rtf.length && rtf[k + 1] == '\'') {
                                                    k += 4
                                                } else if (rtf[k] == '{' || rtf[k] == '}') {
                                                    break
                                                } else {
                                                    k++
                                                }
                                                skipped++
                                            }
                                        }
                                    }
                                }
                                i = k
                            }
                            else -> {
                                flushHex()
                                i += 2
                            }
                        }
                    }
                    '\r', '\n' -> i++
                    else -> {
                        flushHex()
                        if (!skip) out.append(ch)
                        i++
                    }
                }
            }
            flushHex()
            return DocumentConverter.sanitizeXmlText(out.toString())
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
        }
    }
}
