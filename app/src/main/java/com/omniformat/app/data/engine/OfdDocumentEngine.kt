package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.w3c.dom.Element
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * OFD (Chinese e-invoice / official document) parser, renderer, and exporter.
 */
internal class OfdDocumentEngine(
    private val documentConverter: DocumentConverter
) {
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

    suspend fun convertOfd(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) {
        if (targetFormat == FileFormat.ZIP) {
            ZipFile(sourceFile).use { zip ->
                val entries = zip.entries().toList().filter { !it.isDirectory }
                if (entries.isEmpty()) throw ConversionException(ConversionError.EmptyDocument)
                ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                    val usedNames = HashSet<String>()
                    var totalCopied = 0L
                    entries.forEachIndexed { idx, entry ->
                        val remainingBudget = SpecializedDocSupport.MAX_TOTAL_COPY_BYTES - totalCopied
                        if (remainingBudget <= 0L) {
                            throw ConversionException(ConversionError.FileSizeLimitExceeded("256 MB"))
                        }
                        val entryCap = min(SpecializedDocSupport.MAX_ENTRY_COPY_BYTES, remainingBudget)
                        val cleanEntryName = ArchiveConverter.deduplicateEntryPath(
                            ArchiveConverter.sanitizeEntryPath(entry.name),
                            usedNames
                        )
                        zos.putNextEntry(ZipEntry(cleanEntryName))
                        totalCopied += zip.getInputStream(entry).use {
                            BoundedStreamReader.copyBounded(it, zos, entryCap, "OFD 条目 $cleanEntryName")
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
        if (pages.isEmpty()) throw ConversionException(ConversionError.EmptyDocument)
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
                if (rawTotalH > SpecializedDocSupport.MAX_OFD_STITCH_HEIGHT) {
                    downscale = min(downscale, SpecializedDocSupport.MAX_OFD_STITCH_HEIGHT.toDouble() / rawTotalH.toDouble())
                }
                val scaledPixels = (rawMaxW * downscale) * (rawTotalH * downscale)
                if (scaledPixels > SpecializedDocSupport.MAX_OFD_STITCH_PIXELS) {
                    downscale *= kotlin.math.sqrt(SpecializedDocSupport.MAX_OFD_STITCH_PIXELS.toDouble() / scaledPixels)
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
            else -> throw ConversionException(ConversionError.UnsupportedConversion("OFD", targetFormat.label))
        }
    }

    private fun parseOfdPages(file: File): List<OfdPageData> {
        ZipFile(file).use { zip ->
            val ofdEntry = zip.findEntryIgnoreCase("OFD.xml") ?: return emptyList()
            val ofdDom = zip.getInputStream(ofdEntry).use { SpecializedDocSupport.parseXml(it) }
            val docRootRaw = SpecializedDocSupport.findFirstDescendantText(ofdDom.documentElement, "DocRoot")
                ?.trimStart('/') ?: "Doc_0/Document.xml"
            val docBaseDir = docRootRaw.substringBeforeLast('/', "")
            val docEntry = zip.findEntryIgnoreCase(docRootRaw) ?: return emptyList()
            val docDom = zip.getInputStream(docEntry).use { SpecializedDocSupport.parseXml(it) }

            val defaultBox = parseOfdBox(SpecializedDocSupport.findFirstDescendantText(docDom.documentElement, "PhysicalBox"))
                ?: OfdBox(0f, 0f, 210f, 297f)

            val resMap = mutableMapOf<String, String>()
            val resLocs = SpecializedDocSupport.findAllDescendantsByLocalName(docDom.documentElement, "DocumentRes") +
                SpecializedDocSupport.findAllDescendantsByLocalName(docDom.documentElement, "PublicRes")
            resLocs.forEach { el ->
                val resLoc = el.textContent.trim()
                if (resLoc.isNotBlank()) {
                    val fullResPath = SpecializedDocSupport.resolveZipPath(docBaseDir, resLoc)
                    val resEntry = zip.findEntryIgnoreCase(fullResPath)
                    if (resEntry != null) {
                        val resDom = zip.getInputStream(resEntry).use { SpecializedDocSupport.parseXml(it) }
                        val resBase = resDom.documentElement.getAttribute("BaseLoc").ifBlank { "Res" }
                        val resDir = fullResPath.substringBeforeLast('/', "")
                        SpecializedDocSupport.findAllDescendantsByLocalName(resDom.documentElement, "MultiMedia").forEach { mm ->
                            val id = mm.getAttribute("ID")
                            val mediaFile = SpecializedDocSupport.findFirstDescendantText(mm, "MediaFile")?.trim()
                            if (id.isNotBlank() && !mediaFile.isNullOrBlank()) {
                                val mediaPath = SpecializedDocSupport.resolveZipPath(SpecializedDocSupport.resolveZipPath(resDir, resBase), mediaFile)
                                resMap[id] = mediaPath
                            }
                        }
                    }
                }
            }

            val templateMap = mutableMapOf<String, String>()
            SpecializedDocSupport.findAllDescendantsByLocalName(docDom.documentElement, "TemplatePage").forEach { tp ->
                val id = tp.getAttribute("ID")
                val loc = tp.getAttribute("BaseLoc")
                if (id.isNotBlank() && loc.isNotBlank()) {
                    templateMap[id] = SpecializedDocSupport.resolveZipPath(docBaseDir, loc)
                }
            }

            fun collectOfdDomObjects(
                domRoot: Element,
                pageBox: OfdBox,
                texts: MutableList<OfdTextItem>,
                images: MutableList<OfdImageItem>,
                paths: MutableList<OfdPathItem>
            ) {
                SpecializedDocSupport.findAllDescendantsByLocalName(domRoot, "TextObject").forEach { to ->
                    val box = parseOfdBox(to.getAttribute("Boundary")) ?: OfdBox(0f, 0f, pageBox.w, pageBox.h)
                    val size = to.getAttribute("Size").toFloatOrNull() ?: 3.5f
                    val fillColor = SpecializedDocSupport.findFirstChildByLocalName(to, "FillColor")
                        ?.getAttribute("Value")
                        ?.let(::parseOfdColor)
                        ?: Color.BLACK
                    SpecializedDocSupport.findAllDescendantsByLocalName(to, "TextCode").forEach { tc ->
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

                SpecializedDocSupport.findAllDescendantsByLocalName(domRoot, "ImageObject").forEach { io ->
                    val box = parseOfdBox(io.getAttribute("Boundary")) ?: return@forEach
                    val resId = io.getAttribute("ResourceID")
                    val resPath = resMap[resId] ?: return@forEach
                    images += OfdImageItem(box, resPath)
                }

                SpecializedDocSupport.findAllDescendantsByLocalName(domRoot, "PathObject").forEach { po ->
                    val box = parseOfdBox(po.getAttribute("Boundary")) ?: return@forEach
                    val abbrev = SpecializedDocSupport.findFirstDescendantText(po, "AbbreviatedData")?.trim() ?: return@forEach
                    val lineW = po.getAttribute("LineWidth").toFloatOrNull() ?: 0.3f
                    val strokeAttr = po.getAttribute("Stroke").trim()
                    val stroke = !strokeAttr.equals("false", ignoreCase = true)
                    val strokeColor = SpecializedDocSupport.findFirstChildByLocalName(po, "StrokeColor")
                        ?.getAttribute("Value")
                        ?.let(::parseOfdColor)
                        ?: Color.DKGRAY
                    val fillColorEl = SpecializedDocSupport.findFirstChildByLocalName(po, "FillColor")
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

            val pageElements = SpecializedDocSupport.findAllDescendantsByLocalName(docDom.documentElement, "Page")
            return pageElements.mapNotNull { pageEl ->
                val baseLoc = pageEl.getAttribute("BaseLoc").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val pagePath = SpecializedDocSupport.resolveZipPath(docBaseDir, baseLoc)
                val pageEntry = zip.findEntryIgnoreCase(pagePath) ?: return@mapNotNull null
                val pageDom = zip.getInputStream(pageEntry).use { SpecializedDocSupport.parseXml(it) }
                val pageBox = parseOfdBox(SpecializedDocSupport.findFirstDescendantText(pageDom.documentElement, "PhysicalBox")) ?: defaultBox

                val texts = mutableListOf<OfdTextItem>()
                val images = mutableListOf<OfdImageItem>()
                val paths = mutableListOf<OfdPathItem>()

                // Render referenced TemplatePage (e-invoice table grid, borders, headers) underneath page content
                SpecializedDocSupport.findAllDescendantsByLocalName(pageDom.documentElement, "Template").forEach { tmplRef ->
                    val tmplId = tmplRef.getAttribute("TemplateID")
                    val tmplPath = templateMap[tmplId]
                    val tmplEntry = tmplPath?.let { zip.findEntryIgnoreCase(it) }
                    if (tmplEntry != null) {
                        runCatching {
                            val tmplDom = zip.getInputStream(tmplEntry).use { SpecializedDocSupport.parseXml(it) }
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
                    BoundedStreamReader.readBoundedBytes(it, SpecializedDocSupport.MAX_ODF_IMAGE_BYTES, "OFD 图片 ${img.resourcePath}")
                }
                SafeBitmapDecoder.decodeBoundedBytes(imgBytes, maxSidePx = 3072)
            } catch (e: ConversionException) {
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
}
