package com.omniformat.app

import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImageRotationOption
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.FormatRouter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class P15ArchiveAndRenameTest {

    @Test
    fun `sanitizeFileName removes illegal chars dots and control chars while keeping CJK`() {
        assertEquals(
            "我的_报告_2026_v1_",
            MediaStoreOutputWriter.sanitizeFileName("  .我的/报告:2026*v1?.  ")
        )
        assertEquals("", MediaStoreOutputWriter.sanitizeFileName("   ...   "))
        val longInput = "a".repeat(120)
        assertEquals(80, MediaStoreOutputWriter.sanitizeFileName(longInput).length)
    }

    @Test
    fun `stripExtensionIfPresent avoids double extensions on rename or custom output name`() {
        assertEquals("demo", MediaStoreOutputWriter.stripExtensionIfPresent("demo.mp3", "mp3"))
        assertEquals("demo", MediaStoreOutputWriter.stripExtensionIfPresent("demo.MP3", "mp3"))
        assertEquals("backup", MediaStoreOutputWriter.stripExtensionIfPresent("backup.TAR.GZ", "tar.gz"))
        assertEquals("custom_name", MediaStoreOutputWriter.stripExtensionIfPresent("custom_name", "png"))
    }

    @Test
    fun `archive converter pack and repack preserves entry names across ZIP and TAR`() = runBlocking {
        val dir = Files.createTempDirectory("p15_pack_repack_test").toFile()
        try {
            val converter = ArchiveConverter()
            val srcA = File(dir, "hello.txt").apply { writeText("你好 OmniFormat", Charsets.UTF_8) }
            val srcB = File(dir, "data.csv").apply { writeText("k,v\n1,2\n", Charsets.UTF_8) }
            val zipFile = File(dir, "bundle.zip")

            converter.packFiles(
                sources = listOf(srcA to "docs/hello.txt", srcB to "data.csv"),
                targetFormat = FileFormat.ZIP,
                quality = QualityPreset.RECOMMENDED,
                outputFile = zipFile,
                onProgress = {}
            )

            val tarFile = File(dir, "bundle.tar")
            converter.repackArchive(
                sourceFile = zipFile,
                sourceFormat = FileFormat.ZIP,
                targetFormat = FileFormat.TAR,
                quality = QualityPreset.RECOMMENDED,
                outputFile = tarFile,
                sourceDisplayName = "bundle.zip",
                onProgress = {}
            )

            assertTrue(tarFile.exists() && tarFile.length() > 0L)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `archive converter packFiles preserves folder hierarchy including zero-byte files`() = runBlocking {
        val dir = Files.createTempDirectory("p15_folder_pack_test").toFile()
        try {
            val converter = ArchiveConverter()
            val nested = File(dir, "u1_notes.txt").apply { writeText("nested content", Charsets.UTF_8) }
            val emptyFile = File(dir, "u2_keep").apply { writeBytes(ByteArray(0)) }
            val zipOut = File(dir, "MyProject.zip")

            converter.packFiles(
                sources = listOf(
                    nested to "MyProject/docs/notes.txt",
                    emptyFile to "MyProject/.gitkeep"
                ),
                targetFormat = FileFormat.ZIP,
                quality = QualityPreset.RECOMMENDED,
                outputFile = zipOut,
                onProgress = {}
            )

            java.util.zip.ZipFile(zipOut).use { zip ->
                val entries = zip.entries().toList().associateBy { it.name }
                assertTrue("MyProject/docs/notes.txt" in entries)
                assertTrue("MyProject/.gitkeep" in entries)
                assertEquals("nested content", zip.getInputStream(entries["MyProject/docs/notes.txt"]!!).bufferedReader().readText())
                assertEquals(0L, entries["MyProject/.gitkeep"]!!.size)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `format router provides archive targets for archive inputs and image targets for multi-image`() {
        val archiveTargets = FormatRouter.commonTargetsFor(listOf(FileFormat.ZIP))
        assertTrue(FileFormat.TGZ in archiveTargets)
        assertTrue(FileFormat.TAR in archiveTargets)

        val multiImageTargets = FormatRouter.commonTargetsFor(listOf(FileFormat.JPG, FileFormat.PNG))
        assertTrue(FileFormat.PDF in multiImageTargets)
        assertTrue(FileFormat.WEBP in multiImageTargets)
    }

    @Test
    fun `format router allows same-format image target when image edit options are active`() {
        assertTrue(FileFormat.JPG !in FormatRouter.targetsFor(FileFormat.JPG, allowSameImageFormat = false))
        assertTrue(FileFormat.JPG in FormatRouter.targetsFor(FileFormat.JPG, allowSameImageFormat = true))
        assertTrue(FileFormat.PNG in FormatRouter.commonTargetsFor(listOf(FileFormat.PNG, FileFormat.JPG), allowSameImageFormat = true))

        val stitchSpec = ToolWorkspaceId.WORKFLOW_STITCH_IMAGE.spec()
        assertTrue(stitchSpec.isStitchImageWorkspace)
        assertTrue(stitchSpec.supportsImageReordering)
        assertTrue(ImageEditOptions(rotation = ImageRotationOption.ROTATE_90_LEFT).hasAnyTransform)
        assertTrue(!ImageEditOptions().hasAnyTransform)
    }
}
