package com.omniformat.app

import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.system.OmniQuickImportTileService
import com.omniformat.app.system.OmniQuickWidgetProvider
import com.omniformat.app.system.OmniShortcutManager
import com.omniformat.app.ui.theme.stringsForLanguage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Track2ProductivityInstrumentedTest {

    private val ctx by lazy { InstrumentationRegistry.getInstrumentation().targetContext }

    @Test
    fun t1_recipeRepositorySaveReloadDeleteAndDynamicShortcuts(): Unit = runBlocking {
        val repo = RecipeRepository(ctx)
        val customId = "test_recipe_${System.currentTimeMillis()}"
        val custom = ConversionRecipe(
            id = customId,
            name = "微信高清小图",
            toolId = ToolWorkspaceId.CATEGORY_IMAGE,
            targetFormat = FileFormat.WEBP,
            quality = QualityPreset.FAST_COMPRESS,
            imageEditOptions = ImageEditOptions(
                imageQualityPercent = 80,
                overallScalePercent = 75,
                stripExif = true
            ),
            pdfSplitByChunks = true,
            pdfSplitChunkSize = 4,
            mediaTrimAccurate = true
        )
        repo.saveCustomRecipe(custom)

        // Fresh cold-start repository instance verifies CompletableDeferred readiness gate + disk schema reload
        val coldRepo = RecipeRepository(ctx)
        val reloaded = coldRepo.findByIdAwait(customId)
        assertNotNull("Saved custom recipe must be retrievable on cold start via findByIdAwait", reloaded)
        assertEquals("微信高清小图", reloaded!!.name)
        assertEquals(FileFormat.WEBP, reloaded.targetFormat)
        assertEquals(80, reloaded.imageEditOptions.imageQualityPercent)
        assertTrue(reloaded.imageEditOptions.stripExif)
        assertTrue(reloaded.pdfSplitByChunks)
        assertEquals(4, reloaded.pdfSplitChunkSize)
        assertTrue(reloaded.mediaTrimAccurate)

        // Sync dynamic launcher shortcuts (per-recipe ID avoids pinned shortcut hijacking)
        OmniShortcutManager.syncDynamicShortcuts(
            context = ctx,
            strings = stringsForLanguage(AppLanguage.ZH_CN),
            recipes = coldRepo.recipes.value
        )
        val published = ShortcutManagerCompat.getDynamicShortcuts(ctx)
        assertEquals(4, published.size)
        assertTrue(published.any { it.id == "omni_sc_quick_import" })
        assertTrue(published.any { it.id == "omni_sc_recipe_$customId" && it.shortLabel.toString() == "微信高清小图" })

        repo.deleteCustomRecipe(customId)
        assertTrue(repo.findByIdAwait(customId) == null)
        Unit
    }

    @Test
    fun t2_widgetAndQuickSettingsTileManifestRegistrationAndPrivacyGuards() {
        val pm = ctx.packageManager
        val tileInfo = pm.getServiceInfo(
            ComponentName(ctx, OmniQuickImportTileService::class.java),
            PackageManager.GET_META_DATA
        )
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", tileInfo.permission)

        val widgetInfo = pm.getReceiverInfo(
            ComponentName(ctx, OmniQuickWidgetProvider::class.java),
            PackageManager.GET_META_DATA
        )
        assertNotNull(widgetInfo)

        // Smoke-test widget summary persistence, clear & refresh
        OmniQuickWidgetProvider.recordLatestTaskSummary(ctx, "✓ demo_output.webp")
        OmniQuickWidgetProvider.clearLatestTaskSummary(ctx)

        // Privacy guarantees still intact: allowBackup disabled & 0 datatransport components
        assertEquals(
            "allowBackup must remain disabled",
            0,
            ctx.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP
        )
        val compFlags = PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(compFlags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(ctx.packageName, compFlags)
        }
        val dtServices = pkgInfo.services.orEmpty()
            .mapNotNull { it.name }
            .filter { it.contains("datatransport", ignoreCase = true) }
        val dtReceivers = pkgInfo.receivers.orEmpty()
            .mapNotNull { it.name }
            .filter { it.contains("datatransport", ignoreCase = true) }
        assertTrue("Unexpected datatransport services: $dtServices", dtServices.isEmpty())
        assertTrue("Unexpected datatransport receivers: $dtReceivers", dtReceivers.isEmpty())
    }
}
