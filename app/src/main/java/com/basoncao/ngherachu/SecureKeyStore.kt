package com.basoncao.ngherachu

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Lưu API key Gemini mã hóa bằng khóa AES-GCM trong Android Keystore.
 * SharedPreferences chỉ chứa bản mã + IV (base64), không bao giờ chứa
 * key dạng rõ; key cũng không được ghi log ở bất cứ đâu.
 */
object SecureKeyStore {

    private const val PREFS = "ngherachu_secrets"
    private const val KEY_ALIAS = "ngherachu_gemini_key"
    private const val PREF_CIPHER = "gemini_key_cipher"
    private const val PREF_IV = "gemini_key_iv"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    fun hasGeminiKey(context: Context): Boolean =
        prefs(context).contains(PREF_CIPHER)

    fun saveGeminiKey(context: Context, apiKey: String) {
        val trimmed = apiKey.trim()
        require(trimmed.isNotEmpty()) { "API key trống." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        prefs(context).edit()
            .putString(PREF_CIPHER, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(PREF_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    /** Trả key đã giải mã, hoặc null nếu chưa lưu / giải mã thất bại. */
    fun geminiKey(context: Context): String? {
        val prefs = prefs(context)
        val cipherText = prefs.getString(PREF_CIPHER, null) ?: return null
        val ivText = prefs.getString(PREF_IV, null) ?: return null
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

    fun clearGeminiKey(context: Context) {
        prefs(context).edit().remove(PREF_CIPHER).remove(PREF_IV).apply()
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
