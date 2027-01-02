package com.omniformat.app

import com.omniformat.app.data.engine.FolderBatchConvertEngine
import com.omniformat.app.data.engine.FolderBatchInput
import com.omniformat.app.data.io.OcrTextExportHelper
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.work.ConversionNotifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipFile

class V131BatchAndFolderEngineTest {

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
    fun resolveOutputZipEntryPath_preservesNestedHierarchyAndCleansTraversal() {
        val used = mutableSetOf<String>()

        assertEquals(
            "photos/2027/trip/img01.jpg",
            FolderBatchConvertEngine.resolveOutputZipEntryPath(
                relativePath = "/photos\\2027/trip/img01.PNG",
                targetExtension = "jpg",
                usedLowerPaths = used
            )
        )
        assertEquals(
            "etc/passwd.md",
            FolderBatchConvertEngine.resolveOutputZipEntryPath(
                relativePath = "/../../etc/passwd.txt",
                targetExtension = ".md",
                usedLowerPaths = used
            )
        )
        assertEquals(
            "a/b/c/note.pdf",
            FolderBatchConvertEngine.resolveOutputZipEntryPath(
                relativePath = "a/./b/../c/note.txt",
                targetExtension = "pdf",
                usedLowerPaths = used
            )
        )
        assertEquals(
            "file.txt",
            FolderBatchConvertEngine.resolveOutputZipEntryPath(
                relativePath = "../../../",
                targetExtension = "txt",
                usedLowerPaths = used
            )
        )
        assertEquals(
            "archive/backup.zip",
            FolderBatchConvertEngine.resolveOutputZipEntryPath(
                relativePath = "archive/backup.tar.gz",
                targetExtension = "zip",
                usedLowerPaths = used
            )
        )
        assertEquals(
            "docs/.gitignore.txt",
            FolderBatchConvertEngine.resolveOutputZipEntryPath(
                relativePath = "docs/.gitignore",
                targetExtension = "txt",
                usedLowerPaths = used
            )
        )
    }

    @Test
    fun resolveOutputZipEntryPath_deduplicatesCaseInsensitively() {
        val used = mutableSetOf<String>()

        assertEquals(
            "docs/Report.jpg",
            FolderBatchConvertEngine.resolveOutputZipEntryPath("docs/Report.png", "jpg", used)
        )
        assertEquals(
            "docs/report_2.jpg",
            FolderBatchConvertEngine.resolveOutputZipEntryPath("docs/report.webp", "jpg", used)
        )
        assertEquals(
            "docs/REPORT_3.jpg",
            FolderBatchConvertEngine.resolveOutputZipEntryPath("docs/REPORT.heic", "jpg", used)
        )
        // Explicit collision with generated suffix advances cleanly
        assertEquals(
            "docs/report_2_2.jpg",
            FolderBatchConvertEngine.resolveOutputZipEntryPath("docs/report_2.png", "jpg", used)
        )
    }

    @Test
    fun convertFolderToZip_preservesStructureSkipsIncompatibleAndCleansTemp() = runBlocking {
        val root = Files.createTempDirectory("v131_folder_batch_ok").toFile()
        try {
            val engine = FolderBatchConvertEngine()
            val workDir = File(root, "work")
            val outZip = File(root, "out/result.zip")
            val srcA = File(root, "a.png").apply { writeText("img-a") }
            val srcBad1 = File(root, "bad1.mp3").apply { writeText("audio") }
            val srcBad2 = File(root, "bad2.wav").apply { writeText("audio2") }
            val srcB = File(root, "b.webp").apply { writeText("img-b") }
            val progressEvents = mutableListOf<Float>()

            val result = engine.convertFolderToZip(
                entries = listOf(
                    FolderBatchInput(srcBad1, FileFormat.MP3, "dir/Report.mp3"),
                    FolderBatchInput(srcA, FileFormat.PNG, "dir/Report.png"),
                    FolderBatchInput(srcBad2, FileFormat.WAV, "dir/sub/bad.wav"),
                    FolderBatchInput(srcB, FileFormat.WEBP, "dir\\report.webp")
                ),
                targetFormat = FileFormat.JPG,
                outputZip = outZip,
                tempWorkDir = workDir,
                onProgress = { progressEvents += it }
            ) { src, srcFmt, _, itemOut ->
                when (srcFmt) {
                    FileFormat.MP3 -> throw UnsupportedOperationException("audio -> jpg unsupported")
                    FileFormat.WAV -> throw ConversionException(ConversionError.UnsupportedConversion("WAV", "JPG"))
                    else -> {
                        itemOut.writeText("converted:${src.readText()}")
                        itemOut
                    }
                }
            }

            assertEquals(2, result.convertedCount)
            assertEquals(2, result.skippedCount)
            assertTrue(outZip.exists() && outZip.length() > 0L)
            assertEquals(1f, progressEvents.last(), 0.0001f)
            assertTrue("Temporary item files must be deleted", workDir.listFiles().orEmpty().isEmpty())

            ZipFile(outZip).use { zf ->
                val names = zf.entries().asSequence().map { it.name }.toList()
                // Skipped bad1.mp3 must not consume the primary "dir/Report.jpg" slot
                assertEquals(listOf("dir/Report.jpg", "dir/report_2.jpg"), names)
                assertEquals("converted:img-a", zf.getInputStream(zf.getEntry("dir/Report.jpg")).bufferedReader().use { it.readText() })
                assertEquals("converted:img-b", zf.getInputStream(zf.getEntry("dir/report_2.jpg")).bufferedReader().use { it.readText() })
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun convertFolderToZip_allSkippedThrowsAndDeletesOutputZip() = runBlocking {
        val root = Files.createTempDirectory("v131_folder_batch_all_skip").toFile()
        try {
            val engine = FolderBatchConvertEngine()
            val workDir = File(root, "work")
            val outZip = File(root, "all_skip.zip")
            val src = File(root, "only.mp3").apply { writeText("audio") }

            var thrown: Throwable? = null
            try {
                engine.convertFolderToZip(
                    entries = listOf(FolderBatchInput(src, FileFormat.MP3, "only.mp3")),
                    targetFormat = FileFormat.JPG,
                    outputZip = outZip,
                    tempWorkDir = workDir,
                    onProgress = {}
                ) { _, _, _, _ ->
                    throw UnsupportedOperationException("incompatible")
                }
            } catch (t: Throwable) {
                thrown = t
            }

            assertTrue("Expected ConversionException when all files skipped", thrown is ConversionException)
            assertEquals(ConversionError.EmptyDocument, (thrown as ConversionException).error)
            assertFalse("Incomplete output ZIP must be removed", outZip.exists())
            assertTrue("Temporary item files must be deleted", workDir.listFiles().orEmpty().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun convertFolderToZip_emptyEntriesThrowsWithoutCreatingZip() = runBlocking {
        val root = Files.createTempDirectory("v131_folder_batch_empty").toFile()
        try {
            val engine = FolderBatchConvertEngine()
            val outZip = File(root, "empty.zip")
            var thrown: Throwable? = null
            try {
                engine.convertFolderToZip(
                    entries = emptyList(),
                    targetFormat = FileFormat.JPG,
                    outputZip = outZip,
                    tempWorkDir = File(root, "work"),
                    onProgress = {}
                ) { _, _, _, out -> out }
            } catch (t: Throwable) {
                thrown = t
            }
            assertTrue(thrown is ConversionException)
            assertFalse(outZip.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun convertFolderToZip_cancellationRethrowsAndCleansOutputAndTemp() = runBlocking {
        val root = Files.createTempDirectory("v131_folder_batch_cancel").toFile()
        try {
            val engine = FolderBatchConvertEngine()
            val workDir = File(root, "work")
            val outZip = File(root, "cancelled.zip")
            val src1 = File(root, "a.png").apply { writeText("img1") }
            val src2 = File(root, "b.png").apply { writeText("img2") }

            var thrown: Throwable? = null
            try {
                engine.convertFolderToZip(
                    entries = listOf(
                        FolderBatchInput(src1, FileFormat.PNG, "a.png"),
                        FolderBatchInput(src2, FileFormat.PNG, "b.png")
                    ),
                    targetFormat = FileFormat.JPG,
                    outputZip = outZip,
                    tempWorkDir = workDir,
                    onProgress = {}
                ) { _, _, _, itemOut ->
                    if (itemOut.name.startsWith("folder_item_0_")) {
                        itemOut.writeText("ok")
                        itemOut
                    } else {
                        itemOut.writeText("partial")
                        throw CancellationException("user cancelled")
                    }
                }
            } catch (t: Throwable) {
                thrown = t
            }

            assertTrue("CancellationException must be rethrown directly", thrown is CancellationException)
            assertFalse("Cancelled output ZIP must be removed", outZip.exists())
            assertTrue("Temporary item files must be deleted", workDir.listFiles().orEmpty().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun convertFolderToZip_ioFailurePropagatesAndDeletesOutputZip() = runBlocking {
        val root = Files.createTempDirectory("v131_folder_batch_ioerr").toFile()
        try {
            val engine = FolderBatchConvertEngine()
            val workDir = File(root, "work")
            val outZip = File(root, "failed.zip")
            val src = File(root, "a.png").apply { writeText("img") }

            var thrown: Throwable? = null
            try {
                engine.convertFolderToZip(
                    entries = listOf(FolderBatchInput(src, FileFormat.PNG, "a.png")),
                    targetFormat = FileFormat.JPG,
                    outputZip = outZip,
                    tempWorkDir = workDir,
                    onProgress = {}
                ) { _, _, _, itemOut ->
                    itemOut.writeText("partial")
                    throw IOException("disk full")
                }
            } catch (t: Throwable) {
                thrown = t
            }

            assertTrue(thrown is IOException)
            assertFalse(outZip.exists())
            assertTrue(workDir.listFiles().orEmpty().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun ocrTextExportHelper_sanitizeOutputBaseNameHandlesEdgeCases() {
        assertEquals("ocr_result", OcrTextExportHelper.sanitizeOutputBaseName(""))
        assertEquals("ocr_result", OcrTextExportHelper.sanitizeOutputBaseName("   ...   "))
        assertEquals("ocr_result", OcrTextExportHelper.sanitizeOutputBaseName(".txt"))
        assertEquals("扫描报告 2027", OcrTextExportHelper.sanitizeOutputBaseName("扫描报告 2027.txt"))
        assertEquals("notes", OcrTextExportHelper.sanitizeOutputBaseName("notes.MD"))
        assertEquals("readme", OcrTextExportHelper.sanitizeOutputBaseName("readme.markdown"))
        assertEquals("a_b_c_d__e_f_g_h", OcrTextExportHelper.sanitizeOutputBaseName("a/b:c*d?\"e<f>g|h"))
        assertEquals(80, OcrTextExportHelper.sanitizeOutputBaseName("x".repeat(120)).length)
    }

    @Test
    fun conversionNotifier_notificationIdForJobMatchesWorkerFormulaAndStaysEven() {
        val sampleJobs = listOf(
            "",
            "job-1",
            UUID.randomUUID().toString(),
            "negative-hash-probe-Aa",
            "AaAaAaAaAaAa"
        )
        assertEquals(4000, ConversionNotifier.NOTIFICATION_BASE)
        for (jobId in sampleJobs) {
            val id = ConversionNotifier.notificationIdForJob(jobId)
            val expected = ConversionNotifier.NOTIFICATION_BASE + (jobId.hashCode() and 0xFFFF) * 2
            assertEquals("ID formula mismatch for '$jobId'", expected, id)
            assertTrue("Notification ID must be >= base", id >= ConversionNotifier.NOTIFICATION_BASE)
            assertEquals("Notification ID must be even to reserve id+1 for summary", 0, id % 2)
        }
    }

    @Test
    fun ocrTextPreviewDialog_followsNoMaterialIconsAndSquircleContracts() {
        val dialogSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/OcrTextPreviewDialog.kt")
            .readText(Charsets.UTF_8)
        assertFalse(dialogSrc.contains("androidx.compose.material.icons"))
        assertTrue(dialogSrc.contains("squircleShape"))
        assertTrue(dialogSrc.contains("resolveAdaptiveTileCornerDp"))
        assertTrue(dialogSrc.contains("isDuotoneTheme"))
        assertTrue(dialogSrc.contains("imePadding()"))
        assertTrue(dialogSrc.contains("usePlatformDefaultWidth = false"))
    }
}
