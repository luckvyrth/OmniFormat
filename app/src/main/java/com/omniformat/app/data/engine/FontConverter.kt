package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.brotli.dec.BrotliInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * 100% pure-Kotlin offline font container converter (zero native `.so` dependencies).
 *
 * Supported lossless conversions:
 * - `TTF ↔ WOFF / WOFF2` (SFNT TrueType ↔ W3C WOFF 1.0 zlib / WOFF 2.0 pure-Kotlin Brotli)
 * - `OTF ↔ WOFF / WOFF2` (OpenType CFF / TrueType ↔ W3C WOFF 1.0 / WOFF 2.0)
 * - `WOFF ↔ WOFF2` (Full bidirectional WebFont container transcoding)
 * - `TTC / OTC → TTF / OTF / WOFF / WOFF2` (TrueType/OpenType Collection face extraction with full checksum recalculation)
 */
@Singleton
class FontConverter @Inject constructor() {

    internal data class SfntFont(
        val flavor: Int,
        val tables: LinkedHashMap<String, ByteArray>
    )

    suspend fun convert(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || sourceFile.length() <= 12L) {
            throw ConversionException(ConversionError.SourceMissing)
        }
        if (sourceFile.length() > MAX_FONT_BYTES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("${MAX_FONT_BYTES / (1024 * 1024)} MB"))
        }
        onProgress(0.10f)
        coroutineContext.ensureActive()

        val sfnt = run {
            val rawBytes = sourceFile.readBytes()
            onProgress(0.25f)
            when (sourceFormat) {
                FileFormat.TTF, FileFormat.OTF -> parseSfnt(rawBytes, 0)
                FileFormat.TTC -> extractFromTtc(rawBytes, preferCff = targetFormat == FileFormat.OTF)
                FileFormat.WOFF -> decodeWoff1(rawBytes)
                FileFormat.WOFF2 -> decodeWoff2(rawBytes, preferCff = targetFormat == FileFormat.OTF)
                else -> throw ConversionException(ConversionError.UnsupportedConversion(sourceLabel = sourceFormat.label))
            }
        }
        coroutineContext.ensureActive()
        onProgress(0.65f)

        val outputBytes = when (targetFormat) {
            FileFormat.TTF, FileFormat.OTF -> encodeSfnt(sfnt)
            FileFormat.WOFF -> encodeWoff1(sfnt, quality)
            FileFormat.WOFF2 -> encodeWoff2(sfnt, quality) { frac ->
                coroutineContext.ensureActive()
                onProgress(0.65f + 0.29f * frac)
            }
            else -> throw ConversionException(ConversionError.UnsupportedConversion(targetLabel = targetFormat.label))
        }
        coroutineContext.ensureActive()

        outputFile.outputStream().buffered().use { it.write(outputBytes) }
        onProgress(0.96f)
    }

    // ---------------------------------------------------------------- SFNT (TTF / OTF)

    internal fun parseSfnt(bytes: ByteArray, headerOffset: Int = 0): SfntFont {
        if (headerOffset < 0 || headerOffset + 12 > bytes.size) {
            throw ConversionException(ConversionError.InvalidFontFile("truncated SFNT header"))
        }
        val flavor = readU32(bytes, headerOffset)
        if (flavor != SFNT_TRUETYPE && flavor != SFNT_OTTO && flavor != SFNT_APPLE_TRUE && flavor != SFNT_TYP1) {
            throw ConversionException(ConversionError.InvalidFontFile("signature 0x${flavor.toUInt().toString(16)}"))
        }
        val numTables = readU16(bytes, headerOffset + 4)
        if (numTables !in 1..MAX_TABLES) {
            throw ConversionException(ConversionError.InvalidFontFile("numTables=$numTables"))
        }
        if (headerOffset + 12 + numTables * 16 > bytes.size) {
            throw ConversionException(ConversionError.InvalidFontFile("truncated table directory"))
        }

        val tables = LinkedHashMap<String, ByteArray>(numTables)
        for (i in 0 until numTables) {
            val recOff = headerOffset + 12 + i * 16
            val tag = readTag(bytes, recOff)
            val offset = readU32(bytes, recOff + 8)
            val length = readU32(bytes, recOff + 12)
            if (offset < 0 || length < 0 || offset.toLong() + length.toLong() > bytes.size.toLong()) {
                throw ConversionException(ConversionError.InvalidFontFile("table $tag out of bounds"))
            }
            tables[tag] = bytes.copyOfRange(offset, offset + length)
        }
        return SfntFont(flavor = flavor, tables = tables)
    }

    internal fun encodeSfnt(font: SfntFont): ByteArray {
        val sortedEntries = font.tables.entries.sortedBy { tagToUnsignedInt(it.key) }
        val numTables = sortedEntries.size
        if (numTables !in 1..MAX_TABLES) {
            throw ConversionException(ConversionError.InvalidFontFile("empty table directory"))
        }

        // Clone `head` so we can safely zero and write checkSumAdjustment without mutating caller buffers
        val tablePairs = sortedEntries.map { (tag, data) ->
            if (tag == "head" && data.size >= 12) {
                val copy = data.copyOf()
                copy[8] = 0; copy[9] = 0; copy[10] = 0; copy[11] = 0
                tag to copy
            } else {
                tag to data
            }
        }

        val maxPow2 = Integer.highestOneBit(numTables)
        val searchRange = maxPow2 * 16
        val entrySelector = Integer.numberOfTrailingZeros(maxPow2)
        val rangeShift = numTables * 16 - searchRange

        val headerSize = 12 + numTables * 16
        var totalSize = headerSize
        for ((_, data) in tablePairs) {
            totalSize += pad4(data.size)
        }
        val out = ByteArray(totalSize)
        writeU32(out, 0, font.flavor)
        writeU16(out, 4, numTables)
        writeU16(out, 6, searchRange)
        writeU16(out, 8, entrySelector)
        writeU16(out, 10, rangeShift)

        var dataOffset = headerSize
        var headOffsetInFile = -1
        for ((idx, pair) in tablePairs.withIndex()) {
            val (tag, data) = pair
            val recOff = 12 + idx * 16
            writeTag(out, recOff, tag)
            val checksum = sfntChecksum(data)
            writeU32(out, recOff + 4, checksum)
            writeU32(out, recOff + 8, dataOffset)
            writeU32(out, recOff + 12, data.size)
            System.arraycopy(data, 0, out, dataOffset, data.size)
            if (tag == "head" && data.size >= 12) {
                headOffsetInFile = dataOffset
            }
            dataOffset += pad4(data.size)
        }

        if (headOffsetInFile >= 0) {
            val wholeChecksum = sfntChecksum(out)
            val adjustment = (0xB1B0AFBAL - (wholeChecksum.toLong() and 0xFFFFFFFFL)).toInt()
            writeU32(out, headOffsetInFile + 8, adjustment)
        }
        return out
    }

    // ---------------------------------------------------------------- TTC / OTC Collection

    internal fun extractFromTtc(bytes: ByteArray, preferCff: Boolean): SfntFont {
        if (bytes.size < 16 || readTag(bytes, 0) != "ttcf") {
            throw ConversionException(ConversionError.InvalidFontFile("invalid TTC header"))
        }
        val numFonts = readU32(bytes, 8)
        if (numFonts !in 1..256) {
            throw ConversionException(ConversionError.InvalidFontFile("TTC numFonts=$numFonts"))
        }
        if (12 + numFonts * 4 > bytes.size) {
            throw ConversionException(ConversionError.InvalidFontFile("truncated TTC offset table"))
        }

        val offsets = IntArray(numFonts) { idx -> readU32(bytes, 12 + idx * 4) }
        val chosenOffset = offsets.firstOrNull { off ->
            off >= 0 && off + 12 <= bytes.size && run {
                val fl = readU32(bytes, off)
                if (preferCff) fl == SFNT_OTTO else (fl == SFNT_TRUETYPE || fl == SFNT_APPLE_TRUE)
            }
        } ?: offsets.first()
        return parseSfnt(bytes, chosenOffset)
    }

    // ---------------------------------------------------------------- WOFF 1.0 (W3C Spec)

    /**
     * Sorts SFNT tables canonically and computes exact `head.checkSumAdjustment` in O(1) extra
     * memory (cloning only the tiny `head` table rather than allocating a duplicate full SFNT buffer).
     */
    private fun canonicalizeTables(font: SfntFont): List<Pair<String, ByteArray>> {
        val sorted = font.tables.entries.sortedBy { tagToUnsignedInt(it.key) }
        val numTables = sorted.size
        if (numTables !in 1..MAX_TABLES) {
            throw ConversionException(ConversionError.InvalidFontFile("empty table directory"))
        }

        var headCopy: ByteArray? = null
        val tablePairs = sorted.map { (tag, data) ->
            if (tag == "head" && data.size >= 12) {
                val copy = data.copyOf()
                copy[8] = 0; copy[9] = 0; copy[10] = 0; copy[11] = 0
                headCopy = copy
                tag to copy
            } else {
                tag to data
            }
        }

        val maxPow2 = Integer.highestOneBit(numTables)
        val searchRange = maxPow2 * 16
        val entrySelector = Integer.numberOfTrailingZeros(maxPow2)
        val rangeShift = numTables * 16 - searchRange
        val headerSize = 12 + numTables * 16
        val headerDir = ByteArray(headerSize)
        writeU32(headerDir, 0, font.flavor)
        writeU16(headerDir, 4, numTables)
        writeU16(headerDir, 6, searchRange)
        writeU16(headerDir, 8, entrySelector)
        writeU16(headerDir, 10, rangeShift)

        var dataOffset = headerSize
        var wholeSum = 0L
        for ((idx, pair) in tablePairs.withIndex()) {
            val (tag, data) = pair
            val recOff = 12 + idx * 16
            val csum = sfntChecksum(data)
            writeTag(headerDir, recOff, tag)
            writeU32(headerDir, recOff + 4, csum)
            writeU32(headerDir, recOff + 8, dataOffset)
            writeU32(headerDir, recOff + 12, data.size)
            wholeSum = (wholeSum + (csum.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            dataOffset += pad4(data.size)
        }
        wholeSum = (wholeSum + (sfntChecksum(headerDir).toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
        headCopy?.let { hc ->
            val adjustment = (0xB1B0AFBAL - wholeSum).toInt()
            writeU32(hc, 8, adjustment)
        }
        return tablePairs
    }

    internal fun encodeWoff1(font: SfntFont, quality: QualityPreset): ByteArray {
        val sortedEntries = canonicalizeTables(font)
        val numTables = sortedEntries.size
        val deflaterLevel = when (quality) {
            QualityPreset.FAST_COMPRESS -> Deflater.BEST_SPEED
            QualityPreset.RECOMMENDED, QualityPreset.LOSSLESS -> Deflater.BEST_COMPRESSION
        }

        data class WoffTableChunk(
            val tag: String,
            val payload: ByteArray,
            val origLength: Int,
            val origChecksum: Int
        )

        val chunks = ArrayList<WoffTableChunk>(numTables)
        var totalSfntSize = 12 + numTables * 16
        for ((tag, raw) in sortedEntries) {
            totalSfntSize += pad4(raw.size)
            val compressed = zlibCompress(raw, deflaterLevel)
            // Per WOFF 1.0 spec: store compressed bytes ONLY if strictly smaller than original
            val payload = if (compressed.size < raw.size) compressed else raw
            chunks += WoffTableChunk(
                tag = tag,
                payload = payload,
                origLength = raw.size,
                origChecksum = sfntChecksum(raw)
            )
        }

        val dirEnd = 44 + numTables * 20
        var totalWoffSize = dirEnd
        for (c in chunks) totalWoffSize += pad4(c.payload.size)

        val out = ByteArray(totalWoffSize)
        writeTag(out, 0, "wOFF")
        writeU32(out, 4, font.flavor)
        writeU32(out, 8, totalWoffSize)
        writeU16(out, 12, numTables)
        writeU16(out, 14, 0) // reserved
        writeU32(out, 16, totalSfntSize)
        writeU16(out, 20, 1) // majorVersion
        writeU16(out, 22, 0) // minorVersion
        // metaOffset..privLength remain 0

        var dataOffset = dirEnd
        for ((idx, c) in chunks.withIndex()) {
            val recOff = 44 + idx * 20
            writeTag(out, recOff, c.tag)
            writeU32(out, recOff + 4, dataOffset)
            writeU32(out, recOff + 8, c.payload.size)
            writeU32(out, recOff + 12, c.origLength)
            writeU32(out, recOff + 16, c.origChecksum)
            System.arraycopy(c.payload, 0, out, dataOffset, c.payload.size)
            dataOffset += pad4(c.payload.size)
        }
        return out
    }

    internal fun decodeWoff1(bytes: ByteArray): SfntFont {
        if (bytes.size < 44 || readTag(bytes, 0) != "wOFF") {
            throw ConversionException(ConversionError.InvalidFontFile("invalid WOFF header"))
        }
        val flavor = readU32(bytes, 4)
        val numTables = readU16(bytes, 12)
        if (numTables !in 1..MAX_TABLES) {
            throw ConversionException(ConversionError.InvalidFontFile("WOFF numTables=$numTables"))
        }
        if (44 + numTables * 20 > bytes.size) {
            throw ConversionException(ConversionError.InvalidFontFile("truncated WOFF directory"))
        }

        val tables = LinkedHashMap<String, ByteArray>(numTables)
        var totalInflated = 0L
        for (i in 0 until numTables) {
            val recOff = 44 + i * 20
            val tag = readTag(bytes, recOff)
            val offset = readU32(bytes, recOff + 4)
            val compLength = readU32(bytes, recOff + 8)
            val origLength = readU32(bytes, recOff + 12)
            if (offset < 0 || compLength < 0 || origLength < 0) {
                throw ConversionException(ConversionError.InvalidFontFile("WOFF table $tag length"))
            }
            if (offset.toLong() + compLength.toLong() > bytes.size.toLong()) {
                throw ConversionException(ConversionError.InvalidFontFile("WOFF table $tag bounds"))
            }
            totalInflated += origLength.toLong()
            if (totalInflated > MAX_FONT_BYTES) {
                throw ConversionException(ConversionError.FileSizeLimitExceeded("${MAX_FONT_BYTES / (1024 * 1024)} MB"))
            }

            val raw = if (compLength < origLength) {
                zlibDecompress(bytes, offset, compLength, origLength)
            } else {
                bytes.copyOfRange(offset, offset + origLength)
            }
            tables[tag] = raw
        }
        return SfntFont(flavor = flavor, tables = tables)
    }

    // ---------------------------------------------------------------- WOFF 2.0 Encoder & Decoder (W3C Spec)

    /**
     * Encodes an SFNT font into a spec-compliant W3C WOFF 2.0 container using pure-Kotlin
     * RFC 7932 Brotli compression (`BrotliLiteEncoder`) with null table transforms
     * (`transformVersion = 3` for `glyf`/`loca`, `0` for all other tables per W3C WOFF2 §5).
     */
    internal fun encodeWoff2(
        font: SfntFont,
        quality: QualityPreset,
        onProgress: ((Float) -> Unit)? = null
    ): ByteArray {
        val sortedEntries = canonicalizeTables(font)
        val numTables = sortedEntries.size

        var totalSfntSize = 12 + numTables * 16
        var rawStreamSize = 0
        var headTable: ByteArray? = null
        for ((tag, data) in sortedEntries) {
            totalSfntSize += pad4(data.size)
            rawStreamSize += data.size
            if (tag == "head") headTable = data
        }

        // Build WOFF2 table directory & concatenated raw table stream (unpadded inside Brotli stream)
        val dirOut = ByteArrayOutputStream(numTables * 8)
        val rawStream = ByteArray(rawStreamSize)
        var rawOffset = 0
        for ((tag, data) in sortedEntries) {
            val knownIdx = WOFF2_KNOWN_TAGS.indexOf(tag)
            val tagIndex = if (knownIdx >= 0) knownIdx else 63
            val transformVersion = if (tag == "glyf" || tag == "loca") 3 else 0
            val flags = (transformVersion shl 6) or tagIndex
            dirOut.write(flags)
            if (tagIndex == 63) {
                val paddedTag = tag.padEnd(4, ' ')
                for (i in 0 until 4) dirOut.write(paddedTag[i].code and 0xFF)
            }
            writeUIntBase128(dirOut, data.size)
            System.arraycopy(data, 0, rawStream, rawOffset, data.size)
            rawOffset += data.size
        }
        val dirBytes = dirOut.toByteArray()

        val effort = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1
            QualityPreset.RECOMMENDED -> 5
            QualityPreset.LOSSLESS -> 9
        }
        val compressed = BrotliLiteEncoder.compress(rawStream, effort = effort, onBlockProgress = onProgress)

        // Extract font major/minor version from `head.fontRevision` if present
        val majorVersion = if (headTable != null && headTable.size >= 8) readU16(headTable, 4) else 1
        val minorVersion = if (headTable != null && headTable.size >= 8) readU16(headTable, 6) else 0

        val unpaddedLength = 48 + dirBytes.size + compressed.size
        val totalLength = pad4(unpaddedLength)
        val out = ByteArray(totalLength)

        writeTag(out, 0, "wOF2")
        writeU32(out, 4, font.flavor)
        writeU32(out, 8, totalLength)
        writeU16(out, 12, numTables)
        writeU16(out, 14, 0) // reserved
        writeU32(out, 16, totalSfntSize)
        writeU32(out, 20, compressed.size) // totalCompressedSize (unpadded)
        writeU16(out, 24, majorVersion)
        writeU16(out, 26, minorVersion)
        // metaOffset..privLength (offsets 28..47) remain 0

        System.arraycopy(dirBytes, 0, out, 48, dirBytes.size)
        System.arraycopy(compressed, 0, out, 48 + dirBytes.size, compressed.size)
        return out
    }

    private fun writeUIntBase128(out: ByteArrayOutputStream, value: Int) {
        if (value < 0) {
            throw ConversionException(ConversionError.InvalidFontFile("negative UIntBase128"))
        }
        if (value == 0) {
            out.write(0)
            return
        }
        val groups = IntArray(5)
        var count = 0
        var v = value
        while (v != 0) {
            groups[count++] = v and 0x7F
            v = v ushr 7
        }
        for (i in count - 1 downTo 0) {
            out.write(groups[i] or if (i > 0) 0x80 else 0)
        }
    }

    private data class Woff2TableEntry(
        val tag: String,
        val transformVersion: Int,
        val origLength: Int,
        val transformLength: Int,
        val isTransformed: Boolean
    )

    internal fun decodeWoff2(bytes: ByteArray, preferCff: Boolean = false): SfntFont {
        if (bytes.size < 48 || readTag(bytes, 0) != "wOF2") {
            throw ConversionException(ConversionError.InvalidFontFile("invalid WOFF2 header"))
        }
        var flavor = readU32(bytes, 4)
        val numTables = readU16(bytes, 12)
        val totalCompressedSize = readU32(bytes, 20)
        if (numTables !in 1..MAX_TABLES) {
            throw ConversionException(ConversionError.InvalidFontFile("WOFF2 numTables=$numTables"))
        }
        if (totalCompressedSize <= 0) {
            throw ConversionException(ConversionError.InvalidFontFile("WOFF2 empty stream"))
        }

        val reader = ByteReader(bytes, 48)
        val entries = ArrayList<Woff2TableEntry>(numTables)
        for (i in 0 until numTables) {
            val flags = reader.readU8()
            val tagIndex = flags and 0x3F
            val transformVersion = (flags ushr 6) and 0x03
            val tag = if (tagIndex == 63) {
                reader.readTag()
            } else {
                WOFF2_KNOWN_TAGS[tagIndex]
            }
            val origLength = reader.readUIntBase128()
            val isGlyfOrLoca = tag == "glyf" || tag == "loca"
            val isTransformed = when {
                isGlyfOrLoca -> {
                    if (transformVersion != 0 && transformVersion != 3) {
                        throw ConversionException(ConversionError.InvalidFontFile("WOFF2 $tag transform=$transformVersion"))
                    }
                    transformVersion == 0
                }
                tag == "hmtx" -> {
                    if (transformVersion != 0 && transformVersion != 1) {
                        throw ConversionException(ConversionError.InvalidFontFile("WOFF2 hmtx transform=$transformVersion"))
                    }
                    transformVersion == 1
                }
                else -> {
                    if (transformVersion != 0) {
                        throw ConversionException(ConversionError.InvalidFontFile("WOFF2 $tag transform=$transformVersion"))
                    }
                    false
                }
            }
            val transformLength = if (isTransformed) {
                reader.readUIntBase128()
            } else {
                origLength
            }
            entries += Woff2TableEntry(
                tag = tag,
                transformVersion = transformVersion,
                origLength = origLength,
                transformLength = transformLength,
                isTransformed = isTransformed
            )
        }

        // Handle WOFF2 collection directory (`flavor == 'ttcf'`)
        var selectedTableIndices: Set<Int>? = null
        if (flavor == SFNT_TTCF) {
            reader.readU32() // collection version
            val numFonts = reader.read255UInt16()
            if (numFonts !in 1..256) {
                throw ConversionException(ConversionError.InvalidFontFile("WOFF2 collection numFonts=$numFonts"))
            }
            val faces = ArrayList<Pair<Int, List<Int>>>(numFonts)
            for (f in 0 until numFonts) {
                val fNumTables = reader.read255UInt16()
                val fFlavor = reader.readU32()
                val indices = List(fNumTables) { reader.read255UInt16() }
                faces += fFlavor to indices
            }
            val chosen = faces.firstOrNull { (fl, _) ->
                if (preferCff) fl == SFNT_OTTO else (fl == SFNT_TRUETYPE || fl == SFNT_APPLE_TRUE)
            } ?: faces.first()
            flavor = chosen.first
            selectedTableIndices = chosen.second.toSet()
        }

        val compStart = reader.pos
        if (compStart + totalCompressedSize.toLong() > bytes.size.toLong()) {
            throw ConversionException(ConversionError.InvalidFontFile("truncated WOFF2 stream"))
        }
        val decompressed = brotliDecompress(bytes, compStart, totalCompressedSize)

        val tableDataList = ArrayList<ByteArray>(numTables)
        var streamPos = 0
        for (e in entries) {
            val len = if (e.isTransformed) e.transformLength else e.origLength
            if (len < 0 || streamPos.toLong() + len.toLong() > decompressed.size.toLong()) {
                throw ConversionException(ConversionError.InvalidFontFile("WOFF2 ${e.tag} bounds"))
            }
            tableDataList += decompressed.copyOfRange(streamPos, streamPos + len)
            streamPos += len
        }

        val tables = LinkedHashMap<String, ByteArray>()
        val selectedEntries = entries.withIndex().filter { selectedTableIndices == null || it.index in selectedTableIndices }

        var transformedGlyfBytes: ByteArray? = null
        var transformedHmtxBytes: ByteArray? = null
        for ((idx, entry) in selectedEntries) {
            val data = tableDataList[idx]
            when {
                entry.tag == "glyf" && entry.isTransformed -> transformedGlyfBytes = data
                entry.tag == "loca" && entry.isTransformed -> { /* reconstructed alongside glyf */ }
                entry.tag == "hmtx" && entry.isTransformed -> transformedHmtxBytes = data
                else -> tables[entry.tag] = data
            }
        }

        var glyphXMins: ShortArray? = null
        if (transformedGlyfBytes != null) {
            val reconstructed = reconstructGlyfAndLoca(transformedGlyfBytes)
            tables["glyf"] = reconstructed.glyf
            tables["loca"] = reconstructed.loca
            glyphXMins = reconstructed.xMins
            // Sync `head.indexToLocFormat` (offset 50) with reconstructed loca indexFormat
            tables["head"]?.let { head ->
                if (head.size >= 52) {
                    val copy = head.copyOf()
                    writeU16(copy, 50, reconstructed.indexFormat)
                    tables["head"] = copy
                }
            }
        }

        if (transformedHmtxBytes != null) {
            val hhea = tables["hhea"] ?: throw ConversionException(ConversionError.MissingRequiredContent("hhea"))
            val maxp = tables["maxp"] ?: throw ConversionException(ConversionError.MissingRequiredContent("maxp"))
            if (hhea.size < 36) throw ConversionException(ConversionError.InvalidFontFile("truncated WOFF2 hhea"))
            if (maxp.size < 6) throw ConversionException(ConversionError.InvalidFontFile("truncated WOFF2 maxp"))
            val numHMetrics = readU16(hhea, 34)
            val numGlyphs = readU16(maxp, 4)
            if (numGlyphs <= 0 || numHMetrics !in 1..numGlyphs) {
                throw ConversionException(ConversionError.InvalidFontFile("WOFF2 hmtx metrics $numHMetrics/$numGlyphs"))
            }
            val xMins = glyphXMins ?: ShortArray(numGlyphs)
            tables["hmtx"] = reconstructHmtx(transformedHmtxBytes, numGlyphs, numHMetrics, xMins)
        }

        return SfntFont(flavor = flavor, tables = tables)
    }

    internal data class ReconstructedGlyf(
        val glyf: ByteArray,
        val loca: ByteArray,
        val indexFormat: Int,
        val xMins: ShortArray
    )

    internal fun reconstructGlyfAndLoca(data: ByteArray, maxGlyfBytes: Long = MAX_GLYF_OUTPUT_BYTES): ReconstructedGlyf {
        if (data.size < 36) throw ConversionException(ConversionError.InvalidFontFile("truncated WOFF2 glyf header"))
        val hdr = ByteReader(data, 0)
        hdr.readU16() // version (0)
        val optionFlags = hdr.readU16()
        val numGlyphs = hdr.readU16()
        val indexFormat = hdr.readU16()
        val nContourSize = hdr.readU32()
        val nPointsSize = hdr.readU32()
        val flagSize = hdr.readU32()
        val glyphSize = hdr.readU32()
        val compositeSize = hdr.readU32()
        val bboxSize = hdr.readU32()
        val instructionSize = hdr.readU32()

        var pos = 36
        fun slice(len: Int): ByteReader {
            if (len < 0 || pos.toLong() + len.toLong() > data.size.toLong()) {
                throw ConversionException(ConversionError.InvalidFontFile("WOFF2 glyf substream bounds"))
            }
            val r = ByteReader(data, pos, pos + len)
            pos += len
            return r
        }

        val nContourStream = slice(nContourSize)
        val nPointsStream = slice(nPointsSize)
        val flagStream = slice(flagSize)
        val glyphStream = slice(glyphSize)
        val compositeStream = slice(compositeSize)
        val bboxStream = slice(bboxSize)
        val instructionStream = slice(instructionSize)

        val hasOverlapBitmap = (optionFlags and 1) != 0
        val overlapBitmapBytes = if (hasOverlapBitmap && pos < data.size) {
            val len = (numGlyphs + 7) / 8
            if (pos + len <= data.size) data.copyOfRange(pos, pos + len) else null
        } else null

        val bboxBitmapLen = ((numGlyphs + 31) / 32) * 4
        if (bboxBitmapLen > bboxSize) throw ConversionException(ConversionError.InvalidFontFile("WOFF2 bboxBitmap"))
        val bboxBitmap = bboxStream.readBytes(bboxBitmapLen)
        fun hasExplicitBbox(g: Int): Boolean =
            ((bboxBitmap[g ushr 3].toInt() and 0xFF) ushr (7 - (g and 7))) and 1 == 1

        val safeMaxGlyfBytes = maxGlyfBytes.coerceAtLeast(1L)
        val maxInitial = minOf(safeMaxGlyfBytes, MAX_GLYF_INITIAL_CAPACITY)
        val minInitial = minOf(256L, maxInitial)
        val initialCapacity = (data.size.toLong() * 2L).coerceIn(minInitial, maxInitial).toInt()
        val glyfOut = ByteArrayOutputStream(initialCapacity)
        val locaOffsets = IntArray(numGlyphs + 1)
        val xMins = ShortArray(numGlyphs)

        fun ensureGlyfCapacity(additionalBytes: Long = 0L) {
            if (additionalBytes < 0L || glyfOut.size().toLong() + additionalBytes > safeMaxGlyfBytes) {
                throw ConversionException(ConversionError.FileSizeLimitExceeded("64 MB"))
            }
        }

        for (g in 0 until numGlyphs) {
            locaOffsets[g] = glyfOut.size()
            val nContours = nContourStream.readS16()
            val explicitBbox = hasExplicitBbox(g)
            when {
                nContours == 0 -> {
                    // Empty glyph (e.g. space); per spec bbox bit must not be set, nothing written to glyf
                    if (explicitBbox) bboxStream.skip(8)
                    xMins[g] = 0
                }
                nContours > 0 -> {
                    val endPts = IntArray(nContours)
                    var totalPoints = 0
                    for (c in 0 until nContours) {
                        val count = nPointsStream.read255UInt16()
                        val nextTotal = totalPoints.toLong() + count.toLong()
                        if (nextTotal > safeMaxGlyfBytes || nextTotal > data.size.toLong()) {
                            throw ConversionException(ConversionError.FileSizeLimitExceeded("64 MB"))
                        }
                        totalPoints = nextTotal.toInt()
                        endPts[c] = totalPoints - 1
                    }
                    val xs = IntArray(totalPoints)
                    val ys = IntArray(totalPoints)
                    val onCurve = BooleanArray(totalPoints)
                    var curX = 0
                    var curY = 0
                    for (p in 0 until totalPoints) {
                        val flag = flagStream.readU8()
                        onCurve[p] = (flag and 0x80) == 0 // WOFF2 spec: bit 7 == 0 => ON-curve
                        val (dx, dy) = decodeTripletDelta(flag and 0x7F, glyphStream)
                        curX += dx
                        curY += dy
                        xs[p] = curX
                        ys[p] = curY
                    }
                    val instrLen = glyphStream.read255UInt16()
                    val instructions = if (instrLen > 0) instructionStream.readBytes(instrLen) else ByteArray(0)

                    val xMin: Int
                    val yMin: Int
                    val xMax: Int
                    val yMax: Int
                    if (explicitBbox) {
                        xMin = bboxStream.readS16()
                        yMin = bboxStream.readS16()
                        xMax = bboxStream.readS16()
                        yMax = bboxStream.readS16()
                    } else if (totalPoints > 0) {
                        var mnX = xs[0]; var mxX = xs[0]; var mnY = ys[0]; var mxY = ys[0]
                        for (p in 1 until totalPoints) {
                            if (xs[p] < mnX) mnX = xs[p]
                            if (xs[p] > mxX) mxX = xs[p]
                            if (ys[p] < mnY) mnY = ys[p]
                            if (ys[p] > mxY) mxY = ys[p]
                        }
                        xMin = mnX; yMin = mnY; xMax = mxX; yMax = mxY
                    } else {
                        xMin = 0; yMin = 0; xMax = 0; yMax = 0
                    }
                    xMins[g] = xMin.toShort()

                    val overlapFirst = overlapBitmapBytes != null &&
                        (((overlapBitmapBytes[g ushr 3].toInt() and 0xFF) ushr (7 - (g and 7))) and 1 == 1)
                    ensureGlyfCapacity(12L + nContours.toLong() * 2L + instrLen.toLong() + totalPoints.toLong() * 5L)
                    writeSimpleGlyph(glyfOut, nContours, xMin, yMin, xMax, yMax, endPts, instructions, xs, ys, onCurve, overlapFirst)
                    padStreamTo4(glyfOut)
                    ensureGlyfCapacity()
                }
                nContours == -1 -> {
                    if (!explicitBbox) {
                        throw ConversionException(ConversionError.InvalidFontFile("WOFF2 composite glyph #$g bbox"))
                    }
                    val xMin = bboxStream.readS16()
                    val yMin = bboxStream.readS16()
                    val xMax = bboxStream.readS16()
                    val yMax = bboxStream.readS16()
                    xMins[g] = xMin.toShort()

                    val compBuf = ByteArrayOutputStream()
                    var haveInstructions = false
                    while (true) {
                        val compFlags = compositeStream.readU16()
                        val glyphIndex = compositeStream.readU16()
                        writeU16(compBuf, compFlags)
                        writeU16(compBuf, glyphIndex)
                        if ((compFlags and 0x0100) != 0) haveInstructions = true

                        val argBytes = if ((compFlags and 0x0001) != 0) 4 else 2
                        compBuf.write(compositeStream.readBytes(argBytes))
                        val scaleBytes = when {
                            (compFlags and 0x0008) != 0 -> 2 // WE_HAVE_A_SCALE
                            (compFlags and 0x0040) != 0 -> 4 // WE_HAVE_AN_X_AND_Y_SCALE
                            (compFlags and 0x0080) != 0 -> 8 // WE_HAVE_A_TWO_BY_TWO
                            else -> 0
                        }
                        if (scaleBytes > 0) compBuf.write(compositeStream.readBytes(scaleBytes))
                        ensureGlyfCapacity(10L + compBuf.size().toLong())
                        if ((compFlags and 0x0020) == 0) break // MORE_COMPONENTS
                    }
                    ensureGlyfCapacity(10L + compBuf.size().toLong())
                    writeS16(glyfOut, -1)
                    writeS16(glyfOut, xMin)
                    writeS16(glyfOut, yMin)
                    writeS16(glyfOut, xMax)
                    writeS16(glyfOut, yMax)
                    glyfOut.write(compBuf.toByteArray())
                    if (haveInstructions) {
                        val instrLen = glyphStream.read255UInt16()
                        ensureGlyfCapacity(2L + instrLen.toLong())
                        writeU16(glyfOut, instrLen)
                        if (instrLen > 0) glyfOut.write(instructionStream.readBytes(instrLen))
                    }
                    padStreamTo4(glyfOut)
                    ensureGlyfCapacity()
                }
                else -> throw ConversionException(ConversionError.InvalidFontFile("WOFF2 glyph #$g contours=$nContours"))
            }
        }
        locaOffsets[numGlyphs] = glyfOut.size()

        val finalIndexFormat = if (indexFormat == 0 && locaOffsets[numGlyphs] <= 0x1FFFE) 0 else 1
        val locaBytes = if (finalIndexFormat == 0) {
            ByteArray((numGlyphs + 1) * 2).also { arr ->
                for (i in 0..numGlyphs) writeU16(arr, i * 2, locaOffsets[i] ushr 1)
            }
        } else {
            ByteArray((numGlyphs + 1) * 4).also { arr ->
                for (i in 0..numGlyphs) writeU32(arr, i * 4, locaOffsets[i])
            }
        }
        return ReconstructedGlyf(
            glyf = glyfOut.toByteArray(),
            loca = locaBytes,
            indexFormat = finalIndexFormat,
            xMins = xMins
        )
    }

    /**
     * Decodes a WOFF2 coordinate triplet (W3C WOFF2 Section 5.2, Table 2).
     * For 2D triplets (indices 20..127), bit 0 of offset is X sign and bit 1 is Y sign:
     * 0 = (-,-), 1 = (+,-), 2 = (-,+), 3 = (+,+).
     */
    private fun decodeTripletDelta(index: Int, stream: ByteReader): Pair<Int, Int> {
        fun sign(bit: Int): Int = if (bit != 0) 1 else -1
        return when {
            index < 10 -> {
                val b0 = stream.readU8()
                val yMag = ((index ushr 1) shl 8) + b0
                0 to (yMag * sign(index and 1))
            }
            index < 20 -> {
                val b0 = stream.readU8()
                val idx = index - 10
                val xMag = ((idx ushr 1) shl 8) + b0
                (xMag * sign(idx and 1)) to 0
            }
            index < 84 -> {
                val b0 = stream.readU8()
                val idx = index - 20
                val dxBase = 1 + ((idx / 16) * 16) + (b0 ushr 4)
                val dyBase = 1 + (((idx ushr 2) and 3) * 16) + (b0 and 0x0F)
                val xSign = sign(idx and 1)
                val ySign = sign((idx ushr 1) and 1)
                (dxBase * xSign) to (dyBase * ySign)
            }
            index < 120 -> {
                val b0 = stream.readU8()
                val b1 = stream.readU8()
                val idx = index - 84
                val dxBase = 1 + ((idx / 12) * 256) + b0
                val dyBase = 1 + (((idx ushr 2) % 3) * 256) + b1
                val xSign = sign(idx and 1)
                val ySign = sign((idx ushr 1) and 1)
                (dxBase * xSign) to (dyBase * ySign)
            }
            index < 124 -> {
                val b0 = stream.readU8()
                val b1 = stream.readU8()
                val b2 = stream.readU8()
                val idx = index - 120
                val dxMag = (b0 shl 4) or (b1 ushr 4)
                val dyMag = ((b1 and 0x0F) shl 8) or b2
                (dxMag * sign(idx and 1)) to (dyMag * sign((idx ushr 1) and 1))
            }
            else -> {
                val b0 = stream.readU8()
                val b1 = stream.readU8()
                val b2 = stream.readU8()
                val b3 = stream.readU8()
                val idx = index - 124
                val dxMag = (b0 shl 8) or b1
                val dyMag = (b2 shl 8) or b3
                (dxMag * sign(idx and 1)) to (dyMag * sign((idx ushr 1) and 1))
            }
        }
    }

    private fun writeSimpleGlyph(
        out: ByteArrayOutputStream,
        nContours: Int,
        xMin: Int,
        yMin: Int,
        xMax: Int,
        yMax: Int,
        endPts: IntArray,
        instructions: ByteArray,
        xs: IntArray,
        ys: IntArray,
        onCurve: BooleanArray,
        overlapFirst: Boolean
    ) {
        writeS16(out, nContours)
        writeS16(out, xMin)
        writeS16(out, yMin)
        writeS16(out, xMax)
        writeS16(out, yMax)
        for (ep in endPts) writeU16(out, ep)
        writeU16(out, instructions.size)
        if (instructions.isNotEmpty()) out.write(instructions)

        val nPts = xs.size
        val flags = ByteArray(nPts)
        val xBuf = ByteArrayOutputStream(nPts * 2)
        val yBuf = ByteArrayOutputStream(nPts * 2)
        var prevX = 0
        var prevY = 0
        for (i in 0 until nPts) {
            val dx = xs[i] - prevX
            val dy = ys[i] - prevY
            prevX = xs[i]
            prevY = ys[i]
            var f = if (onCurve[i]) 0x01 else 0x00
            if (i == 0 && overlapFirst) f = f or 0x40
            when {
                dx == 0 -> f = f or 0x10 // X_IS_SAME
                dx in 1..255 -> {
                    f = f or 0x02 or 0x10
                    xBuf.write(dx)
                }
                dx in -255..-1 -> {
                    f = f or 0x02
                    xBuf.write(-dx)
                }
                else -> writeS16(xBuf, dx)
            }
            when {
                dy == 0 -> f = f or 0x20 // Y_IS_SAME
                dy in 1..255 -> {
                    f = f or 0x04 or 0x20
                    yBuf.write(dy)
                }
                dy in -255..-1 -> {
                    f = f or 0x04
                    yBuf.write(-dy)
                }
                else -> writeS16(yBuf, dy)
            }
            flags[i] = f.toByte()
        }
        out.write(flags)
        out.write(xBuf.toByteArray())
        out.write(yBuf.toByteArray())
    }

    private fun reconstructHmtx(
        data: ByteArray,
        numGlyphs: Int,
        numHMetrics: Int,
        glyphXMins: ShortArray
    ): ByteArray {
        val reader = ByteReader(data, 0)
        val flags = reader.readU8()
        val hasProportionalLsb = (flags and 1) == 0
        val hasMonospaceLsb = (flags and 2) == 0
        val advanceWidths = IntArray(numHMetrics) { reader.readU16() }
        val lsbs = IntArray(numGlyphs)
        for (i in 0 until numHMetrics) {
            lsbs[i] = if (hasProportionalLsb) reader.readS16() else glyphXMins.getOrElse(i) { 0 }.toInt()
        }
        for (i in numHMetrics until numGlyphs) {
            lsbs[i] = if (hasMonospaceLsb) reader.readS16() else glyphXMins.getOrElse(i) { 0 }.toInt()
        }
        val out = ByteArrayOutputStream(numHMetrics * 4 + (numGlyphs - numHMetrics).coerceAtLeast(0) * 2)
        for (i in 0 until numHMetrics) {
            writeU16(out, advanceWidths[i])
            writeS16(out, lsbs[i])
        }
        for (i in numHMetrics until numGlyphs) {
            writeS16(out, lsbs[i])
        }
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- Compression helpers

    private fun zlibCompress(input: ByteArray, level: Int): ByteArray {
        val deflater = Deflater(level, false)
        try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(16 * 1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun zlibDecompress(src: ByteArray, offset: Int, compLength: Int, expectedLen: Int): ByteArray {
        val inflater = Inflater(false)
        try {
            inflater.setInput(src, offset, compLength)
            val out = ByteArray(expectedLen)
            var pos = 0
            while (!inflater.finished() && pos < expectedLen) {
                val n = inflater.inflate(out, pos, expectedLen - pos)
                if (n <= 0) break
                pos += n
            }
            if (pos != expectedLen) {
                throw ConversionException(ConversionError.InvalidFontFile("WOFF zlib size mismatch"))
            }
            return out
        } finally {
            inflater.end()
        }
    }

    private fun brotliDecompress(src: ByteArray, offset: Int, length: Int): ByteArray {
        val out = ByteArrayOutputStream((length * 2).coerceAtMost(8 * 1024 * 1024))
        val buf = ByteArray(16 * 1024)
        var total = 0L
        BrotliInputStream(ByteArrayInputStream(src, offset, length)).use { br ->
            while (true) {
                val n = br.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_FONT_BYTES) {
                    throw ConversionException(ConversionError.FileSizeLimitExceeded("${MAX_FONT_BYTES / (1024 * 1024)} MB"))
                }
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- Binary utilities

    private class ByteReader(
        private val data: ByteArray,
        start: Int,
        private val end: Int = data.size
    ) {
        var pos: Int = start
            private set

        fun readU8(): Int {
            if (pos >= end) throw ConversionException(ConversionError.InvalidFontFile("unexpected EOF"))
            return data[pos++].toInt() and 0xFF
        }

        fun readU16(): Int {
            if (pos + 2 > end) throw ConversionException(ConversionError.InvalidFontFile("unexpected EOF"))
            val v = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            pos += 2
            return v
        }

        fun readS16(): Int = readU16().toShort().toInt()

        fun readU32(): Int {
            if (pos + 4 > end) throw ConversionException(ConversionError.InvalidFontFile("unexpected EOF"))
            val v = ((data[pos].toInt() and 0xFF) shl 24) or
                ((data[pos + 1].toInt() and 0xFF) shl 16) or
                ((data[pos + 2].toInt() and 0xFF) shl 8) or
                (data[pos + 3].toInt() and 0xFF)
            pos += 4
            return v
        }

        fun readTag(): String {
            if (pos + 4 > end) throw ConversionException(ConversionError.InvalidFontFile("unexpected EOF"))
            val s = String(data, pos, 4, Charsets.ISO_8859_1)
            pos += 4
            return s
        }

        fun readBytes(len: Int): ByteArray {
            if (len < 0 || pos + len > end) throw ConversionException(ConversionError.InvalidFontFile("stream bounds"))
            val out = data.copyOfRange(pos, pos + len)
            pos += len
            return out
        }

        fun skip(len: Int) {
            if (len < 0 || pos + len > end) throw ConversionException(ConversionError.InvalidFontFile("stream bounds"))
            pos += len
        }

        fun readUIntBase128(): Int {
            var accum = 0L
            for (i in 0 until 5) {
                val b = readU8()
                if (i == 0 && b == 0x80) throw ConversionException(ConversionError.InvalidFontFile("UIntBase128 leading zero"))
                if ((accum and 0xFE000000L) != 0L) throw ConversionException(ConversionError.InvalidFontFile("UIntBase128 overflow"))
                accum = (accum shl 7) or (b and 0x7F).toLong()
                if ((b and 0x80) == 0) return accum.toInt()
            }
            throw ConversionException(ConversionError.InvalidFontFile("UIntBase128 > 5 bytes"))
        }

        fun read255UInt16(): Int {
            val code = readU8()
            return when (code) {
                253 -> readU16()
                254 -> readU8() + 253
                255 -> readU8() + 506
                else -> code
            }
        }
    }

    private fun sfntChecksum(data: ByteArray): Int {
        var sum = 0L
        var i = 0
        val fullWords = data.size and -4
        while (i < fullWords) {
            val word = ((data[i].toLong() and 0xFF) shl 24) or
                ((data[i + 1].toLong() and 0xFF) shl 16) or
                ((data[i + 2].toLong() and 0xFF) shl 8) or
                (data[i + 3].toLong() and 0xFF)
            sum = (sum + word) and 0xFFFFFFFFL
            i += 4
        }
        if (i < data.size) {
            var word = 0L
            var shift = 24
            while (i < data.size) {
                word = word or ((data[i].toLong() and 0xFF) shl shift)
                shift -= 8
                i++
            }
            sum = (sum + word) and 0xFFFFFFFFL
        }
        return sum.toInt()
    }

    private fun pad4(size: Int): Int = (size + 3) and -4

    private fun padStreamTo4(out: ByteArrayOutputStream) {
        val rem = (4 - (out.size() and 3)) and 3
        for (i in 0 until rem) out.write(0)
    }

    private fun readU16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    private fun readU32(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun readTag(bytes: ByteArray, offset: Int): String =
        String(bytes, offset, 4, Charsets.ISO_8859_1)

    private fun writeU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 1] = (value and 0xFF).toByte()
    }

    private fun writeU32(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = ((value ushr 24) and 0xFF).toByte()
        bytes[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        bytes[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 3] = (value and 0xFF).toByte()
    }

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeS16(out: ByteArrayOutputStream, value: Int) = writeU16(out, value)

    private fun writeTag(bytes: ByteArray, offset: Int, tag: String) {
        val padded = tag.padEnd(4, ' ')
        for (i in 0 until 4) bytes[offset + i] = padded[i].code.toByte()
    }

    private fun tagToUnsignedInt(tag: String): Long {
        val padded = tag.padEnd(4, ' ')
        return ((padded[0].code.toLong() and 0xFF) shl 24) or
            ((padded[1].code.toLong() and 0xFF) shl 16) or
            ((padded[2].code.toLong() and 0xFF) shl 8) or
            (padded[3].code.toLong() and 0xFF)
    }

    companion object {
        private const val MAX_FONT_BYTES = 64L * 1024L * 1024L
        internal const val MAX_GLYF_OUTPUT_BYTES = 64L * 1024L * 1024L
        private const val MAX_GLYF_INITIAL_CAPACITY = 4L * 1024L * 1024L
        private const val MAX_TABLES = 256
        internal const val SFNT_TRUETYPE = 0x00010000
        internal const val SFNT_OTTO = 0x4F54544F // 'OTTO'
        internal const val SFNT_APPLE_TRUE = 0x74727565 // 'true'
        internal const val SFNT_TYP1 = 0x74797031 // 'typ1'
        internal const val SFNT_TTCF = 0x74746366 // 'ttcf'

        /**
         * W3C WOFF 2.0 Known Table Tags (Table 1, indices 0..62).
         */
        private val WOFF2_KNOWN_TAGS = arrayOf(
            "cmap", "head", "hhea", "hmtx", "maxp", "name", "OS/2", "post",
            "cvt ", "fpgm", "glyf", "loca", "prep", "CFF ", "VORG", "EBDT",
            "EBLC", "gasp", "hdmx", "kern", "LTSH", "PCLT", "VDMX", "vhea",
            "vmtx", "BASE", "GDEF", "GPOS", "GSUB", "EBSC", "JSTF", "MATH",
            "CBDT", "CBLC", "COLR", "CPAL", "SVG ", "sbix", "acnt", "avar",
            "bdat", "bloc", "bsln", "cvar", "fdsc", "feat", "fmtx", "fvar",
            "gvar", "hsty", "just", "lcar", "mort", "morx", "opbd", "prop",
            "trak", "Zapf", "Silf", "Glat", "Gloc", "Feat", "Sill"
        )
    }
}
