package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
 * Pure offline OOXML Office document coordinator (`DOC`/`DOCX`, `XLS`/`XLSX`, `PPT`/`PPTX`)
 * delegating format-specific parsing and export to [DocxDocumentEngine], [XlsxDocumentEngine],
 * and [PptxDocumentEngine].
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

    private val docxEngine = DocxDocumentEngine(documentConverter)
    private val xlsxEngine = XlsxDocumentEngine(documentConverter)
    private val pptxEngine = PptxDocumentEngine(documentConverter, docxEngine)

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
            sourceFormat == FileFormat.DOC -> docxEngine.convertFromDoc(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.DOCX -> docxEngine.convertFromDocx(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.XLS -> xlsxEngine.convertFromXls(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.XLSX -> xlsxEngine.convertFromXlsx(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.PPT -> pptxEngine.convertFromPpt(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.PPTX -> pptxEngine.convertFromPptx(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            targetFormat == FileFormat.DOCX -> docxEngine.convertToDocx(sourceFile, sourceFormat, quality, outputFile, enableScannedPdfOcr, ocrScript, onProgress)
            targetFormat == FileFormat.XLSX -> xlsxEngine.convertToXlsx(sourceFile, sourceFormat, quality, baseTitle, outputFile, enableScannedPdfOcr, ocrScript, onProgress)
            else -> throw ConversionException(ConversionError.UnsupportedConversion(sourceFormat.label, targetFormat.label))
        }
    }

    internal suspend fun exportSheets(
        sheets: List<XlsxSheet>,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) = xlsxEngine.exportSheets(sheets, targetFormat, quality, outputFile, baseTitle, onProgress)

    internal fun extractSheetsFromPdfBlocks(
        blocks: List<DocxBlock>,
        fallbackSheetName: String = "Sheet1"
    ): List<XlsxSheet> = xlsxEngine.extractSheetsFromPdfBlocks(blocks, fallbackSheetName)

    internal fun parseDocxBlocks(file: File): List<DocxBlock> = docxEngine.parseDocxBlocks(file)

    internal fun parseXlsxSheets(file: File): List<XlsxSheet> = xlsxEngine.parseXlsxSheets(file)

    internal fun parsePptxSlides(file: File, includeImages: Boolean = true): List<PptxSlide> =
        pptxEngine.parsePptxSlides(file, includeImages)

    internal fun writeMinimalDocx(lines: List<String>, outputFile: File) =
        docxEngine.writeMinimalDocx(lines, outputFile)

    internal fun writeDocxBlocks(blocks: List<DocxBlock>, outputFile: File) =
        docxEngine.writeDocxBlocks(blocks, outputFile)

    internal fun probeImagePixelDimensions(bytes: ByteArray): Pair<Int, Int> =
        OfficeOoxmlSupport.probeImagePixelDimensions(bytes)

    internal fun writeMinimalXlsx(sheetName: String, rows: List<List<String>>, outputFile: File) =
        xlsxEngine.writeMinimalXlsx(sheetName, rows, outputFile)

    internal fun writeMultiSheetXlsx(sheets: List<XlsxSheet>, outputFile: File) =
        xlsxEngine.writeMultiSheetXlsx(sheets, outputFile)

    internal fun extractZipMediaEntries(
        sourceFile: File,
        mediaPrefix: String,
        outputZip: File,
        onProgress: (Float) -> Unit
    ) = OfficeOoxmlSupport.extractZipMediaEntries(sourceFile, mediaPrefix, outputZip, onProgress)
}

internal object OfficeOoxmlSupport {
    const val MAX_OOXML_XML_BYTES = 32L * 1024L * 1024L
    const val MAX_DOCX_IMAGE_BYTES = 24L * 1024L * 1024L
    const val MAX_DOCX_TOTAL_IMAGE_BYTES = 48L * 1024L * 1024L
    const val MAX_PPTX_IMAGE_BYTES = 16L * 1024L * 1024L
    const val MAX_PPTX_TOTAL_IMAGE_BYTES = 48L * 1024L * 1024L
    const val MAX_MEDIA_ENTRY_COPY_BYTES = 64L * 1024L * 1024L
    const val MAX_MEDIA_TOTAL_COPY_BYTES = 256L * 1024L * 1024L

    fun parseOoxmlRels(zip: ZipFile, relsEntryPath: String, baseDir: String): Map<String, String> {
        val entry = zip.getEntry(relsEntryPath) ?: return emptyMap()
        val dom = try {
            zip.getInputStream(entry).use { parseXml(it) }
        } catch (e: ConversionException) {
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

    fun resolveOoxmlPath(baseDir: String, relativeTarget: String): String {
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

    fun extToImageMime(ext: String): String = when (ext.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        else -> "image/png"
    }

    fun mimeToImageExt(mime: String): String = when {
        mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
        mime.contains("gif") -> "gif"
        mime.contains("webp") -> "webp"
        mime.contains("bmp") -> "bmp"
        else -> "png"
    }

    fun probeImagePixelDimensions(bytes: ByteArray): Pair<Int, Int> {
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

    fun extractZipMediaEntries(
        sourceFile: File,
        mediaPrefix: String,
        outputZip: File,
        onProgress: (Float) -> Unit
    ) {
        ZipFile(sourceFile).use { zip ->
            val mediaEntries = zip.entries().toList()
                .filter { !it.isDirectory && it.name.startsWith(mediaPrefix) }
            if (mediaEntries.isEmpty()) throw ConversionException(ConversionError.EmptyDocument)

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
                        throw ConversionException(ConversionError.FileSizeLimitExceeded("256 MB"))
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

    fun parseXml(input: InputStream): org.w3c.dom.Document {
        val bytes = BoundedStreamReader.readBoundedBytes(input, MAX_OOXML_XML_BYTES, "OOXML XML")
        SafeXmlGuards.rejectEntityDeclarations(bytes)
        return SafeXmlGuards.newSafeDocumentBuilder(
            namespaceAware = true,
            disallowDoctype = true
        ).parse(ByteArrayInputStream(bytes))
    }

    fun localName(node: Node): String =
        node.localName ?: node.nodeName.substringAfter(':')

    fun findFirstChildByLocalName(parent: Element, name: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            if (localName(el) == name) return el
        }
        return null
    }

    fun directChildrenByLocalName(parent: Element, name: String): List<Element> {
        val out = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            if (localName(el) == name) out += el
        }
        return out
    }

    fun elementAttrByLocalName(el: Element, localAttrName: String): String? {
        val attrs = el.attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            if (localName(attr).equals(localAttrName, ignoreCase = true) && attr.nodeValue.isNotBlank()) {
                return attr.nodeValue
            }
        }
        return null
    }

    fun collectDescendantText(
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

    fun collectParagraphLines(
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

    fun putZipText(zos: ZipOutputStream, entryName: String, content: String) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    fun escapeXml(raw: String): String = DocumentConverter.escapeXmlSafe(raw)
}
