package com.omniformat.app.data.engine

import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.OutputFileResult
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.charset.Charset
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Streaming local archive engine supporting `ZIP`, `TAR`, `GZ`, and `TAR.GZ (.tgz)`:
 * - Cross-archive repacking (`ZIP ↔ TAR ↔ TGZ`, `GZ → ZIP / TAR / TGZ`)
 * - Multi-file universal packing into `ZIP / TAR / TGZ` (or single-file `.gz`)
 * - Full extraction to `Download/<subfolder>/<archive_name>/` via Scoped Storage
 *   with Zip-Slip path sanitization and entry/size bomb caps.
 */
@androidx.compose.runtime.Immutable
data class ArchiveEntryInfo(
    val path: String,
    val sizeBytes: Long,
    val isEncrypted: Boolean = false,
    val canPreview: Boolean = false
)

@androidx.compose.runtime.Immutable
sealed interface ArchiveEntryPreview {
    val path: String

    @androidx.compose.runtime.Immutable
    data class TextPreview(
        override val path: String,
        val content: String,
        val truncated: Boolean
    ) : ArchiveEntryPreview

    @androidx.compose.runtime.Immutable
    data class ImagePreview(
        override val path: String,
        val bytes: ByteArray
    ) : ArchiveEntryPreview

    @androidx.compose.runtime.Immutable
    data class Unsupported(
        override val path: String,
        val sizeBytes: Long
    ) : ArchiveEntryPreview

    @androidx.compose.runtime.Immutable
    data class Error(
        override val path: String,
        val message: String
    ) : ArchiveEntryPreview
}

@Singleton
class ArchiveConverter @Inject constructor() {

    private interface ArchiveWriter : AutoCloseable {
        fun putFile(entryPath: String, size: Long, source: InputStream)
    }

    suspend fun packFiles(
        sources: List<Pair<File, String>>,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        password: String = "",
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        require(sources.isNotEmpty()) { "至少需要一个文件进行归档打包" }
        onProgress(0.08f)

        if (targetFormat == FileFormat.GZ || targetFormat == FileFormat.BZ2 || targetFormat == FileFormat.XZ) {
            require(sources.size == 1) { "${targetFormat.label} 仅支持压缩单个文件，多个文件请选择 ZIP、7Z 或 TAR.GZ" }
            val src = sources.first().first
            BufferedOutputStream(outputFile.outputStream(), BUFFER_SIZE).use { rawOut ->
                val compressorOut: OutputStream = when (targetFormat) {
                    FileFormat.GZ -> GZIPOutputStream(rawOut)
                    FileFormat.BZ2 -> BZip2CompressorOutputStream(rawOut)
                    FileFormat.XZ -> XZCompressorOutputStream(rawOut)
                    else -> error("unreachable")
                }
                compressorOut.use { out ->
                    val totalSize = src.length().coerceAtLeast(1L)
                    var copied = 0L
                    val buf = ByteArray(BUFFER_SIZE)
                    src.inputStream().buffered(BUFFER_SIZE).use { input ->
                        while (true) {
                            ensureActive()
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            copied += n
                            onProgress(0.10f + 0.82f * (copied.toFloat() / totalSize).coerceIn(0f, 1f))
                        }
                    }
                    if (out is GZIPOutputStream) out.finish()
                }
            }
            onProgress(0.95f)
            return@withContext
        }

        val usedNames = mutableSetOf<String>()
        val totalBytes = sources.sumOf { it.first.length().coerceAtLeast(1L) }.toDouble()
        var processedBytes = 0L

        createArchiveWriter(targetFormat, quality, outputFile, password).use { writer ->
            sources.forEachIndexed { idx, (file, displayName) ->
                ensureActive()
                val uniqueName = deduplicateEntryPath(sanitizeEntryPath(displayName), usedNames)
                file.inputStream().buffered(BUFFER_SIZE).use { input ->
                    writer.putFile(uniqueName, file.length(), input)
                }
                processedBytes += file.length()
                val frac = ((idx + 1).toDouble() / sources.size * 0.4 + processedBytes / totalBytes * 0.6)
                onProgress(0.10f + 0.84f * frac.toFloat().coerceIn(0f, 1f))
            }
        }
        onProgress(0.96f)
    }

    suspend fun repackArchive(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        sourceDisplayName: String,
        password: String = "",
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        onProgress(0.10f)
        val usedNames = mutableSetOf<String>()
        var entryCount = 0
        var totalExtracted = 0L

        createArchiveWriter(targetFormat, quality, outputFile, password).use { writer ->
            forEachArchiveEntry(sourceFile, sourceFormat, sourceDisplayName, password) { entryPath, entrySize, stream ->
                ensureActive()
                entryCount++
                require(entryCount <= MAX_ARCHIVE_ENTRIES) { "归档条目数量超出安全上限（$MAX_ARCHIVE_ENTRIES）" }
                val cleanPath = deduplicateEntryPath(sanitizeEntryPath(entryPath), usedNames)
                val bounded = BoundedCountingInputStream(stream, MAX_UNCOMPRESSED_BYTES - totalExtracted)
                if (entrySize >= 0L) {
                    writer.putFile(cleanPath, entrySize, bounded)
                } else {
                    // When uncompressed size is unknown (e.g. GZ or some ZIP streams), stage tiny buffer/file if TAR.
                    if (targetFormat == FileFormat.TAR || targetFormat == FileFormat.TGZ ||
                        targetFormat == FileFormat.TBZ2 || targetFormat == FileFormat.TXZ
                    ) {
                        val tempEntry = File.createTempFile("omni_tar_entry_", ".bin", outputFile.parentFile)
                        try {
                            tempEntry.outputStream().buffered(BUFFER_SIZE).use { tmpOut ->
                                bounded.copyTo(tmpOut, BUFFER_SIZE)
                            }
                            tempEntry.inputStream().buffered(BUFFER_SIZE).use { tmpIn ->
                                writer.putFile(cleanPath, tempEntry.length(), tmpIn)
                            }
                        } finally {
                            tempEntry.delete()
                        }
                    } else {
                        writer.putFile(cleanPath, -1L, bounded)
                    }
                }
                totalExtracted += bounded.bytesRead
                onProgress(min(0.92f, 0.15f + (entryCount * 0.03f)))
            }
        }
        require(entryCount > 0) { "归档文件为空或不含可提取的文件条目" }
        onProgress(0.96f)
    }

    /**
     * Lists non-directory entries inside an archive without extracting payloads to disk,
     * applying Zip-Slip path sanitization + deduplication so UI checklists match extraction 1-to-1.
     */
    suspend fun listArchiveEntries(
        sourceFile: File,
        sourceFormat: FileFormat,
        sourceDisplayName: String,
        password: String = ""
    ): List<ArchiveEntryInfo> = withContext(Dispatchers.IO) {
        val entries = ArrayList<ArchiveEntryInfo>()
        val usedPaths = HashSet<String>()
        fun addEntry(rawName: String, sizeBytes: Long, encrypted: Boolean) {
            if (entries.size >= MAX_ARCHIVE_ENTRIES) return
            val clean = deduplicateEntryPath(sanitizeEntryPath(rawName), usedPaths)
            entries += ArchiveEntryInfo(
                path = clean,
                sizeBytes = sizeBytes.coerceAtLeast(0L),
                isEncrypted = encrypted,
                canPreview = isPreviewableEntry(clean)
            )
        }

        when (sourceFormat) {
            FileFormat.ZIP -> {
                val needsGbk = runCatching {
                    net.lingala.zip4j.ZipFile(sourceFile).use { probe ->
                        probe.fileHeaders.any { !it.isFileNameUTF8Encoded }
                    }
                }.getOrDefault(false)
                val zip4j = if (password.isNotBlank()) {
                    net.lingala.zip4j.ZipFile(sourceFile, password.toCharArray())
                } else {
                    net.lingala.zip4j.ZipFile(sourceFile)
                }
                zip4j.use { z ->
                    if (needsGbk) {
                        runCatching { z.charset = Charset.forName("GB18030") }
                    }
                    for (fh in z.fileHeaders) {
                        ensureActive()
                        if (entries.size >= MAX_ARCHIVE_ENTRIES) break
                        if (fh.isDirectory || fh.fileName.isBlank()) continue
                        addEntry(fh.fileName, fh.uncompressedSize, fh.isEncrypted)
                    }
                }
            }

            FileFormat.SEVEN_Z -> {
                val builder = SevenZFile.Builder().setFile(sourceFile)
                if (password.isNotEmpty()) builder.setPassword(password.toCharArray())
                try {
                    builder.get().use { sz ->
                        for (entry in sz.entries) {
                            ensureActive()
                            if (entries.size >= MAX_ARCHIVE_ENTRIES) break
                            if (entry.isDirectory || entry.name.isNullOrBlank()) continue
                            addEntry(entry.name, entry.size, password.isNotEmpty())
                        }
                    }
                } catch (e: org.apache.commons.compress.PasswordRequiredException) {
                    throw IllegalArgumentException("该 7Z 文件已加密，请输入解压密码后点击刷新目录", e)
                }
            }

            FileFormat.RAR -> {
                try {
                    com.github.junrar.Archive(sourceFile).use { rar ->
                        if (rar.isEncrypted) {
                            throw IllegalArgumentException("暂不支持加密 RAR 浏览与解压，请改用 7Z 或加密 ZIP")
                        }
                        for (fh in rar.fileHeaders) {
                            ensureActive()
                            if (entries.size >= MAX_ARCHIVE_ENTRIES) break
                            if (fh.isDirectory || fh.fileName.isBlank()) continue
                            addEntry(fh.fileName, fh.fullUnpackSize, fh.isEncrypted)
                        }
                    }
                } catch (e: com.github.junrar.exception.UnsupportedRarV5Exception) {
                    throw IllegalArgumentException("暂不支持 RAR5 格式，请使用 RAR4、7Z 或 ZIP", e)
                }
            }

            else -> {
                forEachArchiveEntry(
                    sourceFile = sourceFile,
                    sourceFormat = sourceFormat,
                    displayName = sourceDisplayName,
                    password = password,
                    shouldStop = { entries.size >= MAX_ARCHIVE_ENTRIES }
                ) { name, knownSize, _ ->
                    ensureActive()
                    addEntry(name, knownSize, false)
                }
            }
        }
        entries
    }

    /**
     * Reads a single text/code or image entry from an archive directly into bounded memory
     * for zero-extract quick inspection, enforcing strict Zip-Slip & size caps.
     */
    suspend fun readEntryPreview(
        sourceFile: File,
        sourceFormat: FileFormat,
        sourceDisplayName: String,
        targetEntryPath: String,
        password: String = ""
    ): ArchiveEntryPreview = withContext(Dispatchers.IO) {
        val wanted = sanitizeEntryPath(targetEntryPath)
        val isText = isTextPreviewable(wanted)
        val isImg = isImagePreviewable(wanted)
        if (!isText && !isImg) {
            return@withContext ArchiveEntryPreview.Unsupported(wanted, 0L)
        }
        val capBytes = if (isText) MAX_TEXT_PREVIEW_BYTES else MAX_IMAGE_PREVIEW_BYTES
        val seenNames = HashSet<String>()
        var found: ArchiveEntryPreview? = null

        try {
            forEachArchiveEntry(
                sourceFile = sourceFile,
                sourceFormat = sourceFormat,
                displayName = sourceDisplayName,
                password = password,
                entryFilter = { rawName ->
                    val clean = deduplicateEntryPath(sanitizeEntryPath(rawName), seenNames)
                    found == null && clean == wanted
                },
                shouldStop = { found != null }
            ) { _, knownSize, stream ->
                ensureActive()
                if (isImg && knownSize > capBytes) {
                    found = ArchiveEntryPreview.Unsupported(wanted, knownSize)
                    return@forEachArchiveEntry
                }
                val baos = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                var truncated = false
                while (true) {
                    ensureActive()
                    val remaining = (capBytes - total).toInt()
                    if (remaining <= 0) {
                        if (stream.read() != -1) truncated = true
                        break
                    }
                    val n = stream.read(buf, 0, min(buf.size, remaining))
                    if (n <= 0) break
                    baos.write(buf, 0, n)
                    total += n
                }
                val rawBytes = baos.toByteArray()
                found = if (isText) {
                    val decoded = decodePreviewTextSmart(rawBytes)
                    ArchiveEntryPreview.TextPreview(wanted, decoded, truncated)
                } else if (truncated) {
                    ArchiveEntryPreview.Unsupported(wanted, total)
                } else {
                    ArchiveEntryPreview.ImagePreview(wanted, rawBytes)
                }
            }
        } catch (e: net.lingala.zip4j.exception.ZipException) {
            return@withContext ArchiveEntryPreview.Error(
                wanted,
                if (e.type == net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD) {
                    "密码错误或未输入密码，请先在上方填写正确的 ZIP 解压密码"
                } else {
                    e.message ?: "无法预览该加密条目"
                }
            )
        } catch (e: Exception) {
            return@withContext ArchiveEntryPreview.Error(wanted, e.message ?: "预览读取失败")
        }

        found ?: ArchiveEntryPreview.Error(wanted, "未在归档中找到该条目")
    }

    suspend fun extractArchive(
        sourceFile: File,
        sourceFormat: FileFormat,
        sourceDisplayName: String,
        archiveBaseName: String,
        outputWriter: MediaStoreOutputWriter,
        password: String = "",
        selectedEntries: Set<String> = emptySet(),
        onProgress: (Float) -> Unit
    ): OutputFileResult = withContext(Dispatchers.IO) {
        onProgress(0.10f)
        var entryCount = 0
        var totalExtracted = 0L
        var firstResult: OutputFileResult? = null
        val targetFolder = archiveBaseName.ifBlank { "extracted" }
        val writeSession = outputWriter.openSubdirSession(targetFolder)
        val filterSet = selectedEntries.map { sanitizeEntryPath(it) }.toHashSet()
        val filterUsedNames = HashSet<String>()
        val writeUsedNames = HashSet<String>()

        forEachArchiveEntry(
            sourceFile = sourceFile,
            sourceFormat = sourceFormat,
            displayName = sourceDisplayName,
            password = password,
            entryFilter = if (filterSet.isEmpty()) null else { rawName ->
                val clean = deduplicateEntryPath(sanitizeEntryPath(rawName), filterUsedNames)
                clean in filterSet
            }
        ) { entryPath, _, stream ->
            ensureActive()
            val cleanPath = deduplicateEntryPath(sanitizeEntryPath(entryPath), writeUsedNames)
            if (filterSet.isNotEmpty() && cleanPath !in filterSet) {
                return@forEachArchiveEntry
            }
            entryCount++
            require(entryCount <= MAX_ARCHIVE_ENTRIES) { "归档条目数量超出安全上限（$MAX_ARCHIVE_ENTRIES）" }
            val bounded = BoundedCountingInputStream(stream, MAX_UNCOMPRESSED_BYTES - totalExtracted)
            val written = writeSession.saveEntry(
                relativeEntryPath = cleanPath
            ) { out ->
                bounded.copyTo(out, BUFFER_SIZE)
            }
            if (firstResult == null) firstResult = written
            totalExtracted += bounded.bytesRead
            onProgress(min(0.94f, 0.12f + entryCount * 0.04f))
        }

        val anchor = firstResult ?: throw IllegalStateException(
            if (filterSet.isNotEmpty()) "所选条目未在归档中找到，请重新勾选后解压" else "压缩包为空，未提取出任何文件"
        )
        val rootPath = anchor.displayPath.substringBeforeLast('/')
        val topDisplayPath = run {
            val parts = anchor.displayPath.split('/')
            if (parts.size >= 3) "${parts[0]}/${parts[1]}/${parts[2]}/ ($entryCount 个文件)" else "$rootPath ($entryCount 个文件)"
        }
        OutputFileResult(
            contentUriString = anchor.contentUriString,
            displayPath = topDisplayPath,
            finalFileName = "$targetFolder ($entryCount)",
            outputSizeBytes = totalExtracted
        )
    }

    // ---------------------------------------------------------------- stream readers

    private fun forEachArchiveEntry(
        sourceFile: File,
        sourceFormat: FileFormat,
        displayName: String,
        password: String = "",
        entryFilter: ((String) -> Boolean)? = null,
        shouldStop: (() -> Boolean)? = null,
        onEntry: (name: String, knownSize: Long, input: InputStream) -> Unit
    ) {
        when (sourceFormat) {
            FileFormat.ZIP -> {
                if (password.isNotBlank() || entryFilter != null || shouldStop != null) {
                    // Probe UTF-8 flag on a separate handle FIRST so zip4j.charset is set BEFORE parsing fileHeaders.
                    val needsGbk = runCatching {
                        net.lingala.zip4j.ZipFile(sourceFile).use { probe ->
                            probe.fileHeaders.any { !it.isFileNameUTF8Encoded }
                        }
                    }.getOrDefault(false)
                    val zip4j = if (password.isNotBlank()) {
                        net.lingala.zip4j.ZipFile(sourceFile, password.toCharArray())
                    } else {
                        net.lingala.zip4j.ZipFile(sourceFile)
                    }
                    zip4j.use { z ->
                        if (needsGbk) {
                            runCatching { z.charset = Charset.forName("GB18030") }
                        }
                        for (fh in z.fileHeaders) {
                            if (shouldStop?.invoke() == true) break
                            if (fh.isDirectory || fh.fileName.isBlank()) continue
                            if (entryFilter != null && !entryFilter(fh.fileName)) continue
                            if (fh.isEncrypted && password.isBlank()) {
                                throw IllegalArgumentException("该 ZIP 条目已加密，请先输入解压密码")
                            }
                            try {
                                z.getInputStream(fh).use { input ->
                                    onEntry(fh.fileName, fh.uncompressedSize, input)
                                }
                            } catch (e: net.lingala.zip4j.exception.ZipException) {
                                if (e.type == net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD) {
                                    throw IllegalArgumentException("ZIP 解压密码错误，请核对后重试", e)
                                }
                                throw e
                            }
                        }
                    }
                } else {
                    readZipWithCharsetFallback(sourceFile, shouldStop, onEntry)
                }
            }

            FileFormat.SEVEN_Z -> {
                val builder = SevenZFile.Builder().setFile(sourceFile)
                if (password.isNotEmpty()) {
                    builder.setPassword(password.toCharArray())
                }
                try {
                    builder.get().use { sz ->
                        while (true) {
                            if (shouldStop?.invoke() == true) break
                            val entry = sz.nextEntry ?: break
                            if (!entry.isDirectory && entry.name.isNotBlank()) {
                                if (entryFilter != null && !entryFilter(entry.name)) continue
                                sz.getInputStream(entry).use { input ->
                                    onEntry(entry.name, entry.size, input)
                                }
                            }
                        }
                    }
                } catch (e: org.apache.commons.compress.PasswordRequiredException) {
                    throw IllegalArgumentException("该 7Z 文件已加密，请输入解压密码后重试", e)
                }
            }

            FileFormat.RAR -> {
                try {
                    com.github.junrar.Archive(sourceFile).use { rar ->
                        if (rar.isEncrypted) {
                            throw IllegalArgumentException("暂不支持加密 RAR 解压，请改用 7Z 或加密 ZIP")
                        }
                        for (fh in rar.fileHeaders) {
                            if (shouldStop?.invoke() == true) break
                            if (fh.isDirectory) continue
                            val name = fh.fileName.ifBlank { continue }
                            if (entryFilter != null && !entryFilter(name)) continue
                            rar.getInputStream(fh).use { input ->
                                onEntry(name, fh.fullUnpackSize, input)
                            }
                        }
                    }
                } catch (e: com.github.junrar.exception.UnsupportedRarV5Exception) {
                    throw IllegalArgumentException("暂不支持 RAR5 格式，请使用 RAR4、7Z 或 ZIP", e)
                }
            }

            FileFormat.TAR -> {
                BufferedInputStream(sourceFile.inputStream(), BUFFER_SIZE).use { bis ->
                    readTarStream(bis, shouldStop, onEntry)
                }
            }

            FileFormat.TGZ -> {
                GZIPInputStream(BufferedInputStream(sourceFile.inputStream(), BUFFER_SIZE), BUFFER_SIZE).use { gz ->
                    readTarStream(gz, shouldStop, onEntry)
                }
            }

            FileFormat.TBZ2 -> {
                BZip2CompressorInputStream(BufferedInputStream(sourceFile.inputStream(), BUFFER_SIZE)).use { bz2 ->
                    readTarStream(bz2, shouldStop, onEntry)
                }
            }

            FileFormat.TXZ -> {
                XZCompressorInputStream(BufferedInputStream(sourceFile.inputStream(), BUFFER_SIZE)).use { xz ->
                    readTarStream(xz, shouldStop, onEntry)
                }
            }

            FileFormat.GZ -> {
                val stripped = stripSuffixIgnoreCase(displayName.substringAfterLast('/'), ".gz").ifBlank { "unpacked.bin" }
                GZIPInputStream(BufferedInputStream(sourceFile.inputStream(), BUFFER_SIZE), BUFFER_SIZE).use { gz ->
                    onEntry(stripped, -1L, NoCloseInputStream(gz))
                }
            }

            FileFormat.BZ2 -> {
                val stripped = stripSuffixIgnoreCase(displayName.substringAfterLast('/'), ".bz2").ifBlank { "unpacked.bin" }
                BZip2CompressorInputStream(BufferedInputStream(sourceFile.inputStream(), BUFFER_SIZE)).use { bz2 ->
                    onEntry(stripped, -1L, NoCloseInputStream(bz2))
                }
            }

            FileFormat.XZ -> {
                val stripped = stripSuffixIgnoreCase(displayName.substringAfterLast('/'), ".xz").ifBlank { "unpacked.bin" }
                XZCompressorInputStream(BufferedInputStream(sourceFile.inputStream(), BUFFER_SIZE)).use { xz ->
                    onEntry(stripped, -1L, NoCloseInputStream(xz))
                }
            }

            else -> throw IllegalArgumentException("归档引擎不支持输入格式: ${sourceFormat.label}")
        }
    }

    private fun readZipWithCharsetFallback(
        sourceFile: File,
        shouldStop: (() -> Boolean)? = null,
        onEntry: (name: String, knownSize: Long, input: InputStream) -> Unit
    ) {
        // Inspect header charset via zip4j first so Windows/QQ/WeChat GBK-encoded ZIPs
        // never crash java.util.zip.ZipInputStream with IllegalArgumentException: MALFORMED.
        val preferredCharset = runCatching {
            net.lingala.zip4j.ZipFile(sourceFile).use { probe ->
                if (probe.isEncrypted) {
                    throw IllegalArgumentException("该 ZIP 文件已加密，请输入解压密码后重试")
                }
                if (probe.fileHeaders.any { !it.isFileNameUTF8Encoded }) {
                    Charset.forName("GB18030")
                } else {
                    Charsets.UTF_8
                }
            }
        }.getOrElse { err ->
            if (err is IllegalArgumentException) throw err
            Charsets.UTF_8
        }

        val charsetsToTry = if (preferredCharset == Charsets.UTF_8) {
            listOf(Charsets.UTF_8, Charset.forName("GB18030"))
        } else {
            listOf(preferredCharset, Charsets.UTF_8)
        }

        var lastError: Throwable? = null
        for (charset in charsetsToTry) {
            var emittedAny = false
            try {
                ZipInputStream(BufferedInputStream(sourceFile.inputStream(), BUFFER_SIZE), charset).use { zis ->
                    while (true) {
                        if (shouldStop?.invoke() == true) break
                        val entry = zis.nextEntry ?: break
                        if (!entry.isDirectory && entry.name.isNotBlank()) {
                            emittedAny = true
                            onEntry(entry.name, entry.size, NoCloseInputStream(zis))
                        }
                        zis.closeEntry()
                    }
                }
                return
            } catch (e: java.util.zip.ZipException) {
                if (e.message?.contains("encrypted", ignoreCase = true) == true) {
                    throw IllegalArgumentException("该 ZIP 文件已加密，请输入解压密码后重试", e)
                }
                if (e.message?.contains("Invalid zip entry path", ignoreCase = true) == true) {
                    throw IllegalArgumentException("压缩包包含非法路径穿越条目（Zip-Slip），已安全拦截", e)
                }
                throw e
            } catch (e: IllegalArgumentException) {
                lastError = e
                if (emittedAny) throw e
            }
        }
        if (lastError != null) throw lastError
    }

    private fun stripSuffixIgnoreCase(name: String, suffix: String): String =
        if (name.length > suffix.length && name.endsWith(suffix, ignoreCase = true)) {
            name.dropLast(suffix.length)
        } else {
            name
        }

    private fun readTarStream(
        input: InputStream,
        shouldStop: (() -> Boolean)? = null,
        onEntry: (name: String, knownSize: Long, stream: InputStream) -> Unit
    ) {
        val header = ByteArray(512)
        var pendingPaxPath: String? = null
        var pendingPaxSize: Long? = null
        var pendingGnuLongName: String? = null

        while (true) {
            if (shouldStop?.invoke() == true) break
            val read = readFullyOrZero(input, header)
            if (read == 0 || isAllZero(header)) break
            if (read < 512) throw EOFException("TAR 文件头不完整")

            val typeFlag = header[156].toInt().toChar()
            val rawName = readTarString(header, 0, 100)
            val prefix = readTarString(header, 345, 155)
            val ustarName = if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
            val headerSize = parseTarSize(header, 124, 12)
            val size = if (typeFlag == '0' || typeFlag == '\u0000') (pendingPaxSize ?: headerSize) else headerSize
            val padBytes = ((512L - (size % 512L)) % 512L)

            when (typeFlag) {
                'x' -> {
                    val readLen = size.coerceAtMost(65536L).toInt()
                    val paxData = readExactBytes(input, readLen)
                    val paxText = String(paxData, Charsets.UTF_8)
                    parsePaxHeader(paxText).let { (pPath, pSize) ->
                        if (pPath != null) pendingPaxPath = pPath
                        if (pSize != null) pendingPaxSize = pSize
                    }
                    skipFully(input, (size - readLen) + padBytes)
                }
                'L' -> {
                    val readLen = size.coerceAtMost(65536L).toInt()
                    val nameBytes = readExactBytes(input, readLen)
                    pendingGnuLongName = String(nameBytes, Charsets.UTF_8).trimEnd('\u0000')
                    skipFully(input, (size - readLen) + padBytes)
                }
                'g' -> {
                    skipFully(input, size + padBytes)
                }
                '5' -> {
                    pendingPaxPath = null
                    pendingPaxSize = null
                    pendingGnuLongName = null
                    skipFully(input, size + padBytes)
                }
                '0', '\u0000' -> {
                    val resolvedName = pendingPaxPath ?: pendingGnuLongName ?: ustarName
                    pendingPaxPath = null
                    pendingPaxSize = null
                    pendingGnuLongName = null
                    val entryStream = FixedLengthInputStream(input, size)
                    if (resolvedName.isNotBlank()) {
                        onEntry(resolvedName, size, entryStream)
                    }
                    // Consume any remaining bytes + 512B block padding before next TAR header (avoid Long overflow).
                    val remainingPayload = size - entryStream.consumed
                    if (shouldStop?.invoke() == true) break
                    if (remainingPayload > 0L) skipFully(input, remainingPayload)
                    if (padBytes > 0L) skipFully(input, padBytes)
                }
                else -> {
                    pendingPaxPath = null
                    pendingPaxSize = null
                    pendingGnuLongName = null
                    skipFully(input, size + padBytes)
                }
            }
        }
    }

    // ---------------------------------------------------------------- stream writers

    private fun createArchiveWriter(
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        password: String = ""
    ): ArchiveWriter = when (targetFormat) {
        FileFormat.ZIP -> {
            if (password.isNotBlank()) {
                if (outputFile.exists()) outputFile.delete()
                val zip4j = net.lingala.zip4j.ZipFile(outputFile, password.toCharArray())
                val compressionLevel = when (quality) {
                    QualityPreset.FAST_COMPRESS -> CompressionLevel.FAST
                    QualityPreset.RECOMMENDED -> CompressionLevel.NORMAL
                    QualityPreset.LOSSLESS -> CompressionLevel.MAXIMUM
                }
                object : ArchiveWriter {
                    override fun putFile(entryPath: String, size: Long, source: InputStream) {
                        val params = ZipParameters().apply {
                            fileNameInZip = entryPath
                            this.compressionLevel = compressionLevel
                            isEncryptFiles = true
                            encryptionMethod = EncryptionMethod.AES
                            aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                        }
                        zip4j.addStream(source, params)
                    }

                    override fun close() {
                        runCatching { zip4j.close() }
                    }
                }
            } else {
                val zos = ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), BUFFER_SIZE)).apply {
                    setLevel(
                        when (quality) {
                            QualityPreset.FAST_COMPRESS -> Deflater.BEST_SPEED
                            QualityPreset.RECOMMENDED -> Deflater.DEFAULT_COMPRESSION
                            QualityPreset.LOSSLESS -> Deflater.BEST_COMPRESSION
                        }
                    )
                }
                object : ArchiveWriter {
                    override fun putFile(entryPath: String, size: Long, source: InputStream) {
                        zos.putNextEntry(ZipEntry(entryPath))
                        source.copyTo(zos, BUFFER_SIZE)
                        zos.closeEntry()
                    }

                    override fun close() = zos.close()
                }
            }
        }

        FileFormat.SEVEN_Z -> {
            require(password.isBlank()) { "7Z 暂不支持加密打包，请改用加密 ZIP（AES-256）或清空密码" }
            val sevenZ = SevenZOutputFile(outputFile)
            object : ArchiveWriter {
                override fun putFile(entryPath: String, size: Long, source: InputStream) {
                    val entry = SevenZArchiveEntry().apply {
                        name = entryPath
                        if (size >= 0L) this.size = size
                    }
                    sevenZ.putArchiveEntry(entry)
                    val buf = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = source.read(buf)
                        if (read <= 0) break
                        sevenZ.write(buf, 0, read)
                    }
                    sevenZ.closeArchiveEntry()
                }

                override fun close() = sevenZ.close()
            }
        }

        FileFormat.TAR -> {
            val out = BufferedOutputStream(outputFile.outputStream(), BUFFER_SIZE)
            TarArchiveWriter(out)
        }

        FileFormat.TGZ -> {
            val gzOut = GZIPOutputStream(BufferedOutputStream(outputFile.outputStream(), BUFFER_SIZE))
            TarArchiveWriter(gzOut)
        }

        FileFormat.TBZ2 -> {
            val bzOut = BZip2CompressorOutputStream(BufferedOutputStream(outputFile.outputStream(), BUFFER_SIZE))
            TarArchiveWriter(bzOut)
        }

        FileFormat.TXZ -> {
            val xzOut = XZCompressorOutputStream(BufferedOutputStream(outputFile.outputStream(), BUFFER_SIZE))
            TarArchiveWriter(xzOut)
        }

        else -> throw IllegalArgumentException("归档引擎不支持多文件打包输出为: ${targetFormat.label}")
    }

    private class TarArchiveWriter(private val out: OutputStream) : ArchiveWriter {
        override fun putFile(entryPath: String, size: Long, source: InputStream) {
            require(size >= 0L) { "TAR 条目写入需要已知文件长度: $entryPath" }
            val utf8PathBytes = entryPath.toByteArray(Charsets.UTF_8)
            val needsPax = utf8PathBytes.size > 99 || utf8PathBytes.any { it.toInt() < 0 }
            if (needsPax) {
                writePaxHeader(entryPath)
            }
            val safeShortName = if (!needsPax) {
                utf8PathBytes
            } else {
                entryPath.filter { it.code in 0x20..0x7E }.ifBlank { "entry" }.take(95).toByteArray(Charsets.US_ASCII)
            }
            writeTarHeader(safeShortName, size, typeFlag = '0')

            var written = 0L
            val buf = ByteArray(BUFFER_SIZE)
            while (written < size) {
                val want = min(buf.size.toLong(), size - written).toInt()
                val read = source.read(buf, 0, want)
                if (read <= 0) break
                out.write(buf, 0, read)
                written += read
            }
            while (written < size) {
                val pad = min(buf.size.toLong(), size - written).toInt()
                java.util.Arrays.fill(buf, 0, pad, 0.toByte())
                out.write(buf, 0, pad)
                written += pad
            }
            val rem = (512L - (size % 512L)) % 512L
            if (rem > 0L) out.write(ByteArray(rem.toInt()))
        }

        private fun writePaxHeader(fullPath: String) {
            val contentWithoutLen = " path=$fullPath\n"
            var totalLen = contentWithoutLen.toByteArray(Charsets.UTF_8).size + 2
            while (true) {
                val candidate = "$totalLen$contentWithoutLen"
                val candidateBytes = candidate.toByteArray(Charsets.UTF_8)
                if (candidateBytes.size == totalLen) {
                    val paxHeaderName = "PaxHeaders/${fullPath.hashCode().toUInt()}".take(95).toByteArray(Charsets.US_ASCII)
                    writeTarHeader(paxHeaderName, candidateBytes.size.toLong(), typeFlag = 'x')
                    out.write(candidateBytes)
                    val rem = (512 - (candidateBytes.size % 512)) % 512
                    if (rem > 0) out.write(ByteArray(rem))
                    break
                }
                totalLen = candidateBytes.size
            }
        }

        private fun writeTarHeader(nameBytes: ByteArray, size: Long, typeFlag: Char) {
            val hdr = ByteArray(512)
            System.arraycopy(nameBytes, 0, hdr, 0, min(nameBytes.size, 100))
            writeOctal(hdr, 100, 8, 0x1A4) // 0644
            writeOctal(hdr, 108, 8, 0)
            writeOctal(hdr, 116, 8, 0)
            writeOctal(hdr, 124, 12, size)
            writeOctal(hdr, 136, 12, System.currentTimeMillis() / 1000L)
            java.util.Arrays.fill(hdr, 148, 156, ' '.code.toByte())
            hdr[156] = typeFlag.code.toByte()
            "ustar\u000000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 257)
            var sum = 0
            for (b in hdr) sum += (b.toInt() and 0xFF)
            val chk = String.format(Locale.ROOT, "%06o\u0000 ", sum).toByteArray(Charsets.US_ASCII)
            System.arraycopy(chk, 0, hdr, 148, 8)
            out.write(hdr)
        }

        private fun writeOctal(dst: ByteArray, offset: Int, len: Int, value: Long) {
            val str = value.toString(8).padStart(len - 1, '0').takeLast(len - 1)
            for (i in 0 until len - 1) dst[offset + i] = str[i].code.toByte()
            dst[offset + len - 1] = 0
        }

        override fun close() {
            out.write(ByteArray(1024)) // POSIX two-block zero trailer
            out.flush()
            out.close()
        }
    }

    // ---------------------------------------------------------------- path & stream utilities

    internal fun sanitizeEntryPath(rawPath: String): String {
        val cleaned = rawPath
            .replace('\\', '/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .joinToString("/")
        return cleaned.ifBlank { "entry" }
    }

    private fun deduplicateEntryPath(path: String, seen: MutableSet<String>): String {
        if (seen.add(path.lowercase(Locale.ROOT))) return path
        val dir = path.substringBeforeLast('/', missingDelimiterValue = "")
        val file = path.substringAfterLast('/')
        val base = if ('.' in file) file.substringBeforeLast('.') else file
        val ext = if ('.' in file) ".${file.substringAfterLast('.')}" else ""
        var idx = 2
        while (true) {
            val candidateFile = "$base ($idx)$ext"
            val candidate = if (dir.isEmpty()) candidateFile else "$dir/$candidateFile"
            if (seen.add(candidate.lowercase(Locale.ROOT))) return candidate
            idx++
        }
    }

    private fun parsePaxHeader(paxText: String): Pair<String?, Long?> {
        var path: String? = null
        var size: Long? = null
        for (line in paxText.lineSequence()) {
            val spaceIdx = line.indexOf(' ')
            if (spaceIdx > 0) {
                val kv = line.substring(spaceIdx + 1)
                when {
                    kv.startsWith("path=") -> path = kv.removePrefix("path=")
                    kv.startsWith("size=") -> size = kv.removePrefix("size=").trim().toLongOrNull()?.takeIf { it >= 0L }
                }
            }
        }
        return path to size
    }

    private fun readTarString(buf: ByteArray, offset: Int, len: Int): String {
        var end = offset
        val limit = min(buf.size, offset + len)
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    internal fun parseTarSize(buf: ByteArray, offset: Int, len: Int): Long {
        if (len <= 0 || offset < 0 || offset > buf.size) {
            throw IllegalArgumentException("TAR 长度字段偏移越界")
        }
        val end = min(buf.size, offset + len)
        val actualLen = end - offset
        if (actualLen != len) {
            throw IllegalArgumentException("TAR 长度字段字节宽度不足（期望 $len，实际 $actualLen）")
        }
        if ((buf[offset].toInt() and 0x80) != 0) {
            // GNU / POSIX base-256 big-endian binary size encoding.
            // Bit 7 (0x80) marks base-256; bit 6 (0x40) indicates a negative two's-complement value.
            val first = buf[offset].toInt() and 0x7F
            if ((first and 0x40) != 0) {
                throw IllegalArgumentException("TAR base-256 条目长度为负数，已安全拒绝")
            }
            var result = 0L
            for (i in 0 until actualLen) {
                val byteVal = if (i == 0) first else (buf[offset + i].toInt() and 0xFF)
                if (result > (Long.MAX_VALUE ushr 8)) {
                    throw IllegalArgumentException("TAR base-256 条目长度超出 Long 安全上限，已安全拒绝")
                }
                val next = (result shl 8) or byteVal.toLong()
                if (next < 0L) {
                    throw IllegalArgumentException("TAR base-256 条目长度溢出，已安全拒绝")
                }
                result = next
            }
            return result
        }
        val raw = readTarString(buf, offset, actualLen).trim()
        if (raw.isEmpty()) return 0L
        val parsed = raw.toLongOrNull(8)
            ?: throw IllegalArgumentException("TAR 八进制条目长度非法或溢出: $raw")
        if (parsed < 0L) {
            throw IllegalArgumentException("TAR 八进制条目长度为负数: $raw")
        }
        return parsed
    }

    private fun isAllZero(buf: ByteArray): Boolean = buf.all { it == 0.toByte() }

    private fun readFullyOrZero(input: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val r = input.read(buf, total, buf.size - total)
            if (r < 0) return total
            total += r
        }
        return total
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        readFullyOrZero(input, buf)
        return buf
    }

    private fun skipFully(input: InputStream, count: Long) {
        var remaining = count
        val scratch = ByteArray(4096)
        while (remaining > 0L) {
            val read = input.read(scratch, 0, min(scratch.size.toLong(), remaining).toInt())
            if (read < 0) break
            remaining -= read
        }
    }

    private class NoCloseInputStream(private val delegate: InputStream) : InputStream() {
        override fun read(): Int = delegate.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
    }

    private class FixedLengthInputStream(
        private val delegate: InputStream,
        private val limit: Long
    ) : InputStream() {
        var consumed: Long = 0L
            private set

        override fun read(): Int {
            if (consumed >= limit) return -1
            val b = delegate.read()
            if (b >= 0) consumed++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val left = limit - consumed
            if (left <= 0L) return -1
            val r = delegate.read(b, off, min(len.toLong(), left).toInt())
            if (r > 0) consumed += r
            return r
        }
    }

    private class BoundedCountingInputStream(
        private val delegate: InputStream,
        private val maxBytes: Long
    ) : InputStream() {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = delegate.read()
            if (b >= 0) advance(1L)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val r = delegate.read(b, off, len)
            if (r > 0) advance(r.toLong())
            return r
        }

        private fun advance(delta: Long) {
            bytesRead += delta
            if (bytesRead > maxBytes) {
                throw IllegalStateException("归档解压体积超过安全上限（512 MB），已中止")
            }
        }
    }

    companion object {
        private const val BUFFER_SIZE = 64 * 1024
        private const val MAX_ARCHIVE_ENTRIES = 5000
        private const val MAX_UNCOMPRESSED_BYTES = 512L * 1024L * 1024L
        private const val MAX_TEXT_PREVIEW_BYTES = 64L * 1024L
        private const val MAX_IMAGE_PREVIEW_BYTES = 8L * 1024L * 1024L

        private val TEXT_PREVIEW_EXTS = setOf(
            "txt", "md", "markdown", "json", "jsonl", "yaml", "yml", "toml", "xml",
            "html", "htm", "css", "js", "ts", "kt", "kts", "java", "py", "c", "cpp", "h",
            "csv", "tsv", "ini", "properties", "cfg", "conf", "log", "sh", "sql",
            "srt", "vtt", "ass", "ssa", "lrc", "sbv", "ttml", "vcf", "ics", "gradle"
        )

        private val IMAGE_PREVIEW_EXTS = setOf(
            "jpg", "jpeg", "png", "webp", "bmp", "gif"
        )

        fun isTextPreviewable(entryPath: String): Boolean {
            val ext = entryPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return ext in TEXT_PREVIEW_EXTS
        }

        fun isImagePreviewable(entryPath: String): Boolean {
            val ext = entryPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return ext in IMAGE_PREVIEW_EXTS
        }

        fun isPreviewableEntry(entryPath: String): Boolean =
            isTextPreviewable(entryPath) || isImagePreviewable(entryPath)

        fun decodePreviewTextSmart(bytes: ByteArray): String {
            if (bytes.isEmpty()) return ""
            // Detect UTF-8 BOM or valid UTF-8 first, fallback to GB18030 for legacy Chinese archives
            if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
                return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            }
            val utf8 = runCatching {
                val dec = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                dec.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            }.getOrNull()
            if (utf8 != null) return utf8
            return runCatching { String(bytes, Charset.forName("GB18030")) }
                .getOrElse { String(bytes, Charsets.UTF_8) }
        }
    }
}
