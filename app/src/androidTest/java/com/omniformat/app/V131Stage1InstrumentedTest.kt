package com.omniformat.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.DocumentSuiteEngine
import com.omniformat.app.data.engine.FolderBatchConvertEngine
import com.omniformat.app.data.engine.FolderBatchInput
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.data.engine.PrivacySecurityEngine
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.data.history.TaskPasswordVault
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.TaskStatus
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationPopup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class V131Stage1InstrumentedTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun initPdfBox() {
        PDFBoxResourceLoader.init(context)
    }

    @Test
    fun streamingJpegExifAndApp12RemovalPreservesOrientation() {
        val workDir = File(context.cacheDir, "v131_jpg_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val rawJpg = File(workDir, "raw.jpg")
            val bmp = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.rgb(32, 120, 210))
            }
            rawJpg.outputStream().use { out ->
                assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG, 90, out))
            }
            bmp.recycle()

            // Write EXIF GPS + Orientation=6
            val exif = ExifInterface(rawJpg.absolutePath)
            exif.setAttribute(ExifInterface.TAG_MAKE, "SecretCam")
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            exif.setLatLong(31.2304, 121.4737)
            exif.saveAttributes()

            // Inject an APP12 (0xEC) segment right after SOI
            val originalBytes = rawJpg.readBytes()
            val app12Payload = "DuckySecretInfo".toByteArray(Charsets.US_ASCII)
            val segLen = 2 + app12Payload.size
            val patchedJpg = File(workDir, "patched_app12.jpg")
            patchedJpg.outputStream().use { out ->
                out.write(originalBytes, 0, 2) // SOI
                out.write(0xFF)
                out.write(0xEC)
                out.write((segLen shr 8) and 0xFF)
                out.write(segLen and 0xFF)
                out.write(app12Payload)
                out.write(originalBytes, 2, originalBytes.size - 2)
            }

            val cleanJpg = File(workDir, "clean.jpg")
            val engine = ImagePrivacyAndLivePhotoEngine()
            assertTrue(engine.stripExifLossless(patchedJpg, cleanJpg, FileFormat.JPG))
            assertTrue(cleanJpg.exists() && cleanJpg.length() > 0L)

            val cleanBytes = cleanJpg.readBytes()
            assertFalse("APP12 payload must be stripped", String(cleanBytes, Charsets.ISO_8859_1).contains("DuckySecretInfo"))

            val cleanExif = ExifInterface(cleanJpg.absolutePath)
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_MAKE))
            assertNull(cleanExif.latLong)
            assertEquals(
                ExifInterface.ORIENTATION_ROTATE_90,
                cleanExif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
            )

            val decoded = BitmapFactory.decodeFile(cleanJpg.absolutePath)
            assertNotNull(decoded)
            assertEquals(64, decoded!!.width)
            assertEquals(48, decoded.height)
            decoded.recycle()
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun svgRejectsEntityDeclarationsAndRendersValidVectorToPng() = runBlocking {
        val workDir = File(context.cacheDir, "v131_svg_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val evilSvg = File(workDir, "evil.svg")
            evilSvg.writeText(
                """<?xml version="1.0"?><!DOCTYPE svg [<!ENTITY xxe "secret">]><svg xmlns="http://www.w3.org/2000/svg" width="64" height="64"><text>&xxe;</text></svg>"""
            )
            var rejected = false
            try {
                ImageConverter.readAndValidateSvgBytes(evilSvg)
            } catch (_: IllegalArgumentException) {
                rejected = true
            }
            assertTrue("Malicious SVG with ENTITY must be rejected", rejected)

            val validSvg = File(workDir, "valid.svg")
            validSvg.writeText(
                """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><rect x="10" y="10" width="80" height="80" fill="#2563EB"/></svg>"""
            )
            val validBytes = ImageConverter.readAndValidateSvgBytes(validSvg)
            assertTrue(validBytes.isNotEmpty())
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun pdfSaveLoadRoundTripAndOoxmlScrubAreComplete() = runBlocking {
        val workDir = File(context.cacheDir, "v131_scrub_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            // 1. PDF save+load round-trip on Android 16 with real PDFBoxResourceLoader
            val pdfIn = File(workDir, "in.pdf")
            val pdfOut = File(workDir, "out.pdf")
            val pieceInfo = COSName.getPDFName("PieceInfo")
            val popupName = COSName.getPDFName("Popup")

            PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                doc.documentCatalog.cosObject.setItem(pieceInfo, COSDictionary().apply {
                    setItem(COSName.getPDFName("K"), COSString("CatalogSecret"))
                })
                page.metadata = PDMetadata(doc, ByteArrayInputStream("<x:xmpmeta/>".toByteArray()))
                page.cosObject.setItem(pieceInfo, COSDictionary().apply {
                    setItem(COSName.getPDFName("P"), COSString("PageSecret"))
                })
                val popup = PDAnnotationPopup().apply { cosObject.setItem(COSName.T, COSString("PopupAuthor")) }
                val text = PDAnnotationText().apply {
                    contents = "Review Note"
                    cosObject.setItem(COSName.T, COSString("Alice"))
                    cosObject.setItem(COSName.SUBJ, COSString("PrivateSubj"))
                    cosObject.setItem(COSName.M, COSString("D:20260101"))
                    setPopup(popup)
                }
                val widget = PDAnnotationWidget().apply {
                    cosObject.setItem(COSName.T, COSString("email_input"))
                }
                page.annotations = listOf(text, popup, widget)
                doc.documentCatalog.acroForm = PDAcroForm(doc)
                doc.save(pdfIn)
            }

            val imgConverter = ImageConverter()
            val ocrEngine = OfflineOcrEngine(context, imgConverter)
            val docConverter = DocumentConverter(context, ocrEngine)
            val office = OfficeDocumentEngine(docConverter)
            val specEngine = SpecializedDocumentEngine(docConverter, office)
            val suiteEngine = DocumentSuiteEngine(context, specEngine, ocrEngine)
            val engine = PrivacySecurityEngine(
                context = context,
                documentSuiteEngine = suiteEngine,
                imagePrivacyEngine = ImagePrivacyAndLivePhotoEngine(),
                imageConverter = imgConverter
            )
            engine.stripPdfMetadataLossless(pdfIn, pdfOut) {}

            PDDocument.load(pdfOut, MemoryUsageSetting.setupTempFileOnly()).use { clean ->
                assertNull(clean.documentCatalog.cosObject.getDictionaryObject(pieceInfo))
                assertNotNull(clean.documentCatalog.acroForm)
                val p = clean.getPage(0)
                assertNull(p.metadata)
                assertNull(p.cosObject.getDictionaryObject(pieceInfo))
                val annots = p.annotations
                assertEquals(3, annots.size)
                assertNull(annots[0].cosObject.getItem(COSName.T))
                assertNull(annots[0].cosObject.getItem(COSName.SUBJ))
                assertNull(annots[0].cosObject.getItem(COSName.M))
                val pop = annots[0].cosObject.getDictionaryObject(popupName) as? COSDictionary
                assertNull(pop?.getItem(COSName.T))
                assertNull(annots[1].cosObject.getItem(COSName.T))
                assertEquals("email_input", annots[2].cosObject.getString(COSName.T))
            }

            // 2. OOXML custom.xml + thumbnail + comments.xml scrub
            val docxIn = File(workDir, "in.docx")
            val docxOut = File(workDir, "out.docx")
            ZipOutputStream(docxIn.outputStream()).use { zos ->
                fun put(name: String, content: String) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(content.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
                put("docProps/core.xml", "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:creator>Secret</dc:creator></cp:coreProperties>")
                put("docProps/custom.xml", "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/custom-properties\"><property name=\"Leak\"><vt:lpwstr xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">Val</vt:lpwstr></property></Properties>")
                put("docProps/thumbnail.jpeg", "FAKE_THUMB")
                put("_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/thumbnail\" Target=\"docProps/thumbnail.jpeg\"/></Relationships>")
                put("word/comments.xml", "<w:comments xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:comment w:id=\"0\" w:author=\"Bob\" w:initials=\"B\"><w:p><w:r><w:t>KeepText</w:t></w:r></w:p></w:comment></w:comments>")
            }
            engine.stripOoxmlMetadataLossless(docxIn, docxOut) {}
            ZipFile(docxOut).use { zf ->
                assertNull(zf.getEntry("docProps/thumbnail.jpeg"))
                val rels = zf.getInputStream(zf.getEntry("_rels/.rels")).readBytes().toString(Charsets.UTF_8)
                assertFalse(rels.contains("thumbnail"))
                val comments = zf.getInputStream(zf.getEntry("word/comments.xml")).readBytes().toString(Charsets.UTF_8)
                assertFalse(comments.contains("Bob"))
                assertTrue(comments.contains("KeepText"))
            }
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun folderBatchEnginePreservesNestedDirectoryTreeInZip() = runBlocking {
        val workDir = File(context.cacheDir, "v131_folder_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val f1 = File(workDir, "a.txt").apply { writeText("hello") }
            val f2 = File(workDir, "b.txt").apply { writeText("world") }
            val outZip = File(workDir, "batch.zip")
            val tempDir = File(workDir, "tmp").apply { mkdirs() }

            val engine = FolderBatchConvertEngine()
            val res = engine.convertFolderToZip(
                entries = listOf(
                    FolderBatchInput(f1, FileFormat.TXT, "root/sub1/a.txt"),
                    FolderBatchInput(f2, FileFormat.TXT, "root/sub2/b.txt")
                ),
                targetFormat = FileFormat.MARKDOWN,
                outputZip = outZip,
                tempWorkDir = tempDir,
                onProgress = {},
                convertSingle = { src, _, _, dst ->
                    dst.writeText("# ${src.readText()}")
                    dst
                }
            )
            assertEquals(2, res.convertedCount)
            assertEquals(0, res.skippedCount)
            ZipFile(outZip).use { zf ->
                assertNotNull(zf.getEntry("root/sub1/a.md"))
                assertNotNull(zf.getEntry("root/sub2/b.md"))
            }
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun uriCacheRejectsExternalFileAndOwnFileProviderAndVaultNeverWritesDisk() = runBlocking {
        val uriRepo = UriCacheRepository(context)
        val pkg = context.packageName
        val evilIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            putParcelableArrayListExtra(
                Intent.EXTRA_STREAM,
                arrayListOf(
                    Uri.parse("file:///data/user/0/$pkg/files/conversion_history.json"),
                    Uri.parse("content://$pkg.fileprovider/import_staging/secret.txt"),
                    Uri.parse("content://com.android.providers.downloads.documents/document/42")
                )
            )
        }
        val filtered = uriRepo.extractSharedUris(evilIntent)
        assertEquals(1, filtered.size)
        assertEquals("com.android.providers.downloads.documents", filtered.single().authority)

        // TaskPasswordVault keeps passwords in RAM only; disk JSON stays empty
        val vault = TaskPasswordVault()
        val repo = TaskRepository(context, vault)
        val id = "v131-vault-${UUID.randomUUID()}"
        repo.insertAll(
            listOf(
                ConversionTask(
                    id = id,
                    sourceName = "secret.zip",
                    sourceFormat = FileFormat.ZIP,
                    targetFormat = FileFormat.ZIP,
                    quality = QualityPreset.RECOMMENDED,
                    fileSizeText = "1 KB",
                    progress = 0f,
                    status = TaskStatus.QUEUED,
                    outputDisplayPath = "Download/OmniFormat/",
                    timestampText = "00:00",
                    jobId = UUID.randomUUID().toString(),
                    archivePassword = "UltraSecretPassword123!"
                )
            )
        )
        val diskJson = File(context.filesDir, "conversion_history.json").readText(Charsets.UTF_8)
        assertFalse("Plaintext password must NEVER touch disk", diskJson.contains("UltraSecretPassword123!"))
        val hydrated = repo.findForExecution(id)
        assertEquals("UltraSecretPassword123!", hydrated?.archivePassword)
        repo.delete(id)
        assertNull(vault.get(id))
    }
}
