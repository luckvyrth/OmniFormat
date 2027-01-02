package com.omniformat.app.data.engine

import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import java.io.File
import java.io.InputStream

/**
 * FOSS-flavor RAR bridge stub with zero external RAR parser dependency.
 */
object RarArchiveBridge {
    val isAvailable: Boolean = false

    suspend fun listEntries(
        sourceFile: File,
        maxEntries: Int,
        onEntry: (name: String, sizeBytes: Long, isEncrypted: Boolean) -> Unit
    ) {
        throw ConversionException(ConversionError.FeatureUnavailableInFoss("RAR"))
    }

    suspend fun forEachEntry(
        sourceFile: File,
        entryFilter: ((String) -> Boolean)? = null,
        shouldStop: (() -> Boolean)? = null,
        onEntry: (name: String, knownSize: Long, input: InputStream) -> Unit
    ) {
        throw ConversionException(ConversionError.FeatureUnavailableInFoss("RAR"))
    }

    suspend fun inspectRar(
        file: File,
        maxScanHeaders: Int,
        maxScanEntries: Int,
        out: MutableList<FileInspectionField>
    ) {
        out += FileInspectionField("file_size", UriCacheRepository.formatBytes(file.length().coerceAtLeast(0L)))
    }
}
