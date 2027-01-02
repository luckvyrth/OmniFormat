package com.omniformat.app.data.io

import com.omniformat.app.data.engine.Ole2CompoundFile
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream

/**
 * Sniffs the true [FileFormat] of a staged file using magic bytes first,
 * falling back to MIME type and filename extension (inspired by Filee's format detection).
 */
object FormatSniffer {

    fun detect(
        file: File,
        displayName: String,
        mimeType: String?
    ): FileFormat? {
        val lowerName = displayName.trim().lowercase()
        val ext = when {
            lowerName.endsWith(".tar.gz") -> "tar.gz"
            lowerName.endsWith(".tar.bz2") -> "tar.bz2"
            lowerName.endsWith(".tar.xz") -> "tar.xz"
            else -> displayName.substringAfterLast('.', missingDelimiterValue = "")
        }
        val extFormat = FileFormat.fromExtension(ext)
        val mimeFormat = FileFormat.fromMimeType(mimeType)

        // Plain-text / subtitle / structured-data extensions should never be hijacked by
        // ambiguous 2-byte binary sync signatures or generic "text/plain" MIME types.
        // Binary document containers (PDF, OLE2, ZIP-based docs like DOCX/OFD/EPUB/ODT/CBZ) must
        // always undergo real magic/container inspection.
        if (extFormat != null &&
            extFormat != FileFormat.PDF &&
            extFormat !in LEGACY_OFFICE_FORMATS &&
            extFormat !in ZIP_CONTAINER_FORMATS &&
            extFormat.category in TEXT_OR_DATA_CATEGORIES
        ) {
            return extFormat
        }

        val header = readHeaderBytes(file, 512)
        if (header.startsWithBytes(OLE2_MAGIC)) {
            detectOle2OfficeFormat(file, extFormat, mimeFormat)?.let { return it }
        }
        detectFromMagic(header)?.let { magicFormat ->
            // `.doc` / `.xls` / `.ppt` downloaded from web/WeChat are often RTF, HTML, MHTML, CSV, or misnamed OOXML.
            if (extFormat in LEGACY_OFFICE_FORMATS || mimeFormat in LEGACY_OFFICE_FORMATS) {
                val hint = if (extFormat in LEGACY_OFFICE_FORMATS) extFormat else mimeFormat
                if (magicFormat in DOC_WRAPPED_FORMATS || (hint == FileFormat.XLS && magicFormat.category == MediaCategory.DATA)) {
                    return hint
                }
            }
            // ASF containers host both .wmv and .wma with identical GUID magic; honor audio hint.
            if (magicFormat == FileFormat.WMV && (extFormat == FileFormat.WMA || mimeFormat == FileFormat.WMA)) {
                return FileFormat.WMA
            }
            // Ogg containers host audio (.ogg/.opus) and video (.ogv); honor explicit .ogv video hint.
            if (magicFormat == FileFormat.OGG && (extFormat == FileFormat.OGV || mimeFormat == FileFormat.OGV)) {
                return FileFormat.OGV
            }
            // M4A files recorded on Android frequently use "isom"/"mp42" ftyp brands; preserve .m4a audio identity.
            if (magicFormat == FileFormat.MP4 && (extFormat == FileFormat.M4A || mimeFormat == FileFormat.M4A)) {
                return FileFormat.M4A
            }
            // GZIP header (1F 8B): inspect inner tar ustar signature or extension hint for .tar.gz / .tgz.
            if (magicFormat == FileFormat.GZ) {
                if (extFormat == FileFormat.TGZ || mimeFormat == FileFormat.TGZ || isGzippedTar(file)) {
                    return FileFormat.TGZ
                }
                return FileFormat.GZ
            }
            if (magicFormat == FileFormat.BZ2) {
                if (extFormat == FileFormat.TBZ2 || mimeFormat == FileFormat.TBZ2 || isBzip2Tar(file)) {
                    return FileFormat.TBZ2
                }
                return FileFormat.BZ2
            }
            if (magicFormat == FileFormat.XZ) {
                if (extFormat == FileFormat.TXZ || mimeFormat == FileFormat.TXZ || isXzTar(file)) {
                    return FileFormat.TXZ
                }
                return FileFormat.XZ
            }
            // If an explicit extension or PNG chunk walk identifies an APNG whose acTL sits past 512B, preserve APNG.
            if (magicFormat == FileFormat.PNG && (extFormat == FileFormat.APNG || isApngFile(file))) {
                return FileFormat.APNG
            }
            // XML container can specialize to SVG / TTML by explicit extension if tag appeared deeper.
            if (magicFormat == FileFormat.XML && (extFormat == FileFormat.SVG || extFormat == FileFormat.TTML)) {
                return extFormat
            }
            if (magicFormat == FileFormat.ZIP) {
                return inspectZipContainer(file, extFormat)
            }
            // TrueType-flavored OpenType fonts legitimately use `.otf` extension with `00 01 00 00` sfnt header.
            if (magicFormat == FileFormat.TTF && (extFormat == FileFormat.OTF || mimeFormat == FileFormat.OTF)) {
                return FileFormat.OTF
            }
            // Prefer trustworthy container magic unless it's a weak audio-frame sync.
            if (magicFormat != FileFormat.MP3 && magicFormat != FileFormat.AAC && magicFormat != FileFormat.AC3) {
                return magicFormat
            }
            if (extFormat == null || extFormat.category == MediaCategory.AUDIO) {
                return magicFormat
            }
        }
        if (mimeFormat == FileFormat.TXT && extFormat != null && extFormat !in ZIP_CONTAINER_FORMATS) {
            return extFormat
        }
        val fallback = mimeFormat ?: extFormat
        // Strict binary ZIP containers (DOCX/EPUB/OFD/ODT/CBZ/LIVP) with non-empty non-ZIP bytes must not pass on extension alone.
        if (fallback in ZIP_CONTAINER_FORMATS && header.size >= 4) {
            return null
        }
        return fallback
    }

    internal fun detectFromMagic(bytes: ByteArray): FileFormat? {
        if (bytes.size < 4) return null

        // UTF-16 BOM (FF FE / FE FF) looks identical to an MPEG frame sync; never treat as audio.
        if ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) ||
            (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())
        ) {
            return null
        }

        // 7Z: 37 7A BC AF 27 1C
        if (bytes.size >= 6 && bytes[0] == 0x37.toByte() && bytes[1] == 0x7A.toByte() &&
            bytes[2] == 0xBC.toByte() && bytes[3] == 0xAF.toByte() &&
            bytes[4] == 0x27.toByte() && bytes[5] == 0x1C.toByte()
        ) {
            return FileFormat.SEVEN_Z
        }

        // RAR: 52 61 72 21 1A 07
        if (bytes.size >= 6 && bytes[0] == 0x52.toByte() && bytes[1] == 0x61.toByte() &&
            bytes[2] == 0x72.toByte() && bytes[3] == 0x21.toByte() &&
            bytes[4] == 0x1A.toByte() && bytes[5] == 0x07.toByte()
        ) {
            return FileFormat.RAR
        }

        // BZip2: BZh
        if (bytes.startsWithAscii("BZh")) {
            return FileFormat.BZ2
        }

        // XZ: FD 37 7A 58 5A 00
        if (bytes.size >= 6 && bytes[0] == 0xFD.toByte() && bytes[1] == 0x37.toByte() &&
            bytes[2] == 0x7A.toByte() && bytes[3] == 0x58.toByte() &&
            bytes[4] == 0x5A.toByte() && bytes[5] == 0x00.toByte()
        ) {
            return FileFormat.XZ
        }

        // JPEG: FF D8 FF
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return FileFormat.JPG
        }

        // PNG / APNG: 89 50 4E 47 0D 0A 1A 0A (check acTL chunk before IDAT for APNG)
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) {
            val ascii = String(bytes, Charsets.ISO_8859_1)
            val actlIdx = ascii.indexOf("acTL")
            val idatIdx = ascii.indexOf("IDAT")
            return if (actlIdx in 8 until (if (idatIdx >= 0) idatIdx else bytes.size)) {
                FileFormat.APNG
            } else {
                FileFormat.PNG
            }
        }

        // GIF: GIF87a / GIF89a
        if (bytes.startsWithAscii("GIF87a") || bytes.startsWithAscii("GIF89a")) {
            return FileFormat.GIF
        }

        // PSD / PSB: "8BPS" + version 1 or 2
        if (bytes.size >= 6 && bytes.startsWithAscii("8BPS") && bytes[4] == 0.toByte() &&
            (bytes[5] == 1.toByte() || bytes[5] == 2.toByte())
        ) {
            return FileFormat.PSD
        }

        // TIFF: II*\0 (LE) or MM\0* (BE)
        if ((bytes[0] == 0x49.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x2A.toByte() && bytes[3] == 0x00.toByte()) ||
            (bytes[0] == 0x4D.toByte() && bytes[1] == 0x4D.toByte() && bytes[2] == 0x00.toByte() && bytes[3] == 0x2A.toByte())
        ) {
            return FileFormat.TIFF
        }

        // ICO: 00 00 01 00 + image count 1..64
        if (bytes.size >= 16 &&
            bytes[0] == 0.toByte() && bytes[1] == 0.toByte() &&
            bytes[2] == 1.toByte() && bytes[3] == 0.toByte()
        ) {
            val count = (bytes[4].toInt() and 0xFF) or ((bytes[5].toInt() and 0xFF) shl 8)
            if (count in 1..64 && bytes[9] == 0.toByte()) {
                return FileFormat.ICO
            }
        }

        // BMP: 'BM' + declared file size (> 18) + known DIB header size (12/40/52/56/64/108/124)
        if (bytes.size >= 18 && bytes[0] == 0x42.toByte() && bytes[1] == 0x4D.toByte()) {
            val fileSize = leInt(bytes, 2)
            val dibSize = leInt(bytes, 14)
            if (fileSize > 18 && dibSize in BMP_DIB_HEADER_SIZES) {
                return FileFormat.BMP
            }
        }

        // PDF: %PDF-
        if (bytes.startsWithAscii("%PDF-")) {
            return FileFormat.PDF
        }

        // Fonts: WOFF ('wOFF'), WOFF2 ('wOF2'), OpenType CFF ('OTTO'), TrueType Collection ('ttcf'), TrueType SFNT
        if (bytes.startsWithAscii("wOFF")) {
            return FileFormat.WOFF
        }
        if (bytes.startsWithAscii("wOF2")) {
            return FileFormat.WOFF2
        }
        if (bytes.startsWithAscii("OTTO") && bytes.size >= 12) {
            return FileFormat.OTF
        }
        if (bytes.startsWithAscii("ttcf") && bytes.size >= 12) {
            return FileFormat.TTC
        }
        if (bytes.size >= 12 &&
            ((bytes[0] == 0x00.toByte() && bytes[1] == 0x01.toByte() &&
                bytes[2] == 0x00.toByte() && bytes[3] == 0x00.toByte()) ||
                bytes.startsWithAscii("true"))
        ) {
            val numTables = ((bytes[4].toInt() and 0xFF) shl 8) or (bytes[5].toInt() and 0xFF)
            val searchRange = ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF)
            val rangeShift = ((bytes[10].toInt() and 0xFF) shl 8) or (bytes[11].toInt() and 0xFF)
            if (numTables in 1..256) {
                val maxPow2 = Integer.highestOneBit(numTables)
                if (searchRange == maxPow2 * 16 && rangeShift == numTables * 16 - searchRange) {
                    return FileFormat.TTF
                }
            }
        }

        // FLAC: fLaC
        if (bytes.startsWithAscii("fLaC")) {
            return FileFormat.FLAC
        }

        // Monkey's Audio (APE): "MAC "
        if (bytes.startsWithAscii("MAC ")) {
            return FileFormat.APE
        }

        // WavPack (WV): "wvpk"
        if (bytes.startsWithAscii("wvpk")) {
            return FileFormat.WV
        }

        // True Audio (TTA): "TTA1" / "TTA2"
        if (bytes.startsWithAscii("TTA1") || bytes.startsWithAscii("TTA2")) {
            return FileFormat.TTA
        }

        // AMR: #!AMR\n or #!AMR-WB\n
        if (bytes.startsWithAscii("#!AMR")) {
            return FileFormat.AMR
        }

        // OGG / OPUS / OGV: OggS (OpusHead -> OPUS, \x80theora -> OGV, else OGG)
        if (bytes.startsWithAscii("OggS")) {
            val ascii = String(bytes, Charsets.ISO_8859_1)
            return when {
                ascii.contains("OpusHead") -> FileFormat.OPUS
                ascii.contains("theora") -> FileFormat.OGV
                else -> FileFormat.OGG
            }
        }

        // DVD / MPEG-PS (VOB / MPG): 00 00 01 BA pack start code
        if (bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
            bytes[2] == 0x01.toByte() && bytes[3] == 0xBA.toByte()
        ) {
            return FileFormat.VOB
        }

        // FLV: FLV\x01
        if (bytes[0] == 0x46.toByte() && bytes[1] == 0x4C.toByte() &&
            bytes[2] == 0x56.toByte() && bytes[3] == 0x01.toByte()
        ) {
            return FileFormat.FLV
        }

        // ASF (WMV / WMA): 30 26 B2 75 8E 66 CF 11 A6 D9 00 AA 00 62 CE 6C
        if (bytes.size >= 16 && bytes.startsWithBytes(ASF_GUID)) {
            return FileFormat.WMV
        }

        // IFF / AIFF: FORM....AIFF or FORM....AIFC
        if (bytes.size >= 12 && bytes.startsWithAscii("FORM")) {
            val formType = String(bytes, 8, 4, Charsets.US_ASCII)
            if (formType == "AIFF" || formType == "AIFC") {
                return FileFormat.AIFF
            }
        }

        // RIFF containers: WEBP / WAV / AVI
        if (bytes.size >= 12 && bytes.startsWithAscii("RIFF")) {
            val subType = String(bytes, 8, 4, Charsets.US_ASCII)
            return when (subType) {
                "WEBP" -> FileFormat.WEBP
                "WAVE" -> FileFormat.WAV
                "AVI " -> FileFormat.AVI
                else -> null
            }
        }

        // ISO Base Media File Format (ftyp): HEIC / AVIF / M4A / MOV / 3GP / MP4
        if (bytes.size >= 12 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp") {
            val majorBrand = String(bytes, 8, 4, Charsets.US_ASCII).lowercase()
            val declaredBoxSize = ((bytes[0].toInt() and 0xFF) shl 24) or
                ((bytes[1].toInt() and 0xFF) shl 16) or
                ((bytes[2].toInt() and 0xFF) shl 8) or
                (bytes[3].toInt() and 0xFF)
            val ftypEnd = if (declaredBoxSize in 16..bytes.size) declaredBoxSize else bytes.size
            val compatBrands = buildSet {
                var pos = 16
                while (pos + 4 <= ftypEnd) {
                    add(String(bytes, pos, 4, Charsets.US_ASCII).lowercase())
                    pos += 4
                }
            }
            return when {
                majorBrand == "avif" || majorBrand == "avis" -> FileFormat.AVIF
                majorBrand in setOf("heic", "heix", "hevc", "hevx") -> FileFormat.HEIC
                majorBrand == "mif1" || majorBrand == "msf1" -> {
                    if ("avif" in compatBrands || "avis" in compatBrands) FileFormat.AVIF else FileFormat.HEIC
                }
                majorBrand in setOf("m4a ", "m4b ", "m4p ") -> FileFormat.M4A
                majorBrand == "qt  " -> FileFormat.MOV
                majorBrand.startsWith("3gp") || majorBrand.startsWith("3g2") -> FileFormat.THREE_GP
                majorBrand in setOf("mp41", "mp42", "isom", "iso2", "iso4", "iso5", "iso6", "avc1", "mmp4", "m4v ", "mp4v", "dash") -> FileFormat.MP4
                else -> null
            }
        }

        // Matroska / WebM: 1A 45 DF A3
        if (bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() &&
            bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()
        ) {
            val ascii = String(bytes, Charsets.ISO_8859_1).lowercase()
            return if (ascii.contains("webm")) FileFormat.WEBM else FileFormat.MKV
        }

        // GZIP: 1F 8B 08 (or 1F 8B)
        if (bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()) {
            return FileFormat.GZ
        }

        // ZIP: PK\x03\x04 or empty archive PK\x05\x06
        if (bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            ((bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()))
        ) {
            return FileFormat.ZIP
        }

        // POSIX TAR: "ustar" at offset 257
        if (bytes.size >= 263 && String(bytes, 257, 5, Charsets.US_ASCII) == "ustar") {
            return FileFormat.TAR
        }

        // MPEG-TS: sync byte 0x47 every 188 bytes
        if (bytes.size >= 377 &&
            bytes[0] == 0x47.toByte() && bytes[188] == 0x47.toByte() && bytes[376] == 0x47.toByte()
        ) {
            return FileFormat.TS
        }

        // AC-3 syncword: 0B 77 (verify valid sample rate bits fscod != 3)
        if (bytes.size >= 6 && bytes[0] == 0x0B.toByte() && bytes[1] == 0x77.toByte() &&
            ((bytes[4].toInt() and 0xC0) ushr 6) != 3
        ) {
            return FileFormat.AC3
        }

        // AAC in ADTS: 12-bit sync 0xFFF and layer bits 00 (MP3 frames use layer bits 01..11)
        if (bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xF6) == 0xF0) {
            return FileFormat.AAC
        }

        // MP3: ID3 tag or MPEG audio frame sync
        if (bytes.startsWithAscii("ID3") ||
            (bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xE0) == 0xE0)
        ) {
            return FileFormat.MP3
        }

        // Portable AnyMap (PBM/PGM/PPM): P1..P6 followed by whitespace
        if (bytes.size >= 3 && bytes[0] == 'P'.code.toByte() &&
            bytes[1] in '1'.code.toByte()..'6'.code.toByte() &&
            (bytes[2] == ' '.code.toByte() || bytes[2] == '\n'.code.toByte() || bytes[2] == '\r'.code.toByte() || bytes[2] == '\t'.code.toByte())
        ) {
            return FileFormat.PPM
        }

        // Structured text sniffing (SVG / HTML / TTML / XML / VTT / ASS / VCF / ICS / RTF / FB2 / EML / MHTML)
        val textHead = String(bytes, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n').lowercase()
        if (textHead.startsWith("{\\rtf")) {
            return FileFormat.RTF
        }
        if (SVG_ROOT_TAG_REGEX.containsMatchIn(textHead) &&
            (textHead.startsWith("<svg") || textHead.startsWith("<?xml"))
        ) {
            return FileFormat.SVG
        }
        if (textHead.contains("<fictionbook")) {
            return FileFormat.FB2
        }
        if (textHead.startsWith("<!doctype html") || textHead.startsWith("<html")) {
            return FileFormat.HTML
        }
        if (TTML_ROOT_TAG_REGEX.containsMatchIn(textHead) &&
            (textHead.startsWith("<tt") || textHead.startsWith("<?xml"))
        ) {
            return FileFormat.TTML
        }
        if (textHead.startsWith("<?xml")) {
            return FileFormat.XML
        }
        if (textHead.startsWith("webvtt")) {
            return FileFormat.VTT
        }
        if (textHead.startsWith("[script info]")) {
            return FileFormat.ASS
        }
        if (textHead.startsWith("begin:vcard")) {
            return FileFormat.VCF
        }
        if (textHead.startsWith("begin:vcalendar")) {
            return FileFormat.ICS
        }
        if (textHead.contains("multipart/related") &&
            (textHead.contains("mime-version:") || textHead.contains("snapshot-content-location:"))
        ) {
            return FileFormat.MHTML
        }
        if (textHead.contains("mime-version:") && textHead.contains("from:") && textHead.contains("subject:")) {
            return FileFormat.EML
        }

        return null
    }

    private fun isGzippedTar(file: File): Boolean = runCatching {
        if (!file.exists() || file.length() < 32L) return false
        GZIPInputStream(file.inputStream().buffered()).use(::hasInnerUstarHeader)
    }.getOrDefault(false)

    private fun isBzip2Tar(file: File): Boolean = runCatching {
        if (!file.exists() || file.length() < 32L) return false
        BZip2CompressorInputStream(file.inputStream().buffered()).use(::hasInnerUstarHeader)
    }.getOrDefault(false)

    private fun isXzTar(file: File): Boolean = runCatching {
        if (!file.exists() || file.length() < 32L) return false
        XZCompressorInputStream(file.inputStream().buffered(), false, MAX_XZ_MEMORY_LIMIT_KB)
            .use(::hasInnerUstarHeader)
    }.getOrDefault(false)

    private fun hasInnerUstarHeader(stream: InputStream): Boolean {
        val buf = ByteArray(265)
        var total = 0
        while (total < buf.size) {
            val read = stream.read(buf, total, buf.size - total)
            if (read <= 0) break
            total += read
        }
        return total >= 263 && String(buf, 257, 5, Charsets.US_ASCII) == "ustar"
    }

    /** Walks PNG chunk headers (8B per chunk) to detect APNG even when large iCCP/eXIf chunks precede acTL. */
    private fun isApngFile(file: File): Boolean = runCatching {
        if (!file.exists() || file.length() < 33L) return false
        RandomAccessFile(file, "r").use { raf ->
            val fileLen = raf.length()
            raf.seek(8L)
            val chunkHeader = ByteArray(8)
            repeat(64) {
                if (raf.filePointer + 8L > fileLen) return false
                raf.readFully(chunkHeader)
                val chunkLen = (((chunkHeader[0].toInt() and 0xFF).toLong() shl 24) or
                    ((chunkHeader[1].toInt() and 0xFF).toLong() shl 16) or
                    ((chunkHeader[2].toInt() and 0xFF).toLong() shl 8) or
                    (chunkHeader[3].toInt() and 0xFF).toLong())
                val type = String(chunkHeader, 4, 4, Charsets.US_ASCII)
                when (type) {
                    "acTL" -> return true
                    "IDAT", "IEND" -> return false
                }
                val nextPos = raf.filePointer + chunkLen + 4L
                if (chunkLen < 0L || nextPos > fileLen) return false
                raf.seek(nextPos)
            }
            false
        }
    }.getOrDefault(false)

    private fun readHeaderBytes(file: File, maxBytes: Int): ByteArray {
        if (!file.exists() || file.length() == 0L) return ByteArray(0)
        val buffer = ByteArray(maxBytes)
        val read = file.inputStream().use { it.read(buffer) }
        return if (read > 0) buffer.copyOf(read) else ByteArray(0)
    }

    private fun leInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun ByteArray.startsWithAscii(prefix: String): Boolean {
        if (size < prefix.length) return false
        for (i in prefix.indices) {
            if (this[i] != prefix[i].code.toByte()) return false
        }
        return true
    }

    private fun ByteArray.startsWithBytes(prefix: ByteArray): Boolean {
        if (size < prefix.size) return false
        for (i in prefix.indices) {
            if (this[i] != prefix[i]) return false
        }
        return true
    }

    private fun inspectZipContainer(file: File, extFormat: FileFormat?): FileFormat {
        val detected = runCatching {
            java.util.zip.ZipFile(file).use { zip ->
                val mimeText = zip.getEntry("mimetype")?.let { entry ->
                    zip.getInputStream(entry).use { stream ->
                        val buf = ByteArray(128)
                        val read = stream.read(buf)
                        if (read > 0) String(buf, 0, read, Charsets.US_ASCII).trim().lowercase() else ""
                    }
                }
                when {
                    zip.getEntry("OFD.xml") != null -> FileFormat.OFD
                    zip.getEntry("word/document.xml") != null -> FileFormat.DOCX
                    zip.getEntry("xl/workbook.xml") != null -> FileFormat.XLSX
                    zip.getEntry("ppt/presentation.xml") != null -> FileFormat.PPTX
                    mimeText?.contains("application/epub+zip") == true -> FileFormat.EPUB
                    mimeText?.contains("opendocument.text") == true -> FileFormat.ODT
                    mimeText?.contains("opendocument.spreadsheet") == true -> FileFormat.ODS
                    mimeText?.contains("opendocument.presentation") == true -> FileFormat.ODP
                    zip.getEntry("META-INF/container.xml") != null && extFormat == FileFormat.EPUB -> FileFormat.EPUB
                    zip.entries().asSequence().any { it.name.equals("OFD.xml", ignoreCase = true) } -> FileFormat.OFD
                    else -> null
                }
            }
        }.getOrNull()
        if (detected != null) return detected
        return if (extFormat in ZIP_CONTAINER_FORMATS) {
            extFormat!!
        } else {
            FileFormat.ZIP
        }
    }

    private val ZIP_CONTAINER_FORMATS = setOf(
        FileFormat.DOCX, FileFormat.XLSX, FileFormat.PPTX,
        FileFormat.OFD, FileFormat.EPUB, FileFormat.CBZ,
        FileFormat.ODT, FileFormat.ODS, FileFormat.ODP,
        FileFormat.LIVP
    )

    private val TEXT_OR_DATA_CATEGORIES = setOf(
        MediaCategory.DOCUMENT,
        MediaCategory.SUBTITLE,
        MediaCategory.DATA
    )

    private val BMP_DIB_HEADER_SIZES = setOf(12, 40, 52, 56, 64, 108, 124)
    private val SVG_ROOT_TAG_REGEX = Regex("""<svg(?:\s|:|>)""")
    private val TTML_ROOT_TAG_REGEX = Regex("""<tt(?:\s|:|>)""")

    private fun detectOle2OfficeFormat(
        file: File,
        extFormat: FileFormat?,
        mimeFormat: FileFormat?
    ): FileFormat? {
        val streamNames = Ole2CompoundFile.peekStreamNames(file)
        if (streamNames != null) {
            when {
                "worddocument" in streamNames -> return FileFormat.DOC
                "workbook" in streamNames || "book" in streamNames -> return FileFormat.XLS
                "powerpoint document" in streamNames -> return FileFormat.PPT
            }
        }
        return when {
            extFormat in LEGACY_OFFICE_FORMATS -> extFormat
            mimeFormat in LEGACY_OFFICE_FORMATS -> mimeFormat
            else -> null
        }
    }

    internal const val MAX_XZ_MEMORY_LIMIT_KB = 65_536
    private const val MAX_OLE2_SNIFF_BYTES = 32L * 1024L * 1024L

    private val OLE2_MAGIC = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
    )

    private val LEGACY_OFFICE_FORMATS = setOf(
        FileFormat.DOC, FileFormat.XLS, FileFormat.PPT
    )

    private val DOC_WRAPPED_FORMATS = setOf(
        FileFormat.RTF, FileFormat.HTML, FileFormat.XML, FileFormat.MHTML, FileFormat.ZIP
    )

    private val ASF_GUID = byteArrayOf(
        0x30, 0x26, 0xB2.toByte(), 0x75, 0x8E.toByte(), 0x66, 0xCF.toByte(), 0x11,
        0xA6.toByte(), 0xD9.toByte(), 0x00, 0xAA.toByte(), 0x00, 0x62, 0xCE.toByte(), 0x6C
    )
}
