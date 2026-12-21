package com.omniformat.app

import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.PrivacyRedactionMath
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.RedactionBox
import com.omniformat.app.domain.model.RedactionStroke
import com.omniformat.app.domain.model.RedactionStyle
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32

class RouteCPrivacySecurityUnitTest {

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun buildPngChunk(type: String, payload: ByteArray): ByteArray {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply {
            update(typeBytes)
            update(payload)
        }.value.toInt()
        return ByteBuffer.allocate(12 + payload.size).apply {
            putInt(payload.size)
            put(typeBytes)
            put(payload)
            putInt(crc)
        }.array()
    }

    @Test
    fun redactionMath_all4StylesModifyInsideBoxAndPreserveOutsidePixels() {
        val w = 200
        val h = 160
        // High-contrast checkerboard pattern so mosaic & blur measurably change local contrast
        val base = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (((x / 2) + (y / 2)) % 2 == 0) rgb(20, 20, 20) else rgb(235, 235, 235)
        }
        val pixels = base.copyOf()
        val boxes = listOf(
            RedactionBox(0, 0.05f, 0.05f, 0.45f, 0.45f, RedactionStyle.MOSAIC),
            RedactionBox(0, 0.55f, 0.05f, 0.95f, 0.45f, RedactionStyle.BLUR),
            RedactionBox(0, 0.05f, 0.55f, 0.45f, 0.95f, RedactionStyle.SOLID_BLACK),
            RedactionBox(0, 0.55f, 0.55f, 0.95f, 0.95f, RedactionStyle.SOLID_WHITE)
        )

        PrivacyRedactionMath.applyRedactionsInPlace(pixels, w, h, boxes)

        // Untouched center gutter (x=100, y=80) must stay 100% bit-exact
        assertEquals("Outside pixel must stay untouched", base[80 * w + 100], pixels[80 * w + 100])
        assertEquals("Top-left corner outside box must stay untouched", base[1 * w + 1], pixels[1 * w + 1])

        // Solid Black box center
        val blackPx = pixels[120 * w + 50]
        assertEquals(0xFF111318.toInt(), blackPx)

        // Solid White box center
        val whitePx = pixels[120 * w + 150]
        assertEquals(0xFFFFFFFF.toInt(), whitePx)

        // Mosaic box center: checkerboard 20/235 should average toward mid-gray (~127)
        val mosaicLum = pixels[40 * w + 50] and 0xFF
        assertTrue("Mosaic should average fine contrast into block gray (70..185), got $mosaicLum", mosaicLum in 70..185)

        // Blur box center: checkerboard 20/235 should blur smoothly toward mid-gray (~127)
        val blurLum = pixels[40 * w + 150] and 0xFF
        assertTrue("Blur should smooth high-frequency detail (70..185), got $blurLum", blurLum in 70..185)
    }

    @Test
    fun redactionBox_codecRoundtripsAndNormalizesInvertedCoords() {
        val raw = listOf(
            RedactionBox(0, 0.70f, 0.80f, 0.20f, 0.30f, RedactionStyle.BLUR),
            RedactionBox(2, 0.10f, 0.10f, 0.40f, 0.25f, RedactionStyle.SOLID_BLACK)
        )
        val encoded = RedactionBox.encodeList(raw)
        val decoded = RedactionBox.decodeList(encoded)
        assertEquals(2, decoded.size)
        assertEquals(0.20f, decoded[0].left, 0.001f)
        assertEquals(0.70f, decoded[0].right, 0.001f)
        assertEquals(0.30f, decoded[0].top, 0.001f)
        assertEquals(0.80f, decoded[0].bottom, 0.001f)
        assertEquals(RedactionStyle.BLUR, decoded[0].style)
        assertEquals(2, decoded[1].pageIndex)
        assertEquals(RedactionStyle.SOLID_BLACK, decoded[1].style)

        // Tiny accidental tap box should not be considered meaningful
        assertFalse(RedactionBox(0, 0.50f, 0.50f, 0.505f, 0.505f).isMeaningful)
    }

    @Test
    fun pngMetadataScrubber_removesTextExifAndTimeChunksLosslessly() {
        val baos = ByteArrayOutputStream()
        baos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        baos.write(buildPngChunk("IHDR", ByteArray(13)))
        baos.write(buildPngChunk("tEXt", "Comment\u0000SecretPrompt_2026".toByteArray(Charsets.US_ASCII)))
        baos.write(buildPngChunk("iTXt", "Author\u0000\u0000\u0000\u0000\u0000SecretUser".toByteArray(Charsets.UTF_8)))
        baos.write(buildPngChunk("eXIf", "ExifGPSData123".toByteArray(Charsets.US_ASCII)))
        baos.write(buildPngChunk("tIME", ByteArray(7) { 1 }))
        baos.write(buildPngChunk("IDAT", byteArrayOf(1, 2, 3, 4, 5, 6)))
        baos.write(buildPngChunk("IEND", ByteArray(0)))

        val original = baos.toByteArray()
        val scrubbed = PrivacyRedactionMath.stripPngMetadataBytes(original)
        assertNotNull("Valid PNG must return scrubbed bytes", scrubbed)
        val outStr = String(scrubbed!!, Charsets.ISO_8859_1)

        assertTrue("IHDR must be preserved", outStr.contains("IHDR"))
        assertTrue("IDAT must be preserved", outStr.contains("IDAT"))
        assertTrue("IEND must be preserved", outStr.contains("IEND"))
        assertFalse("tEXt chunk must be stripped", outStr.contains("SecretPrompt_2026"))
        assertFalse("iTXt chunk must be stripped", outStr.contains("SecretUser"))
        assertFalse("eXIf chunk must be stripped", outStr.contains("ExifGPSData123"))
        assertFalse("tIME chunk must be stripped", outStr.contains("tIME"))

        // Non-PNG bytes must return null safely
        assertNull(PrivacyRedactionMath.stripPngMetadataBytes("not a png".toByteArray()))

        // F1: PNG chunk metadata inspector must detect AI prompt, author, EXIF & timestamp
        val findings = PrivacyRedactionMath.inspectPngMetadataStream(original.inputStream())
        assertTrue("Inspector should find >= 4 PNG metadata chunks, got ${findings.size}", findings.size >= 4)
        assertTrue("Inspector should report Comment/Prompt value", findings.any { it.valuePreview.contains("SecretPrompt_2026") && it.isHighRisk })
        assertTrue("Inspector should report PNG:EXIF as high risk", findings.any { it.key == "PNG:EXIF" && it.isHighRisk })

        // Re-inspecting scrubbed PNG must return 0 findings!
        val afterFindings = PrivacyRedactionMath.inspectPngMetadataStream(scrubbed.inputStream())
        assertTrue("Scrubbed PNG must have 0 metadata findings, got $afterFindings", afterFindings.isEmpty())
    }

    @Test
    fun brushStrokeRedaction_codecAndCapsuleMaskDestroyOnlyStrokePixels() {
        val w = 160
        val h = 160
        val base = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (((x / 2) + (y / 2)) % 2 == 0) rgb(15, 15, 15) else rgb(240, 240, 240)
        }
        val pixels = base.copyOf()
        val strokes = listOf(
            RedactionStroke(
                pageIndex = 0,
                points = listOf(0.20f to 0.25f, 0.80f to 0.25f),
                widthRatio = 0.08f,
                style = RedactionStyle.SOLID_BLACK
            ),
            RedactionStroke(
                pageIndex = 0,
                points = listOf(0.20f to 0.70f, 0.80f to 0.70f),
                widthRatio = 0.12f,
                style = RedactionStyle.MOSAIC
            )
        )
        val encoded = RedactionStroke.encodeList(strokes)
        val decoded = RedactionStroke.decodeList(encoded)
        assertEquals(2, decoded.size)
        assertEquals(RedactionStyle.MOSAIC, decoded[1].style)

        PrivacyRedactionMath.applyRedactionsInPlace(pixels, w, h, emptyList(), decoded)

        // Solid black stroke center (x=80, y=40) must be pure redaction black
        assertEquals(0xFF111318.toInt(), pixels[40 * w + 80])
        // Mosaic stroke center (x=80, y=112) must average checkerboard to mid-gray
        val mosaicLum = pixels[112 * w + 80] and 0xFF
        assertTrue("Mosaic brush should average high-contrast pixels (70..185), got $mosaicLum", mosaicLum in 70..185)
        // Untouched middle pixel (x=80, y=75) must remain 100% bit-exact
        assertEquals("Pixel outside brush strokes must stay untouched", base[75 * w + 80], pixels[75 * w + 80])

        // F3: Previewable entry classification
        assertTrue(ArchiveConverter.isTextPreviewable("docs/readme.md"))
        assertTrue(ArchiveConverter.isImagePreviewable("photos/id.jpg"))
        assertFalse(ArchiveConverter.isPreviewableEntry("bin/app.apk"))
    }

    @Test
    fun routeCWorkspaceSpecs_andAll5Languages_areComplete() {
        val redactSpec = ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT.spec()
        assertTrue(redactSpec.isPrivacyRedactWorkspace)
        assertTrue(redactSpec.accepts(FileFormat.JPG))
        assertTrue(redactSpec.accepts(FileFormat.PDF))
        val pdfStaged = listOf(ImportedFileItem("1", "id.pdf", FileFormat.PDF, 100L, "100 B"))
        assertEquals(FileFormat.PDF, redactSpec.resolveTargets(pdfStaged).first())

        val scrubSpec = ToolWorkspaceId.WORKFLOW_STRIP_EXIF.spec()
        assertTrue(scrubSpec.isMetadataScrubWorkspace)
        assertTrue(scrubSpec.accepts(FileFormat.JPG))
        assertTrue(scrubSpec.accepts(FileFormat.PNG))
        assertTrue(scrubSpec.accepts(FileFormat.PDF))
        assertTrue(scrubSpec.accepts(FileFormat.MP4))
        assertTrue(scrubSpec.accepts(FileFormat.MP3))
        assertTrue(scrubSpec.accepts(FileFormat.FLAC))
        assertEquals(listOf(FileFormat.PDF), scrubSpec.resolveTargets(pdfStaged))

        AppLanguage.entries.forEach { lang ->
            val rc = stringsForLanguage(lang).routeC
            assertTrue("Redact title blank for $lang", rc.toolWsRedactTitle.isNotBlank())
            assertTrue("Scrub title blank for $lang", rc.toolWsScrubTitle.isNotBlank())
            assertTrue(rc.redactAction("PDF", 2).isNotBlank())
            assertTrue(rc.scrubAction(3).isNotBlank())
            assertTrue(rc.archiveBrowserCountBadge(2, 5).isNotBlank())
            assertTrue(rc.archiveExtractSelectedAction(2).isNotBlank())
            assertTrue(rc.archiveAes256Badge.isNotBlank())
            assertTrue(rc.redactToolBrush.isNotBlank())
            assertTrue(rc.inspectFindingsBadge(3).isNotBlank())
            assertTrue(rc.archivePreviewDesc.isNotBlank())
        }
    }
}
