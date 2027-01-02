package com.omniformat.app.data.engine

import com.omniformat.app.data.engine.SpecializedDocumentEngine.EpubChapter
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.min

/**
 * EPUB (read/write) and FB2 e-book engine extracted from [SpecializedDocumentEngine].
 */
internal class EpubDocumentEngine(
    private val documentConverter: DocumentConverter,
    private val officeDocumentEngine: OfficeDocumentEngine
) {
    suspend fun convertFromEpub(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        if (targetFormat == FileFormat.ZIP) {
            ZipFile(sourceFile).use { zip ->
                val media = zip.entries().toList().filter { entry ->
                    !entry.isDirectory && entry.name.substringAfterLast('.', "").lowercase() in SpecializedDocSupport.IMAGE_EXTENSIONS
                }
                val entriesToPack = media.ifEmpty {
                    zip.entries().toList().filter { !it.isDirectory }
                }
                ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                    val usedNames = HashSet<String>()
                    var totalCopied = 0L
                    entriesToPack.forEachIndexed { idx, entry ->
                        currentCoroutineContext().ensureActive()
                        val rawName = entry.name.substringAfterLast('/').ifBlank { "asset_${idx + 1}" }
                        val uniqueName = SpecializedDocSupport.deduplicateFlatEntryName(rawName, usedNames)
                        val remainingBudget = SpecializedDocSupport.MAX_TOTAL_COPY_BYTES - totalCopied
                        if (remainingBudget <= 0L) {
                            throw ConversionException(ConversionError.FileSizeLimitExceeded("256 MB"))
                        }
                        val entryCap = min(SpecializedDocSupport.MAX_ENTRY_COPY_BYTES, remainingBudget)
                        zos.putNextEntry(ZipEntry(uniqueName))
                        totalCopied += zip.getInputStream(entry).use {
                            BoundedStreamReader.copyBounded(it, zos, entryCap, "EPUB entry ${entry.name}")
                        }
                        zos.closeEntry()
                        onProgress(0.25f + 0.70f * ((idx + 1).toFloat() / entriesToPack.size))
                    }
                    zos.flush()
                }
            }
            return
        }

        val needRichImages = targetFormat !in setOf(FileFormat.TXT, FileFormat.MARKDOWN)
        val chapters = parseEpubChapters(sourceFile, includeImages = needRichImages)
        if (chapters.isEmpty()) throw ConversionException(ConversionError.EmptyDocument)
        onProgress(0.50f)

        val allRichBlocks = if (needRichImages) {
            chapters.flatMapIndexed { idx, ch ->
                val chBlocks = ch.richBlocks.ifEmpty {
                    documentConverter.parseHtmlToRichBlocks(ch.bodyHtml)
                }
                buildList {
                    if (ch.title.isNotBlank()) {
                        add(OfficeDocumentEngine.DocxBlock(text = ch.title, headingLevel = 1, pageBreakBefore = idx > 0))
                    }
                    addAll(chBlocks)
                }
            }
        } else {
            emptyList()
        }

        when (targetFormat) {
            FileFormat.TXT -> {
                val txt = chapters.joinToString("\n\n") { ch ->
                    buildString {
                        if (ch.title.isNotBlank()) append(ch.title).append("\n\n")
                        append(ch.plainText)
                    }
                }
                outputFile.writeText(txt, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.MARKDOWN -> {
                val md = chapters.joinToString("\n\n") { it.markdown }
                outputFile.writeText(md, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.HTML -> {
                outputFile.writeText(documentConverter.renderRichBlocksToHtml(allRichBlocks, baseTitle), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.PDF -> {
                documentConverter.renderRichBlocksToPdf(
                    blocks = allRichBlocks,
                    quality = quality,
                    outputFile = outputFile,
                    landscape = false,
                    onProgress = onProgress
                )
            }
            FileFormat.DOCX -> {
                officeDocumentEngine.writeDocxBlocks(allRichBlocks, outputFile)
                onProgress(0.95f)
            }
            else -> throw ConversionException(ConversionError.UnsupportedConversion("EPUB", targetFormat.label))
        }
    }

    private fun parseEpubChapters(sourceFile: File, includeImages: Boolean = true): List<EpubChapter> {
        ZipFile(sourceFile).use { zip ->
            val containerEntry = zip.findEntryIgnoreCase("META-INF/container.xml")
            val opfPath = if (containerEntry != null) {
                val containerDom = zip.getInputStream(containerEntry).use { SpecializedDocSupport.parseXml(it) }
                SpecializedDocSupport.findAllDescendantsByLocalName(containerDom.documentElement, "rootfile")
                    .firstOrNull()?.getAttribute("full-path")?.takeIf { it.isNotBlank() }
            } else null

            val resolvedOpfPath = opfPath ?: zip.entries().toList()
                .firstOrNull { !it.isDirectory && it.name.endsWith(".opf", ignoreCase = true) }?.name
                ?: return emptyList()

            val opfEntry = zip.findEntryWithUrlDecode(resolvedOpfPath) ?: return emptyList()
            val opfBaseDir = opfEntry.name.substringBeforeLast('/', "")
            val opfDom = zip.getInputStream(opfEntry).use { SpecializedDocSupport.parseXml(it) }

            val manifestMap = mutableMapOf<String, Pair<String, String>>()
            SpecializedDocSupport.findAllDescendantsByLocalName(opfDom.documentElement, "item").forEach { item ->
                val id = item.getAttribute("id")
                val href = item.getAttribute("href")
                val mediaType = item.getAttribute("media-type")
                if (id.isNotBlank() && href.isNotBlank()) {
                    manifestMap[id] = SpecializedDocSupport.resolveZipPath(opfBaseDir, SpecializedDocSupport.decodeUriPath(href)) to mediaType
                }
            }

            val spinePaths = SpecializedDocSupport.findAllDescendantsByLocalName(opfDom.documentElement, "itemref").mapNotNull { ref ->
                val idref = ref.getAttribute("idref")
                val (path, mediaType) = manifestMap[idref] ?: return@mapNotNull null
                if (mediaType.contains("html", ignoreCase = true) || path.endsWith(".xhtml", true) || path.endsWith(".html", true) || path.endsWith(".htm", true)) {
                    path
                } else null
            }

            val chapterPaths = spinePaths.ifEmpty {
                manifestMap.values.map { it.first }
                    .filter { it.endsWith(".xhtml", true) || it.endsWith(".html", true) || it.endsWith(".htm", true) }
            }

            // Pre-index image entries ONLY when rich output is requested, with a total memory budget.
            val epubImageMap = mutableMapOf<String, Pair<ByteArray, String>>()
            if (includeImages) {
                var totalImageBytes = 0L
                for (ze in zip.entries().toList()) {
                    val remainingBudget = SpecializedDocSupport.MAX_EPUB_TOTAL_IMAGE_BYTES - totalImageBytes
                    if (remainingBudget <= 0L) break
                    if (!ze.isDirectory) {
                        val ext = ze.name.substringAfterLast('.', "").lowercase()
                        if (ext in SpecializedDocSupport.IMAGE_EXTENSIONS) {
                            val entryCap = min(SpecializedDocSupport.MAX_EPUB_IMAGE_BYTES, remainingBudget)
                            val bytes = try {
                                zip.getInputStream(ze).use {
                                    BoundedStreamReader.readBoundedBytes(it, entryCap, "EPUB image ${ze.name}")
                                }
                            } catch (e: ConversionException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            if (bytes != null && bytes.isNotEmpty() && totalImageBytes + bytes.size <= SpecializedDocSupport.MAX_EPUB_TOTAL_IMAGE_BYTES) {
                                val pair = bytes to SpecializedDocSupport.mimeForImageExt(ext)
                                epubImageMap[ze.name] = pair
                                val decodedKey = SpecializedDocSupport.decodeUriPath(ze.name)
                                if (decodedKey != ze.name) epubImageMap[decodedKey] = pair
                                totalImageBytes += bytes.size
                            }
                        }
                    }
                }
            }

            var totalChapterBytes = 0L
            return chapterPaths.mapNotNull { path ->
                val entry = zip.findEntryWithUrlDecode(path) ?: return@mapNotNull null
                val chapterDir = entry.name.substringBeforeLast('/', "")
                val remainingChapterBudget = SpecializedDocSupport.MAX_EPUB_TOTAL_CHAPTER_BYTES - totalChapterBytes
                if (remainingChapterBudget <= 0L) {
                    throw ConversionException(ConversionError.FileSizeLimitExceeded("64 MB"))
                }
                val rawBytes = zip.getInputStream(entry).use {
                    BoundedStreamReader.readBoundedBytes(
                        it,
                        min(SpecializedDocSupport.MAX_EPUB_CHAPTER_BYTES, remainingChapterBudget),
                        "EPUB chapter ${entry.name}"
                    )
                }
                totalChapterBytes += rawBytes.size.toLong()
                val rawHtml = DocumentConverter.decodeBytesWithCharsetFallback(rawBytes)
                SafeXmlGuards.rejectEntityDeclarations(rawHtml)
                val inlinedHtml = if (includeImages && epubImageMap.isNotEmpty()) {
                    inlineEpubChapterImages(rawHtml, chapterDir, epubImageMap)
                } else {
                    rawHtml
                }
                val title = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
                    .find(inlinedHtml)?.groupValues?.get(1)?.let { SpecializedDocSupport.unescapeHtmlEntities(it) }?.trim().orEmpty()
                val richBlocks = if (includeImages) {
                    documentConverter.parseHtmlToRichBlocks(inlinedHtml, inlineImages = epubImageMap)
                } else {
                    emptyList()
                }
                val md = SpecializedDocSupport.htmlToSimpleMarkdown(inlinedHtml)
                val plain = SpecializedDocSupport.htmlToPlainText(inlinedHtml)
                val hasImages = richBlocks.any { it.imageBytes != null }
                if (plain.isBlank() && !hasImages) null
                else EpubChapter(
                    title = title,
                    markdown = md,
                    plainText = plain,
                    bodyHtml = inlinedHtml,
                    richBlocks = richBlocks
                )
            }
        }
    }

    private fun inlineEpubChapterImages(
        html: String,
        chapterDir: String,
        epubImageMap: Map<String, Pair<ByteArray, String>>
    ): String {
        var result = html
        // Convert SVG <image xlink:href="..."> cover wrappers into standard <img src="...">
        result = Regex("""<image\b[^>]*?(?:xlink:href|href)\s*=\s*["']([^"']+)["'][^>]*?/?>""", RegexOption.IGNORE_CASE)
            .replace(result) { m -> """<img src="${m.groupValues[1]}"/>""" }

        return Regex("""(<img\b[^>]*?\bsrc\s*=\s*["'])([^"']+)(["'][^>]*>)""", RegexOption.IGNORE_CASE)
            .replace(result) { m ->
                val rawSrc = m.groupValues[2].trim()
                if (rawSrc.startsWith("data:", ignoreCase = true)) {
                    if (DocumentConverter.decodeSafeDataImageUri(rawSrc) != null) {
                        m.value
                    } else {
                        "${m.groupValues[1]}${m.groupValues[3]}"
                    }
                } else {
                    val cleanRel = rawSrc.substringBefore('#').substringBefore('?')
                    val decodedRel = SpecializedDocSupport.decodeUriPath(cleanRel)
                    val fullPath = SpecializedDocSupport.resolveZipPath(chapterDir, cleanRel)
                    val decodedFullPath = SpecializedDocSupport.resolveZipPath(chapterDir, decodedRel)
                    val found = epubImageMap[fullPath]
                        ?: epubImageMap[decodedFullPath]
                        ?: epubImageMap.entries.firstOrNull { (k, _) ->
                            k.equals(fullPath, ignoreCase = true) ||
                                k.equals(decodedFullPath, ignoreCase = true) ||
                                k.substringAfterLast('/').equals(decodedRel.substringAfterLast('/'), ignoreCase = true)
                        }?.value
                    val safeMime = found?.let { DocumentConverter.normalizeAllowedDataImageMime(it.second) }
                    if (found != null && safeMime != null && found.first.size <= DocumentConverter.MAX_INLINE_DATA_IMAGE_BYTES) {
                        val b64 = java.util.Base64.getEncoder().encodeToString(found.first)
                        "${m.groupValues[1]}data:$safeMime;base64,$b64${m.groupValues[3]}"
                    } else if (found != null && safeMime == null) {
                        "${m.groupValues[1]}${m.groupValues[3]}"
                    } else {
                        m.value
                    }
                }
            }
    }

    suspend fun convertFb2(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val raw = documentConverter.readTextWithCharsetFallback(sourceFile)
        val dom = SpecializedDocSupport.parseXmlString(raw)
        val bookTitle = SpecializedDocSupport.findFirstDescendantText(dom.documentElement, "book-title")?.trim().orEmpty()
            .ifBlank { baseTitle }
        val author = listOfNotNull(
            SpecializedDocSupport.findFirstDescendantText(dom.documentElement, "first-name")?.trim(),
            SpecializedDocSupport.findFirstDescendantText(dom.documentElement, "last-name")?.trim()
        ).joinToString(" ").ifBlank { "OmniFormat" }

        val chapters = mutableListOf<EpubChapter>()
        val bodies = SpecializedDocSupport.findAllDescendantsByLocalName(dom.documentElement, "body")
        val sections = bodies.flatMap { SpecializedDocSupport.directChildrenByLocalName(it, "section") }
        val targets = sections.ifEmpty { bodies }

        targets.forEachIndexed { idx, sec ->
            val secTitleEl = SpecializedDocSupport.findFirstChildByLocalName(sec, "title")
            val secTitle = secTitleEl?.textContent?.trim()?.replace(Regex("\\s+"), " ")
                ?: "Chapter ${idx + 1}"
            val lines = mutableListOf<String>()
            val htmlBody = StringBuilder()
            SpecializedDocSupport.elementChildren(sec).forEach { el ->
                val local = el.localName ?: el.nodeName.substringAfter(':')
                when (local) {
                    "title" -> Unit
                    "subtitle" -> {
                        val t = el.textContent.trim()
                        if (t.isNotBlank()) {
                            lines += "### $t"
                            htmlBody.append("<h3>").append(documentConverter.escapeHtmlPublic(t)).append("</h3>\n")
                        }
                    }
                    "p", "v", "text-author" -> {
                        val t = el.textContent.trim()
                        if (t.isNotBlank()) {
                            lines += t
                            htmlBody.append("<p>").append(documentConverter.escapeHtmlPublic(t)).append("</p>\n")
                        }
                    }
                    "poem", "cite" -> {
                        SpecializedDocSupport.findAllDescendantsByLocalName(el, "p").plus(SpecializedDocSupport.findAllDescendantsByLocalName(el, "v")).forEach { p ->
                            val t = p.textContent.trim()
                            if (t.isNotBlank()) {
                                lines += "> $t"
                                htmlBody.append("<blockquote>").append(documentConverter.escapeHtmlPublic(t)).append("</blockquote>\n")
                            }
                        }
                    }
                    "section" -> {
                        SpecializedDocSupport.findAllDescendantsByLocalName(el, "p").forEach { p ->
                            val t = p.textContent.trim()
                            if (t.isNotBlank()) {
                                lines += t
                                htmlBody.append("<p>").append(documentConverter.escapeHtmlPublic(t)).append("</p>\n")
                            }
                        }
                    }
                }
            }
            val plain = lines.joinToString("\n\n") { it.removePrefix("### ").removePrefix("> ") }
            val md = "## $secTitle\n\n${lines.joinToString("\n\n")}"
            if (plain.isNotBlank()) {
                chapters += EpubChapter(secTitle, md, plain, htmlBody.toString())
            }
        }
        onProgress(0.50f)

        when (targetFormat) {
            FileFormat.EPUB -> {
                writeEpubFile(bookTitle, author, chapters, outputFile)
                onProgress(0.95f)
            }
            FileFormat.TXT -> {
                val txt = chapters.joinToString("\n\n") { "${it.title}\n\n${it.plainText}" }
                outputFile.writeText(txt, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.MARKDOWN -> {
                outputFile.writeText("# $bookTitle\n\n" + chapters.joinToString("\n\n") { it.markdown }, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.HTML, FileFormat.PDF -> {
                val md = "# $bookTitle\n\n" + chapters.joinToString("\n\n") { it.markdown }
                documentConverter.convertTextContent(
                    rawText = md,
                    sourceFormat = FileFormat.MARKDOWN,
                    targetFormat = targetFormat,
                    quality = quality,
                    outputFile = outputFile,
                    baseTitle = bookTitle,
                    onProgress = onProgress
                )
            }
            else -> throw ConversionException(ConversionError.UnsupportedConversion("FB2", targetFormat.label))
        }
    }

    fun convertToEpub(
        sourceFile: File,
        sourceFormat: FileFormat,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        if (sourceFormat == FileFormat.DOCX || sourceFormat == FileFormat.DOC) {
            val blocks = if (sourceFormat == FileFormat.DOCX) {
                officeDocumentEngine.parseDocxBlocks(sourceFile)
            } else {
                LegacyDocParser.extractBlocks(sourceFile, documentConverter, officeDocumentEngine::parseDocxBlocks)
            }
            onProgress(0.45f)
            val chapters = splitRichBlocksToEpubChapters(blocks, baseTitle)
            onProgress(0.70f)
            writeEpubFile(baseTitle.ifBlank { "OmniFormat Book" }, "OmniFormat", chapters, outputFile)
            onProgress(0.95f)
            return
        }

        val raw = documentConverter.readTextWithCharsetFallback(
            sourceFile,
            isHtml = sourceFormat == FileFormat.HTML
        )
        onProgress(0.35f)
        val chapters = when (sourceFormat) {
            FileFormat.HTML -> splitHtmlToChapters(raw, baseTitle, sourceFile.parentFile)
            FileFormat.MARKDOWN -> splitMarkdownToChapters(raw, baseTitle)
            else -> splitPlainTextToChapters(raw, baseTitle)
        }
        onProgress(0.65f)
        writeEpubFile(baseTitle.ifBlank { "OmniFormat Book" }, "OmniFormat", chapters, outputFile)
        onProgress(0.95f)
    }

    private fun splitRichBlocksToEpubChapters(
        blocks: List<OfficeDocumentEngine.DocxBlock>,
        fallbackTitle: String
    ): List<EpubChapter> {
        val chapters = mutableListOf<EpubChapter>()
        var currentTitle = fallbackTitle.ifBlank { "Body" }
        val currentHtml = mutableListOf<String>()
        val currentPlain = mutableListOf<String>()

        fun flush() {
            if (currentHtml.isEmpty()) return
            val plain = currentPlain.joinToString("\n\n")
            chapters += EpubChapter(
                title = currentTitle,
                markdown = plain,
                plainText = plain,
                bodyHtml = currentHtml.joinToString("\n")
            )
            currentHtml.clear()
            currentPlain.clear()
        }

        for (block in blocks) {
            if ((block.headingLevel == 1 || block.headingLevel == 2 || isNovelChapterHeading(block.text.trim())) &&
                block.text.isNotBlank()
            ) {
                if (currentHtml.isNotEmpty()) {
                    flush()
                }
                currentTitle = block.text.trim()
                continue
            }
            when {
                block.imageBytes != null && block.imageBytes.isNotEmpty() -> {
                    val safeMime = DocumentConverter.normalizeAllowedDataImageMime(block.imageMime)
                    if (safeMime != null && block.imageBytes.size <= DocumentConverter.MAX_INLINE_DATA_IMAGE_BYTES) {
                        val b64 = java.util.Base64.getEncoder().encodeToString(block.imageBytes)
                        currentHtml += """<div style="text-align:center;margin:1em 0;"><img src="data:$safeMime;base64,$b64" alt="${SpecializedDocSupport.escapeXml(block.imageName)}" style="max-width:100%;height:auto;"/></div>"""
                    }
                }
                block.tableRows.isNotEmpty() -> {
                    val tableHtml = buildString {
                        append("<table>")
                        block.tableRows.forEachIndexed { rIdx, row ->
                            append("<tr>")
                            val tag = if (rIdx == 0) "th" else "td"
                            row.forEach { cell -> append("<$tag>${documentConverter.escapeHtmlPublic(cell)}</$tag>") }
                            append("</tr>")
                        }
                        append("</table>")
                    }
                    currentHtml += tableHtml
                    currentPlain += block.tableRows.joinToString("\n") { it.joinToString("\t") }
                }
                block.headingLevel >= 3 -> {
                    currentHtml += "<h3>${documentConverter.escapeHtmlPublic(block.text)}</h3>"
                    currentPlain += block.text
                }
                block.isBullet -> {
                    currentHtml += "<p>• ${documentConverter.escapeHtmlPublic(block.text)}</p>"
                    currentPlain += "• ${block.text}"
                }
                block.text.isNotBlank() -> {
                    currentHtml += "<p>${documentConverter.escapeHtmlPublic(block.text)}</p>"
                    currentPlain += block.text
                }
            }
        }
        flush()
        return chapters.ifEmpty {
            listOf(EpubChapter(fallbackTitle.ifBlank { "Body" }, "", "", "<p></p>"))
        }
    }

    private fun splitMarkdownToChapters(md: String, fallbackTitle: String): List<EpubChapter> {
        val cleanMd = DocumentConverter.sanitizeXmlText(md)
        val chapters = mutableListOf<EpubChapter>()
        var currentTitle = fallbackTitle.ifBlank { "Body" }
        val buffer = mutableListOf<String>()

        fun flush() {
            val content = buffer.joinToString("\n").trim()
            if (content.isNotBlank()) {
                val htmlLines = mutableListOf<String>()
                var skippedDuplicateTopHeading = false
                buffer.forEach { line ->
                    val trimmed = line.trim()
                    when {
                        trimmed.startsWith("### ") -> htmlLines += "<h3>${documentConverter.escapeHtmlPublic(trimmed.drop(4).trim())}</h3>"
                        trimmed.startsWith("## ") -> {
                            val hText = trimmed.drop(3).trim()
                            if (!skippedDuplicateTopHeading && htmlLines.isEmpty() && hText == currentTitle) {
                                skippedDuplicateTopHeading = true
                            } else {
                                htmlLines += "<h2>${documentConverter.escapeHtmlPublic(hText)}</h2>"
                            }
                        }
                        trimmed.startsWith("# ") -> {
                            val hText = trimmed.drop(2).trim()
                            if (!skippedDuplicateTopHeading && htmlLines.isEmpty() && hText == currentTitle) {
                                skippedDuplicateTopHeading = true
                            } else {
                                htmlLines += "<h1>${documentConverter.escapeHtmlPublic(hText)}</h1>"
                            }
                        }
                        trimmed.isEmpty() -> Unit
                        else -> htmlLines += "<p>${documentConverter.escapeHtmlPublic(trimmed.trimStart(' ', '\u3000'))}</p>"
                    }
                }
                chapters += EpubChapter(currentTitle, content, content, htmlLines.joinToString("\n"))
            }
            buffer.clear()
        }

        cleanMd.replace("\r\n", "\n").replace('\r', '\n').lines().forEach { line ->
            val trimmed = line.trim()
            if ((trimmed.startsWith("# ") || trimmed.startsWith("## ")) && buffer.isNotEmpty()) {
                flush()
                currentTitle = trimmed.trimStart('#', ' ').ifBlank { currentTitle }
            } else if ((trimmed.startsWith("# ") || trimmed.startsWith("## ")) && chapters.isEmpty() && buffer.isEmpty()) {
                currentTitle = trimmed.trimStart('#', ' ').ifBlank { currentTitle }
            }
            buffer += line
        }
        flush()
        return chapters.ifEmpty {
            listOf(EpubChapter(fallbackTitle, cleanMd, cleanMd, "<p>${documentConverter.escapeHtmlPublic(cleanMd)}</p>"))
        }
    }

    private fun splitHtmlToChapters(html: String, fallbackTitle: String, baseDir: File? = null): List<EpubChapter> {
        val richBlocks = documentConverter.parseHtmlToRichBlocks(html, baseDir = baseDir)
        if (richBlocks.any { it.imageBytes != null || it.tableRows.isNotEmpty() || it.headingLevel in 1..2 }) {
            return splitRichBlocksToEpubChapters(richBlocks, fallbackTitle)
        }
        val plain = SpecializedDocSupport.htmlToPlainText(html)
        return splitPlainTextToChapters(plain, fallbackTitle)
    }

    fun splitPlainTextToChapters(text: String, fallbackTitle: String): List<EpubChapter> {
        val lines = DocumentConverter.sanitizeXmlText(text)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()

        val chapters = mutableListOf<EpubChapter>()
        var currentTitle = fallbackTitle.ifBlank { "Body" }
        val currentParagraphs = mutableListOf<String>()
        var currentCharCount = 0
        var hasDetectedChapterHeading = false

        fun flushChapter(autoSubIndex: Int? = null) {
            if (currentParagraphs.isEmpty()) return
            val title = if (autoSubIndex != null) "$currentTitle ($autoSubIndex)" else currentTitle
            val bodyHtml = currentParagraphs.joinToString("\n") { p ->
                "<p>${documentConverter.escapeHtmlPublic(p)}</p>"
            }
            val plain = currentParagraphs.joinToString("\n\n")
            chapters += EpubChapter(title, plain, plain, bodyHtml)
            currentParagraphs.clear()
            currentCharCount = 0
        }

        var autoSubCount = 0
        for (rawLine in lines) {
            val cleanedLine = rawLine.trim().trimStart('\u3000').trimEnd('\u3000')
            if (cleanedLine.isEmpty()) continue

            if (isNovelChapterHeading(cleanedLine)) {
                hasDetectedChapterHeading = true
                autoSubCount = 0
                flushChapter()
                currentTitle = cleanedLine
            } else {
                currentParagraphs += cleanedLine
                currentCharCount += cleanedLine.length
                // Split untitled massive walls cleanly on paragraph boundaries (never mid-sentence)
                val limit = if (hasDetectedChapterHeading) 20000 else 5500
                if (currentCharCount >= limit) {
                    if (!hasDetectedChapterHeading && chapters.isEmpty() && currentTitle == fallbackTitle) {
                        currentTitle = "Body"
                    }
                    autoSubCount++
                    flushChapter(if (hasDetectedChapterHeading) autoSubCount else null)
                    if (!hasDetectedChapterHeading) {
                        currentTitle = "Section ${chapters.size + 1}"
                    }
                }
            }
        }
        flushChapter(if (hasDetectedChapterHeading && autoSubCount > 0) autoSubCount + 1 else null)

        if (chapters.isEmpty()) {
            return listOf(EpubChapter(fallbackTitle.ifBlank { "Body" }, "", "", "<p></p>"))
        }
        // If no chapter headings matched and file fell into default title sequence, keep clean single-chapter fallback title
        if (!hasDetectedChapterHeading && chapters.size == 1) {
            val only = chapters.first()
            return listOf(only.copy(title = fallbackTitle.ifBlank { "Body" }))
        }
        return chapters
    }

    private fun isNovelChapterHeading(line: String): Boolean {
        if (line.length > 48) return false
        val last = line.lastOrNull() ?: return false
        if (last == '，' || last == '。' || last == '”' || last == '’' || last == ',') return false
        return SpecializedDocSupport.CHAPTER_HEADING_REGEX.matches(line) || SpecializedDocSupport.SPECIAL_CHAPTER_REGEX.matches(line)
    }

    fun writeEpubFile(
        bookTitle: String,
        author: String,
        chapters: List<EpubChapter>,
        outputFile: File
    ) {
        val uid = "urn:uuid:${UUID.randomUUID()}"
        val safeTitle = SpecializedDocSupport.escapeXml(bookTitle.ifBlank { "OmniFormat Book" })
        val safeAuthor = SpecializedDocSupport.escapeXml(author.ifBlank { "OmniFormat" })

        ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
            // EPUB spec requires `mimetype` as the very first STORED (uncompressed) entry.
            val mimeBytes = "application/epub+zip".toByteArray(Charsets.US_ASCII)
            val crc = CRC32().apply { update(mimeBytes) }.value
            val mimeEntry = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimeBytes.size.toLong()
                compressedSize = mimeBytes.size.toLong()
                this.crc = crc
            }
            zos.putNextEntry(mimeEntry)
            zos.write(mimeBytes)
            zos.closeEntry()

            zos.setLevel(Deflater.DEFAULT_COMPRESSION)

            SpecializedDocSupport.putZipText(
                zos,
                "META-INF/container.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>"""
            )

            SpecializedDocSupport.putZipText(
                zos,
                "OEBPS/style.css",
                "body { font-family: serif, sans-serif; line-height: 1.75; margin: 0; padding: 4% 5%; color: #1c1c1e; text-align: justify; } " +
                    "h1, h2, h3 { font-family: sans-serif; line-height: 1.35; margin: 1.2em 0 0.8em; text-align: left; } " +
                    "p { text-indent: 2em; margin: 0.55em 0; word-break: break-word; } " +
                    "img { max-width: 100%; height: auto; } " +
                    "table { border-collapse: collapse; width: 100%; margin: 1em 0; } " +
                    "th, td { border: 1px solid #cbd5e1; padding: 6px 8px; text-indent: 0; }"
            )

            data class EpubImageAsset(
                val id: String,
                val href: String,
                val mime: String,
                val bytes: ByteArray
            )
            val imageAssets = mutableListOf<EpubImageAsset>()
            val dataUriRegex = Regex("""src\s*=\s*(?:"(data:[^"]*)"|'(data:[^']*)')""", RegexOption.IGNORE_CASE)

            chapters.forEachIndexed { idx, ch ->
                val fileName = "OEBPS/chapter_${String.format(Locale.US, "%03d", idx + 1)}.xhtml"
                val sanitizedHtml = DocumentConverter.sanitizeUntrustedHtml(ch.bodyHtml)
                val rewrittenBody = dataUriRegex.replace(sanitizedHtml) { m ->
                    val rawDataUri = m.groupValues[1].ifEmpty { m.groupValues[2] }
                    val safeUri = DocumentConverter.decodeSafeDataImageUri(rawDataUri)
                    if (safeUri != null) {
                        val (decoded, mime) = safeUri
                        val imgNum = imageAssets.size + 1
                        val ext = SpecializedDocSupport.mimeTypeToExt(mime).let { if (it == "bin") "png" else it }
                        val href = "images/img_${String.format(Locale.US, "%03d", imgNum)}.$ext"
                        imageAssets += EpubImageAsset("img$imgNum", href, mime, decoded)
                        """src="$href""""
                    } else {
                        """src="""""
                    }
                }
                val xhtml = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="zh-CN">
<head>
  <meta charset="UTF-8"/>
  <title>${SpecializedDocSupport.escapeXml(ch.title)}</title>
  <link rel="stylesheet" type="text/css" href="style.css"/>
</head>
<body>
  <h1>${SpecializedDocSupport.escapeXml(ch.title)}</h1>
  $rewrittenBody
</body>
</html>"""
                SpecializedDocSupport.putZipText(zos, fileName, xhtml)
            }

            imageAssets.forEach { asset ->
                zos.putNextEntry(ZipEntry("OEBPS/${asset.href}"))
                zos.write(asset.bytes)
                zos.closeEntry()
            }

            val navItems = chapters.mapIndexed { idx, ch ->
                val href = "chapter_${String.format(Locale.US, "%03d", idx + 1)}.xhtml"
                """<navPoint id="navPoint-${idx + 1}" playOrder="${idx + 1}"><navLabel><text>${SpecializedDocSupport.escapeXml(ch.title)}</text></navLabel><content src="$href"/></navPoint>"""
            }.joinToString("\n    ")

            SpecializedDocSupport.putZipText(
                zos,
                "OEBPS/toc.ncx",
                """<?xml version="1.0" encoding="UTF-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
  <head>
    <meta name="dtb:uid" content="$uid"/>
    <meta name="dtb:depth" content="1"/>
  </head>
  <docTitle><text>$safeTitle</text></docTitle>
  <navMap>
    $navItems
  </navMap>
</ncx>"""
            )

            val manifestItems = buildList {
                chapters.indices.forEach { idx ->
                    val href = "chapter_${String.format(Locale.US, "%03d", idx + 1)}.xhtml"
                    add("""<item id="ch${idx + 1}" href="$href" media-type="application/xhtml+xml"/>""")
                }
                imageAssets.forEach { asset ->
                    add("""<item id="${asset.id}" href="${asset.href}" media-type="${asset.mime}"/>""")
                }
            }.joinToString("\n    ")
            val spineItems = chapters.indices.joinToString("\n    ") { idx ->
                """<itemref idref="ch${idx + 1}"/>"""
            }

            SpecializedDocSupport.putZipText(
                zos,
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" unique-identifier="BookId" version="2.0">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:title>$safeTitle</dc:title>
    <dc:creator>$safeAuthor</dc:creator>
    <dc:language>zh-CN</dc:language>
    <dc:identifier id="BookId">$uid</dc:identifier>
  </metadata>
  <manifest>
    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
    <item id="css" href="style.css" media-type="text/css"/>
    $manifestItems
  </manifest>
  <spine toc="ncx">
    $spineItems
  </spine>
</package>"""
            )
            zos.flush()
        }
    }
}
