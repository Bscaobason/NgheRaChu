package com.basoncao.ngherachu

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

/**
 * Quản lý model TinyASR tải lần đầu (từ 1.2.0 APK không nhúng model nữa
 * để app nhẹ). Model tải từ Hugging Face TelegramMessenger/TinyASR,
 * kiểm dung lượng + gzip, giải nén vào filesDir/models.
 *
 * Cập nhật từ 1.1.0 trở về trước: model đã giải nén sẵn trong filesDir
 * được nhận luôn, không tải lại (chỉ kiểm dung lượng tối thiểu).
 * Người dùng chọn tải tiếng Việt / English / cả hai; VAD + nhận diện
 * ngôn ngữ (tinylid) luôn kèm theo khi tải bất kỳ ngôn ngữ nào.
 */
object ModelInstaller {

    private const val BASE_URL =
        "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models"

    /** Một file model trong danh mục tải. */
    data class ModelSpec(
        val id: String,            // "vi" | "en" | "vad" | "lid"
        val remoteName: String,    // tên file .gz trên Hugging Face
        val fileName: String,      // tên file đã giải nén trong filesDir/models
        val label: String,
        val minGzipBytes: Long,    // dung lượng .gz tối thiểu để coi là tải đủ
        val minBytes: Long,        // dung lượng sau giải nén tối thiểu
        val approxGzipBytes: Long, // ước lượng để hiện cho người dùng
    )

    val VI = ModelSpec(
        "vi", "vi.tzf.gz", "vi.tzf", "tiếng Việt",
        30_000_000, 20_000_000, 36_800_000,
    )
    val EN = ModelSpec(
        "en", "en-ru-uk.tzf.gz", "en-ru-uk.tzf", "English",
        28_000_000, 18_000_000, 33_400_000,
    )
    val VAD = ModelSpec(
        "vad", "silero_vad.onnx.gz", "silero_vad.onnx", "phát hiện tiếng nói (VAD)",
        500_000, 500_000, 2_300_000,
    )
    val LID = ModelSpec(
        "lid", "tinylid.bin.gz", "tinylid.bin", "nhận diện ngôn ngữ",
        3_000_000, 2_000_000, 4_200_000,
    )
    val ALL: List<ModelSpec> = listOf(VI, EN, VAD, LID)

    class ModelMissingException(message: String) : Exception(message)
    class ModelDownloadException(message: String) : Exception(message)

    fun modelsDir(context: Context): File =
        File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    fun isInstalled(context: Context, spec: ModelSpec): Boolean {
        val file = File(modelsDir(context), spec.fileName)
        return file.isFile && file.length() >= spec.minBytes
    }

    fun installedBytes(context: Context, spec: ModelSpec): Long {
        val file = File(modelsDir(context), spec.fileName)
        return if (file.isFile) file.length() else 0L
    }

    /** Model cần có cho một lựa chọn ngôn ngữ. Tự động cần cả hai + LID. */
    fun requiredFor(choice: LangChoice): List<ModelSpec> = when (choice) {
        LangChoice.VI -> listOf(VI, VAD)
        LangChoice.EN -> listOf(EN, VAD)
        LangChoice.AUTO -> listOf(VI, EN, VAD, LID)
    }

    fun missingFor(context: Context, choice: LangChoice): List<ModelSpec> =
        requiredFor(choice).filter { !isInstalled(context, it) }

    fun hasAnyLanguage(context: Context): Boolean =
        isInstalled(context, VI) || isInstalled(context, EN)

    /**
     * Trả đường dẫn model nếu đã đủ cho [choice]; thiếu thì ném
     * [ModelMissingException] với lời dẫn tải, không crash.
     */
    fun ensureReady(context: Context, choice: LangChoice): NativeEngine.ModelFiles {
        val missing = missingFor(context, choice)
        if (missing.isNotEmpty()) {
            val names = missing.joinToString(", ") { it.label }
            throw ModelMissingException(
                "Chưa tải model $names. Từ bản 1.2.0 model không nằm trong " +
                    "APK nữa để app nhẹ; hãy bấm tải model ở thẻ “Model nhận dạng” " +
                    "hoặc trong Cài đặt → Model nhận dạng, tải xong dùng offline như cũ.",
            )
        }
        return NativeEngine.ModelFiles(modelsDir(context))
    }

    /** Danh sách file sẽ tải cho lựa chọn tải [wantVi]/[wantEn] (bỏ file đã có). */
    fun downloadPlan(
        context: Context,
        wantVi: Boolean,
        wantEn: Boolean,
    ): List<ModelSpec> {
        val wanted = mutableListOf<ModelSpec>()
        if (wantVi) wanted += VI
        if (wantEn) wanted += EN
        if (wanted.isNotEmpty()) {
            wanted += VAD
            wanted += LID
        }
        return wanted.filter { !isInstalled(context, it) }
    }

    fun planApproxBytes(plan: List<ModelSpec>): Long =
        plan.sumOf { it.approxGzipBytes }

    /**
     * Tải + giải nén các model trong [plan] lần lượt. Tiến độ theo từng
     * file và tổng thể; hủy được qua [isCancelled] (file dở bị xóa).
     * Chạy ngoài UI thread.
     */
    fun download(
        context: Context,
        plan: List<ModelSpec>,
        isCancelled: () -> Boolean,
        onProgress: (stage: String, progress: Float) -> Unit,
    ) {
        if (plan.isEmpty()) {
            onProgress("Model đã có đủ trên máy.", 1f)
            return
        }
        ensureNetworkAllowed(context)
        val dir = modelsDir(context)
        val totalApprox = planApproxBytes(plan).coerceAtLeast(1)
        var doneApprox = 0L
        for (spec in plan) {
            if (isCancelled()) throw MediaDecoder.CancelledException()
            val gzTmp = File(dir, spec.fileName + ".gz.tmp")
            val outTmp = File(dir, spec.fileName + ".tmp")
            try {
                downloadOne(spec, gzTmp, isCancelled) { written, total ->
                    val fileProgress = if (total > 0) {
                        written.toFloat() / total
                    } else {
                        0f
                    }
                    val overall = (doneApprox + spec.approxGzipBytes * fileProgress) /
                        totalApprox.toFloat()
                    onProgress(
                        "Đang tải model ${spec.label}… " +
                            "${LinkResolver.formatBytes(written)}" +
                            if (total > 0) " / ${LinkResolver.formatBytes(total)}" else "",
                        overall.coerceIn(0f, 0.98f),
                    )
                }
                if (gzTmp.length() < spec.minGzipBytes) {
                    throw ModelDownloadException(
                        "Model ${spec.label} tải về thiếu (${gzTmp.length()} byte). " +
                            "Hãy kiểm tra mạng rồi bấm tải lại.",
                    )
                }
                onProgress(
                    "Đang giải nén model ${spec.label}…",
                    ((doneApprox + spec.approxGzipBytes) / totalApprox.toFloat())
                        .coerceIn(0f, 0.99f),
                )
                try {
                    gzTmp.inputStream().use { raw ->
                        GZIPInputStream(raw).use { gzip ->
                            FileOutputStream(outTmp).use { out ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    if (isCancelled()) {
                                        throw MediaDecoder.CancelledException()
                                    }
                                    val read = gzip.read(buffer)
                                    if (read < 0) break
                                    out.write(buffer, 0, read)
                                }
                            }
                        }
                    }
                } catch (e: MediaDecoder.CancelledException) {
                    throw e
                } catch (e: Exception) {
                    throw ModelDownloadException(
                        "Model ${spec.label} tải về bị hỏng (không giải nén được). " +
                            "Hãy bấm tải lại. (${e.message})",
                    )
                }
                if (outTmp.length() < spec.minBytes) {
                    throw ModelDownloadException(
                        "Model ${spec.label} sau giải nén bị thiếu " +
                            "(${outTmp.length()} byte). Hãy bấm tải lại.",
                    )
                }
                val target = File(dir, spec.fileName)
                if (target.exists()) target.delete()
                check(outTmp.renameTo(target)) {
                    "Không ghi được model ${spec.label} vào bộ nhớ máy."
                }
            } finally {
                gzTmp.delete()
                outTmp.delete()
            }
            doneApprox += spec.approxGzipBytes
        }
        onProgress("Đã tải xong model.", 1f)
    }

    private fun downloadOne(
        spec: ModelSpec,
        target: File,
        isCancelled: () -> Boolean,
        onWritten: (Long, Long) -> Unit,
    ) {
        var current = "$BASE_URL/${spec.remoteName}"
        var redirects = 0
        while (true) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", "NgheRaChu")
                setRequestProperty("Accept", "*/*")
            }
            val code = connection.responseCode
            if (code in 301..308) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank() || redirects >= 8) {
                    throw ModelDownloadException(
                        "Máy chủ model chuyển hướng không hợp lệ. Hãy thử lại sau.",
                    )
                }
                current = URL(URL(current), location).toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                connection.disconnect()
                throw ModelDownloadException(
                    "Tải model ${spec.label} thất bại: máy chủ trả lỗi $code. " +
                        "Hãy kiểm tra mạng rồi bấm tải lại.",
                )
            }
            val total = connection.contentLengthLong
            var written = 0L
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) throw MediaDecoder.CancelledException()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        onWritten(written, total)
                    }
                }
            }
            connection.disconnect()
            return
        }
    }

    /** Kiểm mạng + tùy chọn chỉ tải khi Wi-Fi (dùng chung cài đặt link). */
    fun ensureNetworkAllowed(context: Context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager?.activeNetwork
            ?: throw ModelDownloadException(
                "Không có kết nối mạng. Lần đầu cần Internet để tải model; " +
                    "tải xong nhận dạng chạy offline trên máy.",
            )
        val capabilities = manager.getNetworkCapabilities(network)
            ?: throw ModelDownloadException(
                "Mạng hiện tại không vào được Internet. Hãy kiểm tra lại kết nối.",
            )
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            throw ModelDownloadException(
                "Mạng hiện tại không vào được Internet. Hãy kiểm tra lại kết nối.",
            )
        }
        if (AppSettings.linkWifiOnly(context)) {
            val onWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            if (!onWifi) {
                throw ModelDownloadException(
                    "Cài đặt đang bật “Chỉ tải khi có Wi-Fi” nhưng máy chưa kết nối " +
                        "Wi-Fi. Hãy nối Wi-Fi hoặc tắt tùy chọn này trong Cài đặt.",
                )
            }
        }
    }

    /** Xóa một model ngôn ngữ (giữ VAD/LID dùng chung). */
    @Synchronized
    fun deleteLanguage(context: Context, spec: ModelSpec) {
        File(modelsDir(context), spec.fileName).delete()
    }

    /** Xóa toàn bộ model đã tải/giải nén. */
    @Synchronized
    fun deleteAll(context: Context) {
        val dir = modelsDir(context)
        ALL.forEach { File(dir, it.fileName).delete() }
        File(dir, ".version").delete()
    }

    /** Thông tin cho Cài đặt: (nhãn, dung lượng đã có trên máy). */
    fun installedInfo(context: Context): List<Pair<String, Long>> =
        ALL.map { it.label to installedBytes(context, it) }

    fun totalInstalledBytes(context: Context): Long =
        ALL.sumOf { installedBytes(context, it) }
}

/** Trạng thái tải model dùng chung giao diện (gập/mở máy không mất). */
sealed class ModelDownloadState {
    data object Idle : ModelDownloadState()
    data class Running(val stage: String, val progress: Float) : ModelDownloadState()
    data class Done(val message: String) : ModelDownloadState()
    data class Error(val message: String) : ModelDownloadState()
    data object Cancelled : ModelDownloadState()
}

object ModelDownloadManager {
    @Volatile
    var state: ModelDownloadState = ModelDownloadState.Idle
        private set

    val cancelRequested = AtomicBoolean(false)
    private val listeners = mutableSetOf<(ModelDownloadState) -> Unit>()

    @Synchronized
    fun addListener(listener: (ModelDownloadState) -> Unit) {
        listeners += listener
        listener(state)
    }

    @Synchronized
    fun removeListener(listener: (ModelDownloadState) -> Unit) {
        listeners -= listener
    }

    fun update(newState: ModelDownloadState) {
        state = newState
        val snapshot: List<(ModelDownloadState) -> Unit>
        synchronized(this) { snapshot = listeners.toList() }
        snapshot.forEach { it(newState) }
    }

    val isRunning: Boolean get() = state is ModelDownloadState.Running

    /** Bắt đầu tải trên luồng nền; đang tải thì bỏ qua. */
    fun start(context: Context, wantVi: Boolean, wantEn: Boolean) {
        if (isRunning) return
        val appContext = context.applicationContext
        val plan = ModelInstaller.downloadPlan(appContext, wantVi, wantEn)
        if (plan.isEmpty()) {
            update(ModelDownloadState.Done("Model đã có đủ trên máy."))
            return
        }
        cancelRequested.set(false)
        update(ModelDownloadState.Running("Đang chuẩn bị tải model…", 0f))
        Thread {
            try {
                ModelInstaller.download(
                    appContext, plan,
                    isCancelled = { cancelRequested.get() },
                ) { stage, progress ->
                    update(ModelDownloadState.Running(stage, progress))
                }
                update(
                    ModelDownloadState.Done(
                        "Đã tải xong model. Từ giờ nhận dạng chạy offline trên máy.",
                    ),
                )
            } catch (e: MediaDecoder.CancelledException) {
                update(ModelDownloadState.Cancelled)
            } catch (e: Exception) {
                update(
                    ModelDownloadState.Error(
                        e.message ?: "Tải model thất bại (${e.javaClass.simpleName}).",
                    ),
                )
            }
        }.apply {
            name = "ngherachu-model-download"
            start()
        }
    }

    fun cancel() {
        cancelRequested.set(true)
    }
}
