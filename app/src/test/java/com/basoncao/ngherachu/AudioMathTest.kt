package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioMathTest {

    @Test
    fun downmixStereo() {
        val interleaved = floatArrayOf(1f, -1f, 0.5f, 0.5f, 0.2f, 0.4f)
        val mono = AudioMath.downmixToMono(interleaved, 2)
        assertEquals(3, mono.size)
        assertEquals(0f, mono[0], 0.0001f)
        assertEquals(0.5f, mono[1], 0.0001f)
        assertEquals(0.3f, mono[2], 0.0001f)
    }

    @Test
    fun pcm16Conversion() {
        // 0, 32767, -32768 theo little-endian
        val bytes = byteArrayOf(0, 0, -1, 0x7F, 0, -128)
        val floats = AudioMath.pcm16ToFloat(bytes, 0, bytes.size)
        assertEquals(0f, floats[0], 0.0001f)
        assertEquals(32767 / 32768f, floats[1], 0.0001f)
        assertEquals(-1f, floats[2], 0.0001f)
    }

    @Test
    fun resample48kTo16kLength() {
        val input = FloatArray(48_000) { i -> sin(2 * PI * 440 * i / 48_000).toFloat() }
        val resampler = Resampler16k(48_000)
        var outSize = 0
        // Đẩy theo từng đoạn nhỏ như khi giải mã file
        var offset = 0
        while (offset < input.size) {
            val end = minOf(offset + 4_096, input.size)
            outSize += resampler.process(input.copyOfRange(offset, end)).size
            offset = end
        }
        outSize += resampler.finish().size
        // 1 giây ở 16 kHz, sai lệch cho phép vài mẫu ở biên
        assertTrue("outSize=$outSize", outSize in 15_990..16_010)
    }

    @Test
    fun resample44100KeepsSineShape() {
        val input = FloatArray(44_100) { i -> sin(2 * PI * 440 * i / 44_100).toFloat() }
        val out = Resampler16k(44_100).process(input)
        assertTrue(out.size in 15_990..16_010)
        // Biên độ vẫn gần 1, không bị méo thành 0
        assertTrue(AudioMath.peak(out) > 0.95f)
        assertTrue(AudioMath.rms(out) > 0.6f)
    }

    @Test
    fun resample16kPassthrough() {
        val input = floatArrayOf(0.1f, -0.2f, 0.3f)
        val out = Resampler16k(16_000).process(input)
        assertEquals(input.size, out.size)
        for (i in input.indices) assertEquals(input[i], out[i], 0.0001f)
    }

    @Test
    fun segmentGrouping() {
        val words = listOf(
            Word("Xin", 0.0, 0.3),
            Word("chào", 0.35, 0.6),
            Word(".", 0.6, 0.65, join = true),
            Word("Hôm", 2.5, 2.8),
            Word("nay", 2.85, 3.1),
        )
        val segments = SegmentGrouper.group(words)
        assertEquals(2, segments.size)
        assertEquals("Xin chào.", segments[0].text)
        assertEquals("Hôm nay", segments[1].text)
        assertEquals(2.5, segments[1].startSec, 0.001)
    }
}
