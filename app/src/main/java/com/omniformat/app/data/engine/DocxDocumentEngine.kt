package com.omniformat.app.data.engine

import com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock
import com.omniformat.app.data.engine.OfficeDocumentEngine.TextRun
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
 * Word (DOC/DOCX) parser, exporter, and OOXML writer extracted from [OfficeDocumentEngine].
 */
internal class DocxDocumentEngine(
    private val documentConverter: DocumentConverter
) {
    suspend fun convertFromDoc(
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

    suspend fun convertFromDocx(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        if (targetFormat == FileFormat.ZIP) {
            OfficeOoxmlSupport.extractZipMediaEntries(sourceFile, "word/media/", outputFile, onProgress)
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
            else -> throw ConversionException(ConversionError.UnsupportedConversion("DOCX", targetFormat.label))
        }
    }

    suspend fun convertToDocx(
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

    fun parseDocxBlocks(file: File): List<DocxBlock> {
        val blocks = mutableListOf<DocxBlock>()
        ZipFile(file).use { zip ->
            val docEntry = zip.getEntry("word/document.xml")
                ?: throw ConversionException(ConversionError.MissingRequiredContent("word/document.xml"))
            val relMap = OfficeOoxmlSupport.parseOoxmlRels(zip, "word/_rels/document.xml.rels", "word")
            val (defaultStyle, styleMap) = parseDocxStyles(zip)
            val dom = zip.getInputStream(docEntry).use { OfficeOoxmlSupport.parseXml(it) }
            val body = OfficeOoxmlSupport.findFirstChildByLocalName(dom.documentElement, "body") ?: dom.documentElement

            fun attrVal(el: Element, localAttrName: String = "val"): String {
                val attrs = el.attributes
                for (j in 0 until attrs.length) {
                    val attr = attrs.item(j)
                    if (OfficeOoxmlSupport.localName(attr).equals(localAttrName, ignoreCase = true) && attr.nodeValue.isNotBlank()) {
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
            val sectPr = OfficeOoxmlSupport.findFirstChildByLocalName(body, "sectPr")
            if (sectPr != null) {
                OfficeOoxmlSupport.findFirstChildByLocalName(sectPr, "pgSz")?.let { pgSz ->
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
                OfficeOoxmlSupport.findFirstChildByLocalName(sectPr, "pgMar")?.let { pgMar ->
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
                val rFonts = rPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "rFonts") } ?: return null
                val eastAsia = attrVal(rFonts, "eastAsia").trim()
                val ascii = attrVal(rFonts, "ascii").trim()
                val hAnsi = attrVal(rFonts, "hAnsi").trim()
                val chosen = eastAsia.ifBlank { ascii.ifBlank { hAnsi } }
                return chosen.takeIf { it.isNotBlank() }
            }

            fun parseBoolProp(rPr: Element?, tag: String): Boolean? {
                val el = rPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, tag) } ?: return null
                val v = attrVal(el, "val").lowercase()
                return v != "0" && v != "false" && v != "none"
            }

            fun parseHalfPtSize(rPr: Element?): Float? {
                val sz = rPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "sz") }
                    ?: rPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "szCs") }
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
                        val ln = OfficeOoxmlSupport.localName(n)
                        if (ln == "Fallback") return
                        var nextW = curW
                        var nextH = curH
                        var nextAlign = curAlign
                        if (ln == "inline" || ln == "anchor") {
                            OfficeOoxmlSupport.findFirstChildByLocalName(n, "extent")?.let { extEl ->
                                val cx = attrVal(extEl, "cx").toLongOrNull()
                                val cy = attrVal(extEl, "cy").toLongOrNull()
                                if (cx != null && cy != null && cx > 0L && cy > 0L) {
                                    nextW = (cx / 12700.0).toFloat()
                                    nextH = (cy / 12700.0).toFloat()
                                }
                            }
                            if (ln == "anchor") {
                                val posH = OfficeOoxmlSupport.findFirstChildByLocalName(n, "positionH")
                                val alignTxt = posH?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "align") }?.textContent?.trim()?.lowercase()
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

            var totalImageBytes = 0L

            fun emitImageRef(ref: ParsedDocxImageRef, defaultAlign: Int, pageBreak: Boolean): Boolean {
                val remainingBudget = OfficeOoxmlSupport.MAX_DOCX_TOTAL_IMAGE_BYTES - totalImageBytes
                if (remainingBudget <= 0L) return false
                val zipPath = relMap[ref.relId] ?: return false
                val imgEntry = zip.getEntry(zipPath) ?: return false
                val entryCap = min(OfficeOoxmlSupport.MAX_DOCX_IMAGE_BYTES, remainingBudget)
                val bytes = try {
                    zip.getInputStream(imgEntry).use {
                        BoundedStreamReader.readBoundedBytes(it, entryCap, "DOCX 图片 $zipPath")
                    }
                } catch (e: ConversionException) {
                    if (e.error is ConversionError.FileSizeLimitExceeded &&
                        remainingBudget < OfficeOoxmlSupport.MAX_DOCX_IMAGE_BYTES
                    ) {
                        return false
                    }
                    throw e
                } catch (_: Exception) {
                    return false
                }
                if (bytes.isEmpty() || totalImageBytes + bytes.size.toLong() > OfficeOoxmlSupport.MAX_DOCX_TOTAL_IMAGE_BYTES) {
                    return false
                }
                totalImageBytes += bytes.size.toLong()
                val ext = zipPath.substringAfterLast('.', "png").lowercase()
                val mime = OfficeOoxmlSupport.extToImageMime(ext)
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
                    val ln = OfficeOoxmlSupport.localName(node)
                    if (ln == "Fallback") continue
                    when (ln) {
                        "p" -> {
                            val pPr = OfficeOoxmlSupport.findFirstChildByLocalName(node, "pPr")
                            val pStyleId = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "pStyle") }
                                ?.let { attrVal(it, "val") }
                                ?.trim()
                                ?.lowercase()
                                .orEmpty()
                            val resolvedStyle = styleMap[pStyleId] ?: defaultStyle
                            val outlineLvl = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "outlineLvl") }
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
                            val isBullet = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "numPr") } != null
                            val jcRaw = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "jc") }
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
                            val spacingEl = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "spacing") }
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

                            val indEl = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "ind") }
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
                            val tabStopsPt = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "tabs") }?.let { tabsEl ->
                                OfficeOoxmlSupport.directChildrenByLocalName(tabsEl, "tab").mapNotNull { tabEl ->
                                    val tVal = attrVal(tabEl, "val").lowercase()
                                    if (tVal == "clear") null
                                    else attrVal(tabEl, "pos").toFloatOrNull()?.div(20f)?.takeIf { it > 4f }
                                }.sorted()
                            }.orEmpty()
                            val keepNext = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "keepNext") } != null

                            val hasPPrPageBreak = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "pageBreakBefore") } != null
                            if (hasPPrPageBreak) pendingPageBreak = true

                            val pRPr = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "rPr") }
                            val baseBold = parseBoolProp(pRPr, "b") ?: resolvedStyle.isBold ?: false
                            val baseItalic = parseBoolProp(pRPr, "i") ?: resolvedStyle.isItalic ?: false
                            val baseUnderline = parseBoolProp(pRPr, "u") ?: resolvedStyle.isUnderline ?: false
                            val baseSize = parseHalfPtSize(pRPr) ?: resolvedStyle.fontSizePt
                            val baseColor = parseColorHex(pRPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "color") }) ?: resolvedStyle.colorHex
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
                                    val cln = OfficeOoxmlSupport.localName(child)
                                    if (cln == "Fallback" || cln == "pPr") continue
                                    if (cln == "r") {
                                        val rPr = OfficeOoxmlSupport.findFirstChildByLocalName(child, "rPr")
                                        val rBold = parseBoolProp(rPr, "b") ?: baseBold
                                        val rItalic = parseBoolProp(rPr, "i") ?: baseItalic
                                        val rUnderline = parseBoolProp(rPr, "u") ?: baseUnderline
                                        val rStrike = parseBoolProp(rPr, "strike") ?: false
                                        val rSize = parseHalfPtSize(rPr) ?: baseSize
                                        val rColor = parseColorHex(rPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "color") }) ?: baseColor
                                        val rFamily = parseFontFamily(rPr) ?: baseFamily

                                        val runKids = child.childNodes
                                        for (rk in 0 until runKids.length) {
                                            val rNode = runKids.item(rk) as? Element ?: continue
                                            val rln = OfficeOoxmlSupport.localName(rNode)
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
                            val gridCols = OfficeOoxmlSupport.findFirstChildByLocalName(node, "tblGrid")
                                ?.let { grid ->
                                    OfficeOoxmlSupport.directChildrenByLocalName(grid, "gridCol")
                                        .mapNotNull { attrVal(it, "w").toFloatOrNull()?.takeIf { w -> w > 0f } }
                                }
                                .orEmpty()
                            val colFractions = if (gridCols.size >= 2) {
                                val sum = gridCols.sum().coerceAtLeast(1f)
                                gridCols.map { it / sum }
                            } else emptyList()

                            val rows = mutableListOf<List<String>>()
                            val tableImages = mutableListOf<ParsedDocxImageRef>()
                            val trList = OfficeOoxmlSupport.directChildrenByLocalName(node, "tr")
                            for (tr in trList) {
                                val cells = mutableListOf<String>()
                                for (tc in OfficeOoxmlSupport.directChildrenByLocalName(tr, "tc")) {
                                    tableImages += extractDrawingImages(tc)
                                    val cellText = OfficeOoxmlSupport.directChildrenByLocalName(tc, "p")
                                        .map { p -> OfficeOoxmlSupport.collectDescendantText(p, setOf("t", "tab", "br")).trim() }
                                        .filter { it.isNotEmpty() }
                                        .joinToString("\n")
                                        .ifBlank { OfficeOoxmlSupport.collectDescendantText(tc, setOf("t", "tab", "br")).trim() }
                                    cells += cellText
                                    val span = OfficeOoxmlSupport.findFirstChildByLocalName(tc, "tcPr")
                                        ?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "gridSpan") }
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

    private fun parseDocxStyles(zip: ZipFile): Pair<DocxStyleDef, Map<String, DocxStyleDef>> {
        val entry = zip.getEntry("word/styles.xml") ?: return DocxStyleDef() to emptyMap()
        val dom = try {
            zip.getInputStream(entry).use { OfficeOoxmlSupport.parseXml(it) }
        } catch (e: ConversionException) {
            throw e
        } catch (_: Exception) {
            return DocxStyleDef() to emptyMap()
        }

        fun attr(el: Element, localAttr: String = "val"): String {
            val attrs = el.attributes
            for (j in 0 until attrs.length) {
                val a = attrs.item(j)
                if (OfficeOoxmlSupport.localName(a).equals(localAttr, ignoreCase = true) && a.nodeValue.isNotBlank()) {
                    return a.nodeValue
                }
            }
            return ""
        }

        fun extractStyleProps(styleId: String, pPr: Element?, rPr: Element?, nameVal: String, basedOn: String?): DocxStyleDef {
            val outlineLvl = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "outlineLvl") }?.let { attr(it, "val").toIntOrNull() }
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
            val jc = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "jc") }?.let { attr(it, "val").lowercase() }.orEmpty()
            val align = when (jc) {
                "left", "start" -> 0
                "center" -> 1
                "right", "end" -> 2
                "both", "distribute" -> 3
                else -> null
            }
            val spacingEl = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "spacing") }
            val spaceBefore = spacingEl?.let { attr(it, "before").toFloatOrNull()?.div(20f) }
            val spaceAfter = spacingEl?.let { attr(it, "after").toFloatOrNull()?.div(20f) }
            val lineMult = spacingEl?.let { sp ->
                val v = attr(sp, "line").toFloatOrNull()
                val r = attr(sp, "lineRule").lowercase()
                if (v != null && v > 0f && (r.isEmpty() || r == "auto")) (v / 240f).coerceIn(0.9f, 2.5f) else null
            }
            val indEl = pPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "ind") }
            val leftInd = indEl?.let { attr(it, "left").ifBlank { attr(it, "start") }.toFloatOrNull()?.div(20f) }
            val firstInd = indEl?.let { attr(it, "firstLine").toFloatOrNull()?.div(20f) }

            val szPt = rPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "sz") ?: OfficeOoxmlSupport.findFirstChildByLocalName(it, "szCs") }
                ?.let { attr(it, "val").toFloatOrNull()?.div(2f) }
                ?.takeIf { it in 5f..120f }
            val rFonts = rPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "rFonts") }
            val fontFam = rFonts?.let {
                attr(it, "eastAsia").trim().ifBlank { attr(it, "ascii").trim().ifBlank { attr(it, "hAnsi").trim() } }
            }?.takeIf { it.isNotBlank() }
            val colorHex = rPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "color") }
                ?.let { attr(it, "val").trim().removePrefix("#").uppercase() }
                ?.takeIf { it.length == 6 && it != "AUTO" && it.all { ch -> ch in '0'..'9' || ch in 'A'..'F' } }
            val bVal = rPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "b") }?.let {
                attr(it, "val").lowercase().let { v -> v != "0" && v != "false" }
            }
            val iVal = rPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "i") }?.let {
                attr(it, "val").lowercase().let { v -> v != "0" && v != "false" }
            }
            val uVal = rPr?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "u") }?.let {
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

        val docDefaultsEl = OfficeOoxmlSupport.findFirstChildByLocalName(dom.documentElement, "docDefaults")
        val defPPr = docDefaultsEl?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "pPrDefault") }
            ?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "pPr") }
        val defRPr = docDefaultsEl?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "rPrDefault") }
            ?.let { OfficeOoxmlSupport.findFirstChildByLocalName(it, "rPr") }
        var defaultStyle = extractStyleProps("__default__", defPPr, defRPr, "", null)

        val rawMap = LinkedHashMap<String, DocxStyleDef>()
        for (styleEl in OfficeOoxmlSupport.directChildrenByLocalName(dom.documentElement, "style")) {
            val styleId = attr(styleEl, "styleId").trim().lowercase()
            if (styleId.isBlank()) continue
            val nameVal = OfficeOoxmlSupport.findFirstChildByLocalName(styleEl, "name")?.let { attr(it, "val") }?.trim()?.lowercase().orEmpty()
            val basedOn = OfficeOoxmlSupport.findFirstChildByLocalName(styleEl, "basedOn")?.let { attr(it, "val") }?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            val def = extractStyleProps(
                styleId = styleId,
                pPr = OfficeOoxmlSupport.findFirstChildByLocalName(styleEl, "pPr"),
                rPr = OfficeOoxmlSupport.findFirstChildByLocalName(styleEl, "rPr"),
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

    fun writeMinimalDocx(lines: List<String>, outputFile: File) {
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

    fun writeDocxBlocks(blocks: List<DocxBlock>, outputFile: File) {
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
                        sb.append(OfficeOoxmlSupport.escapeXml(seg))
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
                    val ext = OfficeOoxmlSupport.mimeToImageExt(block.imageMime)
                    val fileName = "image$idx.$ext"
                    val (rawCx, rawCy) = if (block.imageWidthPt != null && block.imageHeightPt != null &&
                        block.imageWidthPt > 4f && block.imageHeightPt > 4f
                    ) {
                        (block.imageWidthPt * 12700.0).toLong() to (block.imageHeightPt * 12700.0).toLong()
                    } else {
                        val (pxW, pxH) = OfficeOoxmlSupport.probeImagePixelDimensions(imgBytes)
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
                        mime = OfficeOoxmlSupport.extToImageMime(ext),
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
            OfficeOoxmlSupport.putZipText(zos, "[Content_Types].xml", contentTypes)
            OfficeOoxmlSupport.putZipText(zos, "_rels/.rels", rels)
            OfficeOoxmlSupport.putZipText(zos, "word/_rels/document.xml.rels", docRels)
            OfficeOoxmlSupport.putZipText(zos, "word/styles.xml", stylesXml)
            OfficeOoxmlSupport.putZipText(zos, "word/document.xml", documentXml)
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
        return """<w:p><w:pPr>$pbXml<w:spacing w:before="80" w:after="120"/><w:jc w:val="$jcVal"/></w:pPr><w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="$cx" cy="$cy"/><wp:docPr id="$index" name="Picture $index" descr="${OfficeOoxmlSupport.escapeXml(fileName)}"/><wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect="1"/></wp:cNvGraphicFramePr><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic><pic:nvPicPr><pic:cNvPr id="$index" name="${OfficeOoxmlSupport.escapeXml(fileName)}"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="$relId"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"""
    }

    fun docxBlocksToMarkdown(blocks: List<DocxBlock>): String = buildString {
        blocks.forEach { block ->
            if (block.imageBytes != null && block.imageBytes.isNotEmpty()) {
                val safeMime = DocumentConverter.normalizeAllowedDataImageMime(block.imageMime)
                if (safeMime != null && block.imageBytes.size <= DocumentConverter.MAX_INLINE_DATA_IMAGE_BYTES) {
                    val b64 = java.util.Base64.getEncoder().encodeToString(block.imageBytes)
                    val alt = block.imageName.ifBlank { "image" }
                    append("![$alt](data:$safeMime;base64,$b64)\n\n")
                }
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

    fun docxBlocksToPlainText(blocks: List<DocxBlock>): String = buildString {
        blocks.forEach { block ->
            if (block.tableRows.isNotEmpty()) {
                block.tableRows.forEach { row -> append(row.joinToString("\t")).append('\n') }
                append('\n')
            } else if (block.text.isNotBlank()) {
                append(block.text).append("\n\n")
            }
        }
    }.trim()
}
