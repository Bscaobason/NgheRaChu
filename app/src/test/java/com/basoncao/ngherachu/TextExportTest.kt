package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextExportTest {

    private fun sampleTranscript(): Transcript = Transcript(
        id = "test",
        title = "hoi-thao.mp4",
        createdAtMillis = 0L,
        langCode = "vi",
        sourceType = "file",
        durationSec = 3725.678,
        segments = listOf(
            Segment(0.0, 2.5, "Xin chào quý đồng nghiệp."),
            Segment(65.4, 65.5, "Ngắn."),
            Segment(3725.0, 3725.678, "Kết thúc."),
        ),
    )

    @Test
    fun formatClock() {
        assertEquals("00:00", TextExport.formatClock(0.0))
        assertEquals("01:05", TextExport.formatClock(65.4))
        assertEquals("1:02:05", TextExport.formatClock(3725.0))
        assertEquals("00:00", TextExport.formatClock(-3.0))
    }

    @Test
    fun formatSrtTime() {
        assertEquals("00:00:00,000", TextExport.formatSrtTime(0.0))
        assertEquals("00:01:05,400", TextExport.formatSrtTime(65.4))
        assertEquals("01:02:05,678", TextExport.formatSrtTime(3725.678))
    }

    @Test
    fun srtStructure() {
        val srt = TextExport.toSrt(sampleTranscript())
        val blocks = srt.trim().split("\n\n")
        assertEquals(3, blocks.size)
        assertTrue(blocks[0].startsWith("1\n00:00:00,000 --> 00:00:02,500\n"))
        // Đoạn quá ngắn được kéo dài tối thiểu 0,4 giây
        assertTrue(blocks[1].contains("00:01:05,400 --> 00:01:05,800"))
        assertTrue(blocks[2].startsWith("3\n01:02:05,000 --> 01:02:05,678\n"))
    }

    @Test
    fun txtContainsTimestamps() {
        val txt = TextExport.toTxt(sampleTranscript())
        assertTrue(txt.contains("[00:00] Xin chào quý đồng nghiệp."))
        assertTrue(txt.contains("[01:05] Ngắn."))
        assertTrue(txt.contains("Tiếng Việt"))
    }

    @Test
    fun safeFileBaseName() {
        assertEquals("a b c", TextExport.safeFileBaseName("a/b:c"))
        assertEquals("NgheRaChu", TextExport.safeFileBaseName("///"))
        assertTrue(TextExport.safeFileBaseName("x".repeat(200)).length <= 80)
    }
}
