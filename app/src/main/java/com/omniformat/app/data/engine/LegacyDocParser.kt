package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.zip.ZipFile
import kotlin.math.min

/**
 * Pure offline reader for legacy Word `.doc` files:
 * 1. Binary MS-DOC Compound Binary File Format (`[MS-CFB]` + `[MS-DOC]` FIB + CLX Piece Table).
 * 2. Transparent fallbacks for renamed `.doc` variants: RTF (`{\rtf`), HTML, Word 2003 XML,
 *    MHTML, and misnamed OOXML `.docx`.
 */
internal object LegacyDocParser {

    private const val MAX_LEGACY_DOC_BYTES = 64L * 1024L * 1024L

    fun extractBlocks(
        sourceFile: File,
        documentConverter: DocumentConverter,
        docxBlockParser: (File) -> List<OfficeDocumentEngine.DocxBlock>
    ): List<OfficeDocumentEngine.DocxBlock> {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            throw ConversionException(ConversionError.SourceMissing)
        }
        if (sourceFile.length() > MAX_LEGACY_DOC_BYTES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("64 MB"))
        }
        val bytes = sourceFile.readBytes()

        if (Ole2CompoundFile.hasMagic(bytes)) {
            val container = Ole2CompoundFile.open(bytes)
                ?: throw ConversionException(ConversionError.CorruptedFile)
            val rawText = extractTextFromOle2Word(container)
            val textBlocks = plainTextToBlocks(rawText)
            val embeddedImages = extractEmbeddedImagesFromOle2(container)
            val blocks = textBlocks + embeddedImages
            if (blocks.isEmpty()) {
                throw ConversionException(ConversionError.EmptyDocument)
            }
            return blocks
        }

        // Renamed OOXML (.docx saved with .doc extension)
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            val docxCheck = runCatching {
                ZipFile(sourceFile).use { it.getEntry("word/document.xml") != null }
            }.getOrDefault(false)
            if (docxCheck) {
                return docxBlockParser(sourceFile)
            }
        }

        val text = documentConverter.readTextWithCharsetFallback(
            sourceFile,
            isHtml = lowerBytesLookHtml(bytes)
        )
        val trimmed = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        val lowerHead = trimmed.take(512).lowercase()

        // Disguised HTML / MHTML saved with .doc extension: preserve full headings, tables, styles & images
        if (lowerHead.contains("multipart/related") && lowerHead.contains("mime-version:")) {
            val htmlBody = extractRawHtmlBodyFromMhtml(trimmed)
            val rich = documentConverter.parseHtmlToRichBlocks(htmlBody, baseDir = sourceFile.parentFile)
            if (rich.isNotEmpty()) return rich
        } else if (lowerHead.startsWith("<!doctype") || lowerHead.startsWith("<html")) {
            val rich = documentConverter.parseHtmlToRichBlocks(trimmed, baseDir = sourceFile.parentFile)
            if (rich.isNotEmpty()) return rich
        }

        val extracted = when {
            lowerHead.startsWith("{\\rtf") -> SpecializedDocumentEngine.parseRtfBytesToPlainText(bytes)
            lowerHead.contains("<w:worddocument") || lowerHead.startsWith("<?xml") ->
                stripXmlOrHtmlToText(trimmed)
            else -> trimmed
        }

        val blocks = plainTextToBlocks(extracted)
        if (blocks.isEmpty()) {
            throw ConversionException(ConversionError.EmptyDocument)
        }
        return blocks
    }

    private fun lowerBytesLookHtml(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, min(bytes.size, 256), Charsets.ISO_8859_1).trimStart().lowercase()
        return head.startsWith("<!doctype") || head.startsWith("<html")
    }

    private fun extractTextFromOle2Word(container: Ole2CompoundFile): String {
        val wordDoc = container.readStream("WordDocument")
            ?: throw ConversionException(ConversionError.CorruptedFile)
        if (wordDoc.size < 0x40) {
            throw ConversionException(ConversionError.CorruptedFile)
        }

        val wBuf = ByteBuffer.wrap(wordDoc).order(ByteOrder.LITTLE_ENDIAN)
        val nFib = wBuf.getShort(0x02).toInt() and 0xFFFF
        val lid = wBuf.getShort(0x06).toInt() and 0xFFFF
        val flags = wBuf.getShort(0x0A).toInt() and 0xFFFF
        if ((flags and 0x0100) != 0) {
            throw ConversionException(ConversionError.PasswordRequired)
        }

        val tableStreamName = if ((flags and 0x0200) != 0) "1Table" else "0Table"
        val tableBytes = container.readStream(tableStreamName) ?: ByteArray(0)
        val ccpText = if (wordDoc.size >= 0x50) wBuf.getInt(0x4C) else 0

        if (nFib >= 0x00C1 && wordDoc.size >= 0x01AA && tableBytes.isNotEmpty()) {
            val fcClx = wBuf.getInt(0x01A2).toLong() and 0xFFFF_FFFFL
            val lcbClx = wBuf.getInt(0x01A6).toLong() and 0xFFFF_FFFFL
            if (lcbClx > 0 && fcClx + lcbClx <= tableBytes.size) {
                val clxText = extractPiecesFromClx(wordDoc, tableBytes, fcClx.toInt(), lcbClx.toInt(), lid)
                if (clxText.isNotEmpty()) {
                    val mainBody = if (ccpText in 1..clxText.length) clxText.substring(0, ccpText) else clxText
                    return cleanWordControlCharacters(mainBody)
                }
            }
        }

        // Legacy Word 6.0 / 95 direct byte range fallback [fcMin..fcMac]
        val fcMin = wBuf.getInt(0x18).coerceAtLeast(0x180)
        val fcMac = wBuf.getInt(0x1C).coerceIn(fcMin, wordDoc.size)
        if (fcMac > fcMin) {
            val rawSlice = wordDoc.copyOfRange(fcMin, fcMac)
            val decoded = if (looksLikeUtf16Le(rawSlice)) {
                String(rawSlice, Charsets.UTF_16LE)
            } else {
                DocumentConverter.decodeLegacy8BitText(rawSlice, 0, rawSlice.size, lid)
            }
            return cleanWordControlCharacters(decoded)
        }
        return ""
    }

    private fun extractPiecesFromClx(
        wordDoc: ByteArray,
        tableBytes: ByteArray,
        fcClx: Int,
        lcbClx: Int,
        lid: Int
    ): String {
        val tBuf = ByteBuffer.wrap(tableBytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = fcClx
        val end = min(tableBytes.size, fcClx + lcbClx)

        while (pos < end && (tableBytes[pos].toInt() and 0xFF) == 0x01) {
            if (pos + 3 > end) return ""
            val cbGrpprl = tBuf.getShort(pos + 1).toInt() and 0xFFFF
            pos += 3 + cbGrpprl
        }
        if (pos + 5 > end || (tableBytes[pos].toInt() and 0xFF) != 0x02) return ""

        val pcdtLen = tBuf.getInt(pos + 1)
        pos += 5
        val pcdtEnd = min(end, pos + pcdtLen)
        val pieceCount = (pcdtLen - 4) / 12
        if (pieceCount <= 0 || pos + (pieceCount + 1) * 4 + pieceCount * 8 > pcdtEnd) return ""

        val cps = IntArray(pieceCount + 1) { i -> tBuf.getInt(pos + i * 4) }
        val pcdsStart = pos + (pieceCount + 1) * 4
        val sb = StringBuilder()

        for (i in 0 until pieceCount) {
            val charCount = (cps[i + 1] - cps[i]).coerceAtLeast(0)
            if (charCount == 0) continue

            val fc = tBuf.getInt(pcdsStart + i * 8 + 2).toLong() and 0xFFFF_FFFFL
            val isCompressed = (fc and 0x4000_0000L) != 0L
            if (isCompressed) {
                val byteOffset = ((fc and 0x3FFF_FFFFL) ushr 1).toInt()
                if (byteOffset in wordDoc.indices) {
                    val safeLen = min(charCount, wordDoc.size - byteOffset)
                    sb.append(DocumentConverter.decodeLegacy8BitText(wordDoc, byteOffset, safeLen, lid))
                }
            } else {
                val byteOffset = (fc and 0x3FFF_FFFFL).toInt()
                val byteLen = charCount * 2
                if (byteOffset in wordDoc.indices) {
                    val safeLen = min(byteLen, wordDoc.size - byteOffset)
                    sb.append(String(wordDoc, byteOffset, safeLen - (safeLen % 2), Charsets.UTF_16LE))
                }
            }
        }
        return sb.toString()
    }

    internal fun cleanWordControlCharacters(raw: String): String {
        val sb = StringBuilder(raw.length)
        // Each stack entry tracks whether that nested field is currently inside its instruction part (0x13..0x14).
        val fieldInstructionStack = ArrayDeque<Boolean>()
        var consecutiveBells = 0

        for (ch in raw) {
            when (ch.code) {
                0x13 -> { // Field begin
                    fieldInstructionStack.addLast(true)
                    consecutiveBells = 0
                }
                0x14 -> { // Field separator (switch top field from instruction to displayed result)
                    if (fieldInstructionStack.isNotEmpty()) {
                        fieldInstructionStack[fieldInstructionStack.lastIndex] = false
                    }
                    consecutiveBells = 0
                }
                0x15 -> { // Field end
                    if (fieldInstructionStack.isNotEmpty()) {
                        fieldInstructionStack.removeLast()
                    }
                    consecutiveBells = 0
                }
                else -> {
                    if (fieldInstructionStack.any { it }) continue
                    when (ch.code) {
                        0x0D, 0x0B -> {
                            consecutiveBells = 0
                            sb.append('\n')
                        }
                        0x0A -> {
                            consecutiveBells = 0
                            if (sb.lastOrNull() != '\n') sb.append('\n')
                        }
                        0x0C -> {
                            consecutiveBells = 0
                            sb.append("\n\u000C\n")
                        }
                        0x07 -> {
                            consecutiveBells++
                            if (consecutiveBells >= 2) {
                                if (sb.endsWith(" | ")) sb.setLength(sb.length - 3)
                                sb.append('\n')
                                consecutiveBells = 0
                            } else {
                                sb.append(" | ")
                            }
                        }
                        0x09 -> {
                            consecutiveBells = 0
                            sb.append('\t')
                        }
                        in 0x01..0x08 -> consecutiveBells = 0
                        else -> {
                            consecutiveBells = 0
                            if (ch.code >= 0x20) sb.append(ch)
                        }
                    }
                }
            }
        }
        return sb.toString()
            .replace(Regex(" \\| \\n"), "\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private fun looksLikeUtf16Le(bytes: ByteArray): Boolean {
        if (bytes.size < 16) return false
        var zeroOdd = 0
        val pairs = min(64, bytes.size / 2)
        for (i in 0 until pairs) {
            if (bytes[i * 2 + 1].toInt() == 0 && bytes[i * 2].toInt() in 0x20..0x7E) zeroOdd++
        }
        return zeroOdd >= pairs / 3
    }

    private fun plainTextToBlocks(rawText: String): List<OfficeDocumentEngine.DocxBlock> {
        val blocks = mutableListOf<OfficeDocumentEngine.DocxBlock>()
        val paragraphBuf = mutableListOf<String>()
        var pendingPageBreak = false
        val headingPattern = Regex("^(第[零〇一二两三四五六七八九十百0-9]+[章节条款回]|\\d+(?:\\.\\d+){0,2}[\\s、.])\\s*\\S{2,38}$")

        fun flushParagraph() {
            if (paragraphBuf.isNotEmpty()) {
                val joined = paragraphBuf.joinToString("\n").trim()
                if (joined.isNotBlank()) {
                    val isSingleHeading = paragraphBuf.size == 1 &&
                        headingPattern.matches(joined) &&
                        !joined.endsWith("。") && !joined.endsWith(".")
                    blocks += OfficeDocumentEngine.DocxBlock(
                        text = joined,
                        headingLevel = if (isSingleHeading) 2 else 0,
                        pageBreakBefore = pendingPageBreak
                    )
                    pendingPageBreak = false
                }
                paragraphBuf.clear()
            }
        }

        for (line in rawText.replace("\r\n", "\n").lines()) {
            val clean = line.trim()
            if (clean == "\u000C") {
                flushParagraph()
                if (blocks.isNotEmpty()) pendingPageBreak = true
            } else if (clean.isEmpty()) {
                flushParagraph()
            } else if (clean.contains(" | ")) {
                flushParagraph()
                val cells = clean.split(" | ").map { it.trim() }
                val last = blocks.lastOrNull()
                if (last != null && last.tableRows.isNotEmpty() && !pendingPageBreak) {
                    blocks[blocks.lastIndex] = last.copy(tableRows = last.tableRows + listOf(cells))
                } else {
                    blocks += OfficeDocumentEngine.DocxBlock(
                        text = "",
                        tableRows = listOf(cells),
                        pageBreakBefore = pendingPageBreak
                    )
                    pendingPageBreak = false
                }
            } else {
                paragraphBuf += clean
            }
        }
        flushParagraph()
        return blocks
    }

    /**
     * Scans OLE2 `Data` / `Pictures` streams for embedded PNG & JPEG BLIP payloads so legacy `.doc`
     * illustrations are preserved during `.doc -> DOCX / PDF` conversion.
     */
    private fun extractEmbeddedImagesFromOle2(container: Ole2CompoundFile): List<OfficeDocumentEngine.DocxBlock> {
        val out = mutableListOf<OfficeDocumentEngine.DocxBlock>()
        val candidateStreams = listOf("Data", "Pictures", "WordDocument")
        for (streamName in candidateStreams) {
            if (out.size >= 24) break
            val data = container.readStream(streamName) ?: continue
            if (data.size < 64) continue
            var i = 0
            while (i + 16 < data.size && out.size < 24) {
                // PNG signature: 89 50 4E 47 0D 0A 1A 0A ... IEND + 4-byte CRC
                if (data[i] == 0x89.toByte() && data[i + 1] == 0x50.toByte() &&
                    data[i + 2] == 0x4E.toByte() && data[i + 3] == 0x47.toByte() &&
                    data[i + 4] == 0x0D.toByte() && data[i + 5] == 0x0A.toByte() &&
                    data[i + 6] == 0x1A.toByte() && data[i + 7] == 0x0A.toByte()
                ) {
                    val end = findPngEndOffset(data, i)
                    if (end > i + 64 && end - i <= 12 * 1024 * 1024) {
                        out += OfficeDocumentEngine.DocxBlock(
                            imageBytes = data.copyOfRange(i, end),
                            imageMime = "image/png",
                            imageName = "doc_img_${out.size + 1}.png",
                            imageAlignment = 1
                        )
                        i = end
                        continue
                    }
                }
                // JPEG SOI + APP0/APP1/DQT/SOF0 marker: FF D8 FF (E0|E1|DB|C0|C2)
                if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD8.toByte() && data[i + 2] == 0xFF.toByte()) {
                    val m = data[i + 3].toInt() and 0xFF
                    if (m == 0xE0 || m == 0xE1 || m == 0xDB || m == 0xC0 || m == 0xC2) {
                        val end = findJpegEndOffset(data, i)
                        if (end > i + 128 && end - i <= 12 * 1024 * 1024) {
                            out += OfficeDocumentEngine.DocxBlock(
                                imageBytes = data.copyOfRange(i, end),
                                imageMime = "image/jpeg",
                                imageName = "doc_img_${out.size + 1}.jpg",
                                imageAlignment = 1
                            )
                            i = end
                            continue
                        }
                    }
                }
                i++
            }
        }
        return out
    }

    private fun findPngEndOffset(data: ByteArray, start: Int): Int {
        var pos = start + 8
        while (pos + 12 <= data.size) {
            val len = ((data[pos].toInt() and 0xFF) shl 24) or
                ((data[pos + 1].toInt() and 0xFF) shl 16) or
                ((data[pos + 2].toInt() and 0xFF) shl 8) or
                (data[pos + 3].toInt() and 0xFF)
            if (len < 0 || pos + 12L + len > data.size) return -1
            val isIend = data[pos + 4] == 'I'.code.toByte() && data[pos + 5] == 'E'.code.toByte() &&
                data[pos + 6] == 'N'.code.toByte() && data[pos + 7] == 'D'.code.toByte()
            pos += 12 + len
            if (isIend) return pos
        }
        return -1
    }

    private fun findJpegEndOffset(data: ByteArray, start: Int): Int {
        var pos = start + 2
        val maxEnd = min(data.size, start + 12 * 1024 * 1024)
        while (pos + 2 <= maxEnd) {
            if (data[pos] != 0xFF.toByte()) {
                pos++
                continue
            }
            while (pos < maxEnd && data[pos] == 0xFF.toByte()) pos++
            if (pos >= maxEnd) return -1
            val marker = data[pos++].toInt() and 0xFF
            if (marker == 0xD9) return pos
            if (marker == 0xDA) {
                // Scan entropy data until EOI (FF D9)
                while (pos + 1 < maxEnd) {
                    if (data[pos] == 0xFF.toByte() && data[pos + 1] == 0xD9.toByte()) {
                        return pos + 2
                    }
                    pos++
                }
                return -1
            }
            if (marker in 0xD0..0xD7 || marker == 0x01) continue
            if (pos + 2 > maxEnd) return -1
            val segLen = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            if (segLen < 2 || pos + segLen > maxEnd) return -1
            pos += segLen
        }
        return -1
    }

    private fun extractRawHtmlBodyFromMhtml(mhtml: String): String {
        val boundaryMatch = Regex("boundary=\"?([^\";\\r\\n]+)\"?", RegexOption.IGNORE_CASE).find(mhtml)
        val htmlPart = if (boundaryMatch != null) {
            mhtml.split("--${boundaryMatch.groupValues[1]}")
                .firstOrNull { it.contains("text/html", ignoreCase = true) } ?: mhtml
        } else {
            mhtml
        }
        val body = htmlPart.substringAfter("\r\n\r\n", htmlPart.substringAfter("\n\n", htmlPart))
        return body.replace("=\r\n", "").replace("=\n", "")
    }

    private fun stripXmlOrHtmlToText(markup: String): String {
        val clean = markup
            .replace(Regex("<(style|script|head)[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</(p|div|li|h[1-6]|tr|w:p)>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<t[dh][^>]*>", RegexOption.IGNORE_CASE), " | ")
            .replace(Regex("<[^>]+>"), "")
        return DocumentConverter.unescapeHtmlEntitiesFull(clean)
    }
}
