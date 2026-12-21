package com.omniformat.app.ui

import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.ui.components.CORNER_RADIUS_STOPS
import com.omniformat.app.ui.components.SpecFormatCell
import com.omniformat.app.ui.components.formatTileMetaFor
import com.omniformat.app.ui.components.resolveAdaptiveTileCornerDp
import com.omniformat.app.ui.components.resolveFormatCodeFontSp
import com.omniformat.app.ui.components.resolveFormatGridColumns
import com.omniformat.app.ui.components.resolveSpecGridColumns
import com.omniformat.app.ui.components.snapCornerRadiusToStopIndex
import com.omniformat.app.ui.components.splitSupportedInputSpecs
import com.omniformat.app.ui.theme.domainAccentFor
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiCraftGridAndCornerTest {

    @Test
    fun all88FormatsHaveNonBlankTileMetaAndLongNameStrategy1() {
        val craft = stringsForLanguage(AppLanguage.ZH_CN).uiCraft
        for (fmt in FileFormat.entries) {
            val meta = formatTileMetaFor(fmt, craft)
            assertTrue("Code blank for ${fmt.name}", meta.code.isNotBlank())
            assertTrue("Tag blank for ${fmt.name}", meta.tag.isNotBlank())
        }

        // Strategy 1 explicit mappings
        val md = formatTileMetaFor(FileFormat.MARKDOWN, craft)
        assertEquals("MD", md.code)
        assertEquals("Markdown", md.tag)

        val prop = formatTileMetaFor(FileFormat.PROPERTIES, craft)
        assertEquals("PROP", prop.code)
        assertEquals(craft.tagConfig, prop.tag)

        assertEquals("TAR.GZ", formatTileMetaFor(FileFormat.TGZ, craft).code)
        assertEquals("TAR.BZ2", formatTileMetaFor(FileFormat.TBZ2, craft).code)
        assertEquals("TAR.XZ", formatTileMetaFor(FileFormat.TXZ, craft).code)
    }

    @Test
    fun formatGridColumnsAdaptToLongCompositeNamesAndListSizes() {
        val imageCodes = listOf("JPG", "PNG", "WebP", "HEIC", "BMP", "ICO", "TIFF", "PDF")
        assertEquals(4, resolveFormatGridColumns(imageCodes))

        val archiveCodes = listOf("ZIP", "7Z", "TAR", "GZ", "TAR.GZ", "TAR.BZ2", "TAR.XZ")
        assertEquals(3, resolveFormatGridColumns(archiveCodes))

        assertEquals(3, resolveFormatGridColumns(listOf("GIF", "APNG", "WebP")))
        assertEquals(2, resolveFormatGridColumns(listOf("TXT", "MD")))
        assertEquals(3, resolveFormatGridColumns(listOf("MP3", "M4A", "FLAC", "WAV", "OGG", "OPUS")))
    }

    @Test
    fun formatCodeFontSizingStepsDownForLongLabels() {
        assertEquals(14f, resolveFormatCodeFontSp("PNG"))
        assertEquals(14f, resolveFormatCodeFontSp("HEIC"))
        assertEquals(12.5f, resolveFormatCodeFontSp("JSONL"))
        assertEquals(12.5f, resolveFormatCodeFontSp("TAR.GZ"))
        assertEquals(11f, resolveFormatCodeFontSp("TAR.BZ2"))
    }

    @Test
    fun cornerRadiusSnapMapsExactAndLegacyValuesToNearestStop() {
        assertEquals(4, CORNER_RADIUS_STOPS.size)
        assertEquals(0, snapCornerRadiusToStopIndex(8f))
        assertEquals(0, snapCornerRadiusToStopIndex(12f))
        assertEquals(1, snapCornerRadiusToStopIndex(16f))
        assertEquals(1, snapCornerRadiusToStopIndex(18f))
        assertEquals(2, snapCornerRadiusToStopIndex(20f))
        assertEquals(2, snapCornerRadiusToStopIndex(22f))
        assertEquals(2, snapCornerRadiusToStopIndex(24f))
        assertEquals(3, snapCornerRadiusToStopIndex(26f))
        assertEquals(3, snapCornerRadiusToStopIndex(28f))
    }

    @Test
    fun allFiveLanguagesPopulateUiCraftStringsAndDomainAccents() {
        for (lang in AppLanguage.entries) {
            val s = stringsForLanguage(lang)
            val c = s.uiCraft
            assertTrue(c.heroTrustBadge.isNotBlank())
            assertTrue(c.emptyStateTitle.isNotBlank())
            assertTrue(c.emptyStateSubtitle.isNotBlank())
            assertTrue(c.emptyStatePrivacyNote.isNotBlank())
            assertTrue(c.settingsGroupDisplay.isNotBlank())
            assertTrue(c.settingsGroupAppearance.isNotBlank())
            assertTrue(c.settingsGroupStorage.isNotBlank())
            assertTrue(c.startActionWithFormat("PNG", 0).contains("PNG"))
            assertTrue(c.supportedInputCountHeader(15).contains("15"))
            assertTrue(c.expandFormats.isNotBlank())
            assertTrue(c.collapseFormats.isNotBlank())
        }

        // Verify all 7 media domains have distinct semantic content colors in both Light & Dark
        val lightContents = MediaCategory.entries.map { domainAccentFor(it, isDark = false).content }.toSet()
        val darkContents = MediaCategory.entries.map { domainAccentFor(it, isDark = true).content }.toSet()
        assertEquals(MediaCategory.entries.size, lightContents.size)
        assertEquals(MediaCategory.entries.size, darkContents.size)
    }

    @Test
    fun supportedInputSpecGridNormalizesAndAdaptsColumnsAndCorners() {
        val (docCells, docNotes) = splitSupportedInputSpecs(listOf("Markdown", "TXT", "PDF", "MHTML"))
        assertEquals(listOf("MD", "TXT", "PDF", "MHTML"), docCells.map { it.code })
        assertTrue(docNotes.isEmpty())
        assertEquals(5, resolveSpecGridColumns(docCells))

        val (archiveCells, archiveNotes) = splitSupportedInputSpecs(
            listOf("ZIP", "7Z", "TAR.GZ", "TAR.BZ2", "* 任意文件打包")
        )
        assertEquals(4, archiveCells.size)
        assertEquals(listOf("* 任意文件打包"), archiveNotes)
        assertEquals(3, resolveSpecGridColumns(archiveCells))

        val (liveCells, _) = splitSupportedInputSpecs(listOf("JPG (动态照片)", "HEIC", "LIVP"))
        assertEquals(SpecFormatCell("JPG", "动态照片"), liveCells.first())
        assertEquals(4, resolveSpecGridColumns(liveCells))

        // Adaptive concentric corners grow strictly monotonically across the 4 corner stops (12/16/22/28)
        val radii = CORNER_RADIUS_STOPS.map { resolveAdaptiveTileCornerDp(it) }
        assertTrue(radii[0] < radii[1] && radii[1] < radii[2] && radii[2] < radii[3])
    }
}
