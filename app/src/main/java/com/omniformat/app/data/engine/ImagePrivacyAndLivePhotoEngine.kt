package com.omniformat.app.data.engine

import android.graphics.Bitmap
import androidx.exifinterface.media.ExifInterface
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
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
     * Performs lossless streaming segment-level metadata stripping for JPEG files (removing EXIF,
     * MakerNote, embedded EXIF thumbnail, XMP, non-ICC APP2 `0xE2`, APP11/C2PA `0xEB`, APP12 `0xEC`,
     * IPTC APP13 `0xED`, and COM `0xFE` comments while preserving `ICC_PROFILE\0` and truncating
     * at the primary image's first EOI `0xFF 0xD9` to remove Motion Photo MP4 trailers).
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
        val sameFile = runCatching {
            sourceFile.canonicalPath == outputFile.canonicalPath
        }.getOrDefault(false)
        if (sameFile) return false

        var success = false
        return runCatching {
            val orientation = runCatching {
                ExifInterface(sourceFile.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_UNDEFINED
                )
            }.getOrDefault(ExifInterface.ORIENTATION_UNDEFINED)

            var reachedSos = false
            BufferedInputStream(sourceFile.inputStream(), 64 * 1024).use { input ->
                BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { out ->
                    reachedSos = PrivacyRedactionMath.stripJpegMetadataStream(input, out)
                }
            }
            if (!reachedSos) {
                outputFile.delete()
                return@runCatching false
            }

            if (orientation != ExifInterface.ORIENTATION_UNDEFINED && orientation != ExifInterface.ORIENTATION_NORMAL) {
                runCatching {
                    val cleanExif = ExifInterface(outputFile.absolutePath)
                    cleanExif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                    cleanExif.saveAttributes()
                }
            }
            success = outputFile.exists() && outputFile.length() > 0L
            success
        }.getOrElse {
            outputFile.delete()
            false
        }.also { ok ->
            if (!ok) outputFile.delete()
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
        val sameFile = runCatching {
            sourceFile.canonicalPath == outputFile.canonicalPath
        }.getOrDefault(false)
        if (sameFile) {
            throw ConversionException(ConversionError.SameSourceAndTarget)
        }
        try {
            if (sourceFormat == FileFormat.LIVP) {
                extractFromLivp(sourceFile, targetFormat, outputFile, onProgress)
            } else {
                extractFromMotionPhoto(sourceFile, sourceFormat, targetFormat, outputFile, onProgress)
            }
        } catch (t: Throwable) {
            outputFile.delete()
            throw t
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
            if (videoEntry == null && imageEntry == null) {
                throw ConversionException(ConversionError.EmptyDocument)
            }
            onProgress(0.45f)

            when (targetFormat) {
                FileFormat.MP4 -> {
                    val v = videoEntry ?: throw ConversionException(ConversionError.EmptyDocument)
                    zip.getInputStream(v).use { input ->
                        BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { out ->
                            BoundedStreamReader.copyBounded(input, out, MAX_LIVE_PHOTO_BYTES, "LIVP video")
                            out.flush()
                        }
                    }
                }
                FileFormat.JPG, FileFormat.PNG -> {
                    val img = imageEntry ?: throw ConversionException(ConversionError.EmptyDocument)
                    val raw = zip.getInputStream(img).use {
                        BoundedStreamReader.readBoundedBytes(it, MAX_COVER_IMAGE_BYTES, "LIVP cover")
                    }
                    val bmp = decodeCoverBitmapPreservingOrientation(raw, 0, raw.size)
                        ?: throw ConversionException(ConversionError.CodecFailure("LIVP cover decode failed"))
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
                            val entryLimit = if (entry === imageEntry) MAX_COVER_IMAGE_BYTES else MAX_LIVE_PHOTO_BYTES
                            zos.putNextEntry(ZipEntry(uniqueName))
                            zip.getInputStream(entry).use {
                                BoundedStreamReader.copyBounded(it, zos, entryLimit, "LIVP entry")
                            }
                            zos.closeEntry()
                        }
                        zos.flush()
                    }
                }
                else -> throw ConversionException(
                    ConversionError.UnsupportedConversion(sourceLabel = "LIVP", targetLabel = targetFormat.label)
                )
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
        val fileLength = sourceFile.length()
        if (fileLength < 32L) {
            throw ConversionException(ConversionError.CorruptedFile)
        }
        if (fileLength > MAX_LIVE_PHOTO_BYTES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("128 MB"))
        }
        val isHeic = sourceFormat == FileFormat.HEIC || readPrefixIsHeic(sourceFile)
        val mp4Start = findEmbeddedMp4OffsetStreaming(sourceFile, fileLength, isHeicSource = isHeic)
        if (mp4Start !in 1L until fileLength - 16L) {
            throw ConversionException(ConversionError.EmptyDocument)
        }
        onProgress(0.50f)

        when (targetFormat) {
            FileFormat.MP4 -> {
                BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { out ->
                    copyFileRange(sourceFile, mp4Start, fileLength - mp4Start, out)
                    out.flush()
                }
            }
            FileFormat.JPG -> {
                if (isHeic) {
                    val coverBytes = readBoundedFileRange(sourceFile, 0L, mp4Start, MAX_COVER_IMAGE_BYTES)
                    val bmp = decodeCoverBitmapPreservingOrientation(coverBytes, 0, coverBytes.size)
                        ?: throw ConversionException(ConversionError.CodecFailure("HEIC cover decode failed"))
                    try {
                        BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { out ->
                            if (!bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                                throw ConversionException(ConversionError.CodecFailure("HEIC cover JPG encode failed"))
                            }
                            out.flush()
                        }
                    } finally {
                        bmp.recycle()
                    }
                } else {
                    BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { out ->
                        copyFileRange(sourceFile, 0L, mp4Start, out)
                        out.flush()
                    }
                }
            }
            FileFormat.PNG -> {
                val coverBytes = readBoundedFileRange(sourceFile, 0L, mp4Start, MAX_COVER_IMAGE_BYTES)
                val bmp = decodeCoverBitmapPreservingOrientation(coverBytes, 0, coverBytes.size)
                    ?: throw ConversionException(ConversionError.CodecFailure("Motion photo cover decode failed"))
                try {
                    BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { out ->
                        if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                            throw ConversionException(ConversionError.CodecFailure("Motion photo cover PNG encode failed"))
                        }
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
                    copyFileRange(sourceFile, 0L, mp4Start, zos)
                    zos.closeEntry()

                    zos.putNextEntry(ZipEntry("motion.mp4"))
                    copyFileRange(sourceFile, mp4Start, fileLength - mp4Start, zos)
                    zos.closeEntry()
                    zos.flush()
                }
            }
            else -> throw ConversionException(
                ConversionError.UnsupportedConversion(sourceLabel = "MOTION", targetLabel = targetFormat.label)
            )
        }
        onProgress(0.95f)
    }

    private fun readPrefixIsHeic(sourceFile: File): Boolean {
        val header = ByteArray(12)
        val n = sourceFile.inputStream().use { inp ->
            var off = 0
            while (off < header.size) {
                val r = inp.read(header, off, header.size - off)
                if (r < 0) break
                if (r == 0) continue
                off += r
            }
            off
        }
        return n >= 12 && isHeicHeader(header)
    }

    private fun copyFileRange(sourceFile: File, start: Long, length: Long, output: OutputStream) {
        if (start < 0L || length < 0L) {
            throw ConversionException(ConversionError.InvalidParameters("invalid range"))
        }
        if (length == 0L) return
        RandomAccessFile(sourceFile, "r").use { raf ->
            if (start > raf.length() - length) {
                throw ConversionException(ConversionError.CorruptedFile)
            }
            raf.seek(start)
            val buf = ByteArray(64 * 1024)
            var remaining = length
            while (remaining > 0L) {
                val want = min(buf.size.toLong(), remaining).toInt()
                val read = raf.read(buf, 0, want)
                if (read < 0) throw ConversionException(ConversionError.CorruptedFile, EOFException("Unexpected EOF"))
                if (read == 0) continue
                output.write(buf, 0, read)
                remaining -= read.toLong()
            }
        }
    }

    private fun readBoundedFileRange(sourceFile: File, start: Long, length: Long, maxBytes: Long): ByteArray {
        if (start < 0L || length < 1L) {
            throw ConversionException(ConversionError.CorruptedFile)
        }
        if (length > maxBytes) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("${maxBytes / (1024L * 1024L)} MB"))
        }
        return RandomAccessFile(sourceFile, "r").use { raf ->
            if (start > raf.length() - length) {
                throw ConversionException(ConversionError.CorruptedFile)
            }
            raf.seek(start)
            val rangeStream = object : InputStream() {
                private var remaining = length
                override fun read(): Int {
                    if (remaining <= 0L) return -1
                    val b = raf.read()
                    if (b >= 0) remaining--
                    return b
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (remaining <= 0L) return -1
                    val want = min(len.toLong(), remaining).toInt()
                    val n = raf.read(b, off, want)
                    if (n > 0) remaining -= n.toLong()
                    return n
                }
            }
            BoundedStreamReader.readBoundedBytes(rangeStream, maxBytes, "MotionPhoto cover")
        }
    }

    internal fun findEmbeddedMp4OffsetStreaming(
        sourceFile: File,
        fileLength: Long = sourceFile.length(),
        isHeicSource: Boolean = false
    ): Long {
        if (fileLength < 32L) return -1L
        RandomAccessFile(sourceFile, "r").use { raf ->
            val headerLen = min(fileLength, 256L * 1024L).toInt()
            val headerBytes = ByteArray(headerLen)
            raf.readFully(headerBytes)
            val isHeic = isHeicSource || isHeicHeader(headerBytes)
            val headerWindow = String(headerBytes, Charsets.ISO_8859_1)

            fun isFtypBoxAtRaf(boxStart: Long, requireVideoBrand: Boolean): Boolean {
                if (boxStart <= 0L || boxStart + 12L > fileLength) return false
                val boxHdr = ByteArray(12)
                raf.seek(boxStart)
                raf.readFully(boxHdr)
                return isFtypBoxAt(boxHdr, 0, requireVideoBrand = requireVideoBrand)
            }

            // 1. Android Motion Photo v1: XMP GCamera:MicroVideoOffset
            val v1Match = Regex("MicroVideoOffset=\"(\\d+)\"").find(headerWindow)
            if (v1Match != null) {
                val offsetFromEnd = v1Match.groupValues[1].toLongOrNull()
                if (offsetFromEnd != null && offsetFromEnd in 16L until fileLength) {
                    val candidate = fileLength - offsetFromEnd
                    if (candidate > 0L && isFtypBoxAtRaf(candidate, requireVideoBrand = isHeic)) {
                        return candidate
                    }
                }
            }

            // 2. Android Motion Photo v2: XMP Container:Directory Item with video/mp4 or video/quicktime and Item:Length
            val v2ItemRegex = Regex(
                """<[^>]*Item\b[^>]*(?:Mime="video/(?:mp4|quicktime)"[^>]*Length="(\d+)"|Length="(\d+)"[^>]*Mime="video/(?:mp4|quicktime)")""",
                RegexOption.IGNORE_CASE
            )
            val v2Match = v2ItemRegex.find(headerWindow)
            if (v2Match != null) {
                val lengthVal = (v2Match.groupValues[1].ifEmpty { v2Match.groupValues[2] }).toLongOrNull()
                if (lengthVal != null && lengthVal in 16L until fileLength) {
                    val candidate = fileLength - lengthVal
                    if (candidate > 0L && isFtypBoxAtRaf(candidate, requireVideoBrand = isHeic)) {
                        return candidate
                    }
                }
            }

            // 3. Safe streaming fallback with 64 KB overlapping window
            val scanStart: Long = if (isHeic) {
                val firstBoxSize = readBeInt(headerBytes, 0).toLong().coerceIn(16L, fileLength - 12L)
                firstBoxSize + 4L
            } else {
                findJpegEoiEndStreaming(raf, fileLength).coerceAtLeast(4L)
            }

            val scanBuf = ByteArray(64 * 1024)
            var fileOffset = (scanStart - 4L).coerceAtLeast(0L)
            raf.seek(fileOffset)
            var carry = 0
            while (fileOffset < fileLength) {
                val read = raf.read(scanBuf, carry, scanBuf.size - carry)
                if (read < 0) break
                if (read == 0) continue
                val total = carry + read
                val baseOffset = fileOffset - carry
                val maxBoxStartIdx = total - 12
                val minBoxStartIdx = max(0L, scanStart - 4L - baseOffset).toInt()
                var k = minBoxStartIdx
                while (k <= maxBoxStartIdx) {
                    val boxStart = baseOffset + k.toLong()
                    if (boxStart > 0L &&
                        scanBuf[k + 4] == 'f'.code.toByte() &&
                        scanBuf[k + 5] == 't'.code.toByte() &&
                        scanBuf[k + 6] == 'y'.code.toByte() &&
                        scanBuf[k + 7] == 'p'.code.toByte() &&
                        isFtypBoxAt(scanBuf, k, requireVideoBrand = isHeic)
                    ) {
                        return boxStart
                    }
                    k++
                }
                fileOffset += read.toLong()
                if (fileOffset >= fileLength) break
                val keep = min(15, total)
                System.arraycopy(scanBuf, total - keep, scanBuf, 0, keep)
                carry = keep
            }
            return -1L
        }
    }

    private fun findJpegEoiEndStreaming(raf: RandomAccessFile, fileLength: Long): Long {
        if (fileLength < 4L) return 4L
        raf.seek(0L)
        val input = BufferedInputStream(object : InputStream() {
            override fun read(): Int = raf.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int = raf.read(b, off, len)
        }, 64 * 1024)
        var pos = 0L
        fun readByte(): Int {
            val v = input.read()
            if (v >= 0) pos++
            return v
        }
        fun skipBytesExact(count: Long): Boolean {
            var rem = count
            val buf = ByteArray(16 * 1024)
            while (rem > 0L) {
                val n = input.read(buf, 0, min(buf.size.toLong(), rem).toInt())
                if (n < 0) return false
                if (n == 0) continue
                pos += n.toLong()
                rem -= n.toLong()
            }
            return true
        }

        if (readByte() != 0xFF || readByte() != 0xD8) return 4L
        var parsedCleanly = true
        while (pos + 1L < fileLength) {
            val prefix = readByte()
            if (prefix != 0xFF) {
                parsedCleanly = false
                break
            }
            var marker = readByte()
            while (marker == 0xFF) marker = readByte()
            if (marker < 0) break
            if (marker == 0xD9) return pos
            if (marker == 0x01 || marker in 0xD0..0xD8) continue
            val lenHi = readByte()
            val lenLo = readByte()
            if (lenHi < 0 || lenLo < 0) {
                parsedCleanly = false
                break
            }
            val segLen = (lenHi shl 8) or lenLo
            if (segLen < 2 || pos - 2L + segLen.toLong() > fileLength) {
                parsedCleanly = false
                break
            }
            if (!skipBytesExact((segLen - 2).toLong())) {
                parsedCleanly = false
                break
            }
            if (marker == 0xDA) {
                val buf = ByteArray(64 * 1024)
                var prevWasFf = false
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    var i = 0
                    while (i < read) {
                        val cur = buf[i].toInt() and 0xFF
                        if (prevWasFf) {
                            when (cur) {
                                0xD9 -> return pos + i.toLong() + 1L
                                0xFF -> {
                                    i++
                                    continue
                                }
                                else -> {
                                    prevWasFf = false
                                    i++
                                    continue
                                }
                            }
                        }
                        if (cur == 0xFF) {
                            if (i + 1 < read) {
                                val next = buf[i + 1].toInt() and 0xFF
                                if (next == 0xD9) return pos + i.toLong() + 2L
                                if (next == 0x00 || next in 0xD0..0xD7) {
                                    i += 2
                                    continue
                                }
                                i++
                            } else {
                                prevWasFf = true
                                i++
                            }
                        } else {
                            i++
                        }
                    }
                    pos += read.toLong()
                }
                break
            }
        }
        if (!parsedCleanly) {
            raf.seek(2L)
            var chunkStart = 2L
            val buf = ByteArray(64 * 1024)
            var carry = 0
            while (chunkStart < fileLength) {
                val n = raf.read(buf, carry, buf.size - carry)
                if (n < 0) break
                if (n == 0) continue
                val total = carry + n
                var j = 0
                while (j + 1 < total) {
                    val absPos = chunkStart - carry + j.toLong()
                    if (buf[j] == 0xFF.toByte() && buf[j + 1] == 0xD9.toByte() && absPos + 14L < fileLength) {
                        return absPos + 2L
                    }
                    j++
                }
                if (total > 0) {
                    buf[0] = buf[total - 1]
                    carry = 1
                }
                chunkStart += n.toLong()
            }
        }
        return 4L
    }

    private fun decodeCoverBitmapPreservingOrientation(bytes: ByteArray, offset: Int, length: Int): Bitmap? {
        val slice = if (offset == 0 && length == bytes.size) bytes else bytes.copyOfRange(offset, offset + length)
        return SafeBitmapDecoder.decodeBoundedWithImageDecoder(slice, maxSidePx = 4096)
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
        private const val MAX_COVER_IMAGE_BYTES = 32L * 1024L * 1024L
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
        fun decodePpm(
            bytes: ByteArray,
            maxSide: Int = 4096,
            coroutineContext: CoroutineContext? = null
        ): Bitmap? {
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

            var processedPixels = 0L
            when (magic) {
                '3' -> {
                    outer@ for (y in 0 until h) {
                        for (x in 0 until w) {
                            if ((processedPixels++ and 0x0FFFL) == 0L) {
                                coroutineContext?.ensureActive()
                            }
                            val rTok = nextToken() ?: break@outer
                            val gTok = nextToken() ?: break@outer
                            val bTok = nextToken() ?: break@outer
                            val r = ((rTok.toIntOrNull() ?: 0) * 255 / maxVal).coerceIn(0, 255)
                            val g = ((gTok.toIntOrNull() ?: 0) * 255 / maxVal).coerceIn(0, 255)
                            val b = ((bTok.toIntOrNull() ?: 0) * 255 / maxVal).coerceIn(0, 255)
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
                            if ((processedPixels++ and 0x0FFFL) == 0L) {
                                coroutineContext?.ensureActive()
                            }
                            if (idx + sampleBytes > bytes.size) break@outer
                            val r = readBinarySample()
                            val g = readBinarySample()
                            val b = readBinarySample()
                            if (r < 0 || g < 0 || b < 0) break@outer
                            if (x % step == 0 && y % step == 0) {
                                pixels[(y / step) * outW + (x / step)] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                            }
                        }
                    }
                }
                '2' -> {
                    outer@ for (y in 0 until h) {
                        for (x in 0 until w) {
                            if ((processedPixels++ and 0x0FFFL) == 0L) {
                                coroutineContext?.ensureActive()
                            }
                            val vTok = nextToken() ?: break@outer
                            val v = ((vTok.toIntOrNull() ?: 0) * 255 / maxVal).coerceIn(0, 255)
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
                            if ((processedPixels++ and 0x0FFFL) == 0L) {
                                coroutineContext?.ensureActive()
                            }
                            if (idx + sampleBytes > bytes.size) break@outer
                            val v = readBinarySample()
                            if (v < 0) break@outer
                            if (x % step == 0 && y % step == 0) {
                                pixels[(y / step) * outW + (x / step)] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                            }
                        }
                    }
                }
                '1' -> {
                    outer@ for (y in 0 until h) {
                        for (x in 0 until w) {
                            if ((processedPixels++ and 0x0FFFL) == 0L) {
                                coroutineContext?.ensureActive()
                            }
                            val vTok = nextToken() ?: break@outer
                            val v = if ((vTok.toIntOrNull() ?: 0) == 1) 0 else 255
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
