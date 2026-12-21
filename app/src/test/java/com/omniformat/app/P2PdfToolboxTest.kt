package com.omniformat.app

import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.FormatRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class P2PdfToolboxTest {

    @Test
    fun `parsePageRanges parses ranges single pages and clamps bounds cleanly`() {
        assertEquals(
            listOf(1, 2, 3, 5, 8, 9, 10),
            PdfToolbox.parsePageRanges("1-3, 5, 8-10", totalPages = 12)
        )
        assertEquals(
            listOf(2, 3, 4, 5, 1),
            PdfToolbox.parsePageRanges("20-2，1，3", totalPages = 5)
        )
        assertEquals(
            listOf(1, 2, 3, 4),
            PdfToolbox.parsePageRanges("", totalPages = 4)
        )
    }

    @Test
    fun `buildFixedChunkRanges splits total pages evenly with trailing remainder`() {
        assertEquals(
            listOf(1..2, 3..4, 5..5),
            PdfToolbox.buildFixedChunkRanges(totalPages = 5, pagesPerChunk = 2)
        )
        assertEquals(
            listOf(1..1, 2..2, 3..3),
            PdfToolbox.buildFixedChunkRanges(totalPages = 3, pagesPerChunk = 1)
        )
    }

    @Test
    fun `recoverMarkdownFromPdfText reconstructs headings bullets and paragraphs`() {
        val raw = """
            第一章 项目概述
            这是第一段正文内容，
            包含换行衔接。

            • 要点一
            - 要点二
            1.2 核心指标
            完成全部测试验证。
        """.trimIndent()
        val md = DocumentConverter.recoverMarkdownFromPdfText(raw)
        assertTrue(md.contains("## 第一章 项目概述"))
        assertTrue(md.contains("这是第一段正文内容，包含换行衔接。"))
        assertTrue(md.contains("- 要点一"))
        assertTrue(md.contains("- 要点二"))
        assertTrue(md.contains("## 1.2 核心指标"))
    }

    @Test
    fun `format router and tool specs expose phase 2_1 pdf toolbox capabilities`() {
        val pdfTargets = FormatRouter.targetsFor(FileFormat.PDF)
        assertTrue(FileFormat.PDF in pdfTargets)
        assertTrue(FileFormat.MARKDOWN in pdfTargets)
        assertTrue(FileFormat.HTML in pdfTargets)
        assertTrue(FileFormat.PNG in pdfTargets)

        assertTrue(ToolWorkspaceId.WORKFLOW_PDF_MERGE.spec().supportsImageReordering)
        assertTrue(ToolWorkspaceId.WORKFLOW_PDF_SPLIT.spec().isPdfSplitWorkspace)
        assertTrue(FileFormat.PNG in ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE.spec().resolveTargets(emptyList()))
    }
}
