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
}
