package com.omniformat.app

import com.omniformat.app.data.engine.OfflineBackupEngine
import com.omniformat.app.data.history.SavedSignatureItem
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.preferences.AppearanceBackupSnapshot
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStep
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.domain.model.ToolWorkspaceId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class V121SecurityBackupUnitTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun sampleTask(
        id: String,
        jobId: String,
        status: TaskStatus,
        archivePassword: String = "zip-secret",
        pdfProtectPassword: String = "pdf-secret"
    ) = ConversionTask(
        id = id,
        sourceName = "$id.pdf",
        sourceFormat = FileFormat.PDF,
        targetFormat = FileFormat.PDF,
        quality = QualityPreset.RECOMMENDED,
        fileSizeText = "12 KB",
        progress = if (status.isActive) 0.1f else 1f,
        status = status,
        outputDisplayPath = "",
        timestampText = "12:00",
        jobId = jobId,
        archivePassword = archivePassword,
        pdfProtectPassword = pdfProtectPassword
    )

    private fun oldPrefsSnapshot() = AppearanceBackupSnapshot(
        appLanguage = AppLanguage.EN,
        themeMode = ThemeMode.DARK,
        dynamicColorEnabled = false,
        accentPreset = AccentPreset.IOS_BLUE,
        colorStyle = ColorStyle.VIVID,
        customAccentEnabled = false,
        customAccentArgb = 0xFF0A84FFL,
        hasSavedCustomAccent = false,
        duotonePreset = DuotonePreset.EBONY_TEA_ROSE,
        lastDuotonePreset = DuotonePreset.EBONY_TEA_ROSE,
        duotoneSwapped = true,
        duotoneSwappedPresets = setOf(DuotonePreset.EBONY_TEA_ROSE),
        liquidGlassLevel = LiquidGlassLevel.STANDARD,
        cornerRadiusDp = 16f,
        tileStyle = TileStyle.STAMP_SLOT,
        sliderStyle = SliderStyle.SEA_WAVE,
        outputSubfolder = "OldFolder",
        hasExplicitCustomAccentArgb = false,
        hasExplicitDuotonePreset = false,
        hasExplicitLastDuotonePreset = false,
        hasExplicitDuotoneSwapped = false,
        hasExplicitDuotoneSwappedPresets = false
    )

    private fun newPrefsSnapshot() = oldPrefsSnapshot().copy(
        appLanguage = AppLanguage.ZH_CN,
        themeMode = ThemeMode.LIGHT,
        dynamicColorEnabled = true,
        customAccentEnabled = true,
        customAccentArgb = 0xFF22AA44L,
        hasSavedCustomAccent = true,
        duotonePreset = null,
        duotoneSwapped = false,
        duotoneSwappedPresets = emptySet(),
        liquidGlassLevel = LiquidGlassLevel.ULTRA,
        cornerRadiusDp = 28f,
        outputSubfolder = "NewFolder",
        hasExplicitCustomAccentArgb = true,
        hasExplicitDuotonePreset = true,
        hasExplicitLastDuotonePreset = true,
        hasExplicitDuotoneSwapped = true,
        hasExplicitDuotoneSwappedPresets = true
    )

    private fun sampleRecipe(id: String, name: String) = ConversionRecipe(
        id = id,
        name = name,
        builtInKey = null,
        toolId = ToolWorkspaceId.WORKFLOW_PDF_PROTECT,
        targetFormat = FileFormat.PDF,
        quality = QualityPreset.RECOMMENDED
    )

    private fun samplePipeline(id: String, name: String) = ConversionPipeline(
        id = id,
        name = name,
        builtInKey = null,
        inputDomain = PipelineInputDomain.PDF,
        steps = listOf(
            PipelineStep(PipelineStepKind.SCRUB_METADATA),
            PipelineStep(PipelineStepKind.PACK_ARCHIVE, FileFormat.ZIP)
        )
    )

    private fun fakePngBytes(tag: Byte): ByteArray = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        tag, tag, tag, tag, 0x01, 0x02, 0x03, 0x04
    )

    private class FakeRestoreStores(
        var prefs: AppearanceBackupSnapshot,
        var recipes: List<ConversionRecipe>,
        var pipelines: List<ConversionPipeline>,
        val liveSigDir: File,
        var applyPrefsResult: (AppearanceBackupSnapshot) -> Boolean = { true },
        var onReplaceRecipes: (callIndex: Int) -> Unit = {},
        var onReplacePipelines: (callIndex: Int) -> Unit = {},
        var onReplaceSignatures: (callIndex: Int) -> Unit = {}
    ) : OfflineBackupEngine.RestoreTransactionStores {
        val log = mutableListOf<String>()
        private var recipeCalls = 0
        private var pipelineCalls = 0
        private var sigCalls = 0

        override suspend fun capturePrefs(): AppearanceBackupSnapshot {
            log += "capturePrefs"
            return prefs
        }

        override suspend fun applyPrefs(snapshot: AppearanceBackupSnapshot): Boolean {
            log += "applyPrefs(${snapshot.outputSubfolder})"
            val ok = applyPrefsResult(snapshot)
            if (ok) prefs = snapshot
            return ok
        }

        override suspend fun captureRecipes(): List<ConversionRecipe> {
            log += "captureRecipes"
            return recipes
        }

        override suspend fun replaceRecipes(recipes: List<ConversionRecipe>) {
            val call = ++recipeCalls
            log += "replaceRecipes($call:${recipes.joinToString { it.id }})"
            onReplaceRecipes(call)
            this.recipes = recipes
        }

        override suspend fun capturePipelines(): List<ConversionPipeline> {
            log += "capturePipelines"
            return pipelines
        }

        override suspend fun replacePipelines(pipelines: List<ConversionPipeline>) {
            val call = ++pipelineCalls
            log += "replacePipelines($call:${pipelines.joinToString { it.id }})"
            onReplacePipelines(call)
            this.pipelines = pipelines
        }

        override suspend fun captureSignatures(): List<SavedSignatureItem> {
            log += "captureSignatures"
            return liveSigDir.listFiles()
                ?.filter { it.isFile && it.extension == "png" }
                ?.sortedBy { it.name }
                ?.map { SavedSignatureItem(it.nameWithoutExtension, it.absolutePath, it.lastModified()) }
                .orEmpty()
        }

        override suspend fun replaceSignatures(signatures: List<Pair<String, File>>): Int {
            val call = ++sigCalls
            log += "replaceSignatures($call:${signatures.joinToString { it.first }})"
            // Simulate partial overwrite before potential injected failure.
            if (call == 1) {
                liveSigDir.listFiles()?.forEach { it.delete() }
                signatures.firstOrNull()?.let { (id, src) ->
                    src.copyTo(File(liveSigDir, "$id.png"), overwrite = true)
                }
            }
            onReplaceSignatures(call)
            val written = mutableSetOf<String>()
            signatures.forEach { (id, src) ->
                val dst = File(liveSigDir, "$id.png")
                src.copyTo(dst, overwrite = true)
                written += dst.name
            }
            liveSigDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name !in written) f.delete()
            }
            return written.size
        }

        fun sigContentsByName(): Map<String, ByteArray> =
            liveSigDir.listFiles()
                ?.filter { it.isFile }
                ?.sortedBy { it.name }
                ?.associate { it.name to it.readBytes() }
                .orEmpty()
    }

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate '$relativePath' from ${File("").absolutePath}")
    }

    @Test
    fun failOrphans_clearsBothArchiveAndPdfProtectPasswords() {
        val orphanQueued = sampleTask("orphan_q", "dead-1", TaskStatus.QUEUED)
        val orphanRunning = sampleTask("orphan_r", "dead-2", TaskStatus.CONVERTING)
        val aliveActive = sampleTask("alive", "live-1", TaskStatus.CONVERTING)
        val skippedByCandidate = sampleTask("skipped", "dead-3", TaskStatus.QUEUED)
        val staleCompleted = sampleTask("done", "dead-4", TaskStatus.COMPLETED)
        val staleFailed = sampleTask("fail", "dead-5", TaskStatus.FAILED)

        val result = TaskRepository.applyFailOrphans(
            list = listOf(orphanQueued, orphanRunning, aliveActive, skippedByCandidate, staleCompleted, staleFailed),
            aliveJobIds = setOf("live-1"),
            reason = "Orphaned",
            timestamp = "13:40",
            candidateIds = setOf("orphan_q", "orphan_r", "alive", "done", "fail")
        ).associateBy { it.id }

        listOf("orphan_q", "orphan_r").forEach { id ->
            val task = result.getValue(id)
            assertEquals(TaskStatus.FAILED, task.status)
            assertEquals("Orphaned", task.errorMessage)
            assertEquals("13:40", task.timestampText)
            assertEquals("archivePassword must be cleared for $id", "", task.archivePassword)
            assertEquals("pdfProtectPassword must be cleared for $id", "", task.pdfProtectPassword)
        }

        val alive = result.getValue("alive")
        assertEquals(TaskStatus.CONVERTING, alive.status)
        assertEquals("zip-secret", alive.archivePassword)
        assertEquals("pdf-secret", alive.pdfProtectPassword)

        val skipped = result.getValue("skipped")
        assertEquals(TaskStatus.QUEUED, skipped.status)
        assertEquals("zip-secret", skipped.archivePassword)
        assertEquals("pdf-secret", skipped.pdfProtectPassword)

        listOf("done", "fail").forEach { id ->
            val inactive = result.getValue(id)
            assertEquals("", inactive.archivePassword)
            assertEquals("", inactive.pdfProtectPassword)
        }
    }

    @Test
    fun scrubInactiveTaskPasswords_clearsOnlyInactiveTasks() {
        val active = sampleTask("a", "j1", TaskStatus.CONVERTING)
        assertEquals("zip-secret", TaskRepository.scrubInactiveTaskPasswords(active).archivePassword)
        assertEquals("pdf-secret", TaskRepository.scrubInactiveTaskPasswords(active).pdfProtectPassword)

        val completed = sampleTask("c", "j2", TaskStatus.COMPLETED)
        val scrubbedCompleted = TaskRepository.scrubInactiveTaskPasswords(completed)
        assertEquals("", scrubbedCompleted.archivePassword)
        assertEquals("", scrubbedCompleted.pdfProtectPassword)

        val failed = sampleTask("f", "j3", TaskStatus.FAILED)
        val scrubbedFailed = TaskRepository.scrubInactiveTaskPasswords(failed)
        assertEquals("", scrubbedFailed.archivePassword)
        assertEquals("", scrubbedFailed.pdfProtectPassword)
    }

    @Test
    fun restoreTransaction_signatureWriteIOException_rollsBackAllFourStoresInReverseOrder() = runBlocking {
        val liveSigDir = tmp.newFolder("live_sigs")
        val incomingDir = tmp.newFolder("incoming_sigs")
        val rollbackDir = tmp.newFolder("rollback_sigs")

        val oldSig1Bytes = fakePngBytes(0x11)
        val oldSig2Bytes = fakePngBytes(0x22)
        File(liveSigDir, "sig_old_1.png").writeBytes(oldSig1Bytes)
        File(liveSigDir, "sig_old_2.png").writeBytes(oldSig2Bytes)

        val newSig1 = File(incomingDir, "sig_new_1.png").apply { writeBytes(fakePngBytes(0x33)) }
        val newSig2 = File(incomingDir, "sig_new_2.png").apply { writeBytes(fakePngBytes(0x44)) }

        val oldPrefs = oldPrefsSnapshot()
        val newPrefs = newPrefsSnapshot()
        val oldRecipes = listOf(sampleRecipe("rec_old", "Old Recipe"))
        val newRecipes = listOf(sampleRecipe("rec_new", "New Recipe"))
        val oldPipelines = listOf(samplePipeline("pipe_old", "Old Flow"))
        val newPipelines = listOf(samplePipeline("pipe_new", "New Flow"))

        val stores = FakeRestoreStores(
            prefs = oldPrefs,
            recipes = oldRecipes,
            pipelines = oldPipelines,
            liveSigDir = liveSigDir,
            onReplaceSignatures = { call ->
                if (call == 1) throw IOException("Injected disk full while writing signature")
            }
        )

        try {
            OfflineBackupEngine.commitRestoreWithRollback(
                stores = stores,
                buildTargetPrefs = { newPrefs },
                parsedRecipes = newRecipes,
                parsedPipelines = newPipelines,
                includeSignatures = true,
                validatedSignatures = listOf("sig_new_1" to newSig1, "sig_new_2" to newSig2),
                rollbackDir = rollbackDir
            )
            fail("Expected IOException to propagate")
        } catch (ex: IOException) {
            assertEquals("Injected disk full while writing signature", ex.message)
        }

        assertEquals(oldPrefs, stores.prefs)
        assertEquals(oldRecipes, stores.recipes)
        assertEquals(oldPipelines, stores.pipelines)

        val sigMap = stores.sigContentsByName()
        assertEquals(setOf("sig_old_1.png", "sig_old_2.png"), sigMap.keys)
        assertArrayEquals(oldSig1Bytes, sigMap["sig_old_1.png"])
        assertArrayEquals(oldSig2Bytes, sigMap["sig_old_2.png"])

        assertEquals(
            listOf(
                "capturePrefs",
                "captureRecipes",
                "capturePipelines",
                "captureSignatures",
                "applyPrefs(NewFolder)",
                "replaceRecipes(1:rec_new)",
                "replacePipelines(1:pipe_new)",
                "replaceSignatures(1:sig_new_1, sig_new_2)",
                "replaceSignatures(2:sig_old_1, sig_old_2)",
                "replacePipelines(2:pipe_old)",
                "replaceRecipes(2:rec_old)",
                "applyPrefs(OldFolder)"
            ),
            stores.log
        )
    }

    @Test
    fun restoreTransaction_emptyOldSignatures_removesPartialNewSignatureOnIOException() = runBlocking {
        val liveSigDir = tmp.newFolder("empty_live_sigs")
        val incomingDir = tmp.newFolder("empty_incoming_sigs")
        val rollbackDir = tmp.newFolder("empty_rollback_sigs")
        val newSig = File(incomingDir, "sig_new.png").apply { writeBytes(fakePngBytes(0x55)) }

        val oldPrefs = oldPrefsSnapshot()
        val stores = FakeRestoreStores(
            prefs = oldPrefs,
            recipes = listOf(sampleRecipe("rec_old", "Old")),
            pipelines = listOf(samplePipeline("pipe_old", "Old")),
            liveSigDir = liveSigDir,
            onReplaceSignatures = { call ->
                if (call == 1) throw IOException("Disk full")
            }
        )

        try {
            OfflineBackupEngine.commitRestoreWithRollback(
                stores = stores,
                buildTargetPrefs = { newPrefsSnapshot() },
                parsedRecipes = listOf(sampleRecipe("rec_new", "New")),
                parsedPipelines = listOf(samplePipeline("pipe_new", "New")),
                includeSignatures = true,
                validatedSignatures = listOf("sig_new" to newSig),
                rollbackDir = rollbackDir
            )
            fail("Expected IOException")
        } catch (_: IOException) {
            // Expected
        }

        assertEquals(oldPrefs, stores.prefs)
        assertTrue("Partial signature file must be removed on rollback", stores.sigContentsByName().isEmpty())
    }

    @Test
    fun restoreTransaction_pipelineFailureAndPrefsFailure_preservePriorStores() = runBlocking {
        val liveSigDir = tmp.newFolder("pipe_live_sigs")
        val oldPrefs = oldPrefsSnapshot()
        val oldRecipes = listOf(sampleRecipe("rec_old", "Old"))
        val oldPipelines = listOf(samplePipeline("pipe_old", "Old"))

        val pipelineFailStores = FakeRestoreStores(
            prefs = oldPrefs,
            recipes = oldRecipes,
            pipelines = oldPipelines,
            liveSigDir = liveSigDir,
            onReplacePipelines = { call ->
                if (call == 1) throw IOException("Pipeline write error")
            }
        )

        try {
            OfflineBackupEngine.commitRestoreWithRollback(
                stores = pipelineFailStores,
                buildTargetPrefs = { newPrefsSnapshot() },
                parsedRecipes = listOf(sampleRecipe("rec_new", "New")),
                parsedPipelines = listOf(samplePipeline("pipe_new", "New")),
                includeSignatures = false,
                validatedSignatures = emptyList(),
                rollbackDir = null
            )
            fail("Expected IOException")
        } catch (ex: IOException) {
            assertEquals("Pipeline write error", ex.message)
        }

        assertEquals(oldPrefs, pipelineFailStores.prefs)
        assertEquals(oldRecipes, pipelineFailStores.recipes)
        assertEquals(oldPipelines, pipelineFailStores.pipelines)
        assertFalse(pipelineFailStores.log.any { it.contains("Signatures") })

        val prefsFailStores = FakeRestoreStores(
            prefs = oldPrefs,
            recipes = oldRecipes,
            pipelines = oldPipelines,
            liveSigDir = liveSigDir,
            applyPrefsResult = { target -> target.outputSubfolder != "NewFolder" }
        )

        try {
            OfflineBackupEngine.commitRestoreWithRollback(
                stores = prefsFailStores,
                buildTargetPrefs = { newPrefsSnapshot() },
                parsedRecipes = listOf(sampleRecipe("rec_new", "New")),
                parsedPipelines = listOf(samplePipeline("pipe_new", "New")),
                includeSignatures = false,
                validatedSignatures = emptyList(),
                rollbackDir = null
            )
            fail("Expected IOException when prefs commit returns false")
        } catch (_: IOException) {
            // Expected
        }
        assertEquals(oldPrefs, prefsFailStores.prefs)
        assertFalse(prefsFailStores.log.any { it.startsWith("replaceRecipes") })
    }

    @Test
    fun restoreTransaction_rollbackErrorIsSuppressedAndCancellationStillRollsBack() = runBlocking {
        val liveSigDir = tmp.newFolder("cancel_live_sigs")
        val incomingDir = tmp.newFolder("cancel_incoming_sigs")
        val rollbackDir = tmp.newFolder("cancel_rollback_sigs")
        val oldSigBytes = fakePngBytes(0x77)
        File(liveSigDir, "sig_old.png").writeBytes(oldSigBytes)
        val newSig = File(incomingDir, "sig_new.png").apply { writeBytes(fakePngBytes(0x88.toByte())) }

        val oldPrefs = oldPrefsSnapshot()
        val oldRecipes = listOf(sampleRecipe("rec_old", "Old"))
        val oldPipelines = listOf(samplePipeline("pipe_old", "Old"))

        val suppressedStores = FakeRestoreStores(
            prefs = oldPrefs,
            recipes = oldRecipes,
            pipelines = oldPipelines,
            liveSigDir = liveSigDir,
            onReplaceSignatures = { call ->
                if (call == 1) throw IOException("Root signature failure")
            },
            onReplacePipelines = { call ->
                if (call == 2) throw IOException("Secondary rollback failure")
            }
        )

        try {
            OfflineBackupEngine.commitRestoreWithRollback(
                stores = suppressedStores,
                buildTargetPrefs = { newPrefsSnapshot() },
                parsedRecipes = listOf(sampleRecipe("rec_new", "New")),
                parsedPipelines = listOf(samplePipeline("pipe_new", "New")),
                includeSignatures = true,
                validatedSignatures = listOf("sig_new" to newSig),
                rollbackDir = rollbackDir
            )
            fail("Expected root IOException")
        } catch (ex: IOException) {
            assertEquals("Root signature failure", ex.message)
            assertEquals(1, ex.suppressed.size)
            assertEquals("Secondary rollback failure", ex.suppressed[0].message)
        }
        assertEquals(oldPrefs, suppressedStores.prefs)
        assertEquals(oldRecipes, suppressedStores.recipes)
        assertArrayEquals(oldSigBytes, suppressedStores.sigContentsByName()["sig_old.png"])

        val cancelRollbackDir = tmp.newFolder("cancel_rollback_sigs_2")
        val cancelStores = FakeRestoreStores(
            prefs = oldPrefs,
            recipes = oldRecipes,
            pipelines = oldPipelines,
            liveSigDir = liveSigDir,
            onReplaceSignatures = { call ->
                if (call == 1) throw CancellationException("Cancelled mid-restore")
            }
        )

        try {
            OfflineBackupEngine.commitRestoreWithRollback(
                stores = cancelStores,
                buildTargetPrefs = { newPrefsSnapshot() },
                parsedRecipes = listOf(sampleRecipe("rec_new", "New")),
                parsedPipelines = listOf(samplePipeline("pipe_new", "New")),
                includeSignatures = true,
                validatedSignatures = listOf("sig_new" to newSig),
                rollbackDir = cancelRollbackDir
            )
            fail("Expected CancellationException")
        } catch (_: CancellationException) {
            // Expected
        }
        assertEquals(oldPrefs, cancelStores.prefs)
        assertEquals(oldRecipes, cancelStores.recipes)
        assertEquals(oldPipelines, cancelStores.pipelines)
        assertArrayEquals(oldSigBytes, cancelStores.sigContentsByName()["sig_old.png"])
    }

    @Test
    fun mergeDuotonePreferences_noneWithoutSwappedPresets_resetsDuotoneSwappedToFalse() {
        val base = oldPrefsSnapshot().copy(
            duotonePreset = DuotonePreset.EBONY_TEA_ROSE,
            lastDuotonePreset = DuotonePreset.EBONY_TEA_ROSE,
            duotoneSwapped = true,
            duotoneSwappedPresets = setOf(DuotonePreset.EBONY_TEA_ROSE),
            hasExplicitDuotonePreset = false,
            hasExplicitDuotoneSwapped = false,
            hasExplicitDuotoneSwappedPresets = false
        )

        val mergedNone = OfflineBackupEngine.mergeDuotonePreferences(
            base = base,
            rawDuotone = "NONE",
            rawLastDuotone = "",
            swappedPresetNames = null
        )
        assertNull(mergedNone.duotonePreset)
        assertFalse("duotoneSwapped must reset to false when switching to NONE without swappedPresets", mergedNone.duotoneSwapped)
        assertTrue(mergedNone.hasExplicitDuotonePreset)
        assertTrue(mergedNone.hasExplicitDuotoneSwapped)
        assertFalse(mergedNone.hasExplicitDuotoneSwappedPresets)
        assertEquals(setOf(DuotonePreset.EBONY_TEA_ROSE), mergedNone.duotoneSwappedPresets)

        val mergedOtherPreset = OfflineBackupEngine.mergeDuotonePreferences(
            base = base,
            rawDuotone = DuotonePreset.MIDNIGHT_WATERFALL.name,
            rawLastDuotone = "",
            swappedPresetNames = null
        )
        assertEquals(DuotonePreset.MIDNIGHT_WATERFALL, mergedOtherPreset.duotonePreset)
        assertEquals(DuotonePreset.MIDNIGHT_WATERFALL, mergedOtherPreset.lastDuotonePreset)
        assertFalse(
            "duotoneSwapped must recompute against active preset when switching preset without swappedPresets",
            mergedOtherPreset.duotoneSwapped
        )
        assertTrue(mergedOtherPreset.hasExplicitDuotoneSwapped)

        val mergedPreviouslySwappedPreset = OfflineBackupEngine.mergeDuotonePreferences(
            base = base.copy(
                duotoneSwapped = false,
                duotoneSwappedPresets = setOf(DuotonePreset.EBONY_TEA_ROSE, DuotonePreset.SEA_SALT_COCOA)
            ),
            rawDuotone = DuotonePreset.SEA_SALT_COCOA.name,
            rawLastDuotone = "",
            swappedPresetNames = null
        )
        assertEquals(DuotonePreset.SEA_SALT_COCOA, mergedPreviouslySwappedPreset.duotonePreset)
        assertTrue(mergedPreviouslySwappedPreset.duotoneSwapped)
        assertTrue(mergedPreviouslySwappedPreset.hasExplicitDuotoneSwapped)

        val mergedNoDuotoneOrSwapped = OfflineBackupEngine.mergeDuotonePreferences(
            base = base,
            rawDuotone = "",
            rawLastDuotone = "",
            swappedPresetNames = null
        )
        assertEquals(DuotonePreset.EBONY_TEA_ROSE, mergedNoDuotoneOrSwapped.duotonePreset)
        assertTrue(mergedNoDuotoneOrSwapped.duotoneSwapped)
        assertFalse(mergedNoDuotoneOrSwapped.hasExplicitDuotoneSwapped)

        val mergedExplicitSwappedOnly = OfflineBackupEngine.mergeDuotonePreferences(
            base = base,
            rawDuotone = "",
            rawLastDuotone = "",
            swappedPresetNames = emptyList()
        )
        assertEquals(DuotonePreset.EBONY_TEA_ROSE, mergedExplicitSwappedOnly.duotonePreset)
        assertFalse(mergedExplicitSwappedOnly.duotoneSwapped)
        assertTrue(mergedExplicitSwappedOnly.hasExplicitDuotoneSwapped)
        assertTrue(mergedExplicitSwappedOnly.hasExplicitDuotoneSwappedPresets)
    }

    @Test
    fun staticGuardrails_atomicCommitCleanupAndPasswordVisibilityToggle() {
        val prefsSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/preferences/UserPreferencesRepository.kt")
            .readText(Charsets.UTF_8)
        val restoreFnBody = prefsSrc.substringAfter("fun restoreBackupSnapshot(").substringBefore("companion object")
        assertTrue("restoreBackupSnapshot must use synchronous .commit()", restoreFnBody.contains("return editor.commit()"))
        assertFalse("restoreBackupSnapshot must not use async .apply()", restoreFnBody.contains(".apply()"))

        val engineSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/OfflineBackupEngine.kt")
            .readText(Charsets.UTF_8)
        assertTrue(engineSrc.contains("isolateDir.deleteRecursively()"))
        assertTrue(engineSrc.contains("rollbackDir?.deleteRecursively()"))

        val sheetSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/OfflineBackupSheet.kt")
            .readText(Charsets.UTF_8)
        assertTrue(sheetSrc.contains("OmniUiIcons.Visibility"))
        assertTrue(sheetSrc.contains("OmniUiIcons.VisibilityOff"))
        assertTrue(sheetSrc.contains("includeSignatures && passwordDraft.isEmpty()"))
        assertFalse(sheetSrc.contains("var passwordVisible by remember { mutableStateOf(true) }"))
        assertEquals(
            "Both export sheet and password dialog must clear password drafts on dispose",
            2,
            Regex("""DisposableEffect\(Unit\)""").findAll(sheetSrc).count()
        )
        assertTrue(sheetSrc.contains("onDispose { passwordDraft = \"\" }"))
        assertTrue(sheetSrc.contains("onDispose { password = \"\" }"))
        assertEquals(
            "Both password toggle icons must use onPrimaryContainer in duotone theme",
            2,
            Regex("""if \(omniColors\.isDuotoneTheme\)\s*\{\s*MaterialTheme\.colorScheme\.onPrimaryContainer""").findAll(sheetSrc).count()
        )
    }
}
