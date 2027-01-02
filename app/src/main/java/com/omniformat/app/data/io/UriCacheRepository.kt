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

enum class FolderTreeError {
    INVALID_TREE_URI,
    FORBIDDEN_SYSTEM_TREE
}

data class StorageSpaceIssue(
    val availableBytes: Long,
    val requiredBytes: Long,
    val marginBytes: Long
)

data class ImportBatchResult(
    val imported: List<ImportedFileItem>,
    val unsupportedNames: List<String>,
    val storageErrorMessage: String? = null,
    val folderTreeError: FolderTreeError? = null,
    val storageIssue: StorageSpaceIssue? = null
)

internal class InsufficientStorageException(
    val shortNotice: String,
    val detailMessage: String,
    val issue: StorageSpaceIssue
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

    suspend fun stageUris(
        uris: List<Uri>,
        allowInternalFileProvider: Boolean = false
    ): ImportBatchResult = withContext(Dispatchers.IO) {
        val imported = mutableListOf<ImportedFileItem>()
        val unsupported = mutableListOf<String>()

        runWithStorageGuard(onCleanup = { cleanupStagedItems(imported) }) {
            for (uri in uris) {
                ensureActive()
                if (!isAllowedStagingUri(uri, allowInternalFileProvider)) {
                    unsupported += "Protected file"
                    continue
                }
                val (displayName, reportedSize) = queryUriMetadata(uri)
                val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                val staged = stageSingleDocument(
                    uri = uri,
                    displayName = displayName,
                    reportedSize = reportedSize,
                    mimeType = mimeType,
                    relativePath = null,
                    allowUnknownOrEmpty = false,
                    maxBytes = MAX_SINGLE_IMPORT_BYTES,
                    allowInternalFileProvider = allowInternalFileProvider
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

    suspend fun stageFolderTree(treeUri: Uri): ImportBatchResult =
        stageFolderTreeWithBudget(treeUri = treeUri, maxFolderBytes = MAX_FOLDER_BYTES)

    internal suspend fun stageFolderTreeWithBudget(
        treeUri: Uri,
        maxFolderBytes: Long
    ): ImportBatchResult = withContext(Dispatchers.IO) {
        val imported = mutableListOf<ImportedFileItem>()
        val unsupported = mutableListOf<String>()
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return@withContext ImportBatchResult(
                imported = emptyList(),
                unsupportedNames = emptyList(),
                folderTreeError = FolderTreeError.INVALID_TREE_URI
            )
        if (isForbiddenTreeDocumentId(rootDocId)) {
            return@withContext ImportBatchResult(
                imported = emptyList(),
                unsupportedNames = emptyList(),
                folderTreeError = FolderTreeError.FORBIDDEN_SYSTEM_TREE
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
                    val docId = if (idCol >= 0 && !c.isNull(idCol)) c.getString(idCol) else continue
                    if (docId.isNullOrBlank() || isForbiddenTreeDocumentId(docId)) continue
                    val childName = (if (nameCol >= 0 && !c.isNull(nameCol)) c.getString(nameCol) else null)
                        ?.takeIf { it.isNotBlank() } ?: continue
                    if (childName.startsWith(".")) continue
                    val mime = if (mimeCol >= 0 && !c.isNull(mimeCol)) c.getString(mimeCol) else null
                    val childRelPath = "$relativeDir/$childName"
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        traverse(docId, childRelPath, depth + 1)
                    } else {
                        val size = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else -1L
                        val remainingBudget = (maxFolderBytes - totalBytes).coerceAtLeast(0L)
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
        maxBytes: Long,
        allowInternalFileProvider: Boolean = false
    ): ImportedFileItem? {
        if (!isAllowedStagingUri(uri, allowInternalFileProvider)) return null
        if (reportedSize > maxBytes) return null
        ensureSufficientStorageSpace(reportedSize)

        val safeName = sanitizeFileName(displayName.substringAfterLast('/'))
        val targetFile = File(stagingDir, "${UUID.randomUUID()}_$safeName")

        val copiedBytes = streamCopyUriToFile(uri, targetFile, maxBytes)
        if (copiedBytes < 0L || (!allowUnknownOrEmpty && copiedBytes == 0L)) {
            targetFile.delete()
            return null
        }

        val finalSize = copiedBytes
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

    fun formatBytesPublic(bytes: Long): String = formatBytes(bytes)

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
        deleteUnkeptRecursively(exportTempDir, keepPaths)
        formatBytes(dirSize(stagingDir) + dirSize(exportTempDir) + dirSize(signaturesDir))
    }

    private fun deleteUnkeptRecursively(dir: File, keepPaths: Set<String>) {
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.isDirectory) {
                deleteUnkeptRecursively(child, keepPaths)
                if (child.listFiles().isNullOrEmpty()) {
                    child.delete()
                }
            } else if (child.absolutePath !in keepPaths) {
                child.delete()
            }
        }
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
        if (fromExtras.isNotEmpty()) {
            return fromExtras.filter { uri ->
                isSafeExternalSharedUri(uri.scheme, uri.authority, uri.path, context.packageName)
            }
        }
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val clip = intent.clipData ?: return emptyList()
            return buildList(clip.itemCount) {
                for (i in 0 until clip.itemCount) {
                    val uri = clip.getItemAt(i)?.uri ?: continue
                    if (isSafeExternalSharedUri(uri.scheme, uri.authority, uri.path, context.packageName)) {
                        add(uri)
                    }
                }
            }
        }
        return emptyList()
    }

    private fun isAllowedStagingUri(uri: Uri, allowInternalFileProvider: Boolean): Boolean {
        if (!uri.scheme.equals("content", ignoreCase = true)) return false
        val rawAuthority = uri.authority?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (rawAuthority.isBlank()) return false
        val hostAuthority = rawAuthority.substringAfterLast('@').substringBefore(':')
        val pkg = context.packageName.trim().lowercase(Locale.ROOT)
        val selfFileProvider = "$pkg.fileprovider"
        val normalizedPath = uri.path.orEmpty()
            .replace('\\', '/')
            .replace(MULTIPLE_SLASHES_REGEX, "/")
        val lowerPath = normalizedPath.lowercase(Locale.ROOT)
        val hasParentTraversal = normalizedPath.split('/').any { it == ".." }

        if (rawAuthority == selfFileProvider || hostAuthority == selfFileProvider) {
            if (!allowInternalFileProvider ||
                rawAuthority != selfFileProvider ||
                !normalizedPath.startsWith("/downloads/") ||
                hasParentTraversal ||
                lowerPath.contains("/import_staging/") ||
                lowerPath.contains("/export_temp/")
            ) {
                return false
            }
        } else if (!isSafeExternalSharedUri(uri.scheme, uri.authority, uri.path, context.packageName)) {
            return false
        }

        val privateDirs = privateDirCanonicals()
        if (isPathInsidePrivateDirs(normalizedPath, privateDirs)) return false
        if (normalizedPath.startsWith("/")) {
            val canon = runCatching { File(normalizedPath).canonicalPath }.getOrNull()
            if (canon != null && isPathInsidePrivateDirs(canon, privateDirs)) return false
        }
        return true
    }

    private fun privateDirCanonicals(): List<String> = listOfNotNull(
        runCatching { context.dataDir?.canonicalPath }.getOrNull(),
        runCatching { context.filesDir.canonicalPath }.getOrNull(),
        runCatching { context.cacheDir.canonicalPath }.getOrNull(),
        runCatching { context.noBackupFilesDir.canonicalPath }.getOrNull(),
        runCatching { context.codeCacheDir.canonicalPath }.getOrNull(),
        runCatching { context.externalCacheDir?.canonicalPath }.getOrNull(),
        runCatching { context.getExternalFilesDir(null)?.canonicalPath }.getOrNull()
    ).distinct()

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
                    var bytesSinceSpaceCheck = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > maxBytes) {
                            destination.delete()
                            return -1L
                        }
                        bytesSinceSpaceCheck += read
                        if (bytesSinceSpaceCheck >= STORAGE_RECHECK_INTERVAL_BYTES) {
                            bytesSinceSpaceCheck = 0L
                            ensureSufficientStorageSpace(1L)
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
        } catch (storage: InsufficientStorageException) {
            destination.delete()
            throw storage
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
        internal const val MAX_SINGLE_IMPORT_BYTES = 2L * 1024L * 1024L * 1024L
        internal const val STORAGE_RECHECK_INTERVAL_BYTES = 8L * 1024L * 1024L
        private const val ORPHAN_STALE_MS = 5L * 60L * 1000L
        private val MULTIPLE_SLASHES_REGEX = Regex("/+")
        private val FORBIDDEN_TREE_DOC_REGEX = Regex("^[^:]+:android(/.*)?$", RegexOption.IGNORE_CASE)
        internal const val MIN_FREE_STORAGE_MARGIN_BYTES = 32L * 1024L * 1024L

        fun isSafeExternalSharedUri(
            scheme: String?,
            authority: String?,
            path: String?,
            packageName: String
        ): Boolean {
            if (!scheme.equals("content", ignoreCase = true)) return false
            val rawAuthority = authority?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (rawAuthority.isBlank()) return false
            val hostAuthority = rawAuthority.substringAfterLast('@').substringBefore(':')
            val pkg = packageName.trim().lowercase(Locale.ROOT)
            if (pkg.isNotEmpty()) {
                if (rawAuthority == pkg ||
                    rawAuthority.startsWith("$pkg.") ||
                    hostAuthority == pkg ||
                    hostAuthority.startsWith("$pkg.")
                ) {
                    return false
                }
                val normalizedPath = path.orEmpty()
                    .lowercase(Locale.ROOT)
                    .replace('\\', '/')
                    .replace(MULTIPLE_SLASHES_REGEX, "/")
                if (normalizedPath.contains("/data/data/$pkg")) return false
                if (normalizedPath.contains("/data/user/") && normalizedPath.contains("/$pkg")) return false
            }
            return true
        }

        fun isPathInsidePrivateDirs(
            canonicalPath: String,
            privateDirCanonicals: List<String>
        ): Boolean {
            val target = canonicalPath.trim()
                .replace('\\', '/')
                .replace(MULTIPLE_SLASHES_REGEX, "/")
                .trimEnd('/')
            if (target.isEmpty()) return false
            return privateDirCanonicals.any { dir ->
                val base = dir.trim()
                    .replace('\\', '/')
                    .replace(MULTIPLE_SLASHES_REGEX, "/")
                    .trimEnd('/')
                base.isNotEmpty() && (target == base || target.startsWith("$base/"))
            }
        }

        fun isForbiddenTreeDocumentId(rootDocId: String): Boolean {
            if (rootDocId.isBlank()) return true
            val normalized = rootDocId.trim()
                .replace('\\', '/')
                .lowercase(Locale.ROOT)
            if (normalized.endsWith(":")) return true
            return FORBIDDEN_TREE_DOC_REGEX.matches(normalized)
        }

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
                throw InsufficientStorageException(
                    shortNotice = shortNotice,
                    detailMessage = detail,
                    issue = StorageSpaceIssue(
                        availableBytes = availableBytes,
                        requiredBytes = fileSize,
                        marginBytes = safeMargin
                    )
                )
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
                    storageErrorMessage = e.detailMessage,
                    storageIssue = e.issue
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
