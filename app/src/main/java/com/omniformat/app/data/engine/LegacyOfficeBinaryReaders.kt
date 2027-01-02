package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.min

/**
 * Pure offline parsers for legacy binary Excel (`.xls` BIFF8) and PowerPoint (`.ppt`) files
 * stored in OLE2 Compound Binary containers, plus transparent fallbacks for common exported
 * HTML-table / SpreadsheetML / CSV `.xls` and misnamed OOXML files.
 */
internal object LegacyXlsParser {

    private val WIN_1252: Charset = Charset.forName("windows-1252")
    private const val MAX_LEGACY_XLS_BYTES = 64L * 1024L * 1024L

    fun extractSheets(
        sourceFile: File,
        documentConverter: DocumentConverter,
        xlsxParser: (File) -> List<OfficeDocumentEngine.XlsxSheet>
    ): List<OfficeDocumentEngine.XlsxSheet> {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            throw ConversionException(ConversionError.SourceMissing)
        }
        if (sourceFile.length() > MAX_LEGACY_XLS_BYTES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("64 MB"))
        }
        val bytes = sourceFile.readBytes()

        if (Ole2CompoundFile.hasMagic(bytes)) {
            val container = Ole2CompoundFile.open(bytes)
                ?: throw ConversionException(ConversionError.CorruptedFile)
            val stream = container.readStream("Workbook")
                ?: container.readStream("Book")
                ?: throw ConversionException(ConversionError.CorruptedFile)
            val sheets = parseBiff8Workbook(stream)
            if (sheets.isEmpty()) {
                throw ConversionException(ConversionError.EmptyDocument)
            }
            return sheets
        }

        // Renamed OOXML (.xlsx saved with .xls extension)
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            val isXlsx = runCatching { ZipFile(sourceFile).use { it.getEntry("xl/workbook.xml") != null } }.getOrDefault(false)
            if (isXlsx) return xlsxParser(sourceFile)
        }

        val text = documentConverter.readTextWithCharsetFallback(sourceFile).trimStart('\uFEFF')
        val lower = text.take(512).lowercase()
        val sheets = when {
            lower.contains("<table") -> parseHtmlTablesToSheets(text)
            lower.contains("<worksheet") || lower.contains("<ss:worksheet") || lower.contains("<row") ->
                parseSpreadsheetMlToSheets(text)
            else -> {
                val delimiter = if (text.lineSequence().firstOrNull()?.contains('\t') == true) '\t' else ','
                val rows = text.replace("\r\n", "\n").lines()
                    .filter { it.isNotEmpty() }
                    .map { line -> line.split(delimiter).map { it.trim().trim('"') } }
                if (rows.isEmpty()) emptyList() else listOf(OfficeDocumentEngine.XlsxSheet("Sheet1", rows))
            }
        }
        if (sheets.isEmpty()) {
            throw ConversionException(ConversionError.EmptyDocument)
        }
        return sheets
    }

    internal fun parseBiff8Workbook(stream: ByteArray): List<OfficeDocumentEngine.XlsxSheet> {
        val buf = ByteBuffer.wrap(stream).order(ByteOrder.LITTLE_ENDIAN)
        val sheetHeaders = mutableListOf<Pair<Int, String>>() // streamOffset -> sheetName
        val sst = mutableListOf<String>()
        var codePageCharset: Charset = WIN_1252

        var offset = 0
        while (offset + 4 <= stream.size) {
            val recId = buf.getShort(offset).toInt() and 0xFFFF
            val recLen = buf.getShort(offset + 2).toInt() and 0xFFFF
            if (offset + 4 + recLen > stream.size) break

            when (recId) {
                0x0042 -> { // CODEPAGE
                    if (recLen >= 2) {
                        val cp = buf.getShort(offset + 4).toInt() and 0xFFFF
                        codePageCharset = when (cp) {
                            936 -> runCatching { Charset.forName("GB18030") }.getOrDefault(WIN_1252)
                            950 -> runCatching { Charset.forName("Big5") }.getOrDefault(WIN_1252)
                            932 -> runCatching { Charset.forName("Shift_JIS") }.getOrDefault(WIN_1252)
                            949 -> runCatching { Charset.forName("EUC-KR") }.getOrDefault(WIN_1252)
                            65001 -> Charsets.UTF_8
                            else -> runCatching { Charset.forName("windows-$cp") }.getOrDefault(WIN_1252)
                        }
                    }
                }
                0x0085 -> { // BOUNDSHEET
                    if (recLen >= 8) {
                        val bofOffset = buf.getInt(offset + 4)
                        val nameLen = stream[offset + 10].toInt() and 0xFF
                        val flags = stream[offset + 11].toInt() and 0xFF
                        val name = readBiffStringPayload(stream, offset + 12, offset + 4 + recLen, nameLen, (flags and 0x01) != 0, codePageCharset)
                            .ifBlank { "Sheet${sheetHeaders.size + 1}" }
                        sheetHeaders += bofOffset to name
                    }
                }
                0x00FC -> { // SST (+ optional CONTINUE 0x003C records)
                    val chunks = mutableListOf<Pair<Int, Int>>()
                    chunks += (offset + 4) to recLen
                    var lookahead = offset + 4 + recLen
                    while (lookahead + 4 <= stream.size) {
                        val nextId = buf.getShort(lookahead).toInt() and 0xFFFF
                        val nextLen = buf.getShort(lookahead + 2).toInt() and 0xFFFF
                        if (nextId != 0x003C || lookahead + 4 + nextLen > stream.size) break
                        chunks += (lookahead + 4) to nextLen
                        lookahead += 4 + nextLen
                    }
                    parseSstChunks(stream, chunks, sst, codePageCharset)
                    offset = lookahead
                    continue
                }
            }
            offset += 4 + recLen
        }

        if (sheetHeaders.isEmpty()) return emptyList()

        return sheetHeaders.map { (startOffset, name) ->
            val rowsMap = sortedMapOf<Int, MutableMap<Int, String>>()
            var pos = startOffset.coerceIn(0, stream.size)
            var started = false
            var lastFormulaCell: Pair<Int, Int>? = null

            while (pos + 4 <= stream.size) {
                val recId = buf.getShort(pos).toInt() and 0xFFFF
                val recLen = buf.getShort(pos + 2).toInt() and 0xFFFF
                if (pos + 4 + recLen > stream.size) break
                val dataPos = pos + 4
                val dataEnd = dataPos + recLen

                if (recId == 0x0809) {
                    if (started) break
                    started = true
                } else if (started) {
                    when (recId) {
                        0x000A -> break // EOF
                        0x00FD -> { // LABELSST
                            if (recLen >= 10) {
                                val r = buf.getShort(dataPos).toInt() and 0xFFFF
                                val c = buf.getShort(dataPos + 2).toInt() and 0xFFFF
                                val sstIdx = buf.getInt(dataPos + 6)
                                rowsMap.getOrPut(r) { mutableMapOf() }[c] = sst.getOrElse(sstIdx) { "" }
                            }
                        }
                        0x0204, 0x00D6 -> { // LABEL / RSTRING
                            if (recLen >= 9) {
                                val r = buf.getShort(dataPos).toInt() and 0xFFFF
                                val c = buf.getShort(dataPos + 2).toInt() and 0xFFFF
                                val charCount = buf.getShort(dataPos + 6).toInt() and 0xFFFF
                                val flags = stream[dataPos + 8].toInt() and 0xFF
                                val txt = readBiffStringPayload(stream, dataPos + 9, dataEnd, charCount, (flags and 0x01) != 0)
                                rowsMap.getOrPut(r) { mutableMapOf() }[c] = txt
                            }
                        }
                        0x0203 -> { // NUMBER
                            if (recLen >= 14) {
                                val r = buf.getShort(dataPos).toInt() and 0xFFFF
                                val c = buf.getShort(dataPos + 2).toInt() and 0xFFFF
                                val num = buf.getDouble(dataPos + 6)
                                rowsMap.getOrPut(r) { mutableMapOf() }[c] = formatNumber(num)
                            }
                        }
                        0x027E -> { // RK
                            if (recLen >= 10) {
                                val r = buf.getShort(dataPos).toInt() and 0xFFFF
                                val c = buf.getShort(dataPos + 2).toInt() and 0xFFFF
                                val rk = buf.getInt(dataPos + 6)
                                rowsMap.getOrPut(r) { mutableMapOf() }[c] = formatNumber(decodeRk(rk))
                            }
                        }
                        0x00BD -> { // MULRK
                            if (recLen >= 12) {
                                val r = buf.getShort(dataPos).toInt() and 0xFFFF
                                val firstCol = buf.getShort(dataPos + 2).toInt() and 0xFFFF
                                val colCount = (recLen - 6) / 6
                                for (idx in 0 until colCount) {
                                    val rk = buf.getInt(dataPos + 4 + idx * 6 + 2)
                                    rowsMap.getOrPut(r) { mutableMapOf() }[firstCol + idx] = formatNumber(decodeRk(rk))
                                }
                            }
                        }
                        0x0205 -> { // BOOLERR
                            if (recLen >= 8) {
                                val r = buf.getShort(dataPos).toInt() and 0xFFFF
                                val c = buf.getShort(dataPos + 2).toInt() and 0xFFFF
                                val v = stream[dataPos + 6].toInt() and 0xFF
                                val isErr = stream[dataPos + 7].toInt() != 0
                                if (!isErr) {
                                    rowsMap.getOrPut(r) { mutableMapOf() }[c] = if (v != 0) "true" else "false"
                                }
                            }
                        }
                        0x0006 -> { // FORMULA
                            if (recLen >= 14) {
                                val r = buf.getShort(dataPos).toInt() and 0xFFFF
                                val c = buf.getShort(dataPos + 2).toInt() and 0xFFFF
                                lastFormulaCell = null
                                val b6 = stream[dataPos + 12].toInt() and 0xFF
                                val b7 = stream[dataPos + 13].toInt() and 0xFF
                                if (b6 == 0xFF && b7 == 0xFF) {
                                    when (stream[dataPos + 6].toInt() and 0xFF) {
                                        0x00 -> lastFormulaCell = r to c // Cached STRING (0x0207) follows
                                        0x01 -> rowsMap.getOrPut(r) { mutableMapOf() }[c] =
                                            if (stream[dataPos + 8].toInt() != 0) "true" else "false"
                                        0x03 -> rowsMap.getOrPut(r) { mutableMapOf() }[c] = ""
                                    }
                                } else {
                                    val num = buf.getDouble(dataPos + 6)
                                    if (num.isFinite()) {
                                        rowsMap.getOrPut(r) { mutableMapOf() }[c] = formatNumber(num)
                                    }
                                }
                            }
                        }
                        0x0207 -> { // STRING (cached string result following FORMULA)
                            val target = lastFormulaCell
                            if (target != null && recLen >= 3) {
                                val charCount = buf.getShort(dataPos).toInt() and 0xFFFF
                                val flags = stream[dataPos + 2].toInt() and 0xFF
                                val txt = readBiffStringPayload(stream, dataPos + 3, dataEnd, charCount, (flags and 0x01) != 0, codePageCharset)
                                rowsMap.getOrPut(target.first) { mutableMapOf() }[target.second] = txt
                            }
                        }
                    }
                }
                pos = dataEnd
            }

            val maxRow = rowsMap.keys.maxOrNull() ?: -1
            val rows = if (maxRow < 0) {
                emptyList()
            } else {
                (0..maxRow).map { rIdx ->
                    val cols = rowsMap[rIdx].orEmpty()
                    val maxCol = cols.keys.maxOrNull() ?: -1
                    if (maxCol < 0) emptyList() else List(maxCol + 1) { cIdx -> cols[cIdx].orEmpty() }
                }.filter { row -> row.any { it.isNotEmpty() } }
            }
            OfficeDocumentEngine.XlsxSheet(name = name, rows = rows)
        }.filter { it.rows.isNotEmpty() }
    }

    private fun parseSstChunks(
        stream: ByteArray,
        chunks: List<Pair<Int, Int>>,
        out: MutableList<String>,
        codePageCharset: Charset = WIN_1252
    ) {
        if (chunks.isEmpty()) return
        val firstStart = chunks.first().first
        if (chunks.first().second < 8) return
        val uniqueCount = ByteBuffer.wrap(stream, firstStart + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.coerceIn(0, 200_000)

        var chunkIdx = 0
        var cur = chunks[0].first + 8
        var end = chunks[0].first + chunks[0].second

        fun ensureBytes(needed: Int): Boolean {
            if (cur + needed <= end) return true
            if (chunkIdx + 1 >= chunks.size) return false
            chunkIdx++
            cur = chunks[chunkIdx].first
            end = cur + chunks[chunkIdx].second
            return cur + needed <= end
        }

        fun readU8(): Int {
            if (!ensureBytes(1)) return 0
            return stream[cur++].toInt() and 0xFF
        }

        fun readU16(): Int {
            if (!ensureBytes(2)) return 0
            val v = (stream[cur].toInt() and 0xFF) or ((stream[cur + 1].toInt() and 0xFF) shl 8)
            cur += 2
            return v
        }

        fun readI32(): Int {
            if (!ensureBytes(4)) return 0
            val v = (stream[cur].toInt() and 0xFF) or
                ((stream[cur + 1].toInt() and 0xFF) shl 8) or
                ((stream[cur + 2].toInt() and 0xFF) shl 16) or
                ((stream[cur + 3].toInt() and 0xFF) shl 24)
            cur += 4
            return v
        }

        fun skipBytes(total: Int) {
            var rem = total
            while (rem > 0) {
                val avail = end - cur
                if (avail <= 0) {
                    if (chunkIdx + 1 >= chunks.size) return
                    chunkIdx++
                    cur = chunks[chunkIdx].first
                    end = cur + chunks[chunkIdx].second
                } else {
                    val step = min(rem, avail)
                    cur += step
                    rem -= step
                }
            }
        }

        repeat(uniqueCount) {
            if (!ensureBytes(3)) return
            val charCount = readU16()
            val flags = readU8()
            var isUtf16 = (flags and 0x01) != 0
            val hasExt = (flags and 0x04) != 0
            val hasRich = (flags and 0x08) != 0
            val rtCount = if (hasRich) readU16() else 0
            val extLen = if (hasExt) readI32() else 0

            val sb = StringBuilder(charCount)
            var remChars = charCount
            while (remChars > 0) {
                if (cur >= end) {
                    if (chunkIdx + 1 >= chunks.size) break
                    chunkIdx++
                    cur = chunks[chunkIdx].first
                    end = cur + chunks[chunkIdx].second
                    if (cur >= end) break
                    isUtf16 = (stream[cur++].toInt() and 0x01) != 0 // CONTINUE switches encoding byte!
                }
                val bytesPerChar = if (isUtf16) 2 else 1
                val availChars = (end - cur) / bytesPerChar
                if (availChars <= 0) break
                val takeChars = min(remChars, availChars)
                val takeBytes = takeChars * bytesPerChar
                sb.append(
                    if (isUtf16) String(stream, cur, takeBytes, Charsets.UTF_16LE)
                    else String(stream, cur, takeBytes, codePageCharset)
                )
                cur += takeBytes
                remChars -= takeChars
            }
            out += sb.toString()
            skipBytes(rtCount * 4 + extLen)
        }
    }

    private fun readBiffStringPayload(
        stream: ByteArray,
        start: Int,
        limit: Int,
        charCount: Int,
        isUtf16: Boolean,
        codePageCharset: Charset = WIN_1252
    ): String {
        if (start >= limit || charCount <= 0) return ""
        val bytesPerChar = if (isUtf16) 2 else 1
        val len = min(charCount * bytesPerChar, limit - start)
        val safeLen = if (isUtf16) len - (len % 2) else len
        return if (isUtf16) {
            String(stream, start, safeLen, Charsets.UTF_16LE)
        } else if (codePageCharset != WIN_1252) {
            String(stream, start, safeLen, codePageCharset)
        } else {
            DocumentConverter.decodeLegacy8BitText(stream, start, safeLen)
        }
    }

    private fun decodeRk(rk: Int): Double {
        val raw = if ((rk and 0x02) != 0) {
            (rk shr 2).toDouble()
        } else {
            val bits = (rk and -4).toLong() shl 32
            java.lang.Double.longBitsToDouble(bits)
        }
        return if ((rk and 0x01) != 0) raw / 100.0 else raw
    }

    private fun formatNumber(value: Double): String {
        val asLong = value.toLong()
        return if (value == asLong.toDouble()) {
            asLong.toString()
        } else {
            String.format(Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
        }
    }

    internal fun parseHtmlTablesToSheets(html: String): List<OfficeDocumentEngine.XlsxSheet> {
        fun parseRowsFromFragment(fragment: String): List<List<String>> =
            Regex("<tr[^>]*>([\\s\\S]*?)</tr>", RegexOption.IGNORE_CASE)
                .findAll(fragment)
                .map { trMatch ->
                    Regex("<t[dh][^>]*>([\\s\\S]*?)</t[dh]>", RegexOption.IGNORE_CASE)
                        .findAll(trMatch.groupValues[1])
                        .map { cellMatch ->
                            DocumentConverter.unescapeHtmlEntitiesFull(
                                cellMatch.groupValues[1].replace(Regex("<[^>]+>"), "")
                            ).trim()
                        }
                        .toList()
                }
                .filter { it.isNotEmpty() }
                .toList()

        val tableMatches = Regex("<table[^>]*>([\\s\\S]*?)</table>", RegexOption.IGNORE_CASE)
            .findAll(html)
            .toList()
        if (tableMatches.isNotEmpty()) {
            val sheets = tableMatches.mapIndexedNotNull { idx, match ->
                val rows = parseRowsFromFragment(match.groupValues[1])
                if (rows.isEmpty()) null else OfficeDocumentEngine.XlsxSheet("Sheet${idx + 1}", rows)
            }
            if (sheets.isNotEmpty()) return sheets
        }

        val rows = parseRowsFromFragment(html)
        return if (rows.isEmpty()) emptyList() else listOf(OfficeDocumentEngine.XlsxSheet("Sheet1", rows))
    }

    private fun parseSpreadsheetMlToSheets(xml: String): List<OfficeDocumentEngine.XlsxSheet> {
        fun parseXmlRows(fragment: String): List<List<String>> =
            Regex("<(?:ss:)?Row[^>]*>([\\s\\S]*?)</(?:ss:)?Row>", RegexOption.IGNORE_CASE)
                .findAll(fragment)
                .map { rowMatch ->
                    Regex("<(?:ss:)?Data[^>]*>([\\s\\S]*?)</(?:ss:)?Data>", RegexOption.IGNORE_CASE)
                        .findAll(rowMatch.groupValues[1])
                        .map {
                            DocumentConverter.unescapeHtmlEntitiesFull(
                                it.groupValues[1].replace(Regex("<[^>]+>"), "")
                            ).trim()
                        }
                        .toList()
                }
                .filter { it.isNotEmpty() }
                .toList()

        val wsMatches = Regex("<(?:ss:)?Worksheet\\b([^>]*)>([\\s\\S]*?)</(?:ss:)?Worksheet>", RegexOption.IGNORE_CASE)
            .findAll(xml)
            .toList()
        if (wsMatches.isNotEmpty()) {
            val nameRegex = Regex("""(?:ss:)?Name\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            val sheets = wsMatches.mapIndexedNotNull { idx, match ->
                val rows = parseXmlRows(match.groupValues[2])
                if (rows.isEmpty()) {
                    null
                } else {
                    val sheetName = nameRegex.find(match.groupValues[1])?.groupValues?.get(1)
                        ?.let { DocumentConverter.unescapeHtmlEntitiesFull(it).trim() }
                        ?.takeIf { it.isNotBlank() }
                        ?: "Sheet${idx + 1}"
                    OfficeDocumentEngine.XlsxSheet(sheetName, rows)
                }
            }
            if (sheets.isNotEmpty()) return sheets
        }

        val rows = parseXmlRows(xml)
        return if (rows.isEmpty()) emptyList() else listOf(OfficeDocumentEngine.XlsxSheet("Sheet1", rows))
    }
}

internal object LegacyPptParser {

    private val WIN_1252: Charset = Charset.forName("windows-1252")
    private const val MAX_LEGACY_PPT_BYTES = 64L * 1024L * 1024L
    internal const val MAX_PPT_CONTAINER_DEPTH = 64

    fun extractSlides(
        sourceFile: File,
        pptxParser: (File) -> List<OfficeDocumentEngine.PptxSlide>
    ): List<OfficeDocumentEngine.PptxSlide> {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            throw ConversionException(ConversionError.SourceMissing)
        }
        if (sourceFile.length() > MAX_LEGACY_PPT_BYTES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("64 MB"))
        }
        val bytes = sourceFile.readBytes()

        if (Ole2CompoundFile.hasMagic(bytes)) {
            val container = Ole2CompoundFile.open(bytes)
                ?: throw ConversionException(ConversionError.CorruptedFile)
            val docStream = container.readStream("PowerPoint Document")
                ?: throw ConversionException(ConversionError.CorruptedFile)
            val slides = parsePowerPointDocumentStream(docStream)
            if (slides.isEmpty()) {
                throw ConversionException(ConversionError.EmptyDocument)
            }
            return slides
        }

        // Renamed OOXML (.pptx saved with .ppt extension)
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            val isPptx = runCatching { ZipFile(sourceFile).use { it.getEntry("ppt/presentation.xml") != null } }.getOrDefault(false)
            if (isPptx) return pptxParser(sourceFile)
        }

        throw ConversionException(ConversionError.UnsupportedConversion(sourceLabel = "PPT"))
    }

    internal fun parsePowerPointDocumentStream(stream: ByteArray): List<OfficeDocumentEngine.PptxSlide> {
        val buf = ByteBuffer.wrap(stream).order(ByteOrder.LITTLE_ENDIAN)
        val slides = mutableListOf<OfficeDocumentEngine.PptxSlide>()

        fun collectTextAtoms(start: Int, end: Int, sink: MutableList<String>, depth: Int = 0) {
            if (depth > MAX_PPT_CONTAINER_DEPTH) return
            var pos = start
            while (pos + 8 <= end) {
                val verInst = buf.getShort(pos).toInt() and 0xFFFF
                val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
                val recLen = buf.getInt(pos + 4).toLong() and 0xFFFF_FFFFL
                val payloadStart = pos + 8
                val payloadEnd = min(end.toLong(), payloadStart + recLen).toInt()
                if (payloadEnd < payloadStart) break

                val isContainer = (verInst and 0x0F) == 0x0F
                if (isContainer) {
                    collectTextAtoms(payloadStart, payloadEnd, sink, depth + 1)
                } else if (recType == 0x0FA0) { // TextCharsAtom (UTF-16LE)
                    val safeLen = (payloadEnd - payloadStart) - ((payloadEnd - payloadStart) % 2)
                    val txt = String(stream, payloadStart, safeLen, Charsets.UTF_16LE)
                    addLines(txt, sink)
                } else if (recType == 0x0FA8) { // TextBytesAtom (compressed 8-bit / CJK ANSI)
                    val txt = DocumentConverter.decodeLegacy8BitText(stream, payloadStart, payloadEnd - payloadStart)
                    addLines(txt, sink)
                }
                pos = payloadEnd
            }
        }

        // Top-level walk: group text by Slide containers (0x03EE) when present
        var pos = 0
        var slideIndex = 1
        while (pos + 8 <= stream.size) {
            val verInst = buf.getShort(pos).toInt() and 0xFFFF
            val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
            val recLen = buf.getInt(pos + 4).toLong() and 0xFFFF_FFFFL
            val payloadStart = pos + 8
            val payloadEnd = min(stream.size.toLong(), payloadStart + recLen).toInt()
            if (payloadEnd < payloadStart) break

            if (recType == 0x03EE || recType == 0x03F8) { // Slide or MainMaster container
                val lines = mutableListOf<String>()
                collectTextAtoms(payloadStart, payloadEnd, lines)
                if (recType == 0x03EE && lines.isNotEmpty()) {
                    slides += OfficeDocumentEngine.PptxSlide(index = slideIndex++, lines = lines.distinct(), notes = "")
                }
            } else if ((verInst and 0x0F) == 0x0F && recType == 0x03E8) {
                // Document container: descend in case slides live inside
                var docPos = payloadStart
                while (docPos + 8 <= payloadEnd) {
                    val cType = buf.getShort(docPos + 2).toInt() and 0xFFFF
                    val cLen = buf.getInt(docPos + 4).toLong() and 0xFFFF_FFFFL
                    val cStart = docPos + 8
                    val cEnd = min(payloadEnd.toLong(), cStart + cLen).toInt()
                    if (cEnd < cStart) break
                    if (cType == 0x0FF0) { // SlideListWithText — split per SlidePersistAtom (0x03F3)
                        if (slides.isEmpty()) {
                            var slPos = cStart
                            var currentSlideLines = mutableListOf<String>()
                            fun flushSlide() {
                                if (currentSlideLines.isNotEmpty()) {
                                    slides += OfficeDocumentEngine.PptxSlide(
                                        index = slideIndex++,
                                        lines = currentSlideLines.distinct(),
                                        notes = ""
                                    )
                                    currentSlideLines = mutableListOf()
                                }
                            }
                            while (slPos + 8 <= cEnd) {
                                val rVerInst = buf.getShort(slPos).toInt() and 0xFFFF
                                val rType = buf.getShort(slPos + 2).toInt() and 0xFFFF
                                val rLen = buf.getInt(slPos + 4).toLong() and 0xFFFF_FFFFL
                                val rStart = slPos + 8
                                val rEnd = min(cEnd.toLong(), rStart + rLen).toInt()
                                if (rEnd < rStart) break
                                when {
                                    rType == 0x03F3 -> flushSlide() // SlidePersistAtom marks a new slide
                                    (rVerInst and 0x0F) == 0x0F -> collectTextAtoms(rStart, rEnd, currentSlideLines)
                                    rType == 0x0FA0 -> {
                                        val safeLen = (rEnd - rStart) - ((rEnd - rStart) % 2)
                                        addLines(String(stream, rStart, safeLen, Charsets.UTF_16LE), currentSlideLines)
                                    }
                                    rType == 0x0FA8 -> {
                                        addLines(DocumentConverter.decodeLegacy8BitText(stream, rStart, rEnd - rStart), currentSlideLines)
                                    }
                                }
                                slPos = rEnd
                            }
                            flushSlide()
                        }
                    }
                    docPos = cEnd
                }
            }
            pos = payloadEnd
        }

        if (slides.isEmpty()) {
            val allLines = mutableListOf<String>()
            collectTextAtoms(0, stream.size, allLines)
            if (allLines.isNotEmpty()) {
                slides += OfficeDocumentEngine.PptxSlide(index = 1, lines = allLines.distinct(), notes = "")
            }
        }
        return slides
    }

    private fun addLines(raw: String, sink: MutableList<String>) {
        raw.replace('\r', '\n')
            .replace('\u000B', '\n')
            .lines()
            .map { line -> line.filter { it >= ' ' || it == '\t' }.trim() }
            .filter { it.isNotEmpty() }
            .forEach { sink += it }
    }
}
