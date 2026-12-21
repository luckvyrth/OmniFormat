package com.omniformat.app

import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.components.formatSizeDeltaBadge
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Track2ProductivityUnitTest {

    @Test
    fun `formatSizeDeltaBadge accurately calculates savings, growth, and zero-edge cases`() {
        val saved = formatSizeDeltaBadge(sourceBytes = 10_000_000L, outputBytes = 2_600_000L)
        assertEquals("-74%" to true, saved)

        val grew = formatSizeDeltaBadge(sourceBytes = 1_000_000L, outputBytes = 1_120_000L)
        assertEquals("+12%" to false, grew)

        assertNull(formatSizeDeltaBadge(0L, 500L))
        assertNull(formatSizeDeltaBadge(500L, 0L))
        assertNull(formatSizeDeltaBadge(1_000_000L, 1_001_000L))

        // Extreme clamping: tiny non-zero output never shows "-100%", huge expansion caps at ">+999%"
        assertEquals("-99%" to true, formatSizeDeltaBadge(10_000_000L, 10_000L))
        assertEquals(">+999%" to false, formatSizeDeltaBadge(1_000L, 15_000_000L))
    }

    @Test
    fun `WeChat image compress recipe preserves JPG target when staging a JPG photo`() {
        val wechat = ConversionRecipe.BUILT_IN_PRESETS.first { it.builtInKey == ConversionRecipe.KEY_WECHAT_IMAGE }
        assertTrue(wechat.imageEditOptions.hasAnyTransform)
        val stagedJpg = listOf(
            com.omniformat.app.domain.model.ImportedFileItem(
                id = "1",
                displayName = "photo.jpg",
                sizeBytes = 2_400_000L,
                sizeFormatted = "2.4 MB",
                format = FileFormat.JPG,
                uriString = "content://test/photo.jpg",
                cachedPath = "/tmp/photo.jpg"
            )
        )
        val targets = wechat.toolId.spec().resolveTargets(
            stagedFiles = stagedJpg,
            allowSameImageFormat = wechat.imageEditOptions.hasAnyTransform
        )
        assertTrue("JPG must stay selectable when image edit transforms are active", FileFormat.JPG in targets)
    }

    @Test
    fun `Built-in recipes target valid workspace formats and have complete 5-language labels`() {
        assertEquals(4, ConversionRecipe.BUILT_IN_PRESETS.size)
        for (recipe in ConversionRecipe.BUILT_IN_PRESETS) {
            assertTrue(recipe.isBuiltIn)
            assertNotNull(recipe.builtInKey)
            val targets = recipe.toolId.spec().resolveTargets(emptyList())
            assertTrue(
                "Recipe ${recipe.id} target ${recipe.targetFormat} not in ${recipe.toolId} targets",
                recipe.targetFormat in targets
            )
            for (lang in AppLanguage.entries) {
                val t2 = stringsForLanguage(lang).track2
                assertTrue(t2.builtInRecipeName(recipe.builtInKey!!).isNotBlank())
                assertTrue(t2.builtInRecipeSubtitle(recipe.builtInKey!!).isNotBlank())
            }
        }
    }

    @Test
    fun `All 5 languages provide complete non-blank Track 2 productivity strings`() {
        for (lang in AppLanguage.entries) {
            val t2 = stringsForLanguage(lang).track2
            assertTrue("${lang.name} recipesSectionTitle", t2.recipesSectionTitle.isNotBlank())
            assertTrue("${lang.name} recipesSaveAction", t2.recipesSaveAction.isNotBlank())
            assertTrue("${lang.name} shortcutQuickImport", t2.shortcutQuickImport.isNotBlank())
            assertTrue("${lang.name} compareDialogTitle", t2.compareDialogTitle.isNotBlank())
            assertTrue("${lang.name} compareBeforeBadge", t2.compareBeforeBadge.isNotBlank())
            assertTrue("${lang.name} compareAfterBadge", t2.compareAfterBadge.isNotBlank())
            assertTrue(t2.recipesSavedBanner("Test").contains("Test"))
            assertTrue(t2.recipesDeletedBanner("Test").contains("Test"))
            assertFalse(t2.compareUnavailable.isBlank())
        }
    }
}
