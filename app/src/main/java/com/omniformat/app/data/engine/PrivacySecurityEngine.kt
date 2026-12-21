package com.omniformat.app.data.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Immutable
import androidx.exifinterface.media.ExifInterface
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.RedactionBox
import com.omniformat.app.domain.model.RedactionStroke
import com.omniformat.app.domain.model.RedactionStyle
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Immutable
data class PrivacyFinding(
    val key: String,
    val valuePreview: String,
    val isHighRisk: Boolean = false
)

@Immutable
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

    /** Ancillary metadata chunk types that can leak author, prompts, GPS, timestamps, or software history. */
    private val STRIPPED_PNG_CHUNKS = setOf(
        "tEXt", "iTXt", "zTXt", "eXIf", "tIME", "pCAL", "sCAL", "sPLT"
    )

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
        runCatching {
            when {
                sourceFormat == FileFormat.PNG -> {
                    BufferedInputStream(sourceFile.inputStream(), 32 * 1024).use { bis ->
                        findings += PrivacyRedactionMath.inspectPngMetadataStream(bis)
                    }
                }

                sourceFormat == FileFormat.JPG || sourceFormat == FileFormat.HEIC || sourceFormat == FileFormat.WEBP -> {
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
                }

                sourceFormat == FileFormat.PDF -> {
                    PDDocument.load(sourceFile).use { doc ->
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
                    val session = FFprobeKit.getMediaInformation(sourceFile.absolutePath)
                    val info = session.mediaInformation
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
        require(sourceFile.exists()) { "源文件已失效，请重新导入" }
        require(boxes.isNotEmpty() || strokes.isNotEmpty()) { "请先在预览图上框选或涂抹需要遮盖的隐私区域" }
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
            ?: throw IllegalStateException("无法解码该图片，请检查文件完整性")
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
                        check(mutable.compress(Bitmap.CompressFormat.PNG, 100, os)) { "导出脱敏 PNG 失败" }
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
                            check(flattened.compress(Bitmap.CompressFormat.JPEG, q, os)) { "导出脱敏 JPG 失败" }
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
                else -> throw UnsupportedOperationException("隐私脱敏暂不支持导出为 ${targetFormat.label}")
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
                ?: throw IllegalStateException("无法渲染 PDF 第 ${targetPageIdx + 1} 页")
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
                    check(rendered.compress(fmt, q, os)) { "导出脱敏图片失败" }
                }
            } finally {
                rendered.recycle()
            }
            onProgress(0.95f)
            return@withContext
        }

        // PDF -> PDF: Keep unredacted pages 100% lossless vector; flatten redacted pages permanently so
        // no hidden selectable text, annotations, or vector objects remain underneath!
        PDDocument.load(sourceFile).use { srcDoc ->
            require(!srcDoc.isEncrypted) { "暂不支持对已加密 PDF 直接涂抹脱敏，请先使用「PDF 加密与解密」解锁" }
            val totalPages = srcDoc.numberOfPages
            require(totalPages > 0) { "PDF 文件不包含有效页面" }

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
                // F-BUG-2 fix: purge AcroForm + Info/XMP metadata completely on redacted output
                outDoc.documentCatalog.acroForm = null
                clearPdfMetadataCompletely(outDoc)
                outDoc.save(outputFile)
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
            val pw = page.width.coerceAtLeast(1)
            val ph = page.height.coerceAtLeast(1)
            val scale = (maxSide.toFloat() / max(pw, ph).toFloat()).coerceIn(1.0f, 3.0f)
            val tw = (pw * scale).roundToInt().coerceAtLeast(64)
            val th = (ph * scale).roundToInt().coerceAtLeast(64)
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
        require(sourceFile.exists()) { "源文件已失效，请重新导入" }
        onProgress(0.12f)

        when {
            sourceFormat == FileFormat.JPG && targetFormat == FileFormat.JPG -> {
                val ok = imagePrivacyEngine.stripExifLossless(sourceFile, outputFile, FileFormat.JPG)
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

            else -> throw UnsupportedOperationException("暂不支持清除 ${sourceFormat.label} 的元数据")
        }
    }

    private fun clearPdfMetadataCompletely(doc: PDDocument) {
        val info = doc.documentInformation
        info.metadataKeys.toList().forEach { key -> info.setCustomMetadataValue(key, null) }
        doc.documentInformation = PDDocumentInformation()
        doc.document.trailer.removeItem(COSName.INFO)
        doc.documentCatalog.metadata = null
    }

    fun stripPdfMetadataLossless(
        sourceFile: File,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) {
        onProgress(0.25f)
        PDDocument.load(sourceFile).use { doc ->
            require(!doc.isEncrypted) { "该 PDF 已加密，请先解锁后再清除元数据" }
            clearPdfMetadataCompletely(doc)
            onProgress(0.75f)
            doc.save(outputFile)
        }
        onProgress(0.95f)
    }

    private fun stripMediaMetadataLossless(
        sourceFile: File,
        sourceFormat: FileFormat,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) {
        onProgress(0.25f)
        val inPath = quoteFfmpegArg(sourceFile.absolutePath)
        val outPath = quoteFfmpegArg(outputFile.absolutePath)
        val extraFlags = when (sourceFormat) {
            FileFormat.MP4, FileFormat.MOV, FileFormat.M4A -> "-movflags +faststart"
            FileFormat.MP3 -> "-write_id3v1 0 -id3v2_version 0"
            else -> ""
        }
        // F-BUG-4 fix: purge BOTH container metadata AND per-stream metadata (creation_time/location/handler) + ID3v1/v2
        val primaryCmd = "-y -i $inPath -map 0:v? -map 0:a? -map_metadata -1 -map_metadata:s -1 -map_chapters -1 " +
            "-fflags +bitexact -flags:v +bitexact -flags:a +bitexact -c copy $extraFlags $outPath"
        val session = FFmpegKit.execute(primaryCmd)
        if (!ReturnCode.isSuccess(session.returnCode) || !outputFile.exists() || outputFile.length() <= 0L) {
            outputFile.delete()
            // Fallback for audio containers that embed cover art as attached_pic video stream
            val fallbackCmd = "-y -i $inPath -vn -map 0:a -map_metadata -1 -map_metadata:s -1 -fflags +bitexact -c copy $extraFlags $outPath"
            val retry = FFmpegKit.execute(fallbackCmd)
            if (!ReturnCode.isSuccess(retry.returnCode) || !outputFile.exists() || outputFile.length() <= 0L) {
                throw IllegalStateException("FFmpeg 无损清除媒体元数据失败，请检查文件封装格式是否完整")
            }
        }
        onProgress(0.95f)
    }

    private fun quoteFfmpegArg(path: String): String =
        "\"" + path.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
