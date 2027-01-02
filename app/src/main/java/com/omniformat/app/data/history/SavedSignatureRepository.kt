package com.omniformat.app.data.history

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import java.io.IOException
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
    private val loaded = CompletableDeferred<Unit>()

    private val _signatures = MutableStateFlow<List<SavedSignatureItem>>(emptyList())
    val signatures: StateFlow<List<SavedSignatureItem>> = _signatures.asStateFlow()

    init {
        scope.launch {
            try {
                lock.withLock {
                    _signatures.value = scanDisk()
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                if (t is Error) throw t
                Log.w("SavedSignatureRepo", "Failed to scan saved signatures (${t.javaClass.simpleName})")
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    suspend fun awaitLoaded() {
        loaded.await()
    }

    /**
     * Copies a generated transparent signature PNG into persistent storage (capping total items
     * at [MAX_SAVED_SIGNATURES] by pruning the oldest entries) and returns the persistent item.
     */
    suspend fun saveSignatureFromFile(sourcePng: File): SavedSignatureItem? = withContext(Dispatchers.IO) {
        awaitLoaded()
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
        awaitLoaded()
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
        awaitLoaded()
        lock.withLock {
            val current = scanDisk()
            _signatures.value = current
            current
        }
    }

    /**
     * Atomically replaces the saved signature library with pre-validated PNG files.
     * Stages all new `.tmp` files first, backs up existing signatures, swaps in place,
     * rolls back completely on any error, and always cleans up `.tmp` and rollback files.
     */
    suspend fun replaceAllFromFiles(validatedPngs: List<Pair<String, File>>): Int =
        replaceAllFromFilesInternal(
            validatedPngs = validatedPngs,
            copyFile = ::copyFileWithSync,
            moveFile = ::moveFileAtomically
        )

    internal suspend fun replaceAllFromFilesInternal(
        validatedPngs: List<Pair<String, File>>,
        copyFile: (File, File) -> Unit = ::copyFileWithSync,
        moveFile: (File, File) -> Unit = ::moveFileAtomically
    ): Int = withContext(Dispatchers.IO) {
        awaitLoaded()
        val safeRegex = Regex("^[A-Za-z0-9_-]{1,48}$")
        val capped = validatedPngs
            .filter { (id, f) -> safeRegex.matches(id) && f.exists() && f.length() > 0L }
            .distinctBy { (id, _) -> id }
            .take(MAX_SAVED_SIGNATURES)
        lock.withLock {
            val rootDir = dir
            val backupDir = File(rootDir, ".rollback_${UUID.randomUUID()}")
            val staged = mutableListOf<Pair<File, File>>()
            val backedUp = mutableListOf<Pair<File, File>>()
            val committed = mutableListOf<File>()
            try {
                // Phase 1: Stage every incoming file into a sibling .tmp file before touching live PNGs.
                capped.forEach { (id, src) ->
                    val dest = File(rootDir, "$id.png")
                    val tmp = File(rootDir, "$id.png.tmp")
                    staged += tmp to dest
                    copyFile(src, tmp)
                }

                // Phase 2: Move existing live PNG files into a hidden rollback directory.
                val existingPngs = rootDir.listFiles { f ->
                    f.isFile && f.extension.equals("png", ignoreCase = true)
                }?.toList().orEmpty()
                if (existingPngs.isNotEmpty()) {
                    if (!backupDir.mkdirs()) {
                        throw IOException("Failed to create signature rollback directory")
                    }
                    existingPngs.forEach { old ->
                        val backupFile = File(backupDir, old.name)
                        moveFile(old, backupFile)
                        backedUp += backupFile to old
                    }
                }

                // Phase 3: Commit every staged .tmp file into its final .png destination.
                staged.forEach { (tmp, dest) ->
                    if (dest.isDirectory) {
                        throw IOException("Signature destination is a directory: ${dest.name}")
                    }
                    moveFile(tmp, dest)
                    committed += dest
                }

                val updated = scanDisk()
                _signatures.value = updated
                updated.size
            } catch (t: Throwable) {
                committed.forEach { runCatching { it.delete() } }
                backedUp.asReversed().forEach { (backupFile, originalFile) ->
                    runCatching {
                        if (backupFile.exists()) {
                            moveFileAtomically(backupFile, originalFile)
                        }
                    }
                }
                if (t is Error) throw t
                if (t is CancellationException) throw t
                throw if (t is IOException) t else IOException("Failed to replace saved signatures", t)
            } finally {
                staged.forEach { (tmp, _) ->
                    if (tmp.exists()) {
                        runCatching { tmp.delete() }
                    }
                }
                if (backupDir.exists()) {
                    runCatching { backupDir.deleteRecursively() }
                }
            }
        }
    }

    private fun copyFileWithSync(src: File, dest: File) {
        src.inputStream().use { inp ->
            dest.outputStream().use { fos ->
                inp.copyTo(fos, 32 * 1024)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
        }
    }

    private fun moveFileAtomically(src: File, dest: File) {
        if (dest.isDirectory) {
            throw IOException("Destination is a directory: ${dest.name}")
        }
        if (dest.exists() && !dest.delete()) {
            throw IOException("Could not replace existing file: ${dest.name}")
        }
        if (src.renameTo(dest)) return
        copyFileWithSync(src, dest)
        if (!src.delete()) {
            runCatching { src.deleteOnExit() }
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
