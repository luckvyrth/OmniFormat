package com.omniformat.app

import androidx.lifecycle.SavedStateHandle
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.domain.model.PdfTaskAction
import com.omniformat.app.domain.model.PdfWatermarkOptions
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStep
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.ui.home.HistoryTaskController
import com.omniformat.app.ui.home.HomeSavedStateBridge
import com.omniformat.app.ui.home.HomeUiState
import com.omniformat.app.ui.home.OmniBackStack
import com.omniformat.app.ui.home.OmniRoute
import com.omniformat.app.ui.home.PipelineFlowController
import com.omniformat.app.ui.home.QuickImportUiState
import com.omniformat.app.ui.home.ToolWorkspaceTaskBuilder
import com.omniformat.app.ui.home.WorkspaceUiState
import com.omniformat.app.ui.theme.stringsForLanguage
import com.omniformat.app.domain.model.AppLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Stage 5-2B unit tests covering secondary-route SavedState persistence, HomeViewModel 850-line
 * budget, cold-start custom pipeline SAF routing, FOSS OCR guards, CAS retry flag resets,
 * sibling cancellation guard, requiresPassword propagation, PDF protect/watermark fields,
 * and OutputNameTemplate expansion-before-truncation ordering.
 */
class V140Stage5StateAndConcurrencyTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate project file '$relativePath' from ${File("").absolutePath}")
    }

    private fun extractFunctionBody(source: String, signaturePrefix: String): String {
        val start = source.indexOf(signaturePrefix)
        assertTrue("Could not find '$signaturePrefix'", start >= 0)
        val openBrace = source.indexOf('{', start)
        assertTrue("Could not find opening '{' for '$signaturePrefix'", openBrace >= 0)
        var depth = 0
        var i = openBrace
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(start, i + 1)
                }
            }
            i++
        }
        error("Unclosed function body for '$signaturePrefix'")
    }

    private fun samplePdf(name: String, path: String = "/cache/$name") = ImportedFileItem(
        id = "id_$name",
        displayName = name,
        format = FileFormat.PDF,
        sizeBytes = 2048L,
        sizeFormatted = "2 KB",
        cachedPath = path
    )

    private fun sampleTask(
        id: String = "t1",
        status: TaskStatus = TaskStatus.QUEUED,
        jobId: String = "job-old",
        progress: Float = 0.45f,
        pdfAction: PdfTaskAction = PdfTaskAction.NONE,
        requiresPassword: Boolean = false
    ) = ConversionTask(
        id = id,
        sourceName = "doc.pdf",
        sourceFormat = FileFormat.PDF,
        targetFormat = FileFormat.PDF,
        quality = QualityPreset.RECOMMENDED,
        fileSizeText = "2 KB",
        progress = progress,
        status = status,
        outputDisplayPath = "Download/OmniFormat/doc.pdf",
        timestampText = "01-02 12:00",
        jobId = jobId,
        pdfAction = pdfAction,
        requiresPassword = requiresPassword
    )

    // ---- 1. HomeViewModel <= 850 lines & secondary-route SavedState sync ----

    @Test
    fun homeViewModel_respects850LineBudgetAndSyncsSecondaryRoutes() {
        val vmFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/HomeViewModel.kt")
        val lineCount = vmFile.readLines(Charsets.UTF_8).size
        assertTrue("HomeViewModel.kt must be <= 850 lines (actual=$lineCount)", lineCount <= 850)

        val src = vmFile.readText(Charsets.UTF_8)
        for (fn in listOf("fun openAbout()", "fun openLicenses()", "fun openAppearance()", "fun popSecondaryRoute()")) {
            val body = extractFunctionBody(src, fn)
            assertTrue("$fn must call updateAndSyncSavedState", body.contains("updateAndSyncSavedState"))
            assertFalse("$fn must not bypass SavedState with _uiState.update", body.contains("_uiState.update"))
        }

        val observePipelinesBody = extractFunctionBody(src, "private fun observePipelines()")
        assertTrue(
            "observePipelines() must await pipelineRepository.awaitLoaded() before collecting",
            observePipelinesBody.indexOf("pipelineRepository.awaitLoaded()") in 0 until observePipelinesBody.indexOf("pipelineRepository.pipelines.collect")
        )

        val selectTabBody = extractFunctionBody(src, "fun selectTab(tab: OmniTab)")
        assertTrue("selectTab must inspect all secondaryRoutes for PipelineEditor", selectTabBody.contains("secondaryRoutes.any { it is OmniRoute.PipelineEditor }"))
        assertTrue("selectTab must inspect all secondaryRoutes for PipelineRunner", selectTabBody.contains("secondaryRoutes.any { it is OmniRoute.PipelineRunner }"))
        assertTrue("selectTab must validate ToolWorkspace route against activeToolWorkspace", selectTabBody.contains("state.workspace.activeToolWorkspace == route.toolId"))
    }

    @Test
    fun homeSavedStateBridge_roundTripsSecondaryRoutesAndPopClearsPersistedKey() {
        val handle = SavedStateHandle()
        for (route in listOf(OmniRoute.About, OmniRoute.Licenses, OmniRoute.Appearance)) {
            val pushed = HomeUiState(
                selectedTab = OmniTab.SETTINGS,
                secondaryRoutes = OmniBackStack.push(emptyList(), route)
            )
            HomeSavedStateBridge.save(handle, pushed)
            assertEquals(listOf(route), HomeSavedStateBridge.restore(handle, HomeUiState()).secondaryRoutes)

            val popped = pushed.copy(secondaryRoutes = OmniBackStack.pop(pushed.secondaryRoutes))
            HomeSavedStateBridge.save(handle, popped)
            assertFalse(handle.contains(HomeSavedStateBridge.KEY_SECONDARY_ROUTE_KIND))
            assertTrue(HomeSavedStateBridge.restore(handle, HomeUiState()).secondaryRoutes.isEmpty())
        }
    }

    // ---- 2. PipelineFlowController & MainActivity cold-start restoration & OCR gate ----

    @Test
    fun pipelineFlowController_preservesUnloadedCustomRouteAndGatesOcr() {
        val ocrPipeline = ConversionPipeline(
            id = "custom_ocr",
            name = "OCR Pipe",
            inputDomain = PipelineInputDomain.IMAGE,
            steps = listOf(
                PipelineStep(kind = PipelineStepKind.OFFLINE_OCR, targetFormat = FileFormat.PDF, ocrScript = OcrScript.CHINESE),
                PipelineStep(kind = PipelineStepKind.PDF_COMPRESS, targetFormat = FileFormat.PDF)
            )
        )
        val nonOcrPipeline = ConversionPipeline.BUILT_IN_PIPELINES.first {
            it.steps.none { step -> step.kind == PipelineStepKind.OFFLINE_OCR }
        }

        // Cold-start custom pipeline route must NOT be pruned before repository finishes loading
        val customHandle = SavedStateHandle()
        HomeSavedStateBridge.save(customHandle, HomeUiState(secondaryRoutes = listOf(OmniRoute.PipelineRunner("custom_42"))))
        val restored = HomeSavedStateBridge.restore(customHandle, HomeUiState())
        assertEquals(listOf(OmniRoute.PipelineRunner("custom_42")), restored.secondaryRoutes)
        assertFalse(PipelineFlowController.shouldRemovePipelineRunnerRoute(matched = null, isLoaded = false, hasOfflineOcr = true))
        assertTrue(PipelineFlowController.shouldRemovePipelineRunnerRoute(matched = null, isLoaded = true, hasOfflineOcr = true))

        // Unified OCR gate behavior on FOSS vs Full
        assertTrue(PipelineFlowController.isBlockedOfflineOcr(ocrPipeline, hasOfflineOcr = false))
        assertFalse(PipelineFlowController.isBlockedOfflineOcr(ocrPipeline, hasOfflineOcr = true))
        assertFalse(PipelineFlowController.isBlockedOfflineOcr(nonOcrPipeline, hasOfflineOcr = false))
        assertTrue(PipelineFlowController.shouldRemovePipelineRunnerRoute(ocrPipeline, isLoaded = true, hasOfflineOcr = false))
        assertFalse(PipelineFlowController.shouldRemovePipelineRunnerRoute(ocrPipeline, isLoaded = true, hasOfflineOcr = true))

        val controllerSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/PipelineFlowController.kt")
            .readText(Charsets.UTF_8)
        for (fn in listOf(
            "fun openPipelineRunner(",
            "fun dismissPipelineRunner()",
            "fun openPipelineBuilder(",
            "fun dismissPipelineBuilder()",
            "fun saveCustomPipeline(",
            "fun deleteCustomPipeline(",
            "fun applyQuickSharePipeline("
        )) {
            assertTrue("$fn must persist SavedState", extractFunctionBody(controllerSrc, fn).contains("onSavedStateChanged()"))
        }

        val quickShareBody = extractFunctionBody(controllerSrc, "fun applyQuickSharePipeline(")
        assertTrue(
            "applyQuickSharePipeline must check isBlockedOfflineOcr before cancelHomeImport()",
            quickShareBody.indexOf("isBlockedOfflineOcr(") in 0 until quickShareBody.indexOf("cancelHomeImport()")
        )

        val stageBody = extractFunctionBody(controllerSrc, "fun stagePipelineUris(")
        assertTrue("stagePipelineUris must wait for pipelineRepository.awaitLoaded()", stageBody.contains("pipelineRepository.awaitLoaded()"))

        val mainActivitySrc = resolveProjectFile("src/main/java/com/omniformat/app/MainActivity.kt")
            .readText(Charsets.UTF_8)
        assertTrue("MainActivity must restore PickerTarget.PIPELINE from savedInstanceState", mainActivitySrc.contains("KEY_PENDING_PICKER_TARGET"))
        assertTrue("MainActivity must recognize restored OmniRoute.PipelineRunner before routing SAF results", mainActivitySrc.contains("it is OmniRoute.PipelineRunner"))
        assertTrue("MainActivity must not fall through to importUris when target == PickerTarget.PIPELINE", mainActivitySrc.contains("target == PickerTarget.PIPELINE -> Unit"))
    }

    // ---- 3. HistoryTaskController CAS reset, sibling guard, requiresPassword, OCR gate ----

    @Test
    fun historyTaskController_guardsCompletedSiblingsAndChecksRequiresPassword() {
        val queuedSibling = sampleTask(id = "s1", status = TaskStatus.QUEUED, jobId = "old", progress = 0.2f)
        val convertingSibling = sampleTask(id = "s2", status = TaskStatus.CONVERTING, jobId = "old", progress = 0.6f)
        val completedSibling = sampleTask(id = "s3", status = TaskStatus.COMPLETED, jobId = "old", progress = 1.0f)
        val failedSibling = sampleTask(id = "s4", status = TaskStatus.FAILED, jobId = "old", progress = 0.3f)

        val updatedQueued = HistoryTaskController.guardSiblingJobUpdate(queuedSibling, "new-job")
        assertEquals("new-job", updatedQueued.jobId)
        assertEquals(0f, updatedQueued.progress, 1e-6f)

        val updatedConverting = HistoryTaskController.guardSiblingJobUpdate(convertingSibling, "new-job")
        assertEquals("new-job", updatedConverting.jobId)
        assertEquals(0f, updatedConverting.progress, 1e-6f)

        val untouchedCompleted = HistoryTaskController.guardSiblingJobUpdate(completedSibling, "new-job")
        assertEquals(completedSibling, untouchedCompleted)

        val untouchedFailed = HistoryTaskController.guardSiblingJobUpdate(failedSibling, "new-job")
        assertEquals(failedSibling, untouchedFailed)

        assertTrue(HistoryTaskController.needsPasswordRequired(sampleTask(requiresPassword = true)))
        assertTrue(HistoryTaskController.needsPasswordRequired(sampleTask(pdfAction = PdfTaskAction.ENCRYPT_PDF)))
        assertTrue(HistoryTaskController.needsPasswordRequired(sampleTask(pdfAction = PdfTaskAction.UNLOCK_PDF)))
        assertFalse(HistoryTaskController.needsPasswordRequired(sampleTask(pdfAction = PdfTaskAction.COMPRESS_PDF, requiresPassword = false)))

        val historySrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/HistoryTaskController.kt")
            .readText(Charsets.UTF_8)
        assertTrue(extractFunctionBody(historySrc, "fun cancelActiveTask(").contains("guardSiblingJobUpdate(it, newJobId)"))
        val retrySingleBody = extractFunctionBody(historySrc, "fun retryFailedTask(")
        assertTrue("retryFailedTask must reset mutable flags inside update lambda", retrySingleBody.contains("queued = false") && retrySingleBody.contains("blockedForPassword = false"))
        assertTrue("retryFailedTask must preserve requiresPassword", retrySingleBody.contains("requiresPassword = current.requiresPassword"))
        assertTrue("retryFailedTask must guard OCR tasks on FOSS", retrySingleBody.contains("AppDistribution.hasOfflineOcr"))

        val retryAllBody = extractFunctionBody(historySrc, "fun retryAllFailedTasks()")
        assertTrue("retryAllFailedTasks must reset queued inside update lambda", retryAllBody.contains("queued = false"))
        assertTrue("retryAllFailedTasks must preserve requiresPassword", retryAllBody.contains("requiresPassword = current.requiresPassword"))
        assertTrue("retryAllFailedTasks must guard OCR tasks on FOSS", retryAllBody.contains("AppDistribution.hasOfflineOcr"))

        assertTrue(extractFunctionBody(historySrc, "fun continueTaskToWorkspace(").contains("AppDistribution.hasOfflineOcr"))
        assertTrue(extractFunctionBody(historySrc, "fun continueTaskToPipeline(").contains("isBlockedOfflineOcr(pipeline)"))
    }

    @Test
    fun casRetryFlagResetPattern_preventsStaleFlagPollution() {
        val state = MutableStateFlow(TaskStatus.FAILED)
        var attempts = 0
        var queued = false
        state.update { current ->
            queued = false
            attempts++
            if (attempts == 1) {
                queued = true // simulated stale branch on first attempt
                TaskStatus.COMPLETED
            } else {
                // Retry observes COMPLETED and leaves queued = false after reset
                current
            }
        }
        assertTrue("First pass should have set queued=true", queued)

        state.update { current ->
            queued = false
            if (current == TaskStatus.FAILED) {
                queued = true
                TaskStatus.QUEUED
            } else {
                current
            }
        }
        assertFalse("Resetting queued at lambda top prevents stale true on retry", queued)
    }

    // ---- 4. ToolWorkspaceController CAS reset, QuickShare OCR guard & Dispatchers.IO ----

    @Test
    fun toolWorkspaceController_resetsCasFlagsGuardsQuickShareOcrAndMovesDiskChecksToIo() {
        val src = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/ToolWorkspaceController.kt")
            .readText(Charsets.UTF_8)

        val mergeBody = extractFunctionBody(src, "private suspend fun mergeToolStagedBatch(")
        assertTrue("mergeToolStagedBatch must reset rejectedIncompatible inside lambda", mergeBody.contains("rejectedIncompatible = false"))
        assertTrue("mergeToolStagedBatch must reset discardedSession inside lambda", mergeBody.contains("discardedSession = false"))

        val quickShareBody = extractFunctionBody(src, "fun openPendingQuickShareInRecipe(")
        val ocrIdx = quickShareBody.indexOf("AppDistribution.hasOfflineOcr")
        val cancelIdx = quickShareBody.indexOf("cancelHomeImport()")
        val closeSheetIdx = quickShareBody.indexOf("showQuickShareSheet = false")
        assertTrue("QuickShare OCR check must precede cancelHomeImport()", ocrIdx in 0 until cancelIdx)
        assertTrue("QuickShare OCR check must precede closing QuickShare overlay", ocrIdx in 0 until closeSheetIdx)

        val selectSigBody = extractFunctionBody(src, "fun selectSavedSignature(")
        assertTrue("selectSavedSignature must check File.exists() on Dispatchers.IO", selectSigBody.contains("withContext(Dispatchers.IO) { File(path).exists() }"))

        val startToolBody = extractFunctionBody(src, "fun startToolWorkspaceConversion()")
        assertTrue("startToolWorkspaceConversion must check signature File.exists() on Dispatchers.IO", startToolBody.contains("withContext(Dispatchers.IO) { File(sigPath).exists() }"))
    }

    // ---- 5. ToolWorkspaceTaskBuilder + ConversionCoordinator + PdfToolbox ----

    @Test
    fun taskBuilder_pdfProtectWritesPdfProtectPasswordAndWatermarkPassesColorArgb() {
        val strings = stringsForLanguage(AppLanguage.EN)
        val pdfFile = samplePdf("contract.pdf")

        // Encrypt PDF
        val encryptTask = ToolWorkspaceTaskBuilder.buildConversionTasks(
            ws = WorkspaceUiState(
                activeToolWorkspace = ToolWorkspaceId.WORKFLOW_PDF_PROTECT,
                toolArchivePassword = "StrongPdfPassword#42",
                toolPdfUnlockMode = false
            ),
            qi = QuickImportUiState(),
            files = listOf(pdfFile),
            target = FileFormat.PDF,
            quality = QualityPreset.RECOMMENDED,
            fromToolWorkspace = true,
            outputSubfolder = "OmniFormat",
            strings = strings
        ).single()
        assertEquals(PdfTaskAction.ENCRYPT_PDF, encryptTask.pdfAction)
        assertEquals("StrongPdfPassword#42", encryptTask.pdfProtectPassword)
        assertEquals("", encryptTask.archivePassword)

        // Unlock PDF
        val unlockTask = ToolWorkspaceTaskBuilder.buildConversionTasks(
            ws = WorkspaceUiState(
                activeToolWorkspace = ToolWorkspaceId.WORKFLOW_PDF_PROTECT,
                toolArchivePassword = "UnlockPassword#99",
                toolPdfUnlockMode = true
            ),
            qi = QuickImportUiState(),
            files = listOf(pdfFile),
            target = FileFormat.PDF,
            quality = QualityPreset.RECOMMENDED,
            fromToolWorkspace = true,
            outputSubfolder = "OmniFormat",
            strings = strings
        ).single()
        assertEquals(PdfTaskAction.UNLOCK_PDF, unlockTask.pdfAction)
        assertEquals("UnlockPassword#99", unlockTask.pdfProtectPassword)
        assertEquals("", unlockTask.archivePassword)

        // Watermark PDF colorArgb propagation
        val customColor = 0xFFE11D48L
        val wmTask = ToolWorkspaceTaskBuilder.buildConversionTasks(
            ws = WorkspaceUiState(
                activeToolWorkspace = ToolWorkspaceId.WORKFLOW_PDF_WATERMARK,
                toolPdfWatermarkOptions = PdfWatermarkOptions(
                    text = "CONFIDENTIAL",
                    opacity = 0.35f,
                    angleDegrees = -45f,
                    fontSizeSp = 30f,
                    tiled = false,
                    colorArgb = customColor
                )
            ),
            qi = QuickImportUiState(),
            files = listOf(pdfFile),
            target = FileFormat.PDF,
            quality = QualityPreset.RECOMMENDED,
            fromToolWorkspace = true,
            outputSubfolder = "OmniFormat",
            strings = strings
        ).single()
        assertEquals(PdfTaskAction.WATERMARK_PDF, wmTask.pdfAction)
        assertEquals(customColor, wmTask.pdfWatermarkColorArgb)

        // ConversionCoordinator compatibility & color forwarding + PdfToolbox backward-compatible default
        val coordinatorSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/ConversionCoordinator.kt")
            .readText(Charsets.UTF_8)
        assertEquals(
            2,
            Regex("""password\s*=\s*task\.pdfProtectPassword\.ifBlank\s*\{\s*task\.archivePassword\s*\}""").findAll(coordinatorSrc).count()
        )
        assertTrue(
            "ConversionCoordinator must forward pdfWatermarkColorArgb to pdfToolbox.watermarkPdf",
            coordinatorSrc.contains("colorArgb = (0xFF000000L or (task.pdfWatermarkColorArgb and 0xFFFFFFL)).toInt()")
        )

        val pdfToolboxSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/PdfToolbox.kt")
            .readText(Charsets.UTF_8)
        val wmFnSig = pdfToolboxSrc.substring(
            pdfToolboxSrc.indexOf("suspend fun watermarkPdf("),
            pdfToolboxSrc.indexOf(") = withContext(Dispatchers.IO)", pdfToolboxSrc.indexOf("suspend fun watermarkPdf("))
        )
        assertTrue("watermarkPdf must add optional colorArgb: Int = 0xFF6B7280.toInt()", wmFnSig.contains("colorArgb: Int = 0xFF6B7280.toInt()"))
        assertTrue("onProgress must remain the trailing parameter for lambda callers", wmFnSig.trimEnd().endsWith("onProgress: (Float) -> Unit"))
    }

    @Test
    fun taskBuilder_expandsOutputNameTemplateBefore80CharTruncationAcrossPdfBranches() {
        val strings = stringsForLanguage(AppLanguage.EN)
        val alpha = samplePdf("alpha.pdf")
        val beta = samplePdf("beta.pdf")
        val longTemplate = "prefix_" + "x".repeat(70) + "_{index}" // length 85; {index} starts at 78!
        assertEquals(85, longTemplate.length)

        val pdfToolCases = listOf(
            ToolWorkspaceId.WORKFLOW_PDF_PROTECT to FileFormat.PDF,
            ToolWorkspaceId.WORKFLOW_PDF_WATERMARK to FileFormat.PDF,
            ToolWorkspaceId.WORKFLOW_PDF_SPLIT to FileFormat.PDF,
            ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE to FileFormat.PNG,
            ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE to FileFormat.PDF,
            ToolWorkspaceId.WORKFLOW_PDF_SIGN to FileFormat.PDF,
            ToolWorkspaceId.WORKFLOW_PDF_MERGE to FileFormat.PDF
        )

        for ((toolId, target) in pdfToolCases) {
            val tasks = ToolWorkspaceTaskBuilder.buildConversionTasks(
                ws = WorkspaceUiState(
                    activeToolWorkspace = toolId,
                    toolCustomOutputName = longTemplate,
                    toolPdfSplitByChunks = false
                ),
                qi = QuickImportUiState(),
                files = listOf(alpha),
                target = target,
                quality = QualityPreset.RECOMMENDED,
                fromToolWorkspace = true,
                outputSubfolder = "OmniFormat",
                strings = strings
            )
            val baseName = tasks.single().outputBaseName
            assertEquals("Expanded base name for $toolId must fit exactly 80 chars", 80, baseName.length)
            assertTrue("Expanded base name for $toolId must end with _01, got '$baseName'", baseName.endsWith("_01"))
            assertFalse("Must not leave broken template token '{' in $toolId: '$baseName'", baseName.contains('{'))
        }

        // Multi-file PDF protect & watermark expand {name}_{index} per item instead of keeping literal tokens
        val multiProtect = ToolWorkspaceTaskBuilder.buildConversionTasks(
            ws = WorkspaceUiState(
                activeToolWorkspace = ToolWorkspaceId.WORKFLOW_PDF_PROTECT,
                toolCustomOutputName = "{name}_{index}",
                toolArchivePassword = "pw"
            ),
            qi = QuickImportUiState(),
            files = listOf(alpha, beta),
            target = FileFormat.PDF,
            quality = QualityPreset.RECOMMENDED,
            fromToolWorkspace = true,
            outputSubfolder = "OmniFormat",
            strings = strings
        )
        assertEquals(listOf("alpha_01", "beta_02"), multiProtect.map { it.outputBaseName })

        val multiWatermark = ToolWorkspaceTaskBuilder.buildConversionTasks(
            ws = WorkspaceUiState(
                activeToolWorkspace = ToolWorkspaceId.WORKFLOW_PDF_WATERMARK,
                toolCustomOutputName = "{name}_{index}"
            ),
            qi = QuickImportUiState(),
            files = listOf(alpha, beta),
            target = FileFormat.PDF,
            quality = QualityPreset.RECOMMENDED,
            fromToolWorkspace = true,
            outputSubfolder = "OmniFormat",
            strings = strings
        )
        assertEquals(listOf("alpha_01", "beta_02"), multiWatermark.map { it.outputBaseName })
    }
}
