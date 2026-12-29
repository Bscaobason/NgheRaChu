package com.basoncao.ngherachu

import android.content.Context

/** Cài đặt người dùng, lưu trong SharedPreferences. */
object AppSettings {
    private const val PREFS = "ngherachu"
    private const val KEY_LANG = "lang"
    private const val KEY_AUTO_UPDATE = "auto_check_update"
    private const val KEY_BEAM = "beam"
    private const val KEY_TIMESTAMPS = "show_timestamps"
    private const val KEY_LAST_UPDATE_CHECK = "last_update_check"
    private const val KEY_KEEP_TEMP = "keep_temp_link_file"
    private const val KEY_WIFI_ONLY = "link_wifi_only"
    private const val KEY_TRANSLATE_ENGINE = "translate_engine"
    private const val KEY_DUB_KEEP_ORIGINAL = "dub_keep_original"
    private const val KEY_DUB_VIDEO_QUALITY = "dub_video_quality"
    private const val KEY_SUBTITLE_MODE = "subtitle_mode"
    private const val KEY_AUDIO_MODE = "audio_mode"
    private const val KEY_VOICE_SOURCE_PREFIX = "voice_source_"
    private const val KEY_SYSTEM_VOICE_PREFIX = "system_voice_"
    private const val KEY_PIPER_VOICE_PREFIX = "piper_voice_"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun defaultLang(context: Context): LangChoice =
        LangChoice.fromCode(prefs(context).getString(KEY_LANG, null))

    fun setDefaultLang(context: Context, choice: LangChoice) {
        prefs(context).edit().putString(KEY_LANG, choice.code).apply()
    }

    /** Tự kiểm tra cập nhật khi mở app (tối đa 1 lần/ngày). Mặc định bật. */
    fun autoCheckUpdate(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_UPDATE, true)

    fun setAutoCheckUpdate(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_UPDATE, enabled).apply()
    }

    /**
     * Chất lượng nhận dạng: 0 = mặc định engine (beam 4, chính xác hơn),
     * 1 = beam 1 (nhanh hơn, kém chính xác hơn một chút).
     */
    fun beam(context: Context): Int = prefs(context).getInt(KEY_BEAM, 0)

    fun setBeam(context: Context, beam: Int) {
        prefs(context).edit().putInt(KEY_BEAM, if (beam == 1) 1 else 0).apply()
    }

    fun showTimestamps(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TIMESTAMPS, true)

    fun setShowTimestamps(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_TIMESTAMPS, show).apply()
    }

    fun lastUpdateCheck(context: Context): Long =
        prefs(context).getLong(KEY_LAST_UPDATE_CHECK, 0L)

    fun setLastUpdateCheck(context: Context, millis: Long) {
        prefs(context).edit().putLong(KEY_LAST_UPDATE_CHECK, millis).apply()
    }

    /** Giữ file tạm đã tải từ link sau khi xử lý. Mặc định xóa. */
    fun keepTempLinkFile(context: Context): Boolean =
        prefs(context).getBoolean(KEY_KEEP_TEMP, false)

    fun setKeepTempLinkFile(context: Context, keep: Boolean) {
        prefs(context).edit().putBoolean(KEY_KEEP_TEMP, keep).apply()
    }

    /** Chỉ tải nội dung từ link khi có Wi-Fi. Mặc định tắt. */
    fun linkWifiOnly(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WIFI_ONLY, false)

    fun setLinkWifiOnly(context: Context, wifiOnly: Boolean) {
        prefs(context).edit().putBoolean(KEY_WIFI_ONLY, wifiOnly).apply()
    }

    /** Cách dịch: "offline" (ML Kit trên máy) hoặc "gemini" (API key riêng). */
    fun translateEngine(context: Context): String =
        if (prefs(context).getString(KEY_TRANSLATE_ENGINE, null) == "gemini") {
            "gemini"
        } else {
            "offline"
        }

    fun setTranslateEngine(context: Context, engine: String) {
        prefs(context).edit()
            .putString(KEY_TRANSLATE_ENGINE, if (engine == "gemini") "gemini" else "offline")
            .apply()
    }

    /** Lồng tiếng: giữ tiếng gốc nhỏ ở nền (ducking). Mặc định bật. */
    fun dubKeepOriginal(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DUB_KEEP_ORIGINAL, true)

    fun setDubKeepOriginal(context: Context, keep: Boolean) {
        prefs(context).edit().putBoolean(KEY_DUB_KEEP_ORIGINAL, keep).apply()
    }

    /** Chất lượng video lồng tiếng từ link. Mặc định 720p. */
    fun dubVideoQuality(context: Context): DubVideoQuality =
        DubVideoQuality.fromMaxHeight(
            prefs(context).getInt(KEY_DUB_VIDEO_QUALITY, DubVideoQuality.P720.maxHeight),
        )

    fun setDubVideoQuality(context: Context, quality: DubVideoQuality) {
        prefs(context).edit().putInt(KEY_DUB_VIDEO_QUALITY, quality.maxHeight).apply()
    }

    /** Phụ đề mềm ghép vào video lồng tiếng. Mặc định bản dịch. */
    fun subtitleMode(context: Context): SubtitleMode =
        SubtitleMode.fromCode(prefs(context).getString(KEY_SUBTITLE_MODE, null))

    fun setSubtitleMode(context: Context, mode: SubtitleMode) {
        prefs(context).edit().putString(KEY_SUBTITLE_MODE, mode.code).apply()
    }

    /** Âm thanh video xuất ra: lồng tiếng / tiếng gốc / cả hai track. */
    fun audioMode(context: Context): AudioMode =
        AudioMode.fromCode(prefs(context).getString(KEY_AUDIO_MODE, null))

    fun setAudioMode(context: Context, mode: AudioMode) {
        prefs(context).edit().putString(KEY_AUDIO_MODE, mode.code).apply()
    }

    /** Nguồn giọng đọc riêng từng ngôn ngữ đích ("vi"/"en"). */
    fun voiceSource(context: Context, langCode: String): VoiceSource =
        VoiceSource.fromCode(
            prefs(context).getString(KEY_VOICE_SOURCE_PREFIX + langCode, null),
        )

    fun setVoiceSource(context: Context, langCode: String, source: VoiceSource) {
        prefs(context).edit()
            .putString(KEY_VOICE_SOURCE_PREFIX + langCode, source.code)
            .apply()
    }

    /** Tên giọng hệ thống đã chọn cho ngôn ngữ đích; null = mặc định máy. */
    fun systemVoiceName(context: Context, langCode: String): String? =
        prefs(context).getString(KEY_SYSTEM_VOICE_PREFIX + langCode, null)

    fun setSystemVoiceName(context: Context, langCode: String, name: String?) {
        val editor = prefs(context).edit()
        if (name.isNullOrBlank()) {
            editor.remove(KEY_SYSTEM_VOICE_PREFIX + langCode)
        } else {
            editor.putString(KEY_SYSTEM_VOICE_PREFIX + langCode, name)
        }
        editor.apply()
    }

    /** Giọng Piper đã chọn cho ngôn ngữ đích (mặc định giọng đầu danh mục). */
    fun piperVoice(context: Context, langCode: String): PiperVoice =
        PiperVoiceStore.find(
            context,
            prefs(context).getString(KEY_PIPER_VOICE_PREFIX + langCode, null),
        )?.takeIf { it.langCode == langCode }
            ?: PiperCatalog.defaultFor(langCode)

    fun setPiperVoice(context: Context, voice: PiperVoice) {
        prefs(context).edit()
            .putString(KEY_PIPER_VOICE_PREFIX + voice.langCode, voice.id)
            .apply()
    }
}
