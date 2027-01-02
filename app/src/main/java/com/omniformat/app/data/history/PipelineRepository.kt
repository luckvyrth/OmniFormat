package com.omniformat.app.data.history

import android.content.Context
import android.util.Log
import androidx.core.util.AtomicFile
import com.omniformat.app.domain.model.ConversionPipeline
import dagger.hilt.android.qualifiers.ApplicationContext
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
import org.json.JSONArray
import org.json.JSONException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Atomic disk-backed repository for multi-step automation pipelines (3 built-in + up to 16 user-created).
 * Uses `fd.sync()` atomic writes and a [CompletableDeferred] cold-start gate to prevent startup races.
 */
@Singleton
class PipelineRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val file: File
        get() = File(context.filesDir, "custom_pipelines.json")

    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loaded = CompletableDeferred<Unit>()

    private val _pipelines = MutableStateFlow<List<ConversionPipeline>>(ConversionPipeline.BUILT_IN_PIPELINES)
    val pipelines: StateFlow<List<ConversionPipeline>> = _pipelines.asStateFlow()

    init {
        scope.launch {
            try {
                lock.withLock {
                    val custom = readFromDisk()
                    _pipelines.value = ConversionPipeline.BUILT_IN_PIPELINES + custom
                }
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    suspend fun awaitLoaded() {
        loaded.await()
    }

    suspend fun customPipelinesSnapshot(): List<ConversionPipeline> {
        awaitLoaded()
        return lock.withLock {
            _pipelines.value.filter { !it.isBuiltIn }
        }
    }

    suspend fun saveCustomPipeline(pipeline: ConversionPipeline): ConversionPipeline {
        require(!pipeline.isBuiltIn) { "Cannot overwrite built-in pipeline" }
        require(pipeline.id.isNotBlank() && pipeline.id !in BUILT_IN_IDS) {
            "Cannot overwrite built-in pipeline id"
        }
        awaitLoaded()
        return withContext(Dispatchers.IO) {
            lock.withLock {
                val existing = _pipelines.value.filter { !it.isBuiltIn && it.id !in BUILT_IN_IDS }
                val deduped = existing.filterNot {
                    it.id == pipeline.id || it.name.equals(pipeline.name.trim(), ignoreCase = true)
                }
                val updatedCustom = (listOf(pipeline) + deduped).take(MAX_CUSTOM_PIPELINES)
                writeToDisk(updatedCustom)
                _pipelines.value = ConversionPipeline.BUILT_IN_PIPELINES + updatedCustom
                pipeline
            }
        }
    }

    suspend fun replaceCustomPipelines(importedCustom: List<ConversionPipeline>) {
        awaitLoaded()
        withContext(Dispatchers.IO) {
            lock.withLock {
                val sanitized = importedCustom
                    .filter { !it.isBuiltIn && it.id !in BUILT_IN_IDS }
                    .distinctBy { it.id }
                    .take(MAX_CUSTOM_PIPELINES)
                writeToDisk(sanitized)
                _pipelines.value = ConversionPipeline.BUILT_IN_PIPELINES + sanitized
            }
        }
    }

    suspend fun deleteCustomPipeline(id: String) {
        if (id in BUILT_IN_IDS) return
        awaitLoaded()
        withContext(Dispatchers.IO) {
            lock.withLock {
                val remaining = _pipelines.value.filter { !it.isBuiltIn && it.id != id }
                writeToDisk(remaining)
                _pipelines.value = ConversionPipeline.BUILT_IN_PIPELINES + remaining
            }
        }
    }

    private fun readFromDisk(): List<ConversionPipeline> {
        val bakFile = File(file.parentFile, "${file.name}.bak")
        if (!file.exists() && !bakFile.exists()) return emptyList()
        return try {
            val rawText = AtomicFile(file).readFully().toString(Charsets.UTF_8)
            val arr = JSONArray(rawText)
            buildList {
                for (i in 0 until arr.length()) {
                    try {
                        val item = ConversionPipeline.fromJson(arr.getJSONObject(i))
                        if (item != null && !item.isBuiltIn && item.id !in BUILT_IN_IDS) {
                            add(item)
                        }
                    } catch (_: JSONException) {
                    } catch (_: IllegalArgumentException) {
                    }
                }
            }.distinctBy { it.id }.take(MAX_CUSTOM_PIPELINES)
        } catch (err: JSONException) {
            backupCorruptFile(bakFile, err)
            emptyList()
        } catch (err: IllegalArgumentException) {
            backupCorruptFile(bakFile, err)
            emptyList()
        } catch (err: IOException) {
            Log.w("PipelineRepository", "Failed to read custom pipelines (${err.javaClass.simpleName})")
            emptyList()
        }
    }

    private fun backupCorruptFile(bakFile: File, err: Exception) {
        val backup = File(file.parentFile, "${file.name}.corrupt")
        val target = when {
            file.exists() -> file
            bakFile.exists() -> bakFile
            else -> null
        }
        val moved = if (target != null) {
            if (backup.exists()) backup.delete()
            target.renameTo(backup)
        } else {
            false
        }
        Log.w("PipelineRepository", "Custom pipelines file corrupt (${err.javaClass.simpleName}); backupMoved=$moved")
    }

    private fun writeToDisk(list: List<ConversionPipeline>) {
        val atomicFile = AtomicFile(file)
        var fos: FileOutputStream? = null
        try {
            val arr = JSONArray()
            list.forEach { arr.put(ConversionPipeline.toJson(it)) }
            val bytes = arr.toString().toByteArray(Charsets.UTF_8)
            val stream = atomicFile.startWrite()
            fos = stream
            stream.write(bytes)
            stream.flush()
            atomicFile.finishWrite(stream)
            fos = null
        } catch (t: Throwable) {
            fos?.let { runCatching { atomicFile.failWrite(it) } }
            if (t is Error) throw t
            Log.w("PipelineRepository", "Failed to persist custom pipelines (${t.javaClass.simpleName})")
            throw IOException("Failed to persist custom pipelines", t)
        }
    }

    companion object {
        private const val MAX_CUSTOM_PIPELINES = 16
        private val BUILT_IN_IDS = ConversionPipeline.BUILT_IN_PIPELINES.map { it.id }.toSet()
    }
}
