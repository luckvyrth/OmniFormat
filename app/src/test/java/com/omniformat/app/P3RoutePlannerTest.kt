package com.omniformat.app

import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.domain.routing.RoutePlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class P3RoutePlannerTest {

    @Test
    fun `route planner discovers shortest low-loss multi-hop chains`() {
        assertEquals(
            listOf(FileFormat.ODT, FileFormat.HTML, FileFormat.EPUB),
            RoutePlanner.findRoute(FileFormat.ODT, FileFormat.EPUB)
        )
        assertEquals(
            listOf(FileFormat.DOCX, FileFormat.EPUB),
            RoutePlanner.findRoute(FileFormat.DOCX, FileFormat.EPUB)
        )
        assertEquals(
            listOf(FileFormat.RTF, FileFormat.HTML, FileFormat.EPUB),
            RoutePlanner.findRoute(FileFormat.RTF, FileFormat.EPUB)
        )
        assertEquals(
            listOf(FileFormat.VCF, FileFormat.CSV, FileFormat.XLSX),
            RoutePlanner.findRoute(FileFormat.VCF, FileFormat.XLSX)
        )
        assertEquals(
            listOf(FileFormat.ICS, FileFormat.CSV, FileFormat.XLSX),
            RoutePlanner.findRoute(FileFormat.ICS, FileFormat.XLSX)
        )
        assertEquals(
            listOf(FileFormat.PPTX, FileFormat.HTML, FileFormat.EPUB),
            RoutePlanner.findRoute(FileFormat.PPTX, FileFormat.EPUB)
        )
        assertEquals(
            listOf(FileFormat.OFD, FileFormat.PDF, FileFormat.CBZ),
            RoutePlanner.findRoute(FileFormat.OFD, FileFormat.CBZ)
        )
        assertEquals(
            listOf(FileFormat.OFD, FileFormat.PDF, FileFormat.WEBP),
            RoutePlanner.findRoute(FileFormat.OFD, FileFormat.WEBP)
        )
        assertEquals(
            listOf(FileFormat.ODS, FileFormat.CSV, FileFormat.YAML),
            RoutePlanner.findRoute(FileFormat.ODS, FileFormat.YAML)
        )

        // Direct 1-hop routes still stay 1-hop
        assertEquals(
            listOf(FileFormat.MARKDOWN, FileFormat.PDF),
            RoutePlanner.findRoute(FileFormat.MARKDOWN, FileFormat.PDF)
        )

        // Never route across incompatible categories via archive
        assertTrue(RoutePlanner.findRoute(FileFormat.TXT, FileFormat.MP3).isEmpty())

        // FormatRouter.targetsFor exposes newly unlocked multi-hop targets
        assertTrue(FileFormat.EPUB in FormatRouter.targetsFor(FileFormat.DOCX))
        assertTrue(FileFormat.XLSX in FormatRouter.targetsFor(FileFormat.VCF))
        assertTrue(FileFormat.CBZ in FormatRouter.targetsFor(FileFormat.OFD))
    }
}
