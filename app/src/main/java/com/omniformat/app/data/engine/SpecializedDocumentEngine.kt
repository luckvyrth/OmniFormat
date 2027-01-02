package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/**
 * Pure offline specialized document & e-book coordinator delegating to:
 * - [OfdDocumentEngine] (OFD e-invoice / official documents)
 * - [OdfRtfDocumentEngine] (RTF, ODT, ODS, ODP)
 * - [EpubDocumentEngine] (EPUB read/write, FB2)
 * - [EmailArchiveDocumentEngine] (EML, MHTML/MHT)
 * - Built-in CBZ comic archive <-> PDF/ZIP handlers
 */
@Singleton
class SpecializedDocumentEngine @Inject constructor(
    private val documentConverter: DocumentConverter,
    private val officeDocumentEngine: OfficeDocumentEngine
) {

    data class EpubChapter(
        val title: String,
        val markdown: String,
        val plainText: String,
        val bodyHtml: String,
        val richBlocks: List<OfficeDocumentEngine.DocxBlock> = emptyList()
    )

    private val ofdEngine = OfdDocumentEngine(documentConverter)
    private val odfRtfEngine = OdfRtfDocumentEngine(documentConverter, officeDocumentEngine)
    private val epubEngine = EpubDocumentEngine(documentConverter, officeDocumentEngine)
    private val emailEngine = EmailArchiveDocumentEngine(documentConverter, officeDocumentEngine)

    suspend fun convert(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        onProgress(0.10f)
        when {
            sourceFormat == FileFormat.OFD -> ofdEngine.convertOfd(sourceFile, targetFormat, quality, outputFile, onProgress)
            sourceFormat == FileFormat.EPUB -> epubEngine.convertFromEpub(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.FB2 -> epubEngine.convertFb2(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.CBZ -> convertFromCbz(sourceFile, targetFormat, quality, outputFile, onProgress)
            sourceFormat == FileFormat.PDF && targetFormat == FileFormat.CBZ -> pdfToCbz(sourceFile, quality, outputFile, onProgress)
            sourceFormat == FileFormat.RTF -> odfRtfEngine.convertRtf(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.ODT -> odfRtfEngine.convertOdt(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.ODS -> odfRtfEngine.convertOds(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.ODP -> odfRtfEngine.convertOdp(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.EML || sourceFormat == FileFormat.MHTML ->
                emailEngine.convertMimeContainer(sourceFile, sourceFormat, targetFormat, quality, outputFile, baseTitle, onProgress)
            targetFormat == FileFormat.EPUB -> epubEngine.convertToEpub(sourceFile, sourceFormat, outputFile, baseTitle, onProgress)
            else -> throw ConversionException(ConversionError.UnsupportedConversion(sourceFormat.label, targetFormat.label))
        }
    }

    internal fun parseRtfToPlainText(bytes: ByteArray): String =
        odfRtfEngine.parseRtfToPlainText(bytes)

    internal fun splitPlainTextToChapters(text: String, fallbackTitle: String): List<EpubChapter> =
        epubEngine.splitPlainTextToChapters(text, fallbackTitle)

    internal fun writeEpubFile(
        bookTitle: String,
        author: String,
        chapters: List<EpubChapter>,
        outputFile: File
    ) = epubEngine.writeEpubFile(bookTitle, author, chapters, outputFile)

    internal fun decodeRfc2047(raw: String): String =
        emailEngine.decodeRfc2047(raw)

    private suspend fun convertFromCbz(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) {
        ZipFile(sourceFile).use { zip ->
            val imageEntries = zip.entries().toList()
                .filter { !it.isDirectory && it.name.substringAfterLast('.', "").lowercase() in SpecializedDocSupport.IMAGE_EXTENSIONS }
                .sortedWith(SpecializedDocSupport.naturalFileNameComparator())
            if (imageEntries.isEmpty()) throw ConversionException(ConversionError.EmptyDocument)

            when (targetFormat) {
                FileFormat.ZIP -> {
                    ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                        zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                        val usedNames = HashSet<String>()
                        var totalCopied = 0L
                        imageEntries.forEachIndexed { idx, entry ->
                            currentCoroutineContext().ensureActive()
                            val rawName = entry.name.substringAfterLast('/').ifBlank { "page_${idx + 1}.jpg" }
                            val uniqueName = SpecializedDocSupport.deduplicateFlatEntryName(rawName, usedNames)
                            val remainingBudget = SpecializedDocSupport.MAX_TOTAL_COPY_BYTES - totalCopied
                            if (remainingBudget <= 0L) {
                                throw ConversionException(ConversionError.FileSizeLimitExceeded("256 MB"))
                            }
                            val entryCap = min(SpecializedDocSupport.MAX_ENTRY_COPY_BYTES, remainingBudget)
                            zos.putNextEntry(ZipEntry(uniqueName))
                            totalCopied += zip.getInputStream(entry).use {
                                BoundedStreamReader.copyBounded(it, zos, entryCap, "CBZ 条目 ${entry.name}")
                            }
                            zos.closeEntry()
                            onProgress(0.20f + 0.75f * ((idx + 1).toFloat() / imageEntries.size))
                        }
                        zos.flush()
                    }
                }
                FileFormat.PDF -> {
                    val maxDim = when (quality) {
                        QualityPreset.FAST_COMPRESS -> 1200
                        QualityPreset.RECOMMENDED -> 1600
                        QualityPreset.LOSSLESS -> 2400
                    }
                    val pdf = PdfDocument()
                    try {
                        imageEntries.forEachIndexed { idx, entry ->
                            currentCoroutineContext().ensureActive()
                            val rawBytes = zip.getInputStream(entry).use {
                                BoundedStreamReader.readBoundedBytes(it, SpecializedDocSupport.MAX_CBZ_IMAGE_BYTES, "CBZ 图片 ${entry.name}")
                            }
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
                            val sample = SpecializedDocSupport.computeInSampleSize(opts.outWidth, opts.outHeight, maxDim, maxDim)
                            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                            if (bmp != null) {
                                try {
                                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(bmp.width, bmp.height, idx + 1).create())
                                    page.canvas.drawBitmap(bmp, 0f, 0f, null)
                                    pdf.finishPage(page)
                                } finally {
                                    bmp.recycle()
                                }
                            }
                            onProgress(0.20f + 0.72f * ((idx + 1).toFloat() / imageEntries.size))
                        }
                        BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { pdf.writeTo(it) }
                    } finally {
                        pdf.close()
                    }
                    onProgress(0.95f)
                }
                else -> throw ConversionException(ConversionError.UnsupportedConversion("CBZ", targetFormat.label))
            }
        }
    }

    private suspend fun pdfToCbz(
        sourceFile: File,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) {
        val scale = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1.3f
            QualityPreset.RECOMMENDED -> 1.8f
            QualityPreset.LOSSLESS -> 2.4f
        }
        val jpegQuality = when (quality) {
            QualityPreset.FAST_COMPRESS -> 78
            QualityPreset.RECOMMENDED -> 88
            QualityPreset.LOSSLESS -> 95
        }
        ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val count = renderer.pageCount
                if (count <= 0) throw ConversionException(ConversionError.EmptyDocument)
                ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                    for (i in 0 until count) {
                        currentCoroutineContext().ensureActive()
                        renderer.openPage(i).use { page ->
                            val (w, h) = ImageConverter.computeSafePdfPageSize(page.width, page.height, scale)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bmp).drawColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val entryName = "page_${String.format(Locale.US, "%03d", i + 1)}.jpg"
                                zos.putNextEntry(ZipEntry(entryName))
                                bmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality, zos)
                                zos.closeEntry()
                            } finally {
                                bmp.recycle()
                            }
                        }
                        onProgress(0.20f + 0.75f * ((i + 1).toFloat() / count))
                    }
                    zos.flush()
                }
            }
        }
    }

    companion object {
        internal fun parseRtfBytesToPlainText(bytes: ByteArray): String =
            OdfRtfDocumentEngine.parseRtfBytesToPlainText(bytes)
    }
}

internal object SpecializedDocSupport {
    fun deduplicateFlatEntryName(rawName: String, usedLower: MutableSet<String>): String {
        val clean = rawName.ifBlank { "asset" }
        if (usedLower.add(clean.lowercase())) return clean
        val dot = clean.lastIndexOf('.')
        val base = if (dot > 0) clean.substring(0, dot) else clean
        val ext = if (dot > 0) clean.substring(dot) else ""
        var seq = 2
        while (true) {
            val candidate = "${base}_$seq$ext"
            if (usedLower.add(candidate.lowercase())) return candidate
            seq++
        }
    }

    fun mimeForImageExt(ext: String): String = when (ext.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        else -> "image/png"
    }

    fun mimeTypeToExt(mime: String): String = when {
        mime.contains("html") -> "html"
        mime.contains("plain") -> "txt"
        mime.contains("png") -> "png"
        mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
        mime.contains("gif") -> "gif"
        mime.contains("pdf") -> "pdf"
        else -> "bin"
    }

    const val MAX_OFD_STITCH_HEIGHT = 12_000L
    const val MAX_OFD_STITCH_PIXELS = 40_000_000L
    const val MAX_SPECIALIZED_XML_BYTES = 32L * 1024L * 1024L
    const val MAX_ODF_IMAGE_BYTES = 16L * 1024L * 1024L
    const val MAX_EPUB_IMAGE_BYTES = 16L * 1024L * 1024L
    const val MAX_EPUB_CHAPTER_BYTES = 16L * 1024L * 1024L
    const val MAX_EPUB_TOTAL_CHAPTER_BYTES = 64L * 1024L * 1024L
    const val MAX_CBZ_IMAGE_BYTES = 24L * 1024L * 1024L
    const val MAX_ENTRY_COPY_BYTES = 64L * 1024L * 1024L
    const val MAX_TOTAL_COPY_BYTES = 256L * 1024L * 1024L
    const val MAX_EPUB_TOTAL_IMAGE_BYTES = 48L * 1024L * 1024L
    const val MAX_SPECIALIZED_TEXT_BYTES = 48L * 1024L * 1024L
    val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
    val CHAPTER_HEADING_REGEX = Regex(
            "^(?:正文\\s*)?(?:第\\s*[零〇一二两三四五六七八九十百千万0-9]+\\s*[章节回卷集部篇话幕]|Chapter\\s+(?:[IVXLCDM]+|\\d+)|Section\\s+\\d+|Part\\s+(?:[IVXLCDM]+|\\d+))(?:[\\s:：·\\-—.].*)?$",
            RegexOption.IGNORE_CASE
        )
    val SPECIAL_CHAPTER_REGEX = Regex(
            "^(?:序章|序言|前言|引子|楔子|内容简介|作品相关|后记|尾声|终章|番外(?:\\s*[一二三四五六七八九十0-9]+)?)(?:[\\s:：·\\-—.].*)?$"
        )

    fun htmlToSimpleMarkdown(html: String): String {
        var text = html
            .replace(Regex("<head[\\s\\S]*?</head>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
        text = Regex("<h([1-6])[^>]*>([\\s\\S]*?)</h\\1>", RegexOption.IGNORE_CASE).replace(text) { m ->
            "\n\n" + "#".repeat(m.groupValues[1].toIntOrNull() ?: 2) + " " + m.groupValues[2].trim() + "\n\n"
        }
        text = text
            .replace(Regex("<li[^>]*>", RegexOption.IGNORE_CASE), "\n- ")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</(p|div|li|tr|blockquote)>", RegexOption.IGNORE_CASE), "\n\n")
            .replace(Regex("<[^>]+>"), "")
        return unescapeHtmlEntities(text)
            .replace(Regex("[ \\t]+\n"), "\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    fun htmlToPlainText(html: String): String = htmlToSimpleMarkdown(html)
        .replace(Regex("^#{1,6}\\s+", RegexOption.MULTILINE), "")
        .trim()

    fun unescapeHtmlEntities(input: String): String =
        DocumentConverter.unescapeHtmlEntitiesFull(input)

    fun formatMarkdownTable(rows: List<List<String>>): String {
        if (rows.isEmpty()) return ""
        val colCount = rows.maxOf { it.size }.coerceAtLeast(1)
        val normalized = rows.map { row ->
            List(colCount) { idx -> row.getOrElse(idx) { "" }.replace("|", "\\|").replace("\n", " ") }
        }
        return buildString {
            append("| ").append(normalized.first().joinToString(" | ")).append(" |\n")
            append("| ").append(List(colCount) { "---" }.joinToString(" | ")).append(" |\n")
            normalized.drop(1).forEach { r ->
                append("| ").append(r.joinToString(" | ")).append(" |\n")
            }
        }.trimEnd()
    }

    fun newSafeXmlBuilder(allowSafeDoctype: Boolean = false): javax.xml.parsers.DocumentBuilder =
        SafeXmlGuards.newSafeDocumentBuilder(namespaceAware = true, disallowDoctype = !allowSafeDoctype)

    fun parseXml(input: InputStream): Document {
        val bytes = BoundedStreamReader.readBoundedBytes(input, MAX_SPECIALIZED_XML_BYTES, "文档 XML")
        SafeXmlGuards.rejectEntityDeclarations(bytes)
        return newSafeXmlBuilder(allowSafeDoctype = true).parse(ByteArrayInputStream(bytes))
    }

    fun parseXmlString(raw: String): Document {
        val cleaned = raw.removePrefix("\uFEFF")
            .replaceFirst(
                Regex("""^(<\?xml\b[^>]*?\bencoding\s*=\s*)(["'])[^"']+\2""", RegexOption.IGNORE_CASE),
                "$1$2UTF-8$2"
            )
        SafeXmlGuards.rejectEntityDeclarations(cleaned)
        return newSafeXmlBuilder(allowSafeDoctype = true).parse(org.xml.sax.InputSource(java.io.StringReader(cleaned)))
    }

    fun decodeUriPath(path: String): String =
        runCatching { java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)


    fun elementChildren(parent: Element): List<Element> {
        val result = mutableListOf<Element>()
        val list = parent.childNodes
        for (i in 0 until list.length) {
            val n = list.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) result += n as Element
        }
        return result
    }

    fun directChildrenByLocalName(parent: Element, localName: String): List<Element> =
        elementChildren(parent).filter { (it.localName ?: it.nodeName.substringAfter(':')) == localName }

    fun findFirstChildByLocalName(parent: Element, localName: String): Element? =
        directChildrenByLocalName(parent, localName).firstOrNull()

    fun findAllDescendantsByLocalName(root: Element, localName: String): List<Element> {
        val result = mutableListOf<Element>()
        val list = root.getElementsByTagName("*")
        for (i in 0 until list.length) {
            val node = list.item(i) as? Element ?: continue
            if ((node.localName ?: node.nodeName.substringAfter(':')) == localName) {
                result += node
            }
        }
        return result
    }

    fun findFirstDescendantText(root: Element, localName: String): String? =
        findAllDescendantsByLocalName(root, localName).firstOrNull()?.textContent

    fun resolveZipPath(baseDir: String, relative: String): String {
        val cleanRel = relative.trim().trimStart('/')
        if (baseDir.isBlank()) return cleanRel
        val combined = "$baseDir/$cleanRel".split('/').filter { it.isNotEmpty() && it != "." }
        val stack = ArrayDeque<String>()
        combined.forEach { seg ->
            if (seg == "..") {
                if (stack.isNotEmpty()) stack.removeLast()
            } else {
                stack.addLast(seg)
            }
        }
        return stack.joinToString("/")
    }

    fun putZipText(zos: ZipOutputStream, entryName: String, content: String) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    fun escapeXml(raw: String): String = DocumentConverter.escapeXmlSafe(raw)

    fun computeInSampleSize(width: Int, height: Int, reqW: Int, reqH: Int): Int {
        var inSampleSize = 1
        if (height > reqH || width > reqW) {
            val halfH = height / 2
            val halfW = width / 2
            while ((halfH / inSampleSize) >= reqH && (halfW / inSampleSize) >= reqW) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }

    fun naturalFileNameComparator(): Comparator<ZipEntry> = Comparator { a, b ->
        val numA = Regex("\\d+").findAll(a.name).lastOrNull()?.value?.toIntOrNull()
        val numB = Regex("\\d+").findAll(b.name).lastOrNull()?.value?.toIntOrNull()
        when {
            numA != null && numB != null && numA != numB -> numA.compareTo(numB)
            else -> a.name.compareTo(b.name, ignoreCase = true)
        }
    }
}

internal fun ZipFile.findEntryIgnoreCase(path: String): ZipEntry? {
    val normalized = path.replace('\\', '/').trimStart('/')
    return getEntry(normalized) ?: entries().toList().firstOrNull { ze ->
        !ze.isDirectory && ze.name.replace('\\', '/').trimStart('/').equals(normalized, ignoreCase = true)
    }
    }

internal fun ZipFile.findEntryWithUrlDecode(path: String): ZipEntry? {
    return findEntryIgnoreCase(path) ?: findEntryIgnoreCase(SpecializedDocSupport.decodeUriPath(path))
    }
