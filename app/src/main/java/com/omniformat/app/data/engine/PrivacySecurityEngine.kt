package com.omniformat.app.data.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.StatisticsCallback
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.RedactionBox
import com.omniformat.app.domain.model.RedactionStroke
import com.omniformat.app.domain.model.RedactionStyle
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PrivacyFinding(
    val key: String,
    val valuePreview: String,
    val isHighRisk: Boolean = false
)

data class FilePrivacyReport(
    val fileId: String,
    val fileName: String,
    val format: FileFormat,
    val findings: List<PrivacyFinding>
) {
    val hasFindings: Boolean get() = findings.isNotEmpty()
    val hasHighRisk: Boolean get() = findings.any { it.isHighRisk }
}

/**
 * Pure-Kotlin pixel redaction (rectangles + freehand brush strokes) & lossless PNG chunk
 * inspection/scrubbing math (JVM unit-testable, zero native dependencies).
 */
object PrivacyRedactionMath {

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    )

    /** Ancillary metadata chunk types that can leak author, prompts, GPS, timestamps, provenance, or software history. */
    private val STRIPPED_PNG_CHUNKS = setOf(
        "tEXt", "iTXt", "zTXt", "eXIf", "tIME", "pCAL", "sCAL", "sPLT", "caBX"
    )

    /** JPEG marker IDs removed during lossless metadata scrubbing (EXIF/XMP, APP2, APP11/C2PA, APP12, IPTC, COM). */
    private val STRIPPED_JPEG_MARKERS = setOf(0xE1, 0xE2, 0xEB, 0xEC, 0xED, 0xFE)
    private const val MAX_JPEG_HEADER_SCAN_BYTES: Long = 2L * 1024L * 1024L

    internal const val MAX_GIF_SCAN_BYTES: Long = 1L * 1024L * 1024L
    private const val MAX_GIF_COMMENT_BYTES = 1024
    internal const val MAX_OOXML_PROP_BYTES: Long = 2L * 1024L * 1024L
    internal const val MAX_OOXML_COMMENT_BYTES: Long = 4L * 1024L * 1024L
    internal const val MAX_OOXML_CONTENT_XML_BYTES: Long = 16L * 1024L * 1024L
    internal const val MAX_OOXML_ZIP_SCAN_ENTRIES = 5_000
    internal const val MAX_OOXML_COPY_BYTES: Long = 512L * 1024L * 1024L
    internal val CLEAN_OOXML_CORE_XML: ByteArray = (
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" """ +
            """xmlns:dc="http://purl.org/dc/elements/1.1/" """ +
            """xmlns:dcterms="http://purl.org/dc/terms/" """ +
            """xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"/>"""
        ).toByteArray(Charsets.UTF_8)
    internal val CLEAN_OOXML_APP_XML: ByteArray = (
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"/>"""
        ).toByteArray(Charsets.UTF_8)
    internal val CLEAN_OOXML_CUSTOM_XML: ByteArray = (
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/custom-properties"/>"""
        ).toByteArray(Charsets.UTF_8)

    private val OOXML_THUMBNAIL_PATH_REGEX = Regex("""^docProps/thumbnail\.[^/]+$""", RegexOption.IGNORE_CASE)
    private val OOXML_WORD_COMMENTS_REGEX = Regex("""^word/comments[^/]*\.xml$""", RegexOption.IGNORE_CASE)
    private val OOXML_WORD_AUTHOR_CONTENT_REGEX = Regex(
        """^word/(?:document|header[^/]*|footer[^/]*|footnotes|endnotes)\.xml$""",
        RegexOption.IGNORE_CASE
    )
    private val OOXML_XL_COMMENTS_REGEX = Regex("""^xl/comments[^/]*\.xml$""", RegexOption.IGNORE_CASE)
    private val OOXML_XL_THREADED_COMMENTS_REGEX = Regex(
        """^xl/threadedComments/[^/]+\.xml$""",
        RegexOption.IGNORE_CASE
    )
    private val OOXML_XL_PERSONS_REGEX = Regex("""^xl/persons/[^/]+\.xml$""", RegexOption.IGNORE_CASE)
    private val OOXML_PPT_COMMENTS_REGEX = Regex("""^ppt/comments/[^/]+\.xml$""", RegexOption.IGNORE_CASE)
    private val OOXML_PPT_SLIDES_REGEX = Regex("""^ppt/slides/[^/]+\.xml$""", RegexOption.IGNORE_CASE)
    private val OOXML_PPT_NOTES_REGEX = Regex("""^ppt/notesSlides/[^/]+\.xml$""", RegexOption.IGNORE_CASE)
    private val OOXML_RELATIONSHIP_TAG_REGEX = Regex(
        """<(?:[A-Za-z_][\w.-]*:)?Relationship\b[^>]*?(?:/>|>\s*</(?:[A-Za-z_][\w.-]*:)?Relationship\s*>)"""
    )
    private val OOXML_TARGET_ATTR_REGEX = Regex("""\bTarget\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val OOXML_AUTHOR_ATTR_LOCAL_NAMES = setOf("author", "initials", "name", "displayname", "userid")
    private val OOXML_THREADED_AUTHOR_ATTR_LOCAL_NAMES = setOf("author", "initials", "displayname", "userid")
    private val OOXML_AUTHOR_ONLY_ATTR_LOCAL_NAMES = setOf("author", "initials")
    private const val MAX_OOXML_CUSTOM_FINDINGS = 24
    private const val MAX_OOXML_THUMBNAIL_FINDINGS = 4
    private const val MAX_OOXML_COMMENT_FILES_SCAN = 64
    private const val MAX_OOXML_COMMENT_AUTHOR_FINDINGS = 24

    private const val NS_DC = "http://purl.org/dc/elements/1.1/"
    private const val NS_CP = "http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
    private const val NS_DCTERMS = "http://purl.org/dc/terms/"
    private const val NS_EP = "http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"

    /**
     * Permanently destroys pixel information inside every [RedactionBox] and [RedactionStroke] in-place.
     * Supports Mosaic pixelation, multi-pass Gaussian-like Box Blur, Solid Black, and Solid White.
     */
    fun applyRedactionsInPlace(
        pixels: IntArray,
        width: Int,
        height: Int,
        boxes: List<RedactionBox>,
        strokes: List<RedactionStroke> = emptyList()
    ) {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return
        if (boxes.isEmpty() && strokes.isEmpty()) return
        val minDim = min(width, height)
        val blockSize = (minDim / 36).coerceIn(10, 44)
        val blurRadius = (minDim / 44).coerceIn(8, 32)

        for (rawBox in boxes) {
            val b = rawBox.normalized()
            val x0 = (b.left * width).roundToInt().coerceIn(0, width - 1)
            val y0 = (b.top * height).roundToInt().coerceIn(0, height - 1)
            val x1 = (b.right * width).roundToInt().coerceIn(x0 + 1, width)
            val y1 = (b.bottom * height).roundToInt().coerceIn(y0 + 1, height)
            val rw = x1 - x0
            val rh = y1 - y0
            if (rw <= 0 || rh <= 0) continue

            when (b.style) {
                RedactionStyle.SOLID_BLACK -> fillSolid(pixels, width, x0, y0, x1, y1, 0xFF111318.toInt())
                RedactionStyle.SOLID_WHITE -> fillSolid(pixels, width, x0, y0, x1, y1, 0xFFFFFFFF.toInt())
                RedactionStyle.MOSAIC -> applyMosaic(pixels, width, x0, y0, x1, y1, blockSize)
                RedactionStyle.BLUR -> applySeparableBlur(pixels, width, x0, y0, x1, y1, blurRadius)
            }
        }

        for (stroke in strokes) {
            if (stroke.points.isEmpty()) continue
            applyBrushStroke(pixels, width, height, stroke, blockSize, blurRadius)
        }
    }

    private fun applyBrushStroke(
        pixels: IntArray,
        width: Int,
        height: Int,
        stroke: RedactionStroke,
        blockSize: Int,
        blurRadius: Int
    ) {
        val radiusPx = (stroke.widthRatio.coerceIn(0.015f, 0.16f) * min(width, height) * 0.5f).coerceAtLeast(5f)
        val radiusSq = radiusPx * radiusPx

        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = Float.MIN_VALUE
        var maxY = Float.MIN_VALUE
        val ptsPx = Array(stroke.points.size) { i ->
            val (nx, ny) = stroke.points[i]
            val px = nx.coerceIn(0f, 1f) * (width - 1)
            val py = ny.coerceIn(0f, 1f) * (height - 1)
            if (px < minX) minX = px
            if (py < minY) minY = py
            if (px > maxX) maxX = px
            if (py > maxY) maxY = py
            floatArrayOf(px, py)
        }

        val x0 = floor(minX - radiusPx).toInt().coerceIn(0, width - 1)
        val y0 = floor(minY - radiusPx).toInt().coerceIn(0, height - 1)
        val x1 = ceil(maxX + radiusPx).toInt().coerceIn(x0 + 1, width)
        val y1 = ceil(maxY + radiusPx).toInt().coerceIn(y0 + 1, height)
        val rw = x1 - x0
        val rh = y1 - y0
        if (rw <= 0 || rh <= 0) return

        // Rasterize capsule mask over the tight bounding box of the brush stroke
        val mask = BooleanArray(rw * rh)
        fun stampSegment(ax: Float, ay: Float, bx: Float, by: Float) {
            val sx0 = floor(min(ax, bx) - radiusPx).toInt().coerceIn(x0, x1 - 1)
            val sy0 = floor(min(ay, by) - radiusPx).toInt().coerceIn(y0, y1 - 1)
            val sx1 = ceil(max(ax, bx) + radiusPx).toInt().coerceIn(sx0 + 1, x1)
            val sy1 = ceil(max(ay, by) + radiusPx).toInt().coerceIn(sy0 + 1, y1)
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            for (y in sy0 until sy1) {
                val maskRow = (y - y0) * rw
                for (x in sx0 until sx1) {
                    val idx = maskRow + (x - x0)
                    if (mask[idx]) continue
                    val distSq = if (lenSq < 1e-4f) {
                        val px = x - ax
                        val py = y - ay
                        px * px + py * py
                    } else {
                        val t = (((x - ax) * dx + (y - ay) * dy) / lenSq).coerceIn(0f, 1f)
                        val cx = ax + t * dx
                        val cy = ay + t * dy
                        val px = x - cx
                        val py = y - cy
                        px * px + py * py
                    }
                    if (distSq <= radiusSq) {
                        mask[idx] = true
                    }
                }
            }
        }

        if (ptsPx.size == 1) {
            stampSegment(ptsPx[0][0], ptsPx[0][1], ptsPx[0][0], ptsPx[0][1])
        } else {
            for (i in 0 until ptsPx.lastIndex) {
                stampSegment(ptsPx[i][0], ptsPx[i][1], ptsPx[i + 1][0], ptsPx[i + 1][1])
            }
        }

        when (stroke.style) {
            RedactionStyle.SOLID_BLACK, RedactionStyle.SOLID_WHITE -> {
                val argb = if (stroke.style == RedactionStyle.SOLID_BLACK) 0xFF111318.toInt() else 0xFFFFFFFF.toInt()
                for (y in 0 until rh) {
                    val dstRow = (y0 + y) * width + x0
                    val mRow = y * rw
                    for (x in 0 until rw) {
                        if (mask[mRow + x]) pixels[dstRow + x] = argb
                    }
                }
            }
            RedactionStyle.MOSAIC, RedactionStyle.BLUR -> {
                val region = IntArray(rw * rh)
                for (y in 0 until rh) {
                    System.arraycopy(pixels, (y0 + y) * width + x0, region, y * rw, rw)
                }
                if (stroke.style == RedactionStyle.MOSAIC) {
                    applyMosaic(region, rw, 0, 0, rw, rh, blockSize)
                } else {
                    applySeparableBlur(region, rw, 0, 0, rw, rh, blurRadius)
                }
                for (y in 0 until rh) {
                    val dstRow = (y0 + y) * width + x0
                    val mRow = y * rw
                    for (x in 0 until rw) {
                        if (mask[mRow + x]) pixels[dstRow + x] = region[mRow + x]
                    }
                }
            }
        }
    }

    private fun fillSolid(
        pixels: IntArray,
        stride: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        argb: Int
    ) {
        for (y in y0 until y1) {
            val rowOff = y * stride
            java.util.Arrays.fill(pixels, rowOff + x0, rowOff + x1, argb)
        }
    }

    private fun applyMosaic(
        pixels: IntArray,
        stride: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        blockSize: Int
    ) {
        val bs = blockSize.coerceAtLeast(4)
        var by = y0
        while (by < y1) {
            val byEnd = min(by + bs, y1)
            var bx = x0
            while (bx < x1) {
                val bxEnd = min(bx + bs, x1)
                var sumA = 0L
                var sumR = 0L
                var sumG = 0L
                var sumB = 0L
                var count = 0L
                for (y in by until byEnd) {
                    val rowOff = y * stride
                    for (x in bx until bxEnd) {
                        val c = pixels[rowOff + x]
                        sumA += (c ushr 24) and 0xFF
                        sumR += (c ushr 16) and 0xFF
                        sumG += (c ushr 8) and 0xFF
                        sumB += c and 0xFF
                        count++
                    }
                }
                if (count > 0L) {
                    val avg = (((sumA / count).toInt() and 0xFF) shl 24) or
                        (((sumR / count).toInt() and 0xFF) shl 16) or
                        (((sumG / count).toInt() and 0xFF) shl 8) or
                        ((sumB / count).toInt() and 0xFF)
                    for (y in by until byEnd) {
                        val rowOff = y * stride
                        java.util.Arrays.fill(pixels, rowOff + bx, rowOff + bxEnd, avg)
                    }
                }
                bx += bs
            }
            by += bs
        }
    }

    /**
     * Fast 3-pass separable sliding-window box blur approximating a strong Gaussian blur,
     * restricted strictly to `[x0..x1) × [y0..y1)` so surrounding sharp text is untouched.
     */
    private fun applySeparableBlur(
        pixels: IntArray,
        stride: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        radius: Int
    ) {
        val rw = x1 - x0
        val rh = y1 - y0
        val rad = radius.coerceAtLeast(2)
        val region = IntArray(rw * rh)
        val temp = IntArray(rw * rh)
        for (y in 0 until rh) {
            System.arraycopy(pixels, (y0 + y) * stride + x0, region, y * rw, rw)
        }

        val winSize = rad * 2 + 1
        repeat(3) {
            for (y in 0 until rh) {
                val rowOff = y * rw
                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (k in -rad..rad) {
                    val sx = k.coerceIn(0, rw - 1)
                    val c = region[rowOff + sx]
                    sumR += (c ushr 16) and 0xFF
                    sumG += (c ushr 8) and 0xFF
                    sumB += c and 0xFF
                }
                for (x in 0 until rw) {
                    val a = (region[rowOff + x] ushr 24) and 0xFF
                    temp[rowOff + x] = (a shl 24) or
                        (((sumR + rad) / winSize).coerceIn(0, 255) shl 16) or
                        (((sumG + rad) / winSize).coerceIn(0, 255) shl 8) or
                        ((sumB + rad) / winSize).coerceIn(0, 255)
                    val outIdx = (x - rad).coerceIn(0, rw - 1)
                    val inIdx = (x + rad + 1).coerceIn(0, rw - 1)
                    val cOut = region[rowOff + outIdx]
                    val cIn = region[rowOff + inIdx]
                    sumR += ((cIn ushr 16) and 0xFF) - ((cOut ushr 16) and 0xFF)
                    sumG += ((cIn ushr 8) and 0xFF) - ((cOut ushr 8) and 0xFF)
                    sumB += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }
            for (x in 0 until rw) {
                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (k in -rad..rad) {
                    val sy = k.coerceIn(0, rh - 1)
                    val c = temp[sy * rw + x]
                    sumR += (c ushr 16) and 0xFF
                    sumG += (c ushr 8) and 0xFF
                    sumB += c and 0xFF
                }
                for (y in 0 until rh) {
                    val a = (temp[y * rw + x] ushr 24) and 0xFF
                    region[y * rw + x] = (a shl 24) or
                        (((sumR + rad) / winSize).coerceIn(0, 255) shl 16) or
                        (((sumG + rad) / winSize).coerceIn(0, 255) shl 8) or
                        ((sumB + rad) / winSize).coerceIn(0, 255)
                    val outY = (y - rad).coerceIn(0, rh - 1)
                    val inY = (y + rad + 1).coerceIn(0, rh - 1)
                    val cOut = temp[outY * rw + x]
                    val cIn = temp[inY * rw + x]
                    sumR += ((cIn ushr 16) and 0xFF) - ((cOut ushr 16) and 0xFF)
                    sumG += ((cIn ushr 8) and 0xFF) - ((cOut ushr 8) and 0xFF)
                    sumB += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }
        }

        for (y in 0 until rh) {
            System.arraycopy(region, y * rw, pixels, (y0 + y) * stride + x0, rw)
        }
    }

    /**
     * Losslessly strips metadata chunks (`tEXt`, `iTXt`, `zTXt`, `eXIf`, `tIME`, etc.) from a PNG
     * byte stream without decoding or re-compressing `IDAT` image data.
     */
    fun stripPngMetadataBytes(input: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(input.size)
        return if (stripPngMetadataStream(input.inputStream(), out)) out.toByteArray() else null
    }

    /**
     * Streaming O(1)-RAM PNG metadata chunk scrubber (`64 KB` buffer) so even 50 MB PNGs
     * never spike heap memory.
     */
    fun stripPngMetadataStream(input: InputStream, output: OutputStream): Boolean {
        val sig = ByteArray(8)
        if (!readExact(input, sig)) return false
        for (i in PNG_SIGNATURE.indices) {
            if (sig[i] != PNG_SIGNATURE[i]) return false
        }
        output.write(PNG_SIGNATURE)

        val header = ByteArray(8)
        val buf = ByteArray(64 * 1024)
        var sawIhdr = false
        var sawIend = false

        while (readExact(input, header)) {
            val length = ((header[0].toInt() and 0xFF) shl 24) or
                ((header[1].toInt() and 0xFF) shl 16) or
                ((header[2].toInt() and 0xFF) shl 8) or
                (header[3].toInt() and 0xFF)
            if (length < 0 || length > 256 * 1024 * 1024) return false
            val chunkType = String(header, 4, 4, Charsets.US_ASCII)
            if (chunkType == "IHDR") sawIhdr = true
            val payloadPlusCrc = length.toLong() + 4L
            val keep = chunkType !in STRIPPED_PNG_CHUNKS
            if (keep) {
                output.write(header)
                if (!copyExact(input, output, payloadPlusCrc, buf)) return false
            } else {
                if (!skipExact(input, payloadPlusCrc, buf)) return false
            }
            if (chunkType == "IEND") {
                sawIend = true
                break
            }
        }
        output.flush()
        return sawIhdr && sawIend
    }

    /**
     * Pure-Kotlin PNG metadata inspector: discovers hidden `tEXt`, `iTXt`, `zTXt`, `eXIf`, `tIME`
     * chunks (including Stable Diffusion / ComfyUI / NovelAI generation prompts) without decoding pixels.
     */
    fun inspectPngMetadataStream(input: InputStream): List<PrivacyFinding> {
        val sig = ByteArray(8)
        if (!readExact(input, sig)) return emptyList()
        for (i in PNG_SIGNATURE.indices) {
            if (sig[i] != PNG_SIGNATURE[i]) return emptyList()
        }
        val findings = ArrayList<PrivacyFinding>()
        val header = ByteArray(8)
        val skipBuf = ByteArray(16 * 1024)

        while (readExact(input, header) && findings.size < 24) {
            val length = ((header[0].toInt() and 0xFF) shl 24) or
                ((header[1].toInt() and 0xFF) shl 16) or
                ((header[2].toInt() and 0xFF) shl 8) or
                (header[3].toInt() and 0xFF)
            if (length < 0 || length > 256 * 1024 * 1024) break
            val chunkType = String(header, 4, 4, Charsets.US_ASCII)
            val payloadPlusCrc = length.toLong() + 4L

            if (chunkType in STRIPPED_PNG_CHUNKS) {
                val sampleLen = min(length, 512)
                val sample = ByteArray(sampleLen)
                if (sampleLen > 0 && !readExact(input, sample)) break
                val rem = payloadPlusCrc - sampleLen
                if (rem > 0 && !skipExact(input, rem, skipBuf)) break

                when (chunkType) {
                    "tEXt", "iTXt", "zTXt" -> {
                        val nulIdx = sample.indexOf(0)
                        val key = if (nulIdx > 0) String(sample, 0, nulIdx, Charsets.ISO_8859_1).trim() else chunkType
                        val rawVal = if (chunkType == "tEXt" && nulIdx in 0 until sampleLen - 1) {
                            String(sample, nulIdx + 1, sampleLen - nulIdx - 1, Charsets.ISO_8859_1)
                        } else if (chunkType == "iTXt" && nulIdx in 0 until sampleLen - 1) {
                            // iTXt: keyword \0 compFlag compMethod lang \0 transKey \0 text
                            val textStart = findNthZero(sample, nulIdx + 3, 2)
                            if (textStart in 0 until sampleLen) {
                                String(sample, textStart, sampleLen - textStart, Charsets.UTF_8)
                            } else "(UTF-8 text, $length B)"
                        } else {
                            "(compressed, $length B)"
                        }
                        val cleanVal = rawVal.replace(Regex("[\\r\\n\\t]+"), " ").trim().take(68)
                        val keyLower = key.lowercase()
                        val highRisk = keyLower.contains("prompt") ||
                            keyLower.contains("parameter") ||
                            keyLower.contains("workflow") ||
                            keyLower.contains("author") ||
                            keyLower.contains("comment") ||
                            keyLower.contains("xml")
                        findings += PrivacyFinding(
                            key = "PNG:$key",
                            valuePreview = cleanVal.ifBlank { "$length B" },
                            isHighRisk = highRisk
                        )
                    }
                    "eXIf" -> findings += PrivacyFinding("PNG:EXIF", "$length B", isHighRisk = true)
                    "caBX" -> findings += PrivacyFinding("PNG:C2PA", "caBX ($length B)", isHighRisk = true)
                    "tIME" -> findings += PrivacyFinding("PNG:Timestamp", "tIME ($length B)", isHighRisk = false)
                    else -> findings += PrivacyFinding("PNG:$chunkType", "$length B", isHighRisk = false)
                }
            } else {
                if (!skipExact(input, payloadPlusCrc, skipBuf)) break
            }
            if (chunkType == "IEND") break
        }
        return findings
    }

    /**
     * Streaming O(1)-RAM JPEG metadata segment scrubber removing APP1 (EXIF/MakerNote/XMP/Thumbnail),
     * APP2 (MPF/FlashPix/ICC/vendor metadata), APP11 (JUMBF/C2PA), APP12, APP13 (IPTC/Photoshop),
     * and COM comments while copying entropy image scan data verbatim.
     */
    fun stripJpegMetadataStream(input: InputStream, output: OutputStream): Boolean {
        if (input.read() != 0xFF || input.read() != 0xD8) return false
        output.write(0xFF)
        output.write(0xD8)
        val buf = ByteArray(64 * 1024)
        var reachedSos = false
        while (true) {
            val prefix = input.read()
            if (prefix < 0) break
            if (prefix != 0xFF) return false
            var marker = input.read()
            while (marker == 0xFF) marker = input.read()
            if (marker < 0) break

            if (marker == 0xDA) {
                output.write(0xFF)
                output.write(marker)
                copyJpegScanUntilEoi(input, output, buf)
                reachedSos = true
                break
            }
            if (marker == 0xD9) {
                output.write(0xFF)
                output.write(0xD9)
                break
            }
            if (marker in 0xD0..0xD7 || marker == 0x01) {
                output.write(0xFF)
                output.write(marker)
                continue
            }
            val lenHi = input.read()
            val lenLo = input.read()
            if (lenHi < 0 || lenLo < 0) return false
            val segLen = (lenHi shl 8) or lenLo
            if (segLen < 2) return false
            val payloadLen = (segLen - 2).toLong()
            if (marker == 0xE2) {
                // Preserve ICC_PROFILE color management chunks (e.g., Display P3 / Adobe RGB),
                // matching PNG iCCP behavior, while stripping MPF/FPXR/vendor APP2 segments.
                if (payloadLen >= 12L) {
                    val hdr = ByteArray(12)
                    var hdrRead = 0
                    while (hdrRead < 12) {
                        val n = input.read(hdr, hdrRead, 12 - hdrRead)
                        if (n <= 0) return false
                        hdrRead += n
                    }
                    val isIcc = hdr.decodeToString(0, 12) == "ICC_PROFILE\u0000"
                    val rem = payloadLen - 12L
                    if (isIcc) {
                        output.write(0xFF)
                        output.write(marker)
                        output.write(lenHi)
                        output.write(lenLo)
                        output.write(hdr)
                        if (!copyExact(input, output, rem, buf)) return false
                    } else {
                        if (!skipExact(input, rem, buf)) return false
                    }
                } else {
                    if (!skipExact(input, payloadLen, buf)) return false
                }
            } else if (marker in STRIPPED_JPEG_MARKERS) {
                if (!skipExact(input, payloadLen, buf)) return false
            } else {
                output.write(0xFF)
                output.write(marker)
                output.write(lenHi)
                output.write(lenLo)
                if (!copyExact(input, output, payloadLen, buf)) return false
            }
        }
        output.flush()
        return reachedSos
    }

    /**
     * Copies JPEG entropy-coded scan bytes after SOS (`0xFF 0xDA`) while skipping byte-stuffed
     * `0xFF 0x00` sequences and `0xFF 0xD0..0xD7` restart markers, truncating immediately at the
     * primary image's first `0xFF 0xD9` (EOI) so appended Motion Photo MP4 trailers are removed.
     */
    internal fun copyJpegScanUntilEoi(input: InputStream, output: OutputStream, buf: ByteArray) {
        var pendingFf = false
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            var i = 0
            while (i < n) {
                val b = buf[i].toInt() and 0xFF
                if (!pendingFf) {
                    if (b == 0xFF) pendingFf = true
                } else {
                    when {
                        b == 0xFF -> Unit // Fill bytes 0xFF 0xFF...; stay in pendingFf
                        b == 0x00 || b in 0xD0..0xD7 -> pendingFf = false // Byte stuffing / RST0..RST7
                        b == 0xD9 -> {
                            output.write(buf, 0, i + 1)
                            return
                        }
                        else -> pendingFf = false
                    }
                }
                i++
            }
            output.write(buf, 0, n)
        }
    }

    /**
     * Losslessly strips JPEG privacy/provenance metadata segments (including APP2 and APP11/C2PA)
     * while preserving non-normal EXIF Orientation when present.
     */
    fun stripJpegMetadataFile(sourceFile: File, outputFile: File): Boolean {
        if (!sourceFile.exists() || sourceFile.length() < 4L || sourceFile.length() > 128L * 1024L * 1024L) {
            return false
        }
        val sameFile = runCatching {
            sourceFile.canonicalPath == outputFile.canonicalPath
        }.getOrDefault(false)
        if (sameFile) return false

        val ok = runCatching {
            val orientation = runCatching {
                ExifInterface(sourceFile.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_UNDEFINED
                )
            }.getOrDefault(ExifInterface.ORIENTATION_UNDEFINED)

            val stripped = BufferedInputStream(sourceFile.inputStream(), 64 * 1024).use { bis ->
                BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { bos ->
                    stripJpegMetadataStream(bis, bos)
                }
            }
            if (!stripped || !outputFile.exists() || outputFile.length() <= 0L) {
                return@runCatching false
            }
            if (orientation != ExifInterface.ORIENTATION_UNDEFINED && orientation != ExifInterface.ORIENTATION_NORMAL) {
                runCatching {
                    val cleanExif = ExifInterface(outputFile.absolutePath)
                    cleanExif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                    cleanExif.saveAttributes()
                }
            }
            true
        }.getOrDefault(false)
        if (!ok) {
            runCatching { outputFile.delete() }
        }
        return ok
    }

    /**
     * Bounded header scanner detecting JPEG APP2 (`0xE2`) and APP11/C2PA (`0xEB`) metadata segments
     * without decoding image pixels.
     */
    fun inspectJpegExtraMetadataSegmentsStream(input: InputStream): List<PrivacyFinding> {
        if (input.read() != 0xFF || input.read() != 0xD8) return emptyList()
        val findings = ArrayList<PrivacyFinding>()
        val skipBuf = ByteArray(16 * 1024)
        var consumed = 2L
        var sawApp2 = false
        var sawApp11 = false

        while (consumed < MAX_JPEG_HEADER_SCAN_BYTES && findings.size < 8) {
            val prefix = input.read()
            if (prefix < 0) break
            consumed++
            if (prefix != 0xFF) break
            var marker = input.read()
            consumed++
            while (marker == 0xFF) {
                marker = input.read()
                consumed++
            }
            if (marker < 0 || marker == 0xDA || marker == 0xD9) break
            if (marker in 0xD0..0xD7 || marker == 0x01) continue
            val lenHi = input.read()
            val lenLo = input.read()
            if (lenHi < 0 || lenLo < 0) break
            consumed += 2L
            val segLen = (lenHi shl 8) or lenLo
            if (segLen < 2) break
            val payloadLen = (segLen - 2).toLong()
            var consumedInSeg = 0L
            if (marker == 0xE2 && !sawApp2) {
                val isIcc = if (payloadLen >= 12L && consumed + 12L <= MAX_JPEG_HEADER_SCAN_BYTES) {
                    val hdr = ByteArray(12)
                    var hdrRead = 0
                    while (hdrRead < 12) {
                        val n = input.read(hdr, hdrRead, 12 - hdrRead)
                        if (n <= 0) break
                        hdrRead += n
                    }
                    consumed += hdrRead.toLong()
                    consumedInSeg += hdrRead.toLong()
                    hdrRead == 12 && hdr.decodeToString(0, 12) == "ICC_PROFILE\u0000"
                } else {
                    false
                }
                if (!isIcc) {
                    sawApp2 = true
                    findings += PrivacyFinding("JPG:APP2", "$payloadLen B", isHighRisk = false)
                }
            } else if (marker == 0xEB && !sawApp11) {
                sawApp11 = true
                findings += PrivacyFinding("JPG:C2PA", "APP11 ($payloadLen B)", isHighRisk = true)
            }
            val remPayload = (payloadLen - consumedInSeg).coerceAtLeast(0L)
            if (consumed + remPayload > MAX_JPEG_HEADER_SCAN_BYTES) break
            if (!skipExact(input, remPayload, skipBuf)) break
            consumed += remPayload
        }
        return findings
    }

    private fun findNthZero(bytes: ByteArray, start: Int, targetZeros: Int): Int {
        var found = 0
        var i = start.coerceAtLeast(0)
        while (i < bytes.size) {
            if (bytes[i] == 0.toByte()) {
                found++
                if (found >= targetZeros) return i + 1
            }
            i++
        }
        return -1
    }

    /**
     * Bounded streaming GIF87a/GIF89a Comment Extension (`0x21 0xFE`) inspector.
     * Reads at most [maxScanBytes] bytes (default 1 MB) so huge animated GIFs never stall I/O.
     */
    fun inspectGifCommentsStream(
        input: InputStream,
        maxScanBytes: Long = MAX_GIF_SCAN_BYTES
    ): List<PrivacyFinding> {
        val cap = maxScanBytes.coerceAtLeast(0L)
        if (cap < 13L) return emptyList()
        var consumed = 0L

        fun readByteBounded(): Int {
            if (consumed >= cap) return -1
            val b = input.read()
            if (b >= 0) consumed++
            return b
        }

        fun readExactBounded(dst: ByteArray): Boolean {
            var off = 0
            while (off < dst.size) {
                val rem = cap - consumed
                if (rem <= 0L) return false
                val want = min(dst.size - off, min(rem, Int.MAX_VALUE.toLong()).toInt())
                val n = input.read(dst, off, want)
                if (n < 0) return false
                if (n == 0) continue
                consumed += n
                off += n
            }
            return true
        }

        fun skipSubBlocks(): Boolean {
            val scratch = ByteArray(255)
            while (true) {
                val blockSize = readByteBounded()
                if (blockSize < 0) return false
                if (blockSize == 0) return true
                var rem = blockSize
                while (rem > 0) {
                    val leftBudget = cap - consumed
                    if (leftBudget <= 0L) return false
                    val want = min(rem, min(leftBudget, Int.MAX_VALUE.toLong()).toInt())
                    val n = input.read(scratch, 0, want)
                    if (n < 0) return false
                    if (n == 0) continue
                    consumed += n
                    rem -= n
                }
            }
        }

        fun skipBytesBounded(count: Int): Boolean {
            var rem = count
            val scratch = ByteArray(min(count, 256).coerceAtLeast(1))
            while (rem > 0) {
                val leftBudget = cap - consumed
                if (leftBudget <= 0L) return false
                val want = min(rem, min(scratch.size, min(leftBudget, Int.MAX_VALUE.toLong()).toInt()))
                val n = input.read(scratch, 0, want)
                if (n < 0) return false
                if (n == 0) continue
                consumed += n
                rem -= n
            }
            return true
        }

        val header = ByteArray(6)
        if (!readExactBounded(header)) return emptyList()
        val sig = String(header, Charsets.US_ASCII)
        if (sig != "GIF87a" && sig != "GIF89a") return emptyList()

        val lsd = ByteArray(7)
        if (!readExactBounded(lsd)) return emptyList()
        val globalPacked = lsd[4].toInt() and 0xFF
        if ((globalPacked and 0x80) != 0) {
            val gctBytes = 3 * (1 shl ((globalPacked and 0x07) + 1))
            if (!skipBytesBounded(gctBytes)) return emptyList()
        }

        val findings = ArrayList<PrivacyFinding>()
        val subBuf = ByteArray(255)
        while (consumed < cap && findings.size < 24) {
            when (readByteBounded()) {
                0x21 -> {
                    val label = readByteBounded()
                    if (label < 0) break
                    if (label == 0xFE) {
                        val commentOut = ByteArrayOutputStream()
                        var totalCommentBytes = 0
                        var terminatedCleanly = false
                        var truncatedByCap = false
                        while (true) {
                            val blockSize = readByteBounded()
                            if (blockSize < 0) {
                                truncatedByCap = consumed >= cap
                                break
                            }
                            if (blockSize == 0) {
                                terminatedCleanly = true
                                break
                            }
                            var rem = blockSize
                            while (rem > 0) {
                                val leftBudget = cap - consumed
                                if (leftBudget <= 0L) {
                                    truncatedByCap = true
                                    break
                                }
                                val want = min(rem, min(leftBudget, Int.MAX_VALUE.toLong()).toInt())
                                val n = input.read(subBuf, 0, want)
                                if (n < 0) break
                                if (n == 0) continue
                                consumed += n
                                rem -= n
                                totalCommentBytes += n
                                val room = MAX_GIF_COMMENT_BYTES - commentOut.size()
                                if (room > 0) {
                                    commentOut.write(subBuf, 0, min(n, room))
                                }
                            }
                            if (truncatedByCap || rem > 0) break
                        }
                        if (totalCommentBytes > 0) {
                            val rawText = String(commentOut.toByteArray(), Charsets.UTF_8)
                            val clean = rawText
                                .replace(Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\r\\n\\t]+"), " ")
                                .trim()
                                .take(68)
                            findings += PrivacyFinding(
                                key = "GIF:Comment",
                                valuePreview = clean.ifBlank { "$totalCommentBytes B" },
                                isHighRisk = true
                            )
                        }
                        if (!terminatedCleanly) break
                    } else {
                        if (!skipSubBlocks()) break
                    }
                }
                0x2C -> {
                    val imgDesc = ByteArray(9)
                    if (!readExactBounded(imgDesc)) break
                    val localPacked = imgDesc[8].toInt() and 0xFF
                    if ((localPacked and 0x80) != 0) {
                        val lctBytes = 3 * (1 shl ((localPacked and 0x07) + 1))
                        if (!skipBytesBounded(lctBytes)) break
                    }
                    // LZW minimum code size byte
                    if (readByteBounded() < 0) break
                    if (!skipSubBlocks()) break
                }
                0x3B, -1 -> break
                else -> break
            }
        }
        return findings
    }

    /**
     * Losslessly strips GIF87a/GIF89a Comment Extensions (`0x21 0xFE`) in a streaming O(1)-RAM pass.
     * Verifies header + Logical Screen Descriptor + optional GCT, copies all image descriptors, LCTs,
     * LZW sub-blocks, non-comment extensions (including NETSCAPE2.0 and Graphic Control Extensions),
     * and the `0x3B` trailer verbatim so animated GIFs stay 100% animated.
     */
    fun stripGifCommentsStream(input: InputStream, output: OutputStream): Boolean {
        val header = ByteArray(6)
        if (!readExact(input, header)) return false
        val sig = String(header, Charsets.US_ASCII)
        if (sig != "GIF87a" && sig != "GIF89a") return false
        output.write(header)

        val lsd = ByteArray(7)
        if (!readExact(input, lsd)) return false
        output.write(lsd)

        val buf = ByteArray(768)
        val globalPacked = lsd[4].toInt() and 0xFF
        if ((globalPacked and 0x80) != 0) {
            val gctBytes = 3L * (1L shl ((globalPacked and 0x07) + 1))
            if (!copyExact(input, output, gctBytes, buf)) return false
        }

        val imgDesc = ByteArray(9)
        while (true) {
            when (input.read()) {
                0x21 -> {
                    val label = input.read()
                    if (label < 0) return false
                    if (label == 0xFE) {
                        if (!skipGifSubBlocks(input, buf)) return false
                    } else {
                        output.write(0x21)
                        output.write(label)
                        if (!copyGifSubBlocks(input, output, buf)) return false
                    }
                }
                0x2C -> {
                    output.write(0x2C)
                    if (!readExact(input, imgDesc)) return false
                    output.write(imgDesc)
                    val localPacked = imgDesc[8].toInt() and 0xFF
                    if ((localPacked and 0x80) != 0) {
                        val lctBytes = 3L * (1L shl ((localPacked and 0x07) + 1))
                        if (!copyExact(input, output, lctBytes, buf)) return false
                    }
                    val lzwMinCodeSize = input.read()
                    if (lzwMinCodeSize < 0) return false
                    output.write(lzwMinCodeSize)
                    if (!copyGifSubBlocks(input, output, buf)) return false
                }
                0x3B -> {
                    output.write(0x3B)
                    output.flush()
                    return true
                }
                else -> return false
            }
        }
    }

    private fun skipGifSubBlocks(input: InputStream, scratch: ByteArray): Boolean {
        while (true) {
            val blockSize = input.read()
            if (blockSize < 0) return false
            if (blockSize == 0) return true
            if (!skipExact(input, blockSize.toLong(), scratch)) return false
        }
    }

    private fun copyGifSubBlocks(input: InputStream, output: OutputStream, buf: ByteArray): Boolean {
        while (true) {
            val blockSize = input.read()
            if (blockSize < 0) return false
            output.write(blockSize)
            if (blockSize == 0) return true
            if (!copyExact(input, output, blockSize.toLong(), buf)) return false
        }
    }

    /**
     * Validates and normalizes an OOXML ZIP entry path against Zip-Slip attacks
     * (rejects absolute paths, drive prefixes, NUL bytes, and any `..` segment).
     */
    internal fun normalizeAndValidateOoxmlEntryPath(rawName: String, isDirectory: Boolean): String {
        require(rawName.isNotBlank() && rawName.indexOf('\u0000') < 0) {
            "Unsafe ZIP entry path"
        }
        val slash = rawName.replace('\\', '/')
        require(!slash.startsWith("/")) { "Absolute ZIP entry path blocked" }
        require(!(slash.length >= 2 && slash[0].isLetter() && slash[1] == ':')) {
            "Drive-prefixed ZIP entry path blocked"
        }
        val normalizedSegments = ArrayList<String>()
        for (segment in slash.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> throw ConversionException(ConversionError.ArchivePathTraversal)
                else -> normalizedSegments += segment
            }
        }
        require(normalizedSegments.isNotEmpty()) { "Empty normalized ZIP entry path" }
        val joined = normalizedSegments.joinToString("/")
        return if (isDirectory) "$joined/" else joined
    }

    internal fun isOoxmlThumbnailPath(normPath: String): Boolean =
        OOXML_THUMBNAIL_PATH_REGEX.matches(normPath)

    internal enum class OoxmlXmlScrubMode(
        val attrLocalNames: Set<String>,
        val clearAuthorElements: Boolean,
        val stripXmlComments: Boolean,
        val maxBytes: Long
    ) {
        COMMENT_OR_AUTHOR_REGISTRY(
            attrLocalNames = OOXML_AUTHOR_ATTR_LOCAL_NAMES,
            clearAuthorElements = false,
            stripXmlComments = false,
            maxBytes = MAX_OOXML_COMMENT_BYTES
        ),
        XL_COMMENTS(
            attrLocalNames = OOXML_AUTHOR_ATTR_LOCAL_NAMES,
            clearAuthorElements = true,
            stripXmlComments = false,
            maxBytes = MAX_OOXML_COMMENT_BYTES
        ),
        XL_THREADED_OR_PERSON(
            attrLocalNames = OOXML_THREADED_AUTHOR_ATTR_LOCAL_NAMES,
            clearAuthorElements = true,
            stripXmlComments = false,
            maxBytes = MAX_OOXML_COMMENT_BYTES
        ),
        PPT_COMMENTS(
            attrLocalNames = OOXML_AUTHOR_ATTR_LOCAL_NAMES,
            clearAuthorElements = false,
            stripXmlComments = true,
            maxBytes = MAX_OOXML_COMMENT_BYTES
        ),
        PPT_SLIDE_OR_NOTE(
            attrLocalNames = OOXML_AUTHOR_ONLY_ATTR_LOCAL_NAMES,
            clearAuthorElements = false,
            stripXmlComments = true,
            maxBytes = MAX_OOXML_CONTENT_XML_BYTES
        ),
        WORD_AUTHOR_CONTENT(
            attrLocalNames = OOXML_AUTHOR_ONLY_ATTR_LOCAL_NAMES,
            clearAuthorElements = false,
            stripXmlComments = false,
            maxBytes = MAX_OOXML_CONTENT_XML_BYTES
        )
    }

    internal fun ooxmlScrubModeForPath(normPath: String): OoxmlXmlScrubMode? = when {
        normPath.equals("word/people.xml", ignoreCase = true) ||
            normPath.equals("ppt/commentAuthors.xml", ignoreCase = true) ||
            OOXML_WORD_COMMENTS_REGEX.matches(normPath) -> OoxmlXmlScrubMode.COMMENT_OR_AUTHOR_REGISTRY
        OOXML_XL_COMMENTS_REGEX.matches(normPath) -> OoxmlXmlScrubMode.XL_COMMENTS
        OOXML_XL_THREADED_COMMENTS_REGEX.matches(normPath) ||
            OOXML_XL_PERSONS_REGEX.matches(normPath) -> OoxmlXmlScrubMode.XL_THREADED_OR_PERSON
        OOXML_PPT_COMMENTS_REGEX.matches(normPath) -> OoxmlXmlScrubMode.PPT_COMMENTS
        OOXML_PPT_SLIDES_REGEX.matches(normPath) ||
            OOXML_PPT_NOTES_REGEX.matches(normPath) -> OoxmlXmlScrubMode.PPT_SLIDE_OR_NOTE
        OOXML_WORD_AUTHOR_CONTENT_REGEX.matches(normPath) -> OoxmlXmlScrubMode.WORD_AUTHOR_CONTENT
        else -> null
    }

    internal fun isOoxmlCommentAuthorPath(normPath: String): Boolean =
        ooxmlScrubModeForPath(normPath) != null

    private fun decodeXmlWithCharset(xmlBytes: ByteArray): Pair<String, java.nio.charset.Charset> {
        val charset = when {
            xmlBytes.size >= 2 && xmlBytes[0] == 0xFF.toByte() && xmlBytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE
            xmlBytes.size >= 2 && xmlBytes[0] == 0xFE.toByte() && xmlBytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        return String(xmlBytes, charset) to charset
    }

    /**
     * Removes `<Relationship .../>` nodes pointing to `docProps/thumbnail.*` from `_rels/.rels`.
     * Returns the original [relsBytes] untouched when no thumbnail relationship is present.
     */
    internal fun stripOoxmlThumbnailRelationships(relsBytes: ByteArray): ByteArray {
        val (text, charset) = decodeXmlWithCharset(relsBytes)
        if (!text.contains("thumbnail", ignoreCase = true)) return relsBytes
        var removedAny = false
        val updated = OOXML_RELATIONSHIP_TAG_REGEX.replace(text) { match ->
            val targetMatch = OOXML_TARGET_ATTR_REGEX.find(match.value) ?: return@replace match.value
            val rawTarget = targetMatch.groupValues[1].ifEmpty { targetMatch.groupValues[2] }
            val normTarget = rawTarget.replace('\\', '/').removePrefix("./").trimStart('/')
            if (isOoxmlThumbnailPath(normTarget) || normTarget.equals("docProps/thumbnail", ignoreCase = true)) {
                removedAny = true
                ""
            } else {
                match.value
            }
        }
        return if (removedAny) updated.toByteArray(charset) else relsBytes
    }

    /**
     * Clears author-identifying XML attributes (`w:author`, `w:initials`, `w15:author`, `author`,
     * `name`, `initials`) to empty strings while preserving XML declarations, prefixes,
     * `mc:Ignorable` bindings, and comment body text verbatim. For Excel `xl/comments*.xml`,
     * also clears `<author>...</author>` element text while keeping the indexed `<author>` node.
     */
    internal fun scrubOoxmlCommentAuthorsXml(
        xmlBytes: ByteArray,
        isXlComments: Boolean = false,
        attrLocalNames: Set<String> = OOXML_AUTHOR_ATTR_LOCAL_NAMES,
        stripXmlComments: Boolean = false
    ): ByteArray {
        SafeXmlGuards.rejectEntityDeclarations(xmlBytes)
        val (xml, charset) = decodeXmlWithCharset(xmlBytes)
        val out = StringBuilder(xml.length)
        val n = xml.length
        var i = 0
        var changed = false

        while (i < n) {
            val lt = xml.indexOf('<', i)
            if (lt < 0) {
                out.append(xml, i, n)
                break
            }
            out.append(xml, i, lt)
            i = lt

            when {
                xml.startsWith("<!--", i) -> {
                    val end = xml.indexOf("-->", i + 4)
                    val copyEnd = if (end >= 0) end + 3 else n
                    if (stripXmlComments) {
                        changed = true
                    } else {
                        out.append(xml, i, copyEnd)
                    }
                    i = copyEnd
                }
                xml.startsWith("<![CDATA[", i) -> {
                    val end = xml.indexOf("]]>", i + 9)
                    val copyEnd = if (end >= 0) end + 3 else n
                    out.append(xml, i, copyEnd)
                    i = copyEnd
                }
                xml.startsWith("<?", i) -> {
                    val end = xml.indexOf("?>", i + 2)
                    val copyEnd = if (end >= 0) end + 2 else n
                    out.append(xml, i, copyEnd)
                    i = copyEnd
                }
                xml.startsWith("<!", i) || xml.startsWith("</", i) -> {
                    val end = xml.indexOf('>', i + 2)
                    val copyEnd = if (end >= 0) end + 1 else n
                    out.append(xml, i, copyEnd)
                    i = copyEnd
                }
                else -> {
                    out.append('<')
                    i++
                    val tagStart = i
                    while (i < n && !xml[i].isWhitespace() && xml[i] != '/' && xml[i] != '>') i++
                    val tagName = xml.substring(tagStart, i)
                    out.append(tagName)
                    val localTagName = tagName.substringAfter(':')
                    var selfClosing = false

                    while (i < n) {
                        val wsStart = i
                        while (i < n && xml[i].isWhitespace()) i++
                        out.append(xml, wsStart, i)
                        if (i >= n) break
                        if (xml[i] == '/') {
                            out.append('/')
                            i++
                            selfClosing = true
                            continue
                        }
                        if (xml[i] == '>') {
                            out.append('>')
                            i++
                            break
                        }
                        val attrStart = i
                        while (i < n && !xml[i].isWhitespace() && xml[i] != '=' && xml[i] != '/' && xml[i] != '>') i++
                        if (i == attrStart) {
                            out.append(xml[i])
                            i++
                            continue
                        }
                        val attrName = xml.substring(attrStart, i)
                        out.append(attrName)
                        val eqWsStart = i
                        while (i < n && xml[i].isWhitespace()) i++
                        out.append(xml, eqWsStart, i)
                        if (i < n && xml[i] == '=') {
                            out.append('=')
                            i++
                            val valWsStart = i
                            while (i < n && xml[i].isWhitespace()) i++
                            out.append(xml, valWsStart, i)
                            if (i < n && (xml[i] == '"' || xml[i] == '\'')) {
                                val quote = xml[i++]
                                val valStart = i
                                val closeIdx = xml.indexOf(quote, i)
                                val valEnd = if (closeIdx >= 0) closeIdx else n
                                val isXmlns = attrName == "xmlns" || attrName.startsWith("xmlns:")
                                val localAttr = attrName.substringAfter(':').lowercase()
                                val shouldClear = !isXmlns && localAttr in attrLocalNames
                                out.append(quote)
                                if (shouldClear) {
                                    if (valEnd > valStart) changed = true
                                } else {
                                    out.append(xml, valStart, valEnd)
                                }
                                if (closeIdx >= 0) {
                                    out.append(quote)
                                    i = closeIdx + 1
                                } else {
                                    i = n
                                }
                            }
                        }
                    }

                    if (isXlComments && !selfClosing && localTagName.equals("author", ignoreCase = true)) {
                        val closeIdx = findClosingXmlTag(xml, i, tagName)
                        if (closeIdx >= 0) {
                            if (closeIdx > i) changed = true
                            i = closeIdx
                        }
                    }
                }
            }
        }
        return if (changed) out.toString().toByteArray(charset) else xmlBytes
    }

    private fun findClosingXmlTag(xml: String, fromIndex: Int, tagName: String): Int {
        val needle = "</$tagName"
        var searchPos = fromIndex
        while (searchPos < xml.length) {
            val idx = xml.indexOf(needle, searchPos)
            if (idx < 0) return -1
            val after = idx + needle.length
            if (after < xml.length && (xml[after] == '>' || xml[after].isWhitespace())) {
                return idx
            }
            searchPos = after
        }
        return -1
    }

    /**
     * Parses OOXML `docProps/core.xml` bytes safely using [SafeXmlGuards] (rejecting `<!ENTITY>`
     * and `<!DOCTYPE>`). Throws [IllegalArgumentException] on unsafe XML payloads.
     */
    internal fun inspectOoxmlCoreXmlBytes(xmlBytes: ByteArray): List<PrivacyFinding> {
        SafeXmlGuards.rejectEntityDeclarations(xmlBytes)
        val builder = SafeXmlGuards.newSafeDocumentBuilder(namespaceAware = true, disallowDoctype = true)
        val doc = builder.parse(InputSource(ByteArrayInputStream(xmlBytes)))
        return extractOoxmlCoreFindings(doc)
    }

    /**
     * Parses OOXML `docProps/app.xml` bytes safely using [SafeXmlGuards] (rejecting `<!ENTITY>`
     * and `<!DOCTYPE>`). Throws [IllegalArgumentException] on unsafe XML payloads.
     */
    internal fun inspectOoxmlAppXmlBytes(xmlBytes: ByteArray): List<PrivacyFinding> {
        SafeXmlGuards.rejectEntityDeclarations(xmlBytes)
        val builder = SafeXmlGuards.newSafeDocumentBuilder(namespaceAware = true, disallowDoctype = true)
        val doc = builder.parse(InputSource(ByteArrayInputStream(xmlBytes)))
        return extractOoxmlAppFindings(doc)
    }

    /**
     * Parses OOXML `docProps/custom.xml` bytes safely using [SafeXmlGuards].
     */
    internal fun inspectOoxmlCustomXmlBytes(xmlBytes: ByteArray): List<PrivacyFinding> {
        SafeXmlGuards.rejectEntityDeclarations(xmlBytes)
        val builder = SafeXmlGuards.newSafeDocumentBuilder(namespaceAware = true, disallowDoctype = true)
        val doc = builder.parse(InputSource(ByteArrayInputStream(xmlBytes)))
        return extractOoxmlCustomFindings(doc)
    }

    /**
     * Parses OOXML comment/author XML bytes safely using [SafeXmlGuards] and extracts distinct
     * author/name/initials metadata values.
     */
    internal fun inspectOoxmlCommentAuthorsBytes(
        xmlBytes: ByteArray,
        isXlComments: Boolean = false,
        attrLocalNames: Set<String> = OOXML_AUTHOR_ATTR_LOCAL_NAMES,
        inspectXmlComments: Boolean = false
    ): List<PrivacyFinding> {
        SafeXmlGuards.rejectEntityDeclarations(xmlBytes)
        val authors = LinkedHashSet<String>()
        val initials = LinkedHashSet<String>()
        val slideComments = LinkedHashSet<String>()
        val maxTotal = MAX_OOXML_COMMENT_AUTHOR_FINDINGS * 2
        val factory = javax.xml.parsers.SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        }
        val parser = factory.newSAXParser()
        val handler = object : org.xml.sax.ext.DefaultHandler2() {
            private var inAuthorText = false
            private val authorTextBuf = StringBuilder()

            override fun startElement(
                uri: String?,
                localName: String?,
                qName: String?,
                attributes: org.xml.sax.Attributes?
            ) {
                if (authors.size + initials.size + slideComments.size >= maxTotal) return
                if (attributes != null) {
                    for (i in 0 until attributes.length) {
                        val aqName = attributes.getQName(i).orEmpty()
                        if (aqName == "xmlns" || aqName.startsWith("xmlns:")) continue
                        val localAttr = (attributes.getLocalName(i).orEmpty().ifBlank { aqName.substringAfter(':') }).lowercase()
                        if (localAttr !in attrLocalNames) continue
                        val clean = attributes.getValue(i).orEmpty().trim().replace(Regex("[\\r\\n\\t]+"), " ")
                        if (clean.isBlank()) continue
                        if (localAttr == "initials") {
                            initials.add(clean.take(56))
                        } else {
                            authors.add(clean.take(56))
                        }
                    }
                }
                if (isXlComments) {
                    val tag = localName.orEmpty().ifBlank { qName.orEmpty().substringAfter(':') }
                    if (tag.equals("author", ignoreCase = true)) {
                        inAuthorText = true
                        authorTextBuf.setLength(0)
                    }
                }
            }

            override fun characters(ch: CharArray?, start: Int, length: Int) {
                if (inAuthorText && ch != null && authorTextBuf.length < 256) {
                    authorTextBuf.append(ch, start, minOf(length, 256 - authorTextBuf.length))
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                if (inAuthorText) {
                    val clean = authorTextBuf.toString().trim().replace(Regex("[\\r\\n\\t]+"), " ")
                    if (clean.isNotBlank() && authors.size + initials.size + slideComments.size < maxTotal) {
                        authors.add(clean.take(56))
                    }
                    inAuthorText = false
                    authorTextBuf.setLength(0)
                }
            }

            override fun comment(ch: CharArray?, start: Int, length: Int) {
                if (!inspectXmlComments || ch == null) return
                if (authors.size + initials.size + slideComments.size >= maxTotal) return
                val clean = String(ch, start, length).trim().replace(Regex("[\\r\\n\\t]+"), " ")
                if (clean.isNotBlank()) {
                    slideComments.add(clean.take(56))
                }
            }
        }
        val reader = parser.xmlReader
        if (inspectXmlComments) {
            runCatching { reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler) }
        }
        reader.contentHandler = handler
        reader.errorHandler = handler
        reader.parse(InputSource(ByteArrayInputStream(xmlBytes)))

        val findings = ArrayList<PrivacyFinding>()
        for (a in authors) {
            if (findings.size >= MAX_OOXML_COMMENT_AUTHOR_FINDINGS) break
            findings += PrivacyFinding(key = "CommentAuthor", valuePreview = a, isHighRisk = true)
        }
        for (init in initials) {
            if (findings.size >= MAX_OOXML_COMMENT_AUTHOR_FINDINGS) break
            findings += PrivacyFinding(key = "CommentInitials", valuePreview = init, isHighRisk = true)
        }
        for (comment in slideComments) {
            if (findings.size >= MAX_OOXML_COMMENT_AUTHOR_FINDINGS) break
            findings += PrivacyFinding(key = "SlideComment", valuePreview = comment, isHighRisk = true)
        }
        return findings
    }

    /**
     * Scans an OOXML ZIP container (`DOCX`, `XLSX`, `PPTX`) for `docProps/core.xml`,
     * `docProps/app.xml`, `docProps/custom.xml`, `docProps/thumbnail.*`, and comment/author XML
     * parts with bounded reads and DTD/entity blocking. Each part is isolated so a malicious XML
     * payload in one part never crashes or leaks data, while emitting a high-risk `XML:Security` finding.
     */
    internal fun inspectOoxmlMetadata(sourceFile: File): List<PrivacyFinding> {
        val findings = ArrayList<PrivacyFinding>()
        ZipFile(sourceFile).use { zip ->
            var coreEntry: ZipEntry? = null
            var appEntry: ZipEntry? = null
            var customEntry: ZipEntry? = null
            val thumbnailEntries = ArrayList<Pair<String, ZipEntry>>()
            val priorityCommentAuthorEntries = ArrayList<Pair<String, ZipEntry>>()
            val contentAuthorEntries = ArrayList<Pair<String, ZipEntry>>()
            var scanned = 0
            val entries = zip.entries()
            while (entries.hasMoreElements() && scanned < MAX_OOXML_ZIP_SCAN_ENTRIES) {
                val entry = entries.nextElement()
                scanned++
                if (entry.isDirectory) continue
                val norm = entry.name.replace('\\', '/').trimStart('/')
                when {
                    coreEntry == null && norm.equals("docProps/core.xml", ignoreCase = true) -> coreEntry = entry
                    appEntry == null && norm.equals("docProps/app.xml", ignoreCase = true) -> appEntry = entry
                    customEntry == null && norm.equals("docProps/custom.xml", ignoreCase = true) -> customEntry = entry
                    isOoxmlThumbnailPath(norm) && thumbnailEntries.size < MAX_OOXML_THUMBNAIL_FINDINGS ->
                        thumbnailEntries += norm to entry
                    isOoxmlCommentAuthorPath(norm) -> {
                        val mode = ooxmlScrubModeForPath(norm)
                        if (mode != null && mode.maxBytes <= MAX_OOXML_COMMENT_BYTES) {
                            if (priorityCommentAuthorEntries.size < MAX_OOXML_COMMENT_FILES_SCAN) {
                                priorityCommentAuthorEntries += norm to entry
                            }
                        } else if (contentAuthorEntries.size < MAX_OOXML_COMMENT_FILES_SCAN) {
                            contentAuthorEntries += norm to entry
                        }
                    }
                }
            }
            val commentAuthorEntries = (priorityCommentAuthorEntries + contentAuthorEntries)
                .take(MAX_OOXML_COMMENT_FILES_SCAN)

            fun securityFindingFor(error: ConversionError, targetLabel: String): PrivacyFinding {
                val preview = when (error) {
                    is ConversionError.FileSizeLimitExceeded -> "Blocked oversized XML ($targetLabel)"
                    ConversionError.UnsafeContentBlocked -> "Blocked unsafe XML entity/DOCTYPE ($targetLabel)"
                    else -> "Blocked unsafe XML ($targetLabel)"
                }
                return PrivacyFinding(
                    key = "XML:Security",
                    valuePreview = preview,
                    isHighRisk = true
                )
            }

            fun inspectXmlPart(
                entry: ZipEntry,
                maxBytes: Long,
                label: String,
                parser: (ByteArray) -> List<PrivacyFinding>
            ) {
                try {
                    val bytes = zip.getInputStream(entry).use { stream ->
                        BoundedStreamReader.readBoundedBytes(stream, maxBytes, label)
                    }
                    findings += parser(bytes)
                } catch (e: ConversionException) {
                    findings += securityFindingFor(e.error, label)
                } catch (sax: org.xml.sax.SAXParseException) {
                    val preview = if (sax.message?.contains("DOCTYPE", ignoreCase = true) == true) {
                        "Blocked unsafe XML entity/DOCTYPE ($label)"
                    } else {
                        "Blocked malformed $label"
                    }
                    findings += PrivacyFinding(
                        key = "XML:Security",
                        valuePreview = preview,
                        isHighRisk = true
                    )
                } catch (_: Throwable) {
                    findings += PrivacyFinding(
                        key = "XML:Security",
                        valuePreview = "Blocked malformed $label",
                        isHighRisk = true
                    )
                }
            }

            if (coreEntry != null) {
                inspectXmlPart(coreEntry, MAX_OOXML_PROP_BYTES, "core.xml") { inspectOoxmlCoreXmlBytes(it) }
            }
            if (appEntry != null) {
                inspectXmlPart(appEntry, MAX_OOXML_PROP_BYTES, "app.xml") { inspectOoxmlAppXmlBytes(it) }
            }
            if (customEntry != null) {
                inspectXmlPart(customEntry, MAX_OOXML_PROP_BYTES, "custom.xml") { inspectOoxmlCustomXmlBytes(it) }
            }
            for ((norm, _) in thumbnailEntries) {
                findings += PrivacyFinding(
                    key = "Thumbnail",
                    valuePreview = norm.substringAfterLast('/').take(56),
                    isHighRisk = true
                )
            }
            val seenAuthors = LinkedHashSet<String>()
            val seenInitials = LinkedHashSet<String>()
            val seenSlideComments = LinkedHashSet<String>()
            var commentFindingsAdded = 0
            for ((norm, entry) in commentAuthorEntries) {
                if (commentFindingsAdded >= MAX_OOXML_COMMENT_AUTHOR_FINDINGS) break
                val partLabel = norm.substringAfterLast('/')
                val mode = ooxmlScrubModeForPath(norm) ?: continue
                try {
                    val bytes = zip.getInputStream(entry).use { stream ->
                        BoundedStreamReader.readBoundedBytes(stream, mode.maxBytes, norm)
                    }
                    for (f in inspectOoxmlCommentAuthorsBytes(
                        xmlBytes = bytes,
                        isXlComments = mode.clearAuthorElements,
                        attrLocalNames = mode.attrLocalNames,
                        inspectXmlComments = mode.stripXmlComments
                    )) {
                        if (commentFindingsAdded >= MAX_OOXML_COMMENT_AUTHOR_FINDINGS) break
                        val added = when (f.key) {
                            "CommentInitials" -> seenInitials.add(f.valuePreview)
                            "SlideComment" -> seenSlideComments.add(f.valuePreview)
                            else -> seenAuthors.add(f.valuePreview)
                        }
                        if (added) {
                            findings += f
                            commentFindingsAdded++
                        }
                    }
                } catch (e: ConversionException) {
                    findings += securityFindingFor(e.error, partLabel)
                } catch (sax: org.xml.sax.SAXParseException) {
                    val preview = if (sax.message?.contains("DOCTYPE", ignoreCase = true) == true) {
                        "Blocked unsafe XML entity/DOCTYPE ($partLabel)"
                    } else {
                        "Blocked malformed $partLabel"
                    }
                    findings += PrivacyFinding(
                        key = "XML:Security",
                        valuePreview = preview,
                        isHighRisk = true
                    )
                } catch (_: Throwable) {
                    findings += PrivacyFinding(
                        key = "XML:Security",
                        valuePreview = "Blocked malformed $partLabel",
                        isHighRisk = true
                    )
                }
            }
        }
        return findings
    }

    private fun extractOoxmlCoreFindings(doc: Document): List<PrivacyFinding> {
        val root = doc.documentElement ?: return emptyList()
        val values = linkedMapOf<String, String>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val el = node as Element
            val local = el.localName ?: el.nodeName.substringAfter(':')
            val ns = el.namespaceURI
            val qName = el.nodeName
            val text = el.textContent?.trim()?.replace(Regex("[\\r\\n\\t]+"), " ").orEmpty()
            if (text.isBlank()) continue
            val matchedKey = when {
                local == "creator" && (ns == NS_DC || qName.startsWith("dc:")) -> "Author"
                local == "lastModifiedBy" && (ns == NS_CP || qName.startsWith("cp:")) -> "LastModifiedBy"
                local == "title" && (ns == NS_DC || qName.startsWith("dc:")) -> "Title"
                local == "subject" && (ns == NS_DC || qName.startsWith("dc:")) -> "Subject"
                local == "keywords" && (ns == NS_CP || qName.startsWith("cp:")) -> "Keywords"
                local == "created" && (ns == NS_DCTERMS || qName.startsWith("dcterms:")) -> "Created"
                local == "modified" && (ns == NS_DCTERMS || qName.startsWith("dcterms:")) -> "Modified"
                else -> null
            }
            if (matchedKey != null && matchedKey !in values) {
                values[matchedKey] = text.take(56)
            }
        }
        val highRiskKeys = setOf("Author", "LastModifiedBy")
        return values.map { (k, v) -> PrivacyFinding(key = k, valuePreview = v, isHighRisk = k in highRiskKeys) }
    }

    private fun extractOoxmlAppFindings(doc: Document): List<PrivacyFinding> {
        val root = doc.documentElement ?: return emptyList()
        val values = linkedMapOf<String, String>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val el = node as Element
            val local = el.localName ?: el.nodeName.substringAfter(':')
            val ns = el.namespaceURI
            if (ns != null && ns != NS_EP) continue
            val text = el.textContent?.trim()?.replace(Regex("[\\r\\n\\t]+"), " ").orEmpty()
            if (text.isBlank()) continue
            val matchedKey = when (local) {
                "Application" -> "Application"
                "Company" -> "Company"
                "Manager" -> "Manager"
                else -> null
            }
            if (matchedKey != null && matchedKey !in values) {
                values[matchedKey] = text.take(56)
            }
        }
        val highRiskKeys = setOf("Company", "Manager")
        return values.map { (k, v) -> PrivacyFinding(key = k, valuePreview = v, isHighRisk = k in highRiskKeys) }
    }

    private fun extractOoxmlCustomFindings(doc: Document): List<PrivacyFinding> {
        val root = doc.documentElement ?: return emptyList()
        val findings = ArrayList<PrivacyFinding>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            if (findings.size >= MAX_OOXML_CUSTOM_FINDINGS) break
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val el = node as Element
            val local = el.localName ?: el.nodeName.substringAfter(':')
            if (local != "property") continue
            val propName = el.getAttribute("name").trim()
            if (propName.isBlank()) continue
            val rawVal = el.textContent?.trim()?.replace(Regex("[\\r\\n\\t]+"), " ").orEmpty()
            if (rawVal.isBlank()) continue
            findings += PrivacyFinding(
                key = "Custom:${propName.take(36)}",
                valuePreview = rawVal.take(56),
                isHighRisk = true
            )
        }
        return findings
    }

    private fun extractOoxmlCommentAuthorFindings(
        doc: Document,
        isXlComments: Boolean,
        attrLocalNames: Set<String> = OOXML_AUTHOR_ATTR_LOCAL_NAMES,
        inspectXmlComments: Boolean = false
    ): List<PrivacyFinding> {
        val root = doc.documentElement ?: return emptyList()
        val authors = LinkedHashSet<String>()
        val initials = LinkedHashSet<String>()
        val slideComments = LinkedHashSet<String>()
        fun walk(node: Node) {
            if (authors.size + initials.size + slideComments.size >= MAX_OOXML_COMMENT_AUTHOR_FINDINGS * 2) return
            if (inspectXmlComments && node.nodeType == Node.COMMENT_NODE) {
                val clean = node.nodeValue?.trim()?.replace(Regex("[\\r\\n\\t]+"), " ").orEmpty()
                if (clean.isNotBlank()) slideComments.add(clean.take(56))
                return
            }
            if (node.nodeType == Node.ELEMENT_NODE) {
                val el = node as Element
                val attrs = el.attributes
                for (j in 0 until attrs.length) {
                    val attr = attrs.item(j)
                    val qName = attr.nodeName
                    if (qName == "xmlns" || qName.startsWith("xmlns:")) continue
                    val localAttr = (attr.localName ?: qName.substringAfter(':')).lowercase()
                    if (localAttr !in attrLocalNames) continue
                    val clean = attr.nodeValue?.trim()?.replace(Regex("[\\r\\n\\t]+"), " ").orEmpty()
                    if (clean.isBlank()) continue
                    if (localAttr == "initials") {
                        initials.add(clean.take(56))
                    } else {
                        authors.add(clean.take(56))
                    }
                }
                if (isXlComments) {
                    val localTag = el.localName ?: el.nodeName.substringAfter(':')
                    if (localTag.equals("author", ignoreCase = true)) {
                        val clean = el.textContent?.trim()?.replace(Regex("[\\r\\n\\t]+"), " ").orEmpty()
                        if (clean.isNotBlank()) authors.add(clean.take(56))
                    }
                }
            }
            val children = node.childNodes
            for (i in 0 until children.length) {
                walk(children.item(i))
            }
        }
        walk(doc)
        val findings = ArrayList<PrivacyFinding>()
        for (a in authors) {
            if (findings.size >= MAX_OOXML_COMMENT_AUTHOR_FINDINGS) break
            findings += PrivacyFinding(key = "CommentAuthor", valuePreview = a, isHighRisk = true)
        }
        for (init in initials) {
            if (findings.size >= MAX_OOXML_COMMENT_AUTHOR_FINDINGS) break
            findings += PrivacyFinding(key = "CommentInitials", valuePreview = init, isHighRisk = true)
        }
        for (comment in slideComments) {
            if (findings.size >= MAX_OOXML_COMMENT_AUTHOR_FINDINGS) break
            findings += PrivacyFinding(key = "SlideComment", valuePreview = comment, isHighRisk = true)
        }
        return findings
    }

    private fun readExact(input: InputStream, dst: ByteArray): Boolean {
        var off = 0
        while (off < dst.size) {
            val n = input.read(dst, off, dst.size - off)
            if (n <= 0) return false
            off += n
        }
        return true
    }

    private fun copyExact(input: InputStream, output: OutputStream, count: Long, buf: ByteArray): Boolean {
        var rem = count
        while (rem > 0L) {
            val want = min(buf.size.toLong(), rem).toInt()
            val n = input.read(buf, 0, want)
            if (n <= 0) return false
            output.write(buf, 0, n)
            rem -= n
        }
        return true
    }

    private fun skipExact(input: InputStream, count: Long, buf: ByteArray): Boolean {
        var rem = count
        while (rem > 0L) {
            val want = min(buf.size.toLong(), rem).toInt()
            val n = input.read(buf, 0, want)
            if (n <= 0) return false
            rem -= n
        }
        return true
    }
}

/**
 * Route C + Route F Offline Privacy Redaction, Metadata Inspector & All-Format Scrubber Engine.
 */
@Singleton
class PrivacySecurityEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val documentSuiteEngine: DocumentSuiteEngine,
    private val imagePrivacyEngine: ImagePrivacyAndLivePhotoEngine,
    private val imageConverter: ImageConverter
) {

    /**
     * F1: Offline Privacy Metadata Inspector — scans a file without modifying it and reports
     * every discovered sensitive tag (GPS, Camera, PNG AI prompts, PDF Author/XMP, Media tags).
     */
    suspend fun inspectMetadata(
        sourceFile: File,
        sourceFormat: FileFormat,
        fileId: String,
        fileName: String
    ): FilePrivacyReport = withContext(Dispatchers.IO) {
        if (!sourceFile.exists()) {
            return@withContext FilePrivacyReport(fileId, fileName, sourceFormat, emptyList())
        }
        val findings = ArrayList<PrivacyFinding>()
        try {
            when {
                sourceFormat == FileFormat.PNG -> {
                    BufferedInputStream(sourceFile.inputStream(), 32 * 1024).use { bis ->
                        findings += PrivacyRedactionMath.inspectPngMetadataStream(bis)
                    }
                }

                sourceFormat == FileFormat.GIF -> {
                    BufferedInputStream(sourceFile.inputStream(), 32 * 1024).use { bis ->
                        findings += PrivacyRedactionMath.inspectGifCommentsStream(bis)
                    }
                }

                sourceFormat == FileFormat.JPG ||
                    sourceFormat == FileFormat.HEIC ||
                    sourceFormat == FileFormat.WEBP ||
                    sourceFormat == FileFormat.TIFF -> {
                    val exif = ExifInterface(sourceFile.absolutePath)
                    val latLong = exif.latLong
                    if (latLong != null) {
                        val coords = String.format(java.util.Locale.ROOT, "%.5f, %.5f", latLong[0], latLong[1])
                        findings += PrivacyFinding("GPS", coords, isHighRisk = true)
                    } else if (!exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE).isNullOrBlank()) {
                        findings += PrivacyFinding("GPS", "Location Tag", isHighRisk = true)
                    }
                    val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
                    val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
                    val device = listOf(make, model).filter { it.isNotBlank() }.joinToString(" ")
                    if (device.isNotBlank()) findings += PrivacyFinding("Camera", device.take(48), isHighRisk = true)
                    exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.takeIf { it.isNotBlank() }?.let {
                        findings += PrivacyFinding("Taken", it.take(32), isHighRisk = false)
                    }
                    exif.getAttribute(ExifInterface.TAG_SOFTWARE)?.takeIf { it.isNotBlank() }?.let {
                        findings += PrivacyFinding("Software", it.take(48), isHighRisk = false)
                    }
                    exif.getAttribute(ExifInterface.TAG_ARTIST)?.takeIf { it.isNotBlank() }?.let {
                        findings += PrivacyFinding("Artist", it.take(48), isHighRisk = true)
                    }
                    exif.getAttribute(ExifInterface.TAG_USER_COMMENT)?.takeIf { it.isNotBlank() }?.let {
                        findings += PrivacyFinding("Comment", it.take(56), isHighRisk = true)
                    }
                    if (exif.hasAttribute(ExifInterface.TAG_XMP)) {
                        findings += PrivacyFinding("XMP", "Embedded XMP", isHighRisk = true)
                    }
                    if (sourceFormat == FileFormat.JPG) {
                        BufferedInputStream(sourceFile.inputStream(), 32 * 1024).use { bis ->
                            findings += PrivacyRedactionMath.inspectJpegExtraMetadataSegmentsStream(bis)
                        }
                    }
                }

                sourceFormat == FileFormat.DOCX ||
                    sourceFormat == FileFormat.XLSX ||
                    sourceFormat == FileFormat.PPTX -> {
                    findings += PrivacyRedactionMath.inspectOoxmlMetadata(sourceFile)
                }

                sourceFormat == FileFormat.PDF -> {
                    PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                        if (!doc.isEncrypted) {
                            val info = doc.documentInformation
                            fun addIf(label: String, v: String?, high: Boolean) {
                                val clean = v?.trim().orEmpty()
                                if (clean.isNotBlank()) findings += PrivacyFinding(label, clean.take(56), isHighRisk = high)
                            }
                            addIf("Author", info.author, true)
                            addIf("Title", info.title, false)
                            addIf("Creator", info.creator, false)
                            addIf("Producer", info.producer, false)
                            addIf("Subject", info.subject, false)
                            addIf("Keywords", info.keywords, true)
                            if (doc.documentCatalog.metadata != null) {
                                findings += PrivacyFinding("XMP", "Catalog XMP Stream", isHighRisk = true)
                            }
                        }
                    }
                }

                sourceFormat.category == MediaCategory.VIDEO || sourceFormat.category == MediaCategory.AUDIO -> {
                    val info = FfmpegExecutionSupport.probeMediaInformationAsync(sourceFile.absolutePath)
                    val seenKeys = HashSet<String>()
                    fun harvestTags(json: org.json.JSONObject?) {
                        if (json == null) return
                        val iter = json.keys()
                        while (iter.hasNext() && findings.size < 16) {
                            val k = iter.next()
                            val kl = k.lowercase()
                            if (kl == "major_brand" || kl == "minor_version" || kl == "compatible_brands" || kl == "language") continue
                            val v = json.optString(k).trim()
                            if (v.isBlank() || !seenKeys.add(kl)) continue
                            val high = kl.contains("location") || kl.contains("gps") ||
                                kl.contains("artist") || kl.contains("author") ||
                                kl.contains("title") || kl.contains("comment") ||
                                kl.contains("creation_time")
                            findings += PrivacyFinding(k, v.take(56), isHighRisk = high)
                        }
                    }
                    harvestTags(info?.tags)
                    info?.streams?.forEach { st -> harvestTags(st.tags) }
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            // Return partial findings safely on malformed or unreadable containers.
        }
        FilePrivacyReport(fileId, fileName, sourceFormat, findings)
    }

    suspend fun runPrivacyRedaction(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        boxes: List<RedactionBox>,
        strokes: List<RedactionStroke> = emptyList(),
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!sourceFile.exists()) {
            throw ConversionException(ConversionError.SourceMissing)
        }
        if (boxes.isEmpty() && strokes.isEmpty()) {
            throw ConversionException(ConversionError.InvalidParameters("no redaction region"))
        }
        onProgress(0.08f)

        if (sourceFormat == FileFormat.PDF) {
            redactPdf(sourceFile, targetFormat, boxes, strokes, quality, outputFile, onProgress)
        } else {
            redactImage(sourceFile, sourceFormat, targetFormat, boxes, strokes, quality, outputFile, onProgress)
        }
    }

    private suspend fun redactImage(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        boxes: List<RedactionBox>,
        strokes: List<RedactionStroke>,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.Default) {
        val raw = documentSuiteEngine.decodePreviewBitmap(sourceFile, sourceFormat, maxSidePx = 3600)
            ?: throw ConversionException(ConversionError.CodecFailure("image decode failed"))
        val mutable = if (raw.isMutable && raw.config == Bitmap.Config.ARGB_8888) {
            raw
        } else {
            raw.copy(Bitmap.Config.ARGB_8888, true).also { raw.recycle() }
        }
        onProgress(0.32f)
        try {
            ensureActive()
            val w = mutable.width
            val h = mutable.height
            val pixels = IntArray(w * h)
            mutable.getPixels(pixels, 0, w, 0, 0, w, h)
            PrivacyRedactionMath.applyRedactionsInPlace(
                pixels = pixels,
                width = w,
                height = h,
                boxes = boxes.filter { it.pageIndex == 0 },
                strokes = strokes.filter { it.pageIndex == 0 }
            )
            mutable.setPixels(pixels, 0, w, 0, 0, w, h)
            onProgress(0.72f)
            ensureActive()

            when (targetFormat) {
                FileFormat.PNG -> {
                    outputFile.outputStream().buffered().use { os ->
                        if (!mutable.compress(Bitmap.CompressFormat.PNG, 100, os)) {
                            throw ConversionException(ConversionError.CodecFailure("redacted PNG encode failed"))
                        }
                    }
                }
                FileFormat.JPG -> {
                    // F-BUG-2 fix: flatten transparent PNG/WebP onto white matte before JPEG compression
                    val flattened = flattenAlphaOntoWhiteIfNeeded(mutable)
                    try {
                        val q = when (quality) {
                            QualityPreset.FAST_COMPRESS -> 82
                            QualityPreset.RECOMMENDED -> 92
                            QualityPreset.LOSSLESS -> 98
                        }
                        outputFile.outputStream().buffered().use { os ->
                            if (!flattened.compress(Bitmap.CompressFormat.JPEG, q, os)) {
                                throw ConversionException(ConversionError.CodecFailure("redacted JPG encode failed"))
                            }
                        }
                    } finally {
                        if (flattened !== mutable) flattened.recycle()
                    }
                }
                FileFormat.PDF -> {
                    val flattened = flattenAlphaOntoWhiteIfNeeded(mutable)
                    try {
                        PDDocument().use { doc ->
                            val pageW = 595.28f
                            val pageH = (pageW * h.toFloat() / w.coerceAtLeast(1).toFloat()).coerceIn(120f, 1684f)
                            val page = PDPage(PDRectangle(pageW, pageH))
                            doc.addPage(page)
                            val pdImage = if (quality == QualityPreset.LOSSLESS) {
                                LosslessFactory.createFromImage(doc, flattened)
                            } else {
                                JPEGFactory.createFromImage(doc, flattened, 0.90f)
                            }
                            PDPageContentStream(doc, page).use { cs ->
                                cs.drawImage(pdImage, 0f, 0f, pageW, pageH)
                            }
                            clearPdfMetadataCompletely(doc)
                            doc.save(outputFile)
                        }
                    } finally {
                        if (flattened !== mutable) flattened.recycle()
                    }
                }
                else -> throw ConversionException(
                    ConversionError.UnsupportedConversion(targetLabel = targetFormat.label)
                )
            }
            onProgress(0.95f)
        } finally {
            mutable.recycle()
        }
    }

    private fun flattenAlphaOntoWhiteIfNeeded(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        c.drawBitmap(src, 0f, 0f, null)
        return out
    }

    private suspend fun redactPdf(
        sourceFile: File,
        targetFormat: FileFormat,
        boxes: List<RedactionBox>,
        strokes: List<RedactionStroke>,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val boxesByPage = boxes.groupBy { it.pageIndex }
        val strokesByPage = strokes.groupBy { it.pageIndex }
        val touchedPages = (boxesByPage.keys + strokesByPage.keys).toSortedSet()

        if (targetFormat == FileFormat.PNG || targetFormat == FileFormat.JPG) {
            val targetPageIdx = touchedPages.firstOrNull() ?: 0
            val rendered = renderPdfPageForRedaction(sourceFile, targetPageIdx, maxSide = 2400)
                ?: throw ConversionException(ConversionError.CodecFailure("PDF page ${targetPageIdx + 1} render failed"))
            try {
                val w = rendered.width
                val h = rendered.height
                val pixels = IntArray(w * h)
                rendered.getPixels(pixels, 0, w, 0, 0, w, h)
                PrivacyRedactionMath.applyRedactionsInPlace(
                    pixels = pixels,
                    width = w,
                    height = h,
                    boxes = boxesByPage[targetPageIdx].orEmpty(),
                    strokes = strokesByPage[targetPageIdx].orEmpty()
                )
                rendered.setPixels(pixels, 0, w, 0, 0, w, h)
                val fmt = if (targetFormat == FileFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                val q = if (targetFormat == FileFormat.PNG) 100 else 92
                outputFile.outputStream().buffered().use { os ->
                    if (!rendered.compress(fmt, q, os)) {
                        throw ConversionException(ConversionError.CodecFailure("redacted image encode failed"))
                    }
                }
            } finally {
                rendered.recycle()
            }
            onProgress(0.95f)
            return@withContext
        }

        // PDF -> PDF: Keep unredacted pages 100% lossless vector; flatten redacted pages permanently so
        // no hidden selectable text, annotations, or vector objects remain underneath!
        PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly()).use { srcDoc ->
            if (srcDoc.isEncrypted) {
                throw ConversionException(ConversionError.PasswordRequired)
            }
            val totalPages = srcDoc.numberOfPages
            if (totalPages <= 0) {
                throw ConversionException(ConversionError.EmptyDocument)
            }

            PDDocument().use { outDoc ->
                ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        for (idx in 0 until totalPages) {
                            ensureActive()
                            val pageBoxes = boxesByPage[idx].orEmpty()
                            val pageStrokes = strokesByPage[idx].orEmpty()
                            if (pageBoxes.isEmpty() && pageStrokes.isEmpty()) {
                                outDoc.importPage(srcDoc.getPage(idx))
                            } else {
                                val srcPage = srcDoc.getPage(idx)
                                val crop = srcPage.cropBox ?: srcPage.mediaBox
                                val rot = ((srcPage.rotation % 360) + 360) % 360
                                val outW = if (rot == 90 || rot == 270) crop.height else crop.width
                                val outH = if (rot == 90 || rot == 270) crop.width else crop.height

                                val bmp = renderPageFromRenderer(renderer, idx, maxSide = 2200)
                                try {
                                    val w = bmp.width
                                    val h = bmp.height
                                    val pixels = IntArray(w * h)
                                    bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                                    PrivacyRedactionMath.applyRedactionsInPlace(pixels, w, h, pageBoxes, pageStrokes)
                                    bmp.setPixels(pixels, 0, w, 0, 0, w, h)

                                    val newPage = PDPage(PDRectangle(outW, outH))
                                    outDoc.addPage(newPage)
                                    val pdImg = if (quality == QualityPreset.LOSSLESS) {
                                        LosslessFactory.createFromImage(outDoc, bmp)
                                    } else {
                                        val jq = if (quality == QualityPreset.FAST_COMPRESS) 0.80f else 0.90f
                                        JPEGFactory.createFromImage(outDoc, bmp, jq)
                                    }
                                    PDPageContentStream(outDoc, newPage).use { cs ->
                                        cs.drawImage(pdImg, 0f, 0f, outW, outH)
                                    }
                                } finally {
                                    bmp.recycle()
                                }
                            }
                            onProgress(0.12f + 0.80f * ((idx + 1).toFloat() / totalPages.toFloat()))
                        }
                    }
                }
                // F-BUG-2 fix: purge AcroForm + Info/XMP/documentOutline/embeddedFiles on redacted output
                outDoc.documentCatalog.acroForm = null
                clearPdfMetadataCompletely(outDoc)
                try {
                    currentCoroutineContext().ensureActive()
                    outDoc.save(outputFile)
                    currentCoroutineContext().ensureActive()
                } catch (t: Throwable) {
                    if (runCatching { outputFile.canonicalPath != sourceFile.canonicalPath }.getOrDefault(false)) {
                        outputFile.delete()
                    }
                    throw t
                }
            }
        }
        onProgress(0.95f)
    }

    private fun renderPdfPageForRedaction(pdfFile: File, pageIndex: Int, maxSide: Int): Bitmap? =
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (pageIndex !in 0 until renderer.pageCount) return null
                renderPageFromRenderer(renderer, pageIndex, maxSide)
            }
        }

    private fun renderPageFromRenderer(renderer: PdfRenderer, pageIndex: Int, maxSide: Int): Bitmap {
        return renderer.openPage(pageIndex).use { page ->
            val (tw, th) = computeSafeRedactionRenderSize(page.width, page.height, maxSide)
            val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            bmp
        }
    }

    /**
     * All-format privacy metadata scrubbing with streaming O(1)-RAM PNG support and stream-level
     * FFmpeg container/tag wiping.
     */
    suspend fun scrubMetadata(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!sourceFile.exists()) {
            throw ConversionException(ConversionError.SourceMissing)
        }
        onProgress(0.12f)

        when {
            sourceFormat == FileFormat.JPG && targetFormat == FileFormat.JPG -> {
                val ok = PrivacyRedactionMath.stripJpegMetadataFile(sourceFile, outputFile)
                if (!ok) {
                    imageConverter.convertSingleImage(
                        sourceFile = sourceFile,
                        sourceFormat = sourceFormat,
                        targetFormat = targetFormat,
                        quality = quality,
                        outputFile = outputFile,
                        editOptions = ImageEditOptions(stripExif = true),
                        onProgress = onProgress
                    )
                }
                onProgress(0.95f)
            }

            sourceFormat == FileFormat.PNG && targetFormat == FileFormat.PNG -> {
                // F-BUG-3 fix: streaming O(1)-RAM PNG chunk strip
                val ok = runCatching {
                    BufferedInputStream(sourceFile.inputStream(), 64 * 1024).use { bis ->
                        BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { bos ->
                            PrivacyRedactionMath.stripPngMetadataStream(bis, bos)
                        }
                    }
                }.getOrDefault(false)
                if (!ok) {
                    outputFile.delete()
                    imageConverter.convertSingleImage(
                        sourceFile = sourceFile,
                        sourceFormat = sourceFormat,
                        targetFormat = targetFormat,
                        quality = quality,
                        outputFile = outputFile,
                        editOptions = ImageEditOptions(stripExif = true),
                        onProgress = onProgress
                    )
                }
                onProgress(0.95f)
            }

            sourceFormat == FileFormat.GIF && targetFormat == FileFormat.GIF -> {
                val ok = runCatching {
                    BufferedInputStream(sourceFile.inputStream(), 64 * 1024).use { bis ->
                        BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { bos ->
                            PrivacyRedactionMath.stripGifCommentsStream(bis, bos)
                        }
                    }
                }.getOrDefault(false)
                if (!ok) {
                    outputFile.delete()
                    imageConverter.convertSingleImage(
                        sourceFile = sourceFile,
                        sourceFormat = sourceFormat,
                        targetFormat = targetFormat,
                        quality = quality,
                        outputFile = outputFile,
                        editOptions = ImageEditOptions(stripExif = true),
                        onProgress = onProgress
                    )
                }
                onProgress(0.95f)
            }

            sourceFormat == FileFormat.DOCX ||
                sourceFormat == FileFormat.XLSX ||
                sourceFormat == FileFormat.PPTX -> {
                stripOoxmlMetadataLossless(sourceFile, outputFile, onProgress)
            }

            sourceFormat == FileFormat.PDF -> {
                stripPdfMetadataLossless(sourceFile, outputFile, onProgress)
            }

            sourceFormat.category == MediaCategory.VIDEO || sourceFormat.category == MediaCategory.AUDIO -> {
                stripMediaMetadataLossless(sourceFile, sourceFormat, outputFile, onProgress)
            }

            sourceFormat.category == MediaCategory.IMAGE -> {
                imageConverter.convertSingleImage(
                    sourceFile = sourceFile,
                    sourceFormat = sourceFormat,
                    targetFormat = targetFormat,
                    quality = quality,
                    outputFile = outputFile,
                    editOptions = ImageEditOptions(stripExif = true),
                    onProgress = onProgress
                )
            }

            else -> throw ConversionException(
                ConversionError.UnsupportedConversion(sourceLabel = sourceFormat.label)
            )
        }
    }

    /**
     * Lossless bomb-safe OOXML (`DOCX`/`XLSX`/`PPTX`) metadata scrubber.
     * Copies every ZIP entry verbatim while enforcing Zip-Slip path validation, max 5,000 entries,
     * and max 512 MB total copied bytes; replaces `docProps/core.xml`, `docProps/app.xml`, and
     * `docProps/custom.xml` with minimal empty property documents, drops `docProps/thumbnail.*`
     * entries and their `_rels/.rels` relationships, and clears author attributes inside comment
     * and collaborator XML parts (`<= 4 MB` bounded reads) while preserving document content.
     */
    suspend fun stripOoxmlMetadataLossless(
        sourceFile: File,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        require(sourceFile.exists()) { "Source file does not exist" }
        val sameFile = runCatching {
            sourceFile.canonicalPath == outputFile.canonicalPath
        }.getOrDefault(false)
        require(!sameFile) { "Output file must differ from source file" }
        onProgress(0.15f)
        val buf = ByteArray(64 * 1024)
        var completed = false
        try {
            ZipFile(sourceFile).use { zip ->
                val totalHint = zip.size().coerceAtLeast(1)
                val seenNormalized = HashSet<String>()
                var entryCount = 0
                var totalCopiedBytes = 0L

                ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        currentCoroutineContext().ensureActive()
                        entryCount++
                        require(entryCount <= PrivacyRedactionMath.MAX_OOXML_ZIP_SCAN_ENTRIES) {
                            "OOXML archive exceeds maximum safe entry count (${PrivacyRedactionMath.MAX_OOXML_ZIP_SCAN_ENTRIES})"
                        }
                        val entry = entries.nextElement()
                        val normPath = PrivacyRedactionMath.normalizeAndValidateOoxmlEntryPath(
                            rawName = entry.name,
                            isDirectory = entry.isDirectory
                        )
                        require(seenNormalized.add(normPath)) {
                            "Duplicate normalized ZIP entry blocked: $normPath"
                        }

                        if (!entry.isDirectory && PrivacyRedactionMath.isOoxmlThumbnailPath(normPath)) {
                            onProgress((0.15f + 0.77f * (entryCount.toFloat() / totalHint.toFloat())).coerceIn(0.15f, 0.92f))
                            continue
                        }

                        val outEntry = ZipEntry(normPath).apply { time = 0L }
                        zos.putNextEntry(outEntry)
                        if (!entry.isDirectory) {
                            val replacement: ByteArray? = when {
                                normPath.equals("docProps/core.xml", ignoreCase = true) ->
                                    PrivacyRedactionMath.CLEAN_OOXML_CORE_XML
                                normPath.equals("docProps/app.xml", ignoreCase = true) ->
                                    PrivacyRedactionMath.CLEAN_OOXML_APP_XML
                                normPath.equals("docProps/custom.xml", ignoreCase = true) ->
                                    PrivacyRedactionMath.CLEAN_OOXML_CUSTOM_XML
                                normPath.equals("_rels/.rels", ignoreCase = true) -> {
                                    val rawRels = zip.getInputStream(entry).use { ins ->
                                        BoundedStreamReader.readBoundedBytes(
                                            ins,
                                            PrivacyRedactionMath.MAX_OOXML_COMMENT_BYTES,
                                            normPath
                                        )
                                    }
                                    PrivacyRedactionMath.stripOoxmlThumbnailRelationships(rawRels)
                                }
                                else -> {
                                    val scrubMode = PrivacyRedactionMath.ooxmlScrubModeForPath(normPath)
                                    if (scrubMode != null) {
                                        val isLargeContentPart =
                                            scrubMode.maxBytes >= PrivacyRedactionMath.MAX_OOXML_CONTENT_XML_BYTES
                                        if (isLargeContentPart && entry.size > scrubMode.maxBytes) {
                                            null
                                        } else {
                                            val rawXml = try {
                                                zip.getInputStream(entry).use { ins ->
                                                    BoundedStreamReader.readBoundedBytes(
                                                        ins,
                                                        scrubMode.maxBytes,
                                                        normPath
                                                    )
                                                }
                                            } catch (e: ConversionException) {
                                                if (isLargeContentPart &&
                                                    e.error is ConversionError.FileSizeLimitExceeded
                                                ) {
                                                    null
                                                } else {
                                                    throw e
                                                }
                                            }
                                            rawXml?.let {
                                                PrivacyRedactionMath.scrubOoxmlCommentAuthorsXml(
                                                    xmlBytes = it,
                                                    isXlComments = scrubMode.clearAuthorElements,
                                                    attrLocalNames = scrubMode.attrLocalNames,
                                                    stripXmlComments = scrubMode.stripXmlComments
                                                )
                                            }
                                        }
                                    } else {
                                        null
                                    }
                                }
                            }
                            if (replacement != null) {
                                totalCopiedBytes += replacement.size.toLong()
                                require(totalCopiedBytes <= PrivacyRedactionMath.MAX_OOXML_COPY_BYTES) {
                                    "OOXML archive exceeds maximum safe copied size (${PrivacyRedactionMath.MAX_OOXML_COPY_BYTES} bytes)"
                                }
                                zos.write(replacement)
                            } else {
                                zip.getInputStream(entry).use { ins ->
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val read = ins.read(buf)
                                        if (read < 0) break
                                        if (read == 0) continue
                                        totalCopiedBytes += read.toLong()
                                        require(totalCopiedBytes <= PrivacyRedactionMath.MAX_OOXML_COPY_BYTES) {
                                            "OOXML archive exceeds maximum safe copied size (${PrivacyRedactionMath.MAX_OOXML_COPY_BYTES} bytes)"
                                        }
                                        zos.write(buf, 0, read)
                                    }
                                }
                            }
                        }
                        zos.closeEntry()
                        onProgress((0.15f + 0.77f * (entryCount.toFloat() / totalHint.toFloat())).coerceIn(0.15f, 0.92f))
                    }
                    zos.finish()
                }
            }
            completed = true
            onProgress(0.95f)
        } finally {
            if (!completed && !sameFile) {
                outputFile.delete()
            }
        }
    }

    suspend fun stripPdfMetadataLossless(
        sourceFile: File,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        onProgress(0.25f)
        PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            if (doc.isEncrypted) {
                throw ConversionException(ConversionError.PasswordRequired)
            }
            currentCoroutineContext().ensureActive()
            clearPdfMetadataCompletely(doc)
            onProgress(0.75f)
            try {
                currentCoroutineContext().ensureActive()
                doc.save(outputFile)
                currentCoroutineContext().ensureActive()
            } catch (t: Throwable) {
                if (runCatching { outputFile.canonicalPath != sourceFile.canonicalPath }.getOrDefault(false)) {
                    outputFile.delete()
                }
                throw t
            }
        }
        onProgress(0.95f)
    }

    private suspend fun stripMediaMetadataLossless(
        sourceFile: File,
        sourceFormat: FileFormat,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        onProgress(0.25f)
        val extraFlags = when (sourceFormat) {
            FileFormat.MP4, FileFormat.MOV, FileFormat.M4A -> listOf("-movflags", "+faststart")
            FileFormat.MP3 -> listOf("-write_id3v1", "0", "-id3v2_version", "0")
            else -> emptyList()
        }
        try {
            runMediaMetadataStripWithFallback(
                sourceFile = sourceFile,
                sourceFormat = sourceFormat,
                outputFile = outputFile,
                extraFlags = extraFlags,
                execute = { args ->
                    val rc = executeFfmpegArgsCancellable(args)
                    when {
                        ReturnCode.isCancel(rc) -> MetadataStripOutcome.CANCELLED
                        ReturnCode.isSuccess(rc) && outputFile.exists() && outputFile.length() > 0L ->
                            MetadataStripOutcome.SUCCESS
                        else -> MetadataStripOutcome.FAILED
                    }
                }
            )
            onProgress(0.95f)
        } catch (cancel: CancellationException) {
            outputFile.delete()
            throw cancel
        }
    }

    private suspend fun executeFfmpegArgsCancellable(args: List<String>): ReturnCode? =
        suspendCancellableCoroutine { cont ->
            val session: FFmpegSession = FFmpegKit.executeWithArgumentsAsync(
                args.toTypedArray(),
                FfmpegExecutionSupport.completeCallback(cont) { it.returnCode },
                LogCallback { },
                StatisticsCallback { }
            )
            cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
        }

    companion object {
        internal const val MAX_REDACTION_RENDER_PIXELS = 16_000_000L

        internal enum class MetadataStripOutcome { SUCCESS, FAILED, CANCELLED }

        internal fun computeSafeRedactionRenderSize(
            pageWidth: Int,
            pageHeight: Int,
            maxSide: Int,
            maxPixels: Long = MAX_REDACTION_RENDER_PIXELS
        ): Pair<Int, Int> {
            val pw = pageWidth.coerceAtLeast(1)
            val ph = pageHeight.coerceAtLeast(1)
            val safeMaxSide = maxSide.coerceAtLeast(1)
            val safeMaxPixels = maxPixels.coerceAtLeast(1L)
            var scale = (safeMaxSide.toFloat() / max(pw, ph).toFloat()).coerceIn(0.05f, 3.0f)
            val basePixels = pw.toDouble() * ph.toDouble()
            if (basePixels * scale.toDouble() * scale.toDouble() > safeMaxPixels.toDouble()) {
                scale = min(scale, kotlin.math.sqrt(safeMaxPixels.toDouble() / basePixels).toFloat())
            }
            var tw = (pw.toDouble() * scale.toDouble()).roundToInt().coerceAtLeast(1)
            var th = (ph.toDouble() * scale.toDouble()).roundToInt().coerceAtLeast(1)
            if (tw.toLong() * th.toLong() > safeMaxPixels) {
                val clamp = kotlin.math.sqrt(safeMaxPixels.toDouble() / (tw.toDouble() * th.toDouble()))
                tw = (tw * clamp).toInt().coerceAtLeast(1)
                th = (th * clamp).toInt().coerceAtLeast(1)
            }
            if (tw.toLong() * th.toLong() > safeMaxPixels) {
                if (tw >= th) {
                    tw = (safeMaxPixels / th.toLong()).coerceAtLeast(1L).toInt()
                } else {
                    th = (safeMaxPixels / tw.toLong()).coerceAtLeast(1L).toInt()
                }
            }
            return tw to th
        }

        internal fun shouldFallbackToAudioOnlyMetadataStrip(sourceFormat: FileFormat): Boolean =
            sourceFormat.category == MediaCategory.AUDIO

        internal suspend fun runMediaMetadataStripWithFallback(
            sourceFile: File,
            sourceFormat: FileFormat,
            outputFile: File,
            extraFlags: List<String>,
            execute: suspend (List<String>) -> MetadataStripOutcome
        ) {
            val primaryArgs = listOf(
                "-hide_banner", "-y",
                "-i", sourceFile.absolutePath,
                "-map", "0:v?",
                "-map", "0:a?",
                "-map_metadata", "-1",
                "-map_metadata:s", "-1",
                "-map_chapters", "-1",
                "-fflags", "+bitexact",
                "-flags:v", "+bitexact",
                "-flags:a", "+bitexact",
                "-c", "copy"
            ) + extraFlags + outputFile.absolutePath

            var outcome = execute(primaryArgs)
            if (outcome == MetadataStripOutcome.FAILED) {
                outputFile.delete()
                currentCoroutineContext().ensureActive()
                if (shouldFallbackToAudioOnlyMetadataStrip(sourceFormat)) {
                    // Fallback strictly for audio containers that embed cover art as attached_pic video stream
                    val fallbackArgs = listOf(
                        "-hide_banner", "-y",
                        "-i", sourceFile.absolutePath,
                        "-vn",
                        "-map", "0:a",
                        "-map_metadata", "-1",
                        "-map_metadata:s", "-1",
                        "-fflags", "+bitexact",
                        "-c", "copy"
                    ) + extraFlags + outputFile.absolutePath
                    outcome = execute(fallbackArgs)
                }
            }
            when (outcome) {
                MetadataStripOutcome.SUCCESS -> return
                MetadataStripOutcome.CANCELLED -> {
                    outputFile.delete()
                    throw CancellationException("FFmpeg metadata scrub cancelled")
                }
                MetadataStripOutcome.FAILED -> {
                    outputFile.delete()
                    throw ConversionException(ConversionError.CodecFailure("lossless metadata strip failed"))
                }
            }
        }

        internal fun clearPdfMetadataCompletely(doc: PDDocument) {
            val info = doc.documentInformation
            info.metadataKeys.toList().forEach { key -> info.setCustomMetadataValue(key, null) }
            doc.documentInformation = PDDocumentInformation()
            doc.document.trailer.removeItem(COSName.INFO)
            val catalog = doc.documentCatalog
            catalog.metadata = null
            catalog.documentOutline = null
            catalog.cosObject.removeItem(COSName.getPDFName("PieceInfo"))
            if (catalog.cosObject.getDictionaryObject(COSName.NAMES) is COSDictionary) {
                catalog.names?.embeddedFiles = null
            }
            val pieceInfoName = COSName.getPDFName("PieceInfo")
            val popupName = COSName.getPDFName("Popup")
            val widgetName = COSName.getPDFName("Widget")
            for (page in doc.pages) {
                page.metadata = null
                page.cosObject.removeItem(pieceInfoName)
                val annotsArray = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
                if (annotsArray != null) {
                    for (i in 0 until annotsArray.size()) {
                        val annotDict = annotsArray.getObject(i) as? COSDictionary ?: continue
                        if (annotDict.getCOSName(COSName.SUBTYPE) != widgetName) {
                            annotDict.removeItem(COSName.T)
                        }
                        annotDict.removeItem(COSName.SUBJ)
                        annotDict.removeItem(COSName.M)
                        val popupDict = annotDict.getDictionaryObject(popupName) as? COSDictionary
                        popupDict?.removeItem(COSName.T)
                    }
                }
            }
        }
    }
}
