package com.omniformat.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.ArchiveEntryPreview
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.DocumentSuiteEngine
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.data.engine.PrivacySecurityEngine
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.RedactionBox
import com.omniformat.app.domain.model.RedactionStyle
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.CRC32

@RunWith(AndroidJUnit4::class)
class RouteCPrivacySecurityInstrumentedTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var workDir: File
    private lateinit var privacyEngine: PrivacySecurityEngine
    private lateinit var archiveConverter: ArchiveConverter

    @Before
    fun setUp() {
        PDFBoxResourceLoader.init(context.applicationContext)
        workDir = File(context.cacheDir, "routec_test_${UUID.randomUUID()}").apply { mkdirs() }
        val imgConverter = ImageConverter()
        val ocrEngine = OfflineOcrEngine(context, imgConverter)
        val docConverter = DocumentConverter(context, ocrEngine)
        val office = OfficeDocumentEngine(docConverter)
        val specEngine = SpecializedDocumentEngine(docConverter, office)
        val suiteEngine = DocumentSuiteEngine(context, specEngine, ocrEngine)
        privacyEngine = PrivacySecurityEngine(
            context = context,
            documentSuiteEngine = suiteEngine,
            imagePrivacyEngine = ImagePrivacyAndLivePhotoEngine(),
            imageConverter = imgConverter
        )
        archiveConverter = ArchiveConverter()
    }

    private fun createTwoPageSensitivePdf(file: File): File {
        PDDocument().use { doc ->
            val info = PDDocumentInformation().apply {
                author = "SecretAuthorName"
                creator = "SecretCreatorApp"
                title = "ConfidentialContract"
                subject = "InternalOnly"
            }
            doc.documentInformation = info
            val xmp = """<?xpacket begin="" id="W5M0MpCehiHzreSzNTczkc9d"?><x:xmpmeta xmlns:x="adobe:ns:meta/">SecretXMP</x:xmpmeta><?xpacket end="w"?>"""
            doc.documentCatalog.metadata = PDMetadata(doc, xmp.byteInputStream(Charsets.UTF_8))

            // Page 1: contains sensitive ID number to be redacted
            val p1 = PDPage(PDRectangle.A4)
            doc.addPage(p1)
            PDPageContentStream(doc, p1).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA_BOLD, 18f)
                cs.newLineAtOffset(72f, 700f)
                cs.showText("SECRET_PHONE_13800138000")
                cs.endText()
            }

            // Page 2: untouched public summary page that must stay 100% lossless vector
            val p2 = PDPage(PDRectangle.A4)
            doc.addPage(p2)
            PDPageContentStream(doc, p2).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA_BOLD, 18f)
                cs.newLineAtOffset(72f, 700f)
                cs.showText("PUBLIC_VECTOR_PAGE_TWO")
                cs.endText()
            }
            doc.save(file)
        }
        return file
    }

    private fun injectPngTextChunk(pngBytes: ByteArray, keyword: String, text: String): ByteArray {
        val payload = "$keyword\u0000$text".toByteArray(Charsets.US_ASCII)
        val type = "tEXt".toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(type); update(payload) }.value.toInt()
        val chunk = ByteBuffer.allocate(12 + payload.size).apply {
            putInt(payload.size); put(type); put(payload); putInt(crc)
        }.array()
        // Insert right before the final 12-byte IEND chunk
        val iendOffset = pngBytes.size - 12
        val out = ByteArrayOutputStream(pngBytes.size + chunk.size)
        out.write(pngBytes, 0, iendOffset)
        out.write(chunk)
        out.write(pngBytes, iendOffset, 12)
        return out.toByteArray()
    }

    @Test
    fun pdfPrivacyRedaction_permanentlyDestroysPage1TextAndKeepsPage2VectorLossless() = runBlocking {
        val srcPdf = createTwoPageSensitivePdf(File(workDir, "sensitive.pdf"))
        val redactedPdf = File(workDir, "redacted.pdf")

        privacyEngine.runPrivacyRedaction(
            sourceFile = srcPdf,
            sourceFormat = FileFormat.PDF,
            targetFormat = FileFormat.PDF,
            boxes = listOf(
                RedactionBox(
                    pageIndex = 0,
                    left = 0.08f,
                    top = 0.10f,
                    right = 0.85f,
                    bottom = 0.25f,
                    style = RedactionStyle.MOSAIC
                )
            ),
            quality = QualityPreset.RECOMMENDED,
            outputFile = redactedPdf,
            onProgress = {}
        )

        assertTrue("Redacted PDF must exist", redactedPdf.exists() && redactedPdf.length() > 3000L)
        PDDocument.load(redactedPdf).use { doc ->
            assertEquals(2, doc.numberOfPages)
            val stripper = PDFTextStripper()
            stripper.startPage = 1
            stripper.endPage = 1
            val page1Text = stripper.getText(doc).trim()
            assertFalse(
                "Page 1 sensitive text must be permanently flattened/destroyed, got: $page1Text",
                page1Text.contains("13800138000") || page1Text.contains("SECRET_PHONE")
            )

            stripper.startPage = 2
            stripper.endPage = 2
            val page2Text = stripper.getText(doc)
            assertTrue(
                "Page 2 untouched vector text must stay 100% extractable, got: $page2Text",
                page2Text.contains("PUBLIC_VECTOR_PAGE_TWO")
            )
            // Metadata must also be scrubbed on redacted output
            assertNull(doc.documentInformation.author)
            assertNull(doc.documentCatalog.metadata)
        }
    }

    @Test
    fun allFormatMetadataScrub_stripsPngTextPdfInfoXmpAndMp3AudioTagsLosslessly() = runBlocking {
        // 1. PNG lossless chunk scrub
        val bmp = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 120, 220)) }
        val basePngBytes = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        bmp.recycle()
        val dirtyPng = File(workDir, "dirty.png").apply {
            writeBytes(injectPngTextChunk(basePngBytes, "Prompt", "SDXL_SECRET_PROMPT_XYZ"))
        }
        val cleanPng = File(workDir, "clean.png")
        privacyEngine.scrubMetadata(dirtyPng, FileFormat.PNG, FileFormat.PNG, QualityPreset.LOSSLESS, cleanPng) {}
        assertTrue(cleanPng.exists() && cleanPng.length() > 0L)
        assertFalse(
            "PNG tEXt prompt must be completely wiped",
            String(cleanPng.readBytes(), Charsets.ISO_8859_1).contains("SDXL_SECRET_PROMPT_XYZ")
        )
        val decodedPng = BitmapFactory.decodeFile(cleanPng.absolutePath)
        assertTrue("Scrubbed PNG must decode cleanly", decodedPng != null && decodedPng.width == 120)
        decodedPng?.recycle()

        // 2. PDF Info & XMP scrub preserving vector text
        val dirtyPdf = createTwoPageSensitivePdf(File(workDir, "dirty_meta.pdf"))
        val cleanPdf = File(workDir, "clean_meta.pdf")
        privacyEngine.scrubMetadata(dirtyPdf, FileFormat.PDF, FileFormat.PDF, QualityPreset.LOSSLESS, cleanPdf) {}
        PDDocument.load(cleanPdf).use { doc ->
            assertNull("PDF Author must be cleared", doc.documentInformation.author)
            assertNull("PDF Creator must be cleared", doc.documentInformation.creator)
            assertNull("PDF Title must be cleared", doc.documentInformation.title)
            assertNull("PDF XMP metadata must be removed", doc.documentCatalog.metadata)
            val text = PDFTextStripper().getText(doc)
            assertTrue("Original PDF text must stay intact", text.contains("PUBLIC_VECTOR_PAGE_TWO"))
        }

        // 3. Audio MP3 tag scrub via FFmpeg -map_metadata -1 -c copy
        val dirtyMp3 = File(workDir, "tagged.mp3")
        val genCmd = "-y -f lavfi -i sine=frequency=440:duration=1 -c:a libmp3lame -b:a 128k " +
            "-metadata title=\"TOP_SECRET_TITLE\" -metadata artist=\"HIDDEN_ARTIST\" \"${dirtyMp3.absolutePath}\""
        val genSession = FFmpegKit.execute(genCmd)
        assertTrue("Test MP3 generation must succeed", ReturnCode.isSuccess(genSession.returnCode) && dirtyMp3.exists())
        assertTrue(
            "Generated MP3 should contain secret metadata before scrub",
            String(dirtyMp3.readBytes(), Charsets.ISO_8859_1).contains("TOP_SECRET_TITLE")
        )

        val cleanMp3 = File(workDir, "clean.mp3")
        privacyEngine.scrubMetadata(dirtyMp3, FileFormat.MP3, FileFormat.MP3, QualityPreset.LOSSLESS, cleanMp3) {}
        assertTrue("Clean MP3 must exist", cleanMp3.exists() && cleanMp3.length() > 1000L)
        val cleanMp3Str = String(cleanMp3.readBytes(), Charsets.ISO_8859_1)
        assertFalse("MP3 title tag must be stripped", cleanMp3Str.contains("TOP_SECRET_TITLE"))
        assertFalse("MP3 artist tag must be stripped", cleanMp3Str.contains("HIDDEN_ARTIST"))
    }

    @Test
    fun aes256ZipBrowserAndSelectiveExtraction_listsAndExtractsOnlyCheckedEntries(): Unit = runBlocking {
        val f1 = File(workDir, "contract.txt").apply { writeText("Contract Payload Alpha") }
        val f2 = File(workDir, "photo.bin").apply { writeBytes(ByteArray(2048) { (it % 251).toByte() }) }
        val f3 = File(workDir, "notes.txt").apply { writeText("Private Notes Gamma") }

        val encZip = File(workDir, "vault_aes256.zip")
        archiveConverter.packFiles(
            sources = listOf(
                f1 to "docs/contract.txt",
                f2 to "media/photo.bin",
                f3 to "notes.txt"
            ),
            targetFormat = FileFormat.ZIP,
            quality = QualityPreset.RECOMMENDED,
            outputFile = encZip,
            password = "Omni#2026",
            onProgress = {}
        )
        assertTrue("Encrypted ZIP must be created", encZip.exists() && encZip.length() > 100L)

        // Verify zip4j actually encrypted entries with AES-256
        net.lingala.zip4j.ZipFile(encZip, "Omni#2026".toCharArray()).use { z ->
            assertTrue(z.isEncrypted)
            assertEquals(3, z.fileHeaders.size)
            z.fileHeaders.forEach { fh ->
                assertEquals(net.lingala.zip4j.model.enums.EncryptionMethod.AES, fh.encryptionMethod)
            }
        }

        // Verify listArchiveEntries returns all 3 sanitized entries
        val entries = archiveConverter.listArchiveEntries(
            sourceFile = encZip,
            sourceFormat = FileFormat.ZIP,
            sourceDisplayName = "vault_aes256.zip",
            password = "Omni#2026"
        )
        assertEquals(3, entries.size)
        assertTrue(entries.all { it.isEncrypted })
        assertTrue(entries.any { it.path == "docs/contract.txt" })
        assertTrue(entries.any { it.path == "notes.txt" })

        // Selectively extract ONLY 1 checked entry ("docs/contract.txt")
        val prefs = UserPreferencesRepository(context)
        val writer = MediaStoreOutputWriter(context, prefs)
        val result = archiveConverter.extractArchive(
            sourceFile = encZip,
            sourceFormat = FileFormat.ZIP,
            sourceDisplayName = "vault_aes256.zip",
            archiveBaseName = "rc_selective_${UUID.randomUUID().toString().take(6)}",
            outputWriter = writer,
            password = "Omni#2026",
            selectedEntries = setOf("docs/contract.txt"),
            onProgress = {}
        )
        assertTrue(
            "Selective extract display path should report exactly 1 file: ${result.displayPath}",
            result.displayPath.contains("(1 个文件)") || result.displayPath.contains("(1 files)")
        )
        assertEquals("Contract Payload Alpha".length.toLong(), result.outputSizeBytes)
        // Clean up the created MediaStore entry
        runCatching { context.contentResolver.delete(android.net.Uri.parse(result.contentUriString), null, null) }

        // F3: Zero-extract quick preview on AES-256 encrypted ZIP (text + wrong password error)
        val textPreview = archiveConverter.readEntryPreview(
            sourceFile = encZip,
            sourceFormat = FileFormat.ZIP,
            sourceDisplayName = "vault_aes256.zip",
            targetEntryPath = "docs/contract.txt",
            password = "Omni#2026"
        )
        assertTrue("Expected TextPreview, got $textPreview", textPreview is ArchiveEntryPreview.TextPreview)
        assertEquals("Contract Payload Alpha", (textPreview as ArchiveEntryPreview.TextPreview).content)

        val wrongPwdPreview = archiveConverter.readEntryPreview(
            sourceFile = encZip,
            sourceFormat = FileFormat.ZIP,
            sourceDisplayName = "vault_aes256.zip",
            targetEntryPath = "docs/contract.txt",
            password = "WrongPassword"
        )
        assertTrue("Wrong password must return ArchiveEntryPreview.Error", wrongPwdPreview is ArchiveEntryPreview.Error)
        Unit
    }

    @Test
    fun routeF_privacyInspectorDetectsPdfPngMp3BeforeScrubAndZeroAfterScrub(): Unit = runBlocking {
        // 1. Inspect dirty PDF -> finds Author/Creator/Title/XMP; scrub -> re-inspect finds 0!
        val dirtyPdf = createTwoPageSensitivePdf(File(workDir, "inspect_dirty.pdf"))
        val beforePdf = privacyEngine.inspectMetadata(dirtyPdf, FileFormat.PDF, "p1", "inspect_dirty.pdf")
        assertTrue("Dirty PDF inspector must detect Author & XMP, got ${beforePdf.findings}", beforePdf.hasHighRisk && beforePdf.findings.size >= 4)

        val cleanPdf = File(workDir, "inspect_clean.pdf")
        privacyEngine.scrubMetadata(dirtyPdf, FileFormat.PDF, FileFormat.PDF, QualityPreset.LOSSLESS, cleanPdf) {}
        val afterPdf = privacyEngine.inspectMetadata(cleanPdf, FileFormat.PDF, "p2", "inspect_clean.pdf")
        assertTrue("Scrubbed PDF must have 0 privacy findings, got ${afterPdf.findings}", !afterPdf.hasFindings)

        // 2. Inspect dirty MP3 -> finds title/artist; scrub -> re-inspect finds 0!
        val dirtyMp3 = File(workDir, "inspect_tag.mp3")
        val gen = FFmpegKit.execute(
            "-y -f lavfi -i sine=frequency=520:duration=1 -c:a libmp3lame -b:a 128k " +
                "-metadata title=\"PRIV_SONG\" -metadata artist=\"PRIV_SINGER\" \"${dirtyMp3.absolutePath}\""
        )
        assertTrue(ReturnCode.isSuccess(gen.returnCode))
        val beforeMp3 = privacyEngine.inspectMetadata(dirtyMp3, FileFormat.MP3, "m1", "inspect_tag.mp3")
        assertTrue("Dirty MP3 must report title/artist findings, got ${beforeMp3.findings}", beforeMp3.findings.any { it.valuePreview.contains("PRIV_SONG") })

        val cleanMp3 = File(workDir, "inspect_clean.mp3")
        privacyEngine.scrubMetadata(dirtyMp3, FileFormat.MP3, FileFormat.MP3, QualityPreset.LOSSLESS, cleanMp3) {}
        val afterMp3 = privacyEngine.inspectMetadata(cleanMp3, FileFormat.MP3, "m2", "inspect_clean.mp3")
        assertFalse(
            "Scrubbed MP3 must have no PRIV_SONG/PRIV_SINGER metadata, got ${afterMp3.findings}",
            afterMp3.findings.any { it.valuePreview.contains("PRIV_SONG") || it.valuePreview.contains("PRIV_SINGER") }
        )

        // 3. F-BUG-2 regression: transparent PNG with brush stroke exported to JPG must flatten onto WHITE, NOT black!
        val transPng = File(workDir, "trans_src.png")
        val bmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        transPng.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        val outJpg = File(workDir, "trans_redacted.jpg")
        privacyEngine.runPrivacyRedaction(
            sourceFile = transPng,
            sourceFormat = FileFormat.PNG,
            targetFormat = FileFormat.JPG,
            boxes = emptyList(),
            strokes = listOf(
                com.omniformat.app.domain.model.RedactionStroke(
                    pageIndex = 0,
                    points = listOf(0.50f to 0.50f, 0.70f to 0.50f),
                    widthRatio = 0.12f,
                    style = RedactionStyle.SOLID_BLACK
                )
            ),
            quality = QualityPreset.RECOMMENDED,
            outputFile = outJpg,
            onProgress = {}
        )
        val decoded = BitmapFactory.decodeFile(outJpg.absolutePath)!!
        val cornerPx = decoded.getPixel(5, 5)
        val strokePx = decoded.getPixel(65, 60)
        decoded.recycle()
        assertTrue("Transparent background exported to JPG must be WHITE (>=240), got R=${Color.red(cornerPx)}", Color.red(cornerPx) >= 240 && Color.green(cornerPx) >= 240)
        assertTrue("Brush stroke center must be dark black (<=35), got R=${Color.red(strokePx)}", Color.red(strokePx) <= 35)
        Unit
    }
}
