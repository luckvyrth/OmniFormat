package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified converter for structured data, config files, spreadsheets/CSV/TSV,
 * vCard (.vcf), and iCalendar (.ics), delegating rich HTML/Markdown/PDF rendering
 * to [DocumentConverter].
 */
@Singleton
class DataConverter @Inject constructor(
    private val documentConverter: DocumentConverter
) {

    suspend fun convert(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        onProgress(0.15f)
        if (sourceFile.length() > MAX_DATA_FILE_BYTES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("32 MB"))
        }
        val rawText = DocumentConverter.decodeBytesWithCharsetFallback(sourceFile.readBytes())
        onProgress(0.38f)

        val parsed = parseStructured(rawText, sourceFormat)
        onProgress(0.62f)

        when (targetFormat) {
            FileFormat.HTML -> {
                val htmlBody = rowsToHtmlTable(DataCodecSupport.asRows(parsed), baseTitle)
                outputFile.writeText(
                    documentConverter.wrapStyledHtmlPublic(baseTitle, htmlBody),
                    Charsets.UTF_8
                )
                onProgress(0.95f)
            }

            FileFormat.MARKDOWN -> {
                val md = DataCodecSupport.rowsToMarkdownTable(DataCodecSupport.asRows(parsed), baseTitle)
                outputFile.writeText(md, Charsets.UTF_8)
                onProgress(0.95f)
            }

            FileFormat.PDF -> {
                if (sourceFormat in TABULAR_OR_PIM_FORMATS) {
                    val mapRows = DataCodecSupport.asRows(parsed)
                    val headers = linkedSetOf<String>().apply { mapRows.forEach { addAll(it.keys) } }.toList()
                    val gridRows = if (headers.isNotEmpty()) {
                        buildList {
                            add(headers)
                            for (row in mapRows) {
                                add(
                                    headers.map { h ->
                                        when (val v = row[h]) {
                                            null -> ""
                                            is Map<*, *>, is Iterable<*> -> DataCodecSupport.writeJson(v, pretty = false)
                                            else -> v.toString()
                                        }
                                    }
                                )
                            }
                        }
                    } else emptyList()
                    val richBlocks = buildList {
                        if (baseTitle.isNotBlank()) {
                            add(OfficeDocumentEngine.DocxBlock(text = baseTitle, headingLevel = 1))
                        }
                        if (gridRows.isNotEmpty()) {
                            add(OfficeDocumentEngine.DocxBlock(tableRows = gridRows))
                        }
                    }
                    documentConverter.renderRichBlocksToPdf(
                        blocks = richBlocks,
                        quality = quality,
                        outputFile = outputFile,
                        landscape = headers.size > 5,
                        onProgress = onProgress
                    )
                } else {
                    val prettyJson = DataCodecSupport.writeJson(parsed, pretty = true)
                    documentConverter.convertTextContent(
                        rawText = prettyJson,
                        sourceFormat = FileFormat.TXT,
                        targetFormat = FileFormat.PDF,
                        quality = quality,
                        outputFile = outputFile,
                        baseTitle = baseTitle,
                        onProgress = onProgress
                    )
                }
            }

            FileFormat.TXT -> {
                val textOut = if (sourceFormat in TABULAR_OR_PIM_FORMATS) {
                    DataCodecSupport.rowsToPlainText(DataCodecSupport.asRows(parsed))
                } else {
                    DataCodecSupport.writeJson(parsed, pretty = true)
                }
                outputFile.writeText(textOut, Charsets.UTF_8)
                onProgress(0.95f)
            }

            else -> {
                val rendered = renderStructured(parsed, targetFormat, baseTitle)
                outputFile.writeText(rendered, Charsets.UTF_8)
                onProgress(0.95f)
            }
        }
    }

    internal fun parseStructured(rawText: String, format: FileFormat): Any? = when (format) {
        FileFormat.JSON -> DataCodecSupport.parseJson(rawText)
        FileFormat.JSONL -> DataCodecSupport.parseJsonl(rawText)
        FileFormat.YAML -> DataCodecSupport.parseYaml(rawText)
        FileFormat.TOML -> DataCodecSupport.parseToml(rawText)
        FileFormat.XML -> DataCodecSupport.parseXml(rawText)
        FileFormat.CSV -> DataCodecSupport.parseDelimited(rawText, ',')
        FileFormat.TSV -> DataCodecSupport.parseDelimited(rawText, '\t')
        FileFormat.INI -> DataCodecSupport.parseIni(rawText)
        FileFormat.PROPERTIES -> DataCodecSupport.parseProperties(rawText)
        FileFormat.VCF -> DataCodecSupport.parseVCard(rawText)
        FileFormat.ICS -> DataCodecSupport.parseICalendar(rawText)
        else -> throw ConversionException(ConversionError.UnsupportedConversion(sourceLabel = format.label))
    }

    internal fun renderStructured(value: Any?, targetFormat: FileFormat, rootTitle: String): String =
        when (targetFormat) {
            FileFormat.JSON -> DataCodecSupport.writeJson(value, pretty = true)
            FileFormat.JSONL -> DataCodecSupport.writeJsonl(value)
            FileFormat.YAML -> DataCodecSupport.writeYaml(value)
            FileFormat.TOML -> DataCodecSupport.writeToml(value)
            FileFormat.XML -> DataCodecSupport.writeXml(value, rootName = rootTitle.ifBlank { "root" })
            FileFormat.CSV -> DataCodecSupport.writeDelimited(DataCodecSupport.asRows(value), ',')
            FileFormat.TSV -> DataCodecSupport.writeDelimited(DataCodecSupport.asRows(value), '\t')
            FileFormat.INI -> DataCodecSupport.writeIni(value)
            FileFormat.PROPERTIES -> DataCodecSupport.writeProperties(value)
            FileFormat.VCF -> DataCodecSupport.writeVCard(DataCodecSupport.asRows(value))
            else -> throw ConversionException(ConversionError.UnsupportedConversion(targetLabel = targetFormat.label))
        }

    private fun rowsToHtmlTable(rows: List<Map<String, Any?>>, title: String): String {
        val escTitle = documentConverter.escapeHtmlPublic(title)
        if (rows.isEmpty()) return "<h1>$escTitle</h1><p>(No data)</p>"
        val headers = linkedSetOf<String>().apply { rows.forEach { addAll(it.keys) } }.toList()
        return buildString {
            append("<h1>").append(escTitle).append("</h1>\n")
            append("<table><thead><tr>")
            headers.forEach { append("<th>").append(documentConverter.escapeHtmlPublic(it)).append("</th>") }
            append("</tr></thead><tbody>\n")
            for (row in rows) {
                append("<tr>")
                headers.forEach { h ->
                    val cell = when (val v = row[h]) {
                        null -> ""
                        is Map<*, *>, is Iterable<*> -> DataCodecSupport.writeJson(v, pretty = false)
                        else -> v.toString()
                    }
                    append("<td>").append(documentConverter.escapeHtmlPublic(cell)).append("</td>")
                }
                append("</tr>\n")
            }
            append("</tbody></table>")
        }
    }

    companion object {
        private const val MAX_DATA_FILE_BYTES = 32L * 1024L * 1024L
        private val TABULAR_OR_PIM_FORMATS = setOf(
            FileFormat.CSV,
            FileFormat.TSV,
            FileFormat.VCF,
            FileFormat.ICS
        )
    }
}
