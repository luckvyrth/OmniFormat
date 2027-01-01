package com.omniformat.app.data.engine

import android.content.Context
import android.graphics.BitmapFactory
import com.omniformat.app.data.history.PipelineRepository
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.data.history.SavedSignatureItem
import com.omniformat.app.data.history.SavedSignatureRepository
import com.omniformat.app.data.preferences.AppearanceBackupSnapshot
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
import com.omniformat.app.system.OmniQuickWidgetProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import java.io.IOException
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
    private val restoreMutex = Mutex()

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
        var rollbackDir: File? = null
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

            // Phase 2: Snapshot all 4 live stores before committing; reverse-rollback on any error.
            val liveStores = object : RestoreTransactionStores {
                override suspend fun capturePrefs(): AppearanceBackupSnapshot =
                    preferencesRepository.captureBackupSnapshot()

                override suspend fun applyPrefs(snapshot: AppearanceBackupSnapshot): Boolean =
                    preferencesRepository.restoreBackupSnapshot(snapshot)

                override suspend fun captureRecipes(): List<ConversionRecipe> =
                    recipeRepository.customRecipesSnapshot()

                override suspend fun replaceRecipes(recipes: List<ConversionRecipe>) =
                    recipeRepository.replaceCustomRecipes(recipes)

                override suspend fun capturePipelines(): List<ConversionPipeline> =
                    pipelineRepository.customPipelinesSnapshot()

                override suspend fun replacePipelines(pipelines: List<ConversionPipeline>) =
                    pipelineRepository.replaceCustomPipelines(pipelines)

                override suspend fun captureSignatures(): List<SavedSignatureItem> =
                    savedSignatureRepository.signaturesSnapshot()

                override suspend fun replaceSignatures(signatures: List<Pair<String, File>>): Int =
                    savedSignatureRepository.replaceAllFromFiles(signatures)
            }

            val summary = restoreMutex.withLock {
                if (includeSignatures) {
                    rollbackDir = File(context.cacheDir, "backup_rollback_${UUID.randomUUID()}").apply { mkdirs() }
                }
                commitRestoreWithRollback(
                    stores = liveStores,
                    buildTargetPrefs = { oldPrefs -> mergePreferencesJsonIntoSnapshot(oldPrefs, prefsJson) },
                    parsedRecipes = parsedRecipes,
                    parsedPipelines = parsedPipelines,
                    includeSignatures = includeSignatures,
                    validatedSignatures = validatedSignatures,
                    rollbackDir = rollbackDir
                )
            }
            runCatching { OmniQuickWidgetProvider.requestRefresh(context) }
            summary
        } finally {
            runCatching { isolateDir.deleteRecursively() }
            runCatching { rollbackDir?.deleteRecursively() }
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
        put("widgetHideFilename", preferencesRepository.isWidgetHideFilename())
    }

    private fun mergePreferencesJsonIntoSnapshot(
        base: AppearanceBackupSnapshot,
        obj: JSONObject
    ): AppearanceBackupSnapshot {
        val updateCustomAccent = obj.optBoolean("hasSavedCustomAccent", false) && obj.has("customAccentArgb")
        val swappedArr = obj.optJSONArray("duotoneSwappedPresets")
        val swappedPresetNames = swappedArr?.let { arr ->
            List(arr.length()) { i -> arr.optString(i) }
        }
        val mergedDuotone = mergeDuotonePreferences(
            base = base,
            rawDuotone = obj.optString("duotonePreset"),
            rawLastDuotone = obj.optString("lastDuotonePreset"),
            swappedPresetNames = swappedPresetNames
        )

        val resolvedRadius = if (obj.has("cornerRadiusDp")) {
            val r = obj.optDouble("cornerRadiusDp", UserPreferencesRepository.DEFAULT_CORNER_RADIUS_DP.toDouble()).toFloat()
            if (r.isFinite()) {
                r.coerceIn(
                    UserPreferencesRepository.MIN_CORNER_RADIUS_DP,
                    UserPreferencesRepository.MAX_CORNER_RADIUS_DP
                )
            } else {
                base.cornerRadiusDp
            }
        } else {
            base.cornerRadiusDp
        }

        val subfolder = obj.optString("outputSubfolder")
        val rawWidgetHide = if (obj.has("widgetHideFilename") && !obj.isNull("widgetHideFilename")) {
            obj.opt("widgetHideFilename")
        } else {
            null
        }
        val parsedWidgetHideFilename: Boolean? = when (rawWidgetHide) {
            is Boolean -> rawWidgetHide
            is String -> when {
                rawWidgetHide.equals("true", ignoreCase = true) -> true
                rawWidgetHide.equals("false", ignoreCase = true) -> false
                else -> null
            }
            else -> null
        }

        val mergedBase = mergedDuotone.copy(
            appLanguage = AppLanguage.entries.firstOrNull { it.name == obj.optString("appLanguage") }
                ?: base.appLanguage,
            themeMode = ThemeMode.entries.firstOrNull { it.name == obj.optString("themeMode") }
                ?: base.themeMode,
            dynamicColorEnabled = if (obj.has("dynamicColorEnabled")) {
                obj.optBoolean("dynamicColorEnabled", false)
            } else {
                base.dynamicColorEnabled
            },
            accentPreset = AccentPreset.entries.firstOrNull { it.name == obj.optString("accentPreset") }
                ?: base.accentPreset,
            colorStyle = ColorStyle.entries.firstOrNull { it.name == obj.optString("colorStyle") }
                ?: base.colorStyle,
            customAccentEnabled = if (obj.has("customAccentEnabled")) {
                obj.optBoolean("customAccentEnabled", false)
            } else {
                base.customAccentEnabled
            },
            customAccentArgb = if (updateCustomAccent) {
                0xFF000000L or (obj.optLong("customAccentArgb") and 0xFFFFFFL)
            } else {
                base.customAccentArgb
            },
            hasSavedCustomAccent = if (updateCustomAccent) true else base.hasSavedCustomAccent,
            liquidGlassLevel = LiquidGlassLevel.entries.firstOrNull { it.name == obj.optString("liquidGlassLevel") }
                ?: base.liquidGlassLevel,
            cornerRadiusDp = resolvedRadius,
            tileStyle = TileStyle.entries.firstOrNull { it.name == obj.optString("tileStyle") }
                ?: base.tileStyle,
            sliderStyle = SliderStyle.entries.firstOrNull { it.name == obj.optString("sliderStyle") }
                ?: base.sliderStyle,
            outputSubfolder = if (subfolder.isNotBlank()) {
                UserPreferencesRepository.sanitizeSubfolder(subfolder)
            } else {
                base.outputSubfolder
            },
            hasExplicitCustomAccentArgb = updateCustomAccent || base.hasExplicitCustomAccentArgb
        )
        return mergeWidgetHideFilenamePreference(mergedBase, parsedWidgetHideFilename)
    }

    internal interface RestoreTransactionStores {
        suspend fun capturePrefs(): AppearanceBackupSnapshot
        suspend fun applyPrefs(snapshot: AppearanceBackupSnapshot): Boolean
        suspend fun captureRecipes(): List<ConversionRecipe>
        suspend fun replaceRecipes(recipes: List<ConversionRecipe>)
        suspend fun capturePipelines(): List<ConversionPipeline>
        suspend fun replacePipelines(pipelines: List<ConversionPipeline>)
        suspend fun captureSignatures(): List<SavedSignatureItem>
        suspend fun replaceSignatures(signatures: List<Pair<String, File>>): Int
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

        /** Pure duotone preference merge keeping `duotoneSwapped` in lockstep with the active preset. */
        internal fun mergeDuotonePreferences(
            base: AppearanceBackupSnapshot,
            rawDuotone: String,
            rawLastDuotone: String,
            swappedPresetNames: List<String>?
        ): AppearanceBackupSnapshot {
            val hasValidDuotone = rawDuotone == "NONE" || DuotonePreset.entries.any { it.name == rawDuotone }
            val resolvedDuotone = when {
                rawDuotone == "NONE" -> null
                hasValidDuotone -> DuotonePreset.entries.first { it.name == rawDuotone }
                else -> base.duotonePreset
            }
            val parsedLastDuotone = DuotonePreset.entries.firstOrNull { it.name == rawLastDuotone }
            val resolvedLastDuotone = resolvedDuotone ?: parsedLastDuotone ?: base.lastDuotonePreset

            val hasSwappedPresets = swappedPresetNames != null
            val resolvedSwappedPresets = if (swappedPresetNames != null) {
                buildSet {
                    for (name in swappedPresetNames) {
                        DuotonePreset.entries.firstOrNull { it.name == name }?.let { add(it) }
                    }
                }
            } else {
                base.duotoneSwappedPresets
            }
            val shouldRecomputeSwapped = hasValidDuotone || hasSwappedPresets
            val resolvedSwapped = if (shouldRecomputeSwapped) {
                resolvedDuotone != null && resolvedDuotone in resolvedSwappedPresets
            } else {
                base.duotoneSwapped
            }

            return base.copy(
                duotonePreset = resolvedDuotone,
                lastDuotonePreset = resolvedLastDuotone,
                duotoneSwapped = resolvedSwapped,
                duotoneSwappedPresets = resolvedSwappedPresets,
                hasExplicitDuotonePreset = hasValidDuotone || base.hasExplicitDuotonePreset,
                hasExplicitLastDuotonePreset = resolvedDuotone != null || parsedLastDuotone != null || base.hasExplicitLastDuotonePreset,
                hasExplicitDuotoneSwapped = shouldRecomputeSwapped || base.hasExplicitDuotoneSwapped,
                hasExplicitDuotoneSwappedPresets = hasSwappedPresets || base.hasExplicitDuotoneSwappedPresets
            )
        }

        /** Pure widget-privacy preference merge preserving existing state when absent or invalid. */
        internal fun mergeWidgetHideFilenamePreference(
            base: AppearanceBackupSnapshot,
            parsedWidgetHideFilename: Boolean?
        ): AppearanceBackupSnapshot {
            if (parsedWidgetHideFilename == null) return base
            return base.copy(
                widgetHideFilename = parsedWidgetHideFilename,
                hasExplicitWidgetHideFilename = true
            )
        }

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

        private fun copyFileVerified(src: File, dst: File) {
            val expectedLength = src.length()
            src.inputStream().use { inp ->
                dst.outputStream().buffered().use { out ->
                    inp.copyTo(out, 32 * 1024)
                    out.flush()
                }
            }
            if (dst.length() != expectedLength) {
                throw IOException("备份回滚快照写入不完整：${dst.name}")
            }
            runCatching { dst.setLastModified(src.lastModified()) }
        }

        /**
         * Snapshot-and-rollback transaction across all 4 live stores.
         * Captures pre-restore state first, commits sequentially, and rolls back mutated stores
         * in reverse order under [NonCancellable] if any step throws or fails.
         */
        internal suspend fun commitRestoreWithRollback(
            stores: RestoreTransactionStores,
            buildTargetPrefs: (AppearanceBackupSnapshot) -> AppearanceBackupSnapshot,
            parsedRecipes: List<ConversionRecipe>,
            parsedPipelines: List<ConversionPipeline>,
            includeSignatures: Boolean,
            validatedSignatures: List<Pair<String, File>>,
            rollbackDir: File?
        ): BackupRestoreSummary {
            val oldPrefs = stores.capturePrefs()
            val targetPrefs = buildTargetPrefs(oldPrefs)
            val oldRecipes = stores.captureRecipes()
            val oldPipelines = stores.capturePipelines()
            val oldSignaturesBackup = if (includeSignatures) {
                val backupRoot = requireNotNull(rollbackDir) { "缺少签名回滚临时目录" }
                if (!backupRoot.exists()) backupRoot.mkdirs()
                val backupCanon = backupRoot.canonicalPath.trimEnd(File.separatorChar) + File.separator
                stores.captureSignatures().mapNotNull { item ->
                    val entryCheck = "signatures/${item.id}.png"
                    val src = File(item.path)
                    if (!isValidBackupEntryPath(entryCheck) || !src.isFile || src.length() <= 0L) {
                        null
                    } else {
                        val dst = File(backupRoot, "${item.id}.png")
                        require(dst.canonicalPath.startsWith(backupCanon)) { "签名回滚路径非法" }
                        copyFileVerified(src, dst)
                        item.id to dst
                    }
                }
            } else {
                emptyList()
            }

            var prefsAttempted = false
            var recipesAttempted = false
            var pipelinesAttempted = false
            var signaturesAttempted = false
            try {
                prefsAttempted = true
                if (!stores.applyPrefs(targetPrefs)) {
                    throw IOException("恢复外观偏好配置失败")
                }

                recipesAttempted = true
                stores.replaceRecipes(parsedRecipes)

                pipelinesAttempted = true
                stores.replacePipelines(parsedPipelines)

                val restoredSigCount = if (includeSignatures) {
                    signaturesAttempted = true
                    stores.replaceSignatures(validatedSignatures)
                } else {
                    0
                }

                return BackupRestoreSummary(
                    restoredRecipes = parsedRecipes.size,
                    restoredPipelines = parsedPipelines.size,
                    restoredSignatures = restoredSigCount,
                    includedSignatures = includeSignatures
                )
            } catch (err: Throwable) {
                withContext(NonCancellable) {
                    if (signaturesAttempted) {
                        runCatching { stores.replaceSignatures(oldSignaturesBackup) }
                            .onFailure { err.addSuppressed(it) }
                    }
                    if (pipelinesAttempted) {
                        runCatching { stores.replacePipelines(oldPipelines) }
                            .onFailure { err.addSuppressed(it) }
                    }
                    if (recipesAttempted) {
                        runCatching { stores.replaceRecipes(oldRecipes) }
                            .onFailure { err.addSuppressed(it) }
                    }
                    if (prefsAttempted) {
                        runCatching {
                            if (!stores.applyPrefs(oldPrefs)) {
                                err.addSuppressed(IOException("回滚外观偏好配置失败"))
                            }
                        }.onFailure { err.addSuppressed(it) }
                    }
                }
                throw err
            }
        }
    }
}
