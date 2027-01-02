package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import org.xml.sax.InputSource
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.nio.charset.Charset
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.min

/**
 * Streaming byte-budget guards for archive/container entry reads.
 * Never trusts forgeable archive header sizes such as [java.util.zip.ZipEntry.size].
 */
internal object BoundedStreamReader {
    private const val BUFFER_SIZE = 16 * 1024

    fun readBoundedBytes(input: InputStream, maxBytes: Long, label: String): ByteArray {
        if (maxBytes < 0L || maxBytes > Int.MAX_VALUE.toLong()) {
            throw ConversionException(ConversionError.InvalidParameters("$label maxBytes=$maxBytes"))
        }

        val buf = ByteArray(BUFFER_SIZE)
        val out = ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val remaining = maxBytes - total
            val requestLen = if (remaining >= buf.size.toLong()) {
                buf.size
            } else {
                (remaining + 1L).toInt()
            }
            val read = input.read(buf, 0, requestLen)
            if (read < 0) break
            if (read == 0) continue
            total += read.toLong()
            if (total > maxBytes) {
                throw ConversionException(ConversionError.FileSizeLimitExceeded("$maxBytes B"))
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    fun copyBounded(input: InputStream, output: OutputStream, maxBytes: Long, label: String): Long {
        if (maxBytes < 0L) {
            throw ConversionException(ConversionError.InvalidParameters("$label maxBytes=$maxBytes"))
        }

        val buf = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val remaining = maxBytes - total
            val requestLen = if (remaining >= buf.size.toLong()) {
                buf.size
            } else {
                min(buf.size.toLong(), remaining + 1L).toInt()
            }
            val read = input.read(buf, 0, requestLen)
            if (read < 0) break
            if (read == 0) continue
            total += read.toLong()
            if (total > maxBytes) {
                throw ConversionException(ConversionError.FileSizeLimitExceeded("$maxBytes B"))
            }
            output.write(buf, 0, read)
        }
        return total
    }
}

/**
 * Hardened JAXP DocumentBuilder factory and DTD entity-expansion preflight checks.
 */
internal object SafeXmlGuards {
    private val ENTITY_DECL_REGEX = Regex("""<!\s*ENTITY\b""", RegexOption.IGNORE_CASE)
    private const val SCAN_CHUNK_BYTES = 64 * 1024
    private const val SCAN_OVERLAP_BYTES = 64
    private const val ENTITY_KEYWORD_LOWER = "entity"
    private const val STATE_MATCHED_ENTITY = 8

    private data class ScanEncoding(
        val charset: Charset,
        val bomLength: Int,
        val unitBytes: Int
    )

    fun newSafeDocumentBuilder(
        namespaceAware: Boolean = true,
        disallowDoctype: Boolean = false
    ): DocumentBuilder {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = namespaceAware
            isExpandEntityReferences = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            if (disallowDoctype) {
                runCatching {
                    setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                }
            }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { isXIncludeAware = false }
        }
        return factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> InputSource(StringReader("")) }
        }
    }

    fun rejectEntityDeclarations(xmlText: String) {
        if (ENTITY_DECL_REGEX.containsMatchIn(xmlText)) {
            throw ConversionException(ConversionError.UnsafeContentBlocked)
        }
    }

    fun rejectEntityDeclarations(xmlBytes: ByteArray) {
        if (xmlBytes.isEmpty()) return
        val encoding = detectScanEncoding(xmlBytes)
        val total = xmlBytes.size
        var offset = encoding.bomLength
        if (offset >= total) return

        var pendingState = 0
        while (offset < total) {
            val remaining = total - offset
            val isLast = remaining <= SCAN_CHUNK_BYTES
            val chunkLen = if (isLast) {
                remaining
            } else {
                (SCAN_CHUNK_BYTES / encoding.unitBytes) * encoding.unitBytes
            }
            val chunk = String(xmlBytes, offset, chunkLen, encoding.charset)
            if (ENTITY_DECL_REGEX.containsMatchIn(chunk)) {
                throw ConversionException(ConversionError.UnsafeContentBlocked)
            }
            val nonOverlapEnd = if (isLast) {
                chunk.length
            } else {
                val overlapUnits = SCAN_OVERLAP_BYTES / encoding.unitBytes
                if (encoding.unitBytes == 4) {
                    var idx = chunk.length
                    repeat(overlapUnits) {
                        if (idx > 0) {
                            idx -= if (
                                idx >= 2 &&
                                Character.isLowSurrogate(chunk[idx - 1]) &&
                                Character.isHighSurrogate(chunk[idx - 2])
                            ) 2 else 1
                        }
                    }
                    idx
                } else {
                    (chunk.length - overlapUnits).coerceAtLeast(0)
                }
            }
            // Also track <! + arbitrary-length whitespace across chunks so >64-byte whitespace cannot evade overlap.
            pendingState = advanceEntityDeclState(chunk, nonOverlapEnd, pendingState)
            if (isLast) {
                if (pendingState == STATE_MATCHED_ENTITY) {
                    throw ConversionException(ConversionError.UnsafeContentBlocked)
                }
                break
            }
            offset += chunkLen - SCAN_OVERLAP_BYTES
        }
    }

    private fun advanceEntityDeclState(chunk: String, endIndex: Int, initialState: Int): Int {
        var state = initialState
        for (i in 0 until endIndex) {
            val ch = chunk[i]
            when (state) {
                0 -> if (ch == '<') state = 1
                1 -> state = when (ch) {
                    '!' -> 2
                    '<' -> 1
                    else -> 0
                }
                2 -> state = when {
                    ch.isWhitespace() -> 2
                    ch == 'e' || ch == 'E' -> 3
                    ch == '<' -> 1
                    else -> 0
                }
                in 3..7 -> {
                    val lower = ENTITY_KEYWORD_LOWER[state - 2]
                    val upper = (lower.code - 32).toChar()
                    state = when {
                        ch == lower || ch == upper -> state + 1
                        ch == '<' -> 1
                        else -> 0
                    }
                }
                STATE_MATCHED_ENTITY -> {
                    if (!isAsciiWordChar(ch)) {
                        throw ConversionException(ConversionError.UnsafeContentBlocked)
                    }
                    state = 0
                }
            }
        }
        return state
    }

    private fun isAsciiWordChar(ch: Char): Boolean =
        ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '_'

    private fun detectScanEncoding(bytes: ByteArray): ScanEncoding {
        val n = bytes.size
        // Honor XML 1.0 BOM and null-byte encoding auto-detection so UTF-16/UTF-32 payloads
        // cannot slip past ASCII entity-declaration scanning.
        return when {
            n >= 4 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() &&
                bytes[2] == 0x00.toByte() && bytes[3] == 0x00.toByte() ->
                ScanEncoding(Charset.forName("UTF-32LE"), bomLength = 4, unitBytes = 4)
            n >= 4 && bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
                bytes[2] == 0xFE.toByte() && bytes[3] == 0xFF.toByte() ->
                ScanEncoding(Charset.forName("UTF-32BE"), bomLength = 4, unitBytes = 4)
            n >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                ScanEncoding(Charsets.UTF_16LE, bomLength = 2, unitBytes = 2)
            n >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                ScanEncoding(Charsets.UTF_16BE, bomLength = 2, unitBytes = 2)
            n >= 4 && bytes[1] == 0x00.toByte() && bytes[2] == 0x00.toByte() &&
                bytes[3] == 0x00.toByte() ->
                ScanEncoding(Charset.forName("UTF-32LE"), bomLength = 0, unitBytes = 4)
            n >= 4 && bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
                bytes[2] == 0x00.toByte() ->
                ScanEncoding(Charset.forName("UTF-32BE"), bomLength = 0, unitBytes = 4)
            n >= 2 && bytes[0] != 0x00.toByte() && bytes[1] == 0x00.toByte() ->
                ScanEncoding(Charsets.UTF_16LE, bomLength = 0, unitBytes = 2)
            n >= 2 && bytes[0] == 0x00.toByte() && bytes[1] != 0x00.toByte() ->
                ScanEncoding(Charsets.UTF_16BE, bomLength = 0, unitBytes = 2)
            else ->
                ScanEncoding(Charsets.ISO_8859_1, bomLength = 0, unitBytes = 1)
        }
    }
}
