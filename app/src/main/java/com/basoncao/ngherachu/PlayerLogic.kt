package com.basoncao.ngherachu

/** Chế độ tiếng khi xem trực tiếp trong app. */
enum class WatchAudioMode(val label: String) {
    DUBBED("Tiếng lồng"),
    ORIGINAL("Tiếng gốc"),
    BOTH("Lồng + gốc nhỏ");

    /** Âm lượng tiếng gốc (0..1) theo chế độ. */
    val originalVolume: Float
        get() = when (this) {
            DUBBED -> 0f
            ORIGINAL -> 1f
            BOTH -> 0.15f
        }

    val playsDub: Boolean get() = this != ORIGINAL

    fun next(): WatchAudioMode = entries[(ordinal + 1) % entries.size]
}

/** Chế độ phụ đề đè lên hình khi xem trực tiếp. */
enum class WatchSubtitleMode(val label: String) {
    BILINGUAL("Song ngữ"),
    TRANSLATED("Bản dịch"),
    ORIGINAL("Gốc"),
    OFF("Tắt");

    fun next(hasTranslation: Boolean): WatchSubtitleMode {
        var candidate = entries[(ordinal + 1) % entries.size]
        if (!hasTranslation &&
            (candidate == BILINGUAL || candidate == TRANSLATED)
        ) {
            candidate = ORIGINAL
        }
        return candidate
    }
}

/** Logic thuần của trình phát xem trực tiếp, có unit test. */
object PlayerLogic {

    /** Đoạn đang hiện tại [positionSec], -1 nếu đang ở khoảng lặng. */
    fun cueIndexAt(segments: List<Segment>, positionSec: Double): Int {
        var lo = 0
        var hi = segments.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val segment = segments[mid]
            when {
                positionSec < segment.startSec -> hi = mid - 1
                positionSec >= segment.endSec -> {
                    found = mid
                    lo = mid + 1
                }
                else -> return mid
            }
        }
        // Giữ phụ đề đoạn vừa qua tối đa 1 giây trong khoảng lặng ngắn.
        if (found >= 0 && positionSec - segments[found].endSec <= 1.0) {
            return found
        }
        return -1
    }

    /** Hai dòng phụ đề (chính, phụ) theo chế độ; rỗng = không hiện. */
    fun cueLines(
        segment: Segment?,
        mode: WatchSubtitleMode,
    ): Pair<String, String> {
        if (segment == null || mode == WatchSubtitleMode.OFF) return "" to ""
        val translated = segment.translatedText?.trim().orEmpty()
        return when (mode) {
            WatchSubtitleMode.BILINGUAL ->
                if (translated.isNotEmpty()) {
                    translated to segment.text.trim()
                } else {
                    segment.text.trim() to ""
                }
            WatchSubtitleMode.TRANSLATED ->
                (translated.ifEmpty { segment.text.trim() }) to ""
            WatchSubtitleMode.ORIGINAL -> segment.text.trim() to ""
            WatchSubtitleMode.OFF -> "" to ""
        }
    }

    /**
     * Đoạn lồng tiếng cần bắt đầu đọc tại [positionSec]: đoạn chứa vị trí
     * hoặc đoạn sắp tới trong 0,35 giây, chưa đọc trong lượt này.
     */
    fun dubSegmentToStart(
        segments: List<Segment>,
        positionSec: Double,
        alreadyStarted: Set<Int>,
    ): Int {
        for ((index, segment) in segments.withIndex()) {
            if (segment.translatedText.isNullOrBlank()) continue
            if (index in alreadyStarted) continue
            if (positionSec >= segment.startSec - 0.35 &&
                positionSec < segment.endSec
            ) {
                return index
            }
            if (segment.startSec > positionSec + 0.35) break
        }
        return -1
    }

    /**
     * Âm lượng tiếng gốc thực tế. Chế độ Tiếng lồng chỉ tắt tiếng gốc
     * khi tiếng lồng đã sẵn sàng/đang phát; lúc còn chuẩn bị hoặc lỗi
     * thì giữ tiếng gốc để không bao giờ im lặng hoàn toàn.
     */
    fun effectiveOriginalVolume(
        mode: WatchAudioMode,
        dubReady: Boolean,
    ): Float = when (mode) {
        WatchAudioMode.ORIGINAL -> 1f
        WatchAudioMode.BOTH -> 0.15f
        WatchAudioMode.DUBBED -> if (dubReady) 0f else 1f
    }

    /**
     * Vị trí bắt đầu trong file tiếng lồng khi đoạn đã trôi qua một
     * phần (tổng hợp xong muộn): nhảy tới đúng chỗ tương ứng thay vì
     * đọc lại từ đầu và lệch mốc.
     */
    fun dubStartOffsetMs(segment: Segment, positionSec: Double): Int =
        ((positionSec - segment.startSec) * 1000).toInt().coerceAtLeast(0)

    /** Thứ tự chuẩn bị tiếng lồng: từ đoạn gần vị trí hiện tại trở đi. */
    fun prepareOrder(
        segments: List<Segment>,
        positionSec: Double,
    ): List<Int> {
        val withText = segments.indices.filter {
            !segments[it].translatedText.isNullOrBlank()
        }
        val upcoming = withText.filter { segments[it].endSec > positionSec }
        val past = withText.filter { segments[it].endSec <= positionSec }
        return upcoming + past
    }
}
