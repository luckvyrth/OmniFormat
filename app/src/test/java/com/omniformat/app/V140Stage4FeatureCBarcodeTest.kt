package com.omniformat.app

import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.omniformat.app.data.engine.BarcodeCodecEngine
import com.omniformat.app.domain.model.BarcodeFormatOption
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.QrEccLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Pure JVM unit tests for Stage 4-4 Feature C (offline ZXing QR/barcode codec and panel guardrails).
 */
class V140Stage4FeatureCBarcodeTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate project file '$relativePath' from ${File("").absolutePath}")
    }

    private fun toLuminanceSource(
        matrix: BitMatrix,
        fgArgb: Long = 0xFF000000L,
        bgArgb: Long = 0xFFFFFFFFL
    ): RGBLuminanceSource {
        val pixels = BarcodeCodecEngine.bitMatrixToPixels(matrix, fgArgb, bgArgb)
        return RGBLuminanceSource(matrix.width, matrix.height, pixels)
    }

    @Test
    fun validatePayload_checksAllFourFormats() {
        // QR Code
        assertTrue(BarcodeCodecEngine.validatePayload("https://omniformat.app", BarcodeFormatOption.QR_CODE))
        assertTrue(BarcodeCodecEngine.validatePayload("你好，世界 Offline QR", BarcodeFormatOption.QR_CODE))
        assertFalse(BarcodeCodecEngine.validatePayload("", BarcodeFormatOption.QR_CODE))
        assertFalse(BarcodeCodecEngine.validatePayload("   ", BarcodeFormatOption.QR_CODE))
        assertFalse(BarcodeCodecEngine.validatePayload("a".repeat(3000), BarcodeFormatOption.QR_CODE))

        // Code 128
        assertTrue(BarcodeCodecEngine.validatePayload("OMNI-128-TEST", BarcodeFormatOption.CODE_128))
        assertFalse(BarcodeCodecEngine.validatePayload("", BarcodeFormatOption.CODE_128))
        assertFalse(BarcodeCodecEngine.validatePayload("中文不支持Code128", BarcodeFormatOption.CODE_128))
        assertFalse(BarcodeCodecEngine.validatePayload("A".repeat(81), BarcodeFormatOption.CODE_128))

        // EAN-13
        assertTrue(BarcodeCodecEngine.validatePayload("590123412345", BarcodeFormatOption.EAN_13))
        assertTrue(BarcodeCodecEngine.validatePayload("5901234123457", BarcodeFormatOption.EAN_13))
        assertFalse(BarcodeCodecEngine.validatePayload("5901234123458", BarcodeFormatOption.EAN_13))
        assertFalse(BarcodeCodecEngine.validatePayload("12345", BarcodeFormatOption.EAN_13))
        assertFalse(BarcodeCodecEngine.validatePayload("59012341234A", BarcodeFormatOption.EAN_13))
        assertEquals(7, BarcodeCodecEngine.computeEan13CheckDigit("590123412345"))
        assertEquals("5901234123457", BarcodeCodecEngine.normalizeEan13("590123412345"))

        // PDF417
        assertTrue(BarcodeCodecEngine.validatePayload("PDF417 offline payload 12345", BarcodeFormatOption.PDF_417))
        assertFalse(BarcodeCodecEngine.validatePayload("", BarcodeFormatOption.PDF_417))
        assertFalse(BarcodeCodecEngine.validatePayload("x".repeat(1200), BarcodeFormatOption.PDF_417))
    }

    @Test
    fun roundTrip_qrCodeAllEccLevelsAndInvertedSource() {
        val payload = "https://github.com/omniformat?lang=zh-CN&note=离线二维码"
        for (ecc in QrEccLevel.entries) {
            val matrix = BarcodeCodecEngine.encodeToBitMatrix(
                payload = payload,
                format = BarcodeFormatOption.QR_CODE,
                qrEcc = ecc,
                width = 480,
                height = 480
            )
            val decoded = BarcodeCodecEngine.decodeLuminanceSource(toLuminanceSource(matrix))
            assertNotNull("QR decode failed for ECC=$ecc", decoded)
            assertEquals(payload, decoded!!.first)
            assertEquals("QR_CODE", decoded.second)
        }

        // Inverted color fallback (white modules on black background)
        val invertedMatrix = BarcodeCodecEngine.encodeToBitMatrix(
            payload = "INVERTED-QR-OK",
            format = BarcodeFormatOption.QR_CODE,
            qrEcc = QrEccLevel.M,
            width = 400,
            height = 400
        )
        val invertedDecoded = BarcodeCodecEngine.decodeLuminanceSource(
            toLuminanceSource(invertedMatrix, fgArgb = 0xFFFFFFFFL, bgArgb = 0xFF000000L)
        )
        assertNotNull("Inverted QR decode must succeed via source.invert()", invertedDecoded)
        assertEquals("INVERTED-QR-OK", invertedDecoded!!.first)
        assertEquals("QR_CODE", invertedDecoded.second)
    }

    @Test
    fun roundTrip_code128Ean13AndPdf417() {
        // CODE_128
        val code128Payload = "OMNI-2027-CODE128"
        val (c128W, c128H) = BarcodeCodecEngine.recommendedDimensions(BarcodeFormatOption.CODE_128, 640)
        val c128Matrix = BarcodeCodecEngine.encodeToBitMatrix(
            payload = code128Payload,
            format = BarcodeFormatOption.CODE_128,
            qrEcc = QrEccLevel.M,
            width = c128W,
            height = c128H
        )
        val c128Decoded = BarcodeCodecEngine.decodeLuminanceSource(toLuminanceSource(c128Matrix))
        assertNotNull("Code 128 decode failed", c128Decoded)
        assertEquals(code128Payload, c128Decoded!!.first)
        assertEquals("CODE_128", c128Decoded.second)

        // EAN_13 with 12-digit auto check digit
        val (eanW, eanH) = BarcodeCodecEngine.recommendedDimensions(BarcodeFormatOption.EAN_13, 640)
        val ean12Matrix = BarcodeCodecEngine.encodeToBitMatrix(
            payload = "590123412345",
            format = BarcodeFormatOption.EAN_13,
            qrEcc = QrEccLevel.M,
            width = eanW,
            height = eanH
        )
        val ean12Decoded = BarcodeCodecEngine.decodeLuminanceSource(toLuminanceSource(ean12Matrix))
        assertNotNull("EAN-13 (12-digit) decode failed", ean12Decoded)
        assertEquals("5901234123457", ean12Decoded!!.first)
        assertEquals("EAN_13", ean12Decoded.second)

        // EAN_13 with invalid 13-digit checksum must throw ConversionException(InvalidParameters)
        try {
            BarcodeCodecEngine.encodeToBitMatrix(
                payload = "5901234123458",
                format = BarcodeFormatOption.EAN_13,
                qrEcc = QrEccLevel.M,
                width = eanW,
                height = eanH
            )
            fail("Expected ConversionException for invalid EAN-13 check digit")
        } catch (e: ConversionException) {
            assertTrue(
                "Expected InvalidParameters, got ${e.error}",
                e.error is ConversionError.InvalidParameters
            )
        }

        // PDF_417
        val pdfPayload = "OmniFormat Stage 4-4 PDF417 Payload #01"
        val (pdfW, pdfH) = BarcodeCodecEngine.recommendedDimensions(BarcodeFormatOption.PDF_417, 720)
        val pdfMatrix = BarcodeCodecEngine.encodeToBitMatrix(
            payload = pdfPayload,
            format = BarcodeFormatOption.PDF_417,
            qrEcc = QrEccLevel.M,
            width = pdfW,
            height = pdfH
        )
        val pdfDecoded = BarcodeCodecEngine.decodeLuminanceSource(toLuminanceSource(pdfMatrix))
        assertNotNull("PDF417 decode failed", pdfDecoded)
        assertEquals(pdfPayload, pdfDecoded!!.first)
        assertEquals("PDF_417", pdfDecoded.second)
    }

    @Test
    fun bitMatrixToSvg_emitsValidClosedSvgWithCustomColors() {
        val matrix = BarcodeCodecEngine.encodeToBitMatrix(
            payload = "SVG-VECTOR-TEST",
            format = BarcodeFormatOption.QR_CODE,
            qrEcc = QrEccLevel.M,
            width = 160,
            height = 160
        )
        val svg = BarcodeCodecEngine.bitMatrixToSvg(
            matrix = matrix,
            fgArgb = 0xFF0F2C59L,
            bgArgb = 0xFFFFFFFFL
        )
        assertTrue(svg.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"))
        assertTrue(svg.contains("<svg xmlns=\"http://www.w3.org/2000/svg\""))
        assertTrue(svg.contains("viewBox=\"0 0 160 160\""))
        assertTrue(svg.contains("width=\"160\""))
        assertTrue(svg.contains("height=\"160\""))
        assertTrue(svg.contains("fill=\"#FFFFFF\""))
        assertTrue(svg.contains("fill=\"#0F2C59\""))
        assertTrue(svg.contains("<path "))
        assertTrue(svg.endsWith("</svg>"))

        // Empty BitMatrix must still emit valid closed SVG
        val emptySvg = BarcodeCodecEngine.bitMatrixToSvg(
            matrix = BitMatrix(32, 32),
            fgArgb = 0xFF000000L,
            bgArgb = 0xFFFFFFFFL
        )
        assertTrue(emptySvg.contains("<rect width=\"32\" height=\"32\""))
        assertFalse(emptySvg.contains("<path "))
        assertTrue(emptySvg.endsWith("</svg>"))
    }

    @Test
    fun qrBarcodeWorkspacePanel_obeysUiGuardrails() {
        val panelFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/QrBarcodeWorkspacePanel.kt")
        val src = panelFile.readText(Charsets.UTF_8)

        assertFalse("QrBarcodeWorkspacePanel.kt must not use RoundedCornerShape(", src.contains("RoundedCornerShape("))
        assertFalse(
            "QrBarcodeWorkspacePanel.kt must not reference androidx.compose.material.icons",
            src.contains("androidx.compose.material.icons")
        )
        assertFalse(
            "QrBarcodeWorkspacePanel.kt must not reference Material Icons.* symbols",
            Regex("""\bIcons\.(?:AutoMirrored\.)?(?:Rounded|Filled|Outlined|Sharp|TwoTone)\.\w+""").containsMatchIn(src)
        )
        assertTrue(src.contains("LiquidGlassCapsuleSelector"))
        assertTrue(src.contains("omniMinTouchTarget()"))
        assertTrue(src.contains("OmniUiIcons."))
        assertTrue(src.contains("BarcodeColorPresets"))
    }
}
