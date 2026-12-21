package com.omniformat.app.domain.routing

import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory

/**
 * Lightweight format routing engine inspired by Filee's RoutePlanner.
 *
 * Maps each input format to valid target formats per PRD Section 4.2, and computes
 * common targets when multiple files are imported together.
 */
object FormatRouter {

    private val audioTargets = listOf(
        FileFormat.MP3,
        FileFormat.M4A,
        FileFormat.WAV,
        FileFormat.FLAC,
        FileFormat.AAC,
        FileFormat.OGG,
        FileFormat.OPUS,
        FileFormat.AIFF,
        FileFormat.AMR,
        FileFormat.AC3,
        FileFormat.WMA
    )

    private val videoTargets = listOf(
        FileFormat.MP4,
        FileFormat.MKV,
        FileFormat.MOV,
        FileFormat.AVI,
        FileFormat.TS,
        FileFormat.FLV,
        FileFormat.WMV,
        FileFormat.THREE_GP,
        FileFormat.WEBM,
        FileFormat.GIF,
        FileFormat.APNG,
        FileFormat.WEBP,
        FileFormat.MP3,
        FileFormat.M4A,
        FileFormat.WAV,
        FileFormat.FLAC,
        FileFormat.AAC,
        FileFormat.OPUS,
        FileFormat.SRT,
        FileFormat.VTT,
        FileFormat.ASS
    )

    private val imageTargets = listOf(
        FileFormat.JPG,
        FileFormat.PNG,
        FileFormat.WEBP,
        FileFormat.HEIC,
        FileFormat.BMP,
        FileFormat.ICO,
        FileFormat.TIFF,
        FileFormat.PDF
    )

    private val animatedImageTargets = listOf(
        FileFormat.MP4,
        FileFormat.GIF,
        FileFormat.APNG,
        FileFormat.WEBP,
        FileFormat.PNG,
        FileFormat.JPG,
        FileFormat.HEIC,
        FileFormat.BMP,
        FileFormat.ICO
    )

    private val documentTargets = listOf(
        FileFormat.HTML,
        FileFormat.PDF,
        FileFormat.TXT,
        FileFormat.DOCX,
        FileFormat.EPUB
    )

    private val subtitleTargets = listOf(
        FileFormat.SRT,
        FileFormat.VTT,
        FileFormat.ASS,
        FileFormat.SSA,
        FileFormat.LRC,
        FileFormat.SBV,
        FileFormat.TTML,
        FileFormat.TXT
    )

    private val dataConfigTargets = listOf(
        FileFormat.JSON,
        FileFormat.JSONL,
        FileFormat.YAML,
        FileFormat.TOML,
        FileFormat.XML,
        FileFormat.INI,
        FileFormat.PROPERTIES,
        FileFormat.TXT
    )

    private val dataTableTargets = listOf(
        FileFormat.CSV,
        FileFormat.TSV,
        FileFormat.JSON,
        FileFormat.JSONL,
        FileFormat.YAML,
        FileFormat.TOML,
        FileFormat.XML,
        FileFormat.MARKDOWN,
        FileFormat.HTML,
        FileFormat.PDF,
        FileFormat.XLSX,
        FileFormat.VCF,
        FileFormat.TXT
    )

    private val dataPimTargets = listOf(
        FileFormat.CSV,
        FileFormat.TSV,
        FileFormat.JSON,
        FileFormat.YAML,
        FileFormat.MARKDOWN,
        FileFormat.HTML,
        FileFormat.PDF,
        FileFormat.TXT
    )

    private val archiveTargets = listOf(
        FileFormat.ZIP,
        FileFormat.SEVEN_Z,
        FileFormat.TAR,
        FileFormat.TGZ,
        FileFormat.TBZ2,
        FileFormat.TXZ
    )

    /**
     * Returns valid output formats for a single [source] format, combining direct 1-hop targets
     * first followed by curated multi-hop routes discovered by [RoutePlanner].
     */
    fun targetsFor(source: FileFormat, allowSameImageFormat: Boolean = false): List<FileFormat> {
        val direct = directTargetsFor(source, allowSameImageFormat)
        val multiHop = RoutePlanner.multiHopTargetsFor(source)
        return (direct + multiHop).distinct()
    }

    /**
     * Returns direct 1-hop output formats supported natively for [source].
     */
    fun directTargetsFor(source: FileFormat, allowSameImageFormat: Boolean = false): List<FileFormat> {
        val raw = when (source.category) {
            MediaCategory.AUDIO -> audioTargets
            MediaCategory.VIDEO -> videoTargets
            MediaCategory.IMAGE -> when (source) {
                FileFormat.GIF, FileFormat.APNG -> animatedImageTargets
                FileFormat.LIVP -> listOf(FileFormat.MP4, FileFormat.JPG, FileFormat.PNG, FileFormat.ZIP)
                else -> imageTargets
            }
            MediaCategory.DOCUMENT -> when (source) {
                FileFormat.MARKDOWN, FileFormat.TXT -> documentTargets
                FileFormat.HTML -> listOf(FileFormat.PDF, FileFormat.TXT, FileFormat.DOCX, FileFormat.EPUB)
                FileFormat.DOC -> listOf(FileFormat.DOCX, FileFormat.PDF, FileFormat.HTML, FileFormat.MARKDOWN, FileFormat.TXT, FileFormat.EPUB)
                FileFormat.DOCX -> listOf(FileFormat.PDF, FileFormat.HTML, FileFormat.MARKDOWN, FileFormat.TXT, FileFormat.EPUB, FileFormat.ZIP)
                FileFormat.XLS -> listOf(FileFormat.XLSX, FileFormat.CSV, FileFormat.TSV, FileFormat.JSON, FileFormat.HTML, FileFormat.MARKDOWN, FileFormat.PDF, FileFormat.ZIP)
                FileFormat.XLSX -> listOf(FileFormat.CSV, FileFormat.TSV, FileFormat.JSON, FileFormat.HTML, FileFormat.MARKDOWN, FileFormat.PDF, FileFormat.ZIP)
                FileFormat.PPT -> listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML, FileFormat.PDF)
                FileFormat.PPTX -> listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML, FileFormat.PDF, FileFormat.ZIP)
                FileFormat.OFD -> listOf(FileFormat.PDF, FileFormat.PNG, FileFormat.JPG, FileFormat.TXT, FileFormat.ZIP)
                FileFormat.EPUB -> listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML, FileFormat.PDF, FileFormat.DOCX, FileFormat.ZIP)
                FileFormat.FB2 -> listOf(FileFormat.EPUB, FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML, FileFormat.PDF)
                FileFormat.CBZ -> listOf(FileFormat.PDF, FileFormat.ZIP)
                FileFormat.RTF -> listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML, FileFormat.PDF, FileFormat.DOCX)
                FileFormat.ODT -> listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML, FileFormat.PDF, FileFormat.DOCX, FileFormat.ZIP)
                FileFormat.ODS -> listOf(FileFormat.CSV, FileFormat.TSV, FileFormat.JSON, FileFormat.HTML, FileFormat.MARKDOWN, FileFormat.PDF, FileFormat.XLSX, FileFormat.ZIP)
                FileFormat.ODP -> listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML, FileFormat.PDF, FileFormat.ZIP)
                FileFormat.EML, FileFormat.MHTML -> listOf(FileFormat.HTML, FileFormat.TXT, FileFormat.PDF, FileFormat.DOCX, FileFormat.ZIP)
                FileFormat.PDF -> listOf(
                    FileFormat.PDF, FileFormat.DOCX, FileFormat.XLSX, FileFormat.MARKDOWN, FileFormat.HTML, FileFormat.TXT, FileFormat.CBZ,
                    FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF
                )
                else -> emptyList()
            }
            MediaCategory.SUBTITLE -> subtitleTargets
            MediaCategory.DATA -> when (source) {
                FileFormat.CSV, FileFormat.TSV -> dataTableTargets
                FileFormat.VCF, FileFormat.ICS -> dataPimTargets
                FileFormat.JSON -> dataConfigTargets + FileFormat.XLSX
                else -> dataConfigTargets
            }
            MediaCategory.ARCHIVE -> archiveTargets
            MediaCategory.FONT -> when (source) {
                FileFormat.TTF, FileFormat.OTF -> listOf(FileFormat.WOFF2, FileFormat.WOFF)
                FileFormat.WOFF -> listOf(FileFormat.WOFF2, FileFormat.TTF, FileFormat.OTF)
                FileFormat.WOFF2 -> listOf(FileFormat.TTF, FileFormat.OTF, FileFormat.WOFF)
                FileFormat.TTC -> listOf(FileFormat.TTF, FileFormat.OTF, FileFormat.WOFF2, FileFormat.WOFF)
                else -> emptyList()
            }
        }
        return raw.filter {
            it != source ||
                (source == FileFormat.PDF && it == FileFormat.PDF) ||
                (source.category == MediaCategory.IMAGE && (it == FileFormat.PDF || allowSameImageFormat))
        }
    }

    /**
     * Fallback packaging targets shown on Home when a multi-file batch mixes incompatible
     * categories (e.g. MP4 + SRT + PDF) so the user can always bundle them offline.
     */
    fun fallbackArchiveTargetsFor(sources: List<FileFormat>): List<FileFormat> =
        if (sources.size > 1) archiveTargets else emptyList()

    /**
     * Computes common target formats for a batch of files.
     * Returns an empty list if a mixed batch has no common target format so incompatible files
     * are never queued with an invalid conversion target.
     */
    fun commonTargetsFor(sources: List<FileFormat>, allowSameImageFormat: Boolean = false): List<FileFormat> {
        if (sources.isEmpty()) return emptyList()
        if (sources.size == 1) return targetsFor(sources.first(), allowSameImageFormat)

        val intersection = sources
            .map { targetsFor(it, allowSameImageFormat).toSet() }
            .reduce { acc, set -> acc intersect set }

        return if (intersection.isNotEmpty()) {
            // Preserve canonical order from the first file
            targetsFor(sources.first(), allowSameImageFormat).filter { it in intersection }
        } else {
            emptyList()
        }
    }
}
