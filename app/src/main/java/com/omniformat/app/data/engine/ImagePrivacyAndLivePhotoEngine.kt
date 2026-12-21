package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import androidx.exifinterface.media.ExifInterface
import com.omniformat.app.domain.model.FileFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/**
 * Pure offline engine for:
 * - Zero-reencode EXIF privacy stripping (GPS, camera make/model, timestamps, serials, XMP)
 * - Live / Motion Photo extraction (Android Motion Photo JPG + iPhone LIVP -> MP4 / Cover / ZIP)
 * - Pure Kotlin decoding for TGA and PPM/PGM/PBM
 */
@Singleton
class ImagePrivacyAndLivePhotoEngine @Inject constructor() {

    /**
     * Performs lossless segment-level metadata stripping for JPEG files (removing EXIF, MakerNote,
     * embedded EXIF thumbnail, XMP, IPTC APP13, and COM comments without re-encoding image pixels),
     * preserving non-normal EXIF Orientation when needed so portrait photos stay upright.
     * Returns `false` for non-JPEG formats or malformed files so callers fall back to bitmap re-encoding.
     */
    fun stripExifLossless(
        sourceFile: File,
        outputFile: File,
        sourceFormat: FileFormat = FileFormat.JPG
    ): Boolean {
        if (sourceFormat != FileFormat.JPG) return false
        if (!sourceFile.exists() || sourceFile.length() < 4L || sourceFile.length() > 128L * 1024L * 1024L) {
            return false
        }
        return runCatching {
            val orientation = runCatching {
                ExifInterface(sourceFile.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_UNDEFINED
                )
            }.getOrDefault(ExifInterface.ORIENTATION_UNDEFINED)

            val bytes = sourceFile.readBytes()
            if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) {
                return false
            }

            BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { out ->
                out.write(0xFF)
                out.write(0xD8) // SOI
                var pos = 2
                var reachedSos = false
                while (pos + 1 < bytes.size) {
                    if ((bytes[pos].toInt() and 0xFF) != 0xFF) {
                        return@runCatching false
                    }
                    while (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == 0xFF) pos++
                    if (pos >= bytes.size) break
                    val marker = bytes[pos++].toInt() and 0xFF

                    // Start of Scan: copy compressed entropy image payload verbatim through EOI
                    if (marker == 0xDA) {
                        out.write(0xFF)
                        out.write(marker)
                        out.write(bytes, pos, bytes.size - pos)
                        reachedSos = true
                        break
                    }
                    if (marker == 0xD9) {
                        out.write(0xFF)
                        out.write(0xD9)
                        break
                    }
                    if (marker in 0xD0..0xD7 || marker == 0x01) {
                        out.write(0xFF)
                        out.write(marker)
                        continue
                    }
                    if (pos + 2 > bytes.size) return@runCatching false
                    val segLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                    if (segLen < 2 || pos + segLen > bytes.size) return@runCatching false

                    // Drop APP1 (EXIF/MakerNote/XMP/Thumbnail), APP13 (IPTC/Photoshop), and COM (0xFE) comments.
                    val dropSegment = marker == 0xE1 || marker == 0xED || marker == 0xFE
                    if (!dropSegment) {
                        out.write(0xFF)
                        out.write(marker)
                        out.write(bytes, pos, segLen)
                    }
                    pos += segLen
                }
                out.flush()
                if (!reachedSos) return@runCatching false
            }

            if (orientation != ExifInterface.ORIENTATION_UNDEFINED && orientation != ExifInterface.ORIENTATION_NORMAL) {
                runCatching {
                    val cleanExif = ExifInterface(outputFile.absolutePath)
                    cleanExif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                    cleanExif.saveAttributes()
                }
            }
            outputFile.exists() && outputFile.length() > 0L
        }.getOrElse {
            outputFile.delete()
            false
        }
    }

    suspend fun extractLivePhoto(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        onProgress(0.15f)
        if (sourceFormat == FileFormat.LIVP) {
            extractFromLivp(sourceFile, targetFormat, outputFile, onProgress)
        } else {
            extractFromMotionPhoto(sourceFile, sourceFormat, targetFormat, outputFile, onProgress)
        }
    }

    private fun extractFromLivp(
        sourceFile: File,
        targetFormat: FileFormat,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) {
        ZipFile(sourceFile).use { zip ->
            val entries = zip.entries().toList().filter { !it.isDirectory }
            val videoEntry = entries.firstOrNull {
                val ext = it.name.substringAfterLast('.', "").lowercase()
                ext == "mp4" || ext == "mov"
            }
            val imageEntry = entries.firstOrNull {
                val ext = it.name.substringAfterLast('.', "").lowercase()
                ext == "heic" || ext == "heif" || ext == "jpg" || ext == "jpeg" || ext == "png"
            }
            require(videoEntry != null || imageEntry != null) { "LIVP 文件中未找到有效的实况视频或封面图" }
            onProgress(0.45f)

            when (targetFormat) {
                FileFormat.MP4 -> {
                    val v = videoEntry ?: error("LIVP 文件中未包含视频轨")
                    zip.getInputStream(v).use { input ->
                        outputFile.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                    }
                }
                FileFormat.JPG, FileFormat.PNG -> {
                    val img = imageEntry ?: error("LIVP 文件中未包含封面图片")
                    require(img.size <= MAX_LIVE_PHOTO_BYTES) { "LIVP 封面图像体积过大" }
                    val raw = zip.getInputStream(img).use { it.readBytes() }
                    val bmp = decodeCoverBitmapPreservingOrientation(raw, 0, raw.size)
                        ?: error("无法解码 LIVP 封面图像")
                    try {
                        val fmt = if (targetFormat == FileFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                        outputFile.outputStream().buffered().use { bmp.compress(fmt, 92, it) }
                    } finally {
                        bmp.recycle()
                    }
                }
                FileFormat.ZIP -> {
                    ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                        zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                        val usedNames = HashSet<String>()
                        listOfNotNull(imageEntry, videoEntry).forEachIndexed { idx, entry ->
                            val rawName = entry.name.substringAfterLast('/').ifBlank { "media_${idx + 1}" }
                            var uniqueName = rawName
                            var seq = 2
                            val dot = rawName.lastIndexOf('.')
                            val base = if (dot > 0) rawName.substring(0, dot) else rawName
                            val ext = if (dot > 0) rawName.substring(dot) else ""
                            while (!usedNames.add(uniqueName.lowercase())) {
                                uniqueName = "${base}_${seq++}$ext"
                            }
                            zos.putNextEntry(ZipEntry(uniqueName))
                            zip.getInputStream(entry).use { it.copyTo(zos, 64 * 1024) }
                            zos.closeEntry()
                        }
                        zos.flush()
                    }
                }
                else -> throw UnsupportedOperationException("LIVP 暂不支持导出为 ${targetFormat.label}")
            }
            onProgress(0.95f)
        }
    }

    private fun extractFromMotionPhoto(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) {
        require(sourceFile.length() <= MAX_LIVE_PHOTO_BYTES) {
            "动态照片体积超过 128 MB 安全上限，暂不支持单文件内存拆分"
        }
        val bytes = sourceFile.readBytes()
        val isHeic = sourceFormat == FileFormat.HEIC || isHeicHeader(bytes)
        val mp4Start = findEmbeddedMp4Offset(bytes, isHeicSource = isHeic)
        require(mp4Start in 1 until bytes.size - 16) { "该图片未检测到 Android 动态照片（Motion Photo）视频轨" }
        onProgress(0.50f)

        when (targetFormat) {
            FileFormat.MP4 -> {
                outputFile.outputStream().buffered(64 * 1024).use { out ->
                    out.write(bytes, mp4Start, bytes.size - mp4Start)
                    out.flush()
                }
            }
            FileFormat.JPG -> {
                if (isHeic) {
                    val bmp = decodeCoverBitmapPreservingOrientation(bytes, 0, mp4Start)
                        ?: error("无法解码 HEIC 动态照片封面图像")
                    try {
                        outputFile.outputStream().buffered(64 * 1024).use { out ->
                            check(bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)) { "HEIC 动态照片封面转 JPG 失败" }
                            out.flush()
                        }
                    } finally {
                        bmp.recycle()
                    }
                } else {
                    outputFile.outputStream().buffered(64 * 1024).use { out ->
                        out.write(bytes, 0, mp4Start)
                        out.flush()
                    }
                }
            }
            FileFormat.PNG -> {
                val bmp = decodeCoverBitmapPreservingOrientation(bytes, 0, mp4Start)
                    ?: error("无法解码动态照片封面图像")
                try {
                    outputFile.outputStream().buffered(64 * 1024).use { out ->
                        check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) { "动态照片封面转 PNG 失败" }
                        out.flush()
                    }
                } finally {
                    bmp.recycle()
                }
            }
            FileFormat.ZIP -> {
                val coverEntryName = if (isHeic) "cover.heic" else "cover.jpg"
                ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                    zos.putNextEntry(ZipEntry(coverEntryName))
                    zos.write(bytes, 0, mp4Start)
                    zos.closeEntry()

                    zos.putNextEntry(ZipEntry("motion.mp4"))
                    zos.write(bytes, mp4Start, bytes.size - mp4Start)
                    zos.closeEntry()
                    zos.flush()
                }
            }
            else -> throw UnsupportedOperationException("动态照片仅支持提取为 MP4、JPG、PNG 或 ZIP")
        }
        onProgress(0.95f)
    }

    private fun decodeCoverBitmapPreservingOrientation(bytes: ByteArray, offset: Int, length: Int): Bitmap? {
        val slice = if (offset == 0 && length == bytes.size) bytes else bytes.copyOfRange(offset, offset + length)
        val decoded = runCatching {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(slice))
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrNull()
        return decoded ?: BitmapFactory.decodeByteArray(slice, 0, slice.size)
    }

    private fun isHeicHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        if (bytes[4] != 'f'.code.toByte() || bytes[5] != 't'.code.toByte() ||
            bytes[6] != 'y'.code.toByte() || bytes[7] != 'p'.code.toByte()
        ) return false
        val brand = String(bytes, 8, 4, Charsets.US_ASCII)
        return brand in HEIC_MAJOR_BRANDS
    }

    internal fun findEmbeddedMp4Offset(bytes: ByteArray, isHeicSource: Boolean = false): Int {
        if (bytes.size < 32) return -1
        val headerWindow = String(bytes, 0, minOf(bytes.size, 256 * 1024), Charsets.ISO_8859_1)

        // 1. Android Motion Photo v1: XMP GCamera:MicroVideoOffset
        val v1Match = Regex("MicroVideoOffset=\"(\\d+)\"").find(headerWindow)
        if (v1Match != null) {
            val offsetFromEnd = v1Match.groupValues[1].toIntOrNull()
            if (offsetFromEnd != null && offsetFromEnd in 16 until bytes.size) {
                val candidate = bytes.size - offsetFromEnd
                if (candidate > 0 && isFtypBoxAt(bytes, candidate, requireVideoBrand = isHeicSource)) return candidate
            }
        }

        // 2. Android Motion Photo v2: XMP Container:Directory Item with video/mp4 or video/quicktime and Item:Length
        val v2ItemRegex = Regex(
            """<[^>]*Item\b[^>]*(?:Mime="video/(?:mp4|quicktime)"[^>]*Length="(\d+)"|Length="(\d+)"[^>]*Mime="video/(?:mp4|quicktime)")""",
            RegexOption.IGNORE_CASE
        )
        val v2Match = v2ItemRegex.find(headerWindow)
        if (v2Match != null) {
            val lengthVal = (v2Match.groupValues[1].ifEmpty { v2Match.groupValues[2] }).toIntOrNull()
            if (lengthVal != null && lengthVal in 16 until bytes.size) {
                val candidate = bytes.size - lengthVal
                if (candidate > 0 && isFtypBoxAt(bytes, candidate, requireVideoBrand = isHeicSource)) return candidate
            }
        }

        // 3. Safe fallback: for HEIC skip primary container's own ftyp box at offset 0; for JPEG scan after real EOI.
        val isHeic = isHeicSource || isHeicHeader(bytes)
        val scanStart = if (isHeic) {
            val firstBoxSize = readBeInt(bytes, 0).coerceIn(16, bytes.size - 12)
            firstBoxSize + 4
        } else {
            findJpegEoiEnd(bytes).coerceAtLeast(4)
        }
        for (i in scanStart until bytes.size - 12) {
            if (bytes[i] == 'f'.code.toByte() &&
                bytes[i + 1] == 't'.code.toByte() &&
                bytes[i + 2] == 'y'.code.toByte() &&
                bytes[i + 3] == 'p'.code.toByte()
            ) {
                val boxStart = i - 4
                if (boxStart > 0 && isFtypBoxAt(bytes, boxStart, requireVideoBrand = isHeic)) return boxStart
            }
        }
        return -1
    }

    private fun findJpegEoiEnd(bytes: ByteArray): Int {
        if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return 4
        // Walk JPEG top-level markers so embedded EXIF thumbnails (inside APP1) never trigger false EOI hits.
        var i = 2
        var parsedCleanly = true
        while (i + 1 < bytes.size) {
            if (bytes[i] != 0xFF.toByte()) {
                parsedCleanly = false
                break
            }
            while (i < bytes.size && bytes[i] == 0xFF.toByte()) i++
            if (i >= bytes.size) break
            val marker = bytes[i++].toInt() and 0xFF
            if (marker == 0xD9) {
                return i
            }
            if (marker == 0x01 || marker in 0xD0..0xD8) continue
            if (i + 1 >= bytes.size) {
                parsedCleanly = false
                break
            }
            val segLen = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            if (segLen < 2 || i + segLen > bytes.size) {
                parsedCleanly = false
                break
            }
            i += segLen
            if (marker == 0xDA) { // Start of Scan: entropy-coded image data until unescaped FF D9
                while (i + 1 < bytes.size) {
                    if (bytes[i] == 0xFF.toByte()) {
                        val next = bytes[i + 1].toInt() and 0xFF
                        if (next == 0xD9) return i + 2
                        if (next == 0x00 || next in 0xD0..0xD7) {
                            i += 2
                            continue
                        }
                    }
                    i++
                }
                break
            }
        }
        if (!parsedCleanly) {
            // Fallback for minimal synthetic JPEGs without complete segment lengths
            var j = 2
            while (j + 1 < bytes.size) {
                if (bytes[j] == 0xFF.toByte() && bytes[j + 1] == 0xD9.toByte() && j + 14 < bytes.size) {
                    return j + 2
                }
                j++
            }
        }
        return 4
    }

    private fun readBeInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun isFtypBoxAt(bytes: ByteArray, boxStart: Int, requireVideoBrand: Boolean = false): Boolean {
        if (boxStart < 0 || boxStart + 12 > bytes.size) return false
        val size = readBeInt(bytes, boxStart)
        if (size !in 16..128) return false
        val hasFtyp = bytes[boxStart + 4] == 'f'.code.toByte() &&
            bytes[boxStart + 5] == 't'.code.toByte() &&
            bytes[boxStart + 6] == 'y'.code.toByte() &&
            bytes[boxStart + 7] == 'p'.code.toByte()
        if (!hasFtyp) return false
        if (!requireVideoBrand) return true
        val majorBrand = String(bytes, boxStart + 8, 4, Charsets.US_ASCII)
        return majorBrand !in HEIC_MAJOR_BRANDS
    }

    companion object {
        private val EXIF_PRIVACY_TAGS = listOf(
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_PROCESSING_METHOD,
            ExifInterface.TAG_GPS_AREA_INFORMATION,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
            ExifInterface.TAG_ARTIST,
            ExifInterface.TAG_COPYRIGHT,
            ExifInterface.TAG_IMAGE_DESCRIPTION,
            ExifInterface.TAG_USER_COMMENT,
            ExifInterface.TAG_CAMERA_OWNER_NAME,
            ExifInterface.TAG_BODY_SERIAL_NUMBER,
            ExifInterface.TAG_LENS_MAKE,
            ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_LENS_SERIAL_NUMBER,
            ExifInterface.TAG_XMP
        )

        private const val MAX_RASTER_PIXELS = 36_000_000L
        private const val MAX_LIVE_PHOTO_BYTES = 128L * 1024L * 1024L
        private val HEIC_MAJOR_BRANDS = setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1", "avif", "avis")

        /** Pure Kotlin TGA decoder (uncompressed & RLE truecolor/grayscale 8/24/32-bit) with downsampling & origin flags. */
        fun decodeTga(bytes: ByteArray, maxSide: Int = 4096): Bitmap? {
            if (bytes.size < 18) return null
            val idLen = bytes[0].toInt() and 0xFF
            val colorMapType = bytes[1].toInt() and 0xFF
            val imageType = bytes[2].toInt() and 0xFF
            if (colorMapType != 0) return null
            val width = (bytes[12].toInt() and 0xFF) or ((bytes[13].toInt() and 0xFF) shl 8)
            val height = (bytes[14].toInt() and 0xFF) or ((bytes[15].toInt() and 0xFF) shl 8)
            val bpp = bytes[16].toInt() and 0xFF
            val descriptor = bytes[17].toInt() and 0xFF
            val topOrigin = (descriptor and 0x20) != 0
            val rightOrigin = (descriptor and 0x10) != 0
            if (width <= 0 || height <= 0 || width > 12000 || height > 12000) return null
            if (width.toLong() * height.toLong() > MAX_RASTER_PIXELS) return null
            if (imageType !in setOf(2, 3, 10, 11)) return null
            val bytesPerPixel = bpp / 8
            if (bytesPerPixel !in setOf(1, 3, 4)) return null

            val safeMax = maxSide.coerceAtLeast(64)
            val step = max(1, (max(width, height) + safeMax - 1) / safeMax)
            val outW = ((width + step - 1) / step).coerceAtLeast(1)
            val outH = ((height + step - 1) / step).coerceAtLeast(1)
            val pixels = IntArray(outW * outH)

            var pos = 18 + idLen
            val totalPixels = width * height

            fun readPixel(offset: Int): Int = when (bytesPerPixel) {
                1 -> {
                    val v = bytes[offset].toInt() and 0xFF
                    (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
                3 -> {
                    val b = bytes[offset].toInt() and 0xFF
                    val g = bytes[offset + 1].toInt() and 0xFF
                    val r = bytes[offset + 2].toInt() and 0xFF
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                else -> {
                    val b = bytes[offset].toInt() and 0xFF
                    val g = bytes[offset + 1].toInt() and 0xFF
                    val r = bytes[offset + 2].toInt() and 0xFF
                    val a = bytes[offset + 3].toInt() and 0xFF
                    (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }

            fun storeIfSampled(srcIdx: Int, argb: Int) {
                val srcX = srcIdx % width
                val srcY = srcIdx / width
                if (srcX % step != 0 || srcY % step != 0) return
                val dstX = if (rightOrigin) (outW - 1 - srcX / step) else (srcX / step)
                val dstY = if (topOrigin) (srcY / step) else (outH - 1 - srcY / step)
                if (dstX in 0 until outW && dstY in 0 until outH) {
                    pixels[dstY * outW + dstX] = argb
                }
            }

            if (imageType == 2 || imageType == 3) {
                if (pos.toLong() + totalPixels.toLong() * bytesPerPixel > bytes.size.toLong()) return null
                for (i in 0 until totalPixels) {
                    storeIfSampled(i, readPixel(pos))
                    pos += bytesPerPixel
                }
            } else {
                var idx = 0
                while (idx < totalPixels && pos < bytes.size) {
                    val hdr = bytes[pos++].toInt() and 0xFF
                    val count = (hdr and 0x7F) + 1
                    if ((hdr and 0x80) != 0) {
                        if (pos + bytesPerPixel > bytes.size) break
                        val px = readPixel(pos)
                        pos += bytesPerPixel
                        repeat(min(count, totalPixels - idx)) { storeIfSampled(idx++, px) }
                    } else {
                        repeat(min(count, totalPixels - idx)) {
                            if (pos + bytesPerPixel <= bytes.size) {
                                storeIfSampled(idx++, readPixel(pos))
                                pos += bytesPerPixel
                            }
                        }
                    }
                }
            }
            return Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
        }

        /** Pure Kotlin Netpbm decoder (PBM P1/P4, PGM P2/P5, PPM P3/P6, including 16-bit binary samples & downsampling). */
        fun decodePpm(bytes: ByteArray, maxSide: Int = 4096): Bitmap? {
            if (bytes.size < 8 || bytes[0] != 'P'.code.toByte()) return null
            val magic = bytes[1].toInt().toChar()
            if (magic !in '1'..'6') return null

            var idx = 2
            fun nextToken(): String? {
                while (idx < bytes.size) {
                    val b = bytes[idx].toInt() and 0xFF
                    if (b == '#'.code) {
                        while (idx < bytes.size && bytes[idx] != '\n'.code.toByte()) idx++
                    } else if (b <= ' '.code) {
                        idx++
                    } else {
                        break
                    }
                }
                if (idx >= bytes.size) return null
                val start = idx
                while (idx < bytes.size) {
                    val b = bytes[idx].toInt() and 0xFF
                    if (b <= ' '.code || b == '#'.code) break
                    idx++
                }
                return String(bytes, start, idx - start, Charsets.US_ASCII)
            }

            val w = nextToken()?.toIntOrNull() ?: return null
            val h = nextToken()?.toIntOrNull() ?: return null
            if (w <= 0 || h <= 0 || w > 12000 || h > 12000) return null
            if (w.toLong() * h.toLong() > MAX_RASTER_PIXELS) return null
            val maxVal = if (magic == '1' || magic == '4') 1 else (nextToken()?.toIntOrNull() ?: return null)
            if (maxVal <= 0 || maxVal > 65535) return null
            if (idx < bytes.size && (bytes[idx] == ' '.code.toByte() || bytes[idx] == '\n'.code.toByte() ||
                    bytes[idx] == '\r'.code.toByte() || bytes[idx] == '\t'.code.toByte())
            ) {
                idx++
            }

            val safeMax = maxSide.coerceAtLeast(64)
            val step = max(1, (max(w, h) + safeMax - 1) / safeMax)
            val outW = ((w + step - 1) / step).coerceAtLeast(1)
            val outH = ((h + step - 1) / step).coerceAtLeast(1)
            val pixels = IntArray(outW * outH)
            val twoByteBinary = maxVal > 255

            fun readBinarySample(): Int {
                return if (twoByteBinary) {
                    if (idx + 2 > bytes.size) return -1
                    val hi = bytes[idx++].toInt() and 0xFF
                    val lo = bytes[idx++].toInt() and 0xFF
                    ((hi shl 8) or lo) * 255 / maxVal
                } else {
                    if (idx >= bytes.size) return -1
                    (bytes[idx++].toInt() and 0xFF) * 255 / maxVal
                }.coerceIn(0, 255)
            }

            when (magic) {
                '3' -> {
                    for (y in 0 until h) {
                        for (x in 0 until w) {
                            val r = ((nextToken()?.toIntOrNull() ?: 0) * 255 / maxVal).coerceIn(0, 255)
                            val g = ((nextToken()?.toIntOrNull() ?: 0) * 255 / maxVal).coerceIn(0, 255)
                            val b = ((nextToken()?.toIntOrNull() ?: 0) * 255 / maxVal).coerceIn(0, 255)
                            if (x % step == 0 && y % step == 0) {
                                pixels[(y / step) * outW + (x / step)] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                            }
                        }
                    }
                }
                '6' -> {
                    val sampleBytes = if (twoByteBinary) 6 else 3
                    outer@ for (y in 0 until h) {
                        for (x in 0 until w) {
                            if (idx + sampleBytes > bytes.size) break@outer
                            val r = readBinarySample()
                            val g = readBinarySample()
                            val b = readBinarySample()
                            if (x % step == 0 && y % step == 0) {
                                pixels[(y / step) * outW + (x / step)] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                            }
                        }
                    }
                }
                '2' -> {
                    for (y in 0 until h) {
                        for (x in 0 until w) {
                            val v = ((nextToken()?.toIntOrNull() ?: 0) * 255 / maxVal).coerceIn(0, 255)
                            if (x % step == 0 && y % step == 0) {
                                pixels[(y / step) * outW + (x / step)] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                            }
                        }
                    }
                }
                '5' -> {
                    val sampleBytes = if (twoByteBinary) 2 else 1
                    outer@ for (y in 0 until h) {
                        for (x in 0 until w) {
                            if (idx + sampleBytes > bytes.size) break@outer
                            val v = readBinarySample()
                            if (x % step == 0 && y % step == 0) {
                                pixels[(y / step) * outW + (x / step)] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                            }
                        }
                    }
                }
                '1' -> {
                    for (y in 0 until h) {
                        for (x in 0 until w) {
                            val v = if ((nextToken()?.toIntOrNull() ?: 0) == 1) 0 else 255
                            if (x % step == 0 && y % step == 0) {
                                pixels[(y / step) * outW + (x / step)] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                            }
                        }
                    }
                }
                '4' -> {
                    val rowBytes = (w + 7) / 8
                    for (y in 0 until h) {
                        if (y % step != 0) continue
                        for (x in 0 until w step step) {
                            val byteIdx = idx + y * rowBytes + (x / 8)
                            if (byteIdx >= bytes.size) break
                            val bit = (bytes[byteIdx].toInt() ushr (7 - (x % 8))) and 1
                            val v = if (bit == 1) 0 else 255
                            pixels[(y / step) * outW + (x / step)] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                        }
                    }
                }
            }
            return Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
        }
    }
}
