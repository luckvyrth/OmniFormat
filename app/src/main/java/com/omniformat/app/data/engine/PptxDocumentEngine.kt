package com.omniformat.app.data.engine

import com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock
import com.omniformat.app.data.engine.OfficeDocumentEngine.PptxSlide
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.BufferedOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.min

/**
 * Presentation (PPT/PPTX) parser and exporter extracted from [OfficeDocumentEngine].
 */
internal class PptxDocumentEngine(
    private val documentConverter: DocumentConverter,
    private val docxEngine: DocxDocumentEngine
) {
    suspend fun convertFromPpt(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val slides = LegacyPptParser.extractSlides(sourceFile, ::parsePptxSlides)
        if (slides.isEmpty()) throw ConversionException(ConversionError.EmptyDocument)
        onProgress(0.50f)
        exportSlides(slides, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    suspend fun convertFromPptx(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        if (targetFormat == FileFormat.ZIP) {
            OfficeOoxmlSupport.extractZipMediaEntries(sourceFile, "ppt/media/", outputFile, onProgress)
            return
        }
        val needImages = targetFormat !in setOf(FileFormat.TXT, FileFormat.MARKDOWN)
        val slides = parsePptxSlides(sourceFile, includeImages = needImages)
        if (slides.isEmpty()) throw ConversionException(ConversionError.EmptyDocument)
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
            else -> throw ConversionException(ConversionError.UnsupportedConversion("PPTX", targetFormat.label))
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

    fun parsePptxSlides(file: File, includeImages: Boolean = true): List<PptxSlide> {
        ZipFile(file).use { zip ->
            val presRelMap = OfficeOoxmlSupport.parseOoxmlRels(zip, "ppt/_rels/presentation.xml.rels", "ppt")
            val orderedSlidePaths = zip.getEntry("ppt/presentation.xml")?.let { presEntry ->
                try {
                    val presDom = zip.getInputStream(presEntry).use { OfficeOoxmlSupport.parseXml(it) }
                    val sldIdLst = OfficeOoxmlSupport.findFirstChildByLocalName(presDom.documentElement, "sldIdLst")
                    sldIdLst?.let { lst ->
                        OfficeOoxmlSupport.directChildrenByLocalName(lst, "sldId").mapNotNull { el ->
                            val rId = el.getAttributeNS(
                                "http://schemas.openxmlformats.org/officeDocument/2006/relationships",
                                "id"
                            ).ifBlank { el.getAttribute("r:id") }.takeIf { it.isNotBlank() }
                            rId?.let { presRelMap[it] }?.takeIf { path -> zip.getEntry(path) != null }
                        }
                    }
                } catch (e: ConversionException) {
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

            var totalImageBytes = 0L

            return slideEntries.mapIndexed { idx, entry ->
                val slideFileName = entry.name.substringAfterLast('/')
                val slideNum = Regex("\\d+").find(slideFileName)?.value?.toIntOrNull() ?: (idx + 1)
                val dom = zip.getInputStream(entry).use { OfficeOoxmlSupport.parseXml(it) }

                // Extract native <a:tbl> tables separately so cells don't flatten into bullet lines
                val tables = mutableListOf<List<List<String>>>()
                fun collectSlideTables(n: Node) {
                    if (n is Element) {
                        val ln = OfficeOoxmlSupport.localName(n)
                        if (ln == "Fallback") return
                        if (ln == "tbl") {
                            val rows = OfficeOoxmlSupport.directChildrenByLocalName(n, "tr").map { tr ->
                                OfficeOoxmlSupport.directChildrenByLocalName(tr, "tc").map { tc ->
                                    OfficeOoxmlSupport.collectParagraphLines(tc, "p", "t").joinToString(" ").trim()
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

                val lines = OfficeOoxmlSupport.collectParagraphLines(dom.documentElement, "p", "t", skipTags = setOf("tbl", "Fallback"))
                val relMap = OfficeOoxmlSupport.parseOoxmlRels(zip, "ppt/slides/_rels/$slideFileName.rels", "ppt/slides")
                val slideImages = mutableListOf<Pair<ByteArray, String>>()
                fun collectSlideBlips(n: Node) {
                    if (n is Element) {
                        if (OfficeOoxmlSupport.localName(n) == "Fallback") return
                        if (OfficeOoxmlSupport.localName(n) == "blip") {
                            val attrs = n.attributes
                            for (j in 0 until attrs.length) {
                                val a = attrs.item(j)
                                if (OfficeOoxmlSupport.localName(a) == "embed" && a.nodeValue.isNotBlank()) {
                                    val targetPath = relMap[a.nodeValue]
                                    val imgEntry = targetPath?.let { zip.getEntry(it) }
                                    if (imgEntry != null) {
                                        val remainingBudget = OfficeOoxmlSupport.MAX_PPTX_TOTAL_IMAGE_BYTES - totalImageBytes
                                        if (remainingBudget > 0L) {
                                            val entryCap = min(OfficeOoxmlSupport.MAX_PPTX_IMAGE_BYTES, remainingBudget)
                                            val bytes = try {
                                                zip.getInputStream(imgEntry).use {
                                                    BoundedStreamReader.readBoundedBytes(it, entryCap, "PPTX 图片 $targetPath")
                                                }
                                            } catch (e: ConversionException) {
                                                if (e.error is ConversionError.FileSizeLimitExceeded &&
                                                    remainingBudget < OfficeOoxmlSupport.MAX_PPTX_IMAGE_BYTES
                                                ) {
                                                    null
                                                } else {
                                                    throw e
                                                }
                                            } catch (_: Exception) {
                                                null
                                            }
                                            if (bytes != null && bytes.isNotEmpty() &&
                                                totalImageBytes + bytes.size.toLong() <= OfficeOoxmlSupport.MAX_PPTX_TOTAL_IMAGE_BYTES
                                            ) {
                                                val ext = targetPath.substringAfterLast('.', "png")
                                                slideImages += bytes to OfficeOoxmlSupport.extToImageMime(ext)
                                                totalImageBytes += bytes.size.toLong()
                                            }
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
                    val notesDom = zip.getInputStream(notesEntry).use { OfficeOoxmlSupport.parseXml(it) }
                    OfficeOoxmlSupport.collectParagraphLines(notesDom.documentElement, "p", "t")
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
}
