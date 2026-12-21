package com.omniformat.app

import com.omniformat.app.data.engine.OcrLayoutBuilder
import com.omniformat.app.data.engine.OcrLayoutBuilder.OcrLine
import com.omniformat.app.data.engine.OcrLayoutBuilder.OcrPageResult
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.components.PDF_OCR_ELIGIBLE_TARGETS
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineOcrLayoutTest {

    @Test
    fun ocrWorkspaceSpecAndAllFiveLanguagesAreComplete() {
        val spec = ToolWorkspaceId.WORKFLOW_OCR.spec()
        assertTrue(spec.isOcrWorkspace)
        assertTrue(spec.supportsImageReordering)
        assertTrue(spec.showImageThumbnails)
        assertTrue(spec.accepts(FileFormat.JPG))
        assertTrue(spec.accepts(FileFormat.PNG))
        assertTrue(spec.accepts(FileFormat.HEIC))
        assertTrue(spec.accepts(FileFormat.PDF))
        assertFalse(spec.accepts(FileFormat.MP4))
        assertFalse(spec.accepts(FileFormat.MP3))
        assertFalse(spec.accepts(FileFormat.ZIP))
        assertFalse(spec.accepts(FileFormat.LIVP))

        assertEquals(
            listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.DOCX, FileFormat.PDF),
            spec.resolveTargets(emptyList())
        )
        assertEquals(FileFormat.TXT, spec.defaultTarget)

        for (lang in AppLanguage.entries) {
            val ocr = stringsForLanguage(lang).ocr
            assertTrue("Blank title in $lang", ocr.toolWsOcrTitle.isNotBlank())
            assertTrue("Blank desc in $lang", ocr.toolWsOcrDesc.isNotBlank())
            assertTrue("Blank reorder hint in $lang", ocr.toolWsOcrReorderHint.isNotBlank())
            assertTrue("Blank searchable note in $lang", ocr.toolWsOcrSearchablePdfNote.isNotBlank())
            assertTrue("Blank editable note in $lang", ocr.toolWsOcrEditableNote.isNotBlank())
            assertTrue("Blank switch title in $lang", ocr.scannedPdfOcrSwitchTitle.isNotBlank())
            assertTrue("Blank switch sub in $lang", ocr.scannedPdfOcrSwitchSubtitle.isNotBlank())
            assertTrue(ocr.toolWsOcrAction("PDF", 2).contains("PDF"))
            assertTrue(ocr.batchOcrSourceName("scan.jpg", 3).contains("scan.jpg"))
            assertTrue("Blank preview title in $lang", ocr.ocrPreviewTitle.isNotBlank())
            assertTrue("Blank preview desc in $lang", ocr.ocrPreviewDesc.isNotBlank())
            assertTrue("Blank copy action in $lang", ocr.ocrCopyAction.isNotBlank())
            assertTrue("Blank copied banner in $lang", ocr.ocrCopiedBanner.isNotBlank())
            assertTrue("Blank truncated note in $lang", ocr.ocrPreviewTruncatedNote.isNotBlank())
            assertTrue("Blank read failed in $lang", ocr.ocrPreviewReadFailed.isNotBlank())
            assertTrue("Blank close action in $lang", ocr.ocrPreviewCloseAction.isNotBlank())
        }

        assertTrue(FileFormat.DOCX in PDF_OCR_ELIGIBLE_TARGETS)
        assertTrue(FileFormat.TXT in PDF_OCR_ELIGIBLE_TARGETS)
        assertTrue(FileFormat.MARKDOWN in PDF_OCR_ELIGIBLE_TARGETS)
        assertTrue(FileFormat.HTML in PDF_OCR_ELIGIBLE_TARGETS)
        assertTrue(FileFormat.EPUB in PDF_OCR_ELIGIBLE_TARGETS)
        assertFalse(FileFormat.PNG in PDF_OCR_ELIGIBLE_TARGETS)
    }

    @Test
    fun readingOrderReadsTwoColumnsLeftBeforeRightWithHeaderAndFooter() {
        val pageW = 1000
        val lines = listOf(
            // Narrow centered title (< 35% page width) + narrow centered page number — common in real papers!
            OcrLine("年度报告", left = 360f, top = 40f, right = 640f, bottom = 95f),
            // Interleaved Y coordinates across left & right columns
            OcrLine("左栏第一行内容", left = 60f, top = 150f, right = 440f, bottom = 180f),
            OcrLine("右栏第一行内容", left = 540f, top = 152f, right = 940f, bottom = 182f),
            OcrLine("左栏第二行内容", left = 60f, top = 195f, right = 440f, bottom = 225f),
            OcrLine("右栏第二行内容", left = 540f, top = 197f, right = 940f, bottom = 227f),
            OcrLine("左栏第三行内容", left = 60f, top = 240f, right = 440f, bottom = 270f),
            OcrLine("右栏第三行内容", left = 540f, top = 242f, right = 940f, bottom = 272f),
            // Narrow centered footer
            OcrLine("- 1 -", left = 450f, top = 880f, right = 550f, bottom = 905f)
        )

        val sorted = OcrLayoutBuilder.sortLinesInReadingOrder(lines, pageW)
        val texts = sorted.map { it.text }
        assertEquals(
            listOf(
                "年度报告",
                "左栏第一行内容",
                "左栏第二行内容",
                "左栏第三行内容",
                "右栏第一行内容",
                "右栏第二行内容",
                "右栏第三行内容",
                "- 1 -"
            ),
            texts
        )
    }

    @Test
    fun cjkAndLatinLineJoiningHandlesHyphensAndNoSpuriousCjkSpaces() {
        val joinedCn = OcrLayoutBuilder.joinWrappedLines(listOf("离线文字识别引擎", "支持简体与繁体中文。"))
        assertEquals("离线文字识别引擎支持简体与繁体中文。", joinedCn)

        val joinedEn = OcrLayoutBuilder.joinWrappedLines(listOf("Offline docu-", "ment conversion", "works locally."))
        assertEquals("Offline document conversion works locally.", joinedEn)

        val joinedMixed = OcrLayoutBuilder.joinWrappedLines(listOf("支持 PDF", "和 DOCX 导出"))
        assertEquals("支持 PDF和 DOCX 导出", joinedMixed)
    }

    @Test
    fun reconstructsHeadingsListsParagraphsAndMultiPageDocxBreaks() {
        val page1 = OcrPageResult(
            pageIndex = 0,
            widthPx = 1000,
            heightPx = 1400,
            lines = listOf(
                // Tall centered heading
                OcrLine("实验指导书", left = 360f, top = 80f, right = 640f, bottom = 136f),
                // Wrapped paragraph
                OcrLine("本系统采用纯本地离线引擎进行识别，", left = 100f, top = 190f, right = 900f, bottom = 222f),
                OcrLine("无需任何网络权限与云端上传。", left = 100f, top = 230f, right = 720f, bottom = 262f),
                // List items
                OcrLine("1. 安装依赖库", left = 100f, top = 310f, right = 420f, bottom = 342f),
                OcrLine("2. 执行离线识别", left = 100f, top = 360f, right = 460f, bottom = 392f),
                // Date should NOT be turned into a numbered list item
                OcrLine("2026.12.14 发布版本", left = 100f, top = 440f, right = 480f, bottom = 472f)
            )
        )
        val page2 = OcrPageResult(
            pageIndex = 1,
            widthPx = 1000,
            heightPx = 1400,
            lines = listOf(
                OcrLine("第二页正文内容验证。", left = 100f, top = 120f, right = 600f, bottom = 152f)
            )
        )

        val md = OcrLayoutBuilder.buildMarkdown(listOf(page1, page2))
        assertTrue("Expected H1 heading in Markdown:\n$md", md.contains("# 实验指导书"))
        assertTrue("Expected joined paragraph in Markdown:\n$md", md.contains("本系统采用纯本地离线引擎进行识别，无需任何网络权限与云端上传。"))
        assertTrue("Expected numbered item in Markdown:\n$md", md.contains("1. 安装依赖库"))
        assertTrue("Expected page divider in Markdown:\n$md", md.contains("---"))
        assertTrue("Expected page 2 text in Markdown:\n$md", md.contains("第二页正文内容验证。"))

        val docxBlocks = OcrLayoutBuilder.buildDocxBlocks(listOf(page1, page2))
        assertEquals(1, docxBlocks.first().headingLevel)
        assertEquals(1, docxBlocks.first().alignment)
        assertTrue(docxBlocks.first().keepNext)
        assertTrue(docxBlocks.any { it.isBullet && it.listMarker == "1." && it.text == "安装依赖库" })
        assertTrue(docxBlocks.any { !it.isBullet && it.text.contains("2026.12.14") })
        val page2Block = docxBlocks.last()
        assertTrue("Second page should start with pageBreakBefore", page2Block.pageBreakBefore)
        assertEquals("第二页正文内容验证。", page2Block.text)
    }

    @Test
    fun sameRowTabularCellsPreserveColumnSpacingInsteadOfGluing() {
        val page = OcrPageResult(
            pageIndex = 0,
            widthPx = 1000,
            heightPx = 400,
            lines = listOf(
                OcrLine("项目名称", left = 60f, top = 80f, right = 220f, bottom = 112f),
                OcrLine("数量", left = 460f, top = 81f, right = 540f, bottom = 113f),
                OcrLine("金额", left = 780f, top = 80f, right = 880f, bottom = 112f)
            )
        )
        val txt = OcrLayoutBuilder.buildPlainText(listOf(page))
        assertTrue("Expected tabular column gap instead of glued words, got: [$txt]", txt.contains("项目名称    数量    金额"))
    }

    @Test
    fun multiRowAlignedCellsReconstructNativeTableInMarkdownAndDocx() {
        val page = OcrPageResult(
            pageIndex = 0,
            widthPx = 1000,
            heightPx = 800,
            lines = listOf(
                OcrLine("设备清单", left = 400f, top = 40f, right = 600f, bottom = 92f),
                // Row 1 (header)
                OcrLine("品名", left = 80f, top = 160f, right = 220f, bottom = 192f),
                OcrLine("数量", left = 460f, top = 160f, right = 550f, bottom = 192f),
                OcrLine("金额", left = 780f, top = 160f, right = 880f, bottom = 192f),
                // Row 2
                OcrLine("控制器", left = 80f, top = 220f, right = 230f, bottom = 252f),
                OcrLine("2台", left = 465f, top = 220f, right = 540f, bottom = 252f),
                OcrLine("¥1200", left = 782f, top = 220f, right = 890f, bottom = 252f),
                // Row 3
                OcrLine("传感器", left = 80f, top = 280f, right = 230f, bottom = 312f),
                OcrLine("5个", left = 465f, top = 280f, right = 540f, bottom = 312f),
                OcrLine("¥350", left = 785f, top = 280f, right = 885f, bottom = 312f)
            )
        )
        val md = OcrLayoutBuilder.buildMarkdown(listOf(page))
        assertTrue("Expected GFM pipe table in Markdown:\n$md", md.contains("| 品名 | 数量 | 金额 |") && md.contains("| --- | --- | --- |"))
        assertTrue("Expected table data row in Markdown:\n$md", md.contains("| 控制器 | 2台 | ¥1200 |"))

        val docxBlocks = OcrLayoutBuilder.buildDocxBlocks(listOf(page))
        val tableBlock = docxBlocks.firstOrNull { it.tableRows.isNotEmpty() }
        assertTrue("Expected native DOCX table block", tableBlock != null)
        assertEquals(3, tableBlock!!.tableRows.size)
        assertEquals(listOf("品名", "数量", "金额"), tableBlock.tableRows[0])
        assertEquals(listOf("传感器", "5个", "¥350"), tableBlock.tableRows[2])
    }

    @Test
    fun twoColumnInvoiceWithShortNumericValuesBecomesTableInsteadOfProseSplit() {
        val page = OcrPageResult(
            pageIndex = 0,
            widthPx = 1000,
            heightPx = 700,
            lines = listOf(
                OcrLine("费用明细", left = 80f, top = 120f, right = 260f, bottom = 152f),
                OcrLine("金额", left = 760f, top = 120f, right = 860f, bottom = 152f),
                OcrLine("网络服务费", left = 80f, top = 180f, right = 300f, bottom = 212f),
                OcrLine("¥128.00", left = 760f, top = 180f, right = 890f, bottom = 212f),
                OcrLine("存储扩容费", left = 80f, top = 240f, right = 300f, bottom = 272f),
                OcrLine("¥64.00", left = 760f, top = 240f, right = 880f, bottom = 272f),
                OcrLine("合计", left = 80f, top = 300f, right = 200f, bottom = 332f),
                OcrLine("¥192.00", left = 760f, top = 300f, right = 890f, bottom = 332f)
            )
        )
        val docxBlocks = OcrLayoutBuilder.buildDocxBlocks(listOf(page))
        val tableBlock = docxBlocks.firstOrNull { it.tableRows.isNotEmpty() }
        assertTrue("2-column invoice should reconstruct as native table", tableBlock != null && tableBlock.tableRows.size == 4)
        assertEquals(listOf("网络服务费", "¥128.00"), tableBlock!!.tableRows[1])
    }

    @Test
    fun sanitizeOcrLineStripsHalfWidthKatakanaAndScoringHelpersWork() {
        assertEquals("本地识别正常", OcrLayoutBuilder.sanitizeOcrLineText("本地\uFF76\uFF80识别正常"))
        val lines = listOf(
            OcrLine("短", 0f, 0f, 20f, 20f, angle = 40f),
            OcrLine("这是较长的标准倾斜行文本", 0f, 30f, 300f, 60f, angle = 11.5f),
            OcrLine("第二条倾斜行测试文本", 0f, 70f, 280f, 100f, angle = 12.0f)
        )
        val med = OfflineOcrEngine.computeWeightedMedianAngle(lines)
        assertTrue("Expected weighted median angle near 11.5..12.0, got $med", med in 11.0f..12.5f)
        assertTrue(OfflineOcrEngine.scoreOrientationCandidate(lines, 11.5f) > OfflineOcrEngine.scoreOrientationCandidate(lines, 90f))
    }

    @Test
    fun targetPdfPagePtPreservesOriginalOrFitsA4Proportionally() {
        val (origW, origH) = OfflineOcrEngine.resolveTargetPdfPagePt(1200, 1600, 612f, 792f)
        assertEquals(612f, origW, 0.1f)
        assertEquals(792f, origH, 0.1f)

        val (portW, portH) = OfflineOcrEngine.resolveTargetPdfPagePt(1000, 1414, null, null)
        assertEquals(595f, portW, 0.1f)
        assertTrue(portH in 835f..850f)

        val (landW, landH) = OfflineOcrEngine.resolveTargetPdfPagePt(1600, 900, null, null)
        assertEquals(842f, landW, 0.1f)
        assertTrue(landH in 465f..480f)
    }
}
