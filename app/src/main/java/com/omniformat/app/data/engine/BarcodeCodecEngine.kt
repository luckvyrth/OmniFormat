package com.omniformat.app.data.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.omniformat.app.domain.model.BarcodeFormatOption
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QrEccLevel
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Decoded barcode payload paired with the ZXing [BarcodeFormat] name.
 */
data class DecodedBarcodeResult(
    val text: String,
    val formatName: String
)

/**
 * Pure open-source offline QR code and barcode codec powered by ZXing core (Apache-2.0)
 * and pdfbox-android / Android [PdfRenderer]. Performs zero network access.
 */
@Singleton
class BarcodeCodecEngine @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private fun ensurePdfBoxInitialized() {
        PdfBoxInitializer.ensureReady(context)
    }

    /**
     * Generates a lightweight preview [Bitmap] for UI display, or `null` when [payload]
     * is empty/invalid for [format].
     */
    fun generatePreviewBitmap(
        payload: String,
        format: BarcodeFormatOption,
        qrEcc: QrEccLevel,
        sizePx: Int = 360,
        fgArgb: Long = 0xFF000000L,
        bgArgb: Long = 0xFFFFFFFFL
    ): Bitmap? {
        if (!validatePayload(payload, format, qrEcc)) return null
        val (w, h) = recommendedDimensions(format, sizePx.coerceIn(120, 1024))
        return runCatching {
            val matrix = encodeToBitMatrix(payload, format, qrEcc, w, h)
            bitMatrixToBitmap(matrix, fgArgb, bgArgb)
        }.getOrNull()
    }

    /**
     * Encodes [payload] directly to [outputFile] in PNG, SVG, or centered A4 PDF format.
     */
    suspend fun generateToFile(
        payload: String,
        format: BarcodeFormatOption,
        qrEcc: QrEccLevel,
        sizePx: Int,
        fgArgb: Long,
        bgArgb: Long,
        targetFormat: FileFormat,
        outputFile: File,
        onProgress: (Float) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        if (!validatePayload(payload, format, qrEcc)) {
            throw ConversionException(
                ConversionError.InvalidParameters("Invalid payload for ${format.name}")
            )
        }
        val safeSize = sizePx.coerceIn(MIN_EXPORT_SIZE_PX, MAX_EXPORT_SIZE_PX)
        val (w, h) = recommendedDimensions(format, safeSize)
        onProgress(0.15f)
        ensureActive()

        val matrix = encodeToBitMatrix(payload, format, qrEcc, w, h)
        outputFile.parentFile?.mkdirs()
        onProgress(0.45f)
        ensureActive()

        when (targetFormat) {
            FileFormat.PNG -> {
                val bitmap = bitMatrixToBitmap(matrix, fgArgb, bgArgb)
                try {
                    BufferedOutputStream(FileOutputStream(outputFile)).use { out ->
                        val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        if (!ok) {
                            throw ConversionException(
                                ConversionError.OutputGenerationFailed("PNG compression failed")
                            )
                        }
                    }
                } finally {
                    bitmap.recycle()
                }
            }

            FileFormat.SVG -> {
                val svg = bitMatrixToSvg(matrix, fgArgb, bgArgb)
                outputFile.writeText(svg, Charsets.UTF_8)
            }

            FileFormat.PDF -> {
                ensurePdfBoxInitialized()
                val bitmap = bitMatrixToBitmap(matrix, fgArgb, bgArgb)
                try {
                    PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                        val page = PDPage(PDRectangle.A4)
                        doc.addPage(page)
                        val pageW = page.mediaBox.width
                        val pageH = page.mediaBox.height
                        val margin = PDF_A4_MARGIN_PT
                        val maxW = (pageW - margin * 2f).coerceAtLeast(100f)
                        val maxH = (pageH - margin * 2f).coerceAtLeast(100f)
                        val aspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()

                        val drawW: Float
                        val drawH: Float
                        if (format == BarcodeFormatOption.QR_CODE) {
                            val side = min(maxW, maxH) * PDF_QR_AREA_FRACTION
                            drawW = side
                            drawH = side
                        } else {
                            val targetW = maxW * PDF_BARCODE_WIDTH_FRACTION
                            val candidateH = targetW / aspect.coerceAtLeast(0.1f)
                            if (candidateH <= maxH) {
                                drawW = targetW
                                drawH = candidateH
                            } else {
                                drawH = maxH
                                drawW = maxH * aspect
                            }
                        }

                        val drawX = (pageW - drawW) / 2f
                        val drawY = (pageH - drawH) / 2f
                        val xObj = LosslessFactory.createFromImage(doc, bitmap)
                        PDPageContentStream(doc, page).use { cs ->
                            cs.drawImage(xObj, drawX, drawY, drawW, drawH)
                        }
                        doc.save(outputFile)
                    }
                } finally {
                    bitmap.recycle()
                }
            }

            else -> {
                throw ConversionException(
                    ConversionError.UnsupportedConversion(
                        sourceLabel = format.name,
                        targetLabel = targetFormat.label
                    )
                )
            }
        }

        if (!outputFile.exists() || outputFile.length() <= 0L) {
            throw ConversionException(
                ConversionError.OutputGenerationFailed("Generated barcode file is empty")
            )
        }
        onProgress(1.0f)
    }

    /**
     * Decodes a barcode or QR code directly from an in-memory [Bitmap], scaling oversized
     * images down safely and leaving the caller's [bitmap] unrecycled.
     */
    fun decodeBitmapOrNull(bitmap: Bitmap): DecodedBarcodeResult? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        var workingBitmap = bitmap
        var ownsWorking = false
        try {
            if (bitmap.config == Bitmap.Config.HARDWARE) {
                workingBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
                ownsWorking = true
            }
            val longest = max(workingBitmap.width, workingBitmap.height)
            if (longest > MAX_DECODE_SIDE_PX) {
                val scale = MAX_DECODE_SIDE_PX.toFloat() / longest.toFloat()
                val targetW = (workingBitmap.width * scale).roundToInt().coerceAtLeast(1)
                val targetH = (workingBitmap.height * scale).roundToInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(workingBitmap, targetW, targetH, true)
                if (ownsWorking && workingBitmap !== bitmap) {
                    workingBitmap.recycle()
                }
                workingBitmap = scaled
                ownsWorking = scaled !== bitmap
            }

            val w = workingBitmap.width
            val h = workingBitmap.height
            val pixels = IntArray(w * h)
            workingBitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val source = RGBLuminanceSource(w, h, pixels)
            val decoded = decodeLuminanceSource(source) ?: return null
            return DecodedBarcodeResult(text = decoded.first, formatName = decoded.second)
        } catch (_: OutOfMemoryError) {
            return null
        } finally {
            if (ownsWorking && workingBitmap !== bitmap && !workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
        }
    }

    /**
     * Decodes a barcode or QR code from an image file (via [SafeBitmapDecoder]) or page 0
     * of a PDF file (via Android [PdfRenderer]).
     */
    suspend fun decodeFromFile(
        sourceFile: File,
        onProgress: (Float) -> Unit = {}
    ): DecodedBarcodeResult = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || !sourceFile.isFile) {
            throw ConversionException(ConversionError.SourceMissing)
        }
        onProgress(0.15f)
        ensureActive()

        val bitmap = if (isPdfFile(sourceFile)) {
            renderPdfFirstPage(sourceFile)
        } else {
            SafeBitmapDecoder.decodeBoundedFile(
                file = sourceFile,
                maxSidePx = MAX_DECODE_SIDE_PX,
                maxPixels = MAX_DECODE_PIXELS,
                preferredConfig = Bitmap.Config.ARGB_8888
            ) ?: throw ConversionException(
                ConversionError.CodecFailure("Unable to decode image file")
            )
        }

        try {
            onProgress(0.65f)
            ensureActive()
            decodeBitmapOrNull(bitmap) ?: throw ConversionException(
                ConversionError.OutputGenerationFailed("No readable QR code or barcode found")
            )
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
            onProgress(1.0f)
        }
    }

    /**
     * Decodes a barcode/QR code from [sourceFile] and writes the decoded text (UTF-8) to [outputFile].
     */
    suspend fun decodeToTextFile(
        sourceFile: File,
        outputFile: File,
        onProgress: (Float) -> Unit = {}
    ): DecodedBarcodeResult = withContext(Dispatchers.IO) {
        val result = decodeFromFile(sourceFile) { p ->
            onProgress(p * 0.85f)
        }
        ensureActive()
        outputFile.parentFile?.mkdirs()
        outputFile.writeText(result.text, Charsets.UTF_8)
        if (!outputFile.exists() || outputFile.length() <= 0L) {
            throw ConversionException(
                ConversionError.OutputGenerationFailed("Failed to write decoded text file")
            )
        }
        onProgress(1.0f)
        result
    }

    private fun renderPdfFirstPage(pdfFile: File): Bitmap {
        return try {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) {
                        throw ConversionException(ConversionError.EmptyDocument)
                    }
                    renderer.openPage(0).use { page ->
                        val pw = page.width.coerceAtLeast(1)
                        val ph = page.height.coerceAtLeast(1)
                        val longest = max(pw, ph).toFloat()
                        var scale = MAX_DECODE_SIDE_PX.toFloat() / longest
                        val area = pw.toDouble() * ph.toDouble()
                        if (area * scale * scale > MAX_DECODE_PIXELS.toDouble()) {
                            scale = min(scale.toDouble(), sqrt(MAX_DECODE_PIXELS.toDouble() / area)).toFloat()
                        }
                        val targetW = (pw * scale).roundToInt().coerceAtLeast(64)
                        val targetH = (ph * scale).roundToInt().coerceAtLeast(64)
                        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(AndroidColor.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        bitmap
                    }
                }
            }
        } catch (e: ConversionException) {
            throw e
        } catch (e: SecurityException) {
            throw ConversionException(ConversionError.PasswordRequired, e)
        } catch (e: IOException) {
            throw ConversionException(ConversionError.CorruptedFile, e)
        }
    }

    companion object {
        const val MAX_QR_PAYLOAD_LENGTH = 2953
        const val MAX_QR_PAYLOAD_BYTES = 2953
        const val MAX_CODE128_LENGTH = 80
        const val MAX_PDF417_PAYLOAD_LENGTH = 1024
        const val MAX_PDF417_PAYLOAD_BYTES = 1024

        private const val MIN_EXPORT_SIZE_PX = 256
        private const val MAX_EXPORT_SIZE_PX = 4096
        private const val MAX_DECODE_SIDE_PX = 2400
        private const val MAX_DECODE_PIXELS = 5_760_000L

        private const val PDF_A4_MARGIN_PT = 48f
        private const val PDF_QR_AREA_FRACTION = 0.72f
        private const val PDF_BARCODE_WIDTH_FRACTION = 0.85f

        /**
         * Returns the standard EAN-13 modulo-10 check digit for a 12-digit numeric string.
         */
        fun computeEan13CheckDigit(twelveDigits: String): Int {
            require(twelveDigits.length == 12 && twelveDigits.all { it in '0'..'9' }) {
                "Expected exactly 12 ASCII digits"
            }
            var sum = 0
            for (i in 0 until 12) {
                val digit = twelveDigits[i] - '0'
                sum += if ((i and 1) == 0) digit else digit * 3
            }
            return (10 - (sum % 10)) % 10
        }

        /**
         * Normalizes a 12- or 13-digit EAN-13 payload to a valid 13-digit string with check digit.
         */
        fun normalizeEan13(payload: String): String {
            val clean = payload.trim()
            if (!clean.all { it in '0'..'9' }) {
                throw ConversionException(
                    ConversionError.InvalidParameters("EAN-13 payload must contain digits only")
                )
            }
            return when (clean.length) {
                12 -> clean + computeEan13CheckDigit(clean)
                13 -> {
                    val expected = computeEan13CheckDigit(clean.substring(0, 12))
                    if ((clean[12] - '0') != expected) {
                        throw ConversionException(
                            ConversionError.InvalidParameters("Invalid EAN-13 check digit")
                        )
                    }
                    clean
                }
                else -> throw ConversionException(
                    ConversionError.InvalidParameters("EAN-13 payload must be 12 or 13 digits")
                )
            }
        }

        /**
         * Validates whether [payload] is legally encodable using [format].
         */
        fun validatePayload(
            payload: String,
            format: BarcodeFormatOption,
            qrEcc: QrEccLevel = QrEccLevel.M
        ): Boolean {
            return when (format) {
                BarcodeFormatOption.EAN_13 -> {
                    val clean = payload.trim()
                    when (clean.length) {
                        12 -> clean.all { it in '0'..'9' }
                        13 -> clean.all { it in '0'..'9' } &&
                            computeEan13CheckDigit(clean.substring(0, 12)) == (clean[12] - '0')
                        else -> false
                    }
                }

                BarcodeFormatOption.CODE_128 -> {
                    val clean = payload.trim()
                    clean.isNotEmpty() &&
                        clean.length <= MAX_CODE128_LENGTH &&
                        clean.all { it.code in 0x20..0x7E }
                }

                BarcodeFormatOption.QR_CODE -> {
                    val maxBytes = when (qrEcc) {
                        QrEccLevel.L -> 2953
                        QrEccLevel.M -> 2331
                        QrEccLevel.Q -> 1663
                        QrEccLevel.H -> 1273
                    }
                    payload.isNotBlank() &&
                        payload.length <= MAX_QR_PAYLOAD_LENGTH &&
                        payload.toByteArray(Charsets.UTF_8).size <= maxBytes
                }

                BarcodeFormatOption.PDF_417 -> {
                    payload.isNotBlank() &&
                        payload.length <= MAX_PDF417_PAYLOAD_LENGTH &&
                        payload.toByteArray(Charsets.UTF_8).size <= MAX_PDF417_PAYLOAD_BYTES
                }
            }
        }

        /**
         * Computes format-appropriate pixel dimensions anchored on [sizePx].
         */
        fun recommendedDimensions(format: BarcodeFormatOption, sizePx: Int): Pair<Int, Int> {
            val safeWidth = sizePx.coerceAtLeast(120)
            return when (format) {
                BarcodeFormatOption.QR_CODE -> safeWidth to safeWidth
                BarcodeFormatOption.CODE_128,
                BarcodeFormatOption.EAN_13 -> safeWidth to max(120, (safeWidth * 0.42f).roundToInt())
                BarcodeFormatOption.PDF_417 -> safeWidth to max(120, (safeWidth * 0.45f).roundToInt())
            }
        }

        /**
         * Encodes [payload] into a ZXing [BitMatrix] using the specified format, ECC, and size.
         */
        fun encodeToBitMatrix(
            payload: String,
            format: BarcodeFormatOption,
            qrEcc: QrEccLevel,
            width: Int,
            height: Int
        ): BitMatrix {
            if (width <= 0 || height <= 0 || width > MAX_EXPORT_SIZE_PX || height > MAX_EXPORT_SIZE_PX) {
                throw ConversionException(
                    ConversionError.InvalidParameters("Invalid barcode dimensions: ${width}x$height")
                )
            }
            if (!validatePayload(payload, format)) {
                throw ConversionException(
                    ConversionError.InvalidParameters("Invalid payload for ${format.name}")
                )
            }

            val zxingFormat = when (format) {
                BarcodeFormatOption.QR_CODE -> BarcodeFormat.QR_CODE
                BarcodeFormatOption.CODE_128 -> BarcodeFormat.CODE_128
                BarcodeFormatOption.EAN_13 -> BarcodeFormat.EAN_13
                BarcodeFormatOption.PDF_417 -> BarcodeFormat.PDF_417
            }

            val normalizedPayload = when (format) {
                BarcodeFormatOption.EAN_13 -> normalizeEan13(payload)
                BarcodeFormatOption.CODE_128 -> payload.trim()
                BarcodeFormatOption.QR_CODE,
                BarcodeFormatOption.PDF_417 -> payload
            }

            val hints = mutableMapOf<EncodeHintType, Any>()
            when (format) {
                BarcodeFormatOption.QR_CODE -> {
                    hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
                    hints[EncodeHintType.ERROR_CORRECTION] = when (qrEcc) {
                        QrEccLevel.L -> ErrorCorrectionLevel.L
                        QrEccLevel.M -> ErrorCorrectionLevel.M
                        QrEccLevel.Q -> ErrorCorrectionLevel.Q
                        QrEccLevel.H -> ErrorCorrectionLevel.H
                    }
                    hints[EncodeHintType.MARGIN] = 4
                }

                BarcodeFormatOption.PDF_417 -> {
                    hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
                    hints[EncodeHintType.MARGIN] = 12
                }

                BarcodeFormatOption.CODE_128,
                BarcodeFormatOption.EAN_13 -> {
                    hints[EncodeHintType.MARGIN] = 12
                }
            }

            return try {
                MultiFormatWriter().encode(normalizedPayload, zxingFormat, width, height, hints)
            } catch (e: ConversionException) {
                throw e
            } catch (e: Exception) {
                throw ConversionException(
                    ConversionError.OutputGenerationFailed(e.message ?: "Failed to encode ${format.name}"),
                    e
                )
            }
        }

        /**
         * Converts a [BitMatrix] into a packed ARGB pixel array suitable for bitmap rendering.
         */
        fun bitMatrixToPixels(
            matrix: BitMatrix,
            fgArgb: Long,
            bgArgb: Long
        ): IntArray {
            val w = matrix.width
            val h = matrix.height
            val fg = fgArgb.toInt()
            val bg = bgArgb.toInt()
            val pixels = IntArray(w * h)
            var offset = 0
            for (y in 0 until h) {
                for (x in 0 until w) {
                    pixels[offset++] = if (matrix.get(x, y)) fg else bg
                }
            }
            return pixels
        }

        /**
         * Renders a [BitMatrix] into a crisp Android [Bitmap].
         */
        fun bitMatrixToBitmap(
            matrix: BitMatrix,
            fgArgb: Long,
            bgArgb: Long
        ): Bitmap {
            val w = matrix.width
            val h = matrix.height
            val pixels = bitMatrixToPixels(matrix, fgArgb, bgArgb)
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, w, 0, 0, w, h)
            }
        }

        /**
         * Serializes [matrix] as a compact, self-contained, closed SVG vector document
         * merging contiguous horizontal and vertical dark module runs.
         */
        fun bitMatrixToSvg(
            matrix: BitMatrix,
            fgArgb: Long,
            bgArgb: Long
        ): String {
            val w = matrix.width
            val h = matrix.height
            val fgHex = argbToSvgHex(fgArgb)
            val bgHex = argbToSvgHex(bgArgb)
            val fgOpacityAttr = svgOpacityAttr("fill-opacity", fgArgb)
            val bgOpacityAttr = svgOpacityAttr("fill-opacity", bgArgb)

            val pathData = StringBuilder()
            var y = 0
            while (y < h) {
                var runH = 1
                while (y + runH < h && rowsEqual(matrix, y, y + runH, w)) {
                    runH++
                }
                var x = 0
                while (x < w) {
                    if (matrix.get(x, y)) {
                        val startX = x
                        while (x < w && matrix.get(x, y)) {
                            x++
                        }
                        val runW = x - startX
                        pathData.append('M').append(startX).append(',').append(y)
                            .append('h').append(runW)
                            .append('v').append(runH)
                            .append("h-").append(runW)
                            .append('z')
                    } else {
                        x++
                    }
                }
                y += runH
            }

            return buildString(pathData.length + 280) {
                append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ")
                append(w).append(' ').append(h)
                append("\" width=\"").append(w)
                append("\" height=\"").append(h)
                append("\" shape-rendering=\"crispEdges\">\n")
                append("<rect width=\"").append(w)
                append("\" height=\"").append(h)
                append("\" fill=\"").append(bgHex).append('"')
                append(bgOpacityAttr)
                append("/>\n")
                if (pathData.isNotEmpty()) {
                    append("<path fill=\"").append(fgHex).append('"')
                    append(fgOpacityAttr)
                    append(" d=\"").append(pathData).append("\"/>\n")
                }
                append("</svg>")
            }
        }

        /**
         * Decodes a [LuminanceSource] with `TRY_HARDER`, trying [HybridBinarizer] first,
         * then [GlobalHistogramBinarizer], and finally repeating both on `source.invert()`.
         * Returns `(text, formatName)` or `null` if no code is detected.
         */
        fun decodeLuminanceSource(source: LuminanceSource): Pair<String, String>? {
            val hints = mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.CHARACTER_SET to "UTF-8"
            )
            val reader = MultiFormatReader()
            val candidates = sequenceOf(source, source.invert())
            for (candidate in candidates) {
                tryDecode(reader, BinaryBitmap(HybridBinarizer(candidate)), hints)?.let { return it }
                tryDecode(reader, BinaryBitmap(GlobalHistogramBinarizer(candidate)), hints)?.let { return it }
            }
            return null
        }

        private fun tryDecode(
            reader: MultiFormatReader,
            bitmap: BinaryBitmap,
            hints: Map<DecodeHintType, Any>
        ): Pair<String, String>? {
            return try {
                val result = reader.decode(bitmap, hints)
                val text = result.text ?: return null
                text to result.barcodeFormat.name
            } catch (_: Exception) {
                null
            } finally {
                reader.reset()
            }
        }

        private fun rowsEqual(matrix: BitMatrix, rowA: Int, rowB: Int, width: Int): Boolean {
            for (x in 0 until width) {
                if (matrix.get(x, rowA) != matrix.get(x, rowB)) return false
            }
            return true
        }

        private fun argbToSvgHex(argb: Long): String =
            String.format(Locale.US, "#%06X", (argb and 0xFFFFFFL).toInt())

        private fun svgOpacityAttr(attrName: String, argb: Long): String {
            val alpha = ((argb ushr 24) and 0xFFL).toInt()
            if (alpha >= 255) return ""
            val ratio = (alpha / 255f).coerceIn(0f, 1f)
            return String.format(Locale.US, " %s=\"%.3f\"", attrName, ratio)
        }

        private fun isPdfFile(file: File): Boolean {
            if (file.extension.equals("pdf", ignoreCase = true)) return true
            return runCatching {
                file.inputStream().use { input ->
                    val header = ByteArray(5)
                    val read = input.read(header)
                    read == 5 &&
                        header[0] == '%'.code.toByte() &&
                        header[1] == 'P'.code.toByte() &&
                        header[2] == 'D'.code.toByte() &&
                        header[3] == 'F'.code.toByte() &&
                        header[4] == '-'.code.toByte()
                }
            }.getOrDefault(false)
        }
    }
}
