package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.io.StringWriter
import java.util.Properties

/**
 * Pure-Kotlin parsers and serializers for structured data, config, tabular, and PIM formats.
 * Zero third-party dependencies so both JVM tests and Android share the exact same behavior.
 */
internal object DataCodecSupport {

    // ---------------------------------------------------------------- JSON & JSONL

    fun parseJson(raw: String): Any? {
        val text = raw.removePrefix("\uFEFF").trim()
        if (text.isEmpty()) return emptyMap<String, Any?>()
        return JsonParser(text).parseRoot()
    }

    fun writeJson(value: Any?, pretty: Boolean = true): String =
        StringBuilder().also { appendJson(it, value, indent = 0, pretty = pretty) }.toString()

    fun parseJsonl(raw: String): List<Any?> = raw
        .removePrefix("\uFEFF")
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { parseJson(it) }
        .toList()

    fun writeJsonl(value: Any?): String {
        val items = when (value) {
            is List<*> -> value
            else -> listOf(value)
        }
        return items.joinToString("\n") { writeJson(it, pretty = false) }
    }

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun parseRoot(): Any? {
            skipWs()
            val value = parseValue()
            skipWs()
            if (pos != src.length) {
                throw ConversionException(ConversionError.InvalidDataSyntax("JSON trailing chars at $pos"))
            }
            return value
        }

        private fun parseValue(depth: Int = 0): Any? {
            if (depth > MAX_JSON_DEPTH) {
                throw ConversionException(ConversionError.FileSizeLimitExceeded("depth $MAX_JSON_DEPTH"))
            }
            skipWs()
            if (pos >= src.length) {
                throw ConversionException(ConversionError.InvalidDataSyntax("JSON unexpected EOF"))
            }
            return when (val ch = src[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                't' -> expectLiteral("true", true)
                'f' -> expectLiteral("false", false)
                'n' -> expectLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw ConversionException(ConversionError.InvalidDataSyntax("JSON unexpected '$ch' at $pos"))
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            pos++ // '{'
            skipWs()
            val map = linkedMapOf<String, Any?>()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (pos >= src.length || src[pos] != '"') {
                    throw ConversionException(ConversionError.InvalidDataSyntax("JSON object key at $pos"))
                }
                val key = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') {
                    throw ConversionException(ConversionError.InvalidDataSyntax("JSON missing ':' at $pos"))
                }
                pos++
                map[key] = parseValue(depth)
                skipWs()
                if (pos >= src.length) {
                    throw ConversionException(ConversionError.InvalidDataSyntax("JSON unclosed object"))
                }
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw ConversionException(ConversionError.InvalidDataSyntax("JSON object delimiter at $pos"))
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            pos++ // '['
            skipWs()
            val list = mutableListOf<Any?>()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list += parseValue(depth)
                skipWs()
                if (pos >= src.length) {
                    throw ConversionException(ConversionError.InvalidDataSyntax("JSON unclosed array"))
                }
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw ConversionException(ConversionError.InvalidDataSyntax("JSON array delimiter at $pos"))
                }
            }
        }

        private fun parseString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) {
                            throw ConversionException(ConversionError.InvalidDataSyntax("JSON unterminated escape"))
                        }
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) {
                                    throw ConversionException(ConversionError.InvalidDataSyntax("JSON incomplete \\u escape"))
                                }
                                val code = src.substring(pos, pos + 4).toInt(16)
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw ConversionException(ConversionError.InvalidDataSyntax("JSON unclosed string"))
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < src.length && src[pos] in "0123456789+-.eE") pos++
            val token = src.substring(start, pos)
            return if (token.contains('.') || token.contains('e') || token.contains('E')) {
                token.toDoubleOrNull() ?: throw ConversionException(ConversionError.InvalidDataSyntax("number $token"))
            } else {
                token.toLongOrNull() ?: token.toDoubleOrNull()
                    ?: throw ConversionException(ConversionError.InvalidDataSyntax("number $token"))
            }
        }

        private fun expectLiteral(word: String, result: Any?): Any? {
            if (!src.startsWith(word, pos)) {
                throw ConversionException(ConversionError.InvalidDataSyntax("JSON literal at $pos"))
            }
            pos += word.length
            return result
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }

    private fun appendJson(sb: StringBuilder, value: Any?, indent: Int, pretty: Boolean) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(value)
            is Double -> sb.append(if (value.isFinite()) value else "null")
            is Float -> sb.append(if (value.isFinite()) value else "null")
            is Number -> sb.append(value)
            is Map<*, *> -> {
                if (value.isEmpty()) {
                    sb.append("{}")
                    return
                }
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    if (pretty) sb.append('\n').append("  ".repeat(indent + 1))
                    appendJsonString(sb, k?.toString().orEmpty())
                    sb.append(if (pretty) ": " else ":")
                    appendJson(sb, v, indent + 1, pretty)
                }
                if (pretty) sb.append('\n').append("  ".repeat(indent))
                sb.append('}')
            }
            is Iterable<*> -> {
                val items = value.toList()
                if (items.isEmpty()) {
                    sb.append("[]")
                    return
                }
                sb.append('[')
                items.forEachIndexed { idx, item ->
                    if (idx > 0) sb.append(',')
                    if (pretty) sb.append('\n').append("  ".repeat(indent + 1))
                    appendJson(sb, item, indent + 1, pretty)
                }
                if (pretty) sb.append('\n').append("  ".repeat(indent))
                sb.append(']')
            }
            else -> appendJsonString(sb, value.toString())
        }
    }

    private fun appendJsonString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format("\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    // ---------------------------------------------------------------- CSV / TSV

    fun parseDelimited(raw: String, delimiter: Char): List<Map<String, Any?>> {
        val text = raw.removePrefix("\uFEFF")
        val rows = parseDelimitedRows(text, delimiter)
        if (rows.isEmpty()) return emptyList()
        val rawHeaders = rows.first()
        val headers = rawHeaders.mapIndexed { idx, h ->
            h.trim().ifBlank { "col_${idx + 1}" }
        }
        return rows.drop(1)
            .filter { row -> row.any { it.isNotBlank() } }
            .map { row ->
                val obj = linkedMapOf<String, Any?>()
                headers.forEachIndexed { idx, header ->
                    obj[header] = row.getOrNull(idx).orEmpty()
                }
                obj
            }
    }

    fun writeDelimited(rows: List<Map<String, Any?>>, delimiter: Char): String {
        if (rows.isEmpty()) return ""
        val headers = linkedSetOf<String>().apply {
            rows.forEach { addAll(it.keys) }
        }.toList()
        return buildString {
            appendCsvRow(this, headers, delimiter)
            for (row in rows) {
                append('\n')
                appendCsvRow(this, headers.map { scalarText(row[it]) }, delimiter)
            }
        }
    }

    private fun parseDelimitedRows(text: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> if (cell.isEmpty()) inQuotes = true else cell.append(ch)
                    delimiter -> {
                        currentRow += cell.toString()
                        cell.clear()
                    }
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        currentRow += cell.toString()
                        cell.clear()
                        rows += currentRow
                        currentRow = mutableListOf()
                    }
                    '\n' -> {
                        currentRow += cell.toString()
                        cell.clear()
                        rows += currentRow
                        currentRow = mutableListOf()
                    }
                    else -> cell.append(ch)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow += cell.toString()
            rows += currentRow
        }
        return rows
    }

    private fun appendCsvRow(sb: StringBuilder, cells: List<String>, delimiter: Char) {
        cells.forEachIndexed { idx, value ->
            if (idx > 0) sb.append(delimiter)
            val needsQuote = value.contains(delimiter) || value.contains('"') ||
                value.contains('\n') || value.contains('\r')
            if (needsQuote) {
                sb.append('"').append(value.replace("\"", "\"\"")).append('"')
            } else {
                sb.append(value)
            }
        }
    }

    // ---------------------------------------------------------------- YAML

    private data class YamlLine(val indent: Int, val content: String, val rawLine: String)

    fun parseYaml(raw: String): Any? {
        val normalized = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val rawLines = normalized.split('\n')
        val parsedLines = mutableListOf<YamlLine>()
        var idx = 0
        while (idx < rawLines.size) {
            val rawLine = rawLines[idx]
            val stripped = stripHashComment(rawLine, requireLeadingSpace = true).trimEnd()
            val trimmed = stripped.trim()
            if (trimmed.isEmpty() || trimmed == "---" || trimmed == "...") {
                idx++
                continue
            }
            val indent = stripped.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            // Support YAML multi-line block scalars (`|`, `|-`, `|+`, `>`, `>-`, `>+`)
            val colonIdx = findKeyValueColon(trimmed)
            val valRaw = if (colonIdx > 0) trimmed.substring(colonIdx + 1).trim() else ""
            if (colonIdx > 0 && YAML_BLOCK_SCALAR_REGEX.matches(valRaw)) {
                val folded = valRaw.startsWith(">")
                val chomp = when {
                    valRaw.contains('-') -> '-'
                    valRaw.contains('+') -> '+'
                    else -> ' '
                }
                val blockLines = mutableListOf<String>()
                var j = idx + 1
                var blockIndent = -1
                while (j < rawLines.size) {
                    val nextRaw = rawLines[j]
                    if (nextRaw.isBlank()) {
                        blockLines += ""
                        j++
                        continue
                    }
                    val nextIndent = nextRaw.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                    if (nextIndent <= indent) break
                    if (blockIndent < 0) blockIndent = nextIndent
                    blockLines += if (nextRaw.length >= blockIndent) nextRaw.substring(blockIndent) else nextRaw.trimStart()
                    j++
                }
                val blockText = assembleYamlBlockScalar(blockLines, folded, chomp)
                val keyPart = trimmed.substring(0, colonIdx + 1)
                val encodedVal = buildString { appendJsonString(this, blockText) }
                parsedLines += YamlLine(indent, "$keyPart $encodedVal", rawLine)
                idx = j
                continue
            }
            parsedLines += YamlLine(indent, trimmed, rawLine)
            idx++
        }
        if (parsedLines.isEmpty()) return emptyMap<String, Any?>()
        return parseYamlBlock(parsedLines, 0, parsedLines.first().indent).first
    }

    private fun assembleYamlBlockScalar(lines: List<String>, folded: Boolean, chomp: Char): String {
        if (lines.isEmpty()) return ""
        var end = lines.size
        while (end > 0 && lines[end - 1].isEmpty()) end--
        val core = lines.subList(0, end)
        val trailingBlanks = lines.size - end
        val body = if (!folded) {
            core.joinToString("\n")
        } else {
            buildString {
                var i = 0
                while (i < core.size) {
                    val line = core[i]
                    if (line.isEmpty()) {
                        append('\n')
                    } else {
                        if (isNotEmpty() && last() != '\n') append(' ')
                        append(line)
                    }
                    i++
                }
            }
        }
        return when (chomp) {
            '-' -> body
            '+' -> body + "\n".repeat(trailingBlanks + 1)
            else -> if (body.isEmpty()) "" else "$body\n"
        }
    }

    private fun parseYamlBlock(lines: List<YamlLine>, startIdx: Int, expectedIndent: Int): Pair<Any?, Int> {
        if (startIdx >= lines.size) return null to startIdx
        return if (lines[startIdx].content == "-" || lines[startIdx].content.startsWith("- ")) {
            parseYamlSeq(lines, startIdx, lines[startIdx].indent)
        } else {
            parseYamlMap(lines, startIdx, expectedIndent)
        }
    }

    private fun parseYamlSeq(lines: List<YamlLine>, startIdx: Int, seqIndent: Int): Pair<List<Any?>, Int> {
        val list = mutableListOf<Any?>()
        var idx = startIdx
        while (idx < lines.size) {
            val cur = lines[idx]
            if (cur.indent < seqIndent) break
            if (cur.indent > seqIndent) break
            if (cur.content != "-" && !cur.content.startsWith("- ")) break

            val afterDash = cur.content.removePrefix("-").trimStart()
            idx++
            if (afterDash.isEmpty()) {
                if (idx < lines.size && lines[idx].indent > seqIndent) {
                    val (child, nextIdx) = parseYamlBlock(lines, idx, lines[idx].indent)
                    list += child
                    idx = nextIdx
                } else {
                    list += null
                }
            } else {
                val colonIdx = findKeyValueColon(afterDash)
                if (colonIdx > 0) {
                    val firstKey = unquote(afterDash.substring(0, colonIdx).trim())
                    val firstValRaw = afterDash.substring(colonIdx + 1).trim()
                    val itemMap = linkedMapOf<String, Any?>()
                    val childIndent = seqIndent + 2
                    if (firstValRaw.isEmpty() && idx < lines.size && lines[idx].indent >= childIndent) {
                        val (nested, nextIdx) = parseYamlBlock(lines, idx, lines[idx].indent)
                        itemMap[firstKey] = nested
                        idx = nextIdx
                    } else {
                        itemMap[firstKey] = parseYamlScalar(firstValRaw)
                    }
                    if (idx < lines.size && lines[idx].indent >= childIndent && !lines[idx].content.startsWith("-")) {
                        val (restMap, nextIdx) = parseYamlMap(lines, idx, lines[idx].indent)
                        itemMap.putAll(restMap)
                        idx = nextIdx
                    }
                    list += itemMap
                } else {
                    list += parseYamlScalar(afterDash)
                }
            }
        }
        return list to idx
    }

    private fun parseYamlMap(lines: List<YamlLine>, startIdx: Int, mapIndent: Int): Pair<Map<String, Any?>, Int> {
        val map = linkedMapOf<String, Any?>()
        var idx = startIdx
        while (idx < lines.size) {
            val cur = lines[idx]
            if (cur.indent < mapIndent) break
            if (cur.indent > mapIndent) {
                idx++
                continue
            }
            if (cur.content == "-" || cur.content.startsWith("- ")) break
            val colonIdx = findKeyValueColon(cur.content)
            if (colonIdx <= 0) {
                idx++
                continue
            }
            val key = unquote(cur.content.substring(0, colonIdx).trim())
            val valRaw = cur.content.substring(colonIdx + 1).trim()
            idx++
            if (valRaw.isEmpty()) {
                if (idx < lines.size && (lines[idx].indent > mapIndent ||
                        (lines[idx].indent == mapIndent && (lines[idx].content == "-" || lines[idx].content.startsWith("- "))))
                ) {
                    val (child, nextIdx) = parseYamlBlock(lines, idx, lines[idx].indent)
                    map[key] = child
                    idx = nextIdx
                } else {
                    map[key] = null
                }
            } else {
                map[key] = parseYamlScalar(valRaw)
            }
        }
        return map to idx
    }

    fun writeYaml(value: Any?): String =
        StringBuilder().also { appendYaml(it, value, indent = 0) }.toString().trimEnd() + "\n"

    private fun appendYaml(sb: StringBuilder, value: Any?, indent: Int) {
        val pad = "  ".repeat(indent)
        when (value) {
            is Map<*, *> -> {
                if (value.isEmpty()) {
                    sb.append(pad).append("{}\n")
                    return
                }
                for ((k, v) in value) {
                    sb.append(pad).append(formatYamlKey(k?.toString().orEmpty())).append(':')
                    if (isNestedContainer(v)) {
                        sb.append('\n')
                        appendYaml(sb, v, indent + 1)
                    } else {
                        sb.append(' ').append(formatYamlScalar(v)).append('\n')
                    }
                }
            }
            is Iterable<*> -> {
                val list = value.toList()
                if (list.isEmpty()) {
                    sb.append(pad).append("[]\n")
                    return
                }
                for (item in list) {
                    if (item is Map<*, *> && item.isNotEmpty()) {
                        var first = true
                        for ((k, v) in item) {
                            if (first) {
                                sb.append(pad).append("- ")
                                first = false
                            } else {
                                sb.append(pad).append("  ")
                            }
                            sb.append(formatYamlKey(k?.toString().orEmpty())).append(':')
                            if (isNestedContainer(v)) {
                                sb.append('\n')
                                appendYaml(sb, v, indent + 2)
                            } else {
                                sb.append(' ').append(formatYamlScalar(v)).append('\n')
                            }
                        }
                    } else if (item is Iterable<*> && item.iterator().hasNext()) {
                        sb.append(pad).append("-\n")
                        appendYaml(sb, item, indent + 1)
                    } else {
                        sb.append(pad).append("- ").append(formatYamlScalar(item)).append('\n')
                    }
                }
            }
            else -> sb.append(pad).append(formatYamlScalar(value)).append('\n')
        }
    }

    // ---------------------------------------------------------------- TOML

    fun parseToml(raw: String): Map<String, Any?> {
        val root = linkedMapOf<String, Any?>()
        var current: MutableMap<String, Any?> = root
        val lines = raw.removePrefix("\uFEFF").lines()
        var i = 0
        while (i < lines.size) {
            var line = stripHashComment(lines[i]).trim()
            i++
            if (line.isEmpty()) continue
            if (line.startsWith("[[") && line.endsWith("]]")) {
                val path = parseDottedKey(line.substring(2, line.length - 2))
                current = navigateTomlArrayTable(root, path)
                continue
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                val path = parseDottedKey(line.substring(1, line.length - 1))
                current = navigateTomlTable(root, path)
                continue
            }
            val eq = findEqualsOutsideQuotes(line)
            if (eq <= 0) continue
            val keyPath = parseDottedKey(line.substring(0, eq))
            var valStr = line.substring(eq + 1).trim()
            // Handle multi-line arrays `[ ... ]`
            while (valStr.startsWith("[") && bracketBalance(valStr) > 0 && i < lines.size) {
                val nextLine = stripHashComment(lines[i]).trim()
                i++
                if (nextLine.isNotEmpty()) valStr += " $nextLine"
            }
            val parsedVal = parseTomlValue(valStr)
            putDotted(current, keyPath, parsedVal)
        }
        return root
    }

    fun writeToml(value: Any?): String {
        val map = when (value) {
            is Map<*, *> -> value.entries.associate { (it.key?.toString().orEmpty()) to it.value }
            is List<*> -> mapOf("items" to value)
            else -> mapOf("value" to value)
        }
        return StringBuilder().also { writeTomlSection(it, emptyList(), map) }.toString().trimEnd() + "\n"
    }

    private fun writeTomlSection(
        sb: StringBuilder,
        prefix: List<String>,
        map: Map<String, Any?>,
        emitHeader: Boolean = true
    ) {
        val scalars = mutableListOf<Pair<String, Any?>>()
        val subTables = mutableListOf<Pair<String, Map<String, Any?>>>()
        val arrayTables = mutableListOf<Pair<String, List<Map<String, Any?>>>>()

        for ((k, v) in map) {
            when {
                v is Map<*, *> -> {
                    val sub = linkedMapOf<String, Any?>()
                    v.forEach { (sk, sv) -> sub[sk?.toString().orEmpty()] = sv }
                    subTables += k to sub
                }
                v is List<*> && v.isNotEmpty() && v.all { it is Map<*, *> } -> {
                    val listMaps = v.map { item ->
                        linkedMapOf<String, Any?>().also { m ->
                            (item as Map<*, *>).forEach { (sk, sv) -> m[sk?.toString().orEmpty()] = sv }
                        }
                    }
                    arrayTables += k to listMaps
                }
                else -> scalars += k to v
            }
        }

        if (emitHeader && prefix.isNotEmpty() && (scalars.isNotEmpty() || (subTables.isEmpty() && arrayTables.isEmpty()))) {
            sb.append('[').append(prefix.joinToString(".") { formatTomlKey(it) }).append("]\n")
        }
        for ((k, v) in scalars) {
            sb.append(formatTomlKey(k)).append(" = ").append(formatTomlValue(v)).append('\n')
        }
        if (prefix.isNotEmpty() && scalars.isNotEmpty() && (subTables.isNotEmpty() || arrayTables.isNotEmpty())) {
            sb.append('\n')
        }
        for ((k, sub) in subTables) {
            if (sb.isNotEmpty() && !sb.endsWith("\n\n")) sb.append('\n')
            writeTomlSection(sb, prefix + k, sub, emitHeader = true)
        }
        for ((k, list) in arrayTables) {
            val nextPrefix = prefix + k
            val nextPath = nextPrefix.joinToString(".") { formatTomlKey(it) }
            for (item in list) {
                if (sb.isNotEmpty() && !sb.endsWith("\n\n")) sb.append('\n')
                sb.append("[[").append(nextPath).append("]]\n")
                writeTomlSection(sb, nextPrefix, item, emitHeader = false)
            }
        }
    }

    // ---------------------------------------------------------------- XML

    fun parseXml(raw: String): Any? {
        val text = raw.removePrefix("\uFEFF").trim().replaceFirst(
            Regex("""^(<\?xml\b[^>]*?\bencoding\s*=\s*)(["'])[^"']+\2""", RegexOption.IGNORE_CASE),
            "$1$2UTF-8$2"
        )
        SafeXmlGuards.rejectEntityDeclarations(text)
        val builder = SafeXmlGuards.newSafeDocumentBuilder(
            namespaceAware = false,
            disallowDoctype = false
        )
        val doc = builder.parse(org.xml.sax.InputSource(java.io.StringReader(text)))
        val root = doc.documentElement ?: return emptyMap<String, Any?>()
        return mapOf(root.tagName to xmlElementToValue(root))
    }

    private fun xmlElementToValue(el: Element): Any? {
        val childElements = mutableListOf<Element>()
        val textContent = StringBuilder()
        val children = el.childNodes
        for (i in 0 until children.length) {
            when (val n = children.item(i)) {
                is Element -> childElements += n
                else -> if (n.nodeType == Node.TEXT_NODE || n.nodeType == Node.CDATA_SECTION_NODE) {
                    textContent.append(n.nodeValue.orEmpty())
                }
            }
        }
        val map = linkedMapOf<String, Any?>()
        val attrs = el.attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            map["@${attr.nodeName}"] = parseScalarOrString(attr.nodeValue)
        }
        if (childElements.isEmpty()) {
            val scalar = parseScalarOrString(textContent.toString().trim())
            if (map.isEmpty()) return scalar
            if (scalar.toString().isNotEmpty()) map["#text"] = scalar
            return map
        }
        val grouped = linkedMapOf<String, MutableList<Any?>>()
        for (child in childElements) {
            grouped.getOrPut(child.tagName) { mutableListOf() } += xmlElementToValue(child)
        }
        for ((tag, items) in grouped) {
            map[tag] = if (items.size == 1) items.first() else items
        }
        return map
    }

    fun writeXml(value: Any?, rootName: String = "root"): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        if (value is Map<*, *> && value.size == 1) {
            val (onlyKey, onlyVal) = value.entries.first()
            appendXmlElement(sb, sanitizeXmlTag(onlyKey?.toString() ?: rootName), onlyVal, 0)
        } else {
            appendXmlElement(sb, sanitizeXmlTag(rootName), value, 0)
        }
        return sb.toString()
    }

    private fun appendXmlElement(sb: StringBuilder, tag: String, value: Any?, indent: Int) {
        val pad = "  ".repeat(indent)
        when (value) {
            is Map<*, *> -> {
                val attrs = value.entries.filter { it.key?.toString()?.startsWith('@') == true }
                val children = value.entries.filter { it.key?.toString()?.startsWith('@') != true }
                sb.append(pad).append('<').append(tag)
                for ((ak, av) in attrs) {
                    val attrName = sanitizeXmlTag(ak.toString().removePrefix("@"))
                    sb.append(' ').append(attrName).append("=\"")
                        .append(escapeXmlAttr(scalarText(av))).append('"')
                }
                if (children.isEmpty()) {
                    sb.append("/>\n")
                    return
                }
                if (children.size == 1 && children.first().key?.toString() == "#text") {
                    sb.append('>').append(escapeXmlText(scalarText(children.first().value)))
                        .append("</").append(tag).append(">\n")
                    return
                }
                sb.append(">\n")
                for ((ck, cv) in children) {
                    val childTag = sanitizeXmlTag(ck?.toString().orEmpty())
                    if (cv is List<*>) {
                        for (item in cv) appendXmlElement(sb, childTag, item, indent + 1)
                    } else {
                        appendXmlElement(sb, childTag, cv, indent + 1)
                    }
                }
                sb.append(pad).append("</").append(tag).append(">\n")
            }
            is Iterable<*> -> {
                sb.append(pad).append('<').append(tag).append(">\n")
                for (item in value) {
                    appendXmlElement(sb, "item", item, indent + 1)
                }
                sb.append(pad).append("</").append(tag).append(">\n")
            }
            else -> sb.append(pad).append('<').append(tag).append('>')
                .append(escapeXmlText(scalarText(value)))
                .append("</").append(tag).append(">\n")
        }
    }

    // ---------------------------------------------------------------- INI & Properties

    fun parseIni(raw: String): Map<String, Any?> {
        val root = linkedMapOf<String, Any?>()
        var current = root
        for (rawLine in raw.removePrefix("\uFEFF").lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) continue
            if (line.startsWith("[") && line.endsWith("]") && line.length >= 2) {
                val section = line.substring(1, line.length - 1).trim()
                val sectionMap = linkedMapOf<String, Any?>()
                root[section] = sectionMap
                current = sectionMap
            } else {
                val sep = line.indexOf('=')
                if (sep > 0) {
                    val k = line.substring(0, sep).trim()
                    val v = parseScalarOrString(unquote(line.substring(sep + 1).trim()))
                    current[k] = v
                }
            }
        }
        return root
    }

    fun writeIni(value: Any?): String {
        val map = toStringKeyedMap(value)
        return buildString {
            val topScalars = map.entries.filter { it.value !is Map<*, *> }
            val sections = map.entries.filter { it.value is Map<*, *> }
            for ((k, v) in topScalars) {
                append(k).append(" = ").append(scalarText(v)).append('\n')
            }
            for ((secName, secVal) in sections) {
                if (isNotEmpty()) append('\n')
                append('[').append(secName).append("]\n")
                flattenToKeyValues(secVal, prefix = "").forEach { (k, v) ->
                    append(k).append(" = ").append(scalarText(v)).append('\n')
                }
            }
        }
    }

    fun parseProperties(raw: String): Map<String, Any?> {
        val props = Properties()
        props.load(StringReader(raw.removePrefix("\uFEFF")))
        val map = linkedMapOf<String, Any?>()
        for (name in props.stringPropertyNames().sorted()) {
            map[name] = parseScalarOrString(props.getProperty(name))
        }
        return map
    }

    fun writeProperties(value: Any?): String {
        val flat = flattenToKeyValues(value, prefix = "")
        val props = Properties()
        for ((k, v) in flat) {
            props.setProperty(k, scalarText(v))
        }
        val writer = StringWriter()
        props.store(writer, "Exported by OmniFormat")
        return writer.toString()
    }

    // ---------------------------------------------------------------- vCard (.vcf) & iCalendar (.ics)

    fun parseVCard(raw: String): List<Map<String, Any?>> {
        val unfolded = unfoldRfcLines(raw.removePrefix("\uFEFF"))
        val contacts = mutableListOf<Map<String, Any?>>()
        var current: LinkedHashMap<String, MutableList<String>>? = null

        for (line in unfolded) {
            val upper = line.uppercase()
            if (upper == "BEGIN:VCARD") {
                current = linkedMapOf()
                continue
            }
            if (upper == "END:VCARD") {
                current?.let { fields ->
                    contacts += linkedMapOf(
                        "name" to (fields["FN"]?.firstOrNull()
                            ?: fields["N"]?.firstOrNull()?.split(';')?.filter { it.isNotBlank() }?.reversed()?.joinToString(" ")
                            ?: ""),
                        "phone" to fields["TEL"]?.joinToString(" / ").orEmpty(),
                        "email" to fields["EMAIL"]?.joinToString(" / ").orEmpty(),
                        "organization" to fields["ORG"]?.firstOrNull().orEmpty(),
                        "title" to fields["TITLE"]?.firstOrNull().orEmpty(),
                        "address" to fields["ADR"]?.firstOrNull()?.replace(';', ' ')?.trim().orEmpty(),
                        "note" to fields["NOTE"]?.joinToString(" ").orEmpty()
                    )
                }
                current = null
                continue
            }
            val bag = current ?: continue
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) continue
            val propHeader = line.substring(0, colonIdx)
            val rawVal = line.substring(colonIdx + 1)
            val propName = propHeader.substringBefore(';').uppercase()
            val isQuotedPrintable = propHeader.uppercase().contains("QUOTED-PRINTABLE")
            val declaredCharset = Regex("""(?:^|;)CHARSET=([^;]+)""", RegexOption.IGNORE_CASE)
                .find(propHeader)?.groupValues?.get(1)?.trim()
                ?.let { name ->
                    when (name.uppercase()) {
                        "GB2312", "GBK", "CP936" -> runCatching { java.nio.charset.Charset.forName("GB18030") }.getOrNull()
                        else -> runCatching { java.nio.charset.Charset.forName(name) }.getOrNull()
                    }
                } ?: Charsets.UTF_8
            val decoded = if (isQuotedPrintable) {
                decodeQuotedPrintableWithCharset(rawVal, declaredCharset)
            } else {
                unescapeRfcValue(rawVal)
            }
            bag.getOrPut(propName) { mutableListOf() } += decoded.trim()
        }
        return contacts
    }

    fun writeVCard(rows: List<Map<String, Any?>>): String = buildString {
        for (row in rows) {
            val name = pickField(row, listOf("name", "fn", "fullname", "姓名", "名字"))
            val phone = pickField(row, listOf("phone", "tel", "mobile", "电话", "手机", "手机号"))
            val email = pickField(row, listOf("email", "mail", "邮箱"))
            val org = pickField(row, listOf("organization", "org", "company", "公司", "单位"))
            val title = pickField(row, listOf("title", "role", "职位"))
            val address = pickField(row, listOf("address", "adr", "地址"))
            val note = pickField(row, listOf("note", "memo", "备注"))

            append("BEGIN:VCARD\r\n")
            append("VERSION:3.0\r\n")
            val safeName = name.ifBlank { phone.ifBlank { email.ifBlank { "Contact" } } }
            append("FN:").append(escapeVCardValue(safeName)).append("\r\n")
            append("N:").append(escapeVCardValue(safeName)).append(";;;;\r\n")
            if (phone.isNotBlank()) {
                phone.split('/', ',', ';').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                    append("TEL;TYPE=CELL:").append(it).append("\r\n")
                }
            }
            if (email.isNotBlank()) {
                email.split('/', ',', ';').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                    append("EMAIL;TYPE=INTERNET:").append(it).append("\r\n")
                }
            }
            if (org.isNotBlank()) append("ORG:").append(escapeVCardValue(org)).append("\r\n")
            if (title.isNotBlank()) append("TITLE:").append(escapeVCardValue(title)).append("\r\n")
            if (address.isNotBlank()) append("ADR:;;").append(escapeVCardValue(address)).append(";;;;\r\n")
            if (note.isNotBlank()) append("NOTE:").append(escapeVCardValue(note)).append("\r\n")
            append("END:VCARD\r\n")
        }
    }

    fun parseICalendar(raw: String): List<Map<String, Any?>> {
        val unfolded = unfoldRfcLines(raw.removePrefix("\uFEFF"))
        val events = mutableListOf<Map<String, Any?>>()
        var current: LinkedHashMap<String, String>? = null

        for (line in unfolded) {
            val upper = line.uppercase()
            if (upper == "BEGIN:VEVENT") {
                current = linkedMapOf()
                continue
            }
            if (upper == "END:VEVENT") {
                current?.let { f ->
                    events += linkedMapOf(
                        "summary" to f["SUMMARY"].orEmpty(),
                        "start" to formatIcalDateTime(f["DTSTART"].orEmpty()),
                        "end" to formatIcalDateTime(f["DTEND"].orEmpty()),
                        "location" to f["LOCATION"].orEmpty(),
                        "status" to f["STATUS"].orEmpty(),
                        "description" to f["DESCRIPTION"].orEmpty()
                    )
                }
                current = null
                continue
            }
            val bag = current ?: continue
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) continue
            val propName = line.substring(0, colonIdx).substringBefore(';').uppercase()
            val value = unescapeRfcValue(line.substring(colonIdx + 1)).trim()
            bag[propName] = value
        }
        return events
    }

    // ---------------------------------------------------------------- generic conversions

    fun asRows(value: Any?): List<Map<String, Any?>> = when (value) {
        is List<*> -> value.mapIndexed { idx, item ->
            when (item) {
                is Map<*, *> -> toStringKeyedMap(item)
                else -> linkedMapOf("index" to (idx + 1), "value" to item)
            }
        }
        is Map<*, *> -> {
            val converted = toStringKeyedMap(value)
            if (converted.size == 1 && converted.values.first() is List<*>) {
                asRows(converted.values.first())
            } else {
                listOf(converted)
            }
        }
        else -> listOf(linkedMapOf("value" to value))
    }

    fun rowsToMarkdownTable(rows: List<Map<String, Any?>>, title: String): String {
        if (rows.isEmpty()) return "# $title\n\n_(No data)_\n"
        val headers = linkedSetOf<String>().apply { rows.forEach { addAll(it.keys) } }.toList()
        return buildString {
            append("# ").append(title).append("\n\n")
            append("| ").append(headers.joinToString(" | ") { it.replace("|", "\\|") }).append(" |\n")
            append("| ").append(headers.joinToString(" | ") { "---" }).append(" |\n")
            for (row in rows) {
                append("| ")
                append(headers.joinToString(" | ") { h ->
                    scalarText(row[h]).replace("|", "\\|").replace('\n', ' ')
                })
                append(" |\n")
            }
        }
    }

    fun rowsToPlainText(rows: List<Map<String, Any?>>): String = buildString {
        rows.forEachIndexed { idx, row ->
            if (idx > 0) append("\n---\n")
            for ((k, v) in row) {
                val text = scalarText(v)
                if (text.isNotEmpty()) append(k).append(": ").append(text).append('\n')
            }
        }
    }

    // ---------------------------------------------------------------- small internal utils

    private fun stripHashComment(line: String, requireLeadingSpace: Boolean = false): String {
        var inSingle = false
        var inDouble = false
        for (i in line.indices) {
            val ch = line[i]
            if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '"' && !inSingle && (i == 0 || line[i - 1] != '\\')) inDouble = !inDouble
            else if (ch == '#' && !inSingle && !inDouble) {
                if (!requireLeadingSpace || i == 0 || line[i - 1].isWhitespace()) {
                    return line.substring(0, i)
                }
            }
        }
        return line
    }

    private fun findKeyValueColon(text: String): Int {
        var inSingle = false
        var inDouble = false
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '"' && !inSingle && (i == 0 || text[i - 1] != '\\')) inDouble = !inDouble
            else if (ch == ':' && !inSingle && !inDouble && (i + 1 == text.length || text[i + 1] == ' ')) return i
        }
        return -1
    }

    private fun findEqualsOutsideQuotes(text: String): Int {
        var inSingle = false
        var inDouble = false
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '"' && !inSingle && (i == 0 || text[i - 1] != '\\')) inDouble = !inDouble
            else if (ch == '=' && !inSingle && !inDouble) return i
        }
        return -1
    }

    private fun parseYamlScalar(raw: String): Any? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "null" || trimmed == "~") return null
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            val inner = trimmed.substring(1, trimmed.length - 1).trim()
            if (inner.isEmpty()) return emptyList<Any?>()
            return splitTopLevel(inner, ',').map { parseYamlScalar(it) }
        }
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            val inner = trimmed.substring(1, trimmed.length - 1).trim()
            if (inner.isEmpty()) return emptyMap<String, Any?>()
            val obj = linkedMapOf<String, Any?>()
            for (part in splitTopLevel(inner, ',')) {
                val c = part.indexOf(':')
                if (c > 0) obj[unquote(part.substring(0, c).trim())] = parseYamlScalar(part.substring(c + 1))
            }
            return obj
        }
        if ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) ||
            (trimmed.startsWith("'") && trimmed.endsWith("'"))
        ) {
            return unquote(trimmed)
        }
        return parseScalarOrString(trimmed)
    }

    private fun parseTomlValue(raw: String): Any? {
        val trimmed = raw.trim()
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            val inner = trimmed.substring(1, trimmed.length - 1).trim()
            if (inner.isEmpty()) return emptyList<Any?>()
            return splitTopLevel(inner, ',').filter { it.isNotBlank() }.map { parseTomlValue(it) }
        }
        if ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) ||
            (trimmed.startsWith("'") && trimmed.endsWith("'"))
        ) {
            return unquote(trimmed)
        }
        return parseScalarOrString(trimmed)
    }

    private fun splitTopLevel(input: String, delimiter: Char): List<String> {
        val parts = mutableListOf<String>()
        var inSingle = false
        var inDouble = false
        var depth = 0
        var start = 0
        for (i in input.indices) {
            val ch = input[i]
            if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '"' && !inSingle && (i == 0 || input[i - 1] != '\\')) inDouble = !inDouble
            else if (!inSingle && !inDouble) {
                when (ch) {
                    '[', '{' -> depth++
                    ']', '}' -> depth = (depth - 1).coerceAtLeast(0)
                    delimiter -> if (depth == 0) {
                        parts += input.substring(start, i).trim()
                        start = i + 1
                    }
                }
            }
        }
        if (start <= input.length) parts += input.substring(start).trim()
        return parts
    }

    private fun bracketBalance(text: String): Int {
        var depth = 0
        var inSingle = false
        var inDouble = false
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '"' && !inSingle && (i == 0 || text[i - 1] != '\\')) inDouble = !inDouble
            else if (!inSingle && !inDouble) {
                if (ch == '[' || ch == '{') depth++
                else if (ch == ']' || ch == '}') depth--
            }
        }
        return depth
    }

    private fun parseDottedKey(raw: String): List<String> =
        splitTopLevel(raw.trim(), '.').map { unquote(it.trim()) }.filter { it.isNotEmpty() }

    @Suppress("UNCHECKED_CAST")
    private fun navigateTomlTable(root: MutableMap<String, Any?>, path: List<String>): MutableMap<String, Any?> {
        var cur: MutableMap<String, Any?> = root
        for (segment in path) {
            val existing = cur[segment]
            cur = when (existing) {
                is MutableMap<*, *> -> existing as MutableMap<String, Any?>
                is MutableList<*> -> (existing.lastOrNull() as? MutableMap<String, Any?>) ?: linkedMapOf<String, Any?>().also {
                    cur[segment] = it
                }
                else -> linkedMapOf<String, Any?>().also { cur[segment] = it }
            }
        }
        return cur
    }

    @Suppress("UNCHECKED_CAST")
    private fun navigateTomlArrayTable(root: MutableMap<String, Any?>, path: List<String>): MutableMap<String, Any?> {
        var cur: MutableMap<String, Any?> = root
        for (i in 0 until path.lastIndex) {
            cur = navigateTomlTable(cur, listOf(path[i]))
        }
        val key = path.last()
        val list = (cur[key] as? MutableList<MutableMap<String, Any?>>)
            ?: mutableListOf<MutableMap<String, Any?>>().also { cur[key] = it }
        return linkedMapOf<String, Any?>().also { list += it }
    }

    @Suppress("UNCHECKED_CAST")
    private fun putDotted(target: MutableMap<String, Any?>, path: List<String>, value: Any?) {
        if (path.isEmpty()) return
        var cur = target
        for (i in 0 until path.lastIndex) {
            val seg = path[i]
            val next = cur[seg] as? MutableMap<String, Any?> ?: linkedMapOf<String, Any?>().also { cur[seg] = it }
            cur = next
        }
        cur[path.last()] = value
    }

    private fun parseScalarOrString(raw: String?): Any? {
        if (raw == null) return ""
        return when {
            raw.equals("true", ignoreCase = true) -> true
            raw.equals("false", ignoreCase = true) -> false
            raw.equals("null", ignoreCase = true) -> null
            raw == "0" || (raw.toLongOrNull() != null && !raw.startsWith("0") && !raw.startsWith("-0")) -> raw.toLong()
            raw.toDoubleOrNull() != null && raw.contains('.') -> raw.toDouble()
            else -> raw
        }
    }

    private fun unquote(text: String): String {
        if (text.length >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            val inner = text.substring(1, text.length - 1)
            val sb = StringBuilder(inner.length)
            var i = 0
            while (i < inner.length) {
                val ch = inner[i]
                if (ch == '\\' && i + 1 < inner.length) {
                    when (inner[i + 1]) {
                        '\\' -> { sb.append('\\'); i += 2 }
                        '"' -> { sb.append('"'); i += 2 }
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'b' -> { sb.append('\b'); i += 2 }
                        'f' -> { sb.append('\u000C'); i += 2 }
                        else -> { sb.append(ch); i++ }
                    }
                } else {
                    sb.append(ch)
                    i++
                }
            }
            return sb.toString()
        }
        if (text.length >= 2 && text.startsWith("'") && text.endsWith("'")) {
            return text.substring(1, text.length - 1).replace("''", "'")
        }
        return text
    }

    private fun formatYamlKey(key: String): String =
        if (key.isEmpty() || key.any { it.isWhitespace() || it in ":#{}[],&*!|>'\"%@`" }) {
            buildString { appendJsonString(this, key) }
        } else key

    private fun formatYamlScalar(value: Any?): String = when (value) {
        null -> "null"
        is Boolean, is Number -> value.toString()
        else -> {
            val s = value.toString()
            if (s.isEmpty() || s.contains('\n') || s.contains(':') || s.contains('#') ||
                s.startsWith('-') || s.startsWith('[') || s.startsWith('{') ||
                s in setOf("true", "false", "null", "~")
            ) {
                buildString { appendJsonString(this, s) }
            } else s
        }
    }

    private fun formatTomlKey(key: String): String =
        if (key.isNotEmpty() && key.all { it.isLetterOrDigit() || it == '_' || it == '-' }) key
        else buildString { appendJsonString(this, key) }

    private fun formatTomlValue(value: Any?): String = when (value) {
        null -> "\"\""
        is Boolean, is Number -> value.toString()
        is Iterable<*> -> value.joinToString(", ", prefix = "[", postfix = "]") { formatTomlValue(it) }
        else -> buildString { appendJsonString(this, value.toString()) }
    }

    private fun isNestedContainer(value: Any?): Boolean =
        (value is Map<*, *> && value.isNotEmpty()) || (value is Iterable<*> && value.iterator().hasNext())

    private fun sanitizeXmlTag(name: String): String {
        val cleaned = name.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return if (cleaned.isEmpty() || (!cleaned[0].isLetter() && cleaned[0] != '_')) "_$cleaned" else cleaned
    }

    private fun escapeXmlText(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun escapeXmlAttr(text: String): String = escapeXmlText(text).replace("\"", "&quot;")

    private fun toStringKeyedMap(value: Any?): LinkedHashMap<String, Any?> {
        val result = linkedMapOf<String, Any?>()
        if (value is Map<*, *>) {
            for ((k, v) in value) {
                result[k?.toString().orEmpty()] = v
            }
        } else {
            result["value"] = value
        }
        return result
    }

    private fun flattenToKeyValues(value: Any?, prefix: String): LinkedHashMap<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        when (value) {
            is Map<*, *> -> {
                for ((k, v) in value) {
                    val key = if (prefix.isEmpty()) k?.toString().orEmpty() else "$prefix.${k?.toString().orEmpty()}"
                    out.putAll(flattenToKeyValues(v, key))
                }
            }
            is List<*> -> {
                value.forEachIndexed { idx, item ->
                    val key = if (prefix.isEmpty()) "[$idx]" else "$prefix.$idx"
                    out.putAll(flattenToKeyValues(item, key))
                }
            }
            else -> out[prefix.ifEmpty { "value" }] = value
        }
        return out
    }

    private fun unfoldRfcLines(raw: String): List<String> {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        // Handle both standard RFC folding (newline + space/tab) and soft QUOTED-PRINTABLE `=` line breaks.
        val out = mutableListOf<String>()
        for (line in normalized.lineSequence()) {
            if (out.isNotEmpty() && (line.startsWith(" ") || line.startsWith("\t"))) {
                out[out.lastIndex] = out.last() + line.drop(1)
            } else if (out.isNotEmpty() && out.last().endsWith("=") && out.last().uppercase().contains("QUOTED-PRINTABLE")) {
                out[out.lastIndex] = out.last().dropLast(1) + line
            } else if (out.isNotEmpty() && out.last().endsWith("=") && !line.contains(':')) {
                out[out.lastIndex] = out.last().dropLast(1) + line
            } else {
                out += line
            }
        }
        return out
    }

    private fun decodeQuotedPrintableWithCharset(raw: String, charset: java.nio.charset.Charset): String {
        val bytes = ByteArrayOutputStream(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '=' && i + 2 < raw.length) {
                val hex = raw.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    bytes.write(hex)
                    i += 3
                    continue
                }
            }
            if (ch.code < 0x80) {
                bytes.write(ch.code)
            } else {
                bytes.write(ch.toString().toByteArray(charset))
            }
            i++
        }
        return String(bytes.toByteArray(), charset)
    }

    private fun unescapeRfcValue(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (raw[i + 1]) {
                    '\\' -> { sb.append('\\'); i += 2 }
                    'n', 'N' -> { sb.append('\n'); i += 2 }
                    ',' -> { sb.append(','); i += 2 }
                    ';' -> { sb.append(';'); i += 2 }
                    else -> { sb.append(ch); i++ }
                }
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    private fun escapeVCardValue(text: String): String = text
        .replace("\\", "\\\\")
        .replace("\n", "\\n")
        .replace(",", "\\,")
        .replace(";", "\\;")

    private fun pickField(row: Map<String, Any?>, candidates: List<String>): String {
        for (candidate in candidates) {
            for ((k, v) in row) {
                if (k.trim().equals(candidate, ignoreCase = true)) {
                    val str = scalarText(v).trim()
                    if (str.isNotEmpty()) return str
                }
            }
        }
        return ""
    }

    private fun formatIcalDateTime(raw: String): String {
        val clean = raw.trim()
        val match = ICAL_DATE_REGEX.matchEntire(clean)
            ?: return clean
        val gv = match.groupValues
        val y = gv[1]
        val m = gv[2]
        val d = gv[3]
        val hh = gv[4]
        val mm = gv[5]
        val z = gv[7]
        return if (hh.isNotEmpty()) {
            val suffix = if (z.isNotEmpty()) " UTC" else ""
            "$y-$m-$d $hh:$mm$suffix"
        } else {
            "$y-$m-$d"
        }
    }

    private fun scalarText(value: Any?): String = when (value) {
        null -> ""
        is Map<*, *>, is Iterable<*> -> writeJson(value, pretty = false)
        else -> value.toString()
    }

    private val ICAL_DATE_REGEX = Regex("^(\\d{4})(\\d{2})(\\d{2})(?:T(\\d{2})(\\d{2})(\\d{2})?(Z)?)?$")
    private val YAML_BLOCK_SCALAR_REGEX = Regex("^[|>][+-]?\\d*$")
    private const val MAX_JSON_DEPTH = 128
}
