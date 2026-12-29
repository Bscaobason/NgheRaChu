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

    /**
     * Nội dung các đoạn (kèm bản dịch "→ ..." nếu có), có hoặc không có
     * mốc [mm:ss] ở đầu đoạn. Dùng cho hiển thị và Sao chép.
     */
    fun toPlainText(transcript: Transcript, showTimestamps: Boolean): String =
        transcript.segments.joinToString("\n\n") { segment ->
            val head = if (showTimestamps) {
                "[${formatClock(segment.startSec)}] ${segment.text}"
            } else {
                segment.text
            }
            val translated = segment.translatedText?.takeIf { it.isNotBlank() }
            if (translated == null) head else head + "\n→ " + translated
        }

    /** Văn bản thuần xuất TXT/chia sẻ; mốc thời gian theo [showTimestamps]. */
    fun toTxt(transcript: Transcript, showTimestamps: Boolean = true): String {
        val sb = StringBuilder()
        sb.append(transcript.title).append('\n')
        sb.append("Ngôn ngữ: ").append(transcript.langLabel)
            .append(" · Thời lượng: ").append(formatClock(transcript.durationSec))
            .append("\n\n")
        sb.append(toPlainText(transcript, showTimestamps))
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

    /** Một cue phụ đề mềm: khoảng thời gian + nội dung (có thể 2 dòng). */
    data class SubtitleCue(val startSec: Double, val endSec: Double, val text: String)

    /**
     * Cue phụ đề mềm theo [mode]: bản dịch / song ngữ / gốc.
     * Đoạn chưa dịch thì giữ bản gốc. End luôn > start, cue không chồng nhau
     * (cắt end ở đầu cue sau nếu cần).
     */
    fun subtitleCues(transcript: Transcript, mode: SubtitleMode): List<SubtitleCue> {
        if (mode == SubtitleMode.NONE) return emptyList()
        val cues = mutableListOf<SubtitleCue>()
        for (segment in transcript.segments) {
            val translated = segment.translatedText?.takeIf { it.isNotBlank() }
            val text = when (mode) {
                SubtitleMode.TRANSLATED -> translated ?: segment.text
                SubtitleMode.BILINGUAL ->
                    if (translated == null) segment.text
                    else segment.text + "\n" + translated
                SubtitleMode.ORIGINAL -> segment.text
                SubtitleMode.NONE -> ""
            }.trim()
            if (text.isEmpty()) continue
            val start = segment.startSec.coerceAtLeast(0.0)
            val end = maxOf(segment.endSec, start + 0.4)
            cues += SubtitleCue(start, end, text)
        }
        cues.sortBy { it.startSec }
        return cues.mapIndexed { index, cue ->
            val nextStart = cues.getOrNull(index + 1)?.startSec
            if (nextStart != null && cue.endSec > nextStart && nextStart > cue.startSec) {
                cue.copy(endSec = nextStart)
            } else {
                cue
            }
        }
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
