package com.basoncao.ngherachu

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Resample về 16 kHz mono float [-1, 1] cho TinyASR.
 * Logic thuần, có unit test. Nội suy tuyến tính, giữ phần đuôi chưa dùng
 * sang chunk sau để không bị đứt tiếng ở ranh giới chunk.
 */
class Resampler16k(private val inputRate: Int) {

    init {
        require(inputRate > 0) { "Tần số lấy mẫu không hợp lệ: $inputRate" }
    }

    private var pending: FloatArray = FloatArray(0)
    private var pos: Double = 0.0  // vị trí mẫu đầu ra kế tiếp trong [pending]

    fun process(input: FloatArray): FloatArray {
        if (input.isEmpty()) return FloatArray(0)
        if (inputRate == TARGET_RATE) return input.copyOf()

        val buf = FloatArray(pending.size + input.size)
        pending.copyInto(buf, 0)
        input.copyInto(buf, pending.size)

        val step = inputRate.toDouble() / TARGET_RATE.toDouble()
        val out = ArrayList<Float>((buf.size / step).toInt() + 2)
        while (pos < buf.size - 1) {
            val i = pos.toInt()
            val frac = (pos - i).toFloat()
            out.add(buf[i] * (1f - frac) + buf[i + 1] * frac)
            pos += step
        }
        // Bỏ phần đã dùng, giữ lại từ mẫu chứa vị trí kế tiếp.
        val drop = pos.toInt().coerceAtMost(buf.size)
        pending = buf.copyOfRange(drop, buf.size)
        pos -= drop
        return out.toFloatArray()
    }

    fun finish(): FloatArray {
        // Phần đuôi còn lại ngắn hơn một bước resample, bỏ qua để tránh click.
        pending = FloatArray(0)
        pos = 0.0
        return FloatArray(0)
    }

    companion object {
        const val TARGET_RATE = 16_000
    }
}

object AudioMath {

    /** Trộn nhiều kênh PCM float xen kẽ thành mono bằng trung bình. */
    fun downmixToMono(interleaved: FloatArray, channels: Int): FloatArray {
        require(channels >= 1) { "Số kênh không hợp lệ: $channels" }
        if (channels == 1) return interleaved.copyOf()
        val frames = interleaved.size / channels
        val out = FloatArray(frames)
        for (frame in 0 until frames) {
            var sum = 0f
            val base = frame * channels
            for (ch in 0 until channels) {
                sum += interleaved[base + ch]
            }
            out[frame] = sum / channels
        }
        return out
    }

    /** PCM 16-bit little-endian (ByteArray) -> float [-1, 1], giữ nguyên số kênh. */
    fun pcm16ToFloat(bytes: ByteArray, offset: Int, length: Int): FloatArray {
        val samples = length / 2
        val out = FloatArray(samples)
        for (i in 0 until samples) {
            val lo = bytes[offset + i * 2].toInt() and 0xFF
            val hi = bytes[offset + i * 2 + 1].toInt()
            val value = (hi shl 8) or lo
            out[i] = value / 32768f
        }
        return out
    }

    /** Mức âm RMS của một đoạn, dùng cho hiển thị + phát hiện khoảng lặng. */
    fun rms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0
        for (s in samples) sum += s.toDouble() * s.toDouble()
        return sqrt(sum / samples.size).toFloat()
    }

    fun peak(samples: FloatArray): Float {
        var max = 0f
        for (s in samples) {
            val a = abs(s)
            if (a > max) max = a
        }
        return max
    }
}

private fun ArrayList<Float>.toFloatArray(): FloatArray {
    val out = FloatArray(size)
    for (i in indices) out[i] = this[i]
    return out
}
