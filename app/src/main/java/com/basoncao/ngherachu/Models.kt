package com.basoncao.ngherachu

/** Lựa chọn ngôn ngữ trên giao diện. */
enum class LangChoice(val code: String, val label: String) {
    AUTO("auto", "Tự động"),
    VI("vi", "Tiếng Việt"),
    EN("en", "English");

    companion object {
        fun fromCode(code: String?): LangChoice =
            entries.firstOrNull { it.code == code } ?: AUTO
    }
}

/** Một đoạn văn bản kèm mốc thời gian (giây, tính từ đầu file/bản ghi). */
data class Segment(
    val startSec: Double,
    val endSec: Double,
    val text: String,
    val translatedText: String? = null,
)

/** Một từ do engine trả về, trước khi gom thành đoạn. */
data class Word(
    val text: String,
    val startSec: Double,
    val endSec: Double,
    val join: Boolean = false,
)

/** Kết quả nhận dạng hoàn chỉnh, cũng là một mục lịch sử. */
data class Transcript(
    val id: String,
    val title: String,
    val createdAtMillis: Long,
    val langCode: String,          // "vi" hoặc "en" (ngôn ngữ thực tế đã dùng)
    val sourceType: String,        // "file", "live" hoặc "link"
    val durationSec: Double,
    val segments: List<Segment>,
    val sourceUrl: String? = null, // link gốc nếu xử lý từ link
    val sourceUri: String? = null, // file local (để lồng tiếng lại), nếu còn quyền đọc
    val translatedLangCode: String? = null, // "vi"/"en" của bản dịch đã lưu
) {
    val plainText: String
        get() = segments.joinToString("\n") { it.text }.trim()

    val hasTranslation: Boolean
        get() = segments.any { !it.translatedText.isNullOrBlank() }

    /** Ngôn ngữ đích khi dịch: ngược với ngôn ngữ gốc. */
    val targetLangCode: String
        get() = if (langCode == "en") "vi" else "en"

    val langLabel: String
        get() = if (langCode == "en") "English" else "Tiếng Việt"
}

/** Gom danh sách từ thành các đoạn dễ đọc / làm phụ đề. */
object SegmentGrouper {
    private const val MAX_SEGMENT_SEC = 12.0
    private const val MAX_SEGMENT_CHARS = 180
    private const val GAP_BREAK_SEC = 1.2

    fun group(words: List<Word>, offsetSec: Double = 0.0): List<Segment> {
        if (words.isEmpty()) return emptyList()
        val segments = mutableListOf<Segment>()
        var current = StringBuilder()
        var segStart = words.first().startSec
        var segEnd = words.first().endSec
        var prevEnd = words.first().endSec

        fun flush() {
            val text = current.toString().trim()
            if (text.isNotEmpty()) {
                segments += Segment(segStart + offsetSec, segEnd + offsetSec, text)
            }
            current = StringBuilder()
        }

        for ((index, word) in words.withIndex()) {
            val gap = word.startSec - prevEnd
            val tooLong = word.endSec - segStart > MAX_SEGMENT_SEC ||
                current.length + word.text.length > MAX_SEGMENT_CHARS
            if (index > 0 && current.isNotEmpty() && (gap > GAP_BREAK_SEC || tooLong)) {
                flush()
                segStart = word.startSec
            }
            if (current.isEmpty()) {
                segStart = word.startSec
            } else if (!word.join && !startsWithPunctuation(word.text)) {
                current.append(' ')
            }
            current.append(word.text)
            segEnd = word.endSec
            prevEnd = word.endSec

            if (endsSentence(word.text)) {
                flush()
            }
        }
        flush()
        return segments
    }

    private fun startsWithPunctuation(text: String): Boolean =
        text.isNotEmpty() && text.first() in ".,!?;:%)]}"

    private fun endsSentence(text: String): Boolean {
        val trimmed = text.trimEnd('"', '\'', ')', ']', '”', '’')
        return trimmed.isNotEmpty() && trimmed.last() in ".!?…"
    }
}
