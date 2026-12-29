package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SoftSubTest {

    private fun transcript() = Transcript(
        id = "t1",
        title = "Test",
        createdAtMillis = 0,
        langCode = "en",
        sourceType = "link",
        durationSec = 10.0,
        segments = listOf(
            Segment(1.0, 3.0, "Hello", "Xin chào"),
            Segment(4.0, 6.5, "World", "Thế giới"),
        ),
        translatedLangCode = "vi",
    )

    @Test
    fun cuesByMode() {
        val translated = TextExport.subtitleCues(transcript(), SubtitleMode.TRANSLATED)
        assertEquals(listOf("Xin chào", "Thế giới"), translated.map { it.text })
        val bilingual = TextExport.subtitleCues(transcript(), SubtitleMode.BILINGUAL)
        assertEquals("Hello\nXin chào", bilingual[0].text)
        val original = TextExport.subtitleCues(transcript(), SubtitleMode.ORIGINAL)
        assertEquals("Hello", original[0].text)
        assertTrue(TextExport.subtitleCues(transcript(), SubtitleMode.NONE).isEmpty())
    }

    @Test
    fun samplesCoverTimelineWithGaps() {
        val cues = TextExport.subtitleCues(transcript(), SubtitleMode.TRANSLATED)
        val samples = Mp4SoftSub.buildSamples(cues, 10_000)
        assertEquals(10_000L, samples.sumOf { it.durationMs })
        assertEquals("", samples.first().text) // trống 0–1s
        assertEquals(1000L, samples.first().durationMs)
        assertEquals("Xin chào", samples[1].text)
        assertEquals(2000L, samples[1].durationMs)
    }

    @Test
    fun encodeSampleTx3g() {
        val encoded = Mp4SoftSub.encodeSample("Xin chào")
        val textBytes = "Xin chào".toByteArray(Charsets.UTF_8)
        assertEquals(2 + textBytes.size, encoded.size)
        assertEquals(textBytes.size, ((encoded[0].toInt() and 0xFF) shl 8) or
            (encoded[1].toInt() and 0xFF))
    }

    @Test
    fun packedLanguage() {
        // vie = (v-0x60)<<10 | (i-0x60)<<5 | (e-0x60)
        assertEquals((22 shl 10) or (9 shl 5) or 5, Mp4SoftSub.packedLanguage("vi"))
        assertEquals((5 shl 10) or (14 shl 5) or 7, Mp4SoftSub.packedLanguage("en"))
    }

    /** MP4 tối thiểu: ftyp + mdat + moov(mvhd + trak video có stco). */
    private fun syntheticMp4(moovFirst: Boolean): ByteArray {
        fun box(type: String, content: ByteArray): ByteArray {
            val buffer = ByteBuffer.allocate(8 + content.size)
                .order(ByteOrder.BIG_ENDIAN)
            buffer.putInt(8 + content.size)
            buffer.put(type.toByteArray(Charsets.US_ASCII))
            buffer.put(content)
            return buffer.array()
        }
        fun fullBox(type: String, flags: Int, content: ByteArray): ByteArray {
            val body = ByteBuffer.allocate(4 + content.size)
                .order(ByteOrder.BIG_ENDIAN)
            body.put(0); body.put(0); body.put(0); body.put(flags.toByte())
            body.put(content)
            return box(type, body.array())
        }
        val ftyp = box("ftyp", "isom".toByteArray() + ByteArray(8))
        val videoData = ByteArray(100) { 0x55 }
        val mdat = box("mdat", videoData)
        // stco trỏ tới dữ liệu video: vị trí phụ thuộc thứ tự hộp, tính sau.
        fun moov(stcoOffset: Int): ByteArray {
            val mvhd = fullBox(
                "mvhd", 0,
                ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN).apply {
                    putInt(0); putInt(0); putInt(1000); putInt(10_000); putInt(0)
                }.array() + ByteArray(80),
            )
            val tkhd = fullBox(
                "tkhd", 7,
                ByteBuffer.allocate(80).order(ByteOrder.BIG_ENDIAN).apply {
                    putInt(0); putInt(0); putInt(1); putInt(0); putInt(10_000)
                }.array(),
            )
            val stco = fullBox(
                "stco", 0,
                ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
                    putInt(1); putInt(stcoOffset)
                }.array(),
            )
            val stbl = box("stbl", stco)
            val minf = box("minf", stbl)
            val mdia = box("mdia", minf)
            val trak = box("trak", tkhd + mdia)
            return box("moov", mvhd + trak)
        }
        return if (moovFirst) {
            val probe = moov(0)
            val videoOffset = ftyp.size + probe.size + 8
            ftyp + moov(videoOffset) + mdat
        } else {
            val videoOffset = ftyp.size + 8
            ftyp + mdat + moov(videoOffset)
        }
    }

    @Test
    fun addSubtitleTrackMoovLast() {
        val input = File.createTempFile("input-", ".mp4")
        val output = File.createTempFile("output-", ".mp4")
        try {
            input.writeBytes(syntheticMp4(moovFirst = false))
            val cues = TextExport.subtitleCues(transcript(), SubtitleMode.TRANSLATED)
            Mp4SoftSub.addSubtitleTrack(input, output, cues, 10.0, "vi", "Tiếng Việt")
            val bytes = output.readBytes()
            val text = String(bytes, Charsets.ISO_8859_1)
            assertTrue(text.contains("tx3g"))
            assertTrue(text.contains("text"))
            assertTrue(bytes.size > input.length())
            // Hai trak trong moov.
            assertEquals(2, Regex("trak").findAll(text).count())
        } finally {
            input.delete(); output.delete()
        }
    }

    @Test
    fun addSubtitleTrackMoovFirstAdjustsStco() {
        val input = File.createTempFile("input-", ".mp4")
        val output = File.createTempFile("output-", ".mp4")
        try {
            val original = syntheticMp4(moovFirst = true)
            input.writeBytes(original)
            val cues = TextExport.subtitleCues(transcript(), SubtitleMode.BILINGUAL)
            Mp4SoftSub.addSubtitleTrack(input, output, cues, 10.0, "vi", "Song ngữ")
            val bytes = output.readBytes()
            // stco của track video phải trỏ đúng dữ liệu 0x55 trong file ra.
            val stcoAt = String(bytes, Charsets.ISO_8859_1).indexOf("stco")
            assertTrue(stcoAt > 0)
            val countAt = stcoAt + 4 + 4 // type + version/flags
            val offsetAt = countAt + 4
            val offset = ByteBuffer.wrap(bytes, offsetAt, 4)
                .order(ByteOrder.BIG_ENDIAN).int
            assertEquals(0x55, bytes[offset].toInt() and 0xFF)
            assertTrue(offset > original.size - 100)
        } finally {
            input.delete(); output.delete()
        }
    }
}
