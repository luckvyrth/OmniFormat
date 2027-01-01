package com.omniformat.app.data.io

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class ImportBatchResult(
    val imported: List<ImportedFileItem>,
    val unsupportedNames: List<String>,
    val storageErrorMessage: String? = null
)

internal class InsufficientStorageException(
    val shortNotice: String,
    val detailMessage: String
) : IOException(detailMessage)

@Singleton
class UriCacheRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val stagingDir: File
        get() = File(context.cacheDir, "import_staging").apply { mkdirs() }

    private val exportTempDir: File
        get() = File(context.cacheDir, "export_temp").apply { mkdirs() }

    private val signaturesDir: File
        get() = File(context.cacheDir, "signatures").apply { mkdirs() }

    suspend fun stageUris(uris: List<Uri>): ImportBatchResult = withContext(Dispatchers.IO) {
        val imported = mutableListOf<ImportedFileItem>()
        val unsupported = mutableListOf<String>()

        runWithStorageGuard(onCleanup = { cleanupStagedItems(imported) }) {
            for (uri in uris) {
                ensureActive()
                val (displayName, reportedSize) = queryUriMetadata(uri)
                val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                val staged = stageSingleDocument(
                    uri = uri,
                    displayName = displayName,
                    reportedSize = reportedSize,
                    mimeType = mimeType,
                    relativePath = null,
                    allowUnknownOrEmpty = false,
                    maxBytes = Long.MAX_VALUE
                )
                if (staged != null) {
                    imported += staged
                } else {
                    unsupported += displayName
                }
            }
            ImportBatchResult(imported = imported, unsupportedNames = unsupported)
        }
    }

    suspend fun stageFolderTree(treeUri: Uri): ImportBatchResult = withContext(Dispatchers.IO) {
        val imported = mutableListOf<ImportedFileItem>()
        val unsupported = mutableListOf<String>()
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return@withContext ImportBatchResult(emptyList(), listOf("无效目录 URI"))
        val normalizedId = rootDocId.lowercase(Locale.ROOT)
        if (normalizedId.endsWith(":") ||
            normalizedId == "primary:android" ||
            normalizedId.startsWith("primary:android/")
        ) {
            return@withContext ImportBatchResult(
                imported = emptyList(),
                unsupportedNames = listOf("为保护系统安全，不支持打包根目录或 Android 系统目录，请选择具体的子文件夹")
            )
        }
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val rootName = queryUriMetadata(rootDocUri).first
            .substringBeforeLast('/')
            .ifBlank { "folder" }

        var totalBytes = 0L

        suspend fun traverse(parentDocId: String, relativeDir: String, depth: Int) {
            ensureActive()
            if (depth > MAX_FOLDER_DEPTH || imported.size >= MAX_FOLDER_FILES) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            val cursor = runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)
            }.getOrNull() ?: return
            cursor.use { c ->
                val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (c.moveToNext() && imported.size < MAX_FOLDER_FILES) {
                    ensureActive()
                    val docId = if (idCol >= 0) c.getString(idCol) else continue
                    val childName = (if (nameCol >= 0 && !c.isNull(nameCol)) c.getString(nameCol) else null)
                        ?.takeIf { it.isNotBlank() } ?: continue
                    if (childName.startsWith(".")) continue
                    val mime = if (mimeCol >= 0 && !c.isNull(mimeCol)) c.getString(mimeCol) else null
                    val childRelPath = "$relativeDir/$childName"
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        traverse(docId, childRelPath, depth + 1)
                    } else {
                        val size = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else -1L
                        val remainingBudget = (MAX_FOLDER_BYTES - totalBytes).coerceAtLeast(0L)
                        if (remainingBudget == 0L || (size > 0L && size > remainingBudget)) {
                            unsupported += childRelPath
                            continue
                        }
                        val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        val staged = stageSingleDocument(
                            uri = childUri,
                            displayName = childRelPath,
                            reportedSize = size,
                            mimeType = mime,
                            relativePath = childRelPath,
                            allowUnknownOrEmpty = true,
                            maxBytes = remainingBudget
                        )
                        if (staged != null) {
                            totalBytes += staged.sizeBytes
                            imported += staged
                        } else {
                            unsupported += childRelPath
                        }
                    }
                }
            }
        }

        runWithStorageGuard(onCleanup = { cleanupStagedItems(imported) }) {
            traverse(rootDocId, rootName, 0)
            ImportBatchResult(imported = imported, unsupportedNames = unsupported)
        }
    }

    private suspend fun stageSingleDocument(
        uri: Uri,
        displayName: String,
        reportedSize: Long,
        mimeType: String?,
        relativePath: String?,
        allowUnknownOrEmpty: Boolean,
        maxBytes: Long
    ): ImportedFileItem? {
        ensureSufficientStorageSpace(reportedSize)

        val safeName = sanitizeFileName(displayName.substringAfterLast('/'))
        val targetFile = File(stagingDir, "${UUID.randomUUID()}_$safeName")

        val copiedBytes = streamCopyUriToFile(uri, targetFile, maxBytes)
        if (copiedBytes < 0L || (!allowUnknownOrEmpty && copiedBytes == 0L)) {
            targetFile.delete()
            return null
        }

        val finalSize = if (reportedSize > 0L) reportedSize else copiedBytes
        val detectedFormat = FormatSniffer.detect(targetFile, displayName, mimeType)
            ?: if (allowUnknownOrEmpty) FileFormat.TXT else {
                targetFile.delete()
                return null
            }

        return ImportedFileItem(
            id = UUID.randomUUID().toString(),
            displayName = displayName,
            format = detectedFormat,
            sizeBytes = finalSize,
            sizeFormatted = formatBytes(finalSize),
            uriString = uri.toString(),
            cachedPath = targetFile.absolutePath,
            relativePath = relativePath
        )
    }

    suspend fun getCacheSizeText(): String = withContext(Dispatchers.IO) {
        val total = dirSize(stagingDir) + dirSize(exportTempDir) + dirSize(signaturesDir)
        formatBytes(total)
    }

    /**
     * Deletes staged imports and temp outputs, keeping [keepPaths] (sources of queued or
     * running tasks). Returns the remaining cache size.
     */
    suspend fun clearCache(keepPaths: Set<String> = emptySet()): String = withContext(Dispatchers.IO) {
        stagingDir.listFiles()?.forEach { file ->
            if (file.absolutePath !in keepPaths) file.deleteRecursively()
        }
        signaturesDir.listFiles()?.forEach { file ->
            if (file.absolutePath !in keepPaths) file.deleteRecursively()
        }
        if (keepPaths.isEmpty()) {
            exportTempDir.listFiles()?.forEach { it.deleteRecursively() }
        }
        formatBytes(dirSize(stagingDir) + dirSize(exportTempDir) + dirSize(signaturesDir))
    }

    /** Sweeps unreferenced leftovers left behind by process kills or crashes at startup. */
    suspend fun sweepOrphanedCache(keepPaths: Set<String>, hasActiveTasks: Boolean) = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - ORPHAN_STALE_MS
        stagingDir.listFiles()?.forEach { file ->
            if (file.absolutePath !in keepPaths && file.lastModified() < cutoff) {
                file.deleteRecursively()
            }
        }
        signaturesDir.listFiles()?.forEach { file ->
            if (file.absolutePath !in keepPaths && file.lastModified() < cutoff) {
                file.deleteRecursively()
            }
        }
        if (!hasActiveTasks) {
            exportTempDir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoff) file.deleteRecursively()
            }
        }
    }

    /** Removes the staged copies of a finished task (only inside the staging or signatures folder). */
    suspend fun deleteStaged(paths: List<String>) = withContext(Dispatchers.IO) {
        val rootPrefix = stagingDir.canonicalPath.trimEnd(File.separatorChar) + File.separator
        val sigPrefix = signaturesDir.canonicalPath.trimEnd(File.separatorChar) + File.separator
        paths.map(::File)
            .filter { f ->
                runCatching {
                    val cp = f.canonicalPath
                    cp.startsWith(rootPrefix) || cp.startsWith(sigPrefix)
                }.getOrDefault(false)
            }
            .forEach { it.delete() }
    }

    fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val fromExtras = when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                listOfNotNull(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    .orEmpty()
            }
            else -> emptyList()
        }
        if (fromExtras.isNotEmpty()) return fromExtras
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val clip = intent.clipData ?: return emptyList()
            return buildList(clip.itemCount) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { add(it) }
                }
            }
        }
        return emptyList()
    }

    private fun queryUriMetadata(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "imported_file"
        var size = -1L

        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        name = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        return name to size
    }

    private suspend fun streamCopyUriToFile(uri: Uri, destination: File, maxBytes: Long): Long {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_COPY_BUFFER_BYTES)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > maxBytes) {
                            destination.delete()
                            return -1L
                        }
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                    total
                }
            } ?: -1L
        } catch (cancel: CancellationException) {
            destination.delete()
            throw cancel
        } catch (_: Exception) {
            destination.delete()
            -1L
        }
    }

    private fun ensureSufficientStorageSpace(fileSize: Long) {
        if (fileSize <= 0L) return
        val availableBytes = runCatching { StatFs(stagingDir.path).availableBytes }.getOrNull() ?: return
        checkSufficientStorageSpace(availableBytes, fileSize, MIN_FREE_STORAGE_MARGIN_BYTES)
    }

    private fun cleanupStagedItems(items: List<ImportedFileItem>) {
        items.forEach { item ->
            item.cachedPath?.let { path -> runCatching { File(path).delete() } }
        }
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
            .take(80)
            .ifBlank { "file" }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    companion object {
        private const val DEFAULT_COPY_BUFFER_BYTES = 64 * 1024
        private const val MAX_FOLDER_DEPTH = 20
        private const val MAX_FOLDER_FILES = 1500
        private const val MAX_FOLDER_BYTES = 512L * 1024 * 1024
        private const val ORPHAN_STALE_MS = 5L * 60L * 1000L
        internal const val MIN_FREE_STORAGE_MARGIN_BYTES = 32L * 1024L * 1024L

        internal fun checkSufficientStorageSpace(
            availableBytes: Long,
            fileSize: Long,
            marginBytes: Long = MIN_FREE_STORAGE_MARGIN_BYTES
        ) {
            if (fileSize <= 0L) return
            if (!hasSufficientFreeSpace(availableBytes, fileSize, marginBytes)) {
                val safeMargin = marginBytes.coerceAtLeast(0L)
                val shortNotice = "存储空间不足（可用 ${formatBytes(availableBytes)}）"
                val detail = "存储空间不足，无法导入文件（需要 ${formatBytes(fileSize)} + ${formatBytes(safeMargin)} 安全余量，当前可用 ${formatBytes(availableBytes)}）"
                throw InsufficientStorageException(shortNotice = shortNotice, detailMessage = detail)
            }
        }

        internal inline fun runWithStorageGuard(
            onCleanup: () -> Unit,
            block: () -> ImportBatchResult
        ): ImportBatchResult {
            return try {
                block()
            } catch (e: InsufficientStorageException) {
                onCleanup()
                ImportBatchResult(
                    imported = emptyList(),
                    unsupportedNames = listOf(e.shortNotice),
                    storageErrorMessage = e.detailMessage
                )
            } catch (t: Throwable) {
                onCleanup()
                throw t
            }
        }

        internal fun hasSufficientFreeSpace(
            availableBytes: Long,
            fileSize: Long,
            marginBytes: Long = MIN_FREE_STORAGE_MARGIN_BYTES
        ): Boolean {
            if (fileSize <= 0L) return true
            val safeMargin = marginBytes.coerceAtLeast(0L)
            if (availableBytes < safeMargin) return false
            return availableBytes - safeMargin >= fileSize
        }

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0L) return "0 B"
            val kb = bytes / 1024.0
            val mb = kb / 1024.0
            val gb = mb / 1024.0
            return when {
                gb >= 1.0 -> String.format(Locale.ROOT, "%.2f GB", gb)
                mb >= 1.0 -> String.format(Locale.ROOT, "%.1f MB", mb)
                kb >= 1.0 -> String.format(Locale.ROOT, "%.0f KB", kb)
                else -> "$bytes B"
            }
        }
    }
}
