package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure offline specialized document & e-book engine supporting:
 * - OFD (Chinese e-invoice / official document): PDF, PNG, JPG, TXT, ZIP
 * - E-books: EPUB (read & write from TXT/MD/HTML/FB2), FB2, CBZ (<-> PDF / ZIP)
 * - Legacy & OpenDocument: RTF, ODT, ODS, ODP
 * - Mail & Offline Web Archives: EML, MHTML/MHT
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
            sourceFormat == FileFormat.OFD -> convertOfd(sourceFile, targetFormat, quality, outputFile, onProgress)
            sourceFormat == FileFormat.EPUB -> convertFromEpub(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.FB2 -> convertFb2(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.CBZ -> convertFromCbz(sourceFile, targetFormat, quality, outputFile, onProgress)
            sourceFormat == FileFormat.PDF && targetFormat == FileFormat.CBZ -> pdfToCbz(sourceFile, quality, outputFile, onProgress)
            sourceFormat == FileFormat.RTF -> convertRtf(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.ODT -> convertOdt(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.ODS -> convertOds(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.ODP -> convertOdp(sourceFile, targetFormat, quality, outputFile, baseTitle, onProgress)
            sourceFormat == FileFormat.EML || sourceFormat == FileFormat.MHTML ->
                convertMimeContainer(sourceFile, sourceFormat, targetFormat, quality, outputFile, baseTitle, onProgress)
            targetFormat == FileFormat.EPUB -> convertToEpub(sourceFile, sourceFormat, outputFile, baseTitle, onProgress)
            else -> throw UnsupportedOperationException("特色文档引擎暂不支持 ${sourceFormat.label} → ${targetFormat.label}")
        }
    }

    // ---------------------------------------------------------------- OFD

    private data class OfdBox(val x: Float, val y: Float, val w: Float, val h: Float)

    private data class OfdTextItem(
        val x: Float,
        val y: Float,
        val size: Float,
        val color: Int,
        val text: String
    )

    private data class OfdImageItem(
        val box: OfdBox,
        val resourcePath: String
    )

    private data class OfdPathItem(
        val box: OfdBox,
        val abbrev: String,
        val stroke: Boolean,
        val strokeColor: Int,
        val strokeWidth: Float,
        val fill: Boolean,
        val fillColor: Int?,
        val ctm: FloatArray? = null
    )

    private data class OfdPageData(
        val widthMm: Float,
        val heightMm: Float,
        val texts: List<OfdTextItem>,
        val images: List<OfdImageItem>,
        val paths: List<OfdPathItem>
    )

    private suspend fun convertOfd(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) {
        if (targetFormat == FileFormat.ZIP) {
            ZipFile(sourceFile).use { zip ->
                val entries = zip.entries().toList().filter { !it.isDirectory }
                require(entries.isNotEmpty()) { "OFD 容器为空" }
                ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                    var totalCopied = 0L
                    entries.forEachIndexed { idx, entry ->
                        val remainingBudget = MAX_TOTAL_COPY_BYTES - totalCopied
                        if (remainingBudget <= 0L) {
                            throw IllegalArgumentException(
                                "OFD 总解压体积超过安全上限（${MAX_TOTAL_COPY_BYTES} 字节），已中止"
                            )
                        }
                        val entryCap = min(MAX_ENTRY_COPY_BYTES, remainingBudget)
                        zos.putNextEntry(ZipEntry(entry.name))
                        totalCopied += zip.getInputStream(entry).use {
                            BoundedStreamReader.copyBounded(it, zos, entryCap, "OFD 条目 ${entry.name}")
                        }
                        zos.closeEntry()
                        onProgress(0.20f + 0.75f * ((idx + 1).toFloat() / entries.size))
                    }
                    zos.flush()
                }
            }
            return
        }

        val pages = parseOfdPages(sourceFile)
        require(pages.isNotEmpty()) { "OFD 文件中未找到有效页面内容" }
        onProgress(0.45f)

        when (targetFormat) {
            FileFormat.TXT -> {
                val text = buildString {
                    pages.forEachIndexed { idx, page ->
                        if (pages.size > 1) {
                            append("=== 第 ").append(idx + 1).append(" 页 ===\n")
                        }
                        append(extractOfdPageLines(page.texts).joinToString("\n"))
                        if (idx < pages.lastIndex) append("\n\n")
                    }
                }
                outputFile.writeText(text, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.PDF -> {
                ZipFile(sourceFile).use { zip ->
                    val pdf = PdfDocument()
                    try {
                        val ptPerMm = 72f / 25.4f
                        pages.forEachIndexed { idx, page ->
                            currentCoroutineContext().ensureActive()
                            val wPx = max(100, (page.widthMm * ptPerMm).roundToInt())
                            val hPx = max(100, (page.heightMm * ptPerMm).roundToInt())
                            val pdfPage = pdf.startPage(PdfDocument.PageInfo.Builder(wPx, hPx, idx + 1).create())
                            renderOfdPageToCanvas(pdfPage.canvas, page, ptPerMm, zip)
                            pdf.finishPage(pdfPage)
                            onProgress(0.50f + 0.40f * ((idx + 1).toFloat() / pages.size))
                        }
                        BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { pdf.writeTo(it) }
                    } finally {
                        pdf.close()
                    }
                }
                onProgress(0.95f)
            }
            FileFormat.PNG, FileFormat.JPG -> {
                val basePxPerMm = when (quality) {
                    QualityPreset.FAST_COMPRESS -> 120f / 25.4f
                    QualityPreset.RECOMMENDED -> 150f / 25.4f
                    QualityPreset.LOSSLESS -> 200f / 25.4f
                }
                // Pass 1: compute bounded single-canvas layout so multi-page OFDs never hold N bitmaps in RAM simultaneously.
                val rawWidths = pages.map { max(100, (it.widthMm * basePxPerMm).roundToInt()) }
                val rawHeights = pages.map { max(100, (it.heightMm * basePxPerMm).roundToInt()) }
                val rawMaxW = rawWidths.maxOrNull()?.coerceAtLeast(1) ?: 100
                val rawTotalH = rawHeights.sumOf { it.toLong() }.coerceAtLeast(1L)

                var downscale = 1.0
                if (rawTotalH > MAX_OFD_STITCH_HEIGHT) {
                    downscale = min(downscale, MAX_OFD_STITCH_HEIGHT.toDouble() / rawTotalH.toDouble())
                }
                val scaledPixels = (rawMaxW * downscale) * (rawTotalH * downscale)
                if (scaledPixels > MAX_OFD_STITCH_PIXELS) {
                    downscale *= kotlin.math.sqrt(MAX_OFD_STITCH_PIXELS.toDouble() / scaledPixels)
                }
                val effectivePxPerMm = (basePxPerMm * downscale).toFloat().coerceAtLeast(0.5f)
                val outW = max(1, (rawMaxW * downscale).roundToInt())
                val outH = max(1, pages.sumOf { max(1, (it.heightMm * effectivePxPerMm).roundToInt()) })

                ZipFile(sourceFile).use { zip ->
                    val finalBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    try {
                        val canvas = Canvas(finalBitmap)
                        canvas.drawColor(Color.WHITE)
                        var cursorY = 0f
                        pages.forEachIndexed { idx, page ->
                            currentCoroutineContext().ensureActive()
                            val pageH = max(1, (page.heightMm * effectivePxPerMm).roundToInt())
                            canvas.save()
                            canvas.translate(0f, cursorY)
                            renderOfdPageToCanvas(canvas, page, effectivePxPerMm, zip)
                            canvas.restore()
                            cursorY += pageH.toFloat()
                            onProgress(0.50f + 0.35f * ((idx + 1).toFloat() / pages.size))
                        }
                        val format = if (targetFormat == FileFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                        val jpegQ = when (quality) {
                            QualityPreset.FAST_COMPRESS -> 80
                            QualityPreset.RECOMMENDED -> 90
                            QualityPreset.LOSSLESS -> 96
                        }
                        BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { out ->
                            finalBitmap.compress(format, jpegQ, out)
                            out.flush()
                        }
                    } finally {
                        if (!finalBitmap.isRecycled) finalBitmap.recycle()
                    }
                }
                onProgress(0.95f)
            }
            else -> throw UnsupportedOperationException("OFD 暂不支持导出为 ${targetFormat.label}")
        }
    }

    private fun parseOfdPages(file: File): List<OfdPageData> {
        ZipFile(file).use { zip ->
            val ofdEntry = zip.findEntryIgnoreCase("OFD.xml") ?: return emptyList()
            val ofdDom = zip.getInputStream(ofdEntry).use { parseXml(it) }
            val docRootRaw = findFirstDescendantText(ofdDom.documentElement, "DocRoot")
                ?.trimStart('/') ?: "Doc_0/Document.xml"
            val docBaseDir = docRootRaw.substringBeforeLast('/', "")
            val docEntry = zip.findEntryIgnoreCase(docRootRaw) ?: return emptyList()
            val docDom = zip.getInputStream(docEntry).use { parseXml(it) }

            val defaultBox = parseOfdBox(findFirstDescendantText(docDom.documentElement, "PhysicalBox"))
                ?: OfdBox(0f, 0f, 210f, 297f)

            val resMap = mutableMapOf<String, String>()
            val resLocs = findAllDescendantsByLocalName(docDom.documentElement, "DocumentRes") +
                findAllDescendantsByLocalName(docDom.documentElement, "PublicRes")
            resLocs.forEach { el ->
                val resLoc = el.textContent.trim()
                if (resLoc.isNotBlank()) {
                    val fullResPath = resolveZipPath(docBaseDir, resLoc)
                    val resEntry = zip.findEntryIgnoreCase(fullResPath)
                    if (resEntry != null) {
                        val resDom = zip.getInputStream(resEntry).use { parseXml(it) }
                        val resBase = resDom.documentElement.getAttribute("BaseLoc").ifBlank { "Res" }
                        val resDir = fullResPath.substringBeforeLast('/', "")
                        findAllDescendantsByLocalName(resDom.documentElement, "MultiMedia").forEach { mm ->
                            val id = mm.getAttribute("ID")
                            val mediaFile = findFirstDescendantText(mm, "MediaFile")?.trim()
                            if (id.isNotBlank() && !mediaFile.isNullOrBlank()) {
                                val mediaPath = resolveZipPath(resolveZipPath(resDir, resBase), mediaFile)
                                resMap[id] = mediaPath
                            }
                        }
                    }
                }
            }

            val templateMap = mutableMapOf<String, String>()
            findAllDescendantsByLocalName(docDom.documentElement, "TemplatePage").forEach { tp ->
                val id = tp.getAttribute("ID")
                val loc = tp.getAttribute("BaseLoc")
                if (id.isNotBlank() && loc.isNotBlank()) {
                    templateMap[id] = resolveZipPath(docBaseDir, loc)
                }
            }

            fun collectOfdDomObjects(
                domRoot: Element,
                pageBox: OfdBox,
                texts: MutableList<OfdTextItem>,
                images: MutableList<OfdImageItem>,
                paths: MutableList<OfdPathItem>
            ) {
                findAllDescendantsByLocalName(domRoot, "TextObject").forEach { to ->
                    val box = parseOfdBox(to.getAttribute("Boundary")) ?: OfdBox(0f, 0f, pageBox.w, pageBox.h)
                    val size = to.getAttribute("Size").toFloatOrNull() ?: 3.5f
                    val fillColor = findFirstChildByLocalName(to, "FillColor")
                        ?.getAttribute("Value")
                        ?.let(::parseOfdColor)
                        ?: Color.BLACK
                    findAllDescendantsByLocalName(to, "TextCode").forEach { tc ->
                        val tx = tc.getAttribute("X").toFloatOrNull() ?: 0f
                        val ty = tc.getAttribute("Y").toFloatOrNull() ?: size
                        val content = tc.textContent ?: ""
                        if (content.isNotBlank()) {
                            val deltaXs = parseOfdDeltas(tc.getAttribute("DeltaX"), content.length)
                            val deltaYs = parseOfdDeltas(tc.getAttribute("DeltaY"), content.length)
                            if (deltaXs.isEmpty() && deltaYs.isEmpty()) {
                                texts += OfdTextItem(
                                    x = box.x + tx,
                                    y = box.y + ty,
                                    size = size,
                                    color = fillColor,
                                    text = content
                                )
                            } else {
                                var curX = box.x + tx
                                var curY = box.y + ty
                                for (cIdx in content.indices) {
                                    val ch = content[cIdx].toString()
                                    if (ch.isNotBlank()) {
                                        texts += OfdTextItem(
                                            x = curX,
                                            y = curY,
                                            size = size,
                                            color = fillColor,
                                            text = ch
                                        )
                                    }
                                    curX += deltaXs.getOrElse(cIdx) { 0f }
                                    curY += deltaYs.getOrElse(cIdx) { 0f }
                                }
                            }
                        }
                    }
                }

                findAllDescendantsByLocalName(domRoot, "ImageObject").forEach { io ->
                    val box = parseOfdBox(io.getAttribute("Boundary")) ?: return@forEach
                    val resId = io.getAttribute("ResourceID")
                    val resPath = resMap[resId] ?: return@forEach
                    images += OfdImageItem(box, resPath)
                }

                findAllDescendantsByLocalName(domRoot, "PathObject").forEach { po ->
                    val box = parseOfdBox(po.getAttribute("Boundary")) ?: return@forEach
                    val abbrev = findFirstDescendantText(po, "AbbreviatedData")?.trim() ?: return@forEach
                    val lineW = po.getAttribute("LineWidth").toFloatOrNull() ?: 0.3f
                    val strokeAttr = po.getAttribute("Stroke").trim()
                    val stroke = !strokeAttr.equals("false", ignoreCase = true)
                    val strokeColor = findFirstChildByLocalName(po, "StrokeColor")
                        ?.getAttribute("Value")
                        ?.let(::parseOfdColor)
                        ?: Color.DKGRAY
                    val fillColorEl = findFirstChildByLocalName(po, "FillColor")
                    val fillAttr = po.getAttribute("Fill").trim()
                    val fill = fillAttr.equals("true", ignoreCase = true) ||
                        (fillColorEl != null && !fillAttr.equals("false", ignoreCase = true))
                    val fillColor = fillColorEl?.getAttribute("Value")?.let(::parseOfdColor)
                        ?: if (fill) Color.BLACK else null
                    val ctm = parseOfdCtm(po.getAttribute("CTM"))
                    paths += OfdPathItem(
                        box = box,
                        abbrev = abbrev,
                        stroke = stroke,
                        strokeColor = strokeColor,
                        strokeWidth = lineW,
                        fill = fill,
                        fillColor = fillColor,
                        ctm = ctm
                    )
                }
            }

            val pageElements = findAllDescendantsByLocalName(docDom.documentElement, "Page")
            return pageElements.mapNotNull { pageEl ->
                val baseLoc = pageEl.getAttribute("BaseLoc").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val pagePath = resolveZipPath(docBaseDir, baseLoc)
                val pageEntry = zip.findEntryIgnoreCase(pagePath) ?: return@mapNotNull null
                val pageDom = zip.getInputStream(pageEntry).use { parseXml(it) }
                val pageBox = parseOfdBox(findFirstDescendantText(pageDom.documentElement, "PhysicalBox")) ?: defaultBox

                val texts = mutableListOf<OfdTextItem>()
                val images = mutableListOf<OfdImageItem>()
                val paths = mutableListOf<OfdPathItem>()

                // Render referenced TemplatePage (e-invoice table grid, borders, headers) underneath page content
                findAllDescendantsByLocalName(pageDom.documentElement, "Template").forEach { tmplRef ->
                    val tmplId = tmplRef.getAttribute("TemplateID")
                    val tmplPath = templateMap[tmplId]
                    val tmplEntry = tmplPath?.let { zip.findEntryIgnoreCase(it) }
                    if (tmplEntry != null) {
                        runCatching {
                            val tmplDom = zip.getInputStream(tmplEntry).use { parseXml(it) }
                            collectOfdDomObjects(tmplDom.documentElement, pageBox, texts, images, paths)
                        }
                    }
                }

                collectOfdDomObjects(pageDom.documentElement, pageBox, texts, images, paths)
                OfdPageData(pageBox.w, pageBox.h, texts, images, paths)
            }
        }
    }

    private fun renderOfdPageToCanvas(
        canvas: Canvas,
        page: OfdPageData,
        scale: Float,
        zip: ZipFile
    ) {
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        page.paths.forEach { p ->
            val androidPath = parseOfdAbbreviatedPath(p.abbrev, p.box.x, p.box.y, scale, p.ctm)
            if (p.fill && p.fillColor != null) {
                fillPaint.color = p.fillColor
                canvas.drawPath(androidPath, fillPaint)
            }
            if (p.stroke) {
                strokePaint.color = p.strokeColor
                val ctmScale = p.ctm?.let { m ->
                    kotlin.math.hypot(m[0].toDouble(), m[1].toDouble()).toFloat().coerceIn(0.1f, 20f)
                } ?: 1f
                strokePaint.strokeWidth = max(0.8f, p.strokeWidth * ctmScale * scale)
                canvas.drawPath(androidPath, strokePaint)
            }
        }

        val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        page.images.forEach { img ->
            val entry = zip.findEntryIgnoreCase(img.resourcePath) ?: return@forEach
            val bmp = try {
                val imgBytes = zip.getInputStream(entry).use {
                    BoundedStreamReader.readBoundedBytes(it, MAX_ODF_IMAGE_BYTES, "OFD 图片 ${img.resourcePath}")
                }
                BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size)
            } catch (e: IllegalArgumentException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return@forEach
            try {
                val dst = RectF(
                    img.box.x * scale,
                    img.box.y * scale,
                    (img.box.x + img.box.w) * scale,
                    (img.box.y + img.box.h) * scale
                )
                canvas.drawBitmap(bmp, null, dst, imagePaint)
            } finally {
                bmp.recycle()
            }
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        page.texts.forEach { t ->
            textPaint.color = t.color
            textPaint.textSize = max(4f, t.size * scale)
            canvas.drawText(t.text, t.x * scale, t.y * scale, textPaint)
        }
    }

    private fun parseOfdCtm(raw: String?): FloatArray? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.trim().split(Regex("\\s+")).mapNotNull { it.toFloatOrNull() }
        return if (parts.size >= 6) floatArrayOf(parts[0], parts[1], parts[2], parts[3], parts[4], parts[5]) else null
    }

    private fun parseOfdDeltas(raw: String?, maxCount: Int): List<Float> {
        if (raw.isNullOrBlank()) return emptyList()
        val tokens = raw.trim().split(Regex("\\s+"))
        val out = ArrayList<Float>(maxCount)
        var i = 0
        while (i < tokens.size && out.size < maxCount) {
            if (tokens[i].equals("g", ignoreCase = true) && i + 2 < tokens.size) {
                val rep = tokens[i + 1].toIntOrNull()?.coerceIn(1, maxCount) ?: 1
                val delta = tokens[i + 2].toFloatOrNull() ?: 0f
                repeat(min(rep, maxCount - out.size)) { out += delta }
                i += 3
            } else {
                out += (tokens[i].toFloatOrNull() ?: 0f)
                i++
            }
        }
        return out
    }

    private fun parseOfdAbbreviatedPath(
        abbrev: String,
        ox: Float,
        oy: Float,
        scale: Float,
        ctm: FloatArray? = null
    ): Path {
        val path = Path()
        val tokens = abbrev.trim().split(Regex("\\s+"))
        fun mapX(lx: Float, ly: Float): Float {
            val tx = if (ctm != null) ctm[0] * lx + ctm[2] * ly + ctm[4] else lx
            return (ox + tx) * scale
        }
        fun mapY(lx: Float, ly: Float): Float {
            val ty = if (ctm != null) ctm[1] * lx + ctm[3] * ly + ctm[5] else ly
            return (oy + ty) * scale
        }
        var curLx = 0f
        var curLy = 0f
        var startLx = 0f
        var startLy = 0f
        var i = 0
        while (i < tokens.size) {
            when (tokens[i]) {
                "M", "S" -> if (i + 2 < tokens.size) {
                    val lx = tokens[i + 1].toFloatOrNull() ?: 0f
                    val ly = tokens[i + 2].toFloatOrNull() ?: 0f
                    path.moveTo(mapX(lx, ly), mapY(lx, ly))
                    curLx = lx; curLy = ly
                    startLx = lx; startLy = ly
                    i += 3
                } else break
                "L" -> if (i + 2 < tokens.size) {
                    val lx = tokens[i + 1].toFloatOrNull() ?: 0f
                    val ly = tokens[i + 2].toFloatOrNull() ?: 0f
                    path.lineTo(mapX(lx, ly), mapY(lx, ly))
                    curLx = lx; curLy = ly
                    i += 3
                } else break
                "Q" -> if (i + 4 < tokens.size) {
                    val c1x = tokens[i + 1].toFloatOrNull() ?: 0f
                    val c1y = tokens[i + 2].toFloatOrNull() ?: 0f
                    val lx = tokens[i + 3].toFloatOrNull() ?: 0f
                    val ly = tokens[i + 4].toFloatOrNull() ?: 0f
                    path.quadTo(mapX(c1x, c1y), mapY(c1x, c1y), mapX(lx, ly), mapY(lx, ly))
                    curLx = lx; curLy = ly
                    i += 5
                } else break
                "B" -> if (i + 6 < tokens.size) {
                    val x1 = tokens[i + 1].toFloatOrNull() ?: 0f
                    val y1 = tokens[i + 2].toFloatOrNull() ?: 0f
                    val x2 = tokens[i + 3].toFloatOrNull() ?: 0f
                    val y2 = tokens[i + 4].toFloatOrNull() ?: 0f
                    val x3 = tokens[i + 5].toFloatOrNull() ?: 0f
                    val y3 = tokens[i + 6].toFloatOrNull() ?: 0f
                    path.cubicTo(
                        mapX(x1, y1), mapY(x1, y1),
                        mapX(x2, y2), mapY(x2, y2),
                        mapX(x3, y3), mapY(x3, y3)
                    )
                    curLx = x3; curLy = y3
                    i += 7
                } else break
                "A" -> if (i + 7 < tokens.size) {
                    val rx = tokens[i + 1].toDoubleOrNull() ?: 0.0
                    val ry = tokens[i + 2].toDoubleOrNull() ?: 0.0
                    val rotDeg = tokens[i + 3].toDoubleOrNull() ?: 0.0
                    val largeArc = (tokens[i + 4].toIntOrNull() ?: 0) != 0
                    val sweep = (tokens[i + 5].toIntOrNull() ?: 0) != 0
                    val ex = tokens[i + 6].toFloatOrNull() ?: curLx
                    val ey = tokens[i + 7].toFloatOrNull() ?: curLy
                    appendEllipticalArcAsCubics(
                        path = path,
                        x0 = curLx.toDouble(),
                        y0 = curLy.toDouble(),
                        rxIn = rx,
                        ryIn = ry,
                        angleDeg = rotDeg,
                        largeArc = largeArc,
                        sweep = sweep,
                        x1 = ex.toDouble(),
                        y1 = ey.toDouble(),
                        mapPoint = { px, py -> mapX(px, py) to mapY(px, py) }
                    )
                    curLx = ex; curLy = ey
                    i += 8
                } else break
                "C" -> {
                    path.close()
                    curLx = startLx; curLy = startLy
                    i += 1
                }
                else -> i += 1
            }
        }
        return path
    }

    /**
     * Converts an SVG/OFD endpoint-parameterized elliptical arc (`A rx ry rot largeArc sweep x y`)
     * into exact cubic Bézier segments mapped through [mapPoint] (supporting arbitrary CTM transforms).
     */
    private fun appendEllipticalArcAsCubics(
        path: Path,
        x0: Double,
        y0: Double,
        rxIn: Double,
        ryIn: Double,
        angleDeg: Double,
        largeArc: Boolean,
        sweep: Boolean,
        x1: Double,
        y1: Double,
        mapPoint: (Float, Float) -> Pair<Float, Float>
    ) {
        if (kotlin.math.abs(x1 - x0) < 1e-6 && kotlin.math.abs(y1 - y0) < 1e-6) return
        var rx = kotlin.math.abs(rxIn)
        var ry = kotlin.math.abs(ryIn)
        if (rx < 1e-6 || ry < 1e-6) {
            val (mx, my) = mapPoint(x1.toFloat(), y1.toFloat())
            path.lineTo(mx, my)
            return
        }
        val phi = Math.toRadians(angleDeg % 360.0)
        val cosPhi = kotlin.math.cos(phi)
        val sinPhi = kotlin.math.sin(phi)
        val dx2 = (x0 - x1) / 2.0
        val dy2 = (y0 - y1) / 2.0
        val x1p = cosPhi * dx2 + sinPhi * dy2
        val y1p = -sinPhi * dx2 + cosPhi * dy2

        var rxSq = rx * rx
        var rySq = ry * ry
        val x1pSq = x1p * x1p
        val y1pSq = y1p * y1p
        val lambda = x1pSq / rxSq + y1pSq / rySq
        if (lambda > 1.0) {
            val s = kotlin.math.sqrt(lambda)
            rx *= s
            ry *= s
            rxSq = rx * rx
            rySq = ry * ry
        }

        val num = (rxSq * rySq - rxSq * y1pSq - rySq * x1pSq).coerceAtLeast(0.0)
        val den = (rxSq * y1pSq + rySq * x1pSq).coerceAtLeast(1e-12)
        val coef = (if (largeArc == sweep) -1.0 else 1.0) * kotlin.math.sqrt(num / den)
        val cxp = coef * (rx * y1p / ry)
        val cyp = coef * (-ry * x1p / rx)

        val cx = cosPhi * cxp - sinPhi * cyp + (x0 + x1) / 2.0
        val cy = sinPhi * cxp + cosPhi * cyp + (y0 + y1) / 2.0

        fun vecAngle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
            val dot = ux * vx + uy * vy
            val len = kotlin.math.sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy)).coerceAtLeast(1e-12)
            val ang = kotlin.math.acos((dot / len).coerceIn(-1.0, 1.0))
            return if (ux * vy - uy * vx < 0.0) -ang else ang
        }

        val ux = (x1p - cxp) / rx
        val uy = (y1p - cyp) / ry
        val vx = (-x1p - cxp) / rx
        val vy = (-y1p - cyp) / ry
        val theta1 = vecAngle(1.0, 0.0, ux, uy)
        var dTheta = vecAngle(ux, uy, vx, vy)
        if (!sweep && dTheta > 0.0) dTheta -= 2.0 * Math.PI
        if (sweep && dTheta < 0.0) dTheta += 2.0 * Math.PI

        val segments = max(1, kotlin.math.ceil(kotlin.math.abs(dTheta) / (Math.PI / 2.0)).toInt())
        val step = dTheta / segments
        val alpha = (4.0 / 3.0) * kotlin.math.tan(step / 4.0)

        fun ellipsePt(theta: Double): Pair<Double, Double> {
            val ct = kotlin.math.cos(theta)
            val st = kotlin.math.sin(theta)
            return (cx + cosPhi * rx * ct - sinPhi * ry * st) to
                (cy + sinPhi * rx * ct + cosPhi * ry * st)
        }
        fun ellipseTan(theta: Double): Pair<Double, Double> {
            val ct = kotlin.math.cos(theta)
            val st = kotlin.math.sin(theta)
            return (-cosPhi * rx * st - sinPhi * ry * ct) to
                (-sinPhi * rx * st + cosPhi * ry * ct)
        }

        var t0 = theta1
        for (s in 0 until segments) {
            val t1 = t0 + step
            val (p0x, p0y) = ellipsePt(t0)
            val (p1x, p1y) = ellipsePt(t1)
            val (d0x, d0y) = ellipseTan(t0)
            val (d1x, d1y) = ellipseTan(t1)
            val (m1x, m1y) = mapPoint((p0x + alpha * d0x).toFloat(), (p0y + alpha * d0y).toFloat())
            val (m2x, m2y) = mapPoint((p1x - alpha * d1x).toFloat(), (p1y - alpha * d1y).toFloat())
            val (m3x, m3y) = mapPoint(p1x.toFloat(), p1y.toFloat())
            path.cubicTo(m1x, m1y, m2x, m2y, m3x, m3y)
            t0 = t1
        }
    }

    private fun extractOfdPageLines(texts: List<OfdTextItem>): List<String> {
        if (texts.isEmpty()) return emptyList()
        val sorted = texts.sortedWith(compareBy<OfdTextItem> { it.y }.thenBy { it.x })
        val lines = mutableListOf<MutableList<OfdTextItem>>()
        sorted.forEach { item ->
            val currentLine = lines.lastOrNull()
            if (currentLine == null || kotlin.math.abs(currentLine.first().y - item.y) > max(1.8f, item.size * 0.55f)) {
                lines += mutableListOf(item)
            } else {
                currentLine += item
            }
        }
        return lines.map { rawLine ->
            val line = rawLine.sortedBy { it.x }
            buildString {
                var prev: OfdTextItem? = null
                for (item in line) {
                    val token = item.text.trim()
                    if (token.isEmpty()) continue
                    val prevItem = prev
                    if (prevItem != null) {
                        val prevToken = prevItem.text.trim()
                        val estPrevWidth = prevToken.sumOf { ch ->
                            if (ch.code > 0x7F) prevItem.size.toDouble() else prevItem.size * 0.55
                        }.toFloat()
                        val gap = item.x - (prevItem.x + estPrevWidth)
                        val prevLast = prevToken.lastOrNull()
                        val curFirst = token.firstOrNull()
                        val bothCjk = prevLast != null && curFirst != null &&
                            prevLast.code > 0x2E80 && curFirst.code > 0x2E80
                        val spaceThreshold = if (bothCjk) {
                            max(prevItem.size * 0.70f, 2.2f)
                        } else {
                            max(prevItem.size * 0.28f, 0.8f)
                        }
                        if (gap > spaceThreshold) {
                            append(' ')
                        }
                    }
                    append(token)
                    prev = item
                }
            }.trim()
        }.filter { it.isNotBlank() }
    }

    private fun parseOfdBox(raw: String?): OfdBox? {
        if (raw.isNullOrBlank()) return null
        val nums = raw.trim().split(Regex("\\s+")).mapNotNull { it.toFloatOrNull() }
        return if (nums.size >= 4) OfdBox(nums[0], nums[1], nums[2], nums[3]) else null
    }

    private fun parseOfdColor(raw: String): Int {
        val parts = raw.trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
        return if (parts.size >= 3) {
            Color.rgb(parts[0].coerceIn(0, 255), parts[1].coerceIn(0, 255), parts[2].coerceIn(0, 255))
        } else {
            Color.BLACK
        }
    }

    private fun stitchPageBitmaps(bitmaps: List<Bitmap>): Bitmap {
        val targetW = bitmaps.maxOf { it.width }
        val rawTotalH = bitmaps.sumOf { it.height }
        val maxTotalH = 12000
        val downscale = if (rawTotalH > maxTotalH) maxTotalH.toFloat() / rawTotalH.toFloat() else 1f
        val outW = max(1, (targetW * downscale).roundToInt())
        val outH = max(1, (rawTotalH * downscale).roundToInt())
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        var y = 0f
        bitmaps.forEach { bmp ->
            val w = bmp.width * downscale
            val h = bmp.height * downscale
            canvas.drawBitmap(bmp, null, RectF(0f, y, w, y + h), null)
            y += h
        }
        return out
    }

    // ---------------------------------------------------------------- RTF

    private suspend fun convertRtf(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        require(sourceFile.length() <= MAX_SPECIALIZED_TEXT_BYTES) {
            "RTF 文件体积超过 48 MB 安全上限，请拆分后再转换"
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
            else -> throw UnsupportedOperationException("RTF 暂不支持导出为 ${targetFormat.label}")
        }
    }

    internal fun parseRtfToPlainText(bytes: ByteArray): String =
        parseRtfBytesToPlainText(bytes)

    // ---------------------------------------------------------------- ODT / ODS / ODP

    private suspend fun convertOdt(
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
            val entry = zip.getEntry("content.xml") ?: error("ODT 缺少 content.xml")
            val dom = zip.getInputStream(entry).use { parseXml(it) }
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
            findAllDescendantsByLocalName(dom.documentElement, "style").forEach { stEl ->
                val name = stEl.getAttribute("style:name").ifBlank { stEl.getAttribute("name") }.trim()
                if (name.isBlank()) return@forEach
                val tp = findFirstChildByLocalName(stEl, "text-properties")
                val pp = findFirstChildByLocalName(stEl, "paragraph-properties")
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
                findAllDescendantsByLocalName(root, "image").forEach { imgEl ->
                    val href = imgEl.getAttribute("xlink:href").ifBlank { imgEl.getAttribute("href") }.trim()
                    if (href.isNotBlank()) {
                        val imgEntry = zip.getEntry(href.trimStart('/'))
                        if (imgEntry != null) {
                            val bytes = try {
                                zip.getInputStream(imgEntry).use {
                                    BoundedStreamReader.readBoundedBytes(it, MAX_ODF_IMAGE_BYTES, "ODT 图片 $href")
                                }
                            } catch (e: IllegalArgumentException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            if (bytes != null && bytes.isNotEmpty()) {
                                val frame = imgEl.parentNode as? Element
                                val wPt = frame?.getAttribute("svg:width")?.let(::parseOdfLengthPt)?.takeIf { it in 12f..1200f }
                                val hPt = frame?.getAttribute("svg:height")?.let(::parseOdfLengthPt)?.takeIf { it in 12f..1600f }
                                val ext = href.substringAfterLast('.', "png").lowercase()
                                val mime = mimeForImageExt(ext)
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

            val body = findAllDescendantsByLocalName(dom.documentElement, "text").firstOrNull() ?: dom.documentElement
            val children = elementChildren(body)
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
                        findAllDescendantsByLocalName(el, "list-item").forEach { item ->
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
                            mdLines += formatMarkdownTable(rows)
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
            else -> throw UnsupportedOperationException("ODT 暂不支持导出为 ${targetFormat.label}")
        }
    }

    private suspend fun convertOds(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val dom = ZipFile(sourceFile).use { zip ->
            val entry = zip.getEntry("content.xml") ?: error("ODS 缺少 content.xml")
            zip.getInputStream(entry).use { parseXml(it) }
        }
        val sheets = findAllDescendantsByLocalName(dom.documentElement, "table").mapIndexed { idx, tableEl ->
            val name = tableEl.getAttribute("table:name").ifBlank { "Sheet${idx + 1}" }
            OfficeDocumentEngine.XlsxSheet(name = name, rows = parseOdfTableRows(tableEl))
        }.filter { it.rows.isNotEmpty() }
        require(sheets.isNotEmpty()) { "ODS 文件不包含有效工作表" }
        onProgress(0.45f)
        officeDocumentEngine.exportSheets(sheets, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    private suspend fun convertOdp(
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
            val entry = zip.getEntry("content.xml") ?: error("ODP 缺少 content.xml")
            val dom = zip.getInputStream(entry).use { parseXml(it) }
            val pages = findAllDescendantsByLocalName(dom.documentElement, "page")
            require(pages.isNotEmpty()) { "ODP 文件不包含任何幻灯片" }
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
                val paragraphs = findAllDescendantsByLocalName(page, "p")
                    .map { it.textContent.trim() }
                    .filter { it.isNotBlank() }
                paragraphs.forEach { line ->
                    mdBuilder.append("- ").append(line).append('\n')
                    richBlocks += OfficeDocumentEngine.DocxBlock(text = line, isBullet = true)
                }
                findAllDescendantsByLocalName(page, "image").forEach { imgEl ->
                    val href = imgEl.getAttribute("xlink:href").ifBlank { imgEl.getAttribute("href") }.trim()
                    val imgEntry = if (href.isNotBlank()) zip.getEntry(href.trimStart('/')) else null
                    if (imgEntry != null) {
                        val bytes = try {
                            zip.getInputStream(imgEntry).use {
                                BoundedStreamReader.readBoundedBytes(it, MAX_ODF_IMAGE_BYTES, "ODP 图片 $href")
                            }
                        } catch (e: IllegalArgumentException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        if (bytes != null && bytes.isNotEmpty()) {
                            val ext = href.substringAfterLast('.', "png").lowercase()
                            richBlocks += OfficeDocumentEngine.DocxBlock(
                                imageBytes = bytes,
                                imageMime = mimeForImageExt(ext),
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
            else -> throw UnsupportedOperationException("ODP 暂不支持导出为 ${targetFormat.label}")
        }
    }

    private fun parseOdfTableRows(tableEl: Element): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        directChildrenByLocalName(tableEl, "table-row").forEach { rowEl ->
            val rowCells = mutableListOf<String>()
            elementChildren(rowEl).forEach { cellEl ->
                val ln = cellEl.localName ?: cellEl.nodeName.substringAfter(':')
                if (ln != "table-cell" && ln != "covered-table-cell") return@forEach
                val repeat = cellEl.getAttribute("table:number-columns-repeated").toIntOrNull()?.coerceIn(1, 32) ?: 1
                val text = if (ln == "covered-table-cell") {
                    ""
                } else {
                    findAllDescendantsByLocalName(cellEl, "p")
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

    // ---------------------------------------------------------------- EPUB & FB2

    private suspend fun convertFromEpub(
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
                    !entry.isDirectory && entry.name.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS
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
                        val uniqueName = deduplicateFlatEntryName(rawName, usedNames)
                        val remainingBudget = MAX_TOTAL_COPY_BYTES - totalCopied
                        if (remainingBudget <= 0L) {
                            throw IllegalArgumentException(
                                "EPUB 总解压体积超过安全上限（${MAX_TOTAL_COPY_BYTES} 字节），已中止"
                            )
                        }
                        val entryCap = min(MAX_ENTRY_COPY_BYTES, remainingBudget)
                        zos.putNextEntry(ZipEntry(uniqueName))
                        totalCopied += zip.getInputStream(entry).use {
                            BoundedStreamReader.copyBounded(it, zos, entryCap, "EPUB 条目 ${entry.name}")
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
        require(chapters.isNotEmpty()) { "EPUB 文件中未解析到可读章节" }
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
            else -> throw UnsupportedOperationException("EPUB 暂不支持导出为 ${targetFormat.label}")
        }
    }

    private fun parseEpubChapters(sourceFile: File, includeImages: Boolean = true): List<EpubChapter> {
        ZipFile(sourceFile).use { zip ->
            val containerEntry = zip.findEntryIgnoreCase("META-INF/container.xml")
            val opfPath = if (containerEntry != null) {
                val containerDom = zip.getInputStream(containerEntry).use { parseXml(it) }
                findAllDescendantsByLocalName(containerDom.documentElement, "rootfile")
                    .firstOrNull()?.getAttribute("full-path")?.takeIf { it.isNotBlank() }
            } else null

            val resolvedOpfPath = opfPath ?: zip.entries().toList()
                .firstOrNull { !it.isDirectory && it.name.endsWith(".opf", ignoreCase = true) }?.name
                ?: return emptyList()

            val opfEntry = zip.findEntryWithUrlDecode(resolvedOpfPath) ?: return emptyList()
            val opfBaseDir = opfEntry.name.substringBeforeLast('/', "")
            val opfDom = zip.getInputStream(opfEntry).use { parseXml(it) }

            val manifestMap = mutableMapOf<String, Pair<String, String>>()
            findAllDescendantsByLocalName(opfDom.documentElement, "item").forEach { item ->
                val id = item.getAttribute("id")
                val href = item.getAttribute("href")
                val mediaType = item.getAttribute("media-type")
                if (id.isNotBlank() && href.isNotBlank()) {
                    manifestMap[id] = resolveZipPath(opfBaseDir, decodeUriPath(href)) to mediaType
                }
            }

            val spinePaths = findAllDescendantsByLocalName(opfDom.documentElement, "itemref").mapNotNull { ref ->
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
                    val remainingBudget = MAX_EPUB_TOTAL_IMAGE_BYTES - totalImageBytes
                    if (remainingBudget <= 0L) break
                    if (!ze.isDirectory) {
                        val ext = ze.name.substringAfterLast('.', "").lowercase()
                        if (ext in IMAGE_EXTENSIONS) {
                            val entryCap = min(MAX_EPUB_IMAGE_BYTES, remainingBudget)
                            val bytes = try {
                                zip.getInputStream(ze).use {
                                    BoundedStreamReader.readBoundedBytes(it, entryCap, "EPUB 图片 ${ze.name}")
                                }
                            } catch (e: IllegalArgumentException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            if (bytes != null && bytes.isNotEmpty() && totalImageBytes + bytes.size <= MAX_EPUB_TOTAL_IMAGE_BYTES) {
                                val pair = bytes to mimeForImageExt(ext)
                                epubImageMap[ze.name] = pair
                                val decodedKey = decodeUriPath(ze.name)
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
                val remainingChapterBudget = MAX_EPUB_TOTAL_CHAPTER_BYTES - totalChapterBytes
                if (remainingChapterBudget <= 0L) {
                    throw IllegalArgumentException("EPUB 章节总解压体积超过安全上限（64 MB），已中止")
                }
                val rawBytes = zip.getInputStream(entry).use {
                    BoundedStreamReader.readBoundedBytes(
                        it,
                        min(MAX_EPUB_CHAPTER_BYTES, remainingChapterBudget),
                        "EPUB 章节 ${entry.name}"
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
                    .find(inlinedHtml)?.groupValues?.get(1)?.let(::unescapeHtmlEntities)?.trim().orEmpty()
                val richBlocks = if (includeImages) {
                    documentConverter.parseHtmlToRichBlocks(inlinedHtml, inlineImages = epubImageMap)
                } else {
                    emptyList()
                }
                val md = htmlToSimpleMarkdown(inlinedHtml)
                val plain = htmlToPlainText(inlinedHtml)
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
                    m.value
                } else {
                    val cleanRel = rawSrc.substringBefore('#').substringBefore('?')
                    val decodedRel = decodeUriPath(cleanRel)
                    val fullPath = resolveZipPath(chapterDir, cleanRel)
                    val decodedFullPath = resolveZipPath(chapterDir, decodedRel)
                    val found = epubImageMap[fullPath]
                        ?: epubImageMap[decodedFullPath]
                        ?: epubImageMap.entries.firstOrNull { (k, _) ->
                            k.equals(fullPath, ignoreCase = true) ||
                                k.equals(decodedFullPath, ignoreCase = true) ||
                                k.substringAfterLast('/').equals(decodedRel.substringAfterLast('/'), ignoreCase = true)
                        }?.value
                    if (found != null) {
                        val b64 = java.util.Base64.getEncoder().encodeToString(found.first)
                        "${m.groupValues[1]}data:${found.second};base64,$b64${m.groupValues[3]}"
                    } else {
                        m.value
                    }
                }
            }
    }

    private fun mimeForImageExt(ext: String): String = when (ext.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        else -> "image/png"
    }

    private suspend fun convertFb2(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val raw = documentConverter.readTextWithCharsetFallback(sourceFile)
        val dom = parseXmlString(raw)
        val bookTitle = findFirstDescendantText(dom.documentElement, "book-title")?.trim().orEmpty()
            .ifBlank { baseTitle }
        val author = listOfNotNull(
            findFirstDescendantText(dom.documentElement, "first-name")?.trim(),
            findFirstDescendantText(dom.documentElement, "last-name")?.trim()
        ).joinToString(" ").ifBlank { "OmniFormat" }

        val chapters = mutableListOf<EpubChapter>()
        val bodies = findAllDescendantsByLocalName(dom.documentElement, "body")
        val sections = bodies.flatMap { directChildrenByLocalName(it, "section") }
        val targets = sections.ifEmpty { bodies }

        targets.forEachIndexed { idx, sec ->
            val secTitleEl = findFirstChildByLocalName(sec, "title")
            val secTitle = secTitleEl?.textContent?.trim()?.replace(Regex("\\s+"), " ")
                ?: "第 ${idx + 1} 章"
            val lines = mutableListOf<String>()
            val htmlBody = StringBuilder()
            elementChildren(sec).forEach { el ->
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
                        findAllDescendantsByLocalName(el, "p").plus(findAllDescendantsByLocalName(el, "v")).forEach { p ->
                            val t = p.textContent.trim()
                            if (t.isNotBlank()) {
                                lines += "> $t"
                                htmlBody.append("<blockquote>").append(documentConverter.escapeHtmlPublic(t)).append("</blockquote>\n")
                            }
                        }
                    }
                    "section" -> {
                        findAllDescendantsByLocalName(el, "p").forEach { p ->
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
            else -> throw UnsupportedOperationException("FB2 暂不支持导出为 ${targetFormat.label}")
        }
    }

    private fun convertToEpub(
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
        var currentTitle = fallbackTitle.ifBlank { "正文" }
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
                    val b64 = java.util.Base64.getEncoder().encodeToString(block.imageBytes)
                    currentHtml += """<div style="text-align:center;margin:1em 0;"><img src="data:${block.imageMime};base64,$b64" alt="${escapeXml(block.imageName)}" style="max-width:100%;height:auto;"/></div>"""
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
            listOf(EpubChapter(fallbackTitle.ifBlank { "正文" }, "", "", "<p></p>"))
        }
    }

    private fun splitMarkdownToChapters(md: String, fallbackTitle: String): List<EpubChapter> {
        val cleanMd = DocumentConverter.sanitizeXmlText(md)
        val chapters = mutableListOf<EpubChapter>()
        var currentTitle = fallbackTitle.ifBlank { "正文" }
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
        val plain = htmlToPlainText(html)
        return splitPlainTextToChapters(plain, fallbackTitle)
    }

    internal fun splitPlainTextToChapters(text: String, fallbackTitle: String): List<EpubChapter> {
        val lines = DocumentConverter.sanitizeXmlText(text)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()

        val chapters = mutableListOf<EpubChapter>()
        var currentTitle = fallbackTitle.ifBlank { "正文" }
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
                        currentTitle = "正文"
                    }
                    autoSubCount++
                    flushChapter(if (hasDetectedChapterHeading) autoSubCount else null)
                    if (!hasDetectedChapterHeading) {
                        currentTitle = "第 ${chapters.size + 1} 节"
                    }
                }
            }
        }
        flushChapter(if (hasDetectedChapterHeading && autoSubCount > 0) autoSubCount + 1 else null)

        if (chapters.isEmpty()) {
            return listOf(EpubChapter(fallbackTitle.ifBlank { "正文" }, "", "", "<p></p>"))
        }
        // If no chapter headings matched and file fell into default title sequence, keep clean single-chapter fallback title
        if (!hasDetectedChapterHeading && chapters.size == 1) {
            val only = chapters.first()
            return listOf(only.copy(title = fallbackTitle.ifBlank { "正文" }))
        }
        return chapters
    }

    private fun isNovelChapterHeading(line: String): Boolean {
        if (line.length > 48) return false
        val last = line.lastOrNull() ?: return false
        if (last == '，' || last == '。' || last == '”' || last == '’' || last == ',') return false
        return CHAPTER_HEADING_REGEX.matches(line) || SPECIAL_CHAPTER_REGEX.matches(line)
    }

    internal fun writeEpubFile(
        bookTitle: String,
        author: String,
        chapters: List<EpubChapter>,
        outputFile: File
    ) {
        val uid = "urn:uuid:${UUID.randomUUID()}"
        val safeTitle = escapeXml(bookTitle.ifBlank { "OmniFormat Book" })
        val safeAuthor = escapeXml(author.ifBlank { "OmniFormat" })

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

            putZipText(
                zos,
                "META-INF/container.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>"""
            )

            putZipText(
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
            val dataUriRegex = Regex("""src\s*=\s*"data:(image/[a-zA-Z0-9.+-]+);base64,([^"]+)"""")

            chapters.forEachIndexed { idx, ch ->
                val fileName = "OEBPS/chapter_${String.format(Locale.US, "%03d", idx + 1)}.xhtml"
                val rewrittenBody = dataUriRegex.replace(DocumentConverter.sanitizeXmlText(ch.bodyHtml)) { m ->
                    val mime = m.groupValues[1].lowercase()
                    val b64 = m.groupValues[2].trim()
                    val decoded = runCatching { java.util.Base64.getMimeDecoder().decode(b64) }.getOrNull()
                    if (decoded != null && decoded.isNotEmpty()) {
                        val imgNum = imageAssets.size + 1
                        val ext = mimeTypeToExt(mime).let { if (it == "bin") "png" else it }
                        val href = "images/img_${String.format(Locale.US, "%03d", imgNum)}.$ext"
                        imageAssets += EpubImageAsset("img$imgNum", href, mime, decoded)
                        """src="$href""""
                    } else {
                        m.value
                    }
                }
                val xhtml = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="zh-CN">
<head>
  <meta charset="UTF-8"/>
  <title>${escapeXml(ch.title)}</title>
  <link rel="stylesheet" type="text/css" href="style.css"/>
</head>
<body>
  <h1>${escapeXml(ch.title)}</h1>
  $rewrittenBody
</body>
</html>"""
                putZipText(zos, fileName, xhtml)
            }

            imageAssets.forEach { asset ->
                zos.putNextEntry(ZipEntry("OEBPS/${asset.href}"))
                zos.write(asset.bytes)
                zos.closeEntry()
            }

            val navItems = chapters.mapIndexed { idx, ch ->
                val href = "chapter_${String.format(Locale.US, "%03d", idx + 1)}.xhtml"
                """<navPoint id="navPoint-${idx + 1}" playOrder="${idx + 1}"><navLabel><text>${escapeXml(ch.title)}</text></navLabel><content src="$href"/></navPoint>"""
            }.joinToString("\n    ")

            putZipText(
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

            putZipText(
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

    // ---------------------------------------------------------------- CBZ

    private suspend fun convertFromCbz(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) {
        ZipFile(sourceFile).use { zip ->
            val imageEntries = zip.entries().toList()
                .filter { !it.isDirectory && it.name.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS }
                .sortedWith(naturalFileNameComparator())
            require(imageEntries.isNotEmpty()) { "CBZ 压缩包内未找到任何图片页面" }

            when (targetFormat) {
                FileFormat.ZIP -> {
                    ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                        zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                        val usedNames = HashSet<String>()
                        var totalCopied = 0L
                        imageEntries.forEachIndexed { idx, entry ->
                            currentCoroutineContext().ensureActive()
                            val rawName = entry.name.substringAfterLast('/').ifBlank { "page_${idx + 1}.jpg" }
                            val uniqueName = deduplicateFlatEntryName(rawName, usedNames)
                            val remainingBudget = MAX_TOTAL_COPY_BYTES - totalCopied
                            if (remainingBudget <= 0L) {
                                throw IllegalArgumentException(
                                    "CBZ 总解压体积超过安全上限（${MAX_TOTAL_COPY_BYTES} 字节），已中止"
                                )
                            }
                            val entryCap = min(MAX_ENTRY_COPY_BYTES, remainingBudget)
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
                                BoundedStreamReader.readBoundedBytes(it, MAX_CBZ_IMAGE_BYTES, "CBZ 图片 ${entry.name}")
                            }
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
                            val sample = computeInSampleSize(opts.outWidth, opts.outHeight, maxDim, maxDim)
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
                else -> throw UnsupportedOperationException("CBZ 暂不支持导出为 ${targetFormat.label}")
            }
        }
    }

    private fun deduplicateFlatEntryName(rawName: String, usedLower: MutableSet<String>): String {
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
                require(count > 0) { "PDF 文件没有可渲染页面" }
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

    // ---------------------------------------------------------------- EML & MHTML

    private data class MimePart(
        val headers: Map<String, String>,
        val rawBody: ByteArray
    ) {
        val contentType: String get() = headers["content-type"]?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val charsetName: String? get() = extractHeaderParam(headers["content-type"], "charset")
        val boundary: String? get() = extractHeaderParam(headers["content-type"], "boundary")
        val encoding: String get() = headers["content-transfer-encoding"]?.trim()?.lowercase().orEmpty()
        val contentId: String get() = headers["content-id"]?.trim()?.trim('<', '>')?.lowercase().orEmpty()
        val contentLocation: String get() = headers["content-location"]?.trim().orEmpty()
        val fileName: String? get() = extractHeaderParam(headers["content-disposition"], "filename")
            ?: extractHeaderParam(headers["content-type"], "name")
        val isAttachment: Boolean get() = headers["content-disposition"]?.lowercase()?.startsWith("attachment") == true ||
            (!fileName.isNullOrBlank() && !contentType.startsWith("text/"))
    }

    private suspend fun convertMimeContainer(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        require(sourceFile.length() <= MAX_SPECIALIZED_TEXT_BYTES) {
            "${sourceFormat.label} 文件体积超过 48 MB 安全上限，暂不支持整包内存解析"
        }
        val rawBytes = sourceFile.readBytes()
        val rootPart = parseMimePart(rawBytes)
        val leafParts = flattenMimeParts(rootPart)
        onProgress(0.45f)

        val subject = decodeRfc2047(rootPart.headers["subject"].orEmpty()).ifBlank { baseTitle }
        val from = decodeRfc2047(rootPart.headers["from"].orEmpty())
        val to = decodeRfc2047(rootPart.headers["to"].orEmpty())
        val date = rootPart.headers["date"].orEmpty()

        val htmlPart = leafParts.firstOrNull { it.contentType == "text/html" }
        val textPart = leafParts.firstOrNull { it.contentType == "text/plain" }

        if (targetFormat == FileFormat.ZIP) {
            val attachments = leafParts.filter { it.isAttachment || (it !== htmlPart && it !== textPart) }
            val packList = attachments.ifEmpty { leafParts }
            ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                val usedNames = mutableSetOf<String>()
                packList.forEachIndexed { idx, part ->
                    val ext = mimeTypeToExt(part.contentType)
                    val base = part.fileName?.let(::decodeRfc2047)?.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                        ?: "part_${idx + 1}.$ext"
                    var finalName = base
                    var suffix = 2
                    while (!usedNames.add(finalName)) {
                        finalName = "${suffix}_$base"
                        suffix++
                    }
                    zos.putNextEntry(ZipEntry(finalName))
                    zos.write(decodeMimeBodyBytes(part))
                    zos.closeEntry()
                    onProgress(0.50f + 0.45f * ((idx + 1).toFloat() / packList.size))
                }
                zos.flush()
            }
            return
        }

        val htmlContent = htmlPart?.let { decodeMimeBodyText(it) }
        val plainContent = textPart?.let { decodeMimeBodyText(it) }
            ?: htmlContent?.let(::htmlToPlainText)
            ?: ""

        when (targetFormat) {
            FileFormat.TXT -> {
                val headerBlock = if (sourceFormat == FileFormat.EML) {
                    listOfNotNull(
                        subject.takeIf { it.isNotBlank() }?.let { "主题: $it" },
                        from.takeIf { it.isNotBlank() }?.let { "发件人: $it" },
                        to.takeIf { it.isNotBlank() }?.let { "收件人: $it" },
                        date.takeIf { it.isNotBlank() }?.let { "日期: $it" }
                    ).joinToString("\n").let { if (it.isNotBlank()) "$it\n\n" else "" }
                } else ""
                outputFile.writeText(headerBlock + plainContent, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.HTML -> {
                val resolvedHtml = resolveInlineCidReferences(htmlContent, leafParts)
                    ?: documentConverter.wrapStyledHtmlPublic(
                        subject,
                        "<pre style=\"white-space:pre-wrap;\">${documentConverter.escapeHtmlPublic(plainContent)}</pre>"
                    )
                outputFile.writeText(resolvedHtml, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.PDF, FileFormat.DOCX -> {
                val headerBlocks = buildList {
                    if (sourceFormat == FileFormat.EML) {
                        if (subject.isNotBlank()) add(OfficeDocumentEngine.DocxBlock(text = subject, headingLevel = 1))
                        if (from.isNotBlank()) add(OfficeDocumentEngine.DocxBlock(text = "发件人: $from", isBullet = true))
                        if (to.isNotBlank()) add(OfficeDocumentEngine.DocxBlock(text = "收件人: $to", isBullet = true))
                        if (date.isNotBlank()) add(OfficeDocumentEngine.DocxBlock(text = "日期: $date", isBullet = true))
                        if (isNotEmpty()) add(OfficeDocumentEngine.DocxBlock(isRule = true))
                    }
                }
                val resolvedHtml = resolveInlineCidReferences(htmlContent, leafParts)
                val bodyBlocks = if (resolvedHtml != null) {
                    documentConverter.parseHtmlToRichBlocks(resolvedHtml)
                } else {
                    documentConverter.extractPlainParagraphsForBlocks(plainContent).map {
                        OfficeDocumentEngine.DocxBlock(text = it)
                    }
                }
                val allBlocks = headerBlocks + bodyBlocks
                if (targetFormat == FileFormat.PDF) {
                    documentConverter.renderRichBlocksToPdf(
                        blocks = allBlocks,
                        quality = quality,
                        outputFile = outputFile,
                        landscape = false,
                        onProgress = onProgress
                    )
                } else {
                    officeDocumentEngine.writeDocxBlocks(allBlocks, outputFile)
                    onProgress(0.95f)
                }
            }
            else -> throw UnsupportedOperationException("${sourceFormat.label} 暂不支持导出为 ${targetFormat.label}")
        }
    }

    private fun resolveInlineCidReferences(html: String?, parts: List<MimePart>): String? {
        if (html == null) return null
        var result: String = html
        parts.forEach { part ->
            val cid = part.contentId
            val loc = part.contentLocation
            if (part.contentType.startsWith("image/") && (cid.isNotBlank() || loc.isNotBlank())) {
                val dataUri = "data:${part.contentType};base64," +
                    java.util.Base64.getEncoder().encodeToString(decodeMimeBodyBytes(part))
                if (cid.isNotBlank()) {
                    val escapedCid = Regex.escape("cid:$cid")
                    result = Regex("""(\b(?:src|href)\s*=\s*["'])$escapedCid(["'])""", RegexOption.IGNORE_CASE)
                        .replace(result) { m -> "${m.groupValues[1]}$dataUri${m.groupValues[2]}" }
                    result = Regex("""(url\(\s*["']?)$escapedCid(["']?\s*\))""", RegexOption.IGNORE_CASE)
                        .replace(result) { m -> "${m.groupValues[1]}$dataUri${m.groupValues[2]}" }
                }
                if (loc.isNotBlank()) {
                    val escapedLoc = Regex.escape(loc)
                    result = Regex("""(\b(?:src|href)\s*=\s*["'])$escapedLoc(["'])""", RegexOption.IGNORE_CASE)
                        .replace(result) { m -> "${m.groupValues[1]}$dataUri${m.groupValues[2]}" }
                    result = Regex("""(url\(\s*["']?)$escapedLoc(["']?\s*\))""", RegexOption.IGNORE_CASE)
                        .replace(result) { m -> "${m.groupValues[1]}$dataUri${m.groupValues[2]}" }
                }
            }
        }
        return result
    }

    private fun parseMimePart(bytes: ByteArray): MimePart {
        val (headerBytes, bodyBytes) = splitHeaderAndBody(bytes)
        val rawHeader = String(headerBytes, Charsets.ISO_8859_1)
        val unfolded = rawHeader.replace(Regex("\r?\n[ \t]+"), " ")
        val headers = linkedMapOf<String, String>()
        unfolded.lines().forEach { line ->
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[key] = value
            }
        }
        return MimePart(headers, bodyBytes)
    }

    private fun flattenMimeParts(part: MimePart): List<MimePart> {
        val boundary = part.boundary
        if (part.contentType.startsWith("multipart/") && !boundary.isNullOrBlank()) {
            val rawText = String(part.rawBody, Charsets.ISO_8859_1)
            val boundaryRegex = Regex("""(?:^|\r?\n)--${Regex.escape(boundary)}(--)?[ \t]*(?:\r?\n|\z)""")
            val matches = boundaryRegex.findAll(rawText).toList()
            if (matches.size >= 2) {
                val children = mutableListOf<MimePart>()
                for (idx in 0 until matches.lastIndex) {
                    val startMatch = matches[idx]
                    if (startMatch.groupValues[1] == "--") break
                    val endMatch = matches[idx + 1]
                    val segment = rawText.substring(startMatch.range.last + 1, endMatch.range.first)
                    if (segment.isNotEmpty()) {
                        children += flattenMimeParts(parseMimePart(segment.toByteArray(Charsets.ISO_8859_1)))
                    }
                    if (endMatch.groupValues[1] == "--") break
                }
                if (children.isNotEmpty()) return children
            }
        }
        return listOf(part)
    }

    private fun splitHeaderAndBody(bytes: ByteArray): Pair<ByteArray, ByteArray> {
        for (i in 0 until bytes.size - 3) {
            if (bytes[i] == '\r'.code.toByte() && bytes[i + 1] == '\n'.code.toByte() &&
                bytes[i + 2] == '\r'.code.toByte() && bytes[i + 3] == '\n'.code.toByte()
            ) {
                return bytes.copyOfRange(0, i) to bytes.copyOfRange(i + 4, bytes.size)
            }
        }
        for (i in 0 until bytes.size - 1) {
            if (bytes[i] == '\n'.code.toByte() && bytes[i + 1] == '\n'.code.toByte()) {
                return bytes.copyOfRange(0, i) to bytes.copyOfRange(i + 2, bytes.size)
            }
        }
        return ByteArray(0) to bytes
    }

    private fun decodeMimeBodyBytes(part: MimePart): ByteArray = when (part.encoding) {
        "base64" -> runCatching {
            val cleaned = String(part.rawBody, Charsets.US_ASCII).replace(Regex("\\s+"), "")
            java.util.Base64.getMimeDecoder().decode(cleaned)
        }.getOrDefault(part.rawBody)
        "quoted-printable" -> decodeQuotedPrintable(part.rawBody)
        else -> part.rawBody
    }

    private fun decodeMimeBodyText(part: MimePart): String {
        val bytes = decodeMimeBodyBytes(part)
        val charset = part.charsetName?.let { runCatching { Charset.forName(it) }.getOrNull() }
        return if (charset != null) String(bytes, charset) else DocumentConverter.decodeBytesWithCharsetFallback(bytes)
    }

    private fun decodeQuotedPrintable(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            if (b == '='.code) {
                if (i + 1 < bytes.size && bytes[i + 1] == '\r'.code.toByte() && i + 2 < bytes.size && bytes[i + 2] == '\n'.code.toByte()) {
                    i += 3
                } else if (i + 1 < bytes.size && bytes[i + 1] == '\n'.code.toByte()) {
                    i += 2
                } else if (i + 2 < bytes.size) {
                    val hex = String(byteArrayOf(bytes[i + 1], bytes[i + 2]), Charsets.US_ASCII)
                    val parsed = hex.toIntOrNull(16)
                    if (parsed != null) {
                        out.write(parsed)
                        i += 3
                    } else {
                        out.write(b)
                        i++
                    }
                } else {
                    out.write(b)
                    i++
                }
            } else {
                out.write(b)
                i++
            }
        }
        return out.toByteArray()
    }

    internal fun decodeRfc2047(raw: String): String {
        // RFC 2047 Section 6.2: linear whitespace between adjacent encoded-words must be ignored.
        val collapsed = raw.replace(Regex("""\?=[ \t\r\n]+=\?"""), "?==?")
        val pattern = Regex("=\\?([^?]+)\\?([BQ])\\?([^?]*)\\?=", RegexOption.IGNORE_CASE)
        return pattern.replace(collapsed) { match ->
            val charset = runCatching { Charset.forName(match.groupValues[1]) }.getOrDefault(Charsets.UTF_8)
            val mode = match.groupValues[2].uppercase()
            val payload = match.groupValues[3]
            runCatching {
                val decoded = if (mode == "B") {
                    java.util.Base64.getMimeDecoder().decode(payload)
                } else {
                    decodeQuotedPrintable(payload.replace('_', ' ').toByteArray(Charsets.US_ASCII))
                }
                String(decoded, charset)
            }.getOrDefault(match.value)
        }
    }

    private fun mimeTypeToExt(mime: String): String = when {
        mime.contains("html") -> "html"
        mime.contains("plain") -> "txt"
        mime.contains("png") -> "png"
        mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
        mime.contains("gif") -> "gif"
        mime.contains("pdf") -> "pdf"
        else -> "bin"
    }

    // ---------------------------------------------------------------- Shared XML / HTML / ZIP Helpers

    private fun htmlToSimpleMarkdown(html: String): String {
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

    private fun htmlToPlainText(html: String): String = htmlToSimpleMarkdown(html)
        .replace(Regex("^#{1,6}\\s+", RegexOption.MULTILINE), "")
        .trim()

    private fun unescapeHtmlEntities(input: String): String =
        DocumentConverter.unescapeHtmlEntitiesFull(input)

    private fun formatMarkdownTable(rows: List<List<String>>): String {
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

    private fun newSafeXmlBuilder(): javax.xml.parsers.DocumentBuilder =
        SafeXmlGuards.newSafeDocumentBuilder(namespaceAware = true, disallowDoctype = false)

    private fun parseXml(input: InputStream): Document {
        val bytes = BoundedStreamReader.readBoundedBytes(input, MAX_SPECIALIZED_XML_BYTES, "文档 XML")
        SafeXmlGuards.rejectEntityDeclarations(bytes)
        return newSafeXmlBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun parseXmlString(raw: String): Document {
        val cleaned = raw.removePrefix("\uFEFF")
            .replaceFirst(
                Regex("""^(<\?xml\b[^>]*?\bencoding\s*=\s*)(["'])[^"']+\2""", RegexOption.IGNORE_CASE),
                "$1$2UTF-8$2"
            )
        SafeXmlGuards.rejectEntityDeclarations(cleaned)
        return newSafeXmlBuilder().parse(org.xml.sax.InputSource(java.io.StringReader(cleaned)))
    }

    private fun decodeUriPath(path: String): String =
        runCatching { java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)

    private fun ZipFile.findEntryIgnoreCase(path: String): ZipEntry? {
        val normalized = path.replace('\\', '/').trimStart('/')
        return getEntry(normalized) ?: entries().toList().firstOrNull { ze ->
            !ze.isDirectory && ze.name.replace('\\', '/').trimStart('/').equals(normalized, ignoreCase = true)
        }
    }

    private fun ZipFile.findEntryWithUrlDecode(path: String): ZipEntry? {
        return findEntryIgnoreCase(path) ?: findEntryIgnoreCase(decodeUriPath(path))
    }

    private fun elementChildren(parent: Element): List<Element> {
        val result = mutableListOf<Element>()
        val list = parent.childNodes
        for (i in 0 until list.length) {
            val n = list.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) result += n as Element
        }
        return result
    }

    private fun directChildrenByLocalName(parent: Element, localName: String): List<Element> =
        elementChildren(parent).filter { (it.localName ?: it.nodeName.substringAfter(':')) == localName }

    private fun findFirstChildByLocalName(parent: Element, localName: String): Element? =
        directChildrenByLocalName(parent, localName).firstOrNull()

    private fun findAllDescendantsByLocalName(root: Element, localName: String): List<Element> {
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

    private fun findFirstDescendantText(root: Element, localName: String): String? =
        findAllDescendantsByLocalName(root, localName).firstOrNull()?.textContent

    private fun resolveZipPath(baseDir: String, relative: String): String {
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

    private fun putZipText(zos: ZipOutputStream, entryName: String, content: String) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun escapeXml(raw: String): String = DocumentConverter.escapeXmlSafe(raw)

    private fun computeInSampleSize(width: Int, height: Int, reqW: Int, reqH: Int): Int {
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

    private fun naturalFileNameComparator(): Comparator<ZipEntry> = Comparator { a, b ->
        val numA = Regex("\\d+").findAll(a.name).lastOrNull()?.value?.toIntOrNull()
        val numB = Regex("\\d+").findAll(b.name).lastOrNull()?.value?.toIntOrNull()
        when {
            numA != null && numB != null && numA != numB -> numA.compareTo(numB)
            else -> a.name.compareTo(b.name, ignoreCase = true)
        }
    }

    companion object {
        private const val MAX_OFD_STITCH_HEIGHT = 12_000L
        private const val MAX_OFD_STITCH_PIXELS = 40_000_000L
        private const val MAX_SPECIALIZED_XML_BYTES = 32L * 1024L * 1024L
        private const val MAX_ODF_IMAGE_BYTES = 16L * 1024L * 1024L
        private const val MAX_EPUB_IMAGE_BYTES = 16L * 1024L * 1024L
        private const val MAX_EPUB_CHAPTER_BYTES = 16L * 1024L * 1024L
        private const val MAX_EPUB_TOTAL_CHAPTER_BYTES = 64L * 1024L * 1024L
        private const val MAX_CBZ_IMAGE_BYTES = 24L * 1024L * 1024L
        private const val MAX_ENTRY_COPY_BYTES = 64L * 1024L * 1024L
        private const val MAX_TOTAL_COPY_BYTES = 256L * 1024L * 1024L
        private const val MAX_EPUB_TOTAL_IMAGE_BYTES = 48L * 1024L * 1024L
        private const val MAX_SPECIALIZED_TEXT_BYTES = 48L * 1024L * 1024L
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
        private val CHAPTER_HEADING_REGEX = Regex(
            "^(?:正文\\s*)?(?:第\\s*[零〇一二两三四五六七八九十百千万0-9]+\\s*[章节回卷集部篇话幕]|Chapter\\s+(?:[IVXLCDM]+|\\d+)|Section\\s+\\d+|Part\\s+(?:[IVXLCDM]+|\\d+))(?:[\\s:：·\\-—.].*)?$",
            RegexOption.IGNORE_CASE
        )
        private val SPECIAL_CHAPTER_REGEX = Regex(
            "^(?:序章|序言|前言|引子|楔子|内容简介|作品相关|后记|尾声|终章|番外(?:\\s*[一二三四五六七八九十0-9]+)?)(?:[\\s:：·\\-—.].*)?$"
        )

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

        private fun extractHeaderParam(headerValue: String?, paramName: String): String? {
            if (headerValue.isNullOrBlank()) return null
            val regex = Regex("(?:^|;)\\s*$paramName\\s*=\\s*(?:\"([^\"]*)\"|([^;\\s]+))", RegexOption.IGNORE_CASE)
            return regex.find(headerValue)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
        }
    }
}
