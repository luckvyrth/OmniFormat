package com.omniformat.app.data.io

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.omniformat.app.domain.model.FileFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Helper for sharing and saving recognized OCR text without hitting Binder transaction limits.
 */
object OcrTextExportHelper {
    const val DIRECT_SHARE_CHAR_LIMIT = 40_000
    internal const val SHARE_TEMP_TTL_MS = 30L * 60L * 1000L
    internal const val SHARE_FILE_PREFIX = "ocr_share_"
    private const val DEFAULT_BASE_NAME = "ocr_result"

    fun sanitizeOutputBaseName(raw: String): String {
        val withoutExt = raw.trim().let { trimmed ->
            val lower = trimmed.lowercase(Locale.ROOT)
            when {
                lower.endsWith(".markdown") -> trimmed.dropLast(9)
                lower.endsWith(".txt") -> trimmed.dropLast(4)
                lower.endsWith(".md") -> trimmed.dropLast(3)
                else -> trimmed
            }
        }
        return MediaStoreOutputWriter.sanitizeFileName(withoutExt)
            .ifBlank { DEFAULT_BASE_NAME }
    }

    /**
     * Builds a share [Intent] for OCR text. Texts up to [DIRECT_SHARE_CHAR_LIMIT] chars are
     * passed inline via `EXTRA_TEXT`; larger texts are written to `cacheDir/export_temp/` and
     * shared via `FileProvider` with read permission and [ClipData].
     * Call off the main thread when [text] exceeds [DIRECT_SHARE_CHAR_LIMIT].
     */
    fun buildShareIntent(context: Context, text: String, baseName: String): Intent {
        val cleanBase = sanitizeOutputBaseName(baseName)
        if (text.length <= DIRECT_SHARE_CHAR_LIMIT) {
            return Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, cleanBase)
                putExtra(Intent.EXTRA_TEXT, text)
            }
        }

        val exportDir = File(context.cacheDir, "export_temp").apply { mkdirs() }
        pruneExpiredShareFiles(exportDir)

        val fileName = "${SHARE_FILE_PREFIX}${cleanBase.take(40)}_${UUID.randomUUID().toString().take(8)}.txt"
        val shareFile = File(exportDir, fileName)
        try {
            shareFile.writeText(text, Charsets.UTF_8)
        } catch (t: Throwable) {
            runCatching { shareFile.delete() }
            throw t
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            shareFile
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, cleanBase)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("$cleanBase.txt", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Persists [text] as a `.txt` or `.md` copy in public Downloads via [outputWriter],
     * always deleting the temporary staging file in `finally`.
     */
    suspend fun saveTextCopy(
        context: Context,
        outputWriter: MediaStoreOutputWriter,
        baseName: String,
        text: String,
        asMarkdown: Boolean
    ): OutputFileResult = withContext(Dispatchers.IO) {
        val cleanBase = sanitizeOutputBaseName(baseName)
        val targetFormat = if (asMarkdown) FileFormat.MARKDOWN else FileFormat.TXT
        val exportDir = File(context.cacheDir, "export_temp").apply { mkdirs() }
        val tempFile = File(
            exportDir,
            "ocr_save_${UUID.randomUUID().toString().take(8)}.${targetFormat.extension}"
        )
        try {
            tempFile.writeText(text, Charsets.UTF_8)
            outputWriter.saveToPublicDownloads(
                sourceTempFile = tempFile,
                baseName = cleanBase,
                targetFormat = targetFormat
            )
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    internal fun pruneExpiredShareFiles(
        exportDir: File,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = SHARE_TEMP_TTL_MS
    ): Int {
        val cutoffMs = nowMs - ttlMs
        var deleted = 0
        exportDir.listFiles { f ->
            f.isFile && f.name.startsWith(SHARE_FILE_PREFIX) && f.name.endsWith(".txt")
        }?.forEach { file ->
            if (file.lastModified() < cutoffMs && runCatching { file.delete() }.getOrDefault(false)) {
                deleted++
            }
        }
        return deleted
    }
}
