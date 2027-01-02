package com.omniformat.app

import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ToolCapability
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.theme.stringsForLanguage
import com.omniformat.app.ui.tools.ToolOptionsSlot
import com.omniformat.app.ui.tools.ToolUiRegistry
import com.omniformat.app.ui.tools.ToolboxGroupId
import com.omniformat.app.ui.tools.domainCategory
import com.omniformat.app.ui.tools.icon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V140ToolRegistryTest {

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
    fun all37ToolWorkspacesAreRegisteredOnceWithUniqueOmniBrandIcons() {
        val expectedIds = ToolWorkspaceId.entries
        assertEquals(38, expectedIds.size)
        assertEquals(expectedIds.size, ToolUiRegistry.all.size)
        assertEquals(expectedIds.toSet(), ToolUiRegistry.all.map { it.id }.toSet())

        val seenIconNames = mutableSetOf<String>()
        for (id in expectedIds) {
            val descriptor = ToolUiRegistry.descriptorFor(id)
            val icon = ToolUiRegistry.iconFor(id)

            assertEquals(id, descriptor.id)
            assertEquals(descriptor.icon, icon)
            assertTrue("Icon '${icon.name}' for $id must start with Omni", icon.name.startsWith("Omni"))
            assertTrue("Icon '${icon.name}' for $id must have draw nodes", icon.root.size > 0)
            assertTrue("Icon '${icon.name}' for $id must be unique across registry", seenIconNames.add(icon.name))

            // Wave 1 parity checks against legacy extension functions still in ToolWorkspaceScreen.kt
            assertEquals("Icon parity mismatch for $id", id.icon().name, icon.name)
            assertEquals(
                "Domain category parity mismatch for $id",
                id.domainCategory(),
                ToolUiRegistry.domainCategoryFor(id)
            )
            assertEquals(descriptor.group, ToolUiRegistry.groupFor(id))
        }
    }

    @Test
    fun allFiveLanguagesHaveNonBlankTitlesAndDescriptions() {
        for (lang in AppLanguage.entries) {
            val strings = stringsForLanguage(lang)
            for (id in ToolWorkspaceId.entries) {
                val title = ToolUiRegistry.title(id, strings)
                val desc = ToolUiRegistry.description(id, strings)
                assertTrue("Blank title for $id in $lang", title.isNotBlank())
                assertTrue("Blank description for $id in $lang", desc.isNotBlank())
            }
        }
    }

    @Test
    fun toolboxGroupsPartitionAll37EntriesCleanlyAndRecipeGroupsNeverTargetFormats() {
        val categories = ToolUiRegistry.categoryDescriptors()
        assertEquals(8, categories.size)
        assertTrue(categories.all { it.group == ToolboxGroupId.FORMATS })
        assertTrue(categories.all { it.id.name.startsWith("CATEGORY_") })
        assertTrue(categories.all { it.searchKeywords.isNotBlank() })

        assertEquals(
            listOf(ToolboxGroupId.MEDIA, ToolboxGroupId.IMAGE, ToolboxGroupId.PDF_DOC, ToolboxGroupId.UTILITY),
            ToolUiRegistry.workflowGroups
        )
        assertEquals(8, ToolUiRegistry.workflowDescriptors(ToolboxGroupId.MEDIA).size)
        assertEquals(7, ToolUiRegistry.workflowDescriptors(ToolboxGroupId.IMAGE).size)
        assertEquals(9, ToolUiRegistry.workflowDescriptors(ToolboxGroupId.PDF_DOC).size)
        assertEquals(6, ToolUiRegistry.workflowDescriptors(ToolboxGroupId.UTILITY).size)

        val partitionedIds = categories.map { it.id } +
            ToolUiRegistry.workflowGroups.flatMap { group ->
                ToolUiRegistry.workflowDescriptors(group).map { it.id }
            }
        assertEquals(ToolWorkspaceId.entries.size, partitionedIds.size)
        assertEquals(ToolWorkspaceId.entries.toSet(), partitionedIds.toSet())

        for (id in ToolWorkspaceId.entries) {
            val recipeGroup = ToolUiRegistry.recipeGroupFor(id)
            assertNotEquals("Recipe group for $id must map to a workflow tab", ToolboxGroupId.FORMATS, recipeGroup)
            assertTrue(recipeGroup in ToolUiRegistry.workflowGroups)
        }
    }

    @Test
    fun capabilitiesOptionsSlotsAndLosslessFlagsStayAligned() {
        val expectedLossless = setOf(
            ToolWorkspaceId.WORKFLOW_PDF_MERGE,
            ToolWorkspaceId.WORKFLOW_PDF_SPLIT,
            ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE,
            ToolWorkspaceId.WORKFLOW_PDF_PROTECT,
            ToolWorkspaceId.WORKFLOW_PDF_WATERMARK,
            ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER,
            ToolWorkspaceId.WORKFLOW_PDF_SIGN,
            ToolWorkspaceId.WORKFLOW_STRIP_EXIF,
            ToolWorkspaceId.WORKFLOW_VIDEO_MUTE,
            ToolWorkspaceId.WORKFLOW_LIVE_PHOTO,
            ToolWorkspaceId.WORKFLOW_QR_BARCODE
        )
        val actualLossless = ToolUiRegistry.all.filter { it.isInherentlyLossless }.map { it.id }.toSet()
        assertEquals(expectedLossless, actualLossless)

        val expectedSlotByCapability = mapOf(
            ToolCapability.IMAGE_EDIT_OPTIONS to ToolOptionsSlot.IMAGE_EDIT,
            ToolCapability.STITCH_IMAGE to ToolOptionsSlot.STITCH_IMAGE,
            ToolCapability.IMAGE_WATERMARK to ToolOptionsSlot.IMAGE_WATERMARK,
            ToolCapability.IMAGE_GRID to ToolOptionsSlot.IMAGE_GRID,
            ToolCapability.PDF_SPLIT to ToolOptionsSlot.PDF_SPLIT,
            ToolCapability.PDF_ORGANIZE to ToolOptionsSlot.PDF_ORGANIZE,
            ToolCapability.PDF_PROTECT to ToolOptionsSlot.PDF_PROTECT,
            ToolCapability.PDF_WATERMARK to ToolOptionsSlot.PDF_WATERMARK,
            ToolCapability.PDF_PAGE_NUMBER to ToolOptionsSlot.PDF_PAGE_NUMBER,
            ToolCapability.PDF_SIGN to ToolOptionsSlot.PDF_SIGN,
            ToolCapability.OCR to ToolOptionsSlot.OCR,
            ToolCapability.SCAN_ENHANCE to ToolOptionsSlot.SCAN_ENHANCE,
            ToolCapability.A4_LAYOUT to ToolOptionsSlot.A4_LAYOUT,
            ToolCapability.PRIVACY_REDACT to ToolOptionsSlot.PRIVACY_REDACT,
            ToolCapability.METADATA_SCRUB to ToolOptionsSlot.METADATA_SCRUB,
            ToolCapability.MEDIA_TRIM to ToolOptionsSlot.MEDIA_TRIM,
            ToolCapability.MEDIA_CONCAT to ToolOptionsSlot.MEDIA_CONCAT,
            ToolCapability.VIDEO_SUBTITLE to ToolOptionsSlot.VIDEO_SUBTITLE,
            ToolCapability.ARCHIVE_EXTRACT to ToolOptionsSlot.ARCHIVE_EXTRACT,
            ToolCapability.VIDEO_FRAMES to ToolOptionsSlot.VIDEO_FRAMES,
            ToolCapability.QR_BARCODE to ToolOptionsSlot.QR_BARCODE
        )

        for (id in ToolWorkspaceId.entries) {
            val spec = id.spec()
            val descriptor = ToolUiRegistry.descriptorFor(id)
            for ((cap, slot) in expectedSlotByCapability) {
                if (spec.has(cap)) {
                    assertEquals("Capability $cap on $id must map to slot $slot", slot, descriptor.optionsSlot)
                }
            }
        }
        assertEquals(ToolOptionsSlot.VIDEO_COMPRESS, ToolUiRegistry.descriptorFor(ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS).optionsSlot)
        assertEquals(ToolOptionsSlot.ANIMATED_EXPORT, ToolUiRegistry.descriptorFor(ToolWorkspaceId.WORKFLOW_VIDEO_GIF).optionsSlot)
    }

    @Test
    fun wave1Track3FilesContainNoMaterialIconsImports() {
        val checkedFiles = listOf(
            "src/main/java/com/omniformat/app/domain/model/ToolWorkspace.kt",
            "src/main/java/com/omniformat/app/ui/tools/ToolUiRegistry.kt",
            "src/main/java/com/omniformat/app/ui/components/CommonConversionConfigSection.kt",
            "src/main/java/com/omniformat/app/ui/tools/ToolsScreen.kt",
            "src/main/java/com/omniformat/app/ui/components/ConversionConfigSheet.kt"
        )
        for (relPath in checkedFiles) {
            val src = resolveProjectFile(relPath).readText(Charsets.UTF_8)
            assertFalse(
                "$relPath must not reference androidx.compose.material.icons",
                src.contains("androidx.compose.material.icons")
            )
        }
    }
}
