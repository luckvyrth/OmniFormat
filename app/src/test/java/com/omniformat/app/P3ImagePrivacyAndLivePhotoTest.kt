package com.omniformat.app

import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.routing.FormatRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class P3ImagePrivacyAndLivePhotoTest {

    @Test
    fun `sniffer and router handle TGA PPM and LIVP`() {
        val dir = Files.createTempDirectory("p3_img_sniff").toFile()
        try {
            val ppm = File(dir, "sample.ppm").apply { writeText("P3\n2 2\n255\n255 0 0 0 255 0 0 0 255 255 255 255\n") }
            assertEquals(FileFormat.PPM, FormatSniffer.detect(ppm, "sample.ppm", "application/octet-stream"))

            val livp = File(dir, "live.livp").apply {
                ZipOutputStream(outputStream()).use { zos ->
                    zos.putNextEntry(ZipEntry("IMG_0001.JPG"))
                    zos.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("IMG_0001.MOV"))
                    zos.write(byteArrayOf(0, 0, 0, 20, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()))
                    zos.closeEntry()
                }
            }
            assertEquals(FileFormat.LIVP, FormatSniffer.detect(livp, "live.livp", "application/zip"))

            assertTrue(FileFormat.MP4 in FormatRouter.targetsFor(FileFormat.LIVP))
            assertTrue(FileFormat.PNG in FormatRouter.targetsFor(FileFormat.TGA))
            assertTrue(FileFormat.PNG in FormatRouter.targetsFor(FileFormat.PPM))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `motion photo offset detector locates appended MP4 ftyp box`() {
        val engine = ImagePrivacyAndLivePhotoEngine()
        val fakeJpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4, 0xFF.toByte(), 0xD9.toByte())
        val fakeMp4 = byteArrayOf(
            0x00, 0x00, 0x00, 0x18,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'm'.code.toByte(), 'p'.code.toByte(), '4'.code.toByte(), '2'.code.toByte(),
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
        )
        val combined = fakeJpg + fakeMp4
        assertEquals(fakeJpg.size, engine.findEmbeddedMp4Offset(combined))
    }
}
