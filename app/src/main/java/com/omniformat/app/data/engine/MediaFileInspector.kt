package com.omniformat.app.data.engine

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.Immutable
import androidx.exifinterface.media.ExifInterface
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.xml.sax.SAXParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Immutable
data class FileInspectionField(
    val labelKey: String,
    val value: String
)

@Immutable
data class FileInspectionReport(
    val fileName: String,
    val format: FileFormat,
    val fileSizeBytes: Long,
    val fields: List<FileInspectionField>
)

/**
 * Pure offline read-only file inspector supporting images (bounds + EXIF), PDFs (PdfBox),
 * audio/video (FFprobeKit), Office OOXML containers (bounded SafeParsingGuards XML/ZIP),
 * archives (bomb-safe 5,000-entry scan), and fonts.
 */
@Singleton
class MediaFileInspector @Inject constructor(
    @param:ApplicationContext private val context: Context
) {

    suspend fun inspect(
        file: File,
        displayName: String,
        format: FileFormat
    ): FileInspectionReport = withContext(Dispatchers.IO) {
        val safeName = displayName.ifBlank { file.name }
        if (!file.exists() || !file.isFile) {
            return@withContext FileInspectionReport(
                fileName = safeName,
                format = format,
                fileSizeBytes = 0L,
                fields = emptyList()
            )
        }
        val sizeBytes = file.length().coerceAtLeast(0L)
        val fields = ArrayList<FileInspectionField>()

        try {
            when {
                format.category == MediaCategory.IMAGE -> inspectImage(file, fields)
                format == FileFormat.PDF -> {
                    PdfBoxInitializer.ensureReady(context)
                    inspectPdf(file, fields)
                }
                format.category == MediaCategory.VIDEO || format.category == MediaCategory.AUDIO -> {
                    inspectMedia(file, fields)
                }
                format == FileFormat.DOCX || format == FileFormat.XLSX || format == FileFormat.PPTX -> {
                    inspectOffice(file, format, fields)
                }
                format.category == MediaCategory.ARCHIVE -> inspectArchive(file, format, fields)
                format.category == MediaCategory.FONT -> inspectFont(file, format, sizeBytes, fields)
                else -> {
                    fields += FileInspectionField("file_size", UriCacheRepository.formatBytes(sizeBytes))
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            // Preserve any successfully harvested fields if a container is malformed.
        }

        FileInspectionReport(
            fileName = safeName,
            format = format,
            fileSizeBytes = sizeBytes,
            fields = fields
        )
    }

    private fun inspectImage(file: File, out: MutableList<FileInspectionField>) {
        // 1. Real pixel bounds without decoding bitmap memory
        safeField {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) {
                out += FileInspectionField("resolution", "${opts.outWidth} × ${opts.outHeight} px")
            }
        }

        // 2. EXIF orientation, camera model, capture timestamp, and GPS presence
        safeField {
            val exif = ExifInterface(file.absolutePath)
            safeField {
                val orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_UNDEFINED
                )
                formatExifOrientation(orientation)?.let { label ->
                    out += FileInspectionField("orientation", label)
                }
            }
            safeField {
                val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
                val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
                val camera = when {
                    make.isBlank() -> model
                    model.isBlank() -> make
                    model.startsWith(make, ignoreCase = true) -> model
                    else -> "$make $model"
                }
                if (camera.isNotBlank()) {
                    out += FileInspectionField("camera", camera.take(64))
                }
            }
            safeField {
                val taken = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)?.trim()
                        ?.takeIf { it.isNotBlank() }
                if (!taken.isNullOrBlank()) {
                    out += FileInspectionField("capture_time", taken.take(32))
                }
            }
            safeField {
                val latLong = exif.latLong
                val hasRawGps = !exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE).isNullOrBlank()
                val gpsValue = when {
                    latLong != null -> String.format(Locale.ROOT, "%.5f, %.5f", latLong[0], latLong[1])
                    hasRawGps -> "Present"
                    else -> "None"
                }
                out += FileInspectionField("gps", gpsValue)
            }
        }
        if (out.isEmpty()) {
            out += FileInspectionField("file_size", UriCacheRepository.formatBytes(file.length().coerceAtLeast(0L)))
        }
    }

    private fun inspectPdf(file: File, out: MutableList<FileInspectionField>) {
        try {
            PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                val pageCount = doc.numberOfPages
                out += FileInspectionField("pages", pageCount.toString())
                out += FileInspectionField("encrypted", if (doc.isEncrypted) "Yes" else "No")

                if (pageCount > 0) {
                    safeField {
                        val page = doc.getPage(0)
                        val box = page.cropBox ?: page.mediaBox
                        if (box != null) {
                            val rot = ((page.rotation % 360) + 360) % 360
                            val wPt = if (rot == 90 || rot == 270) box.height else box.width
                            val hPt = if (rot == 90 || rot == 270) box.width else box.height
                            if (wPt > 0f && hPt > 0f) {
                                val wMm = wPt * PT_TO_MM
                                val hMm = hPt * PT_TO_MM
                                out += FileInspectionField(
                                    "page_size",
                                    String.format(Locale.ROOT, "%.1f × %.1f mm (%.0f × %.0f pt)", wMm, hMm, wPt, hPt)
                                )
                            }
                        }
                    }
                }

                safeField {
                    val info = doc.documentInformation
                    info?.author?.trim()?.takeIf { it.isNotBlank() }?.let {
                        out += FileInspectionField("author", it.take(64))
                    }
                    val creator = info?.creator?.trim()?.takeIf { it.isNotBlank() }
                    val producer = info?.producer?.trim()?.takeIf { it.isNotBlank() }
                    creator?.let { out += FileInspectionField("creator", it.take(64)) }
                    if (producer != null && !producer.equals(creator, ignoreCase = true)) {
                        out += FileInspectionField("producer", producer.take(64))
                    }
                }
            }
        } catch (_: InvalidPasswordException) {
            out += FileInspectionField("encrypted", "Yes")
        }
    }

    private suspend fun inspectMedia(file: File, out: MutableList<FileInspectionField>) {
        val info = safeFieldValue {
            FfmpegExecutionSupport.probeMediaInformationAsync(file.absolutePath)
        } ?: return

        safeField {
            formatDurationSeconds(info.duration)?.let {
                out += FileInspectionField("duration", it)
            }
        }
        safeField {
            info.bitrate?.trim()?.toLongOrNull()?.let { bps ->
                formatBitrateBps(bps)?.let {
                    out += FileInspectionField("bitrate", it)
                }
            }
        }

        val streams = safeFieldValue { info.streams }.orEmpty()
        val videoStream = streams.firstOrNull { st ->
            st.type.equals("video", ignoreCase = true) &&
                st.allProperties?.optJSONObject("disposition")?.optInt("attached_pic", 0) != 1
        }
        val audioStream = streams.firstOrNull { st ->
            st.type.equals("audio", ignoreCase = true)
        }

        if (videoStream != null) {
            safeField {
                videoStream.codec?.trim()?.takeIf { it.isNotBlank() }?.let {
                    out += FileInspectionField("video_codec", it.uppercase(Locale.ROOT))
                }
            }
            safeField {
                val w = videoStream.width ?: 0L
                val h = videoStream.height ?: 0L
                if (w > 0L && h > 0L) {
                    out += FileInspectionField("resolution", "$w × $h px")
                }
            }
            safeField {
                val rawFps = videoStream.realFrameRate?.takeIf { it.isNotBlank() }
                    ?: videoStream.averageFrameRate?.takeIf { it.isNotBlank() }
                formatFrameRate(rawFps)?.let {
                    out += FileInspectionField("frame_rate", it)
                }
            }
        }

        if (audioStream != null) {
            safeField {
                audioStream.codec?.trim()?.takeIf { it.isNotBlank() }?.let {
                    out += FileInspectionField("audio_codec", it.uppercase(Locale.ROOT))
                }
            }
            safeField {
                formatSampleRate(audioStream.sampleRate)?.let {
                    out += FileInspectionField("sample_rate", it)
                }
            }
            safeField {
                val count = audioStream.allProperties?.optInt("channels", 0) ?: 0
                val layout = audioStream.channelLayout?.trim()?.takeIf { it.isNotBlank() }
                formatChannels(count, layout)?.let {
                    out += FileInspectionField("channels", it)
                }
            }
        }
    }

    private suspend fun inspectOffice(
        file: File,
        format: FileFormat,
        out: MutableList<FileInspectionField>
    ) {
        val mediaPrefix = when (format) {
            FileFormat.DOCX -> "word/media/"
            FileFormat.XLSX -> "xl/media/"
            FileFormat.PPTX -> "ppt/media/"
            else -> return
        }
        val sheetEntryRegex = Regex("""^xl/worksheets/sheet\d+\.xml$""", RegexOption.IGNORE_CASE)
        val slideEntryRegex = Regex("""^ppt/slides/slide\d+\.xml$""", RegexOption.IGNORE_CASE)

        ZipFile(file).use { zip ->
            var scanned = 0
            var entryCount = 0
            var truncated = false
            var mediaCount = 0
            var fallbackSheetCount = 0
            var fallbackSlideCount = 0
            var workbookEntry: ZipEntry? = null
            var presentationEntry: ZipEntry? = null
            var appEntry: ZipEntry? = null
            var coreEntry: ZipEntry? = null

            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                currentCoroutineContext().ensureActive()
                if (scanned >= MAX_ARCHIVE_SCAN_ENTRIES) {
                    truncated = true
                    break
                }
                val entry = entries.nextElement()
                scanned++
                if (entry.isDirectory) continue
                entryCount++
                val norm = entry.name.replace('\\', '/').trimStart('/')
                val lower = norm.lowercase(Locale.ROOT)
                if (lower.startsWith(mediaPrefix)) {
                    mediaCount++
                }
                when {
                    format == FileFormat.XLSX && workbookEntry == null && lower == "xl/workbook.xml" -> {
                        workbookEntry = entry
                    }
                    format == FileFormat.XLSX && sheetEntryRegex.matches(norm) -> {
                        fallbackSheetCount++
                    }
                    format == FileFormat.PPTX && presentationEntry == null && lower == "ppt/presentation.xml" -> {
                        presentationEntry = entry
                    }
                    format == FileFormat.PPTX && slideEntryRegex.matches(norm) -> {
                        fallbackSlideCount++
                    }
                    format == FileFormat.DOCX && appEntry == null && lower == "docprops/app.xml" -> {
                        appEntry = entry
                    }
                    coreEntry == null && lower == "docprops/core.xml" -> {
                        coreEntry = entry
                    }
                }
            }

            when (format) {
                FileFormat.XLSX -> {
                    var xmlBlocked = false
                    val parsedSheets = workbookEntry?.let { entry ->
                        try {
                            readSafeOoxmlXmlCount(zip, entry, "sheet")
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (e: ConversionException) {
                            xmlBlocked = true
                            out += FileInspectionField("security_warning", securityWarningFor(e.error, "workbook.xml"))
                            null
                        } catch (sax: SAXParseException) {
                            if (sax.message?.contains("DOCTYPE", ignoreCase = true) == true) {
                                xmlBlocked = true
                                out += FileInspectionField("security_warning", "Blocked unsafe workbook.xml")
                            }
                            null
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    val count = parsedSheets ?: if (xmlBlocked) null else fallbackSheetCount
                    if (count != null) {
                        out += FileInspectionField("sheet_count", count.toString())
                    }
                }
                FileFormat.PPTX -> {
                    var xmlBlocked = false
                    val parsedSlides = presentationEntry?.let { entry ->
                        try {
                            readSafeOoxmlXmlCount(zip, entry, "sldId")
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (e: ConversionException) {
                            xmlBlocked = true
                            out += FileInspectionField("security_warning", securityWarningFor(e.error, "presentation.xml"))
                            null
                        } catch (sax: SAXParseException) {
                            if (sax.message?.contains("DOCTYPE", ignoreCase = true) == true) {
                                xmlBlocked = true
                                out += FileInspectionField("security_warning", "Blocked unsafe presentation.xml")
                            }
                            null
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    val count = parsedSlides ?: if (xmlBlocked) null else fallbackSlideCount
                    if (count != null) {
                        out += FileInspectionField("slide_count", count.toString())
                    }
                }
                FileFormat.DOCX -> {
                    appEntry?.let { entry ->
                        try {
                            val bytes = zip.getInputStream(entry).use { stream ->
                                BoundedStreamReader.readBoundedBytes(stream, MAX_OOXML_XML_BYTES, "docProps/app.xml")
                            }
                            SafeXmlGuards.rejectEntityDeclarations(bytes)
                            val builder = SafeXmlGuards.newSafeDocumentBuilder(namespaceAware = true, disallowDoctype = true)
                            val doc = builder.parse(InputSource(ByteArrayInputStream(bytes)))
                            val root = doc.documentElement
                            if (root != null) {
                                val children = root.childNodes
                                var pages: Int? = null
                                var words: Int? = null
                                for (i in 0 until children.length) {
                                    val node = children.item(i)
                                    if (node.nodeType != Node.ELEMENT_NODE) continue
                                    val el = node as Element
                                    val local = el.localName ?: el.nodeName.substringAfter(':')
                                    val num = el.textContent?.trim()?.toIntOrNull()
                                    if (num != null && num > 0) {
                                        when (local) {
                                            "Pages" -> if (pages == null) pages = num
                                            "Words" -> if (words == null) words = num
                                        }
                                    }
                                }
                                pages?.let { out += FileInspectionField("pages", it.toString()) }
                                words?.let { out += FileInspectionField("words", it.toString()) }
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (e: ConversionException) {
                            out += FileInspectionField("security_warning", securityWarningFor(e.error, "app.xml"))
                        } catch (sax: SAXParseException) {
                            if (sax.message?.contains("DOCTYPE", ignoreCase = true) == true) {
                                out += FileInspectionField("security_warning", "Blocked unsafe app.xml")
                            }
                        } catch (_: Throwable) {
                            // Non-fatal optional app.xml properties.
                        }
                    }
                }
                else -> Unit
            }

            coreEntry?.let { entry ->
                try {
                    val bytes = zip.getInputStream(entry).use { stream ->
                        BoundedStreamReader.readBoundedBytes(stream, MAX_OOXML_XML_BYTES, "docProps/core.xml")
                    }
                    SafeXmlGuards.rejectEntityDeclarations(bytes)
                    val builder = SafeXmlGuards.newSafeDocumentBuilder(namespaceAware = true, disallowDoctype = true)
                    val doc = builder.parse(InputSource(ByteArrayInputStream(bytes)))
                    val root = doc.documentElement
                    if (root != null) {
                        val children = root.childNodes
                        var title: String? = null
                        var author: String? = null
                        for (i in 0 until children.length) {
                            val node = children.item(i)
                            if (node.nodeType != Node.ELEMENT_NODE) continue
                            val el = node as Element
                            val local = el.localName ?: el.nodeName.substringAfter(':')
                            val ns = el.namespaceURI
                            val qName = el.nodeName
                            val text = el.textContent?.trim()?.replace(Regex("[\\r\\n\\t]+"), " ").orEmpty()
                            if (text.isBlank()) continue
                            when {
                                title == null && local == "title" && (ns == NS_DC || qName.startsWith("dc:")) -> {
                                    title = text.take(64)
                                }
                                author == null && local == "creator" && (ns == NS_DC || qName.startsWith("dc:")) -> {
                                    author = text.take(64)
                                }
                            }
                        }
                        title?.let { out += FileInspectionField("title", it) }
                        author?.let { out += FileInspectionField("author", it) }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: ConversionException) {
                    out += FileInspectionField("security_warning", securityWarningFor(e.error, "core.xml"))
                } catch (sax: SAXParseException) {
                    if (sax.message?.contains("DOCTYPE", ignoreCase = true) == true) {
                        out += FileInspectionField("security_warning", "Blocked unsafe core.xml")
                    }
                } catch (_: Throwable) {
                    // Non-fatal optional core.xml properties.
                }
            }

            out += FileInspectionField("embedded_media", mediaCount.toString())
            out += FileInspectionField(
                "entry_count",
                if (truncated) "${MAX_ARCHIVE_SCAN_ENTRIES}+" else entryCount.toString()
            )
        }
    }

    private fun securityWarningFor(error: ConversionError, partName: String): String = when (error) {
        is ConversionError.FileSizeLimitExceeded -> "Blocked oversized $partName"
        ConversionError.UnsafeContentBlocked -> "Blocked unsafe $partName"
        else -> "Blocked unsafe $partName"
    }

    private fun readSafeOoxmlXmlCount(zip: ZipFile, entry: ZipEntry, targetLocalName: String): Int {
        val bytes = zip.getInputStream(entry).use { stream ->
            BoundedStreamReader.readBoundedBytes(stream, MAX_OOXML_XML_BYTES, entry.name)
        }
        SafeXmlGuards.rejectEntityDeclarations(bytes)
        val builder = SafeXmlGuards.newSafeDocumentBuilder(namespaceAware = true, disallowDoctype = true)
        val doc = builder.parse(InputSource(ByteArrayInputStream(bytes)))
        val nodes = doc.getElementsByTagNameNS("*", targetLocalName)
        return nodes.length
    }

    private suspend fun inspectArchive(
        file: File,
        format: FileFormat,
        out: MutableList<FileInspectionField>
    ) {
        when (format) {
            FileFormat.ZIP -> {
                var scannedHeaders = 0
                var entryCount = 0
                var encryptedCount = 0
                var totalUncompressed = 0L
                var truncated = false
                net.lingala.zip4j.ZipFile(file).use { zip ->
                    for (fh in zip.fileHeaders) {
                        currentCoroutineContext().ensureActive()
                        if (scannedHeaders >= MAX_ARCHIVE_SCAN_HEADERS) {
                            truncated = true
                            break
                        }
                        scannedHeaders++
                        if (fh.isDirectory || fh.fileName.isNullOrBlank()) continue
                        if (entryCount >= MAX_ARCHIVE_SCAN_ENTRIES) {
                            truncated = true
                            break
                        }
                        entryCount++
                        if (fh.isEncrypted) {
                            encryptedCount++
                        } else {
                            totalUncompressed = saturatingAdd(totalUncompressed, fh.uncompressedSize.coerceAtLeast(0L))
                        }
                    }
                }
                out += FileInspectionField(
                    "entry_count",
                    if (truncated) "${entryCount}+" else entryCount.toString()
                )
                out += FileInspectionField("uncompressed_size", UriCacheRepository.formatBytes(totalUncompressed))
                if (encryptedCount > 0) {
                    out += FileInspectionField("encrypted_entries", encryptedCount.toString())
                }
            }

            FileFormat.SEVEN_Z -> {
                var scannedHeaders = 0
                var entryCount = 0
                var totalUncompressed = 0L
                var truncated = false
                try {
                    SevenZFile.Builder().setFile(file).get().use { sz ->
                        for (entry in sz.entries) {
                            currentCoroutineContext().ensureActive()
                            if (scannedHeaders >= MAX_ARCHIVE_SCAN_HEADERS) {
                                truncated = true
                                break
                            }
                            scannedHeaders++
                            if (entry.isDirectory || entry.name.isNullOrBlank()) continue
                            if (entryCount >= MAX_ARCHIVE_SCAN_ENTRIES) {
                                truncated = true
                                break
                            }
                            entryCount++
                            totalUncompressed = saturatingAdd(totalUncompressed, entry.size.coerceAtLeast(0L))
                        }
                    }
                    out += FileInspectionField(
                        "entry_count",
                        if (truncated) "${entryCount}+" else entryCount.toString()
                    )
                    out += FileInspectionField("uncompressed_size", UriCacheRepository.formatBytes(totalUncompressed))
                } catch (_: org.apache.commons.compress.PasswordRequiredException) {
                    out += FileInspectionField("encrypted", "Yes")
                }
            }

            FileFormat.RAR -> {
                RarArchiveBridge.inspectRar(
                    file = file,
                    maxScanHeaders = MAX_ARCHIVE_SCAN_HEADERS,
                    maxScanEntries = MAX_ARCHIVE_SCAN_ENTRIES,
                    out = out
                )
            }

            FileFormat.TAR, FileFormat.TGZ, FileFormat.TBZ2, FileFormat.TXZ -> {
                var scannedHeaders = 0
                var entryCount = 0
                var totalUncompressed = 0L
                var truncated = false
                val ctx = currentCoroutineContext()
                BufferedInputStream(file.inputStream(), 32 * 1024).use { raw ->
                    val decompressed = when (format) {
                        FileFormat.TGZ -> GZIPInputStream(raw)
                        FileFormat.TBZ2 -> BZip2CompressorInputStream(raw)
                        FileFormat.TXZ -> XZCompressorInputStream(raw, false, FormatSniffer.MAX_XZ_MEMORY_LIMIT_KB)
                        else -> raw
                    }
                    val bounded = wrapBoundedInspectStream(
                        delegate = decompressed,
                        maxBytes = MAX_ARCHIVE_INSPECT_DECOMPRESSED_BYTES,
                        coroutineContext = ctx
                    )
                    try {
                        TarArchiveInputStream(bounded).use { tis ->
                            while (true) {
                                ctx.ensureActive()
                                val entry = tis.nextEntry ?: break
                                if (scannedHeaders >= MAX_ARCHIVE_SCAN_HEADERS) {
                                    truncated = true
                                    break
                                }
                                scannedHeaders++
                                if (entry.isDirectory || entry.name.isNullOrBlank()) continue
                                if (entryCount >= MAX_ARCHIVE_SCAN_ENTRIES) {
                                    truncated = true
                                    break
                                }
                                entryCount++
                                if (entry.size > 0L) {
                                    totalUncompressed = saturatingAdd(totalUncompressed, entry.size)
                                }
                            }
                        }
                    } catch (_: InspectDecompressionLimitException) {
                        truncated = true
                    }
                }
                out += FileInspectionField(
                    "entry_count",
                    if (truncated) "${entryCount}+" else entryCount.toString()
                )
                out += FileInspectionField("uncompressed_size", UriCacheRepository.formatBytes(totalUncompressed))
            }

            else -> {
                // Single-stream compressed containers (GZ/BZ2/XZ): avoid unbounded decompression.
                out += FileInspectionField("file_size", UriCacheRepository.formatBytes(file.length()))
            }
        }
    }

    private fun inspectFont(
        file: File,
        format: FileFormat,
        sizeBytes: Long,
        out: MutableList<FileInspectionField>
    ) {
        val detected = safeFieldValue {
            val header = ByteArray(12)
            val read = file.inputStream().use { it.read(header) }
            detectFontHeader(header, read, format)
        } ?: (format.label to null)

        out += FileInspectionField("font_format", detected.first)
        detected.second?.let { tableCount ->
            out += FileInspectionField("sfnt_tables", tableCount.toString())
        }
        out += FileInspectionField("file_size", UriCacheRepository.formatBytes(sizeBytes))
    }

    private inline fun safeField(block: () -> Unit) {
        try {
            block()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            // Single-field failure must never fail the whole report.
        }
    }

    private inline fun <T> safeFieldValue(block: () -> T): T? = try {
        block()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Throwable) {
        null
    }

    companion object {
        internal const val MAX_ARCHIVE_SCAN_ENTRIES = 5_000
        private const val MAX_ARCHIVE_SCAN_HEADERS = MAX_ARCHIVE_SCAN_ENTRIES * 2
        internal const val MAX_OOXML_XML_BYTES = 2L * 1024L * 1024L
        private const val NS_DC = "http://purl.org/dc/elements/1.1/"
        private const val MAX_DURATION_SECONDS = 100_000_000.0
        private const val PT_TO_MM = 25.4f / 72f

        internal fun formatDurationSeconds(rawSeconds: String?): String? {
            val sec = rawSeconds?.trim()?.toDoubleOrNull() ?: return null
            if (!sec.isFinite() || sec < 0.0 || sec > MAX_DURATION_SECONDS) return null
            return formatDurationMs((sec * 1000.0).toLong())
        }

        internal fun formatDurationMs(durationMs: Long): String? {
            if (durationMs < 0L) return null
            val totalSeconds = durationMs / 1000L
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0L) {
                String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
            }
        }

        internal fun formatBitrateBps(bitrateBps: Long): String? {
            if (bitrateBps <= 0L) return null
            return when {
                bitrateBps >= 1_000_000L -> String.format(Locale.ROOT, "%.2f Mbps", bitrateBps / 1_000_000.0)
                bitrateBps >= 1_000L -> String.format(Locale.ROOT, "%d kbps", bitrateBps / 1_000L)
                else -> "$bitrateBps bps"
            }
        }

        internal fun formatFrameRate(rawRate: String?): String? {
            val trimmed = rawRate?.trim().orEmpty()
            if (trimmed.isBlank()) return null
            val fps = if (trimmed.contains('/')) {
                val parts = trimmed.split('/')
                if (parts.size != 2) return null
                val num = parts[0].toDoubleOrNull() ?: return null
                val den = parts[1].toDoubleOrNull() ?: return null
                if (den <= 0.0 || num <= 0.0) return null
                num / den
            } else {
                trimmed.toDoubleOrNull()?.takeIf { it > 0.0 } ?: return null
            }
            if (!fps.isFinite() || fps <= 0.0) return null
            val rounded = kotlin.math.round(fps)
            return if (abs(fps - rounded) < 0.02) {
                "${rounded.toInt()} fps"
            } else {
                String.format(Locale.ROOT, "%.2f fps", fps)
            }
        }

        internal fun formatSampleRate(rawHz: String?): String? {
            val hz = rawHz?.trim()?.toLongOrNull()?.takeIf { it > 0L } ?: return null
            return when {
                hz % 1000L == 0L -> "${hz / 1000L} kHz"
                hz >= 1000L -> String.format(Locale.ROOT, "%.1f kHz", hz / 1000.0)
                else -> "$hz Hz"
            }
        }

        internal fun formatChannels(count: Int, layout: String?): String? {
            val cleanLayout = layout?.trim()?.takeIf { it.isNotBlank() }
            return when {
                count > 0 && cleanLayout != null -> "$count ch ($cleanLayout)"
                count == 1 -> "1 ch (Mono)"
                count == 2 -> "2 ch (Stereo)"
                count > 0 -> "$count ch"
                cleanLayout != null -> cleanLayout
                else -> null
            }
        }

        internal fun formatExifOrientation(orientation: Int): String? = when (orientation) {
            ExifInterface.ORIENTATION_NORMAL -> "Normal (0°)"
            ExifInterface.ORIENTATION_ROTATE_90 -> "90° CW"
            ExifInterface.ORIENTATION_ROTATE_180 -> "180°"
            ExifInterface.ORIENTATION_ROTATE_270 -> "270° CW"
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> "Flip H"
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> "Flip V"
            ExifInterface.ORIENTATION_TRANSPOSE -> "Transpose"
            ExifInterface.ORIENTATION_TRANSVERSE -> "Transverse"
            else -> null
        }

        internal fun detectFontHeader(header: ByteArray, readLen: Int, fallback: FileFormat): Pair<String, Int?> {
            if (readLen < 4) return fallback.label to null
            val magicInt = ((header[0].toInt() and 0xFF) shl 24) or
                ((header[1].toInt() and 0xFF) shl 16) or
                ((header[2].toInt() and 0xFF) shl 8) or
                (header[3].toInt() and 0xFF)
            val tag = String(header, 0, 4, Charsets.ISO_8859_1)
            val numTables = if (readLen >= 6 && (magicInt == 0x00010000 || tag == "true" || tag == "OTTO")) {
                ((header[4].toInt() and 0xFF) shl 8) or (header[5].toInt() and 0xFF)
            } else {
                null
            }
            val label = when {
                magicInt == 0x00010000 || tag == "true" -> "TrueType (TTF)"
                tag == "OTTO" -> "OpenType CFF (OTF)"
                tag == "wOFF" -> "WOFF"
                tag == "wOF2" -> "WOFF2"
                tag == "ttcf" -> "TrueType Collection (TTC)"
                else -> fallback.label
            }
            return label to numTables?.takeIf { it > 0 }
        }

        private fun saturatingAdd(a: Long, b: Long): Long =
            if (Long.MAX_VALUE - a < b) Long.MAX_VALUE else a + b

        internal const val MAX_ARCHIVE_INSPECT_DECOMPRESSED_BYTES: Long = 128L * 1024L * 1024L

        internal class InspectDecompressionLimitException(limitBytes: Long) :
            IOException("Decompression inspection exceeded ${limitBytes} bytes")

        internal fun wrapBoundedInspectStream(
            delegate: InputStream,
            maxBytes: Long = MAX_ARCHIVE_INSPECT_DECOMPRESSED_BYTES,
            coroutineContext: CoroutineContext? = null
        ): InputStream = BoundedInspectInputStream(delegate, maxBytes.coerceAtLeast(0L), coroutineContext)

        private class BoundedInspectInputStream(
            private val delegate: InputStream,
            private val maxBytes: Long,
            private val coroutineContext: CoroutineContext?
        ) : InputStream() {
            private var bytesRead = 0L

            override fun read(): Int {
                coroutineContext?.ensureActive()
                val b = delegate.read()
                if (b >= 0) advance(1L)
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                coroutineContext?.ensureActive()
                val remaining = maxBytes - bytesRead
                if (remaining < 0L) throw InspectDecompressionLimitException(maxBytes)
                val toRead = minOf(len.toLong(), remaining + 1L).toInt().coerceAtLeast(0)
                if (len > 0 && toRead == 0) throw InspectDecompressionLimitException(maxBytes)
                val r = delegate.read(b, off, toRead)
                if (r > 0) advance(r.toLong())
                return r
            }

            override fun skip(n: Long): Long {
                if (n <= 0L) return 0L
                coroutineContext?.ensureActive()
                val remaining = maxBytes - bytesRead
                if (remaining < 0L) throw InspectDecompressionLimitException(maxBytes)
                val toSkip = minOf(n, remaining + 1L)
                val skipped = delegate.skip(toSkip)
                if (skipped > 0L) advance(skipped)
                return skipped
            }

            private fun advance(delta: Long) {
                if (Long.MAX_VALUE - bytesRead < delta) {
                    bytesRead = Long.MAX_VALUE
                    throw InspectDecompressionLimitException(maxBytes)
                }
                bytesRead += delta
                if (bytesRead > maxBytes) {
                    throw InspectDecompressionLimitException(maxBytes)
                }
            }

            override fun close() {
                delegate.close()
            }
        }
    }
}
