package com.omniformat.app

import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.DataCodecSupport
import com.omniformat.app.data.engine.SubtitleConverter
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.routing.FormatRouter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipFile

class SubtitleDataArchiveTest {

    @Test
    fun `subtitle converter handles SRT VTT ASS SSA LRC SBV TTML and TXT round trips`() {
        val converter = SubtitleConverter()
        val sampleSrt = """
            1
            00:00:01,500 --> 00:00:04,200
            <i>Hello, World!</i>
            Second line

            2
            00:00:05,000 --> 00:00:07,750
            你好 OmniFormat
        """.trimIndent()

        val cuesFromSrt = converter.parse(sampleSrt, FileFormat.SRT)
        assertEquals(2, cuesFromSrt.size)
        assertEquals(1500L, cuesFromSrt[0].startMs)
        assertEquals("Hello, World!\nSecond line", cuesFromSrt[0].text)

        val vtt = converter.render(cuesFromSrt, FileFormat.VTT)
        assertTrue(vtt.startsWith("WEBVTT"))
        assertEquals(cuesFromSrt, converter.parse(vtt, FileFormat.VTT))

        val ass = converter.render(cuesFromSrt, FileFormat.ASS)
        assertTrue(ass.contains("[V4+ Styles]"))
        val cuesFromAss = converter.parse(ass, FileFormat.ASS)
        assertEquals("Hello, World!\nSecond line", cuesFromAss[0].text)
        assertEquals("你好 OmniFormat", cuesFromAss[1].text)

        val ssa = converter.render(cuesFromSrt, FileFormat.SSA)
        assertEquals(2, converter.parse(ssa, FileFormat.SSA).size)

        val sbv = converter.render(cuesFromSrt, FileFormat.SBV)
        assertEquals(2, converter.parse(sbv, FileFormat.SBV).size)

        val ttml = converter.render(cuesFromSrt, FileFormat.TTML)
        val cuesFromTtml = converter.parse(ttml, FileFormat.TTML)
        assertEquals("Hello, World!\nSecond line", cuesFromTtml[0].text)

        val multiTagLrc = "[00:12.50][01:05.20]Chorus line\n[00:03.00]Verse"
        val lrcCues = converter.parse(multiTagLrc, FileFormat.LRC)
        assertEquals(3, lrcCues.size)
        assertEquals("Verse", lrcCues[0].text)
        assertEquals("Chorus line", lrcCues[2].text)

        val plain = converter.render(cuesFromSrt, FileFormat.TXT)
        assertFalse(plain.contains("-->"))
        assertTrue(plain.contains("你好 OmniFormat"))
    }

    @Test
    fun `data codec converts JSON YAML TOML XML INI Properties and quoted CSV`() {
        val sampleJson = """
            {
              "app": "OmniFormat",
              "version": 2,
              "offline": true,
              "tags": ["fast", "private"],
              "server": {
                "port": 8080,
                "host": "localhost"
              }
            }
        """.trimIndent()
        val parsed = DataCodecSupport.parseJson(sampleJson)

        val yaml = DataCodecSupport.writeYaml(parsed)
        val fromYaml = DataCodecSupport.parseYaml(yaml) as Map<*, *>
        assertEquals("OmniFormat", fromYaml["app"])
        assertEquals(2L, fromYaml["version"])
        assertEquals(true, fromYaml["offline"])

        val toml = DataCodecSupport.writeToml(parsed)
        val fromToml = DataCodecSupport.parseToml(toml)
        assertEquals("OmniFormat", fromToml["app"])
        assertEquals(8080L, (fromToml["server"] as Map<*, *>)["port"])

        val xml = DataCodecSupport.writeXml(parsed, "config")
        val fromXml = DataCodecSupport.parseXml(xml) as Map<*, *>
        val root = fromXml["config"] as Map<*, *>
        assertEquals("OmniFormat", root["app"])

        val props = DataCodecSupport.writeProperties(parsed)
        val fromProps = DataCodecSupport.parseProperties(props)
        assertEquals(8080L, fromProps["server.port"])

        val ini = DataCodecSupport.writeIni(parsed)
        val fromIni = DataCodecSupport.parseIni(ini)
        assertEquals("localhost", (fromIni["server"] as Map<*, *>)["host"])

        // Quoted RFC-4180 CSV with embedded comma & escaped quote
        val csvInput = "name,note,score\n\"Alice, B.\",\"He said \"\"hi\"\"\",98"
        val rows = DataCodecSupport.parseDelimited(csvInput, ',')
        assertEquals(1, rows.size)
        assertEquals("Alice, B.", rows[0]["name"])
        assertEquals("He said \"hi\"", rows[0]["note"])

        val tsv = DataCodecSupport.writeDelimited(rows, '\t')
        val fromTsv = DataCodecSupport.parseDelimited(tsv, '\t')
        assertEquals("He said \"hi\"", fromTsv[0]["note"])
    }

    @Test
    fun `vcard quoted printable UTF-8 and icalendar events round trip cleanly`() {
        val vcf = """
            BEGIN:VCARD
            VERSION:2.1
            N;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:=E5=BC=A0=E4=B8=89;;;;
            FN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:=E5=BC=A0=E4=B8=89
            TEL;CELL:13800138000
            EMAIL:zhangsan@example.com
            END:VCARD
        """.trimIndent()
        val contacts = DataCodecSupport.parseVCard(vcf)
        assertEquals(1, contacts.size)
        assertEquals("张三", contacts[0]["name"])
        assertEquals("13800138000", contacts[0]["phone"])

        val exportedVcf = DataCodecSupport.writeVCard(contacts)
        assertTrue(exportedVcf.contains("FN:张三"))

        val ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            SUMMARY:Release Review
            DTSTART:20261116T093000Z
            LOCATION:Room A
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val events = DataCodecSupport.parseICalendar(ics)
        assertEquals(1, events.size)
        assertEquals("Release Review", events[0]["summary"])
        assertEquals("2026-11-16 09:30 UTC", events[0]["start"])
    }

    @Test
    fun `archive converter packs repacks CJK long paths via TGZ and sanitizes ZipSlip`() = runBlocking {
        val dir = Files.createTempDirectory("archive_test").toFile()
        try {
            val converter = ArchiveConverter()
            assertEquals("evil/secret.txt", converter.sanitizeEntryPath("../../evil/secret.txt"))

            val fileA = File(dir, "测试超长中文文件名_OmniFormat_归档验证_第一部分_1234567890_abcdefghijklmnopqr.txt").apply {
                writeText("Hello Archive Content 你好世界", Charsets.UTF_8)
            }
            val fileB = File(dir, "config.json").apply {
                writeText("""{"ok":true}""", Charsets.UTF_8)
            }

            val outTgz = File(dir, "bundle.tar.gz")
            converter.packFiles(
                sources = listOf(fileA to fileA.name, fileB to fileB.name),
                targetFormat = FileFormat.TGZ,
                quality = QualityPreset.RECOMMENDED,
                outputFile = outTgz,
                onProgress = {}
            )
            assertTrue(outTgz.exists() && outTgz.length() > 100L)
            assertEquals(FileFormat.TGZ, FormatSniffer.detect(outTgz, outTgz.name, null))

            val repackedZip = File(dir, "repacked.zip")
            converter.repackArchive(
                sourceFile = outTgz,
                sourceFormat = FileFormat.TGZ,
                targetFormat = FileFormat.ZIP,
                quality = QualityPreset.RECOMMENDED,
                outputFile = repackedZip,
                sourceDisplayName = outTgz.name,
                onProgress = {}
            )
            ZipFile(repackedZip).use { zip ->
                val entries = zip.entries().toList().map { it.name }
                assertTrue(fileA.name in entries)
                assertTrue(fileB.name in entries)
                val restoredText = zip.getInputStream(zip.getEntry(fileA.name)).bufferedReader(Charsets.UTF_8).readText()
                assertEquals("Hello Archive Content 你好世界", restoredText)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `sniffer and router handle step1_2 categories and compound tar_gz without text_plain hijacking`() {
        val dir = Files.createTempDirectory("sniff_step2").toFile()
        try {
            val srtFile = File(dir, "movie.srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHi") }
            assertEquals(FileFormat.SRT, FormatSniffer.detect(srtFile, "movie.srt", "text/plain"))

            val yamlFile = File(dir, "app.yml").apply { writeText("name: test\n") }
            assertEquals(FileFormat.YAML, FormatSniffer.detect(yamlFile, "app.yml", "text/plain"))

            // Gzip without .tgz extension still sniffed if plain .gz
            val gzFile = File(dir, "notes.txt.gz").apply {
                val bos = ByteArrayOutputStream()
                GZIPOutputStream(bos).use { it.write("plain gz payload".toByteArray()) }
                writeBytes(bos.toByteArray())
            }
            assertEquals(FileFormat.GZ, FormatSniffer.detect(gzFile, "notes.txt.gz", "application/octet-stream"))

            assertEquals(
                listOf(FileFormat.ZIP, FileFormat.SEVEN_Z, FileFormat.TAR, FileFormat.TGZ, FileFormat.TBZ2, FileFormat.TXZ),
                FormatRouter.fallbackArchiveTargetsFor(listOf(FileFormat.MP3, FileFormat.SRT))
            )
            assertEquals(93, FileFormat.entries.size)
            assertTrue(MediaCategory.SUBTITLE in MediaCategory.entries)
            assertTrue(MediaCategory.DATA in MediaCategory.entries)
            assertTrue(MediaCategory.ARCHIVE in MediaCategory.entries)
            assertTrue(MediaCategory.FONT in MediaCategory.entries)
        } finally {
            dir.deleteRecursively()
        }
    }
}
