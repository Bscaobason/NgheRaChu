package com.basoncao.ngherachu

import java.util.Locale

/** Định dạng thời gian + xuất TXT/SRT. Logic thuần, có unit test. */
object TextExport {

    /** 65.4 -> "01:05"; 3725.0 -> "1:02:05". */
    fun formatClock(seconds: Double): String {
        val total = seconds.coerceAtLeast(0.0).toLong()
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    /** Mốc SRT chuẩn: 3725.678 -> "01:02:05,678". */
    fun formatSrtTime(seconds: Double): String {
        val clamped = seconds.coerceAtLeast(0.0)
        val totalMillis = Math.round(clamped * 1000.0)
        val h = totalMillis / 3_600_000
        val m = (totalMillis % 3_600_000) / 60_000
        val s = (totalMillis % 60_000) / 1000
        val ms = totalMillis % 1000
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, ms)
    }

    /** Văn bản thuần kèm mốc thời gian từng đoạn. */
    fun toTxt(transcript: Transcript): String {
        val sb = StringBuilder()
        sb.append(transcript.title).append('\n')
        sb.append("Ngôn ngữ: ").append(transcript.langLabel)
            .append(" · Thời lượng: ").append(formatClock(transcript.durationSec))
            .append("\n\n")
        for (segment in transcript.segments) {
            sb.append('[').append(formatClock(segment.startSec)).append("] ")
                .append(segment.text).append('\n')
        }
        return sb.toString().trimEnd() + "\n"
    }

    /** Phụ đề SRT đúng chuẩn: số thứ tự, khoảng thời gian, nội dung, dòng trống. */
    fun toSrt(transcript: Transcript): String {
        val sb = StringBuilder()
        var index = 1
        for (segment in transcript.segments) {
            val text = segment.text.trim()
            if (text.isEmpty()) continue
            // SRT yêu cầu end > start; đoạn quá ngắn thì kéo dài tối thiểu 0,4 giây.
            val end = maxOf(segment.endSec, segment.startSec + 0.4)
            sb.append(index++).append('\n')
            sb.append(formatSrtTime(segment.startSec))
                .append(" --> ")
                .append(formatSrtTime(end))
                .append('\n')
            sb.append(text).append("\n\n")
        }
        return sb.toString()
    }

    /** SRT chỉ bản dịch (đoạn chưa dịch thì giữ bản gốc). */
    fun toTranslatedSrt(transcript: Transcript): String =
        toSrtSegments(transcript.segments.map { segment ->
            segment.copy(text = segment.translatedText?.takeIf { it.isNotBlank() }
                ?: segment.text)
        })

    /** SRT song ngữ: bản gốc ở dòng trên, bản dịch ở dòng dưới. */
    fun toBilingualSrt(transcript: Transcript): String =
        toSrtSegments(transcript.segments.map { segment ->
            val translated = segment.translatedText?.takeIf { it.isNotBlank() }
            segment.copy(
                text = if (translated == null) segment.text
                else segment.text + "\n" + translated,
            )
        })

    private fun toSrtSegments(segments: List<Segment>): String {
        val sb = StringBuilder()
        var index = 1
        for (segment in segments) {
            val text = segment.text.trim()
            if (text.isEmpty()) continue
            val end = maxOf(segment.endSec, segment.startSec + 0.4)
            sb.append(index++).append('\n')
            sb.append(formatSrtTime(segment.startSec))
                .append(" --> ")
                .append(formatSrtTime(end))
                .append('\n')
            sb.append(text).append("\n\n")
        }
        return sb.toString()
    }

    /** Tên file xuất an toàn từ tiêu đề. */
    fun safeFileBaseName(title: String): String {
        val cleaned = title
            .replace(Regex("[\\\\/:*?\"<>|]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
        val base = cleaned.ifEmpty { "NgheRaChu" }
        return if (base.length > 80) base.substring(0, 80).trim() else base
    }
}
