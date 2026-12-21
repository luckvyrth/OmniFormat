package com.omniformat.app

import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.PdfPagePlanItem
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.domain.routing.RoutePlanner
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Track1ToolkitUnitTest {

    @Test
    fun `PDF page plan encode and parse preserve order, rotation normalization, and bounds`() {
        val plan = listOf(
            PdfPagePlanItem(originalPageIndex = 2, rotationDegrees = 90),
            PdfPagePlanItem(originalPageIndex = 0, rotationDegrees = 450),
            PdfPagePlanItem(originalPageIndex = 1, rotationDegrees = -90)
        )
        val encoded = PdfToolbox.encodePagePlan(plan)
        assertEquals("2:90,0:90,1:270", encoded)

        val parsed = PdfToolbox.parsePagePlan("2:90, 99:0, 0:180, -1:90, 1:270", totalPages = 3)
        assertEquals(
            listOf(
                PdfPagePlanItem(2, 90),
                PdfPagePlanItem(0, 180),
                PdfPagePlanItem(1, 270)
            ),
            parsed
        )

        val fallback = PdfToolbox.parsePagePlan("", totalPages = 4)
        assertEquals(4, fallback.size)
        assertEquals(listOf(0, 1, 2, 3), fallback.map { it.originalPageIndex })
    }

    @Test
    fun `Media trim timestamp format and parse round-trip across seconds, MM-SS, and HH-MM-SS`() {
        assertEquals("00:00.0", VideoToolbox.formatDurationMs(0L))
        assertEquals("00:05.5", VideoToolbox.formatDurationMs(5_500L))
        assertEquals("02:14.8", VideoToolbox.formatDurationMs(134_800L))
        assertEquals("1:05:09.2", VideoToolbox.formatDurationMs(3_909_200L))

        assertEquals(5_500L, VideoToolbox.parseTimestampToMs("5.5"))
        assertEquals(83_400L, VideoToolbox.parseTimestampToMs("01:23.4"))
        assertEquals(83_000L, VideoToolbox.parseTimestampToMs("01：23"))
        assertEquals(3_909_200L, VideoToolbox.parseTimestampToMs("1:05:09.2"))
        assertNull(VideoToolbox.parseTimestampToMs(""))
        assertNull(VideoToolbox.parseTimestampToMs("01:75"))
        assertNull(VideoToolbox.parseTimestampToMs("-2"))
    }

    @Test
    fun `Track 1 workspace specs route targets cleanly and reject mixed audio-video concat`() {
        val organize = ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE.spec()
        assertTrue(organize.isPdfOrganizeWorkspace)
        assertTrue(organize.accepts(FileFormat.PDF))
        assertFalse(organize.accepts(FileFormat.JPG))

        val protect = ToolWorkspaceId.WORKFLOW_PDF_PROTECT.spec()
        assertTrue(protect.isPdfProtectWorkspace)
        assertEquals(listOf(FileFormat.PDF), protect.fixedTargets)

        val watermark = ToolWorkspaceId.WORKFLOW_PDF_WATERMARK.spec()
        assertTrue(watermark.isPdfWatermarkWorkspace)
        assertEquals(listOf(FileFormat.PDF), watermark.fixedTargets)

        val trim = ToolWorkspaceId.WORKFLOW_MEDIA_TRIM.spec()
        assertTrue(trim.isMediaTrimWorkspace)
        val mp4Item = ImportedFileItem("1", "a.mp4", FileFormat.MP4, 1024L, "1 KB")
        val mp3Item = ImportedFileItem("2", "b.mp3", FileFormat.MP3, 1024L, "1 KB")
        assertEquals(FileFormat.MP4, trim.resolveTargets(listOf(mp4Item)).first())
        assertEquals(FileFormat.MP3, trim.resolveTargets(listOf(mp3Item)).first())

        val concat = ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT.spec()
        assertTrue(concat.isMediaConcatWorkspace)
        assertEquals(2, concat.minFileCount)
        assertTrue(concat.supportsImageReordering)
        assertTrue(concat.resolveTargets(listOf(mp4Item, mp3Item)).isEmpty())
        assertEquals(FileFormat.MP4, concat.resolveTargets(listOf(mp4Item, mp4Item.copy(id = "3"))).first())
        assertEquals(FileFormat.MP3, concat.resolveTargets(listOf(mp3Item, mp3Item.copy(id = "4"))).first())
    }

    @Test
    fun `All 5 languages provide complete non-blank Track 1 toolkit strings`() {
        for (lang in AppLanguage.entries) {
            val t = stringsForLanguage(lang).track1
            assertTrue("${lang.name} organize title", t.toolWsPdfOrganizeTitle.isNotBlank())
            assertTrue("${lang.name} protect title", t.toolWsPdfProtectTitle.isNotBlank())
            assertTrue("${lang.name} watermark title", t.toolWsPdfWatermarkTitle.isNotBlank())
            assertTrue("${lang.name} watermark default", t.pdfWatermarkDefaultText.isNotBlank())
            assertTrue("${lang.name} trim title", t.toolWsMediaTrimTitle.isNotBlank())
            assertTrue("${lang.name} concat title", t.toolWsMediaConcatTitle.isNotBlank())
            assertTrue("${lang.name} organize summary", t.pdfOrganizeSummary(2, 3).contains("2"))
            assertTrue("${lang.name} concat action", t.mediaConcatAction(3).contains("3"))

            val m = stringsForLanguage(lang).mediaExtras
            assertTrue("${lang.name} imgOptReset", m.imgOptReset.isNotBlank())
            assertTrue("${lang.name} image watermark title", m.toolWsImageWatermarkTitle.isNotBlank())
            assertTrue("${lang.name} image watermark desc", m.toolWsImageWatermarkDesc.isNotBlank())
            assertTrue("${lang.name} image watermark action", m.imageWatermarkAction("JPG", 2).contains("JPG"))
            assertTrue("${lang.name} watermark color label", m.watermarkColorLabel.isNotBlank())
            assertTrue("${lang.name} animated fps label", m.animatedFpsLabel.isNotBlank())
            assertTrue("${lang.name} animated width label", m.animatedWidthLabel.isNotBlank())
            assertTrue("${lang.name} media speed label", m.mediaSpeedLabel.isNotBlank())
            assertTrue("${lang.name} media volume label", m.mediaVolumeLabel.isNotBlank())
        }
    }

    @Test
    fun `Batch image watermark workspace spec and PDF to XLSX direct route are configured`() {
        val imgWm = ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK.spec()
        assertTrue(imgWm.isImageWatermarkWorkspace)
        assertTrue(imgWm.accepts(FileFormat.JPG))
        assertTrue(imgWm.accepts(FileFormat.PNG))
        assertTrue(imgWm.accepts(FileFormat.WEBP))
        assertFalse(imgWm.accepts(FileFormat.LIVP))
        assertFalse(imgWm.accepts(FileFormat.PDF))
        assertEquals(listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP), imgWm.fixedTargets)
        assertEquals(FileFormat.JPG, imgWm.defaultTarget)

        assertTrue(FileFormat.XLSX in FormatRouter.directTargetsFor(FileFormat.PDF))
        assertEquals(listOf(FileFormat.PDF, FileFormat.XLSX), RoutePlanner.findRoute(FileFormat.PDF, FileFormat.XLSX))
    }

    @Test
    fun `MediaConverter builds animated overrides and speed-volume filters while guarding remux`() {
        val mc = MediaConverter()
        assertNull(mc.buildAudioSpeedVolumeFilter(1.0f, 100))
        assertNull(mc.buildVideoSpeedFilter(1.0f))

        assertEquals("atempo=1.500,volume=1.500", mc.buildAudioSpeedVolumeFilter(1.5f, 150))
        assertEquals("volume=0.000", mc.buildAudioSpeedVolumeFilter(1.0f, 0))
        assertEquals("setpts=0.50000*PTS", mc.buildVideoSpeedFilter(2.0f))

        val gifPlans = mc.buildPlans(
            source = File("in.mp4"),
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.GIF,
            quality = QualityPreset.RECOMMENDED,
            output = File("out.gif"),
            animatedFps = 18,
            animatedMaxWidth = 720
        )
        assertEquals(1, gifPlans.size)
        val gifVf = gifPlans.first().args.joinToString(" ")
        assertTrue(gifVf.contains("fps=18"))
        assertTrue(gifVf.contains("min(720,iw)"))

        // Lossless MP4->MKV normally remuxes with -c copy, but speed/volume changes MUST disable remux
        val remuxPlans = mc.buildPlans(
            source = File("in.mp4"),
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.MKV,
            quality = QualityPreset.LOSSLESS,
            output = File("out.mkv"),
            probedVideoCodec = "h264",
            probedAudioCodec = "aac",
            mediaSpeed = 1.0f,
            mediaVolumePercent = 100
        )
        assertTrue(remuxPlans.first().label.startsWith("remux-copy"))

        val spedPlans = mc.buildPlans(
            source = File("in.mp4"),
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.MKV,
            quality = QualityPreset.LOSSLESS,
            output = File("out.mkv"),
            probedVideoCodec = "h264",
            probedAudioCodec = "aac",
            mediaSpeed = 1.25f,
            mediaVolumePercent = 140
        )
        assertFalse(spedPlans.any { it.label.startsWith("remux-copy") })
        val firstArgs = spedPlans.first().args.joinToString(" ")
        assertTrue(firstArgs.contains("setpts=0.80000*PTS"))
        assertTrue(firstArgs.contains("atempo=1.250,volume=1.400"))
    }

    @Test
    fun `OfficeDocumentEngine extracts multi-table sheets and plain-text fallback rows from PDF blocks`() {
        val engine = OfficeDocumentEngine(DocumentConverter(object : android.content.ContextWrapper(null) {}))
        val tableBlocks = listOf(
            OfficeDocumentEngine.DocxBlock(text = "Quarterly Report", headingLevel = 1),
            OfficeDocumentEngine.DocxBlock(
                tableRows = listOf(
                    listOf("Item", "Qty", "Price"),
                    listOf("Apple", "3", "12.50")
                )
            ),
            OfficeDocumentEngine.DocxBlock(
                tableRows = listOf(
                    listOf("Region", "Total"),
                    listOf("East", "990")
                )
            )
        )
        val sheets = engine.extractSheetsFromPdfBlocks(tableBlocks, "Report")
        assertEquals(2, sheets.size)
        assertEquals("Table 1", sheets[0].name)
        assertEquals(listOf(listOf("Item", "Qty", "Price"), listOf("Apple", "3", "12.50")), sheets[0].rows)
        assertEquals("Table 2", sheets[1].name)
        assertEquals(listOf(listOf("Region", "Total"), listOf("East", "990")), sheets[1].rows)

        val plainBlocks = listOf(
            OfficeDocumentEngine.DocxBlock(text = "Name\tScore\tGrade\nAlice\t98\tA"),
            OfficeDocumentEngine.DocxBlock(text = "Bob    87    B")
        )
        val fallbackSheets = engine.extractSheetsFromPdfBlocks(plainBlocks, "Scores")
        assertEquals(1, fallbackSheets.size)
        assertEquals("Scores", fallbackSheets[0].name)
        assertEquals(
            listOf(
                listOf("Name", "Score", "Grade"),
                listOf("Alice", "98", "A"),
                listOf("Bob", "87", "B")
            ),
            fallbackSheets[0].rows
        )
    }

    @Test
    fun `Wave 1 models, image combo watermark transform guard, and 5-language strings are complete`() {
        val editOpts = com.omniformat.app.domain.model.ImageEditOptions(
            imageQualityPercent = 82,
            stripExif = true,
            watermarkText = "CONFIDENTIAL",
            watermarkOpacity = 0.35f,
            watermarkColorArgb = 0xFFFFFFFFL,
            watermarkTiled = false
        )
        assertTrue(editOpts.hasAnyTransform)
        assertTrue(com.omniformat.app.domain.model.ImageEditOptions(watermarkText = "Hi").hasAnyTransform)
        assertFalse(com.omniformat.app.domain.model.ImageEditOptions(watermarkText = "   ").hasAnyTransform)

        val recipe = com.omniformat.app.domain.model.ConversionRecipe(
            id = "custom_wave1",
            name = "Photo Combo",
            toolId = ToolWorkspaceId.CATEGORY_IMAGE,
            targetFormat = FileFormat.JPG,
            imageEditOptions = editOpts,
            pdfWatermarkColorArgb = 0xFFFFFFFFL,
            animatedFps = 18,
            animatedMaxWidth = 720,
            mediaSpeed = 1.5f,
            mediaVolumePercent = 140
        )
        assertEquals("CONFIDENTIAL", recipe.imageEditOptions.watermarkText)
        assertEquals(18, recipe.animatedFps)
        assertEquals(720, recipe.animatedMaxWidth)
        assertEquals(1.5f, recipe.mediaSpeed, 0.001f)
        assertEquals(140, recipe.mediaVolumePercent)

        for (lang in AppLanguage.entries) {
            val m = stringsForLanguage(lang).mediaExtras
            assertTrue(m.historySelectToggleDesc.isNotBlank())
            assertTrue(m.historySelectedCount(2, 5).contains("2"))
            assertTrue(m.historyBatchShare.isNotBlank())
            assertTrue(m.historyBatchZipShare.isNotBlank())
            assertTrue(m.historyBatchDelete.isNotBlank())
            assertTrue(m.imgOptWatermarkTitle.isNotBlank())
            assertTrue(m.statsConvertedTitle.isNotBlank())
            assertTrue(m.statsSavedTitle.isNotBlank())
            assertTrue(m.statsFilesUnit(3L).contains("3"))
        }
    }

    @Test
    fun `Wave 2 PDF page numbering, audio loudnorm-afade short-clip guard, and 9-grid tile geometry work cleanly`() {
        // 3A PDF page number label formatting & workspace spec
        val pageNumSpec = ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER.spec()
        assertTrue(pageNumSpec.isPdfPageNumberWorkspace)
        assertTrue(pageNumSpec.accepts(FileFormat.PDF))
        assertFalse(pageNumSpec.accepts(FileFormat.JPG))
        assertEquals(listOf(FileFormat.PDF), pageNumSpec.fixedTargets)
        assertEquals(
            "1 / 12",
            PdfToolbox.formatPageNumberLabel(1, 12, com.omniformat.app.domain.model.PdfPageNumberFormat.PAGE_OF_TOTAL)
        )
        assertEquals(
            "3",
            PdfToolbox.formatPageNumberLabel(3, 12, com.omniformat.app.domain.model.PdfPageNumberFormat.PAGE_ONLY)
        )
        assertEquals(
            "第 5 页",
            PdfToolbox.formatPageNumberLabel(5, 12, com.omniformat.app.domain.model.PdfPageNumberFormat.CJK_PAGE)
        )

        // 3B Audio DSP order (loudnorm BEFORE afade) + short-clip clamp guard + remux bypass guard
        val mc = MediaConverter()
        val shortClipFilter = mc.buildAudioSpeedVolumeFilter(
            speed = 1.0f,
            volumePercent = 100,
            fadeInSec = 4.0f,
            fadeOutSec = 4.0f,
            normalizeLoudness = true,
            expectedOutputDurationMs = 1000L
        )
        assertTrue(shortClipFilter != null)
        val f = shortClipFilter!!
        assertTrue(f.contains("loudnorm=I=-16:TP=-1.5:LRA=11"))
        assertTrue(f.contains("afade=t=in:st=0:d=0.450"))
        assertTrue(f.contains("afade=t=out:st=0.550:d=0.450"))
        assertTrue(f.indexOf("loudnorm") < f.indexOf("afade=t=in"))

        // Enabling loudnorm or fade MUST disable lossless remux-copy on MP4 -> MKV
        val normVideoPlans = mc.buildPlans(
            source = File("in.mp4"),
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.MKV,
            quality = QualityPreset.LOSSLESS,
            output = File("out.mkv"),
            probedVideoCodec = "h264",
            probedAudioCodec = "aac",
            audioNormalizeLoudness = true,
            audioFadeInSec = 1.0f,
            expectedOutputDurationMs = 10_000L
        )
        assertFalse(normVideoPlans.any { it.label.startsWith("remux-copy") })
        assertTrue(normVideoPlans.first().args.joinToString(" ").contains("loudnorm=I=-16:TP=-1.5:LRA=11"))

        // 3C Image 9/6/3-grid centered square geometry across landscape, portrait, and odd dimensions
        val gridSpec = ToolWorkspaceId.WORKFLOW_IMAGE_GRID.spec()
        assertTrue(gridSpec.isImageGridWorkspace)
        assertTrue(gridSpec.accepts(FileFormat.JPG))
        assertFalse(gridSpec.accepts(FileFormat.LIVP))
        assertEquals(listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP), gridSpec.fixedTargets)

        val rects3x3 = com.omniformat.app.data.engine.ImageConverter.computeGridTileRects(1920, 1080, 3, 3)
        assertEquals(9, rects3x3.size)
        rects3x3.forEach { r ->
            assertEquals(360, r[2])
            assertEquals(360, r[3])
            assertTrue(r[0] >= 0 && r[0] + r[2] <= 1920)
            assertTrue(r[1] >= 0 && r[1] + r[3] <= 1080)
        }
        assertEquals(420, rects3x3[0][0])
        assertEquals(0, rects3x3[0][1])

        val rectsOdd = com.omniformat.app.data.engine.ImageConverter.computeGridTileRects(173, 131, 3, 1)
        assertEquals(3, rectsOdd.size)
        rectsOdd.forEach { r ->
            assertEquals(57, r[2])
            assertEquals(57, r[3])
            assertTrue(r[0] >= 0 && r[0] + r[2] <= 173)
            assertTrue(r[1] >= 0 && r[1] + r[3] <= 131)
        }

        // All 5 languages have non-blank Wave 2 strings
        for (lang in AppLanguage.entries) {
            val m = stringsForLanguage(lang).mediaExtras
            assertTrue(m.toolWsPdfPageNumTitle.isNotBlank())
            assertTrue(m.pdfPageNumAction(2).contains("2"))
            assertTrue(m.audioFadeInLabel.isNotBlank())
            assertTrue(m.audioFadeOutLabel.isNotBlank())
            assertTrue(m.audioLoudnormTitle.isNotBlank())
            assertTrue(m.toolWsImageGridTitle.isNotBlank())
            assertTrue(m.imageGridAction(9, 1).contains("9"))
        }
    }
}
