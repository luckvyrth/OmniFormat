package com.omniformat.app.data.io

import android.app.DownloadManager
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class OutputFileResult(
    val contentUriString: String,
    val displayPath: String,
    val finalFileName: String,
    val outputSizeBytes: Long = -1L
)

@Singleton
class MediaStoreOutputWriter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val userPreferencesRepository: UserPreferencesRepository
) {
    private fun activeSubfolder(): String = userPreferencesRepository.getOutputSubfolder()
    suspend fun saveToPublicDownloads(
        sourceTempFile: File,
        baseName: String,
        targetFormat: FileFormat,
        extensionOverride: String? = null,
        mimeTypeOverride: String? = null
    ): OutputFileResult = withContext(Dispatchers.IO) {
        val cleanBase = sanitizeFileName(baseName).ifBlank { "converted" }
        val ext = extensionOverride ?: targetFormat.extension
        val mimeType = mimeTypeOverride ?: targetFormat.mimeTypes.firstOrNull() ?: "application/octet-stream"
        val fileBytes = sourceTempFile.length()

        val saved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveStreamViaMediaStore(
                relativePath = "${Environment.DIRECTORY_DOWNLOADS}/${activeSubfolder()}",
                baseName = cleanBase,
                extension = ext,
                mimeType = mimeType
            ) { output ->
                sourceTempFile.inputStream().use { input ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                    output.flush()
                }
            }
        } else {
            saveStreamViaLegacyDownloads(
                subDir = null,
                baseName = cleanBase,
                extension = ext
            ) { output ->
                sourceTempFile.inputStream().use { input ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                    output.flush()
                }
            }
        }
        saved.copy(outputSizeBytes = fileBytes)
    }

    /**
     * Batch session for extracting many archive entries into `Download/<activeSubfolder>/<archiveSubdir>/...`.
     * Caches existing display names per directory so MediaStore is queried once per folder (`O(N)`)
     * instead of once per file (`O(N^2)`).
     */
    inner class SubdirWriteSession internal constructor(
        archiveSubdir: String
    ) {
        private val cleanRoot = sanitizeFileName(archiveSubdir).ifBlank { "extracted" }
        private val cachedNamesByPath = mutableMapOf<String, MutableSet<String>>()

        fun saveEntry(
            relativeEntryPath: String,
            writeBytes: (java.io.OutputStream) -> Unit
        ): OutputFileResult = saveStreamToPublicSubdirInternal(
            cleanRoot = cleanRoot,
            relativeEntryPath = relativeEntryPath,
            cachedNamesByPath = cachedNamesByPath,
            writeBytes = writeBytes
        )
    }

    fun openSubdirSession(archiveSubdir: String): SubdirWriteSession = SubdirWriteSession(archiveSubdir)

    /**
     * Writes an archive entry stream directly into `Download/<activeSubfolder>/<archiveSubdir>/...`
     * without requesting MANAGE_EXTERNAL_STORAGE.
     */
    fun saveStreamToPublicSubdir(
        archiveSubdir: String,
        relativeEntryPath: String,
        writeBytes: (java.io.OutputStream) -> Unit
    ): OutputFileResult {
        val cleanRoot = sanitizeFileName(archiveSubdir).ifBlank { "extracted" }
        return saveStreamToPublicSubdirInternal(
            cleanRoot = cleanRoot,
            relativeEntryPath = relativeEntryPath,
            cachedNamesByPath = null,
            writeBytes = writeBytes
        )
    }

    private fun saveStreamToPublicSubdirInternal(
        cleanRoot: String,
        relativeEntryPath: String,
        cachedNamesByPath: MutableMap<String, MutableSet<String>>?,
        writeBytes: (java.io.OutputStream) -> Unit
    ): OutputFileResult {
        val normalizedSegments = relativeEntryPath
            .replace('\\', '/')
            .split('/')
            .map { sanitizeFileName(it) }
            .filter { it.isNotBlank() && it != "." && it != ".." }
        val rawFileName = normalizedSegments.lastOrNull() ?: "file"
        val parentSegments = if (normalizedSegments.size > 1) normalizedSegments.dropLast(1) else emptyList()
        val hasDot = rawFileName.contains('.') && !rawFileName.startsWith('.')
        val baseName = if (hasDot) rawFileName.substringBeforeLast('.') else rawFileName
        val ext = if (hasDot) rawFileName.substringAfterLast('.') else ""
        val guessedMime = FileFormat.fromExtension(ext)?.mimeTypes?.firstOrNull()
            ?: "application/octet-stream"

        val nestedSubdir = (listOf(cleanRoot) + parentSegments).joinToString("/")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveStreamViaMediaStore(
                relativePath = "${Environment.DIRECTORY_DOWNLOADS}/${activeSubfolder()}/$nestedSubdir",
                baseName = baseName.ifBlank { "file" },
                extension = ext,
                mimeType = guessedMime,
                cachedNamesByPath = cachedNamesByPath,
                writer = writeBytes
            )
        } else {
            saveStreamViaLegacyDownloads(
                subDir = nestedSubdir,
                baseName = baseName.ifBlank { "file" },
                extension = ext,
                writer = writeBytes
            )
        }
    }

    private fun saveStreamViaMediaStore(
        relativePath: String,
        baseName: String,
        extension: String,
        mimeType: String,
        cachedNamesByPath: MutableMap<String, MutableSet<String>>? = null,
        writer: (java.io.OutputStream) -> Unit
    ): OutputFileResult {
        val resolver = context.contentResolver
        val finalName = resolveUniqueMediaStoreName(baseName, extension, relativePath, cachedNamesByPath)

        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, finalName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val itemUri = resolver.insert(collection, values)
            ?: error("无法在 $relativePath 创建输出文件")

        try {
            resolver.openOutputStream(itemUri)?.use { output ->
                writer(output)
                output.flush()
            } ?: error("无法打开输出流写入文件")

            val publishValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            val published = resolver.update(itemUri, publishValues, null, null)
            if (published <= 0) {
                throw ConversionException(ConversionError.OutputGenerationFailed("mediastore_publish"))
            }

            val actualName = queryDisplayName(itemUri) ?: finalName
            val shortRel = relativePath.removePrefix("${Environment.DIRECTORY_DOWNLOADS}/")
            return OutputFileResult(
                contentUriString = itemUri.toString(),
                displayPath = "Download/$shortRel/$actualName",
                finalFileName = actualName
            )
        } catch (t: Throwable) {
            runCatching { resolver.delete(itemUri, null, null) }
            throw t
        }
    }

    @Suppress("DEPRECATION")
    private fun saveStreamViaLegacyDownloads(
        subDir: String?,
        baseName: String,
        extension: String,
        writer: (java.io.OutputStream) -> Unit
    ): OutputFileResult {
        val subfolder = activeSubfolder()
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val baseDir = File(downloadsDir, subfolder)
        val outputDir = if (subDir.isNullOrBlank()) baseDir else File(baseDir, subDir)
        outputDir.mkdirs()

        val extSuffix = if (extension.isBlank()) "" else ".$extension"
        var candidate = File(outputDir, "$baseName$extSuffix")
        var index = 2
        while (candidate.exists()) {
            candidate = File(outputDir, "$baseName ($index)$extSuffix")
            index++
        }

        try {
            candidate.outputStream().use { output ->
                writer(output)
                output.flush()
            }
        } catch (t: Throwable) {
            runCatching { candidate.delete() }
            throw t
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            candidate
        )
        val shortRel = if (subDir.isNullOrBlank()) subfolder else "$subfolder/$subDir"
        return OutputFileResult(
            contentUriString = uri.toString(),
            displayPath = "Download/$shortRel/${candidate.name}",
            finalFileName = candidate.name
        )
    }

    private fun resolveUniqueMediaStoreName(
        baseName: String,
        extension: String,
        relativePath: String,
        cachedNamesByPath: MutableMap<String, MutableSet<String>>? = null
    ): String {
        val existingNames = cachedNamesByPath?.getOrPut(relativePath) {
            queryExistingMediaStoreNames(relativePath)
        } ?: queryExistingMediaStoreNames(relativePath)

        val extSuffix = if (extension.isBlank()) "" else ".$extension"
        var candidate = "$baseName$extSuffix"
        var index = 2
        while (candidate.lowercase() in existingNames) {
            candidate = "$baseName ($index)$extSuffix"
            index++
        }
        existingNames += candidate.lowercase()
        return candidate
    }

    private fun queryExistingMediaStoreNames(relativePath: String): MutableSet<String> {
        val existingNames = mutableSetOf<String>()
        val projection = arrayOf(MediaStore.Downloads.DISPLAY_NAME)
        val selection = "${MediaStore.Downloads.RELATIVE_PATH} = ? OR ${MediaStore.Downloads.RELATIVE_PATH} = ?"
        val selectionArgs = arrayOf("$relativePath/", relativePath)

        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            val idx = cursor.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                if (idx >= 0 && !cursor.isNull(idx)) {
                    existingNames += cursor.getString(idx).lowercase()
                }
            }
        }
        return existingNames
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }

    fun buildShareIntent(uriString: String, targetFormat: FileFormat, displayPath: String? = null): Intent {
        val uri = Uri.parse(uriString)
        val mime = resolveMimeType(uri, targetFormat, displayPath)
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(displayPath?.substringAfterLast('/') ?: uri.lastPathSegment, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Builds a single or multi-file share intent (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`) for
     * completed conversion tasks, attaching a full [ClipData] so Android 11–16 grants read access
     * to every shared URI.
     */
    fun buildMultiShareIntent(tasks: List<com.omniformat.app.domain.model.ConversionTask>): Intent? {
        val shareable = tasks.filter { !it.isExtractArchive && !it.outputUriString.isNullOrBlank() }
        if (shareable.isEmpty()) return null
        if (shareable.size == 1) {
            val only = shareable.first()
            return buildShareIntent(only.outputUriString!!, only.targetFormat, only.outputDisplayPath)
        }
        val uris = ArrayList<Uri>(shareable.size)
        val mimes = mutableSetOf<String>()
        var clip: ClipData? = null
        shareable.forEach { task ->
            val uri = Uri.parse(task.outputUriString!!)
            uris.add(uri)
            val mime = resolveMimeType(uri, task.targetFormat, task.outputDisplayPath)
            mimes += mime.substringBefore('/')
            val label = task.outputDisplayPath.trimEnd('/').substringAfterLast('/').ifBlank { task.sourceName }
            if (clip == null) {
                clip = ClipData.newRawUri(label, uri)
            } else {
                clip!!.addItem(ClipData.Item(uri))
            }
        }
        val commonMime = if (mimes.size == 1) "${mimes.first()}/*" else "*/*"
        return Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = commonMime
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Packs all readable completed tasks into a fresh temporary ZIP inside `cacheDir/export_temp/`
     * (served via `FileProvider`) and returns an `ACTION_SEND` (`application/zip`) share intent.
     */
    suspend fun buildBatchZipShareIntent(
        tasks: List<com.omniformat.app.domain.model.ConversionTask>
    ): Intent? = withContext(Dispatchers.IO) {
        val shareable = tasks.filter { !it.isExtractArchive && !it.outputUriString.isNullOrBlank() }
        if (shareable.isEmpty()) return@withContext null
        if (shareable.size > MAX_BATCH_ZIP_FILES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("$MAX_BATCH_ZIP_FILES files"))
        }

        val exportDir = File(context.cacheDir, "export_temp").apply { mkdirs() }
        pruneExpiredBatchZips(exportDir)

        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
        val zipFile = run {
            val first = File(exportDir, "OmniFormat_batch_$stamp.zip")
            if (first.createNewFile()) {
                first
            } else {
                File(exportDir, "OmniFormat_batch_${stamp}_${java.util.UUID.randomUUID().toString().take(8)}.zip")
                    .also { it.createNewFile() }
            }
        }
        val usedLowerNames = mutableSetOf<String>()
        var packedCount = 0
        var totalBytes = 0L

        try {
            java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(zipFile.outputStream(), 64 * 1024)).use { zos ->
                zos.setLevel(java.util.zip.Deflater.DEFAULT_COMPRESSION)
                val buf = ByteArray(64 * 1024)
                for (task in shareable) {
                    currentCoroutineContext().ensureActive()
                    val uri = runCatching { Uri.parse(task.outputUriString!!) }.getOrNull() ?: continue
                    val rawName = task.outputDisplayPath
                        .trimEnd('/')
                        .substringAfterLast('/')
                        .takeIf { it.isNotBlank() && it != "..." }
                        ?: "${sanitizeFileName(task.outputBaseName.ifBlank { task.sourceName.substringBeforeLast('.') })}.${task.targetFormat.extension}"
                    val entryName = resolveUniqueZipEntryName(rawName, usedLowerNames)
                    val inputStream = try {
                        context.contentResolver.openInputStream(uri)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    } ?: continue
                    var entryOpened = false
                    val copied = try {
                        inputStream.use { input ->
                            zos.putNextEntry(java.util.zip.ZipEntry(entryName))
                            entryOpened = true
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n <= 0) break
                                totalBytes += n.toLong()
                                if (totalBytes > MAX_BATCH_ZIP_BYTES) {
                                    throw ConversionException(ConversionError.FileSizeLimitExceeded("512 MB"))
                                }
                                zos.write(buf, 0, n)
                            }
                            zos.closeEntry()
                            entryOpened = false
                            true
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (conv: ConversionException) {
                        throw conv
                    } catch (_: Throwable) {
                        if (entryOpened) {
                            runCatching { zos.closeEntry() }
                        }
                        false
                    }
                    if (copied) {
                        packedCount++
                    }
                }
                zos.flush()
            }
        } catch (t: Throwable) {
            runCatching { zipFile.delete() }
            throw t
        }

        if (packedCount == 0 || !zipFile.exists() || zipFile.length() <= 22L) {
            runCatching { zipFile.delete() }
            return@withContext null
        }

        val zipUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            zipFile
        )
        Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, zipUri)
            clipData = ClipData.newRawUri(zipFile.name, zipUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    internal fun resolveUniqueZipEntryName(rawName: String, usedLowerNames: MutableSet<String>): String {
        val clean = rawName.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim().ifBlank { "file" }
        if (usedLowerNames.add(clean.lowercase(java.util.Locale.ROOT))) return clean
        val dot = clean.lastIndexOf('.')
        val stem = if (dot > 0) clean.substring(0, dot) else clean
        val ext = if (dot > 0) clean.substring(dot) else ""
        var idx = 2
        while (true) {
            val candidate = "$stem ($idx)$ext"
            if (usedLowerNames.add(candidate.lowercase(java.util.Locale.ROOT))) {
                return candidate
            }
            idx++
        }
    }

    fun buildOpenIntent(uriString: String, targetFormat: FileFormat, displayPath: String? = null): Intent {
        val uri = Uri.parse(uriString)
        val mime = resolveMimeType(uri, targetFormat, displayPath)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Builds an intent to open the parent folder containing the saved output file:
     * 1) On vivo/OriginOS, targets `com.android.filemanager` View*PositionActivity so it opens
     *    the native File Manager directly in the file's subfolder.
     * 2) Otherwise opens `DocumentsUI` directly at the parent directory.
     */
    fun buildOpenFolderIntent(
        uriString: String?,
        targetFormat: FileFormat,
        displayPath: String?
    ): Intent {
        if (!uriString.isNullOrBlank()) {
            val vivoIntent = buildVivoFilePositionIntent(uriString, targetFormat, displayPath)
            if (vivoIntent != null) return vivoIntent
        }

        val folderRelPath = resolveFolderRelativePath(displayPath)
        val folderDocUri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:$folderRelPath"
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(folderDocUri, DocumentsContract.Document.MIME_TYPE_DIR)
            putExtra("android.provider.extra.INITIAL_URI", folderDocUri)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val pm = context.packageManager
        val docsUiPkg = listOf("com.google.android.documentsui", "com.android.documentsui")
            .firstOrNull { pkg ->
                val probe = Intent(intent).setPackage(pkg)
                pm.resolveActivity(probe, 0) != null
            }
        if (docsUiPkg != null) {
            intent.setPackage(docsUiPkg)
        }
        return intent
    }

    private fun buildVivoFilePositionIntent(
        uriString: String,
        targetFormat: FileFormat,
        displayPath: String?
    ): Intent? {
        val uri = Uri.parse(uriString)
        val isArchive = targetFormat.category == MediaCategory.ARCHIVE ||
            displayPath?.endsWith(".zip", ignoreCase = true) == true
        val cls = if (isArchive) {
            "com.android.filemanager.ViewFilePositionActivity"
        } else {
            "com.android.filemanager.ViewNonCompressedFilePositionActivity"
        }
        val rawMime = resolveMimeType(uri, targetFormat, displayPath)
        val mime = when {
            isArchive -> "application/zip"
            rawMime.startsWith("audio/") ||
                rawMime.startsWith("video/") ||
                rawMime.startsWith("image/") ||
                rawMime == "application/pdf" ||
                rawMime == "text/plain" -> rawMime
            else -> "text/plain"
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            setClassName("com.android.filemanager", cls)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return intent.takeIf { context.packageManager.resolveActivity(it, 0) != null }
    }

    fun buildDownloadsFallbackIntent(): Intent =
        Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    private fun resolveFolderRelativePath(displayPath: String?): String {
        val raw = displayPath?.trim()?.trimStart('/').orEmpty()
        if (raw.isBlank()) return "${Environment.DIRECTORY_DOWNLOADS}/${activeSubfolder()}"
        // Extracted archive format: "Download/OmniFormat/foo_extracted/ (5 个文件)"
        val extractedMarker = "/ ("
        if (extractedMarker in raw) {
            return raw.substringBefore(extractedMarker).trimEnd('/')
        }
        val parent = raw.substringBeforeLast('/', missingDelimiterValue = "").trimEnd('/')
        return parent.ifBlank { "${Environment.DIRECTORY_DOWNLOADS}/${activeSubfolder()}" }
    }

    suspend fun renameSavedOutput(
        uriString: String,
        newBaseName: String,
        displayPath: String,
        targetFormat: FileFormat
    ): OutputFileResult = withContext(Dispatchers.IO) {
        val uri = Uri.parse(uriString)
        val rawCurrentName = queryDisplayName(uri) ?: displayPath.substringAfterLast('/')
        val currentName = sanitizeLegacyFileName(rawCurrentName)
        val lowerCurrent = currentName.lowercase()
        val ext = when {
            lowerCurrent.endsWith(".tar.gz") -> "tar.gz"
            lowerCurrent.endsWith(".tar.bz2") -> "tar.bz2"
            lowerCurrent.endsWith(".tar.xz") -> "tar.xz"
            '.' in currentName -> currentName.substringAfterLast('.')
            else -> targetFormat.extension
        }
        val cleanBase = sanitizeFileName(stripExtensionIfPresent(newBaseName, ext))
        if (cleanBase.isBlank()) {
            throw ConversionException(ConversionError.InvalidParameters("blank_name"))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val subfolder = sanitizeLegacySubfolder(
                displayPath
                    .removePrefix("Download/")
                    .substringBeforeLast('/', missingDelimiterValue = activeSubfolder()),
                fallback = activeSubfolder()
            )
            val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$subfolder"
            val finalName = resolveUniqueMediaStoreName(cleanBase, ext, relativePath)
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, finalName)
            }
            val updated = context.contentResolver.update(uri, values, null, null)
            if (updated <= 0) {
                throw ConversionException(ConversionError.SourceMissing)
            }
            val actualName = queryDisplayName(uri) ?: finalName
            OutputFileResult(
                contentUriString = uriString,
                displayPath = "Download/$subfolder/$actualName",
                finalFileName = actualName
            )
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val subfolder = sanitizeLegacySubfolder(
                displayPath
                    .removePrefix("Download/")
                    .substringBeforeLast('/', missingDelimiterValue = activeSubfolder()),
                fallback = activeSubfolder()
            )
            val downloadsCanon = downloadsDir.canonicalPath.trimEnd(File.separatorChar) + File.separator
            val dir = File(downloadsDir, subfolder)
            val dirCanon = dir.canonicalPath.trimEnd(File.separatorChar) + File.separator
            if (!dirCanon.startsWith(downloadsCanon)) {
                throw ConversionException(ConversionError.ArchivePathTraversal)
            }
            val oldFile = File(dir, currentName)
            if (!oldFile.canonicalPath.startsWith(dirCanon)) {
                throw ConversionException(ConversionError.ArchivePathTraversal)
            }
            require(oldFile.exists()) { "原输出文件已不存在" }
            val extSuffix = if (ext.isBlank()) "" else ".$ext"
            var candidate = File(dir, "$cleanBase$extSuffix")
            if (!candidate.canonicalPath.startsWith(dirCanon)) {
                throw ConversionException(ConversionError.ArchivePathTraversal)
            }
            var index = 2
            while (candidate.exists() && candidate.absolutePath != oldFile.absolutePath) {
                candidate = File(dir, "$cleanBase ($index)$extSuffix")
                if (!candidate.canonicalPath.startsWith(dirCanon)) {
                    throw ConversionException(ConversionError.ArchivePathTraversal)
                }
                index++
            }
            check(oldFile.renameTo(candidate)) { "重命名文件失败" }
            val newUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", candidate)
            OutputFileResult(
                contentUriString = newUri.toString(),
                displayPath = "Download/$subfolder/${candidate.name}",
                finalFileName = candidate.name
            )
        }
    }

    private fun resolveMimeType(uri: Uri, targetFormat: FileFormat, displayPath: String?): String {
        if (displayPath?.endsWith(".zip", ignoreCase = true) == true) {
            return "application/zip"
        }
        val probed = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        if (!probed.isNullOrBlank() && probed != "application/octet-stream") {
            return probed
        }
        return targetFormat.mimeTypes.firstOrNull() ?: "*/*"
    }

    companion object {
        internal const val BATCH_ZIP_TTL_MS = 30L * 60L * 1000L
        internal const val MAX_BATCH_ZIP_FILES = 500
        internal const val MAX_BATCH_ZIP_BYTES = 512L * 1024L * 1024L

        internal fun sanitizeLegacyFileName(raw: String): String {
            val cleaned = raw
                .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
                .replace("..", "_")
                .trim { it <= ' ' || it == '.' }
                .take(255)
            if (cleaned.isBlank() || cleaned == "." || cleaned == "..") {
                throw ConversionException(ConversionError.InvalidParameters("unsafe_name"))
            }
            return cleaned
        }

        internal fun sanitizeLegacySubfolder(raw: String, fallback: String): String {
            val segments = raw
                .replace('\\', '/')
                .split('/')
                .filter { it.isNotBlank() && it != "." && it != ".." }
                .map { sanitizeFileName(it.replace("..", "_")) }
                .filter { it.isNotBlank() && it != "." && it != ".." }
            return if (segments.isNotEmpty()) segments.joinToString("/") else fallback
        }

        internal fun pruneExpiredBatchZips(
            exportDir: File,
            nowMs: Long = System.currentTimeMillis(),
            ttlMs: Long = BATCH_ZIP_TTL_MS
        ): Int {
            val cutoffMs = nowMs - ttlMs
            var deleted = 0
            exportDir.listFiles { f ->
                f.isFile && f.name.startsWith("OmniFormat_batch_") && f.name.endsWith(".zip")
            }?.forEach { file ->
                if (file.lastModified() < cutoffMs && runCatching { file.delete() }.getOrDefault(false)) {
                    deleted++
                }
            }
            return deleted
        }

        fun stripExtensionIfPresent(raw: String, ext: String): String {
            val trimmed = raw.trim()
            if (ext.isBlank()) return trimmed
            val suffix = ".$ext"
            return if (trimmed.endsWith(suffix, ignoreCase = true)) {
                trimmed.dropLast(suffix.length)
            } else {
                trimmed
            }
        }

        fun sanitizeFileName(raw: String): String {
            return raw.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
                .trim { it <= ' ' || it == '.' }
                .take(80)
        }
    }
}
