package com.omniformat.app.system

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.omniformat.app.MainActivity
import com.omniformat.app.R
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.ui.theme.OmniStrings

/**
 * Publishes up to 4 dynamic Android launcher App Shortcuts (long-press OmniFormat icon):
 * 1. Quick Import (opens SAF picker immediately)
 * 2. Offline OCR
 * 3. PDF Watermark
 * 4. Top user custom recipe (or built-in WeChat Image recipe if none saved yet)
 */
object OmniShortcutManager {

    const val ACTION_QUICK_IMPORT = "com.omniformat.app.action.QUICK_IMPORT"
    const val ACTION_OPEN_WORKSPACE = "com.omniformat.app.action.OPEN_WORKSPACE"
    const val ACTION_OPEN_RECIPE = "com.omniformat.app.action.OPEN_RECIPE"
    const val EXTRA_WORKSPACE_ID = "extra_workspace_id"
    const val EXTRA_RECIPE_ID = "extra_recipe_id"

    fun buildQuickImportIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION_QUICK_IMPORT
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    fun buildWorkspaceIntent(context: Context, workspaceId: ToolWorkspaceId): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_WORKSPACE
            putExtra(EXTRA_WORKSPACE_ID, workspaceId.name)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    fun buildRecipeIntent(context: Context, recipeId: String): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_RECIPE
            putExtra(EXTRA_RECIPE_ID, recipeId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    fun syncDynamicShortcuts(
        context: Context,
        strings: OmniStrings,
        recipes: List<ConversionRecipe>
    ) {
        runCatching {
            val icon = IconCompat.createWithResource(context, R.mipmap.ic_launcher)
            val featuredRecipe = recipes.firstOrNull { !it.isBuiltIn }
                ?: recipes.firstOrNull { it.builtInKey == ConversionRecipe.KEY_WECHAT_IMAGE }
                ?: ConversionRecipe.BUILT_IN_PRESETS.first()
            val featuredLabel = if (featuredRecipe.isBuiltIn) {
                strings.track2.builtInRecipeName(featuredRecipe.builtInKey.orEmpty())
            } else {
                featuredRecipe.name
            }.ifBlank { strings.importButton }

            val shortcuts = listOf(
                ShortcutInfoCompat.Builder(context, "omni_sc_quick_import")
                    .setShortLabel(strings.track2.shortcutQuickImport.take(16))
                    .setLongLabel(strings.track2.shortcutQuickImport)
                    .setIcon(icon)
                    .setIntent(buildQuickImportIntent(context))
                    .setRank(0)
                    .build(),
                ShortcutInfoCompat.Builder(context, "omni_sc_ocr")
                    .setShortLabel(strings.ocr.toolWsOcrTitle.take(16))
                    .setLongLabel(strings.ocr.toolWsOcrTitle)
                    .setIcon(icon)
                    .setIntent(buildWorkspaceIntent(context, ToolWorkspaceId.WORKFLOW_OCR))
                    .setRank(1)
                    .build(),
                ShortcutInfoCompat.Builder(context, "omni_sc_watermark")
                    .setShortLabel(strings.track1.toolWsPdfWatermarkTitle.take(16))
                    .setLongLabel(strings.track1.toolWsPdfWatermarkTitle)
                    .setIcon(icon)
                    .setIntent(buildWorkspaceIntent(context, ToolWorkspaceId.WORKFLOW_PDF_WATERMARK))
                    .setRank(2)
                    .build(),
                ShortcutInfoCompat.Builder(context, recipeShortcutId(featuredRecipe.id))
                    .setShortLabel(featuredLabel.take(16))
                    .setLongLabel(featuredLabel.take(36))
                    .setIcon(icon)
                    .setIntent(buildRecipeIntent(context, featuredRecipe.id))
                    .setRank(3)
                    .build()
            )
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        }
    }

    fun disableRecipeShortcut(context: Context, recipeId: String, disabledMessage: String) {
        runCatching {
            ShortcutManagerCompat.disableShortcuts(
                context,
                listOf(recipeShortcutId(recipeId)),
                disabledMessage
            )
        }
    }

    private fun recipeShortcutId(recipeId: String): String = "omni_sc_recipe_$recipeId"
}
