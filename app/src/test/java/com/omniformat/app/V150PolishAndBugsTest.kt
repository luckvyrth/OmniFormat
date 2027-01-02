package com.omniformat.app

import androidx.lifecycle.SavedStateHandle
import com.omniformat.app.data.engine.BackupRestoreSummary
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStep
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.PipelineValidator
import com.omniformat.app.ui.home.HomeSavedStateBridge
import com.omniformat.app.ui.home.HomeUiState
import com.omniformat.app.ui.home.OmniRoute
import com.omniformat.app.ui.home.PipelineFlowController
import com.omniformat.app.ui.theme.stringsForLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Targeted regression suite for v1.5.0 user-reported bugs and polish fixes:
 * - Zero-flicker language switching configChanges + explicit network/backup XML
 * - Multi-level SavedState route stack persistence (PipelineRunner -> PipelineEditor, About -> Licenses)
 * - Localized PipelineValidator errors & warnings across all 5 languages
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V150PolishAndBugsTest {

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
    fun manifest_declaresLocaleConfigChangesAndSecurityXmls() {
        val manifest = resolveProjectFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertTrue(
            "MainActivity must declare android:configChanges=\"locale|layoutDirection\" to prevent black-screen flicker on language switch",
            manifest.contains("""android:configChanges="locale|layoutDirection"""")
        )
        assertTrue(manifest.contains("""android:networkSecurityConfig="@xml/network_security_config""""))
        assertTrue(manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))

        val netSec = resolveProjectFile("src/main/res/xml/network_security_config.xml").readText(Charsets.UTF_8)
        assertTrue(netSec.contains("""cleartextTrafficPermitted="false""""))

        val extractRules = resolveProjectFile("src/main/res/xml/data_extraction_rules.xml").readText(Charsets.UTF_8)
        assertTrue(extractRules.contains("<cloud-backup>") && extractRules.contains("<device-transfer>"))
        assertTrue(extractRules.contains("""<exclude domain="file" path="." />"""))
    }

    @Test
    fun savedStateBridge_preservesMultiLevelPipelineAndAboutStacks() {
        val samplePipe = ConversionPipeline(
            id = "custom_yy",
            name = "yy",
            inputDomain = PipelineInputDomain.IMAGE,
            steps = listOf(
                PipelineStep(PipelineStepKind.IMAGE_COMPRESS_KB, targetSizeKb = 200),
                PipelineStep(PipelineStepKind.IMAGE_TO_PDF)
            )
        )
        val handle = SavedStateHandle()
        val stateWithEditor = HomeUiState(
            secondaryRoutes = listOf(
                OmniRoute.PipelineRunner("custom_yy"),
                OmniRoute.PipelineEditor(editingPipelineId = "custom_yy", isForking = false)
            ),
            pipeline = HomeUiState().pipeline.copy(pipelines = listOf(samplePipe))
        )
        HomeSavedStateBridge.save(handle, stateWithEditor)

        val restored = HomeSavedStateBridge.restore(
            handle,
            HomeUiState(pipeline = HomeUiState().pipeline.copy(pipelines = listOf(samplePipe)))
        )
        assertEquals(2, restored.secondaryRoutes.size)
        assertEquals(OmniRoute.PipelineRunner("custom_yy"), restored.secondaryRoutes[0])
        assertEquals(
            OmniRoute.PipelineEditor(editingPipelineId = "custom_yy", isForking = false),
            restored.secondaryRoutes[1]
        )
        assertEquals("custom_yy", restored.pipeline.activePipelineForRun?.id)
        assertEquals("custom_yy", restored.pipeline.editingPipeline?.id)

        val aboutHandle = SavedStateHandle()
        HomeSavedStateBridge.save(
            aboutHandle,
            HomeUiState(secondaryRoutes = listOf(OmniRoute.About, OmniRoute.Licenses))
        )
        val restoredAbout = HomeSavedStateBridge.restore(aboutHandle, HomeUiState())
        assertEquals(listOf(OmniRoute.About, OmniRoute.Licenses), restoredAbout.secondaryRoutes)
    }

    @Test
    fun pipelineValidator_formatsLocalizedErrorsAndWarningsWithoutHanInEnOrKo() {
        val invalidTooShort = ConversionPipeline(
            id = "p_short",
            name = "short",
            inputDomain = PipelineInputDomain.IMAGE,
            steps = listOf(PipelineStep(PipelineStepKind.IMAGE_TO_PDF))
        )
        val errRes = PipelineValidator.validate(invalidTooShort)
        assertFalse(errRes.isValid)
        val errCode = errRes.errorCode
        assertNotNull(errCode)

        val warnPipe = ConversionPipeline(
            id = "p_warn",
            name = "warn",
            inputDomain = PipelineInputDomain.IMAGE,
            steps = listOf(
                PipelineStep(PipelineStepKind.IMAGE_COMPRESS_KB, targetSizeKb = 150),
                PipelineStep(PipelineStepKind.IMAGE_WATERMARK)
            )
        )
        val warnRes = PipelineValidator.validate(warnPipe)
        assertTrue(warnRes.isValid)
        val warnCode = warnRes.warningCode
        assertNotNull(warnCode)

        val hanRegex = Regex("[\\u4e00-\\u9fff\\u3400-\\u4dbf]")
        for (lang in AppLanguage.entries) {
            val s = stringsForLanguage(lang)
            val errMsg = s.formatPipelineValidationError(errCode!!)
            val warnMsg = s.formatPipelineValidationWarning(warnCode!!)
            assertTrue(errMsg.isNotBlank())
            assertTrue(warnMsg.isNotBlank())
            if (lang == AppLanguage.EN || lang == AppLanguage.KO) {
                assertFalse("Unexpected Han in $lang error: $errMsg", hanRegex.containsMatchIn(errMsg))
                assertFalse("Unexpected Han in $lang warning: $warnMsg", hanRegex.containsMatchIn(warnMsg))
            }
        }
    }

    @Test
    fun backupRestoreSummary_recordsTruncationCountsCleanly() {
        val summary = BackupRestoreSummary(
            restoredRecipes = 32,
            restoredPipelines = 32,
            restoredSignatures = 2,
            includedSignatures = true,
            truncatedRecipes = 3,
            truncatedPipelines = 1
        )
        assertEquals(3, summary.truncatedRecipes)
        assertEquals(1, summary.truncatedPipelines)
    }

    @Test
    fun pipelineFlowController_preservesRunnerOnEditDismissAndUsesUniformDeleteStyling() {
        val homeDialogs = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/HomeDialogs.kt").readText(Charsets.UTF_8)
        assertTrue(homeDialogs.contains("text = strings.v120.pipelineDeleteAction"))
        assertTrue(homeDialogs.contains("color = omniColors.dangerInk"))

        val tempRoot = File(System.getProperty("java.io.tmpdir"), "omni_v150_pipe_${System.nanoTime()}").apply { mkdirs() }
        try {
            val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            val prefs = com.omniformat.app.data.preferences.UserPreferencesRepository(context)
            val taskRepo = com.omniformat.app.data.history.TaskRepository(context)
            val pipeRepo = com.omniformat.app.data.history.PipelineRepository(context)
            val uriRepo = com.omniformat.app.data.io.UriCacheRepository(context)
            val workScheduler = com.omniformat.app.work.ConversionWorkScheduler(context, taskRepo, prefs)
            val customPipe = ConversionPipeline(
                id = "custom_yy",
                name = "yy",
                inputDomain = PipelineInputDomain.IMAGE,
                steps = listOf(
                    PipelineStep(PipelineStepKind.IMAGE_COMPRESS_KB, targetSizeKb = 200),
                    PipelineStep(PipelineStepKind.IMAGE_TO_PDF)
                )
            )
            val stateFlow = MutableStateFlow(
                HomeUiState(pipeline = HomeUiState().pipeline.copy(pipelines = listOf(customPipe)))
            )
            val controller = PipelineFlowController(
                uiState = stateFlow,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                pipelineRepository = pipeRepo,
                taskRepository = taskRepo,
                uriCacheRepository = uriRepo,
                userPreferencesRepository = prefs,
                workScheduler = workScheduler,
                pipelineSessionId = AtomicLong(0L),
                cancelHomeImport = {},
                deleteUnreferencedStaged = {},
                showBannerMessage = { _, _ -> },
                newBanner = { _, _, _ -> null },
                strings = { stringsForLanguage(AppLanguage.ZH_CN) },
                currentLanguage = { AppLanguage.ZH_CN },
                onSavedStateChanged = {}
            )

            controller.openPipelineRunner(customPipe)
            assertEquals(listOf(OmniRoute.PipelineRunner("custom_yy")), stateFlow.value.secondaryRoutes)

            controller.openPipelineBuilder(customPipe, fork = false)
            assertEquals(
                listOf(
                    OmniRoute.PipelineRunner("custom_yy"),
                    OmniRoute.PipelineEditor(editingPipelineId = "custom_yy", isForking = false)
                ),
                stateFlow.value.secondaryRoutes
            )

            controller.dismissPipelineBuilder()
            assertEquals(listOf(OmniRoute.PipelineRunner("custom_yy")), stateFlow.value.secondaryRoutes)
            assertEquals("custom_yy", stateFlow.value.pipeline.activePipelineForRun?.id)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
