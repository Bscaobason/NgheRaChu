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

/** Chất lượng video khi lồng tiếng từ link (file local giữ nguyên). */
enum class DubVideoQuality(val maxHeight: Int, val label: String) {
    P360(360, "360p"),
    P480(480, "480p"),
    P720(720, "720p"),
    P1080(1080, "1080p"),
    MAX(0, "Cao nhất");

    companion object {
        fun fromMaxHeight(value: Int): DubVideoQuality =
            entries.firstOrNull { it.maxHeight == value } ?: P720
    }
}

/** Phụ đề mềm ghép vào video lồng tiếng (tắt/bật được, không hardsub). */
enum class SubtitleMode(val code: String, val label: String) {
    NONE("none", "Không ghép"),
    TRANSLATED("translated", "Phụ đề bản dịch"),
    BILINGUAL("bilingual", "Phụ đề song ngữ"),
    ORIGINAL("original", "Phụ đề gốc");

    companion object {
        fun fromCode(code: String?): SubtitleMode =
            entries.firstOrNull { it.code == code } ?: TRANSLATED
    }
}

/** Âm thanh trong video xuất ra. */
enum class AudioMode(val code: String, val label: String) {
    DUBBED("dubbed", "Lồng tiếng"),
    ORIGINAL("original", "Tiếng gốc"),
    BOTH("both", "Cả hai track");

    /** Có đọc bản dịch bằng TTS không. */
    val needsDubbed: Boolean get() = this != ORIGINAL

    /** Có cần track tiếng gốc riêng (không tính ducking nền) không. */
    val needsOriginalTrack: Boolean get() = this != DUBBED

    /** Nhãn nút tạo video theo chế độ. */
    val buttonLabel: String
        get() = when (this) {
            DUBBED -> "Tạo video lồng tiếng"
            ORIGINAL -> "Tạo video phụ đề"
            BOTH -> "Tạo video 2 track tiếng"
        }

    /** Hậu tố tên file xuất ra. */
    val fileSuffix: String
        get() = when (this) {
            DUBBED -> "-long-tieng"
            ORIGINAL -> "-phu-de"
            BOTH -> "-hai-tieng"
        }

    /** Cụm mô tả trong thông báo xong. */
    val doneLabel: String
        get() = when (this) {
            DUBBED -> "video lồng tiếng"
            ORIGINAL -> "video tiếng gốc"
            BOTH -> "video 2 track tiếng (lồng tiếng mặc định, tiếng gốc chọn thêm)"
        }

    /**
     * Có bắt buộc bản dịch trước khi tạo video không: lồng tiếng luôn cần;
     * tiếng gốc chỉ cần khi phụ đề ghép là bản dịch/song ngữ.
     */
    fun needsTranslation(subtitleMode: SubtitleMode): Boolean =
        needsDubbed || subtitleMode == SubtitleMode.TRANSLATED ||
            subtitleMode == SubtitleMode.BILINGUAL

    companion object {
        fun fromCode(code: String?): AudioMode =
            entries.firstOrNull { it.code == code } ?: DUBBED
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

/**
 * Chuỗi đọc từ JSON lịch sử: JSONObject.NULL qua optString thành chữ
 * "null" chứ không phải null thật, nên phải lọc cả trường hợp đó
 * (nếu không, bản ghi trực tiếp cũng bị coi là có link gốc "null").
 */
internal fun cleanStoredNullable(value: String?): String? =
    value?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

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
