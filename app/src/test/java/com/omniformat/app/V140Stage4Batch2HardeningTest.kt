package com.omniformat.app

import androidx.lifecycle.SavedStateHandle
import com.omniformat.app.data.engine.SafeBitmapDecoder
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.ui.home.HomeSavedStateBridge
import com.omniformat.app.ui.home.HomeUiState
import com.omniformat.app.ui.home.OmniRoute
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class V140Stage4Batch2HardeningTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate project file '$relativePath' from ${File("").absolutePath}")
    }

    @Test
    fun safeBitmapDecoder_computesBoundedSampleSizeForImageBombs() {
        assertEquals(1, SafeBitmapDecoder.computeBoundedSampleSize(1280, 720, maxSidePx = 4096, maxPixels = 16_000_000L))
        val sample = SafeBitmapDecoder.computeBoundedSampleSize(30_000, 30_000, maxSidePx = 4096, maxPixels = 16_000_000L)
        assertTrue("Expected sampleSize >= 8 for 30000x30000 image, got $sample", sample >= 8)
        assertTrue((30_000 / sample) <= 4096)
        assertTrue((30_000L / sample) * (30_000L / sample) <= 16_000_000L)
    }

    @Test
    fun resolveDefaultLanguage_matchesSystemLocaleWithEnglishFallback() {
        assertEquals(AppLanguage.ZH_CN, UserPreferencesRepository.resolveDefaultLanguage(Locale.SIMPLIFIED_CHINESE))
        assertEquals(AppLanguage.ZH_TW, UserPreferencesRepository.resolveDefaultLanguage(Locale.TRADITIONAL_CHINESE))
        assertEquals(AppLanguage.ZH_TW, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("zh-HK")))
        assertEquals(AppLanguage.JA, UserPreferencesRepository.resolveDefaultLanguage(Locale.JAPANESE))
        assertEquals(AppLanguage.KO, UserPreferencesRepository.resolveDefaultLanguage(Locale.KOREAN))
        assertEquals(AppLanguage.EN, UserPreferencesRepository.resolveDefaultLanguage(Locale.US))
        assertEquals(AppLanguage.EN, UserPreferencesRepository.resolveDefaultLanguage(Locale.GERMANY))
    }

    @Test
    fun savedStateBridge_restoresSecondaryRoutesWithoutSensitiveKeys() {
        for (route in listOf(OmniRoute.About, OmniRoute.Appearance, OmniRoute.Licenses)) {
            val handle = SavedStateHandle()
            val state = HomeUiState(secondaryRoutes = listOf(route))
            HomeSavedStateBridge.save(handle, state)
            assertTrue(handle.keys().all { it in HomeSavedStateBridge.ALLOWED_KEYS })
            val restored = HomeSavedStateBridge.restore(handle, HomeUiState())
            assertEquals(listOf(route), restored.secondaryRoutes)
        }

        val nonOcrPipeline = ConversionPipeline.BUILT_IN_PIPELINES.last()
        val runnerRoute = OmniRoute.PipelineRunner(nonOcrPipeline.id)
        val runnerHandle = SavedStateHandle()
        HomeSavedStateBridge.save(runnerHandle, HomeUiState(secondaryRoutes = listOf(runnerRoute)))
        val restoredRunner = HomeSavedStateBridge.restore(runnerHandle, HomeUiState())
        assertEquals(listOf(runnerRoute), restoredRunner.secondaryRoutes)
    }

    @Test
    fun batch2ConfirmationStringsAndUiZeroRoundedCornerShapeHold() {
        for (lang in AppLanguage.entries) {
            val v140 = stringsForLanguage(lang).v140
            assertTrue("confirmClearHistoryTitle blank in $lang", v140.confirmClearHistoryTitle.isNotBlank())
            assertTrue("confirmClearHistoryDesc blank in $lang", v140.confirmClearHistoryDesc.isNotBlank())
            assertTrue("confirmClearCacheTitle blank in $lang", v140.confirmClearCacheTitle.isNotBlank())
            assertTrue("confirmClearCacheDesc blank in $lang", v140.confirmClearCacheDesc.isNotBlank())
        }

        val uiRoot = resolveProjectFile("src/main/java/com/omniformat/app/ui")
        val violations = uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.readText(Charsets.UTF_8).contains("RoundedCornerShape(") }
            .map { it.relativeTo(uiRoot).invariantSeparatorsPath }
            .toList()
        assertTrue("Expected 0 RoundedCornerShape( in ui/, found: $violations", violations.isEmpty())
    }
}
