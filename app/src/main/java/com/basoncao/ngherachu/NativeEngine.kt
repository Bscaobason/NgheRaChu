package com.basoncao.ngherachu

import android.content.Context
import org.json.JSONArray
import java.io.File

/**
 * Bọc thư viện native TinyASR (JNI ở cpp/tinyasr_jni.cpp).
 * Model mỗi ngôn ngữ nạp một lần và giữ suốt vòng đời tiến trình.
 */
object NativeEngine {

    init {
        System.loadLibrary("ngherachu")
    }

    private val modelHandles = mutableMapOf<String, Long>()

    private external fun nativeLoadModel(modelPath: String, vadPath: String, threads: Int): Long
    private external fun nativeFreeModel(handle: Long)
    private external fun nativeFileNew(modelHandle: Long, lang: String, beam: Int): Long
    private external fun nativeFilePush(fileHandle: Long, pcm: FloatArray): String
    private external fun nativeFileFinish(fileHandle: Long): String
    private external fun nativeFileFree(fileHandle: Long)
    private external fun nativeDetectLanguage(lidPath: String, vadPath: String, pcm: FloatArray): String

    /** Đường dẫn các file model đã giải nén trong filesDir. */
    class ModelFiles(val dir: File) {
        val vi: File get() = File(dir, "vi.tzf")
        val en: File get() = File(dir, "en-ru-uk.tzf")
        val vad: File get() = File(dir, "silero_vad.onnx")
        val lid: File get() = File(dir, "tinylid.bin")

        fun forLang(langCode: String): File = if (langCode == "en") en else vi
    }

    /**
     * Kiểm model đã tải đủ cho [choice] rồi trả đường dẫn. Thiếu model thì
     * ném ModelInstaller.ModelMissingException để giao diện dẫn tải trước.
     */
    fun prepareModels(context: Context, choice: LangChoice): ModelFiles {
        return ModelInstaller.ensureReady(context, choice)
    }

    @Synchronized
    private fun modelHandle(files: ModelFiles, langCode: String): Long {
        modelHandles[langCode]?.let { return it }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val handle = nativeLoadModel(
            files.forLang(langCode).absolutePath,
            files.vad.absolutePath,
            threads,
        )
        check(handle != 0L) { "Không nạp được model nhận dạng ($langCode)." }
        modelHandles[langCode] = handle
        return handle
    }

    /**
     * Một lượt nhận dạng file theo luồng: [push] từng đoạn PCM 16 kHz mono,
     * nhận về các từ đã sẵn sàng; [finish] lấy phần còn lại; [close] giải phóng.
     * beam = 0: mặc định upstream (chính xác); beam = 1: nhanh cho bản nháp live.
     */
    class FileSession internal constructor(
        private val fileHandle: Long,
    ) : AutoCloseable {
        private var closed = false

        fun push(pcm: FloatArray): List<Word> {
            check(!closed) { "Lượt nhận dạng đã đóng." }
            if (pcm.isEmpty()) return emptyList()
            return parseWords(nativeFilePush(fileHandle, pcm))
        }

        fun finish(): List<Word> {
            check(!closed) { "Lượt nhận dạng đã đóng." }
            return parseWords(nativeFileFinish(fileHandle))
        }

        override fun close() {
            if (!closed) {
                closed = true
                nativeFileFree(fileHandle)
            }
        }
    }

    fun openFileSession(files: ModelFiles, langCode: String, beam: Int = 0): FileSession {
        val handle = nativeFileNew(modelHandle(files, langCode), langCode, beam)
        check(handle != 0L) { "Không mở được lượt nhận dạng ($langCode)." }
        return FileSession(handle)
    }

    /** Nhận dạng trọn một đoạn PCM đã có sẵn trong bộ nhớ (dùng cho ghi trực tiếp). */
    fun transcribeBuffer(
        files: ModelFiles,
        langCode: String,
        pcm: FloatArray,
        beam: Int = 0,
    ): List<Word> {
        openFileSession(files, langCode, beam).use { session ->
            val words = mutableListOf<Word>()
            var offset = 0
            val chunk = 16_000  // 1 giây mỗi lần đẩy
            while (offset < pcm.size) {
                val end = minOf(offset + chunk, pcm.size)
                words += session.push(pcm.copyOfRange(offset, end))
                offset = end
            }
            words += session.finish()
            return words
        }
    }

    /**
     * Nhận diện Anh/Việt bằng tinylid trên đoạn PCM đầu file.
     * Trả về "vi"/"en", hoặc null nếu không nhận diện được (gọi nơi dùng tự
     * chọn mặc định tiếng Việt).
     */
    fun detectLanguage(files: ModelFiles, pcm: FloatArray): String? {
        if (pcm.isEmpty()) return null
        val result = try {
            nativeDetectLanguage(files.lid.absolutePath, files.vad.absolutePath, pcm)
        } catch (e: RuntimeException) {
            return null
        }
        val code = result.substringBefore('|').trim().lowercase()
        return if (code == "vi" || code == "en") code else null
    }

    /** Phân tích các dòng JSON [{"text","start","end","join"?}, ...] từ native. */
    internal fun parseWords(jsonLines: String): List<Word> {
        if (jsonLines.isBlank()) return emptyList()
        val words = mutableListOf<Word>()
        for (line in jsonLines.split('\n')) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val array = JSONArray(trimmed)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val text = obj.optString("text")
                if (text.isEmpty()) continue
                words += Word(
                    text = text,
                    startSec = obj.optDouble("start", 0.0),
                    endSec = obj.optDouble("end", 0.0),
                    join = obj.optBoolean("join", false),
                )
            }
        }
        return words
    }
}
