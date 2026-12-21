package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.FileFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import javax.xml.parsers.DocumentBuilderFactory

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

/**
 * Pure-Kotlin bidirectional subtitle and lyrics converter supporting SRT, VTT, ASS, SSA, LRC,
 * SBV, TTML, and clean dialogue export to TXT with automatic multi-charset救砖 decoding.
 */
@Singleton
class SubtitleConverter @Inject constructor() {

    suspend fun convert(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        onProgress(0.15f)
        require(sourceFile.length() <= MAX_TEXT_FILE_BYTES) {
            "字幕文件过大（超过 32 MB），不支持作为纯文本解析"
        }
        val raw = DocumentConverter.decodeBytesWithCharsetFallback(sourceFile.readBytes())
        onProgress(0.45f)

        val cues = parse(raw, sourceFormat)
        require(cues.isNotEmpty()) { "未在 ${sourceFormat.label} 中解析到有效时间轴对白或歌词" }
        onProgress(0.75f)

        val rendered = render(cues, targetFormat)
        outputFile.writeText(rendered, Charsets.UTF_8)
        onProgress(0.96f)
    }

    internal fun parse(rawText: String, format: FileFormat): List<SubtitleCue> {
        val text = rawText.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        return when (format) {
            FileFormat.SRT -> parseSrt(text)
            FileFormat.VTT -> parseVtt(text)
            FileFormat.ASS, FileFormat.SSA -> parseAssOrSsa(text)
            FileFormat.LRC -> parseLrc(text)
            FileFormat.SBV -> parseSbv(text)
            FileFormat.TTML -> parseTtml(text)
            else -> throw IllegalArgumentException("字幕引擎不支持输入格式: ${format.label}")
        }
    }

    internal fun render(cues: List<SubtitleCue>, format: FileFormat): String = when (format) {
        FileFormat.SRT -> renderSrt(cues)
        FileFormat.VTT -> renderVtt(cues)
        FileFormat.ASS -> renderAss(cues, isAss = true)
        FileFormat.SSA -> renderAss(cues, isAss = false)
        FileFormat.LRC -> renderLrc(cues)
        FileFormat.SBV -> renderSbv(cues)
        FileFormat.TTML -> renderTtml(cues)
        FileFormat.TXT -> cues.joinToString("\n") { cleanTags(it.text) }
        else -> throw IllegalArgumentException("字幕引擎不支持输出格式: ${format.label}")
    }

    // ---------------------------------------------------------------- parsers

    private fun parseSrt(text: String): List<SubtitleCue> {
        val result = mutableListOf<SubtitleCue>()
        val blocks = text.trim().split(BLANK_LINE_REGEX)
        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val timingIdx = lines.indexOfFirst { it.contains("-->") }
            if (timingIdx < 0) continue
            val times = parseArrowTimingLine(lines[timingIdx]) ?: continue
            val body = lines.drop(timingIdx + 1).joinToString("\n").trim()
            if (body.isNotEmpty()) {
                result += SubtitleCue(times.first, times.second, cleanTags(body))
            }
        }
        return result
    }

    private fun parseVtt(text: String): List<SubtitleCue> {
        val result = mutableListOf<SubtitleCue>()
        val blocks = text.trim().split(BLANK_LINE_REGEX)
        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val firstUpper = lines.first().trim().uppercase(Locale.ROOT)
            if (firstUpper.startsWith("WEBVTT") || firstUpper.startsWith("NOTE") ||
                firstUpper.startsWith("STYLE") || firstUpper.startsWith("REGION")
            ) {
                continue
            }
            val timingIdx = lines.indexOfFirst { it.contains("-->") }
            if (timingIdx < 0) continue
            val times = parseArrowTimingLine(lines[timingIdx]) ?: continue
            val body = lines.drop(timingIdx + 1).joinToString("\n").trim()
            if (body.isNotEmpty()) {
                result += SubtitleCue(times.first, times.second, cleanTags(body))
            }
        }
        return result
    }

    private fun parseAssOrSsa(text: String): List<SubtitleCue> {
        val result = mutableListOf<SubtitleCue>()
        var inEvents = false
        var startCol = 1
        var endCol = 2
        var textCol = 9
        var columnCount = 10

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith(";")) continue
            if (line.startsWith("[")) {
                inEvents = line.equals("[Events]", ignoreCase = true)
                continue
            }
            if (!inEvents) continue

            if (line.startsWith("Format:", ignoreCase = true)) {
                val cols = line.substringAfter(':').split(',').map { it.trim().lowercase(Locale.ROOT) }
                columnCount = cols.size.coerceAtLeast(3)
                cols.indexOf("start").takeIf { it >= 0 }?.let { startCol = it }
                cols.indexOf("end").takeIf { it >= 0 }?.let { endCol = it }
                cols.indexOf("text").takeIf { it >= 0 }?.let { textCol = it }
                continue
            }
            if (line.startsWith("Dialogue:", ignoreCase = true)) {
                val payload = line.substringAfter(':').trimStart()
                val parts = payload.split(",", limit = columnCount)
                if (parts.size <= maxOf(startCol, endCol, textCol)) continue
                val startMs = parseTimestampMs(parts[startCol].trim()) ?: continue
                val endMs = parseTimestampMs(parts[endCol].trim()) ?: continue
                val cleanBody = cleanTags(
                    parts[textCol]
                        .replace("\\N", "\n")
                        .replace("\\n", "\n")
                        .replace("\\h", " ")
                )
                if (cleanBody.isNotEmpty()) {
                    result += SubtitleCue(startMs, maxOf(startMs, endMs), cleanBody)
                }
            }
        }
        return result
    }

    private fun parseLrc(text: String): List<SubtitleCue> {
        val timedEntries = mutableListOf<Pair<Long, String>>()
        for (line in text.lineSequence()) {
            val matches = LRC_TAG_REGEX.findAll(line).toList()
            if (matches.isEmpty()) continue
            val lyric = LRC_TAG_REGEX.replace(line, "").trim()
            if (lyric.isEmpty()) continue
            for (match in matches) {
                val min = match.groupValues[1].toLongOrNull() ?: continue
                val sec = match.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = match.groupValues[3]
                val ms = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val startMs = min * 60_000L + sec * 1000L + ms
                timedEntries += startMs to lyric
            }
        }
        val sorted = timedEntries.sortedBy { it.first }
        // Group bilingual / multi-line lyrics sharing the exact same timestamp into one cue so they don't overlap.
        val grouped = mutableListOf<Pair<Long, String>>()
        for ((ts, lyric) in sorted) {
            val last = grouped.lastOrNull()
            if (last != null && last.first == ts) {
                grouped[grouped.lastIndex] = ts to "${last.second}\n$lyric"
            } else {
                grouped += ts to lyric
            }
        }
        return grouped.mapIndexed { index, (startMs, lyric) ->
            val nextStart = grouped.getOrNull(index + 1)?.first
            val endMs = if (nextStart != null && nextStart > startMs) {
                minOf(nextStart, startMs + 8_000L)
            } else {
                startMs + 5_000L
            }
            SubtitleCue(startMs, endMs, lyric)
        }
    }

    private fun parseSbv(text: String): List<SubtitleCue> {
        val result = mutableListOf<SubtitleCue>()
        val blocks = text.trim().split(BLANK_LINE_REGEX)
        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotEmpty() }
            if (lines.size < 2) continue
            val timingParts = lines[0].split(',')
            if (timingParts.size < 2) continue
            val startMs = parseTimestampMs(timingParts[0].trim()) ?: continue
            val endMs = parseTimestampMs(timingParts[1].trim()) ?: continue
            val body = lines.drop(1).joinToString("\n").trim()
            if (body.isNotEmpty()) {
                result += SubtitleCue(startMs, maxOf(startMs, endMs), cleanTags(body))
            }
        }
        return result
    }

    private fun parseTtml(text: String): List<SubtitleCue> {
        val cleaned = text.removePrefix("\uFEFF").replaceFirst(
            Regex("""^(<\?xml\b[^>]*?\bencoding\s*=\s*)(["'])[^"']+\2""", RegexOption.IGNORE_CASE),
            "$1$2UTF-8$2"
        )
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val builder = factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> org.xml.sax.InputSource(java.io.StringReader("")) }
        }
        val doc = builder.parse(org.xml.sax.InputSource(java.io.StringReader(cleaned)))
        val rootEl = doc.documentElement
        val frameRate = rootEl?.getAttribute("ttp:frameRate")?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 30.0
        val tickRate = rootEl?.getAttribute("ttp:tickRate")?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 10_000_000.0
        val paragraphs = doc.getElementsByTagNameNS("*", "p")
        val nodes = if (paragraphs.length > 0) paragraphs else doc.getElementsByTagName("p")
        val result = mutableListOf<SubtitleCue>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val beginStr = el.getAttribute("begin").trim()
            val endStr = el.getAttribute("end").trim()
            val durStr = el.getAttribute("dur").trim()
            val startMs = parseTtmlTimeMs(beginStr, frameRate, tickRate) ?: continue
            val endMs = parseTtmlTimeMs(endStr, frameRate, tickRate)
                ?: parseTtmlTimeMs(durStr, frameRate, tickRate)?.let { startMs + it }
                ?: (startMs + 4_000L)
            val body = extractElementTextWithBreaks(el).trim()
            if (body.isNotEmpty()) {
                result += SubtitleCue(startMs, maxOf(startMs, endMs), cleanTags(body))
            }
        }
        return result
    }

    private fun extractElementTextWithBreaks(node: Node): String = buildString {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            when {
                child.nodeType == Node.TEXT_NODE || child.nodeType == Node.CDATA_SECTION_NODE ->
                    append(child.nodeValue.orEmpty())
                child.localName?.equals("br", ignoreCase = true) == true ||
                    child.nodeName.equals("br", ignoreCase = true) ->
                    append('\n')
                child.nodeType == Node.ELEMENT_NODE ->
                    append(extractElementTextWithBreaks(child))
            }
        }
    }

    // ---------------------------------------------------------------- renderers

    private fun renderSrt(cues: List<SubtitleCue>): String = buildString {
        cues.forEachIndexed { idx, cue ->
            if (idx > 0) append('\n')
            append(idx + 1).append('\n')
            append(formatSrtTime(cue.startMs)).append(" --> ").append(formatSrtTime(cue.endMs)).append('\n')
            append(cleanTags(cue.text)).append('\n')
        }
    }

    private fun renderVtt(cues: List<SubtitleCue>): String = buildString {
        append("WEBVTT\n\n")
        cues.forEachIndexed { idx, cue ->
            if (idx > 0) append('\n')
            append(formatVttTime(cue.startMs)).append(" --> ").append(formatVttTime(cue.endMs)).append('\n')
            append(cleanTags(cue.text)).append('\n')
        }
    }

    private fun renderAss(cues: List<SubtitleCue>, isAss: Boolean): String = buildString {
        append("[Script Info]\n")
        append("Title: OmniFormat Export\n")
        append("ScriptType: ").append(if (isAss) "v4.00+\n" else "v4.00\n")
        append("WrapStyle: 0\nScaledBorderAndShadow: yes\nPlayResX: 1920\nPlayResY: 1080\n\n")
        if (isAss) {
            append("[V4+ Styles]\n")
            append("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, ")
            append("Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n")
            append("Style: Default,Arial,54,&H00FFFFFF,&H000000FF,&H00000000,&H64000000,0,0,0,0,100,100,0,0,1,2,1,2,30,30,36,1\n\n")
            append("[Events]\n")
            append("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n")
        } else {
            append("[V4 Styles]\n")
            append("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, TertiaryColour, BackColour, ")
            append("Bold, Italic, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, AlphaLevel, Encoding\n")
            append("Style: Default,Arial,54,16777215,255,0,0,0,0,1,2,1,2,30,30,36,0,1\n\n")
            append("[Events]\n")
            append("Format: Marked, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n")
        }
        val prefix = if (isAss) "Dialogue: 0" else "Dialogue: Marked=0"
        for (cue in cues) {
            val lineText = cleanTags(cue.text).replace("\n", "\\N")
            append(prefix).append(',')
            append(formatAssTime(cue.startMs)).append(',')
            append(formatAssTime(cue.endMs)).append(',')
            append("Default,,0,0,0,,").append(lineText).append('\n')
        }
    }

    private fun renderLrc(cues: List<SubtitleCue>): String = buildString {
        for (cue in cues) {
            val totalSeconds = cue.startMs / 1000L
            val minutes = totalSeconds / 60L
            val seconds = totalSeconds % 60L
            val centis = (cue.startMs % 1000L) / 10L
            val flatText = cleanTags(cue.text).replace('\n', ' ')
            append(String.format(Locale.ROOT, "[%02d:%02d.%02d]%s\n", minutes, seconds, centis, flatText))
        }
    }

    private fun renderSbv(cues: List<SubtitleCue>): String = buildString {
        cues.forEachIndexed { idx, cue ->
            if (idx > 0) append('\n')
            append(formatSbvTime(cue.startMs)).append(',').append(formatSbvTime(cue.endMs)).append('\n')
            append(cleanTags(cue.text)).append('\n')
        }
    }

    private fun renderTtml(cues: List<SubtitleCue>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<tt xmlns="http://www.w3.org/ns/ttml" xml:lang="und">""").append('\n')
        append("  <body>\n    <div>\n")
        for (cue in cues) {
            val escaped = escapeXmlText(cleanTags(cue.text)).replace("\n", "<br/>")
            append("""      <p begin="${formatVttTime(cue.startMs)}" end="${formatVttTime(cue.endMs)}">$escaped</p>""").append('\n')
        }
        append("    </div>\n  </body>\n</tt>\n")
    }

    // ---------------------------------------------------------------- timing helpers

    private fun parseArrowTimingLine(line: String): Pair<Long, Long>? {
        val parts = line.split("-->")
        if (parts.size < 2) return null
        val startStr = parts[0].trim().split(' ', '\t').last()
        val endStr = parts[1].trim().split(' ', '\t').first()
        val startMs = parseTimestampMs(startStr) ?: return null
        val endMs = parseTimestampMs(endStr) ?: return null
        return startMs to maxOf(startMs, endMs)
    }

    private fun parseTimestampMs(raw: String): Long? {
        val clean = raw.trim().replace(',', '.')
        val parts = clean.split(':')
        val (h, m, secPart) = when (parts.size) {
            3 -> Triple(parts[0].toLongOrNull() ?: return null, parts[1].toLongOrNull() ?: return null, parts[2])
            2 -> Triple(0L, parts[0].toLongOrNull() ?: return null, parts[1])
            else -> return null
        }
        val secPieces = secPart.split('.')
        val s = secPieces[0].toLongOrNull() ?: return null
        val ms = if (secPieces.size > 1) {
            val frac = secPieces[1].filter { it.isDigit() }
            when (frac.length) {
                0 -> 0L
                1 -> frac.toLong() * 100L
                2 -> frac.toLong() * 10L
                else -> frac.take(3).toLong()
            }
        } else 0L
        return ((h * 3600L) + (m * 60L) + s) * 1000L + ms
    }

    private fun parseTtmlTimeMs(raw: String, frameRate: Double = 30.0, tickRate: Double = 10_000_000.0): Long? {
        if (raw.isBlank()) return null
        val trimmed = raw.trim()
        return when {
            trimmed.endsWith("ms", ignoreCase = true) ->
                trimmed.dropLast(2).toDoubleOrNull()?.toLong()
            trimmed.endsWith("h", ignoreCase = true) ->
                trimmed.dropLast(1).toDoubleOrNull()?.let { (it * 3_600_000.0).toLong() }
            trimmed.endsWith("m", ignoreCase = true) ->
                trimmed.dropLast(1).toDoubleOrNull()?.let { (it * 60_000.0).toLong() }
            trimmed.endsWith("s", ignoreCase = true) ->
                trimmed.dropLast(1).toDoubleOrNull()?.let { (it * 1000.0).toLong() }
            trimmed.endsWith("f", ignoreCase = true) ->
                trimmed.dropLast(1).toDoubleOrNull()?.let { (it * 1000.0 / frameRate).toLong() }
            trimmed.endsWith("t", ignoreCase = true) ->
                trimmed.dropLast(1).toDoubleOrNull()?.let { (it * 1000.0 / tickRate).toLong() }
            else -> parseTimestampMs(trimmed)
        }
    }

    private fun formatSrtTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val h = safe / 3_600_000L
        val m = (safe % 3_600_000L) / 60_000L
        val s = (safe % 60_000L) / 1000L
        val rem = safe % 1000L
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", h, m, s, rem)
    }

    private fun formatVttTime(ms: Long): String = formatSrtTime(ms).replace(',', '.')

    private fun formatSbvTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val h = safe / 3_600_000L
        val m = (safe % 3_600_000L) / 60_000L
        val s = (safe % 60_000L) / 1000L
        val rem = safe % 1000L
        return String.format(Locale.ROOT, "%d:%02d:%02d.%03d", h, m, s, rem)
    }

    private fun formatAssTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val h = safe / 3_600_000L
        val m = (safe % 3_600_000L) / 60_000L
        val s = (safe % 60_000L) / 1000L
        val centis = (safe % 1000L) / 10L
        return String.format(Locale.ROOT, "%d:%02d:%02d.%02d", h, m, s, centis)
    }

    private fun cleanTags(text: String): String = text
        .replace(ASS_TAG_REGEX, "")
        .replace(HTML_TAG_REGEX, "")
        .lines()
        .joinToString("\n") { it.trim() }
        .trim()

    private fun escapeXmlText(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(ch)
            }
        }
    }

    companion object {
        private const val MAX_TEXT_FILE_BYTES = 32L * 1024L * 1024L
        private val BLANK_LINE_REGEX = Regex("\\n\\s*\\n+")
        private val LRC_TAG_REGEX = Regex("\\[(\\d{1,3}):(\\d{2})(?:\\.(\\d{1,3}))?\\]")
        private val ASS_TAG_REGEX = Regex("\\{\\\\[^}]*\\}")
        // Strip only real subtitle HTML/WebVTT styling/cue tags so literal <laugh> or math a < b > c stay intact.
        private val HTML_TAG_REGEX = Regex(
            """</?(?:b|i|u|s|font|span|ruby|rt|rp|c|v|lang|br)(?:[.\s][^>]*)?>|<\d{2}:\d{2}(?::\d{2})?(?:\.\d{1,3})?>""",
            RegexOption.IGNORE_CASE
        )
    }
}
