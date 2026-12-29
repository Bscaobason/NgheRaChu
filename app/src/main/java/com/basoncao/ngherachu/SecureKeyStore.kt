package com.basoncao.ngherachu

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Lưu danh sách API key Gemini mã hóa bằng khóa AES-GCM trong Android
 * Keystore. SharedPreferences chỉ chứa bản mã + IV (base64) của cả danh
 * sách (kèm trạng thái từng key), không bao giờ chứa key dạng rõ; key
 * cũng không được ghi log/hiện đầy đủ ở bất cứ đâu.
 *
 * Bản cũ chỉ lưu một key (gemini_key_cipher/iv): lần đọc đầu tiên tự
 * chuyển key đó thành key đầu danh sách để không mất key đã nhập.
 */
object SecureKeyStore {

    /** Một key đã lưu kèm trạng thái lần dùng gần nhất. */
    data class GeminiKeyEntry(
        val key: String,
        val status: String = GeminiKeyLogic.STATUS_UNUSED,
        val lastUsedMs: Long = 0L,
    )

    private const val PREFS = "ngherachu_secrets"
    private const val KEY_ALIAS = "ngherachu_gemini_key"
    private const val PREF_CIPHER = "gemini_keys_cipher"
    private const val PREF_IV = "gemini_keys_iv"
    private const val PREF_LAST_GOOD = "gemini_keys_last_good"
    // Định dạng cũ một key, chỉ còn dùng để chuyển đổi.
    private const val PREF_OLD_CIPHER = "gemini_key_cipher"
    private const val PREF_OLD_IV = "gemini_key_iv"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    fun hasGeminiKey(context: Context): Boolean = geminiKeys(context).isNotEmpty()

    /** Toàn bộ key đã lưu theo thứ tự thêm vào (tự chuyển đổi bản cũ). */
    fun geminiKeys(context: Context): List<GeminiKeyEntry> {
        migrateLegacyKey(context)
        val plain = decrypt(context, PREF_CIPHER, PREF_IV) ?: return emptyList()
        return try {
            val array = JSONArray(plain)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val key = item.optString("k").trim()
                    if (key.isEmpty()) continue
                    add(
                        GeminiKeyEntry(
                            key = key,
                            status = item.optString(
                                "s", GeminiKeyLogic.STATUS_UNUSED,
                            ),
                            lastUsedMs = item.optLong("t", 0L),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Thêm một key vào cuối danh sách. Trả false nếu key đã có
     * (chống trùng), true nếu đã thêm.
     */
    fun addGeminiKey(context: Context, apiKey: String): Boolean {
        val trimmed = apiKey.trim()
        require(trimmed.isNotEmpty()) { "API key trống." }
        val current = geminiKeys(context)
        if (GeminiKeyLogic.isDuplicate(current.map { it.key }, trimmed)) {
            return false
        }
        saveKeys(context, current + GeminiKeyEntry(trimmed))
        return true
    }

    /** Xóa key ở vị trí [index]; giữ chỉ số key dùng tốt gần nhất đúng. */
    fun removeGeminiKey(context: Context, index: Int) {
        val current = geminiKeys(context)
        if (index !in current.indices) return
        saveKeys(context, current.filterIndexed { i, _ -> i != index })
        val lastGood = lastGoodIndex(context)
        when {
            lastGood > index -> setLastGoodIndex(context, lastGood - 1)
            lastGood == index -> setLastGoodIndex(context, 0)
        }
    }

    fun clearGeminiKeys(context: Context) {
        prefs(context).edit()
            .remove(PREF_CIPHER).remove(PREF_IV)
            .remove(PREF_OLD_CIPHER).remove(PREF_OLD_IV)
            .remove(PREF_LAST_GOOD)
            .apply()
    }

    /** Ghi trạng thái + thời điểm dùng gần nhất cho key ở [index]. */
    fun updateKeyStatus(context: Context, index: Int, status: String) {
        val current = geminiKeys(context)
        if (index !in current.indices) return
        saveKeys(
            context,
            current.mapIndexed { i, entry ->
                if (i == index) {
                    entry.copy(status = status, lastUsedMs = System.currentTimeMillis())
                } else {
                    entry
                }
            },
        )
    }

    /** Chỉ số key dùng được gần nhất, để lần dịch sau bắt đầu từ đó. */
    fun lastGoodIndex(context: Context): Int =
        prefs(context).getInt(PREF_LAST_GOOD, 0).coerceAtLeast(0)

    fun setLastGoodIndex(context: Context, index: Int) {
        prefs(context).edit().putInt(PREF_LAST_GOOD, index.coerceAtLeast(0)).apply()
    }

    // ------------------------------------------------------------ nội bộ

    private fun saveKeys(context: Context, keys: List<GeminiKeyEntry>) {
        if (keys.isEmpty()) {
            clearGeminiKeys(context)
            return
        }
        val array = JSONArray()
        for (entry in keys) {
            array.put(
                JSONObject()
                    .put("k", entry.key)
                    .put("s", entry.status)
                    .put("t", entry.lastUsedMs),
            )
        }
        encrypt(context, PREF_CIPHER, PREF_IV, array.toString())
    }

    /** Chuyển key đơn của bản cũ thành key đầu danh sách, một lần duy nhất. */
    private fun migrateLegacyKey(context: Context) {
        val prefs = prefs(context)
        if (prefs.contains(PREF_CIPHER) || !prefs.contains(PREF_OLD_CIPHER)) return
        val legacy = decrypt(context, PREF_OLD_CIPHER, PREF_OLD_IV)
            ?.trim()?.takeIf { it.isNotEmpty() }
        if (legacy != null) {
            // Ghi danh sách mới trước rồi mới xóa bản cũ, tránh mất key
            // nếu app bị giết giữa chừng.
            saveKeys(context, listOf(GeminiKeyEntry(legacy)))
        }
        prefs.edit().remove(PREF_OLD_CIPHER).remove(PREF_OLD_IV).apply()
    }

    private fun encrypt(context: Context, cipherPref: String, ivPref: String, plain: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        prefs(context).edit()
            .putString(cipherPref, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(ivPref, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    private fun decrypt(context: Context, cipherPref: String, ivPref: String): String? {
        val prefs = prefs(context)
        val cipherText = prefs.getString(cipherPref, null) ?: return null
        val ivText = prefs.getString(ivPref, null) ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(GCM_TAG_BITS, Base64.decode(ivText, Base64.NO_WRAP)),
            )
            String(
                cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP)),
                Charsets.UTF_8,
            ).takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            // Khóa Keystore bị xóa/hỏng (đổi khóa màn hình...): coi như chưa có key.
            null
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
