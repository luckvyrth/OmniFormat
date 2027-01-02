package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * RFC 5322 EML & MHTML/MHT MIME container engine extracted from [SpecializedDocumentEngine].
 */
internal class EmailArchiveDocumentEngine(
    private val documentConverter: DocumentConverter,
    private val officeDocumentEngine: OfficeDocumentEngine
) {
    private data class MimePart(
        val headers: Map<String, String>,
        val rawBody: ByteArray
    ) {
        val contentType: String get() = headers["content-type"]?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val charsetName: String? get() = extractHeaderParam(headers["content-type"], "charset")
        val boundary: String? get() = extractHeaderParam(headers["content-type"], "boundary")
        val encoding: String get() = headers["content-transfer-encoding"]?.trim()?.lowercase().orEmpty()
        val contentId: String get() = headers["content-id"]?.trim()?.trim('<', '>')?.lowercase().orEmpty()
        val contentLocation: String get() = headers["content-location"]?.trim().orEmpty()
        val fileName: String? get() = extractHeaderParam(headers["content-disposition"], "filename")
            ?: extractHeaderParam(headers["content-type"], "name")
        val isAttachment: Boolean get() = headers["content-disposition"]?.lowercase()?.startsWith("attachment") == true ||
            (!fileName.isNullOrBlank() && !contentType.startsWith("text/"))
    }

    suspend fun convertMimeContainer(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        if (sourceFile.length() > SpecializedDocSupport.MAX_SPECIALIZED_TEXT_BYTES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("48 MB"))
        }
        val rawBytes = sourceFile.readBytes()
        val rootPart = parseMimePart(rawBytes)
        val leafParts = flattenMimeParts(rootPart)
        onProgress(0.45f)

        val subject = decodeRfc2047(rootPart.headers["subject"].orEmpty()).ifBlank { baseTitle }
        val from = decodeRfc2047(rootPart.headers["from"].orEmpty())
        val to = decodeRfc2047(rootPart.headers["to"].orEmpty())
        val date = rootPart.headers["date"].orEmpty()

        val htmlPart = leafParts.firstOrNull { it.contentType == "text/html" }
        val textPart = leafParts.firstOrNull { it.contentType == "text/plain" }

        if (targetFormat == FileFormat.ZIP) {
            val attachments = leafParts.filter { it.isAttachment || (it !== htmlPart && it !== textPart) }
            val packList = attachments.ifEmpty { leafParts }
            ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                val usedNames = mutableSetOf<String>()
                packList.forEachIndexed { idx, part ->
                    val ext = SpecializedDocSupport.mimeTypeToExt(part.contentType)
                    val base = part.fileName?.let(::decodeRfc2047)?.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                        ?: "part_${idx + 1}.$ext"
                    var finalName = base
                    var suffix = 2
                    while (!usedNames.add(finalName)) {
                        finalName = "${suffix}_$base"
                        suffix++
                    }
                    zos.putNextEntry(ZipEntry(finalName))
                    zos.write(decodeMimeBodyBytes(part))
                    zos.closeEntry()
                    onProgress(0.50f + 0.45f * ((idx + 1).toFloat() / packList.size))
                }
                zos.flush()
            }
            return
        }

        val htmlContent = htmlPart?.let { decodeMimeBodyText(it) }
        val plainContent = textPart?.let { decodeMimeBodyText(it) }
            ?: htmlContent?.let { SpecializedDocSupport.htmlToPlainText(it) }
            ?: ""

        when (targetFormat) {
            FileFormat.TXT -> {
                val headerBlock = if (sourceFormat == FileFormat.EML) {
                    listOfNotNull(
                        subject.takeIf { it.isNotBlank() }?.let { "Subject: $it" },
                        from.takeIf { it.isNotBlank() }?.let { "From: $it" },
                        to.takeIf { it.isNotBlank() }?.let { "To: $it" },
                        date.takeIf { it.isNotBlank() }?.let { "Date: $it" }
                    ).joinToString("\n").let { if (it.isNotBlank()) "$it\n\n" else "" }
                } else ""
                outputFile.writeText(headerBlock + plainContent, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.HTML -> {
                val resolvedHtml = resolveInlineCidReferences(htmlContent, leafParts)
                    ?: documentConverter.wrapStyledHtmlPublic(
                        subject,
                        "<pre style=\"white-space:pre-wrap;\">${documentConverter.escapeHtmlPublic(plainContent)}</pre>"
                    )
                outputFile.writeText(resolvedHtml, Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.PDF, FileFormat.DOCX -> {
                val headerBlocks = buildList {
                    if (sourceFormat == FileFormat.EML) {
                        if (subject.isNotBlank()) add(OfficeDocumentEngine.DocxBlock(text = subject, headingLevel = 1))
                        if (from.isNotBlank()) add(OfficeDocumentEngine.DocxBlock(text = "From: $from", isBullet = true))
                        if (to.isNotBlank()) add(OfficeDocumentEngine.DocxBlock(text = "To: $to", isBullet = true))
                        if (date.isNotBlank()) add(OfficeDocumentEngine.DocxBlock(text = "Date: $date", isBullet = true))
                        if (isNotEmpty()) add(OfficeDocumentEngine.DocxBlock(isRule = true))
                    }
                }
                val resolvedHtml = resolveInlineCidReferences(htmlContent, leafParts)
                val bodyBlocks = if (resolvedHtml != null) {
                    documentConverter.parseHtmlToRichBlocks(resolvedHtml)
                } else {
                    documentConverter.extractPlainParagraphsForBlocks(plainContent).map {
                        OfficeDocumentEngine.DocxBlock(text = it)
                    }
                }
                val allBlocks = headerBlocks + bodyBlocks
                if (targetFormat == FileFormat.PDF) {
                    documentConverter.renderRichBlocksToPdf(
                        blocks = allBlocks,
                        quality = quality,
                        outputFile = outputFile,
                        landscape = false,
                        onProgress = onProgress
                    )
                } else {
                    officeDocumentEngine.writeDocxBlocks(allBlocks, outputFile)
                    onProgress(0.95f)
                }
            }
            else -> throw ConversionException(ConversionError.UnsupportedConversion(sourceFormat.label, targetFormat.label))
        }
    }

    private fun resolveInlineCidReferences(html: String?, parts: List<MimePart>): String? {
        if (html == null) return null
        var result: String = DocumentConverter.sanitizeUntrustedHtml(html)
        var totalInlineBytes = 0L
        parts.forEach { part ->
            val remainingBudget = MAX_TOTAL_INLINE_IMAGE_BYTES - totalInlineBytes
            if (remainingBudget <= 0L) return@forEach
            val cid = part.contentId
            val loc = part.contentLocation
            val safeMime = DocumentConverter.normalizeAllowedDataImageMime(part.contentType)
            if (safeMime != null && (cid.isNotBlank() || loc.isNotBlank())) {
                val cidReferenced = cid.isNotBlank() && result.contains("cid:$cid", ignoreCase = true)
                val locReferenced = loc.isNotBlank() && result.contains(loc, ignoreCase = true)
                if (!cidReferenced && !locReferenced) return@forEach
                val decodedBytes = decodeMimeBodyBytes(part)
                if (decodedBytes.isEmpty() ||
                    decodedBytes.size > DocumentConverter.MAX_INLINE_DATA_IMAGE_BYTES ||
                    decodedBytes.size.toLong() > remainingBudget
                ) {
                    return@forEach
                }
                val dataUri = "data:$safeMime;base64," + Base64.getEncoder().encodeToString(decodedBytes)
                val imgSize = decodedBytes.size.toLong()
                fun replaceIfWithinBudget(regex: Regex) {
                    result = regex.replace(result) { m ->
                        if (totalInlineBytes + imgSize <= MAX_TOTAL_INLINE_IMAGE_BYTES) {
                            totalInlineBytes += imgSize
                            "${m.groupValues[1]}$dataUri${m.groupValues[2]}"
                        } else {
                            m.value
                        }
                    }
                }
                if (cidReferenced) {
                    val escapedCid = Regex.escape("cid:$cid")
                    replaceIfWithinBudget(Regex("""(\b(?:src|href)\s*=\s*["'])$escapedCid(["'])""", RegexOption.IGNORE_CASE))
                    replaceIfWithinBudget(Regex("""(url\(\s*["']?)$escapedCid(["']?\s*\))""", RegexOption.IGNORE_CASE))
                }
                if (locReferenced) {
                    val escapedLoc = Regex.escape(loc)
                    replaceIfWithinBudget(Regex("""(\b(?:src|href)\s*=\s*["'])$escapedLoc(["'])""", RegexOption.IGNORE_CASE))
                    replaceIfWithinBudget(Regex("""(url\(\s*["']?)$escapedLoc(["']?\s*\))""", RegexOption.IGNORE_CASE))
                }
            }
        }
        return result
    }

    private fun parseMimePart(bytes: ByteArray): MimePart {
        val (headerBytes, bodyBytes) = splitHeaderAndBody(bytes)
        val rawHeader = String(headerBytes, Charsets.ISO_8859_1)
        val unfolded = rawHeader.replace(Regex("\r?\n[ \t]+"), " ")
        val headers = linkedMapOf<String, String>()
        unfolded.lines().forEach { line ->
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[key] = value
            }
        }
        return MimePart(headers, bodyBytes)
    }

    private fun flattenMimeParts(part: MimePart, depth: Int = 0): List<MimePart> {
        if (depth >= MAX_MIME_DEPTH) return listOf(part)
        val boundary = part.boundary
        if (part.contentType.startsWith("multipart/") && !boundary.isNullOrBlank()) {
            val rawText = String(part.rawBody, Charsets.ISO_8859_1)
            val boundaryRegex = Regex("""(?:^|\r?\n)--${Regex.escape(boundary)}(--)?[ \t]*(?:\r?\n|\z)""")
            val matches = boundaryRegex.findAll(rawText).toList()
            if (matches.size >= 2) {
                val children = mutableListOf<MimePart>()
                for (idx in 0 until matches.lastIndex) {
                    val startMatch = matches[idx]
                    if (startMatch.groupValues[1] == "--") break
                    val endMatch = matches[idx + 1]
                    val sliceStart = startMatch.range.last + 1
                    val sliceEnd = endMatch.range.first
                    if (sliceStart > sliceEnd) continue
                    val segment = rawText.substring(sliceStart, sliceEnd)
                    if (segment.isNotEmpty()) {
                        children += flattenMimeParts(
                            parseMimePart(segment.toByteArray(Charsets.ISO_8859_1)),
                            depth + 1
                        )
                    }
                    if (endMatch.groupValues[1] == "--") break
                }
                if (children.isNotEmpty()) return children
            }
        }
        return listOf(part)
    }

    private fun splitHeaderAndBody(bytes: ByteArray): Pair<ByteArray, ByteArray> {
        for (i in 0 until bytes.size - 3) {
            if (bytes[i] == '\r'.code.toByte() && bytes[i + 1] == '\n'.code.toByte() &&
                bytes[i + 2] == '\r'.code.toByte() && bytes[i + 3] == '\n'.code.toByte()
            ) {
                return bytes.copyOfRange(0, i) to bytes.copyOfRange(i + 4, bytes.size)
            }
        }
        for (i in 0 until bytes.size - 1) {
            if (bytes[i] == '\n'.code.toByte() && bytes[i + 1] == '\n'.code.toByte()) {
                return bytes.copyOfRange(0, i) to bytes.copyOfRange(i + 2, bytes.size)
            }
        }
        return ByteArray(0) to bytes
    }

    private fun decodeMimeBodyBytes(part: MimePart): ByteArray = when (part.encoding) {
        "base64" -> runCatching {
            val cleaned = String(part.rawBody, Charsets.US_ASCII).replace(Regex("\\s+"), "")
            java.util.Base64.getMimeDecoder().decode(cleaned)
        }.getOrDefault(part.rawBody)
        "quoted-printable" -> decodeQuotedPrintable(part.rawBody)
        else -> part.rawBody
    }

    private fun decodeMimeBodyText(part: MimePart): String {
        val bytes = decodeMimeBodyBytes(part)
        val charset = part.charsetName?.let { runCatching { Charset.forName(it) }.getOrNull() }
        return if (charset != null) String(bytes, charset) else DocumentConverter.decodeBytesWithCharsetFallback(bytes)
    }

    private fun decodeQuotedPrintable(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            if (b == '='.code) {
                if (i + 1 < bytes.size && bytes[i + 1] == '\r'.code.toByte() && i + 2 < bytes.size && bytes[i + 2] == '\n'.code.toByte()) {
                    i += 3
                } else if (i + 1 < bytes.size && bytes[i + 1] == '\n'.code.toByte()) {
                    i += 2
                } else if (i + 2 < bytes.size) {
                    val hex = String(byteArrayOf(bytes[i + 1], bytes[i + 2]), Charsets.US_ASCII)
                    val parsed = hex.toIntOrNull(16)
                    if (parsed != null) {
                        out.write(parsed)
                        i += 3
                    } else {
                        out.write(b)
                        i++
                    }
                } else {
                    out.write(b)
                    i++
                }
            } else {
                out.write(b)
                i++
            }
        }
        return out.toByteArray()
    }

    fun decodeRfc2047(raw: String): String {
        // RFC 2047 Section 6.2: linear whitespace between adjacent encoded-words must be ignored.
        val collapsed = raw.replace(Regex("""\?=[ \t\r\n]+=\?"""), "?==?")
        val pattern = Regex("=\\?([^?]+)\\?([BQ])\\?([^?]*)\\?=", RegexOption.IGNORE_CASE)
        return pattern.replace(collapsed) { match ->
            val charset = runCatching { Charset.forName(match.groupValues[1]) }.getOrDefault(Charsets.UTF_8)
            val mode = match.groupValues[2].uppercase()
            val payload = match.groupValues[3]
            runCatching {
                val decoded = if (mode == "B") {
                    java.util.Base64.getMimeDecoder().decode(payload)
                } else {
                    decodeQuotedPrintable(payload.replace('_', ' ').toByteArray(Charsets.US_ASCII))
                }
                String(decoded, charset)
            }.getOrDefault(match.value)
        }
    }

    companion object {
        internal const val MAX_MIME_DEPTH = 16
        internal const val MAX_TOTAL_INLINE_IMAGE_BYTES = 32L * 1024L * 1024L

        internal fun extractHeaderParam(headerValue: String?, paramName: String): String? {
            if (headerValue.isNullOrBlank()) return null
            val regex = Regex("(?:^|;)\\s*$paramName\\s*=\\s*(?:\"([^\"]*)\"|([^;\\s]+))", RegexOption.IGNORE_CASE)
            return regex.find(headerValue)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
        }
    }
}
