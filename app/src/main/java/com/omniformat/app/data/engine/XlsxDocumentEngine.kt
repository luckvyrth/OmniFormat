package com.omniformat.app.data.engine

import com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock
import com.omniformat.app.data.engine.OfficeDocumentEngine.XlsxSheet
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Spreadsheet (XLS/XLSX) parser, exporter, and OOXML writer extracted from [OfficeDocumentEngine].
 */
internal class XlsxDocumentEngine(
    private val documentConverter: DocumentConverter
) {
    suspend fun convertFromXls(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val sheets = LegacyXlsParser.extractSheets(sourceFile, documentConverter, ::parseXlsxSheets)
        if (sheets.isEmpty()) throw ConversionException(ConversionError.EmptyDocument)
        onProgress(0.45f)
        exportSheets(sheets, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    suspend fun convertFromXlsx(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val sheets = parseXlsxSheets(sourceFile)
        if (sheets.isEmpty()) throw ConversionException(ConversionError.EmptyDocument)
        onProgress(0.45f)
        exportSheets(sheets, targetFormat, quality, outputFile, baseTitle, onProgress)
    }

    suspend fun exportSheets(
        sheets: List<XlsxSheet>,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        val firstRows = sheets.first().rows
        when (targetFormat) {
            FileFormat.XLSX -> {
                writeMultiSheetXlsx(sheets, outputFile)
                onProgress(0.95f)
            }
            FileFormat.CSV -> {
                outputFile.writeText(rowsToDelimited(firstRows, ','), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.TSV -> {
                outputFile.writeText(rowsToDelimited(firstRows, '\t'), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.JSON -> {
                val root = JSONArray()
                sheets.forEach { sheet ->
                    root.put(
                        JSONObject().apply {
                            put("sheet", sheet.name)
                            put("rows", JSONArray(sheet.rows.map { JSONArray(it) }))
                        }
                    )
                }
                outputFile.writeText(root.toString(2), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.ZIP -> {
                ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                    val used = mutableSetOf<String>()
                    sheets.forEachIndexed { idx, sheet ->
                        val cleanName = sheet.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "sheet_${idx + 1}" }
                        var entryName = "$cleanName.csv"
                        var suffix = 2
                        while (!used.add(entryName)) {
                            entryName = "${cleanName}_$suffix.csv"
                            suffix++
                        }
                        zos.putNextEntry(ZipEntry(entryName))
                        zos.write(rowsToDelimited(sheet.rows, ',').toByteArray(Charsets.UTF_8))
                        zos.closeEntry()
                    }
                    zos.flush()
                }
                onProgress(0.95f)
            }
            FileFormat.MARKDOWN -> {
                outputFile.writeText(xlsxToMarkdown(sheets), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.HTML -> {
                val htmlBody = buildString {
                    sheets.forEach { sheet ->
                        append("<h2>").append(documentConverter.escapeHtmlPublic(sheet.name)).append("</h2>\n")
                        append("<table>\n")
                        sheet.rows.forEachIndexed { rIdx, row ->
                            append("<tr>")
                            val tag = if (rIdx == 0) "th" else "td"
                            row.forEach { cell ->
                                append("<$tag>").append(documentConverter.escapeHtmlPublic(cell)).append("</$tag>")
                            }
                            append("</tr>\n")
                        }
                        append("</table>\n")
                    }
                }
                outputFile.writeText(documentConverter.wrapStyledHtmlPublic(baseTitle, htmlBody), Charsets.UTF_8)
                onProgress(0.95f)
            }
            FileFormat.PDF -> {
                val maxCols = sheets.maxOfOrNull { s -> s.rows.maxOfOrNull { it.size } ?: 0 } ?: 0
                val richBlocks = buildList {
                    sheets.forEachIndexed { idx, sheet ->
                        add(DocxBlock(text = sheet.name, headingLevel = 2, pageBreakBefore = idx > 0))
                        if (sheet.rows.isNotEmpty()) {
                            add(DocxBlock(tableRows = sheet.rows))
                        }
                    }
                }
                documentConverter.renderRichBlocksToPdf(
                    blocks = richBlocks,
                    quality = quality,
                    outputFile = outputFile,
                    landscape = maxCols > 5,
                    onProgress = onProgress
                )
            }
            else -> throw ConversionException(ConversionError.UnsupportedConversion("XLSX", targetFormat.label))
        }
    }

    suspend fun convertToXlsx(
        sourceFile: File,
        sourceFormat: FileFormat,
        quality: QualityPreset,
        baseTitle: String,
        outputFile: File,
        enableScannedPdfOcr: Boolean = false,
        ocrScript: com.omniformat.app.domain.model.OcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
        onProgress: (Float) -> Unit
    ) {
        if (sourceFormat == FileFormat.PDF) {
            val richBlocks = documentConverter.extractRichBlocksFromPdf(
                sourceFile = sourceFile,
                quality = quality,
                enableScannedPdfOcr = enableScannedPdfOcr,
                ocrScript = ocrScript,
                onProgress = { p -> onProgress(0.15f + p * 0.72f) }
            )
            val sheets = extractSheetsFromPdfBlocks(richBlocks, baseTitle.ifBlank { "Sheet1" })
            writeMultiSheetXlsx(sheets, outputFile)
            onProgress(0.95f)
            return
        }
        val raw = documentConverter.readTextWithCharsetFallback(sourceFile)
        onProgress(0.40f)
        val rows: List<List<String>> = when (sourceFormat) {
            FileFormat.CSV -> parseDelimitedRows(raw, ',')
            FileFormat.TSV -> parseDelimitedRows(raw, '\t')
            FileFormat.JSON -> parseJsonToRows(raw)
            else -> throw ConversionException(ConversionError.UnsupportedConversion(sourceFormat.label, "XLSX"))
        }
        writeMinimalXlsx(baseTitle.ifBlank { "Sheet1" }, rows, outputFile)
        onProgress(0.95f)
    }

    fun extractSheetsFromPdfBlocks(
        blocks: List<DocxBlock>,
        fallbackSheetName: String = "Sheet1"
    ): List<XlsxSheet> {
        val tables = blocks.mapNotNull { block ->
            val cleanedRows = block.tableRows
                .map { row -> row.map { it.trim() } }
                .filter { row -> row.any { it.isNotEmpty() } }
            cleanedRows.takeIf { it.isNotEmpty() }
        }
        if (tables.isNotEmpty()) {
            return tables.mapIndexed { idx, rows ->
                XlsxSheet(name = "Table ${idx + 1}", rows = rows)
            }
        }
        val fallbackRows = buildList {
            blocks.forEach { block ->
                val rawText = if (block.runs.isNotEmpty()) {
                    block.runs.joinToString("") { it.text }
                } else {
                    block.text
                }
                rawText.lines().forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) {
                        val cells = when {
                            '\t' in trimmed -> trimmed.split('\t').map { it.trim() }
                            Regex("\\s{2,}").containsMatchIn(trimmed) ->
                                trimmed.split(Regex("\\s{2,}")).map { it.trim() }.filter { it.isNotEmpty() }
                            else -> listOf(trimmed)
                        }
                        if (cells.any { it.isNotEmpty() }) {
                            add(cells)
                        }
                    }
                }
            }
        }
        return listOf(XlsxSheet(name = fallbackSheetName.ifBlank { "Sheet1" }, rows = fallbackRows))
    }

    fun parseXlsxSheets(file: File): List<XlsxSheet> {
        ZipFile(file).use { zip ->
            val sharedStrings = zip.getEntry("xl/sharedStrings.xml")?.let { entry ->
                zip.getInputStream(entry).use { parseSharedStrings(it) }
            }.orEmpty()
            val dateStyleIndices = parseXlsxDateStyleIndices(zip)
            val relMap = OfficeOoxmlSupport.parseOoxmlRels(zip, "xl/_rels/workbook.xml.rels", "xl")

            var use1904Dates = false
            val declaredSheets = zip.getEntry("xl/workbook.xml")?.let { entry ->
                zip.getInputStream(entry).use { input ->
                    val dom = OfficeOoxmlSupport.parseXml(input)
                    val wbPr = OfficeOoxmlSupport.findFirstChildByLocalName(dom.documentElement, "workbookPr")
                    val d1904 = wbPr?.getAttribute("date1904").orEmpty()
                    use1904Dates = d1904 == "1" || d1904.equals("true", ignoreCase = true)
                    parseWorkbookSheetRefs(dom.documentElement)
                }
            }.orEmpty()

            if (declaredSheets.isNotEmpty()) {
                val resolved = declaredSheets.mapIndexedNotNull { idx, (name, rId) ->
                    val targetPath = rId?.let { relMap[it] } ?: "xl/worksheets/sheet${idx + 1}.xml"
                    val entry = zip.getEntry(targetPath) ?: return@mapIndexedNotNull null
                    val rows = zip.getInputStream(entry).use {
                        parseWorksheetRows(it, sharedStrings, dateStyleIndices, use1904Dates)
                    }
                    XlsxSheet(name = name.ifBlank { "Sheet${idx + 1}" }, rows = rows)
                }
                if (resolved.isNotEmpty()) return resolved
            }

            val sheetEntries = zip.entries().toList()
                .filter { !it.isDirectory && Regex("^xl/worksheets/sheet\\d+\\.xml$").matches(it.name) }
                .sortedBy {
                    Regex("\\d+").find(it.name)?.value?.toIntOrNull() ?: Int.MAX_VALUE
                }

            return sheetEntries.mapIndexed { idx, entry ->
                val rows = zip.getInputStream(entry).use {
                    parseWorksheetRows(it, sharedStrings, dateStyleIndices, use1904Dates)
                }
                val name = declaredSheets.getOrNull(idx)?.first ?: "Sheet${idx + 1}"
                XlsxSheet(name = name, rows = rows)
            }
        }
    }

    fun writeMinimalXlsx(sheetName: String, rows: List<List<String>>, outputFile: File) {
        writeMultiSheetXlsx(listOf(XlsxSheet(name = sheetName, rows = rows)), outputFile)
    }

    fun writeMultiSheetXlsx(sheets: List<XlsxSheet>, outputFile: File) {
        val effectiveSheets = sheets.ifEmpty { listOf(XlsxSheet("Sheet1", emptyList())) }
        val usedSheetNames = mutableSetOf<String>()
        val sanitizedSheets = effectiveSheets.mapIndexed { idx, sheet ->
            val sanitized = sanitizeXlsxSheetName(sheet.name, fallbackIndex = idx + 1, usedNames = usedSheetNames)
            sanitized to sheet.rows
        }

        val worksheetOverrides = sanitizedSheets.indices.joinToString("\n  ") { idx ->
            """<Override PartName="/xl/worksheets/sheet${idx + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
        }
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  $worksheetOverrides
</Types>"""

        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

        val workbookRelEntries = sanitizedSheets.indices.joinToString("\n  ") { idx ->
            """<Relationship Id="rId${idx + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${idx + 1}.xml"/>"""
        }
        val workbookRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  $workbookRelEntries
</Relationships>"""

        val sheetDeclEntries = sanitizedSheets.mapIndexed { idx, (name, _) ->
            """<sheet name="${OfficeOoxmlSupport.escapeXml(name)}" sheetId="${idx + 1}" r:id="rId${idx + 1}"/>"""
        }.joinToString("\n    ")
        val workbookXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    $sheetDeclEntries
  </sheets>
</workbook>"""

        ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
            zos.setLevel(Deflater.DEFAULT_COMPRESSION)
            OfficeOoxmlSupport.putZipText(zos, "[Content_Types].xml", contentTypes)
            OfficeOoxmlSupport.putZipText(zos, "_rels/.rels", rels)
            OfficeOoxmlSupport.putZipText(zos, "xl/workbook.xml", workbookXml)
            OfficeOoxmlSupport.putZipText(zos, "xl/_rels/workbook.xml.rels", workbookRels)
            sanitizedSheets.forEachIndexed { idx, (_, rows) ->
                val sheetDataXml = buildString {
                    rows.forEachIndexed { rIdx, row ->
                        val rowNum = rIdx + 1
                        append("<row r=\"$rowNum\">")
                        row.forEachIndexed { cIdx, cellValue ->
                            val ref = "${columnIndexToName(cIdx)}$rowNum"
                            if (isSafeXlsxNumericLiteral(cellValue)) {
                                append("<c r=\"$ref\"><v>${OfficeOoxmlSupport.escapeXml(cellValue)}</v></c>")
                            } else {
                                append("<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${OfficeOoxmlSupport.escapeXml(cellValue)}</t></is></c>")
                            }
                        }
                        append("</row>")
                    }
                }
                val sheetXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>$sheetDataXml</sheetData>
</worksheet>"""
                OfficeOoxmlSupport.putZipText(zos, "xl/worksheets/sheet${idx + 1}.xml", sheetXml)
            }
            zos.flush()
        }
    }

    private fun sanitizeXlsxSheetName(raw: String, fallbackIndex: Int, usedNames: MutableSet<String>): String {
        val cleaned = raw
            .replace(Regex("[:\\\\/?*\\[\\]\\u0000-\\u001F]"), "_")
            .trim()
            .trim('\'')
            .take(31)
            .ifBlank { "Sheet$fallbackIndex" }
        var candidate = cleaned
        var suffix = 2
        while (!usedNames.add(candidate.lowercase())) {
            val tag = "_$suffix"
            candidate = cleaned.take((31 - tag.length).coerceAtLeast(1)) + tag
            suffix++
        }
        return candidate
    }

    private fun isSafeXlsxNumericLiteral(raw: String): Boolean {
        if (raw.isEmpty() || raw.length > 24) return false
        if (!STRICT_XLSX_NUMBER_REGEX.matches(raw)) return false
        // Preserve long IDs (>15 significant digits) as text so Excel doesn't truncate precision.
        if (raw.count { it.isDigit() } > 15) return false
        val parsed = raw.toDoubleOrNull() ?: return false
        return parsed.isFinite()
    }

    private fun parseSharedStrings(input: InputStream): List<String> {
        val dom = OfficeOoxmlSupport.parseXml(input)
        val siList = OfficeOoxmlSupport.directChildrenByLocalName(dom.documentElement, "si")
        return siList.map { si -> OfficeOoxmlSupport.collectDescendantText(si, setOf("t"), skipTags = setOf("rPh")) }
    }

    private fun parseWorkbookSheetRefs(workbookRoot: Element): List<Pair<String, String?>> {
        val sheets = OfficeOoxmlSupport.findFirstChildByLocalName(workbookRoot, "sheets") ?: return emptyList()
        return OfficeOoxmlSupport.directChildrenByLocalName(sheets, "sheet").map { el ->
            val name = el.getAttribute("name")
            val rId = OfficeOoxmlSupport.elementAttrByLocalName(el, "id")
            name to rId
        }
    }

    private fun parseXlsxDateStyleIndices(zip: ZipFile): Set<Int> {
        val entry = zip.getEntry("xl/styles.xml") ?: return emptySet()
        val dom = try {
            zip.getInputStream(entry).use { OfficeOoxmlSupport.parseXml(it) }
        } catch (e: ConversionException) {
            throw e
        } catch (_: Exception) {
            return emptySet()
        }
        val customDateFmtIds = mutableSetOf<Int>()
        val numFmts = OfficeOoxmlSupport.findFirstChildByLocalName(dom.documentElement, "numFmts")
        if (numFmts != null) {
            for (nf in OfficeOoxmlSupport.directChildrenByLocalName(numFmts, "numFmt")) {
                val id = nf.getAttribute("numFmtId").toIntOrNull() ?: continue
                val code = nf.getAttribute("formatCode")
                if (isExcelDateFormatCode(code)) customDateFmtIds += id
            }
        }
        val cellXfs = OfficeOoxmlSupport.findFirstChildByLocalName(dom.documentElement, "cellXfs") ?: return emptySet()
        val dateXfs = mutableSetOf<Int>()
        OfficeOoxmlSupport.directChildrenByLocalName(cellXfs, "xf").forEachIndexed { idx, xf ->
            val numFmtId = xf.getAttribute("numFmtId").toIntOrNull() ?: return@forEachIndexed
            if (numFmtId in BUILTIN_EXCEL_DATE_FMT_IDS || numFmtId in customDateFmtIds) {
                dateXfs += idx
            }
        }
        return dateXfs
    }

    private fun isExcelDateFormatCode(rawCode: String): Boolean {
        if (rawCode.isBlank()) return false
        val stripped = rawCode
            .replace(Regex("\"[^\"]*\""), "")
            .replace(Regex("\\[[^\\]]*\\]"), "")
            .replace(Regex("\\\\."), "")
            .lowercase()
        return stripped.contains('y') || stripped.contains('d') ||
            (stripped.contains('m') && (stripped.contains('/') || stripped.contains('-') || stripped.contains(':')))
    }

    private fun formatExcelSerialDate(serial: Double, use1904: Boolean): String? {
        if (!serial.isFinite() || serial < 1.0 || serial > 2958465.0) return null
        val epoch = if (use1904) {
            java.time.LocalDate.of(1904, 1, 1)
        } else {
            // Excel 1900 system counts 1900-02-29 as serial 60; 1899-12-30 aligns all dates >= 61.
            java.time.LocalDate.of(1899, 12, 30)
        }
        val wholeDays = serial.toLong()
        val fracDay = serial - wholeDays.toDouble()
        val date = epoch.plusDays(wholeDays)
        return if (fracDay >= 0.0005) {
            val totalSecs = (fracDay * 86400.0).toLong().coerceIn(0L, 86399L)
            val hh = totalSecs / 3600L
            val mm = (totalSecs % 3600L) / 60L
            String.format(java.util.Locale.US, "%s %02d:%02d", date.toString(), hh, mm)
        } else {
            date.toString()
        }
    }

    private fun parseWorksheetRows(
        input: InputStream,
        sharedStrings: List<String>,
        dateStyleIndices: Set<Int> = emptySet(),
        use1904Dates: Boolean = false
    ): List<List<String>> {
        val dom = OfficeOoxmlSupport.parseXml(input)
        val sheetData = OfficeOoxmlSupport.findFirstChildByLocalName(dom.documentElement, "sheetData") ?: return emptyList()
        val parsedRows = mutableListOf<List<String>>()
        for (rowEl in OfficeOoxmlSupport.directChildrenByLocalName(sheetData, "row")) {
            val cells = mutableMapOf<Int, String>()
            var maxCol = -1
            for (cEl in OfficeOoxmlSupport.directChildrenByLocalName(rowEl, "c")) {
                val ref = cEl.getAttribute("r")
                val colIdx = if (ref.isNotBlank()) cellRefToColIndex(ref) else maxCol + 1
                if (colIdx >= MAX_XLSX_COLUMNS) {
                    throw ConversionException(ConversionError.FileSizeLimitExceeded("XLSX column limit ($MAX_XLSX_COLUMNS)"))
                }
                if (colIdx > maxCol) maxCol = colIdx
                val type = cEl.getAttribute("t")
                val styleIdx = cEl.getAttribute("s").toIntOrNull()
                val value = when (type) {
                    "s" -> {
                        val idx = OfficeOoxmlSupport.findFirstChildByLocalName(cEl, "v")?.textContent?.trim()?.toIntOrNull()
                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
                    }
                    "inlineStr" -> {
                        val isEl = OfficeOoxmlSupport.findFirstChildByLocalName(cEl, "is")
                        if (isEl != null) OfficeOoxmlSupport.collectDescendantText(isEl, setOf("t"), skipTags = setOf("rPh")) else ""
                    }
                    "b" -> if (OfficeOoxmlSupport.findFirstChildByLocalName(cEl, "v")?.textContent?.trim() == "1") "true" else "false"
                    else -> {
                        val rawVal = OfficeOoxmlSupport.findFirstChildByLocalName(cEl, "v")?.textContent?.trim().orEmpty()
                        if ((type.isBlank() || type == "n") && styleIdx != null && styleIdx in dateStyleIndices) {
                            rawVal.toDoubleOrNull()?.let { formatExcelSerialDate(it, use1904Dates) } ?: rawVal
                        } else {
                            rawVal
                        }
                    }
                }
                cells[colIdx] = value
            }
            if (maxCol >= 0) {
                parsedRows += List(maxCol + 1) { col -> cells[col].orEmpty() }
            }
        }
        return parsedRows
    }

    private fun xlsxToMarkdown(sheets: List<XlsxSheet>): String = buildString {
        sheets.forEach { sheet ->
            append("## ").append(sheet.name).append("\n\n")
            if (sheet.rows.isNotEmpty()) {
                val cols = sheet.rows.maxOf { it.size }.coerceAtLeast(1)
                sheet.rows.forEachIndexed { rIdx, row ->
                    val padded = List(cols) { c -> row.getOrElse(c) { "" }.replace("|", "\\|") }
                    append("| ").append(padded.joinToString(" | ")).append(" |\n")
                    if (rIdx == 0) {
                        append("| ").append(List(cols) { "---" }.joinToString(" | ")).append(" |\n")
                    }
                }
            }
            append('\n')
        }
    }.trim()

    internal fun rowsToDelimited(rows: List<List<String>>, delimiter: Char): String = buildString {
        val neutralizeFormula = delimiter == ',' || delimiter == '\t'
        rows.forEach { row ->
            append(
                row.joinToString(delimiter.toString()) { rawCell ->
                    val cell = if (neutralizeFormula) sanitizeCsvFormulaCell(rawCell) else rawCell
                    if (delimiter in cell || '"' in cell || '\n' in cell || '\r' in cell) {
                        "\"${cell.replace("\"", "\"\"")}\""
                    } else {
                        cell
                    }
                }
            ).append('\n')
        }
    }

    private fun parseJsonToRows(raw: String): List<List<String>> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return listOf(listOf("value"))
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            if (arr.length() == 0) return listOf(listOf("value"))
            val first = arr.opt(0)
            if (first is JSONObject) {
                val headers = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.keys()?.forEach { headers.add(it) }
                }
                val headerList = headers.toList()
                val out = mutableListOf(headerList)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i)
                    out += headerList.map { key -> obj?.opt(key)?.toString().orEmpty() }
                }
                return out
            }
            if (first is JSONArray) {
                return List(arr.length()) { r ->
                    val rowArr = arr.optJSONArray(r) ?: JSONArray()
                    List(rowArr.length()) { c -> rowArr.opt(c)?.toString().orEmpty() }
                }
            }
            return listOf(listOf("value")) + List(arr.length()) { idx -> listOf(arr.opt(idx)?.toString().orEmpty()) }
        }
        if (trimmed.startsWith("{")) {
            val obj = JSONObject(trimmed)
            val keys = obj.keys().asSequence().toList()
            return listOf(listOf("key", "value")) + keys.map { k -> listOf(k, obj.opt(k)?.toString().orEmpty()) }
        }
        return listOf(listOf("value"), listOf(trimmed))
    }

    private fun parseDelimitedRows(raw: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < raw.length && raw[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delimiter && !inQuotes -> {
                    currentRow += cell.toString()
                    cell.clear()
                }
                (ch == '\n' || ch == '\r') && !inQuotes -> {
                    if (ch == '\r' && i + 1 < raw.length && raw[i + 1] == '\n') i++
                    currentRow += cell.toString()
                    cell.clear()
                    if (currentRow.any { it.isNotEmpty() }) {
                        rows += currentRow.toList()
                    }
                    currentRow.clear()
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow += cell.toString()
            rows += currentRow.toList()
        }
        return rows
    }

    internal fun cellRefToColIndex(ref: String): Int {
        var col = 0L
        for (ch in ref) {
            val digit = when (ch) {
                in 'A'..'Z' -> (ch - 'A' + 1)
                in 'a'..'z' -> (ch - 'a' + 1)
                else -> break
            }
            col = col * 26L + digit
            if (col > MAX_XLSX_COLUMNS.toLong()) {
                throw ConversionException(ConversionError.FileSizeLimitExceeded("XLSX column limit ($MAX_XLSX_COLUMNS)"))
            }
        }
        return (col - 1L).toInt().coerceAtLeast(0)
    }

    private fun columnIndexToName(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.append(('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        }
        return sb.reverse().toString()
    }

    companion object {
        internal const val MAX_XLSX_COLUMNS = 16_384
        val STRICT_XLSX_NUMBER_REGEX = Regex("^-?(?:0|[1-9]\\d*)(?:\\.\\d+)?(?:[eE][+-]?\\d+)?$")
        val BUILTIN_EXCEL_DATE_FMT_IDS = setOf(14, 15, 16, 17, 18, 19, 20, 21, 22, 45, 46, 47)

        internal fun sanitizeCsvFormulaCell(cell: String): String {
            if (cell.isEmpty()) return cell
            val first = cell[0]
            return if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r' || first == '\n') {
                "'$cell"
            } else {
                cell
            }
        }
    }
}
