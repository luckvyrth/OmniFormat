package com.omniformat.app

import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.ui.components.formatTimestampWithMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unit and static guardrail tests for Stage 4-4 Feature B:
 * media multi-segment splitting and precision frame extraction.
 */
class V140Stage4FeatureBMediaSplitFramesTest {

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
    fun parseMediaSplitSegments_handlesValidClampingAndInvalidTokens() {
        assertEquals(
            listOf(0L to 15_000L, 15_000L to 32_500L),
            VideoToolbox.parseMediaSplitSegments("0-15000;15000-32500")
        )
        assertEquals(
            listOf(0L to 15_000L, 15_000L to 30_000L),
            VideoToolbox.parseMediaSplitSegments(" 0 - 15000 ; 15000 - 40000 ; 35000-50000 ", durationMs = 30_000L)
        )
        // Filters reversed, zero-length, negative/malformed, and non-numeric entries
        val noisy = "abc;100-def;5000-5000;10000-2000;-100-500;100-200-300;; ;1000-2000; 2500 - 4000 ;99999-100000"
        assertEquals(
            listOf(1_000L to 2_000L, 2_500L to 4_000L),
            VideoToolbox.parseMediaSplitSegments(noisy, durationMs = 20_000L)
        )
        assertEquals(emptyList<Pair<Long, Long>>(), VideoToolbox.parseMediaSplitSegments(""))
        assertEquals(emptyList<Pair<Long, Long>>(), VideoToolbox.parseMediaSplitSegments("   "))
        assertEquals(emptyList<Pair<Long, Long>>(), VideoToolbox.parseMediaSplitSegments("0-1000", durationMs = 0L))
        assertEquals(emptyList<Pair<Long, Long>>(), VideoToolbox.parseMediaSplitSegments("0-1000", durationMs = -50L))
    }

    @Test
    fun encodeMediaSplitSegments_roundTripsAndFiltersInvalidPairs() {
        val mixed = listOf(
            0L to 15_000L,
            20_000L to 20_000L,
            30_000L to 10_000L,
            -500L to 2_000L,
            15_000L to 32_500L
        )
        val encoded = VideoToolbox.encodeMediaSplitSegments(mixed)
        assertEquals("0-15000;0-2000;15000-32500", encoded)
        assertEquals(
            listOf(0L to 15_000L, 0L to 2_000L, 15_000L to 32_500L),
            VideoToolbox.parseMediaSplitSegments(encoded)
        )
        assertEquals("", VideoToolbox.encodeMediaSplitSegments(emptyList()))
        assertEquals("", VideoToolbox.encodeMediaSplitSegments(listOf(500L to 500L, 800L to 200L)))
    }

    @Test
    fun buildEqualSplitSegments_coversRangeWithinTwoToEightPartsWithoutOverflow() {
        assertEquals(emptyList<Pair<Long, Long>>(), VideoToolbox.buildEqualSplitSegments(0L, 3))
        assertEquals(emptyList<Pair<Long, Long>>(), VideoToolbox.buildEqualSplitSegments(-1000L, 2))

        // Clamps parts < 2 -> 2 and parts > 8 -> 8
        val clampedLow = VideoToolbox.buildEqualSplitSegments(10_000L, 1)
        assertEquals(2, clampedLow.size)
        assertEquals(listOf(0L to 5_000L, 5_000L to 10_000L), clampedLow)

        val clampedHigh = VideoToolbox.buildEqualSplitSegments(16_000L, 20)
        assertEquals(8, clampedHigh.size)
        assertEquals(0L, clampedHigh.first().first)
        assertEquals(16_000L, clampedHigh.last().second)

        // Non-divisible 3-way split stays contiguous from 0 to durationMs
        val threeWay = VideoToolbox.buildEqualSplitSegments(10_000L, 3)
        assertEquals(listOf(0L to 3_333L, 3_333L to 6_666L, 6_666L to 10_000L), threeWay)

        // Very short duration skips zero-length buckets
        val tiny = VideoToolbox.buildEqualSplitSegments(2L, 4)
        assertTrue(tiny.all { (s, e) -> e > s })
        assertEquals(0L, tiny.first().first)
        assertEquals(2L, tiny.last().second)

        // Long.MAX_VALUE does not overflow
        val huge = VideoToolbox.buildEqualSplitSegments(Long.MAX_VALUE, 8)
        assertEquals(8, huge.size)
        assertEquals(0L, huge.first().first)
        assertEquals(Long.MAX_VALUE, huge.last().second)
        for (i in 0 until huge.lastIndex) {
            assertEquals(huge[i].second, huge[i + 1].first)
            assertTrue(huge[i].second > huge[i].first)
        }
    }

    @Test
    fun formatTimestampWithMs_formatsMinutesAndHoursPrecisely() {
        assertEquals("00:00.000", formatTimestampWithMs(-10L))
        assertEquals("00:01.234", formatTimestampWithMs(1_234L))
        assertEquals("02:05.009", formatTimestampWithMs(125_009L))
        assertEquals("1:01:02.500", formatTimestampWithMs(3_662_500L))
    }

    @Test
    fun mediaSplitAndFramesPanel_adheresToUiAndIconGuardrails() {
        val panelFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/MediaSplitAndFramesPanel.kt")
        val src = panelFile.readText(Charsets.UTF_8)

        assertFalse("Must have zero RoundedCornerShape( usages", src.contains("RoundedCornerShape("))
        assertFalse("Must not import material.icons", src.contains("androidx.compose.material.icons"))
        assertFalse(
            "Must not reference legacy Icons.* vectors",
            Regex("""\bIcons\.(?:AutoMirrored\.)?(?:Rounded|Filled|Outlined|Sharp|TwoTone)\.\w+""").containsMatchIn(src)
        )
        assertFalse("Must use theme tokens instead of hardcoded Color(0x literals", src.contains("Color(0x"))

        assertTrue(src.contains("fun MediaSplitSegmentsSection("))
        assertTrue(src.contains("fun VideoFramesOptionsPanel("))
        assertTrue(src.contains("LiquidGlassCapsuleSelector("))
        assertTrue(src.contains("OmniSlider("))
        assertTrue(src.contains("OmniSelectableTile("))
        assertTrue(src.contains("squircleShape("))
        assertTrue(src.contains("omniHeading()"))
        assertTrue(src.contains("omniMinTouchTarget()"))
        assertTrue(src.contains("48.dp"))
    }

    @Test
    fun videoToolbox_exposesRequiredFeatureBMethodsAndSafetyCleanup() {
        val toolboxSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/VideoToolbox.kt")
            .readText(Charsets.UTF_8)

        assertTrue(toolboxSrc.contains("intervalSec: Float = 0f"))
        assertTrue(toolboxSrc.contains("outputPng: Boolean = false"))
        assertTrue(toolboxSrc.contains("const val MAX_BATCH_FRAMES = 120"))
        assertTrue(toolboxSrc.contains("suspend fun splitMediaSegmentsToZip("))
        assertTrue(toolboxSrc.contains("suspend fun extractSingleFrame("))
        assertTrue(toolboxSrc.contains("suspend fun renderFramePreview("))
        assertTrue(toolboxSrc.contains("OPTION_CLOSEST"))
        assertTrue(toolboxSrc.contains("rawBmp.recycle()"))
        assertTrue(toolboxSrc.contains("tempDir.deleteRecursively()"))
    }
}
