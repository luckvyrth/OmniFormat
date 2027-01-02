package com.omniformat.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.ConversionCoordinator
import com.omniformat.app.data.engine.DataConverter
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.FontConverter
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.data.engine.SubtitleConverter
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.TaskStatus
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.charset.Charset
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Stage 2 Full-App "Devil Sample" Stress Test Suite:
 * Deliberately attacks high-frequency edge cases across Office/OFD/EML/EPUB, odd-dimension &
 * rare audio/video + subtitles, encrypted Chinese archives + Zip-Slip, alpha matte/ICO/HEIC/SVG/EXIF,
 * complex Data/Subtitle formats, and multi-hop Coordinator + OCR workflows on Android 16 emulator.
 */
@RunWith(AndroidJUnit4::class)
class Stage2DevilSampleInstrumentedTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun devil1_officeOfdEmlAndGb18030EpubEdgeCases(): Unit = runBlocking {
        val dir = File(context.cacheDir, "devil_office").apply { mkdirs() }
        try {
            PDFBoxResourceLoader.init(context.applicationContext)
            val ocrEngine = OfflineOcrEngine(context, ImageConverter())
            val docConverter = DocumentConverter(context, ocrEngine)
            val office = OfficeDocumentEngine(docConverter)
            val specialized = SpecializedDocumentEngine(docConverter, office)

            // 1. Wide 7-column multi-sheet XLSX with XML special chars & CJK sheet names -> Landscape PDF + CSV + JSON
            val csvWide = File(dir, "wide.csv").apply {
                writeText(
                    "部门,姓名,Q1,Q2,Q3,Q4,备注\n" +
                        "研发部,张三 & 李四,120.5,140.0,155.2,188.8,\"<重点>项目\"\n" +
                        "测试部,王五,98.0,102.5,110.0,125.0,正常\n",
                    Charsets.UTF_8
                )
            }
            val wideXlsx = File(dir, "wide.xlsx")
            office.convertOffice(csvWide, FileFormat.CSV, FileFormat.XLSX, QualityPreset.RECOMMENDED, wideXlsx, "财务汇总") {}
            assertEquals(FileFormat.XLSX, FormatSniffer.detect(wideXlsx, wideXlsx.name, null))

            val widePdf = File(dir, "wide.pdf")
            office.convertOffice(wideXlsx, FileFormat.XLSX, FileFormat.PDF, QualityPreset.RECOMMENDED, widePdf, "财务汇总") {}
            ParcelFileDescriptor.open(widePdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { r ->
                    assertTrue(r.pageCount >= 1)
                    r.openPage(0).use { p ->
                        assertTrue("7-column XLSX->PDF should auto-select landscape A4 (got ${p.width}x${p.height})", p.width > p.height)
                    }
                }
            }
            val widePdfTxt = PDDocument.load(widePdf).use { PDFTextStripper().getText(it) }
            assertTrue("XLSX->PDF missing CJK cell: $widePdfTxt", widePdfTxt.contains("研发部") && widePdfTxt.contains("重点"))

            // 2. GB18030 Chinese novel -> EPUB -> DOCX round-trip (zero mojibake)
            val gbNovel = File(dir, "novel_gbk.txt").apply {
                val text = "第一章 离线风暴\n\n这是 GB18030 编码的中文正文测试。\n\n第二章 终极验证\n\n确保全链路零乱码输出。"
                writeBytes(text.toByteArray(Charset.forName("GB18030")))
            }
            val epubOut = File(dir, "novel.epub")
            specialized.convert(gbNovel, FileFormat.TXT, FileFormat.EPUB, QualityPreset.RECOMMENDED, epubOut, "离线风暴") {}
            assertEquals(FileFormat.EPUB, FormatSniffer.detect(epubOut, epubOut.name, null))
            val epubToDocx = File(dir, "novel_from_epub.docx")
            specialized.convert(epubOut, FileFormat.EPUB, FileFormat.DOCX, QualityPreset.RECOMMENDED, epubToDocx, "离线风暴") {}
            ZipFile(epubToDocx).use { z ->
                val xml = z.getInputStream(z.getEntry("word/document.xml")).bufferedReader().readText()
                assertTrue("GB18030->EPUB->DOCX mojibake or missing chapter: $xml", xml.contains("离线风暴") && xml.contains("零乱码输出"))
            }

            // 3. EML with RFC 2047 UTF-8 Chinese subject + inline cid PNG attachment -> PDF & DOCX
            val tinyPngBytes = createTinyPngBytes(40, 40, Color.rgb(30, 120, 220))
            val pngB64 = Base64.getEncoder().encodeToString(tinyPngBytes)
            val subjB64 = Base64.getEncoder().encodeToString("项目验收报告".toByteArray(Charsets.UTF_8))
            val emlFile = File(dir, "report.eml").apply {
                writeText(
                    "From: alice@example.com\r\n" +
                        "Subject: =?UTF-8?B?$subjB64?=\r\n" +
                        "MIME-Version: 1.0\r\n" +
                        "Content-Type: multipart/related; boundary=\"B123\"\r\n\r\n" +
                        "--B123\r\n" +
                        "Content-Type: text/html; charset=UTF-8\r\n\r\n" +
                        "<html><body><h2>验收结论</h2><p>全部通过！</p><img src=\"cid:logo1\"/></body></html>\r\n" +
                        "--B123\r\n" +
                        "Content-Type: image/png\r\n" +
                        "Content-Transfer-Encoding: base64\r\n" +
                        "Content-ID: <logo1>\r\n\r\n" +
                        "$pngB64\r\n" +
                        "--B123--\r\n",
                    Charsets.UTF_8
                )
            }
            val emlDocx = File(dir, "report.docx")
            specialized.convert(emlFile, FileFormat.EML, FileFormat.DOCX, QualityPreset.RECOMMENDED, emlDocx, "report") {}
            ZipFile(emlDocx).use { z ->
                val entries = z.entries().toList().map { it.name }
                val xml = z.getInputStream(z.getEntry("word/document.xml")).bufferedReader().readText()
                assertTrue("EML->DOCX missing decoded RFC 2047 subject or body: $xml", xml.contains("项目验收报告") && xml.contains("验收结论"))
                assertTrue("EML->DOCX should embed inline cid image in word/media/: $entries", entries.any { it.startsWith("word/media/") })
            }

            // 4. Synthetic OFD invoice with TemplatePage border + DeltaX CJK text -> PDF & TXT
            val ofdFile = createSyntheticOfdInvoice(File(dir, "invoice.ofd"))
            assertEquals(FileFormat.OFD, FormatSniffer.detect(ofdFile, ofdFile.name, null))
            val ofdPdf = File(dir, "invoice.pdf")
            val ofdTxt = File(dir, "invoice.txt")
            specialized.convert(ofdFile, FileFormat.OFD, FileFormat.PDF, QualityPreset.RECOMMENDED, ofdPdf, "invoice") {}
            specialized.convert(ofdFile, FileFormat.OFD, FileFormat.TXT, QualityPreset.RECOMMENDED, ofdTxt, "invoice") {}
            assertTrue("OFD->PDF invalid", ofdPdf.exists() && ofdPdf.length() > 500L)
            assertTrue("OFD->TXT missing invoice text: ${ofdTxt.readText()}", ofdTxt.readText().contains("电子发票"))
            Log.i("DEVIL_BENCH", "Devil1 Office/OFD/EML/EPUB PASS")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun devil2_oddDimensionVideoSubtitlesAnimatedWebpAndRareAudio(): Unit = runBlocking {
        val dir = File(context.cacheDir, "devil_media").apply { mkdirs() }
        try {
            // 1. Generate an ODD-DIMENSION video (173x131) + sine audio via FFmpeg (notorious libx264 crash trap!)
            val oddMp4 = File(dir, "odd_173x131.mp4")
            val gen = FFmpegKit.executeWithArguments(
                arrayOf(
                    "-hide_banner", "-y",
                    "-f", "lavfi", "-i", "testsrc=duration=2:size=173x131:rate=12",
                    "-f", "lavfi", "-i", "sine=frequency=440:duration=2",
                    "-c:v", "libx264", "-pix_fmt", "yuv420p", "-vf", "scale=172:130",
                    "-c:a", "aac", "-shortest",
                    oddMp4.absolutePath
                )
            )
            // Also generate genuine odd-dimension MJPEG AVI (173x131 odd dimensions!)
            val oddAvi = File(dir, "odd_173x131.avi")
            val genOdd = FFmpegKit.executeWithArguments(
                arrayOf(
                    "-hide_banner", "-y",
                    "-f", "lavfi", "-i", "testsrc=duration=1.5:size=173x131:rate=10",
                    "-f", "lavfi", "-i", "sine=frequency=520:duration=1.5",
                    "-c:v", "mjpeg", "-c:a", "pcm_s16le", "-shortest",
                    oddAvi.absolutePath
                )
            )
            assertTrue("Failed generating test videos: ${gen.output} / ${genOdd.output}", ReturnCode.isSuccess(gen.returnCode) && ReturnCode.isSuccess(genOdd.returnCode))

            val media = MediaConverter()
            val vtb = VideoToolbox(media)

            // Convert genuine odd-dimension 173x131 AVI -> MP4 & WebM & Animated WebP
            val fromOddMp4 = File(dir, "from_odd.mp4")
            media.convert(oddAvi, FileFormat.AVI, FileFormat.MP4, QualityPreset.FAST_COMPRESS, fromOddMp4) {}
            assertTrue("Odd-dim AVI->MP4 failed", fromOddMp4.exists() && fromOddMp4.length() > 1000L)

            val animWebp = File(dir, "from_odd.webp")
            media.convert(oddMp4, FileFormat.MP4, FileFormat.WEBP, QualityPreset.FAST_COMPRESS, animWebp) {}
            assertTrue("Video->Animated WebP missing", animWebp.exists() && animWebp.length() > 500L)
            val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(animWebp))
            assertTrue("Expected AnimatedImageDrawable for animated WebP, got ${drawable.javaClass.name}", drawable is AnimatedImageDrawable)

            // Target-MB video compression (0.5 MB)
            val compOut = File(dir, "compressed_05mb.mp4")
            vtb.compressVideo(oddMp4, FileFormat.MP4, QualityPreset.FAST_COMPRESS, 480, compOut, targetSizeMb = 0.5f) {}
            assertTrue("Target-MB compressed video invalid", compOut.exists() && compOut.length() > 1000L && compOut.length() < 1024 * 1024L)

            // Video + Chinese SRT -> Soft-Mux MKV -> Extract SRT back out + Hard Burn-In MP4
            val srtFile = File(dir, "cn_sub.srt").apply {
                writeText("1\n00:00:00,100 --> 00:00:01,500\nOmniFormat 魔鬼测试字幕\n", Charsets.UTF_8)
            }
            val softMkv = File(dir, "soft_sub.mkv")
            vtb.mergeSubtitleIntoVideo(oddMp4, srtFile, FileFormat.MKV, QualityPreset.RECOMMENDED, burnIn = false, outputFile = softMkv) {}
            assertTrue("Soft-mux MKV failed", softMkv.exists() && softMkv.length() > 1000L)

            val extractedSrt = File(dir, "extracted.srt")
            media.convert(softMkv, FileFormat.MKV, FileFormat.SRT, QualityPreset.RECOMMENDED, extractedSrt) {}
            assertTrue("Extracted SRT missing Chinese text: ${extractedSrt.readText()}", extractedSrt.readText().contains("魔鬼测试字幕"))

            val burnedMp4 = File(dir, "burned.mp4")
            vtb.mergeSubtitleIntoVideo(oddMp4, srtFile, FileFormat.MP4, QualityPreset.FAST_COMPRESS, burnIn = true, outputFile = burnedMp4) {}
            assertTrue("Hard burn-in MP4 failed", burnedMp4.exists() && burnedMp4.length() > 1000L)

            // Rare lossless audio (WavPack WV & TTA) -> MP3 & FLAC
            val wvFile = File(dir, "sample.wv")
            val ttaFile = File(dir, "sample.tta")
            val genWv = FFmpegKit.executeWithArguments(arrayOf("-hide_banner", "-y", "-f", "lavfi", "-i", "sine=frequency=440:duration=1", "-c:a", "wavpack", wvFile.absolutePath))
            val genTta = FFmpegKit.executeWithArguments(arrayOf("-hide_banner", "-y", "-f", "lavfi", "-i", "sine=frequency=660:duration=1", "-c:a", "tta", ttaFile.absolutePath))
            assertTrue("Failed generating WV/TTA: ${genWv.output}", ReturnCode.isSuccess(genWv.returnCode) && ReturnCode.isSuccess(genTta.returnCode))
            assertEquals(FileFormat.WV, FormatSniffer.detect(wvFile, wvFile.name, null))
            assertEquals(FileFormat.TTA, FormatSniffer.detect(ttaFile, ttaFile.name, null))

            val wvToMp3 = File(dir, "from_wv.mp3")
            val ttaToFlac = File(dir, "from_tta.flac")
            media.convert(wvFile, FileFormat.WV, FileFormat.MP3, QualityPreset.RECOMMENDED, wvToMp3) {}
            media.convert(ttaFile, FileFormat.TTA, FileFormat.FLAC, QualityPreset.LOSSLESS, ttaToFlac) {}
            assertTrue("WV->MP3 failed", wvToMp3.exists() && wvToMp3.length() > 500L)
            assertTrue("TTA->FLAC failed", ttaToFlac.exists() && ttaToFlac.length() > 500L)
            Log.i("DEVIL_BENCH", "Devil2 OddVideo/AnimWebP/SubMux/BurnIn/WV/TTA PASS")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun devil3_encryptedChineseZipRepackAndZipSlipProtection(): Unit = runBlocking {
        val dir = File(context.cacheDir, "devil_archive").apply { mkdirs() }
        try {
            val archive = ArchiveConverter()
            val f1 = File(dir, "a.txt").apply { writeText("机密合同内容 2026", Charsets.UTF_8) }
            val f2 = File(dir, "b.csv").apply { writeText("品名,数量\n主机,3\n", Charsets.UTF_8) }

            // 1. Pack encrypted ZIP with Chinese entry paths & password
            val encZip = File(dir, "secret_cn.zip")
            archive.packFiles(
                sources = listOf(f1 to "合同目录/2026年报价单.txt", f2 to "附件/清单.csv"),
                targetFormat = FileFormat.ZIP,
                quality = QualityPreset.RECOMMENDED,
                outputFile = encZip,
                password = "Omni#2026!"
            ) {}
            assertTrue(encZip.exists() && encZip.length() > 100L)

            // 2. Wrong password repack must fail cleanly
            var wrongPwdFailed = false
            try {
                archive.repackArchive(encZip, FileFormat.ZIP, FileFormat.TGZ, QualityPreset.RECOMMENDED, File(dir, "bad.tar.gz"), "secret_cn.zip", password = "wrong") {}
            } catch (_: Throwable) {
                wrongPwdFailed = true
            }
            assertTrue("Wrong password on encrypted ZIP should fail", wrongPwdFailed)

            // 3. Correct password repack ZIP -> TBZ2 -> TXZ -> ZIP preserving Chinese filenames
            val tbz2 = File(dir, "repack.tar.bz2")
            archive.repackArchive(encZip, FileFormat.ZIP, FileFormat.TBZ2, QualityPreset.RECOMMENDED, tbz2, "secret_cn.zip", password = "Omni#2026!") {}
            assertEquals(FileFormat.TBZ2, FormatSniffer.detect(tbz2, tbz2.name, null))

            val txz = File(dir, "repack.tar.xz")
            archive.repackArchive(tbz2, FileFormat.TBZ2, FileFormat.TXZ, QualityPreset.RECOMMENDED, txz, "repack.tar.bz2") {}
            assertEquals(FileFormat.TXZ, FormatSniffer.detect(txz, txz.name, null))

            val backZip = File(dir, "back.zip")
            archive.repackArchive(txz, FileFormat.TXZ, FileFormat.ZIP, QualityPreset.RECOMMENDED, backZip, "repack.tar.xz") {}
            ZipFile(backZip).use { z ->
                val names = z.entries().toList().map { it.name }
                assertTrue("Chinese paths lost in ZIP->TBZ2->TXZ->ZIP: $names", names.any { it.contains("2026年报价单.txt") })
            }

            // 4. Zip-Slip malicious entry ("../../evil_escape.txt"):
            //    - On Android 14+ (API 34+), OS SafeZipPathValidatorCallback blocks it and ArchiveConverter
            //      must translate it into a clear Chinese security error (no raw ZipException leak).
            //    - On older APIs, ArchiveConverter.sanitizeEntryPath strips ".." so traversal never survives.
            val evilZip = File(dir, "zipslip.zip")
            ZipOutputStream(evilZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("../../evil_escape.txt"))
                zos.write("attack".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("safe/ok.txt"))
                zos.write("clean".toByteArray())
                zos.closeEntry()
            }
            val safeRepack = File(dir, "safe_repack.zip")
            try {
                archive.repackArchive(evilZip, FileFormat.ZIP, FileFormat.ZIP, QualityPreset.RECOMMENDED, safeRepack, "zipslip.zip") {}
                ZipFile(safeRepack).use { z ->
                    val names = z.entries().toList().map { it.name }
                    assertFalse("Zip-Slip traversal entry must NEVER survive repack: $names", names.any { it.contains("..") })
                    assertTrue("Safe entry should remain: $names", names.any { it.endsWith("ok.txt") })
                }
            } catch (e: com.omniformat.app.domain.model.ConversionException) {
                assertTrue(
                    "Expected ArchivePathTraversal, got: ${e.error}",
                    e.error == com.omniformat.app.domain.model.ConversionError.ArchivePathTraversal
                )
            } catch (e: IllegalArgumentException) {
                val msg = e.message.orEmpty()
                assertTrue(
                    "Expected friendly Chinese Zip-Slip security message, got: $msg",
                    msg.contains("路径穿越") || msg.contains("Zip-Slip")
                )
            }

            // 5. Defense-in-depth: Zip-Slip in TAR ("../../evil_tar.txt") bypasses ZipInputStream validator,
            //    so ArchiveConverter.sanitizeEntryPath MUST strip ".." cleanly when repacking TAR -> ZIP.
            val evilTar = File(dir, "zipslip.tar")
            evilTar.outputStream().buffered().use { out ->
                fun writeTarEntry(name: String, content: ByteArray) {
                    val hdr = ByteArray(512)
                    val nameBytes = name.toByteArray(Charsets.UTF_8)
                    System.arraycopy(nameBytes, 0, hdr, 0, nameBytes.size.coerceAtMost(100))
                    "0000644\u0000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 100)
                    "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 108)
                    "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 116)
                    val sizeOct = content.size.toString(8).padStart(11, '0') + "\u0000"
                    sizeOct.toByteArray(Charsets.US_ASCII).copyInto(hdr, 124)
                    "00000000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 136)
                    for (i in 148 until 156) hdr[i] = ' '.code.toByte()
                    hdr[156] = '0'.code.toByte()
                    "ustar\u000000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 257)
                    val sum = hdr.sumOf { it.toInt() and 0xFF }
                    val chk = String.format(java.util.Locale.ROOT, "%06o\u0000 ", sum)
                    chk.toByteArray(Charsets.US_ASCII).copyInto(hdr, 148)
                    out.write(hdr)
                    out.write(content)
                    val rem = (512 - (content.size % 512)) % 512
                    if (rem > 0) out.write(ByteArray(rem))
                }
                writeTarEntry("../../evil_tar.txt", "attack_tar".toByteArray())
                writeTarEntry("safe/tar_ok.txt", "clean_tar".toByteArray())
                out.write(ByteArray(1024))
            }
            val safeTarRepack = File(dir, "safe_tar_repack.zip")
            archive.repackArchive(evilTar, FileFormat.TAR, FileFormat.ZIP, QualityPreset.RECOMMENDED, safeTarRepack, "zipslip.tar") {}
            ZipFile(safeTarRepack).use { z ->
                val names = z.entries().toList().map { it.name }
                assertFalse("TAR Zip-Slip traversal entry must NEVER survive repack: $names", names.any { it.contains("..") })
                assertTrue("Safe TAR entry should remain: $names", names.any { it.endsWith("tar_ok.txt") })
            }
            Log.i("DEVIL_BENCH", "Devil3 EncryptedCNArchive/TBZ2/TXZ/ZipSlip(ZIP+TAR) PASS")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun devil4_imageMatteHeicMultiIcoSvgNoViewBoxAndLosslessExifStrip(): Unit = runBlocking {
        val dir = File(context.cacheDir, "devil_image").apply { mkdirs() }
        try {
            val converter = ImageConverter()

            // 1. Transparent PNG -> JPG with navy matte (0xFF1A2B3C) + HEIC with white matte
            val alphaPng = File(dir, "alpha.png")
            val aBmp = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
            try {
                aBmp.eraseColor(Color.TRANSPARENT)
                Canvas(aBmp).drawRect(25f, 25f, 55f, 55f, Paint().apply { color = Color.RED })
                alphaPng.outputStream().use { aBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                aBmp.recycle()
            }
            val matteJpg = File(dir, "navy_matte.jpg")
            converter.convertSingleImage(
                alphaPng, FileFormat.PNG, FileFormat.JPG, QualityPreset.LOSSLESS, matteJpg,
                editOptions = ImageEditOptions(matteBackgroundArgb = 0xFF1A2B3CL)
            ) {}
            val decodedMatte = BitmapFactory.decodeFile(matteJpg.absolutePath)
            try {
                val corner = decodedMatte.getPixel(4, 4)
                assertTrue(
                    "Expected navy matte ~(26,43,60), got (${Color.red(corner)},${Color.green(corner)},${Color.blue(corner)})",
                    kotlin.math.abs(Color.red(corner) - 26) <= 12 &&
                        kotlin.math.abs(Color.green(corner) - 43) <= 12 &&
                        kotlin.math.abs(Color.blue(corner) - 60) <= 12
                )
            } finally {
                decodedMatte.recycle()
            }

            val heicOut = File(dir, "out.heic")
            converter.convertSingleImage(alphaPng, FileFormat.PNG, FileFormat.HEIC, QualityPreset.RECOMMENDED, heicOut) {}
            assertTrue("HEIC export failed", heicOut.exists() && heicOut.length() > 100L)

            // 2. Multi-size ICO (16/32/48/256)
            val multiIco = File(dir, "multi.ico")
            converter.convertSingleImage(
                alphaPng, FileFormat.PNG, FileFormat.ICO, QualityPreset.RECOMMENDED, multiIco,
                editOptions = ImageEditOptions(multiSizeIco = true)
            ) {}
            val icoBytes = multiIco.readBytes()
            val entryCount = (icoBytes[4].toInt() and 0xFF) or ((icoBytes[5].toInt() and 0xFF) shl 8)
            assertEquals("Expected 4 sizes in multi-size ICO", 4, entryCount)

            // 3. SVG WITHOUT viewBox (width/height only) -> PNG
            val svgNoVb = File(dir, "no_vb.svg").apply {
                writeText(
                    """<svg xmlns="http://www.w3.org/2000/svg" width="120" height="80"><rect width="120" height="80" fill="#2563EB"/><circle cx="60" cy="40" r="24" fill="#FFFFFF"/></svg>""",
                    Charsets.UTF_8
                )
            }
            val svgPng = File(dir, "from_svg.png")
            converter.convertSingleImage(svgNoVb, FileFormat.SVG, FileFormat.PNG, QualityPreset.RECOMMENDED, svgPng) {}
            val svgBmp = BitmapFactory.decodeFile(svgPng.absolutePath)
            try {
                assertNotNull(svgBmp)
                assertTrue("SVG without viewBox rendered empty/tiny: ${svgBmp.width}x${svgBmp.height}", svgBmp.width >= 100 && svgBmp.height >= 60)
            } finally {
                svgBmp.recycle()
            }

            // 4. Lossless JPEG EXIF strip: erases GPS & Model while PRESERVING Orientation=6!
            val exifJpg = File(dir, "gps_photo.jpg")
            val jBmp = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888)
            try {
                jBmp.eraseColor(Color.rgb(40, 160, 90))
                exifJpg.outputStream().use { jBmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            } finally {
                jBmp.recycle()
            }
            ExifInterface(exifJpg.absolutePath).apply {
                setAttribute(ExifInterface.TAG_MODEL, "SecretPhone X99")
                setAttribute(ExifInterface.TAG_GPS_LATITUDE, "31/1,14/1,0/1")
                setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val strippedJpg = File(dir, "stripped.jpg")
            converter.convertSingleImage(
                exifJpg, FileFormat.JPG, FileFormat.JPG, QualityPreset.LOSSLESS, strippedJpg,
                editOptions = ImageEditOptions(stripExif = true)
            ) {}
            val afterExif = ExifInterface(strippedJpg.absolutePath)
            assertTrue("Model EXIF should be erased", afterExif.getAttribute(ExifInterface.TAG_MODEL).isNullOrBlank())
            assertTrue("GPS EXIF should be erased", afterExif.getAttribute(ExifInterface.TAG_GPS_LATITUDE).isNullOrBlank())
            assertEquals("Orientation must be preserved!", ExifInterface.ORIENTATION_ROTATE_90.toString(), afterExif.getAttribute(ExifInterface.TAG_ORIENTATION))
            Log.i("DEVIL_BENCH", "Devil4 Matte/HEIC/MultiICO/SVG/LosslessEXIF PASS")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun devil5_dataSubtitlesAndCoordinatorMultiHopScannedPdfToEpubAndMixedOcr(): Unit = runBlocking {
        Assume.assumeTrue("Requires full flavor with offline OCR", AppDistribution.hasOfflineOcr)
        val dir = File(context.cacheDir, "devil_coord").apply { mkdirs() }
        val createdUris = mutableListOf<android.net.Uri>()
        try {
            PDFBoxResourceLoader.init(context.applicationContext)
            val ocrEngine = OfflineOcrEngine(context, ImageConverter())
            val docConverter = DocumentConverter(context, ocrEngine)
            val office = OfficeDocumentEngine(docConverter)
            val specialized = SpecializedDocumentEngine(docConverter, office)
            val dataConverter = DataConverter(docConverter)
            val subtitleConverter = SubtitleConverter()
            val prefs = UserPreferencesRepository(context)
            val writer = MediaStoreOutputWriter(context, prefs)

            // 1. Subtitle preserving `<笑声>` angle-bracket stage direction across SRT -> VTT -> ASS -> TTML
            val srtDevil = File(dir, "stage.srt").apply {
                writeText("1\n00:00:01,000 --> 00:00:03,500\n<笑声> 欢迎使用 OmniFormat！\n", Charsets.UTF_8)
            }
            val vttOut = File(dir, "stage.vtt")
            val assOut = File(dir, "stage.ass")
            subtitleConverter.convert(srtDevil, FileFormat.SRT, FileFormat.VTT, vttOut) {}
            subtitleConverter.convert(srtDevil, FileFormat.SRT, FileFormat.ASS, assOut) {}
            assertTrue("SRT->VTT stripped <笑声>: ${vttOut.readText()}", vttOut.readText().contains("<笑声>"))
            assertTrue("SRT->ASS stripped <笑声>: ${assOut.readText()}", assOut.readText().contains("<笑声>"))

            // 2. JSON with CJK + special chars -> YAML -> TOML -> JSON
            val jsonSrc = File(dir, "cfg.json").apply {
                writeText("""{"app":"OmniFormat离线","version":3,"enabled":true,"tags":["中文","OCR"]}""", Charsets.UTF_8)
            }
            val yamlOut = File(dir, "cfg.yaml")
            val tomlOut = File(dir, "cfg.toml")
            dataConverter.convert(jsonSrc, FileFormat.JSON, FileFormat.YAML, QualityPreset.RECOMMENDED, yamlOut, "cfg") {}
            dataConverter.convert(yamlOut, FileFormat.YAML, FileFormat.TOML, QualityPreset.RECOMMENDED, tomlOut, "cfg") {}
            assertTrue("YAML->TOML missing CJK key/value: ${tomlOut.readText()}", tomlOut.readText().contains("OmniFormat离线"))

            // 3. Full ConversionCoordinator: 2-hop Scanned PDF -> HTML -> EPUB with enableScannedPdfOcr = true!
            val coordinator = ConversionCoordinator(
                context = context,
                imageConverter = ImageConverter(),
                documentConverter = docConverter,
                mediaConverter = MediaConverter(),
                subtitleConverter = subtitleConverter,
                dataConverter = dataConverter,
                archiveConverter = ArchiveConverter(),
                pdfToolbox = PdfToolbox(context),
                videoToolbox = VideoToolbox(MediaConverter()),
                officeDocumentEngine = office,
                specializedDocumentEngine = specialized,
                imagePrivacyAndLivePhotoEngine = ImagePrivacyAndLivePhotoEngine(),
                offlineOcrEngine = ocrEngine,
                fontConverter = FontConverter(),
                documentSuiteEngine = com.omniformat.app.data.engine.DocumentSuiteEngine(context, specialized, ocrEngine),
                privacySecurityEngine = com.omniformat.app.data.engine.PrivacySecurityEngine(
                    context = context,
                    documentSuiteEngine = com.omniformat.app.data.engine.DocumentSuiteEngine(context, specialized, ocrEngine),
                    imagePrivacyEngine = ImagePrivacyAndLivePhotoEngine(),
                    imageConverter = ImageConverter()
                ),
                barcodeCodecEngine = com.omniformat.app.data.engine.BarcodeCodecEngine(context),
                pipelineExecutor = com.omniformat.app.data.engine.PipelineExecutor(
                    imageConverter = ImageConverter(),
                    documentConverter = docConverter,
                    officeDocumentEngine = office,
                    specializedDocumentEngine = specialized,
                    documentSuiteEngine = com.omniformat.app.data.engine.DocumentSuiteEngine(context, specialized, ocrEngine),
                    offlineOcrEngine = ocrEngine,
                    pdfToolbox = PdfToolbox(context),
                    mediaConverter = MediaConverter(),
                    videoToolbox = VideoToolbox(MediaConverter()),
                    privacySecurityEngine = com.omniformat.app.data.engine.PrivacySecurityEngine(
                        context = context,
                        documentSuiteEngine = com.omniformat.app.data.engine.DocumentSuiteEngine(context, specialized, ocrEngine),
                        imagePrivacyEngine = ImagePrivacyAndLivePhotoEngine(),
                        imageConverter = ImageConverter()
                    ),
                    archiveConverter = ArchiveConverter()
                ),
                outputWriter = writer
            )

            val scannedPdf = createScannedPdf(File(dir, "scanned_book.pdf"), "双跳扫描电子书", listOf("MULTI-HOP-EPUB-OCR-2026"))
            val epubTask = ConversionTask(
                id = "devil_2hop_ocr_epub",
                sourceName = "scanned_book.pdf",
                sourceFormat = FileFormat.PDF,
                targetFormat = FileFormat.EPUB,
                quality = QualityPreset.RECOMMENDED,
                fileSizeText = "50 KB",
                progress = 0f,
                status = TaskStatus.CONVERTING,
                outputDisplayPath = "",
                timestampText = "",
                sourcePaths = listOf(scannedPdf.absolutePath),
                outputBaseName = "devil_scanned_epub",
                enableScannedPdfOcr = true
            )
            val savedEpub = coordinator.execute(epubTask) {}
            createdUris += android.net.Uri.parse(savedEpub.contentUriString)
            val pulledEpub = File(dir, "pulled.epub")
            context.contentResolver.openInputStream(android.net.Uri.parse(savedEpub.contentUriString))!!.use { inp ->
                pulledEpub.outputStream().use { inp.copyTo(it) }
            }
            ZipFile(pulledEpub).use { z ->
                val allText = z.entries().toList()
                    .filter { it.name.endsWith(".xhtml") || it.name.endsWith(".html") }
                    .joinToString("\n") { z.getInputStream(it).bufferedReader().readText() }
                assertTrue("2-hop Scanned PDF->EPUB missing OCR text: $allText", allText.contains("2026") || allText.contains("扫描"))
            }

            // 4. Encrypted PDF into WORKFLOW_OCR via Coordinator -> friendly Chinese error (not raw SecurityException)
            val encPdf = File(dir, "locked.pdf")
            PDDocument().use { doc ->
                doc.addPage(PDPage())
                val spp = StandardProtectionPolicy("owner123", "user123", AccessPermission())
                spp.encryptionKeyLength = 128
                doc.protect(spp)
                doc.save(encPdf)
            }
            val encOcrTask = ConversionTask(
                id = "devil_enc_ocr",
                sourceName = "locked.pdf",
                sourceFormat = FileFormat.PDF,
                targetFormat = FileFormat.TXT,
                quality = QualityPreset.RECOMMENDED,
                fileSizeText = "5 KB",
                progress = 0f,
                status = TaskStatus.CONVERTING,
                outputDisplayPath = "",
                timestampText = "",
                sourcePaths = listOf(encPdf.absolutePath),
                outputBaseName = "locked_ocr",
                isOcrTask = true
            )
            var encMsg = ""
            try {
                coordinator.execute(encOcrTask) {}
            } catch (e: com.omniformat.app.domain.model.ConversionException) {
                encMsg = com.omniformat.app.ui.theme.ConversionErrorFormatter.format(
                    e.error,
                    com.omniformat.app.domain.model.AppLanguage.ZH_CN
                )
            } catch (e: IllegalStateException) {
                encMsg = e.message.orEmpty()
            }
            assertTrue("Expected friendly Chinese encrypted PDF error, got: [$encMsg]", encMsg.contains("加密"))

            // 5. Mixed multi-source OCR batch (1 scanned PDF + 1 rotated PNG) -> Dual-Layer Searchable PDF via Coordinator
            val rotPng = File(dir, "rot90_mix.png")
            val uprightBmp = renderTextBitmap(1000, 650, "混合批次旋正页", listOf("MIX-BATCH-ROT90-OK"))
            try {
                val r = Bitmap.createBitmap(uprightBmp, 0, 0, uprightBmp.width, uprightBmp.height, Matrix().apply { postRotate(270f) }, true)
                try {
                    rotPng.outputStream().use { r.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    r.recycle()
                }
            } finally {
                uprightBmp.recycle()
            }
            val statusEvents = mutableListOf<String>()
            val mixOcrTask = ConversionTask(
                id = "devil_mix_ocr_pdf",
                sourceName = "mixed_ocr",
                sourceFormat = FileFormat.PDF,
                targetFormat = FileFormat.PDF,
                quality = QualityPreset.FAST_COMPRESS,
                fileSizeText = "80 KB",
                progress = 0f,
                status = TaskStatus.CONVERTING,
                outputDisplayPath = "",
                timestampText = "",
                sourcePaths = listOf(scannedPdf.absolutePath, rotPng.absolutePath),
                outputBaseName = "devil_mixed_searchable",
                isOcrTask = true
            )
            val savedMixPdf = coordinator.execute(
                task = mixOcrTask,
                onStatusDetail = { d -> if (!d.isNullOrBlank()) statusEvents += d }
            ) {}
            createdUris += android.net.Uri.parse(savedMixPdf.contentUriString)
            assertEquals(listOf("OCR 1 / 2", "OCR 2 / 2"), statusEvents)

            val pulledPdf = File(dir, "pulled_mix.pdf")
            context.contentResolver.openInputStream(android.net.Uri.parse(savedMixPdf.contentUriString))!!.use { inp ->
                pulledPdf.outputStream().use { inp.copyTo(it) }
            }
            val mixText = PDDocument.load(pulledPdf).use { doc ->
                assertEquals(2, doc.numberOfPages)
                PDFTextStripper().getText(doc)
            }
            assertTrue("Mixed OCR searchable PDF missing page 1/2 text: $mixText", mixText.contains("2026") && mixText.contains("MIX"))
            Log.i("DEVIL_BENCH", "Devil5 Data/Subtitles/2HopScannedEpub/EncPdf/MixedOcrCoordinator PASS")
        } finally {
            createdUris.forEach { uri -> runCatching { context.contentResolver.delete(uri, null, null) } }
            dir.deleteRecursively()
        }
    }

    @Test
    fun devil6_realSystemFontsAndMultiScriptJapaneseKoreanOcr(): Unit = runBlocking {
        Assume.assumeTrue("Requires full flavor with offline OCR", AppDistribution.hasOfflineOcr)
        val dir = File(context.cacheDir, "devil_b1_b2").apply { mkdirs() }
        try {
            // 1. Verify zero datatransport components & allowBackup=false even after bundling Japanese + Korean ML Kit models
            assertEquals(
                "allowBackup must remain disabled",
                0,
                context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP
            )
            val compFlags = android.content.pm.PackageManager.GET_SERVICES or
                android.content.pm.PackageManager.GET_RECEIVERS
            val pkgInfo = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(compFlags.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, compFlags)
            }
            val dtServices = pkgInfo.services.orEmpty()
                .mapNotNull { it.name }
                .filter { it.contains("datatransport", ignoreCase = true) }
            val dtReceivers = pkgInfo.receivers.orEmpty()
                .mapNotNull { it.name }
                .filter { it.contains("datatransport", ignoreCase = true) }
            assertTrue("Unexpected datatransport services: $dtServices", dtServices.isEmpty())
            assertTrue("Unexpected datatransport receivers: $dtReceivers", dtReceivers.isEmpty())

            // 2. Real Android system TTF -> WOFF -> TTF roundtrip + Android Typeface.createFromFile() validation
            val fontConverter = FontConverter()
            val sysTtf = listOf(
                File("/system/fonts/Roboto-Regular.ttf"),
                File("/system/fonts/DroidSansMono.ttf"),
                File("/system/fonts/NotoSerif-Regular.ttf")
            ).firstOrNull { it.isFile && it.canRead() }
            assertTrue("Expected at least one readable system TTF font", sysTtf != null)
            assertEquals(FileFormat.TTF, FormatSniffer.detect(sysTtf!!, sysTtf.name, null))

            val woffOut = File(dir, "sys_out.woff")
            fontConverter.convert(sysTtf, FileFormat.TTF, FileFormat.WOFF, QualityPreset.RECOMMENDED, woffOut) {}
            assertEquals(FileFormat.WOFF, FormatSniffer.detect(woffOut, woffOut.name, null))
            assertTrue("WOFF should be smaller than raw TTF (${woffOut.length()} vs ${sysTtf.length()})", woffOut.length() < sysTtf.length())

            val backTtf = File(dir, "sys_back.ttf")
            fontConverter.convert(woffOut, FileFormat.WOFF, FileFormat.TTF, QualityPreset.LOSSLESS, backTtf) {}
            assertEquals(FileFormat.TTF, FormatSniffer.detect(backTtf, backTtf.name, null))
            val loadedTtf = Typeface.createFromFile(backTtf)
            assertTrue("Reconstructed TTF failed Android Typeface load", loadedTtf != null)

            // 3. Real Android system TTC (NotoSansCJK-Regular.ttc) -> OTF -> WOFF -> OTF validation
            val sysTtc = File("/system/fonts/NotoSansCJK-Regular.ttc")
            if (sysTtc.isFile && sysTtc.canRead()) {
                assertEquals(FileFormat.TTC, FormatSniffer.detect(sysTtc, sysTtc.name, null))
                val otfFromTtc = File(dir, "cjk_face0.otf")
                fontConverter.convert(sysTtc, FileFormat.TTC, FileFormat.OTF, QualityPreset.RECOMMENDED, otfFromTtc) {}
                assertEquals(FileFormat.OTF, FormatSniffer.detect(otfFromTtc, otfFromTtc.name, null))
                val loadedOtf = Typeface.createFromFile(otfFromTtc)
                assertTrue("Extracted OTF from TTC failed Android Typeface load", loadedOtf != null)
            }

            // 4. Offline Japanese OCR (TXT + Dual-Layer Searchable PDF)
            val ocrEngine = OfflineOcrEngine(context, ImageConverter())
            val jpImg = File(dir, "jp_sample.png")
            renderTextBitmap(
                1100,
                600,
                "東京オフライン文字認識",
                listOf("システム設定メニュー 2026", "ファイル変換テスト")
            ).let { bmp ->
                try {
                    jpImg.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    bmp.recycle()
                }
            }
            val jpTxt = File(dir, "jp_out.txt")
            ocrEngine.runOcrToTextOrMarkdown(
                sources = listOf(jpImg to FileFormat.PNG),
                targetFormat = FileFormat.TXT,
                outputFile = jpTxt,
                script = com.omniformat.app.domain.model.OcrScript.JAPANESE
            ) {}
            val jpText = jpTxt.readText()
            assertTrue("Japanese OCR missing expected Kana/Kanji: $jpText", jpText.contains("オフライン") || jpText.contains("東京") || jpText.contains("システム"))

            val jpPdf = File(dir, "jp_searchable.pdf")
            ocrEngine.runOcrToSearchablePdf(
                sources = listOf(jpImg to FileFormat.PNG),
                quality = QualityPreset.FAST_COMPRESS,
                outputFile = jpPdf,
                script = com.omniformat.app.domain.model.OcrScript.JAPANESE
            ) {}
            PDDocument.load(jpPdf).use { doc ->
                val extracted = PDFTextStripper().getText(doc)
                assertTrue("Japanese searchable PDF missing text: $extracted", extracted.contains("2026") && extracted.length >= 8)
            }

            // 5. Offline Korean OCR (TXT + Dual-Layer Searchable PDF)
            val krImg = File(dir, "kr_sample.png")
            renderTextBitmap(
                1100,
                600,
                "오프라인 한글 문자 인식",
                listOf("파일 변환 엔진 테스트 2026", "문서 처리 완료")
            ).let { bmp ->
                try {
                    krImg.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    bmp.recycle()
                }
            }
            val krTxt = File(dir, "kr_out.txt")
            ocrEngine.runOcrToTextOrMarkdown(
                sources = listOf(krImg to FileFormat.PNG),
                targetFormat = FileFormat.TXT,
                outputFile = krTxt,
                script = com.omniformat.app.domain.model.OcrScript.KOREAN
            ) {}
            val krText = krTxt.readText()
            assertTrue("Korean OCR missing expected Hangul: $krText", krText.contains("오프라인") || krText.contains("한글") || krText.contains("테스트"))

            val krPdf = File(dir, "kr_searchable.pdf")
            ocrEngine.runOcrToSearchablePdf(
                sources = listOf(krImg to FileFormat.PNG),
                quality = QualityPreset.FAST_COMPRESS,
                outputFile = krPdf,
                script = com.omniformat.app.domain.model.OcrScript.KOREAN
            ) {}
            PDDocument.load(krPdf).use { doc ->
                val extracted = PDFTextStripper().getText(doc)
                assertTrue("Korean searchable PDF missing text: $extracted", extracted.contains("2026") && extracted.length >= 8)
            }

            Log.i("DEVIL_BENCH", "Devil6 RealFonts(TTF/WOFF/TTC/OTF)+JP_OCR=[${jpText.replace("\n", " ")}]+KR_OCR=[${krText.replace("\n", " ")}] PASS")
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createTinyPngBytes(w: Int, h: Int, color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        return try {
            bmp.eraseColor(color)
            val baos = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
            baos.toByteArray()
        } finally {
            bmp.recycle()
        }
    }

    private fun createSyntheticOfdInvoice(target: File): File {
        ZipOutputStream(target.outputStream()).use { zos ->
            fun put(path: String, xml: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(xml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("OFD.xml", """<?xml version="1.0" encoding="UTF-8"?><ofd:OFD xmlns:ofd="http://www.ofdspec.org/2016"><ofd:DocBody><ofd:DocRoot>Doc_0/Document.xml</ofd:DocRoot></ofd:DocBody></ofd:OFD>""")
            put("Doc_0/Document.xml", """<?xml version="1.0" encoding="UTF-8"?><ofd:Document xmlns:ofd="http://www.ofdspec.org/2016"><ofd:CommonData><ofd:PageArea><ofd:PhysicalBox>0 0 210 140</ofd:PhysicalBox></ofd:PageArea><ofd:TemplatePage ID="1" BaseLoc="Tpls/Tpl_0/Content.xml"/></ofd:CommonData><ofd:Pages><ofd:Page ID="2" BaseLoc="Pages/Page_0/Content.xml"/></ofd:Pages></ofd:Document>""")
            put("Doc_0/Tpls/Tpl_0/Content.xml", """<?xml version="1.0" encoding="UTF-8"?><ofd:Page xmlns:ofd="http://www.ofdspec.org/2016"><ofd:Content><ofd:Layer ID="10"><ofd:PathObject ID="11" Boundary="10 10 190 120" Stroke="true"><ofd:StrokeColor Value="200 40 40"/><ofd:AbbreviatedData>M 0 0 L 190 0 L 190 120 L 0 120 C</ofd:AbbreviatedData></ofd:PathObject></ofd:Layer></ofd:Content></ofd:Page>""")
            put("Doc_0/Pages/Page_0/Content.xml", """<?xml version="1.0" encoding="UTF-8"?><ofd:Page xmlns:ofd="http://www.ofdspec.org/2016"><ofd:Template TemplateID="1" ZOrder="Background"/><ofd:Content><ofd:Layer ID="20"><ofd:TextObject ID="21" Boundary="50 20 110 12" Size="6"><ofd:TextCode X="0" Y="8" DeltaX="6 6 6">电子发票测试</ofd:TextCode></ofd:TextObject></ofd:Layer></ofd:Content></ofd:Page>""")
        }
        return target
    }

    private fun renderTextBitmap(width: Int, height: Int, title: String, lines: List<String>): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 52f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(20, 20, 24)
            textSize = 36f
            typeface = Typeface.SANS_SERIF
        }
        canvas.drawText(title, width / 2f, 110f, tp)
        var y = 220f
        for (l in lines) {
            canvas.drawText(l, width * 0.08f, y, bp)
            y += 70f
        }
        return bmp
    }

    private fun createScannedPdf(target: File, title: String, lines: List<String>): File {
        val doc = PdfDocument()
        val bmp = renderTextBitmap(1100, 1500, title, lines)
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawBitmap(bmp, null, android.graphics.RectF(0f, 0f, 595f, 842f), null)
            doc.finishPage(page)
            target.outputStream().use { doc.writeTo(it) }
        } finally {
            bmp.recycle()
            doc.close()
        }
        return target
    }
}
