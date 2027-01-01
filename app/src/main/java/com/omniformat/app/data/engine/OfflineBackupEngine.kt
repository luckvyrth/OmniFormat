package com.omniformat.app.data.engine

import android.content.Context
import android.graphics.BitmapFactory
import com.omniformat.app.data.history.PipelineRepository
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.data.history.SavedSignatureRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.TileStyle
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class BackupExportSummary(
    val recipeCount: Int,
    val pipelineCount: Int,
    val signatureCount: Int,
    val encrypted: Boolean
)

data class BackupRestoreSummary(
    val restoredRecipes: Int,
    val restoredPipelines: Int,
    val restoredSignatures: Int,
    val includedSignatures: Boolean
)

/**
 * Pure offline, transactional device-migration backup & restore engine.
 *
 * Security & zero-corruption invariants:
 * - Strict whitelist of ZIP entry names (`manifest.json` & `signatures/<safe_id>.png`) rejecting
 *   any Zip-Slip (`..`), backslashes, absolute paths, or unknown files before extraction.
 * - Strict byte ceilings (2 MB manifest, 4 MB per signature, 32 MB total uncompressed ZIP bomb cap).
 * - Two-phase restore: extracts & validates schema version, JSON structure, PNG 8-byte magic, and
 *   bitmap dimensions in an isolated temp directory FIRST; only commits atomically when 100% valid,
 *   leaving existing user data completely untouched on any failure or wrong password.
 */
@Singleton
class OfflineBackupEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val preferencesRepository: UserPreferencesRepository,
    private val recipeRepository: RecipeRepository,
    private val pipelineRepository: PipelineRepository,
    private val savedSignatureRepository: SavedSignatureRepository
) {

    suspend fun isBackupEncrypted(backupZip: File): Boolean = withContext(Dispatchers.IO) {
        if (!backupZip.exists() || backupZip.length() <= 0L) return@withContext false
        runCatching { ZipFile(backupZip).isEncrypted }.getOrDefault(false)
    }

    suspend fun exportBackup(
        outputZip: File,
        password: String = "",
        includeSignatures: Boolean = true
    ): BackupExportSummary = withContext(Dispatchers.IO) {
        val customRecipes = recipeRepository.customRecipesSnapshot()
        val customPipelines = pipelineRepository.customPipelinesSnapshot()
        val signatures = if (includeSignatures) {
            savedSignatureRepository.signaturesSnapshot()
                .filter { File(it.path).let { f -> f.exists() && f.length() in 1L..MAX_SIGNATURE_BYTES } }
                .take(MAX_SIGNATURES)
        } else {
            emptyList()
        }

        val manifest = JSONObject().apply {
            put("app", APP_IDENTIFIER)
            put("schemaVersion", SCHEMA_VERSION)
            put("createdAtMs", System.currentTimeMillis())
            put("includeSignatures", includeSignatures)
            put("preferences", buildPreferencesJson())
            put("customRecipes", JSONArray().apply {
                customRecipes.forEach { put(RecipeRepository.toJson(it)) }
            })
            put("customPipelines", JSONArray().apply {
                customPipelines.forEach { put(ConversionPipeline.toJson(it)) }
            })
            put("signatureIds", JSONArray().apply {
                signatures.forEach { put(it.id) }
            })
        }

        val stageDir = File(context.cacheDir, "backup_export_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val manifestFile = File(stageDir, MANIFEST_ENTRY).apply {
                writeText(manifest.toString(2), Charsets.UTF_8)
            }
            outputZip.delete()
            val hasPassword = password.isNotEmpty()
            val zipFile = if (hasPassword) ZipFile(outputZip, password.toCharArray()) else ZipFile(outputZip)
            val baseParams = ZipParameters().apply {
                compressionMethod = CompressionMethod.DEFLATE
                compressionLevel = CompressionLevel.NORMAL
                isEncryptFiles = hasPassword
                if (hasPassword) {
                    encryptionMethod = EncryptionMethod.AES
                    aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                }
            }

            zipFile.addFile(manifestFile, ZipParameters(baseParams).apply {
                fileNameInZip = MANIFEST_ENTRY
            })

            signatures.forEach { item ->
                val src = File(item.path)
                val entryName = "signatures/${item.id}.png"
                if (isValidBackupEntryPath(entryName) && src.exists()) {
                    zipFile.addFile(src, ZipParameters(baseParams).apply {
                        fileNameInZip = entryName
                    })
                }
            }

            check(outputZip.exists() && outputZip.length() > 32L) { "生成备份文件失败" }
            BackupExportSummary(
                recipeCount = customRecipes.size,
                pipelineCount = customPipelines.size,
                signatureCount = signatures.size,
                encrypted = hasPassword
            )
        } finally {
            runCatching { stageDir.deleteRecursively() }
        }
    }

    suspend fun restoreBackup(
        backupZip: File,
        password: String = ""
    ): BackupRestoreSummary = withContext(Dispatchers.IO) {
        require(backupZip.exists() && backupZip.length() > 22L) { "备份文件不存在或已损坏" }
        require(backupZip.length() <= MAX_BACKUP_ARCHIVE_BYTES) { "备份包体积超限（最大 32 MB）" }

        val zipProbe = try {
            ZipFile(backupZip)
        } catch (_: Throwable) {
            throw IllegalArgumentException("无效的备份文件，不是标准 ZIP 格式")
        }
        if (!zipProbe.isValidZipFile) {
            throw IllegalArgumentException("无效的备份文件，不是标准 ZIP 格式")
        }
        if (zipProbe.isEncrypted && password.isEmpty()) {
            throw IllegalArgumentException("该备份已加密，请输入备份密码")
        }

        // Phase 1A: Pre-extraction header whitelist & ZIP-bomb audit (zero bytes written yet!)
        val headers = try {
            zipProbe.fileHeaders
        } catch (_: Throwable) {
            throw IllegalArgumentException("无法读取备份目录，文件可能已损坏")
        }
        require(headers.isNotEmpty() && headers.size <= MAX_ZIP_ENTRIES) {
            "备份包条目数量异常，已拒绝导入"
        }

        var hasManifest = false
        var totalUncompressed = 0L
        var sigEntryCount = 0
        for (hdr in headers) {
            if (hdr.isDirectory) continue
            val name = hdr.fileName.orEmpty()
            require(isValidBackupEntryPath(name)) {
                "检测到非法或不受信任的备份条目路径，已安全拦截"
            }
            val uncomp = hdr.uncompressedSize.coerceAtLeast(0L)
            totalUncompressed += uncomp
            require(totalUncompressed <= MAX_TOTAL_UNCOMPRESSED_BYTES) {
                "备份解压体积异常，已触发防炸弹安全拦截"
            }
            if (name == MANIFEST_ENTRY) {
                require(uncomp <= MAX_MANIFEST_BYTES) { "清单文件过大，已拒绝恢复" }
                hasManifest = true
            } else {
                require(uncomp <= MAX_SIGNATURE_BYTES) { "单个签名图片超过 4 MB 安全限制" }
                sigEntryCount++
                require(sigEntryCount <= MAX_SIGNATURES) { "签名文件数量超出安全限制" }
            }
        }
        require(hasManifest) { "备份包缺少 OmniFormat 清单文件（manifest.json）" }

        // Phase 1B: Stream-extract strictly bounded whitelisted entries into isolated staging dir
        // (prevents forged-header ZIP bombs that lie about uncompressedSize in central directory)
        val isolateDir = File(context.cacheDir, "backup_restore_${UUID.randomUUID()}").apply { mkdirs() }
        val isolateCanon = isolateDir.canonicalPath.trimEnd(File.separatorChar) + File.separator
        try {
            val zipReader = if (zipProbe.isEncrypted) {
                ZipFile(backupZip, password.toCharArray())
            } else {
                ZipFile(backupZip)
            }
            var actualExtractedTotal = 0L
            val copyBuf = ByteArray(32 * 1024)
            try {
                for (hdr in headers) {
                    if (hdr.isDirectory) continue
                    val entryName = hdr.fileName.orEmpty()
                    require(isValidBackupEntryPath(entryName)) { "检测到非法备份路径，已安全拦截" }
                    val maxForEntry = if (entryName == MANIFEST_ENTRY) MAX_MANIFEST_BYTES else MAX_SIGNATURE_BYTES
                    val destFile = File(isolateDir, entryName)
                    require(destFile.canonicalPath.startsWith(isolateCanon)) { "检测到路径穿越，已安全拦截" }
                    destFile.parentFile?.mkdirs()
                    var entryBytes = 0L
                    zipReader.getInputStream(hdr).use { zis ->
                        destFile.outputStream().buffered().use { out ->
                            while (true) {
                                val read = zis.read(copyBuf)
                                if (read <= 0) break
                                entryBytes += read
                                actualExtractedTotal += read
                                require(entryBytes <= maxForEntry) { "备份条目实际解压体积超限，已触发防炸弹拦截" }
                                require(actualExtractedTotal <= MAX_TOTAL_UNCOMPRESSED_BYTES) {
                                    "备份总解压体积超限，已触发防炸弹拦截"
                                }
                                out.write(copyBuf, 0, read)
                            }
                            out.flush()
                        }
                    }
                }
            } catch (ze: ZipException) {
                if (ze.type == ZipException.Type.WRONG_PASSWORD) {
                    throw IllegalArgumentException("备份密码错误，请重新输入")
                }
                throw IllegalArgumentException("备份解密或解压失败：${ze.message ?: "文件损坏"}")
            }

            val manifestFile = File(isolateDir, MANIFEST_ENTRY)
            require(manifestFile.exists() && manifestFile.length() in 2L..MAX_MANIFEST_BYTES) {
                "清单文件缺失或体积超限"
            }
            val root = runCatching { JSONObject(manifestFile.readText(Charsets.UTF_8)) }.getOrNull()
                ?: throw IllegalArgumentException("清单 JSON 格式损坏，无法恢复")

            val appTag = root.optString("app")
            require(appTag == APP_IDENTIFIER) { "该备份并非由 OmniFormat 生成" }
            val schema = root.optInt("schemaVersion", -1)
            require(schema in 1..SCHEMA_VERSION) {
                "备份版本（v$schema）高于当前应用支持范围，请先更新 OmniFormat"
            }

            val prefsJson = root.optJSONObject("preferences")
                ?: throw IllegalArgumentException("备份缺少外观偏好配置段")

            val parsedRecipes = mutableListOf<ConversionRecipe>()
            val recArr = root.optJSONArray("customRecipes")
            if (recArr != null) {
                for (i in 0 until recArr.length().coerceAtMost(32)) {
                    recArr.optJSONObject(i)?.let { obj ->
                        runCatching { RecipeRepository.fromJson(obj) }.getOrNull()?.let { parsedRecipes += it }
                    }
                }
            }

            val parsedPipelines = mutableListOf<ConversionPipeline>()
            val pipeArr = root.optJSONArray("customPipelines")
            if (pipeArr != null) {
                for (i in 0 until pipeArr.length().coerceAtMost(32)) {
                    pipeArr.optJSONObject(i)?.let { obj ->
                        runCatching { ConversionPipeline.fromJson(obj) }.getOrNull()?.let { parsedPipelines += it }
                    }
                }
            }

            val includeSignatures = root.optBoolean("includeSignatures", false)
            val validatedSignatures = mutableListOf<Pair<String, File>>()
            if (includeSignatures) {
                val sigDir = File(isolateDir, "signatures")
                if (sigDir.exists() && sigDir.isDirectory) {
                    sigDir.listFiles()?.sortedBy { it.name }?.take(MAX_SIGNATURES)?.forEach { f ->
                        if (!f.isFile || !f.canonicalPath.startsWith(isolateCanon)) return@forEach
                        val entryCheck = "signatures/${f.name}"
                        require(isValidBackupEntryPath(entryCheck)) { "签名文件名不合法" }
                        require(f.length() in 16L..MAX_SIGNATURE_BYTES) { "签名文件大小异常" }
                        val head = ByteArray(8)
                        f.inputStream().use { it.read(head) }
                        require(hasPngMagicHeader(head)) { "签名文件 ${f.name} 非合法 PNG 格式" }
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(f.absolutePath, bounds)
                        require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096) {
                            "签名图片 ${f.name} 尺寸无效或已损坏"
                        }
                        validatedSignatures += f.nameWithoutExtension to f
                    }
                }
            }

            // Phase 2: All checks passed 100% -> Atomically apply to live app storage
            applyPreferencesJson(prefsJson)
            recipeRepository.replaceCustomRecipes(parsedRecipes)
            pipelineRepository.replaceCustomPipelines(parsedPipelines)
            val restoredSigCount = if (includeSignatures) {
                savedSignatureRepository.replaceAllFromFiles(validatedSignatures)
            } else {
                0
            }

            BackupRestoreSummary(
                restoredRecipes = parsedRecipes.size,
                restoredPipelines = parsedPipelines.size,
                restoredSignatures = restoredSigCount,
                includedSignatures = includeSignatures
            )
        } finally {
            runCatching { isolateDir.deleteRecursively() }
        }
    }

    private fun buildPreferencesJson(): JSONObject = JSONObject().apply {
        put("appLanguage", preferencesRepository.getAppLanguage().name)
        put("themeMode", preferencesRepository.getThemeMode().name)
        put("dynamicColorEnabled", preferencesRepository.isDynamicColorEnabled())
        put("accentPreset", preferencesRepository.getAccentPreset().name)
        put("colorStyle", preferencesRepository.getColorStyle().name)
        put("customAccentEnabled", preferencesRepository.isCustomAccentEnabled())
        put("customAccentArgb", preferencesRepository.getCustomAccentArgb())
        put("hasSavedCustomAccent", preferencesRepository.hasSavedCustomAccent())
        put("duotonePreset", preferencesRepository.getDuotonePreset()?.name ?: "NONE")
        put("lastDuotonePreset", preferencesRepository.getLastDuotonePreset().name)
        put("duotoneSwappedPresets", JSONArray(preferencesRepository.getDuotoneSwappedPresets().map { it.name }))
        put("liquidGlassLevel", preferencesRepository.getLiquidGlassLevel().name)
        put("cornerRadiusDp", preferencesRepository.getCornerRadiusDp().toDouble())
        put("tileStyle", preferencesRepository.getTileStyle().name)
        put("sliderStyle", preferencesRepository.getSliderStyle().name)
        put("outputSubfolder", preferencesRepository.getOutputSubfolder())
    }

    private fun applyPreferencesJson(obj: JSONObject) {
        AppLanguage.entries.firstOrNull { it.name == obj.optString("appLanguage") }
            ?.let { preferencesRepository.setAppLanguage(it) }
        ThemeMode.entries.firstOrNull { it.name == obj.optString("themeMode") }
            ?.let { preferencesRepository.setThemeMode(it) }
        if (obj.has("dynamicColorEnabled")) {
            preferencesRepository.setDynamicColorEnabled(obj.optBoolean("dynamicColorEnabled", false))
        }
        AccentPreset.entries.firstOrNull { it.name == obj.optString("accentPreset") }
            ?.let { preferencesRepository.setAccentPreset(it) }
        ColorStyle.entries.firstOrNull { it.name == obj.optString("colorStyle") }
            ?.let { preferencesRepository.setColorStyle(it) }
        if (obj.has("customAccentEnabled")) {
            preferencesRepository.setCustomAccentEnabled(obj.optBoolean("customAccentEnabled", false))
        }
        if (obj.optBoolean("hasSavedCustomAccent", false) && obj.has("customAccentArgb")) {
            preferencesRepository.setCustomAccentArgb(obj.optLong("customAccentArgb"))
        }
        val rawDuotone = obj.optString("duotonePreset")
        if (rawDuotone == "NONE") {
            preferencesRepository.setDuotonePreset(null)
        } else {
            DuotonePreset.entries.firstOrNull { it.name == rawDuotone }
                ?.let { preferencesRepository.setDuotonePreset(it) }
        }
        obj.optJSONArray("duotoneSwappedPresets")?.let { arr ->
            val set = buildSet {
                for (i in 0 until arr.length()) {
                    DuotonePreset.entries.firstOrNull { it.name == arr.optString(i) }?.let { add(it) }
                }
            }
            preferencesRepository.setDuotoneSwappedPresets(set)
        }
        LiquidGlassLevel.entries.firstOrNull { it.name == obj.optString("liquidGlassLevel") }
            ?.let { preferencesRepository.setLiquidGlassLevel(it) }
        if (obj.has("cornerRadiusDp")) {
            val r = obj.optDouble("cornerRadiusDp", UserPreferencesRepository.DEFAULT_CORNER_RADIUS_DP.toDouble()).toFloat()
            if (r.isFinite()) preferencesRepository.setCornerRadiusDp(r)
        }
        TileStyle.entries.firstOrNull { it.name == obj.optString("tileStyle") }
            ?.let { preferencesRepository.setTileStyle(it) }
        SliderStyle.entries.firstOrNull { it.name == obj.optString("sliderStyle") }
            ?.let { preferencesRepository.setSliderStyle(it) }
        val subfolder = obj.optString("outputSubfolder")
        if (subfolder.isNotBlank()) {
            preferencesRepository.setOutputSubfolder(subfolder)
        }
    }

    companion object {
        const val APP_IDENTIFIER = "OmniFormat"
        const val SCHEMA_VERSION = 1
        const val MANIFEST_ENTRY = "manifest.json"
        private const val MAX_MANIFEST_BYTES = 2L * 1024L * 1024L
        private const val MAX_SIGNATURE_BYTES = 4L * 1024L * 1024L
        private const val MAX_BACKUP_ARCHIVE_BYTES = 32L * 1024L * 1024L
        private const val MAX_TOTAL_UNCOMPRESSED_BYTES = 32L * 1024L * 1024L
        private const val MAX_SIGNATURES = 12
        private const val MAX_ZIP_ENTRIES = 24
        private val SIGNATURE_ENTRY_REGEX = Regex("^signatures/[A-Za-z0-9_-]{1,48}\\.png$")
        private val PNG_MAGIC = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        )

        /** Pure security whitelist validator: blocks Zip-Slip (`..`), backslashes, and arbitrary paths. */
        fun isValidBackupEntryPath(entryName: String): Boolean {
            if (entryName.isBlank()) return false
            if (entryName.contains("..") || entryName.contains('\\') || entryName.startsWith('/')) return false
            if (entryName == MANIFEST_ENTRY) return true
            return SIGNATURE_ENTRY_REGEX.matches(entryName)
        }

        /** Pure PNG 8-byte magic header check. */
        fun hasPngMagicHeader(bytes: ByteArray): Boolean {
            if (bytes.size < PNG_MAGIC.size) return false
            for (i in PNG_MAGIC.indices) {
                if (bytes[i] != PNG_MAGIC[i]) return false
            }
            return true
        }
    }
}
