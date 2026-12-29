package com.basoncao.ngherachu

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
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
 * - "gemini": Gemini API bằng các API key riêng của người dùng (lưu mã
 *   hóa Keystore, tự chuyển key khi một key hết hạn mức/không hợp lệ).
 *   Văn bản đoạn được gửi lên Google để dịch; key không ghi log.
 * Chạy ngoài UI thread.
 */
object Translator {

    class TranslateException(message: String) : Exception(message)

    /** Lỗi HTTP Gemini kèm mã + chi tiết để quyết định chuyển model. */
    private class GeminiHttpException(val code: Int, val detail: String) :
        Exception(detail)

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
            else -> translateOffline(context, texts, source, target, isCancelled, onProgress)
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
        context: Context,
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
            // Đã có model thì qua ngay; chưa có thì tải với vòng chờ
            // kiểm tra trạng thái (không timeout cứng giết giữa chừng).
            OfflineTranslateModel.ensureDownloaded(context, isCancelled, onProgress)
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
        val keys = SecureKeyStore.geminiKeys(context)
        if (keys.isEmpty()) {
            throw TranslateException(
                "Chưa có API key Gemini. Hãy nhập key trong Cài đặt → Dịch & lồng tiếng, " +
                    "hoặc chuyển cách dịch sang “Offline ML Kit”.",
            )
        }
        val sourceName = if (source == "vi") "tiếng Việt" else "tiếng Anh"
        val targetName = if (target == "vi") "tiếng Việt" else "tiếng Anh"
        val result = MutableList(texts.size) { "" }
        // Model đang dùng trong lượt dịch này: bắt đầu 3.5, nếu tài khoản
        // chưa được cấp (404 truy cập model) thì chuyển 3.1 với cùng key
        // (không tính là key lỗi). Cả hai model đều bị từ chối với một key
        // thì key đó bị bỏ qua luôn, key tiếp theo thử lại từ model chính
        // vì có thể thuộc tài khoản/dự án khác.
        var model = GeminiModelLogic.PRIMARY_MODEL
        // Model đã thử với key hiện tại (để biết đã thử cả hai chưa).
        val triedModels = mutableListOf<String>()
        // Key bắt đầu thử: key dùng được gần nhất. Quy tắc thử một lần:
        // trong một lượt dịch, key nào đã lỗi thì bỏ qua hẳn cho mọi lô
        // còn lại, không quay vòng thử lại; hết key chưa thử thì báo lỗi.
        var keyIndex = SecureKeyStore.lastGoodIndex(context)
            .coerceIn(0, keys.lastIndex)
        val failedKeys = mutableSetOf<Int>()
        val keyFailures = mutableListOf<String>()
        val batches = TranslateLogic.batches(texts)
        for ((batchIndex, range) in batches.withIndex()) {
            if (isCancelled()) throw MediaDecoder.CancelledException()
            val progress = batchIndex.toFloat() / batches.size.coerceAtLeast(1)
            onProgress(
                "Đang dịch bằng Gemini (lô ${batchIndex + 1}/${batches.size})…",
                progress,
            )
            val batchTexts = range.map { texts[it] }
            val order = GeminiKeyLogic.remainingOrder(keys.size, keyIndex, failedKeys)
            if (order.isEmpty()) {
                throw TranslateException(allKeysFailedMessage(keys.size, keyFailures))
            }
            var translated: List<String>? = null
            var attemptPos = 0
            while (translated == null) {
                if (isCancelled()) throw MediaDecoder.CancelledException()
                val currentKey = order[attemptPos]
                try {
                    if (model !in triedModels) triedModels += model
                    translated = geminiBatch(
                        keys[currentKey].key, batchTexts, sourceName, targetName, model,
                    )
                    keyIndex = currentKey
                    SecureKeyStore.setLastGoodIndex(context, currentKey)
                    SecureKeyStore.updateKeyStatus(
                        context, currentKey, GeminiKeyLogic.STATUS_OK,
                    )
                } catch (e: GeminiHttpException) {
                    when (GeminiKeyLogic.classifyFailure(e.code, e.detail)) {
                        GeminiKeyLogic.FailureAction.SWITCH_MODEL -> {
                            val fallback = GeminiModelLogic.nextModel(triedModels)
                            if (fallback != null) {
                                model = fallback
                                triedModels += model
                                onProgress(
                                    "Tài khoản chưa được cấp " +
                                        "${GeminiModelLogic.displayName(triedModels.first())}, " +
                                        "đang chuyển sang " +
                                        "${GeminiModelLogic.displayName(model)}…",
                                    progress,
                                )
                                // Thử lại cùng key với model còn lại.
                            } else {
                                // Cả hai model đều lỗi truy cập với key này:
                                // bỏ qua key luôn, không thử lại nữa.
                                failedKeys += currentKey
                                keyFailures += "Key ${currentKey + 1} " +
                                    "(${GeminiKeyLogic.masked(keys[currentKey].key)}): " +
                                    "cả hai model Gemini đều không được cấp " +
                                    "quyền truy cập (lỗi 404)"
                                attemptPos++
                                if (attemptPos >= order.size) {
                                    throw TranslateException(
                                        allKeysFailedMessage(keys.size, keyFailures),
                                    )
                                }
                                // Key tiếp theo có thể thuộc tài khoản khác:
                                // thử lại từ model chính.
                                model = GeminiModelLogic.PRIMARY_MODEL
                                triedModels.clear()
                                onProgress(
                                    "Key ${currentKey + 1}/${keys.size} không dùng " +
                                        "được với cả hai model, đang thử key " +
                                        "${order[attemptPos] + 1}/${keys.size}…",
                                    progress,
                                )
                            }
                        }
                        GeminiKeyLogic.FailureAction.ROTATE_QUOTA,
                        GeminiKeyLogic.FailureAction.ROTATE_INVALID -> {
                            val action = GeminiKeyLogic.classifyFailure(e.code, e.detail)
                            SecureKeyStore.updateKeyStatus(
                                context, currentKey, GeminiKeyLogic.statusFor(action),
                            )
                            // Bỏ qua hẳn key này cho phần còn lại của lượt dịch.
                            failedKeys += currentKey
                            keyFailures += "Key ${currentKey + 1} " +
                                "(${GeminiKeyLogic.masked(keys[currentKey].key)}): " +
                                if (action == GeminiKeyLogic.FailureAction.ROTATE_QUOTA) {
                                    "hết hạn mức/tần suất (lỗi 429)"
                                } else {
                                    "không hợp lệ hoặc bị từ chối (lỗi ${e.code})"
                                }
                            attemptPos++
                            if (attemptPos >= order.size) {
                                throw TranslateException(
                                    allKeysFailedMessage(keys.size, keyFailures),
                                )
                            }
                            // Key mới chỉ mới thử model hiện tại; nếu model
                            // này bị từ chối (404) thì vẫn còn model còn lại.
                            triedModels.clear()
                            triedModels += model
                            onProgress(
                                "Key ${currentKey + 1}/${keys.size} không dùng được, " +
                                    "đang thử key ${order[attemptPos] + 1}/${keys.size}…",
                                progress,
                            )
                        }
                        GeminiKeyLogic.FailureAction.STOP -> throw TranslateException(
                            geminiErrorMessage(e.code, e.detail, triedModels),
                        )
                    }
                }
            }
            val done = translated
                ?: throw TranslateException("Dịch Gemini thất bại không rõ nguyên nhân.")
            range.forEachIndexed { offset, index ->
                result[index] = done[offset]
            }
        }
        onProgress("Đã dịch xong.", 1f)
        return result
    }

    /** Báo lỗi khi mọi key đều đã thử một lần và không key nào dùng được. */
    private fun allKeysFailedMessage(keyCount: Int, failures: List<String>): String =
        "Không còn API key Gemini nào dùng được trong lượt dịch này " +
            "(mỗi key chỉ thử một lần, tổng $keyCount key). " +
            failures.joinToString("; ") + ". " +
            "Hãy kiểm tra/thêm key trong Cài đặt → Dịch & lồng tiếng, " +
            "chờ hạn mức hồi lại, hoặc chuyển cách dịch sang “Offline ML Kit”."

    private fun geminiBatch(
        apiKey: String,
        texts: List<String>,
        sourceName: String,
        targetName: String,
        model: String,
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
                // Không đặt temperature/topK/topP: Gemini 3.5 không hỗ trợ
                // giá trị tùy chỉnh cho các tham số lấy mẫu này.
                JSONObject()
                    .put("responseMimeType", "application/json"),
            )
            .toString()

        val connection = (URL(GeminiModelLogic.endpoint(model))
            .openConnection() as HttpURLConnection).apply {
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
            val detail = try {
                JSONObject(responseText).optJSONObject("error")
                    ?.optString("message").orEmpty()
            } catch (_: Exception) {
                ""
            }
            throw GeminiHttpException(code, detail)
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

    private fun geminiErrorMessage(
        code: Int,
        detail: String,
        triedModels: List<String>,
    ): String {
        val tried = if (triedModels.isEmpty()) {
            ""
        } else {
            " Đã thử model: " +
                triedModels.joinToString(", ") { GeminiModelLogic.displayName(it) } +
                "."
        }
        val suffix = tried +
            " Anh có thể chuyển cách dịch sang “Offline ML Kit” trong Cài đặt."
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

/**
 * Quản lý model dịch offline ML Kit (cặp tiếng Việt <-> English) bằng
 * RemoteModelManager chính thức: kiểm tra đã tải, tải trước, xóa.
 * Tải model do Google Play services thực hiện ngầm; app chờ bằng vòng
 * kiểm tra isModelDownloaded mỗi vài giây tối đa ~15 phút, hủy được
 * (hủy chỉ ngừng chờ, Play services có thể vẫn tải ngầm tiếp).
 */
object OfflineTranslateModel {

    data class Status(val viDownloaded: Boolean, val enDownloaded: Boolean) {
        val ready: Boolean get() = viDownloaded && enDownloaded
    }

    private const val MAX_WAIT_MS = 15 * 60 * 1000L
    private const val POLL_MS = 3_000L

    private fun model(lang: String): TranslateRemoteModel =
        TranslateRemoteModel.Builder(
            if (lang == "vi") TranslateLanguage.VIETNAMESE
            else TranslateLanguage.ENGLISH,
        ).build()

    /** Chạy ngoài UI thread. */
    fun status(): Status {
        val manager = RemoteModelManager.getInstance()
        fun downloaded(lang: String): Boolean = try {
            Tasks.await(manager.isModelDownloaded(model(lang)), 30, TimeUnit.SECONDS)
        } catch (_: Exception) {
            false
        }
        return Status(downloaded("vi"), downloaded("en"))
    }

    /**
     * Bảo đảm đủ model vi + en. Đã đủ thì trả ngay. Chưa đủ: kiểm tra mạng,
     * bắt đầu tải phần thiếu rồi chờ theo vòng kiểm tra trạng thái.
     */
    fun ensureDownloaded(
        context: Context,
        isCancelled: () -> Boolean,
        onProgress: (String, Float) -> Unit,
    ) {
        val initial = status()
        if (initial.ready) return
        ensureNetwork(context)
        val manager = RemoteModelManager.getInstance()
        val conditions = DownloadConditions.Builder().apply {
            if (AppSettings.linkWifiOnly(context)) requireWifi()
        }.build()
        val missing = buildList {
            if (!initial.viDownloaded) add("vi" to "tiếng Việt")
            if (!initial.enDownloaded) add("en" to "English")
        }
        val tasks = missing.map { (lang, _) -> manager.download(model(lang), conditions) }
        val startedAt = System.currentTimeMillis()
        while (true) {
            if (isCancelled()) throw MediaDecoder.CancelledException()
            val failed = tasks.firstOrNull { it.isComplete && !it.isSuccessful }
            if (failed != null) {
                val detail = failed.exception?.message
                    ?: failed.exception?.javaClass?.simpleName
                throw Translator.TranslateException(
                    TranslateModelLogic.errorMessage(
                        TranslateModelLogic.classifyError(detail), detail,
                    ),
                )
            }
            val now = status()
            if (now.ready) {
                onProgress("Đã tải xong model dịch offline.", -1f)
                return
            }
            val elapsedMs = System.currentTimeMillis() - startedAt
            if (elapsedMs > MAX_WAIT_MS) {
                throw Translator.TranslateException(
                    TranslateModelLogic.errorMessage(
                        TranslateModelLogic.ErrorKind.TOO_LONG, null,
                    ),
                )
            }
            val waiting = buildList {
                if (!now.viDownloaded) add("tiếng Việt")
                if (!now.enDownloaded) add("English")
            }.joinToString(" + ")
            onProgress(
                "Đang tải model dịch offline ($waiting, khoảng 30 MB mỗi ngôn ngữ, " +
                    "Google Play services tải ngầm)… đã chờ " +
                    TranslateModelLogic.elapsedLabel(elapsedMs / 1000) +
                    ". Giữ mạng/Wi-Fi và chờ thêm, hoặc bấm Hủy.",
                -1f,
            )
            Thread.sleep(POLL_MS)
        }
    }

    /** Xóa model vi + en khỏi máy. Chạy ngoài UI thread. */
    fun delete() {
        val manager = RemoteModelManager.getInstance()
        for (lang in listOf("vi", "en")) {
            Tasks.await(manager.deleteDownloadedModel(model(lang)), 60, TimeUnit.SECONDS)
        }
    }

    private fun ensureNetwork(context: Context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager?.activeNetwork
        val capabilities = network?.let { manager.getNetworkCapabilities(it) }
        val hasInternet = capabilities?.hasCapability(
            NetworkCapabilities.NET_CAPABILITY_INTERNET,
        ) == true
        if (!hasInternet) {
            throw Translator.TranslateException(
                TranslateModelLogic.errorMessage(
                    TranslateModelLogic.ErrorKind.NO_NETWORK, null,
                ),
            )
        }
        if (AppSettings.linkWifiOnly(context)) {
            val onWifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            if (!onWifi) {
                throw Translator.TranslateException(
                    "Cài đặt đang bật “Chỉ tải khi có Wi-Fi” nhưng máy chưa kết nối " +
                        "Wi-Fi nên chưa tải model dịch offline. Hãy nối Wi-Fi hoặc " +
                        "tắt tùy chọn này trong Cài đặt.",
                )
            }
        }
    }
}
