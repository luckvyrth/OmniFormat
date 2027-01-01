package com.omniformat.app.data.history

import android.content.Context
import androidx.compose.runtime.Immutable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
data class SavedSignatureItem(
    val id: String,
    val path: String,
    val createdAtMs: Long
)

/**
 * Persists reusable transparent electronic signatures/seals inside `filesDir/saved_signatures/`
 * so users never have to redraw their signature on every PDF, and signatures are never wiped
 * by cache sweeps.
 */
@Singleton
class SavedSignatureRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val dir: File
        get() = File(context.filesDir, "saved_signatures").apply { mkdirs() }

    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _signatures = MutableStateFlow<List<SavedSignatureItem>>(emptyList())
    val signatures: StateFlow<List<SavedSignatureItem>> = _signatures.asStateFlow()

    init {
        scope.launch {
            lock.withLock {
                _signatures.value = scanDisk()
            }
        }
    }

    /**
     * Copies a generated transparent signature PNG into persistent storage (capping total items
     * at [MAX_SAVED_SIGNATURES] by pruning the oldest entries) and returns the persistent item.
     */
    suspend fun saveSignatureFromFile(sourcePng: File): SavedSignatureItem? = withContext(Dispatchers.IO) {
        if (!sourcePng.exists() || sourcePng.length() <= 0L) return@withContext null
        lock.withLock {
            val id = "sig_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
            val dest = File(dir, "$id.png")
            runCatching {
                sourcePng.inputStream().use { input ->
                    dest.outputStream().buffered().use { output ->
                        input.copyTo(output, 32 * 1024)
                    }
                }
            }.onFailure {
                dest.delete()
                return@withLock null
            }
            val current = scanDisk()
            if (current.size > MAX_SAVED_SIGNATURES) {
                current.drop(MAX_SAVED_SIGNATURES).forEach { old ->
                    runCatching { File(old.path).delete() }
                }
            }
            val updated = scanDisk()
            _signatures.value = updated
            updated.firstOrNull { it.id == id } ?: SavedSignatureItem(id, dest.absolutePath, dest.lastModified())
        }
    }

    suspend fun deleteSignature(id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            val target = File(dir, "$id.png")
            val rootPrefix = dir.canonicalPath.trimEnd(File.separatorChar) + File.separator
            if (runCatching { target.canonicalPath.startsWith(rootPrefix) }.getOrDefault(false)) {
                target.delete()
            }
            _signatures.value = scanDisk()
        }
    }

    suspend fun signaturesSnapshot(): List<SavedSignatureItem> = withContext(Dispatchers.IO) {
        lock.withLock {
            val current = scanDisk()
            _signatures.value = current
            current
        }
    }

    /**
     * Atomically replaces the saved signature library with pre-validated PNG files.
     * Existing signatures are only removed after all new files have been copied safely.
     */
    suspend fun replaceAllFromFiles(validatedPngs: List<Pair<String, File>>): Int = withContext(Dispatchers.IO) {
        val safeRegex = Regex("^[A-Za-z0-9_-]{1,48}$")
        val capped = validatedPngs
            .filter { (id, f) -> safeRegex.matches(id) && f.exists() && f.length() > 0L }
            .take(MAX_SAVED_SIGNATURES)
        lock.withLock {
            val existingBefore = dir.listFiles()?.toList().orEmpty()
            val writtenFiles = mutableSetOf<String>()
            capped.forEach { (id, src) ->
                val dest = File(dir, "$id.png")
                val tmp = File(dir, "$id.png.tmp")
                src.inputStream().use { inp ->
                    tmp.outputStream().buffered().use { out ->
                        inp.copyTo(out, 32 * 1024)
                    }
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                writtenFiles += dest.name
            }
            existingBefore.forEach { old ->
                if (old.isFile && old.name !in writtenFiles) {
                    runCatching { old.delete() }
                }
            }
            val updated = scanDisk()
            _signatures.value = updated
            updated.size
        }
    }

    private fun scanDisk(): List<SavedSignatureItem> {
        val files = dir.listFiles { f -> f.isFile && f.extension.equals("png", ignoreCase = true) && f.length() > 0L }
            ?: return emptyList()
        return files
            .sortedByDescending { it.lastModified() }
            .map { f ->
                SavedSignatureItem(
                    id = f.nameWithoutExtension,
                    path = f.absolutePath,
                    createdAtMs = f.lastModified()
                )
            }
    }

    companion object {
        private const val MAX_SAVED_SIGNATURES = 12
    }
}
