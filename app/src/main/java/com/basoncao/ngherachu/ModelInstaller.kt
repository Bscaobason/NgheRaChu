package com.basoncao.ngherachu

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream

/**
 * Giải nén model nhúng trong APK (thư mục assets/models, file .gz) vào filesDir/models
 * ở lần dùng đầu tiên. Có dấu phiên bản để bản app sau tự cập nhật model.
 * Model chỉ đến từ chính APK, không tải từ mạng.
 */
object ModelInstaller {

    // Đổi khi thay model/engine để máy đã cài tự giải nén lại.
    private const val MODEL_VERSION = "1.0.0-tinyasr-8bdecc4"

    private data class AssetModel(
        val assetName: String,
        val fileName: String,
        val minBytes: Long,
        val label: String,
    )

    private val MODELS = listOf(
        AssetModel("models/vi.tzf.gzipdata", "vi.tzf", 20_000_000, "tiếng Việt"),
        AssetModel("models/en-ru-uk.tzf.gzipdata", "en-ru-uk.tzf", 18_000_000, "tiếng Anh"),
        AssetModel("models/silero_vad.onnx.gzipdata", "silero_vad.onnx", 500_000, "phát hiện tiếng nói"),
        AssetModel("models/tinylid.bin.gzipdata", "tinylid.bin", 2_000_000, "nhận diện ngôn ngữ"),
    )

    @Synchronized
    fun ensureInstalled(
        context: Context,
        onStage: (String) -> Unit = {},
    ): NativeEngine.ModelFiles {
        val dir = File(context.filesDir, "models")
        if (!dir.exists()) dir.mkdirs()
        val marker = File(dir, ".version")
        val current = if (marker.isFile) marker.readText().trim() else ""
        val allPresent = MODELS.all { model ->
            val file = File(dir, model.fileName)
            file.isFile && file.length() >= model.minBytes
        }
        if (current == MODEL_VERSION && allPresent) {
            return NativeEngine.ModelFiles(dir)
        }

        for (model in MODELS) {
            val target = File(dir, model.fileName)
            if (current == MODEL_VERSION && target.isFile && target.length() >= model.minBytes) {
                continue
            }
            onStage("Đang chuẩn bị model ${model.label}…")
            val tmp = File(dir, model.fileName + ".tmp")
            try {
                context.assets.open(model.assetName).use { raw ->
                    GZIPInputStream(raw).use { gzip ->
                        FileOutputStream(tmp).use { out ->
                            gzip.copyTo(out, bufferSize = 64 * 1024)
                        }
                    }
                }
            } catch (e: Exception) {
                tmp.delete()
                throw IllegalStateException(
                    "Không giải nén được model ${model.label} trong APK. " +
                        "Hãy cài lại app từ bản APK đầy đủ. (${e.message})",
                    e,
                )
            }
            if (tmp.length() < model.minBytes) {
                val size = tmp.length()
                tmp.delete()
                throw IllegalStateException(
                    "Model ${model.label} trong APK bị thiếu hoặc hỏng " +
                        "($size byte). Hãy cài lại app từ bản APK đầy đủ.",
                )
            }
            if (target.exists()) target.delete()
            check(tmp.renameTo(target)) { "Không ghi được model ${model.label} vào bộ nhớ máy." }
        }
        marker.writeText(MODEL_VERSION)
        return NativeEngine.ModelFiles(dir)
    }

    /** Thông tin model đã giải nén cho màn Cài đặt: (nhãn, dung lượng byte). */
    fun installedInfo(context: Context): List<Pair<String, Long>> {
        val dir = File(context.filesDir, "models")
        return MODELS.map { model ->
            val file = File(dir, model.fileName)
            model.label to if (file.isFile) file.length() else 0L
        }
    }

    fun totalInstalledBytes(context: Context): Long =
        installedInfo(context).sumOf { it.second }

    /** Xóa model đã giải nén và giải nén lại từ APK. Cần khởi động lại app
     *  để engine nạp bản mới (model đang nạp vẫn ở trong bộ nhớ). */
    @Synchronized
    fun forceReinstall(context: Context, onStage: (String) -> Unit = {}) {
        val dir = File(context.filesDir, "models")
        MODELS.forEach { File(dir, it.fileName).delete() }
        File(dir, ".version").delete()
        ensureInstalled(context, onStage)
    }
}
