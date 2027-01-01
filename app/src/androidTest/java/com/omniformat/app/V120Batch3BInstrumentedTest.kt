package com.omniformat.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniformat.app.data.engine.OfflineBackupEngine
import com.omniformat.app.data.history.PipelineRepository
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.data.history.SavedSignatureRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStep
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.domain.model.ToolWorkspaceId
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Physical security & transactional integrity instrumented tests for v1.2.0 Batch 3B Offline Backup:
 * 1. AES-256 encrypted export -> wipe local state -> reject empty/wrong password -> full atomic restore
 * 2. Adversarial malicious backup packages (Zip-Slip traversal, spoofed PNG signature, future schemaVersion,
 *    random non-OmniFormat ZIP) all rejected cleanly with ZERO damage to existing live user data.
 */
@RunWith(AndroidJUnit4::class)
class V120Batch3BInstrumentedTest {

    private lateinit var workDir: File
    private lateinit var prefs: UserPreferencesRepository
    private lateinit var recipeRepo: RecipeRepository
    private lateinit var pipelineRepo: PipelineRepository
    private lateinit var sigRepo: SavedSignatureRepository
    private lateinit var engine: OfflineBackupEngine

    // Snapshot of pre-test live state to leave emulator tidy
    private lateinit var origLang: AppLanguage
    private lateinit var origTheme: ThemeMode
    private var origCorner: Float = 28f

    @Before
    fun setup() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        workDir = File(ctx.cacheDir, "v120_batch3b_${System.nanoTime()}").apply { mkdirs() }
        prefs = UserPreferencesRepository(ctx)
        recipeRepo = RecipeRepository(ctx)
        pipelineRepo = PipelineRepository(ctx)
        sigRepo = SavedSignatureRepository(ctx)
        engine = OfflineBackupEngine(ctx, prefs, recipeRepo, pipelineRepo, sigRepo)

        origLang = prefs.getAppLanguage()
        origTheme = prefs.getThemeMode()
        origCorner = prefs.getCornerRadiusDp()
    }

    @After
    fun teardown() {
        runBlocking {
            prefs.setAppLanguage(origLang)
            prefs.setThemeMode(origTheme)
            prefs.setCornerRadiusDp(origCorner)
            recipeRepo.replaceCustomRecipes(emptyList())
            pipelineRepo.replaceCustomPipelines(emptyList())
            sigRepo.replaceAllFromFiles(emptyList())
        }
        workDir.deleteRecursively()
    }

    @Test
    fun test1_encryptedBackupExportAndAtomicRestoreRoundTrip() = runBlocking {
        // 1. Seed distinctive preferences, custom recipe, custom pipeline, and a real signature PNG
        prefs.setAppLanguage(AppLanguage.EN)
        prefs.setThemeMode(ThemeMode.DARK)
        prefs.setDuotonePreset(DuotonePreset.SEA_SALT_COCOA)
        prefs.setCornerRadiusDp(16f)
        prefs.setTileStyle(TileStyle.POSTCARD)
        prefs.setSliderStyle(SliderStyle.FLUID_PILL)

        val customRecipe = ConversionRecipe(
            id = "custom_bak_rec",
            name = "Backup Test 200KB",
            toolId = ToolWorkspaceId.CATEGORY_IMAGE,
            targetFormat = FileFormat.JPG,
            imageEditOptions = ImageEditOptions(targetSizeKb = 200, stripExif = true)
        )
        recipeRepo.replaceCustomRecipes(listOf(customRecipe))

        val customPipe = ConversionPipeline(
            id = "custom_bak_pipe",
            name = "Backup 3-Step Flow",
            inputDomain = PipelineInputDomain.IMAGE,
            steps = listOf(
                PipelineStep(PipelineStepKind.IMAGE_COMPRESS_KB, FileFormat.JPG, targetSizeKb = 150),
                PipelineStep(PipelineStepKind.IMAGE_WATERMARK, FileFormat.JPG, watermarkText = "MIGRATED"),
                PipelineStep(PipelineStepKind.PACK_ARCHIVE, FileFormat.ZIP)
            )
        )
        pipelineRepo.replaceCustomPipelines(listOf(customPipe))

        val sigPng = File(workDir, "sig_src.png")
        val bmp = Bitmap.createBitmap(240, 100, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; strokeWidth = 6f }
        canvas.drawLine(20f, 50f, 220f, 50f, paint)
        FileOutputStream(sigPng).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        val savedSig = sigRepo.saveSignatureFromFile(sigPng)
        assertTrue(savedSig != null)

        // 2. Export AES-256 encrypted backup
        val backupZip = File(workDir, "omni_encrypted_backup.zip")
        val exportSummary = engine.exportBackup(
            outputZip = backupZip,
            password = "StrongBackup#2026",
            includeSignatures = true
        )
        assertEquals(1, exportSummary.recipeCount)
        assertEquals(1, exportSummary.pipelineCount)
        assertTrue(exportSummary.signatureCount >= 1)
        assertTrue(exportSummary.encrypted)
        assertTrue(engine.isBackupEncrypted(backupZip))

        // 3. Mutate / wipe live state to simulate a fresh new phone
        prefs.setAppLanguage(AppLanguage.ZH_CN)
        prefs.setThemeMode(ThemeMode.LIGHT)
        prefs.setCornerRadiusDp(28f)
        prefs.setTileStyle(TileStyle.CLASSIC)
        recipeRepo.replaceCustomRecipes(emptyList())
        pipelineRepo.replaceCustomPipelines(emptyList())
        sigRepo.replaceAllFromFiles(emptyList())
        assertEquals(0, recipeRepo.customRecipesSnapshot().size)
        assertEquals(0, pipelineRepo.customPipelinesSnapshot().size)
        assertEquals(0, sigRepo.signaturesSnapshot().size)

        // 4. Empty password & wrong password must be rejected cleanly
        var emptyRejected = false
        try {
            engine.restoreBackup(backupZip, "")
        } catch (_: IllegalArgumentException) {
            emptyRejected = true
        }
        assertTrue("Empty password must be rejected for encrypted backup", emptyRejected)

        var wrongRejected = false
        try {
            engine.restoreBackup(backupZip, "WrongPassword999")
        } catch (_: IllegalArgumentException) {
            wrongRejected = true
        }
        assertTrue("Wrong password must be rejected", wrongRejected)
        assertEquals("Failed restore must not touch language", AppLanguage.ZH_CN, prefs.getAppLanguage())

        // 5. Correct password restores everything atomically
        val restored = engine.restoreBackup(backupZip, "StrongBackup#2026")
        assertEquals(1, restored.restoredRecipes)
        assertEquals(1, restored.restoredPipelines)
        assertTrue(restored.restoredSignatures >= 1)

        assertEquals(AppLanguage.EN, prefs.getAppLanguage())
        assertEquals(ThemeMode.DARK, prefs.getThemeMode())
        assertEquals(DuotonePreset.SEA_SALT_COCOA, prefs.getDuotonePreset())
        assertEquals(16f, prefs.getCornerRadiusDp(), 0.01f)
        assertEquals(TileStyle.POSTCARD, prefs.getTileStyle())
        assertEquals(SliderStyle.FLUID_PILL, prefs.getSliderStyle())

        val recAfter = recipeRepo.customRecipesSnapshot()
        assertEquals(1, recAfter.size)
        assertEquals(200, recAfter.first().imageEditOptions.targetSizeKb)

        val pipeAfter = pipelineRepo.customPipelinesSnapshot()
        assertEquals(1, pipeAfter.size)
        assertEquals("Backup 3-Step Flow", pipeAfter.first().name)
        assertEquals(3, pipeAfter.first().steps.size)

        val sigAfter = sigRepo.signaturesSnapshot()
        assertTrue(sigAfter.isNotEmpty() && File(sigAfter.first().path).exists())
    }

    @Test
    fun test2_maliciousAndCorruptBackupsRejectedWithZeroDamageToLiveState() = runBlocking {
        // Seed live data that MUST survive every adversarial restore attempt untouched
        prefs.setAppLanguage(AppLanguage.JA)
        val liveRecipe = ConversionRecipe(
            id = "live_keep_me",
            name = "Keep Untouched",
            toolId = ToolWorkspaceId.CATEGORY_IMAGE,
            targetFormat = FileFormat.WEBP
        )
        recipeRepo.replaceCustomRecipes(listOf(liveRecipe))

        fun assertLiveIntact(label: String) {
            assertEquals("$label damaged language", AppLanguage.JA, prefs.getAppLanguage())
            val recs = runBlocking { recipeRepo.customRecipesSnapshot() }
            assertEquals("$label damaged live custom recipes", 1, recs.size)
            assertEquals("live_keep_me", recs.first().id)
        }

        // Attack A: Zip-Slip traversal entry inside ZIP
        val zipSlipFile = File(workDir, "attack_zipslip.zip")
        ZipOutputStream(FileOutputStream(zipSlipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("../../pwned.txt"))
            zos.write("malicious".toByteArray())
            zos.closeEntry()
        }
        var caughtA = false
        try { engine.restoreBackup(zipSlipFile) } catch (_: IllegalArgumentException) { caughtA = true }
        assertTrue("Zip-Slip attack must be blocked", caughtA)
        assertLiveIntact("Zip-Slip")

        // Attack B: Valid manifest + spoofed non-PNG signature file -> MUST roll back before Phase 2!
        val spoofedSigZip = File(workDir, "attack_spoof_sig.zip")
        val validManifest = JSONObject().apply {
            put("app", OfflineBackupEngine.APP_IDENTIFIER)
            put("schemaVersion", OfflineBackupEngine.SCHEMA_VERSION)
            put("includeSignatures", true)
            put("preferences", JSONObject().apply { put("appLanguage", "KO") })
            put("customRecipes", org.json.JSONArray())
            put("customPipelines", org.json.JSONArray())
        }.toString()
        ZipOutputStream(FileOutputStream(spoofedSigZip)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(validManifest.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("signatures/sig_evil.png"))
            zos.write("THIS_IS_NOT_A_PNG_PAYLOAD_123456".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        var caughtB = false
        try { engine.restoreBackup(spoofedSigZip) } catch (_: IllegalArgumentException) { caughtB = true }
        assertTrue("Spoofed PNG signature must abort transactional restore", caughtB)
        assertLiveIntact("Spoofed PNG")

        // Attack C: Unsupported future schemaVersion = 99
        val futureZip = File(workDir, "attack_future_schema.zip")
        val futureManifest = JSONObject().apply {
            put("app", OfflineBackupEngine.APP_IDENTIFIER)
            put("schemaVersion", 99)
            put("preferences", JSONObject())
        }.toString()
        ZipOutputStream(FileOutputStream(futureZip)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(futureManifest.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        var caughtC = false
        try { engine.restoreBackup(futureZip) } catch (_: IllegalArgumentException) { caughtC = true }
        assertTrue("Future schemaVersion must be rejected", caughtC)
        assertLiveIntact("Future schema")

        // Attack D: Random non-OmniFormat ZIP
        val randomZip = File(workDir, "attack_random.zip")
        ZipOutputStream(FileOutputStream(randomZip)).use { zos ->
            zos.putNextEntry(ZipEntry("readme.txt"))
            zos.write("hello".toByteArray())
            zos.closeEntry()
        }
        var caughtD = false
        try { engine.restoreBackup(randomZip) } catch (_: IllegalArgumentException) { caughtD = true }
        assertTrue("Arbitrary non-OmniFormat ZIP must be rejected", caughtD)
        assertLiveIntact("Random ZIP")

        assertFalse(File(workDir.parentFile, "pwned.txt").exists())
    }
}
