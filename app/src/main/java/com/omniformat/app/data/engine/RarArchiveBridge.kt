package com.omniformat.app.data.engine

import com.github.junrar.Archive
import com.github.junrar.exception.UnsupportedRarV5Exception
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.InputStream

/**
 * Full-flavor bridge isolating all `com.github.junrar` RAR4 parsing calls.
 */
object RarArchiveBridge {
    const val isAvailable: Boolean = true

    suspend fun listEntries(
        sourceFile: File,
        maxEntries: Int,
        onEntry: (name: String, sizeBytes: Long, isEncrypted: Boolean) -> Unit
    ) {
        var count = 0
        try {
            Archive(sourceFile).use { rar ->
                if (rar.isEncrypted) {
                    throw ConversionException(ConversionError.UnsupportedConversion(sourceLabel = "RAR"))
                }
                for (fh in rar.fileHeaders) {
                    currentCoroutineContext().ensureActive()
                    if (count >= maxEntries) break
                    if (fh.isDirectory || fh.fileName.isBlank()) continue
                    onEntry(fh.fileName, fh.fullUnpackSize, fh.isEncrypted)
                    count++
                }
            }
        } catch (e: UnsupportedRarV5Exception) {
            throw ConversionException(ConversionError.UnsupportedConversion(sourceLabel = "RAR5"), e)
        }
    }

    suspend fun forEachEntry(
        sourceFile: File,
        entryFilter: ((String) -> Boolean)? = null,
        shouldStop: (() -> Boolean)? = null,
        onEntry: (name: String, knownSize: Long, input: InputStream) -> Unit
    ) {
        try {
            Archive(sourceFile).use { rar ->
                if (rar.isEncrypted) {
                    throw ConversionException(ConversionError.UnsupportedConversion(sourceLabel = "RAR"))
                }
                for (fh in rar.fileHeaders) {
                    currentCoroutineContext().ensureActive()
                    if (shouldStop?.invoke() == true) break
                    if (fh.isDirectory) continue
                    val name = fh.fileName.ifBlank { continue }
                    if (entryFilter != null && !entryFilter(name)) continue
                    rar.getInputStream(fh).use { input ->
                        onEntry(name, fh.fullUnpackSize, input)
                    }
                }
            }
        } catch (e: UnsupportedRarV5Exception) {
            throw ConversionException(ConversionError.UnsupportedConversion(sourceLabel = "RAR5"), e)
        }
    }

    suspend fun inspectRar(
        file: File,
        maxScanHeaders: Int,
        maxScanEntries: Int,
        out: MutableList<FileInspectionField>
    ) {
        var scannedHeaders = 0
        var entryCount = 0
        var encryptedCount = 0
        var totalUncompressed = 0L
        var truncated = false
        try {
            Archive(file).use { rar ->
                if (rar.isEncrypted) {
                    out += FileInspectionField("encrypted", "Yes")
                    return
                }
                for (fh in rar.fileHeaders) {
                    currentCoroutineContext().ensureActive()
                    if (scannedHeaders >= maxScanHeaders) {
                        truncated = true
                        break
                    }
                    scannedHeaders++
                    if (fh.isDirectory || fh.fileName.isNullOrBlank()) continue
                    if (entryCount >= maxScanEntries) {
                        truncated = true
                        break
                    }
                    entryCount++
                    if (fh.isEncrypted) {
                        encryptedCount++
                    } else {
                        totalUncompressed = saturatingAdd(totalUncompressed, fh.fullUnpackSize.coerceAtLeast(0L))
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
        } catch (_: UnsupportedRarV5Exception) {
            out += FileInspectionField("file_size", UriCacheRepository.formatBytes(file.length()))
        }
    }

    private fun saturatingAdd(a: Long, b: Long): Long =
        if (Long.MAX_VALUE - a < b) Long.MAX_VALUE else a + b
}
