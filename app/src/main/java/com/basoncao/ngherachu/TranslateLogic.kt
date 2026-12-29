package com.basoncao.ngherachu

/**
 * Logic thuần cho dịch + lồng tiếng: chia lô, parse JSON Gemini,
 * tính tốc độ đọc TTS. Không phụ thuộc Android, có unit test.
 */
object TranslateLogic {

    /** Số đoạn tối đa mỗi lô gửi Gemini (giữ ngữ cảnh, tránh vượt token). */
    const val GEMINI_BATCH_SIZE = 40

    /** Tổng ký tự tối đa mỗi lô Gemini. */
    const val GEMINI_BATCH_MAX_CHARS = 6000

    /**
     * Chia danh sách đoạn thành các lô theo số đoạn + tổng ký tự.
     * Trả về danh sách các khoảng chỉ số [start, end) để giữ đúng thứ tự.
     */
    fun batches(
        texts: List<String>,
        maxItems: Int = GEMINI_BATCH_SIZE,
        maxChars: Int = GEMINI_BATCH_MAX_CHARS,
    ): List<IntRange> {
        if (texts.isEmpty()) return emptyList()
        val result = mutableListOf<IntRange>()
        var start = 0
        var chars = 0
        for (i in texts.indices) {
            val len = texts[i].length
            val count = i - start
            if (count > 0 && (count >= maxItems || chars + len > maxChars)) {
                result += start until i
                start = i
                chars = 0
            }
            chars += len
        }
        result += start until texts.size
        return result
    }

    /**
     * Parse mảng JSON chuỗi do Gemini trả về, ví dụ ["câu 1", "câu 2"].
     * Chịu được rào ```json ... ``` bao quanh. Trả null nếu không đúng dạng
     * hoặc số phần tử không khớp [expectedCount] (khi > 0).
     */
    fun parseJsonStringArray(raw: String, expectedCount: Int = -1): List<String>? {
        var text = raw.trim()
        if (text.startsWith("```")) {
            text = text.removePrefix("```json").removePrefix("```").trim()
            if (text.endsWith("```")) text = text.dropLast(3).trim()
        }
        val start = text.indexOf('[')
        val end = text.lastIndexOf(']')
        if (start < 0 || end <= start) return null
        text = text.substring(start, end + 1)

        val result = mutableListOf<String>()
        var i = 1
        fun skipWs() {
            while (i < text.length && text[i].isWhitespace()) i++
        }
        skipWs()
        if (i < text.length && text[i] == ']') {
            return if (expectedCount <= 0 || expectedCount == 0) result else null
        }
        while (i < text.length) {
            skipWs()
            if (i >= text.length || text[i] != '"') return null
            i++
            val sb = StringBuilder()
            var closed = false
            while (i < text.length) {
                val c = text[i]
                when {
                    c == '"' -> {
                        closed = true
                        i++
                        break
                    }
                    c == '\\' -> {
                        if (i + 1 >= text.length) return null
                        when (val esc = text[i + 1]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 5 >= text.length) return null
                                val hex = text.substring(i + 2, i + 6)
                                val code = hex.toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> return null
                        }
                        i += 2
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            if (!closed) return null
            result += sb.toString()
            skipWs()
            when {
                i < text.length && text[i] == ',' -> i++
                i < text.length && text[i] == ']' -> {
                    i++
                    break
                }
                else -> return null
            }
        }
        if (expectedCount > 0 && result.size != expectedCount) return null
        return result
    }

    /**
     * Ước lượng thời lượng đọc (giây) ở tốc độ 1.0.
     * Tiếng Việt ~14 ký tự/giây, tiếng Anh ~15 ký tự/giây khi đọc rõ.
     */
    fun estimateSpeechSec(text: String, langCode: String): Double {
        val chars = text.trim().length.coerceAtLeast(1)
        val charsPerSec = if (langCode == "vi") 14.0 else 15.0
        return chars / charsPerSec
    }

    /**
     * Tốc độ đọc TTS để câu dịch vừa khoảng thời gian của đoạn gốc,
     * giới hạn 0.7–1.6 để giọng không quá chậm/nhanh.
     */
    fun ttsSpeechRate(text: String, langCode: String, slotSec: Double): Float {
        if (slotSec <= 0.2) return 1.6f
        val estimated = estimateSpeechSec(text, langCode)
        return (estimated / slotSec).toFloat().coerceIn(0.7f, 1.6f)
    }
}

/** Logic thuần cho trạng thái/lỗi model dịch offline ML Kit (có unit test). */
object TranslateModelLogic {

    enum class ErrorKind { NO_NETWORK, PLAY_SERVICES, TOO_LONG, OTHER }

    fun statusText(viDownloaded: Boolean, enDownloaded: Boolean): String {
        fun mark(ok: Boolean) = if (ok) "đã tải ✓" else "chưa tải"
        val head = if (viDownloaded && enDownloaded) {
            "Model dịch offline đã sẵn sàng, dịch không cần mạng."
        } else {
            "Model dịch offline chưa đủ (cần tải lần đầu, khoảng 30 MB mỗi ngôn ngữ)."
        }
        return "$head\nTiếng Việt: ${mark(viDownloaded)} · English: ${mark(enDownloaded)}"
    }

    fun classifyError(message: String?): ErrorKind {
        val m = message.orEmpty().lowercase()
        return when {
            "timed out" in m || "timeout" in m -> ErrorKind.TOO_LONG
            "play services" in m || "google play" in m || "gms" in m ||
                "service_missing" in m || "service_invalid" in m ||
                "service_disabled" in m || "service_updating" in m ->
                ErrorKind.PLAY_SERVICES
            "network" in m || "internet" in m || "connection" in m ||
                "unable to resolve" in m || "offline" in m -> ErrorKind.NO_NETWORK
            else -> ErrorKind.OTHER
        }
    }

    fun errorMessage(kind: ErrorKind, detail: String?): String {
        val tail = " Anh có thể thử lại khi có Wi-Fi, hoặc chuyển cách dịch " +
            "sang Gemini trong Cài đặt → Dịch & lồng tiếng."
        val extra = if (detail.isNullOrBlank()) "" else " Chi tiết: $detail"
        return when (kind) {
            ErrorKind.NO_NETWORK ->
                "Không tải được model dịch offline vì máy chưa vào được Internet." + tail + extra
            ErrorKind.PLAY_SERVICES ->
                "Google Play services trên máy chưa sẵn sàng để tải model dịch " +
                    "(có thể đang cập nhật hoặc bị tắt). Hãy mở Play Store cập nhật " +
                    "Google Play services rồi thử lại." + tail + extra
            ErrorKind.TOO_LONG ->
                "Tải model dịch offline quá lâu (mạng chậm hoặc Google Play " +
                    "services tải ngầm bị trì hoãn). Model có thể vẫn đang tải " +
                    "ngầm; chờ vài phút rồi kiểm tra trạng thái trong Cài đặt." + tail + extra
            ErrorKind.OTHER ->
                "Chưa tải được model dịch offline." + tail + extra
        }
    }

    /** mm:ss cho thời gian đã chờ tải. */
    fun elapsedLabel(elapsedSec: Long): String {
        val s = elapsedSec.coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }
}
