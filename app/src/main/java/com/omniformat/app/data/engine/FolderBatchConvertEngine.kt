package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

data class FolderBatchInput(
    val sourceFile: File,
    val sourceFormat: FileFormat,
    val relativePath: String
)

data class FolderBatchResult(
    val convertedCount: Int,
    val skippedCount: Int
)

/**
 * Batch-converts a folder of files to a single target format and packs the converted outputs
 * into a ZIP archive while preserving sanitized relative directory structure.
 */
@Singleton
class FolderBatchConvertEngine @Inject constructor() {

    suspend fun convertFolderToZip(
        entries: List<FolderBatchInput>,
        targetFormat: FileFormat,
        outputZip: File,
        tempWorkDir: File,
        onProgress: (Float) -> Unit,
        convertSingle: suspend (
            sourceFile: File,
            sourceFormat: FileFormat,
            targetFormat: FileFormat,
            itemOutFile: File
        ) -> File
    ): FolderBatchResult = withContext(Dispatchers.IO) {
        if (entries.isEmpty()) {
            throw ConversionException(ConversionError.EmptyDocument)
        }

        tempWorkDir.mkdirs()
        outputZip.parentFile?.mkdirs()

        val cleanTargetExt = targetFormat.extension.trim().removePrefix(".")
        val usedLowerPaths = mutableSetOf<String>()
        var convertedCount = 0
        var skippedCount = 0
        var totalUncompressedBytes = 0L
        val total = entries.size
        val copyBuffer = ByteArray(COPY_BUFFER_BYTES)

        try {
            ZipOutputStream(BufferedOutputStream(outputZip.outputStream(), COPY_BUFFER_BYTES)).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)

                entries.forEachIndexed { index, entry ->
                    currentCoroutineContext().ensureActive()

                    val itemOutFile = File(
                        tempWorkDir,
                        "folder_item_${index}_${UUID.randomUUID().toString().take(8)}.${cleanTargetExt.ifBlank { "bin" }}"
                    )
                    val sourceCanonical = runCatching { entry.sourceFile.canonicalPath }.getOrNull()
                    var producedFile: File? = null

                    try {
                        val candidateOut = try {
                            convertSingle(entry.sourceFile, entry.sourceFormat, targetFormat, itemOutFile)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: UnsupportedOperationException) {
                            skippedCount++
                            return@forEachIndexed
                        } catch (convErr: ConversionException) {
                            if (convErr.error is ConversionError.UnsupportedConversion) {
                                skippedCount++
                                return@forEachIndexed
                            }
                            throw convErr
                        }
                        producedFile = candidateOut

                        if (!candidateOut.exists() || !candidateOut.isFile) {
                            skippedCount++
                            return@forEachIndexed
                        }

                        val reportedLength = candidateOut.length()
                        if (reportedLength > 0L && totalUncompressedBytes + reportedLength > MAX_UNCOMPRESSED_BYTES) {
                            throw ConversionException(ConversionError.FileSizeLimitExceeded("512 MB"))
                        }

                        val zipEntryPath = resolveOutputZipEntryPath(
                            relativePath = entry.relativePath,
                            targetExtension = cleanTargetExt,
                            usedLowerPaths = usedLowerPaths
                        )

                        zos.putNextEntry(ZipEntry(zipEntryPath))
                        candidateOut.inputStream().use { input ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(copyBuffer)
                                if (read <= 0) break
                                totalUncompressedBytes += read
                                if (totalUncompressedBytes > MAX_UNCOMPRESSED_BYTES) {
                                    throw ConversionException(ConversionError.FileSizeLimitExceeded("512 MB"))
                                }
                                zos.write(copyBuffer, 0, read)
                            }
                        }
                        zos.closeEntry()
                        convertedCount++
                    } finally {
                        deleteTempSafely(itemOutFile, sourceCanonical)
                        if (producedFile != null && producedFile.absolutePath != itemOutFile.absolutePath) {
                            deleteTempSafely(producedFile, sourceCanonical)
                        }
                        onProgress(((index + 1).toFloat() / total.toFloat()).coerceIn(0f, 1f))
                    }
                }

                zos.flush()
            }

            if (convertedCount == 0) {
                throw ConversionException(ConversionError.EmptyDocument)
            }

            FolderBatchResult(
                convertedCount = convertedCount,
                skippedCount = skippedCount
            )
        } catch (t: Throwable) {
            runCatching { outputZip.delete() }
            throw t
        }
    }

    private fun deleteTempSafely(file: File, sourceCanonical: String?) {
        val candidateCanonical = runCatching { file.canonicalPath }.getOrNull()
        if (sourceCanonical != null && candidateCanonical == sourceCanonical) return
        runCatching { file.delete() }
    }

    companion object {
        const val MAX_UNCOMPRESSED_BYTES = 512L * 1024L * 1024L
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private val ILLEGAL_SEGMENT_CHARS = Regex("[*?\"<>|:\\u0000-\\u001F]")

        /**
         * Sanitizes a source relative path into a safe ZIP entry path preserving nested folders,
         * stripping `.` / `..` traversal segments, replacing the final extension with
         * [targetExtension], and deduplicating case-insensitively with `_2`, `_3`, ... suffixes.
         */
        internal fun resolveOutputZipEntryPath(
            relativePath: String,
            targetExtension: String,
            usedLowerPaths: MutableSet<String>
        ): String {
            val cleanSegments = relativePath
                .replace('\\', '/')
                .trimStart('/')
                .split('/')
                .map { segment ->
                    segment
                        .replace(ILLEGAL_SEGMENT_CHARS, "_")
                        .trim()
                }
                .filter { it.isNotEmpty() && it != "." && it != ".." }

            val parentSegments = if (cleanSegments.size > 1) cleanSegments.dropLast(1) else emptyList()
            val rawFileName = cleanSegments.lastOrNull().orEmpty()
            val stem = stripFileExtension(rawFileName).trim().ifBlank { "file" }

            val cleanExt = targetExtension.trim().removePrefix(".")
            val extSuffix = if (cleanExt.isBlank()) "" else ".$cleanExt"
            val dirPrefix = if (parentSegments.isEmpty()) "" else parentSegments.joinToString("/") + "/"

            var candidate = "$dirPrefix$stem$extSuffix"
            if (usedLowerPaths.add(candidate.lowercase(Locale.ROOT))) {
                return candidate
            }

            var index = 2
            while (true) {
                candidate = "$dirPrefix${stem}_$index$extSuffix"
                if (usedLowerPaths.add(candidate.lowercase(Locale.ROOT))) {
                    return candidate
                }
                index++
            }
        }

        private fun stripFileExtension(fileName: String): String {
            if (fileName.isBlank()) return ""
            val lower = fileName.lowercase(Locale.ROOT)
            return when {
                lower.endsWith(".tar.gz") && fileName.length > 7 -> fileName.dropLast(7)
                lower.endsWith(".tar.bz2") && fileName.length > 8 -> fileName.dropLast(8)
                lower.endsWith(".tar.xz") && fileName.length > 7 -> fileName.dropLast(7)
                else -> {
                    val lastDot = fileName.lastIndexOf('.')
                    if (lastDot > 0) fileName.substring(0, lastDot) else fileName
                }
            }
        }
    }
}
