package com.basoncao.ngherachu

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Dịch đoạn transcript Anh <-> Việt theo cách đã chọn trong Cài đặt:
 * - "offline": ML Kit Translate chạy trên máy (model tải lần đầu khi dùng,
 *   sau đó dịch offline; văn bản không rời điện thoại).
 * - "gemini": Gemini API bằng API key riêng của người dùng (lưu mã hóa
 *   Keystore). Văn bản đoạn được gửi lên Google để dịch; key không ghi log.
 * Chạy ngoài UI thread.
 */
object Translator {

    class TranslateException(message: String) : Exception(message)

    private const val GEMINI_MODEL = "gemini-2.5-flash-lite"
    private const val GEMINI_ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/" +
            "$GEMINI_MODEL:generateContent"

    /**
     * Dịch toàn bộ đoạn của [transcript] sang ngôn ngữ ngược lại.
     * Trả transcript mới có translatedText từng đoạn (mốc thời gian giữ nguyên).
     */
    fun translate(
        context: Context,
        transcript: Transcript,
        isCancelled: () -> Boolean,
        onProgress: (String, Float) -> Unit,
    ): Transcript {
        val source = transcript.langCode
        val target = transcript.targetLangCode
        val texts = transcript.segments.map { it.text }
        val translated = when (AppSettings.translateEngine(context)) {
            "gemini" -> translateGemini(context, texts, source, target, isCancelled, onProgress)
            else -> translateOffline(texts, source, target, isCancelled, onProgress)
        }
        return transcript.copy(
            segments = transcript.segments.mapIndexed { index, segment ->
                segment.copy(translatedText = translated.getOrNull(index))
            },
            translatedLangCode = target,
        )
    }

    // ------------------------------------------------------------ ML Kit

    private fun translateOffline(
        texts: List<String>,
        source: String,
        target: String,
        isCancelled: () -> Boolean,
        onProgress: (String, Float) -> Unit,
    ): List<String> {
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(mlKitLanguage(source))
            .setTargetLanguage(mlKitLanguage(target))
            .build()
        val client = Translation.getClient(options)
        try {
            onProgress("Đang chuẩn bị model dịch offline…", -1f)
            try {
                // Lần đầu cần mạng để tải model (~30 MB); đã có thì qua ngay.
                Tasks.await(
                    client.downloadModelIfNeeded(DownloadConditions.Builder().build()),
                    5, TimeUnit.MINUTES,
                )
            } catch (e: Exception) {
                throw TranslateException(
                    "Chưa tải được model dịch offline (cần Internet lần đầu, " +
                        "khoảng 30 MB). Hãy nối mạng rồi bấm Dịch lại. " +
                        "Chi tiết: ${e.message ?: e.javaClass.simpleName}",
                )
            }
            val result = ArrayList<String>(texts.size)
            for ((index, text) in texts.withIndex()) {
                if (isCancelled()) throw MediaDecoder.CancelledException()
                if (text.isBlank()) {
                    result += text
                    continue
                }
                val translated = try {
                    Tasks.await(client.translate(text), 60, TimeUnit.SECONDS)
                } catch (e: Exception) {
                    throw TranslateException(
                        "Dịch offline thất bại ở đoạn ${index + 1}: " +
                            "${e.message ?: e.javaClass.simpleName}. " +
                            "Hãy thử lại, hoặc chuyển sang Gemini trong Cài đặt.",
                    )
                }
                result += translated
                onProgress(
                    "Đang dịch offline…",
                    (index + 1).toFloat() / texts.size.coerceAtLeast(1),
                )
            }
            return result
        } finally {
            client.close()
        }
    }

    private fun mlKitLanguage(code: String): String = when (code) {
        "vi" -> TranslateLanguage.VIETNAMESE
        else -> TranslateLanguage.ENGLISH
    }

    // ------------------------------------------------------------ Gemini

    private fun translateGemini(
        context: Context,
        texts: List<String>,
        source: String,
        target: String,
        isCancelled: () -> Boolean,
        onProgress: (String, Float) -> Unit,
    ): List<String> {
        val apiKey = SecureKeyStore.geminiKey(context)
            ?: throw TranslateException(
                "Chưa có API key Gemini. Hãy nhập key trong Cài đặt → Dịch & lồng tiếng, " +
                    "hoặc chuyển cách dịch sang “Offline ML Kit”.",
            )
        val sourceName = if (source == "vi") "tiếng Việt" else "tiếng Anh"
        val targetName = if (target == "vi") "tiếng Việt" else "tiếng Anh"
        val result = MutableList(texts.size) { "" }
        val batches = TranslateLogic.batches(texts)
        for ((batchIndex, range) in batches.withIndex()) {
            if (isCancelled()) throw MediaDecoder.CancelledException()
            onProgress(
                "Đang dịch bằng Gemini (lô ${batchIndex + 1}/${batches.size})…",
                batchIndex.toFloat() / batches.size.coerceAtLeast(1),
            )
            val batchTexts = range.map { texts[it] }
            val translated = geminiBatch(apiKey, batchTexts, sourceName, targetName)
            range.forEachIndexed { offset, index ->
                result[index] = translated[offset]
            }
        }
        onProgress("Đã dịch xong.", 1f)
        return result
    }

    private fun geminiBatch(
        apiKey: String,
        texts: List<String>,
        sourceName: String,
        targetName: String,
    ): List<String> {
        val inputJson = JSONArray(texts).toString()
        val prompt = """
            Bạn là dịch giả chuyên nghiệp. Dịch từng đoạn trong mảng JSON sau
            từ $sourceName sang $targetName, giữ đúng thuật ngữ chuyên môn,
            tên riêng và số liệu. Văn bản là lời thoại video: dịch tự nhiên,
            gọn để đọc lồng tiếng, không thêm giải thích.
            Bắt buộc trả về DUY NHẤT một mảng JSON gồm đúng ${texts.size} chuỗi,
            theo đúng thứ tự, không kèm markdown hay chữ nào khác.
            Mảng cần dịch:
            $inputJson
        """.trimIndent()
        val body = JSONObject()
            .put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", prompt)),
                    ),
                ),
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.2)
                    .put("responseMimeType", "application/json"),
            )
            .toString()

        val connection = (URL(GEMINI_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            // Key đi trong header, không nằm trong URL (tránh lọt vào log).
            setRequestProperty("x-goog-api-key", apiKey)
        }
        val responseText: String
        val code: Int
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream
            else connection.errorStream
            responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        } catch (e: IOException) {
            throw TranslateException(
                "Không gọi được Gemini (lỗi mạng: ${e.message ?: "không rõ"}). " +
                    "Hãy kiểm tra Internet, hoặc chuyển sang dịch Offline ML Kit trong Cài đặt.",
            )
        } finally {
            connection.disconnect()
        }

        if (code !in 200..299) {
            throw TranslateException(geminiErrorMessage(code, responseText))
        }
        val outputText = try {
            val root = JSONObject(responseText)
            val candidates = root.optJSONArray("candidates")
            val parts = candidates?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
                }
            }
            sb.toString()
        } catch (_: Exception) {
            ""
        }
        return TranslateLogic.parseJsonStringArray(outputText, texts.size)
            ?: throw TranslateException(
                "Gemini trả về kết quả không đúng định dạng (số đoạn không khớp). " +
                    "Hãy bấm Dịch lại; nếu vẫn lỗi, chuyển sang Offline ML Kit trong Cài đặt.",
            )
    }

    private fun geminiErrorMessage(code: Int, responseText: String): String {
        val detail = try {
            JSONObject(responseText).optJSONObject("error")
                ?.optString("message").orEmpty()
        } catch (_: Exception) {
            ""
        }
        val suffix = " Anh có thể chuyển cách dịch sang “Offline ML Kit” trong Cài đặt."
        return when {
            code == 400 && ("API key" in detail || "api key" in detail.lowercase()) ->
                "API key Gemini không hợp lệ. Hãy kiểm tra lại key trong Cài đặt." + suffix
            code == 401 || code == 403 ->
                "Gemini từ chối API key (lỗi $code). Key có thể sai, bị khóa hoặc " +
                    "chưa bật Gemini API cho project." + suffix
            code == 429 ->
                "Gemini báo hết hạn mức/tần suất (lỗi 429). Hãy chờ một lúc rồi thử lại, " +
                    "hoặc kiểm tra quota của key." + suffix
            code >= 500 ->
                "Máy chủ Gemini đang lỗi ($code). Hãy thử lại sau ít phút." + suffix
            else ->
                "Gemini trả lỗi $code${if (detail.isNotBlank()) ": $detail" else ""}." + suffix
        }
    }
}
