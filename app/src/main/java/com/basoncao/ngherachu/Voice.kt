package com.basoncao.ngherachu

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice as AndroidVoice
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/** Nguồn giọng đọc cho một ngôn ngữ đích. */
enum class VoiceSource(val code: String, val label: String) {
    SYSTEM("system", "Giọng hệ thống"),
    PIPER("piper", "Piper ONNX");

    companion object {
        fun fromCode(code: String?): VoiceSource =
            entries.firstOrNull { it.code == code } ?: SYSTEM
    }
}

/**
 * Một giọng Piper (VITS ONNX) tải thêm lần đầu từ gói sherpa-onnx
 * tts-models. Giấy phép theo MODEL_CARD của rhasspy/piper-voices
 * (kiểm chứng 29/12/2026): chỉ chọn giọng giấy phép rõ ràng.
 */
data class PiperVoice(
    val id: String,          // vd "vi_VN-vais1000-medium" / "custom-banmai"
    val langCode: String,    // "vi" | "en"
    val label: String,       // tên hiện trong Cài đặt
    val approxBytes: Long,   // dung lượng gói .tar.bz2 ước tính
    val licenseNote: String, // giấy phép dữ liệu huấn luyện
    val custom: Boolean = false, // giọng người dùng tự nhập từ file/Drive
) {
    /** Thư mục chứa giọng trong piper-voices/. */
    val dirName: String get() = if (custom) id else "vits-piper-$id"
    val tarballName: String get() = "vits-piper-$id.tar.bz2"
    val downloadUrl: String
        get() = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$tarballName"
}

object PiperCatalog {
    val VI_VAIS1000 = PiperVoice(
        id = "vi_VN-vais1000-medium",
        langCode = "vi",
        label = "Vais1000 — nữ miền Bắc",
        approxBytes = 67_000_000,
        licenseNote = "Dữ liệu VAIS-1000, CC BY 4.0",
    )
    val EN_KRISTIN = PiperVoice(
        id = "en_US-kristin-medium",
        langCode = "en",
        label = "Kristin — nữ Mỹ",
        approxBytes = 67_300_000,
        licenseNote = "Dữ liệu LibriVox, public domain",
    )
    val EN_JOHN = PiperVoice(
        id = "en_US-john-medium",
        langCode = "en",
        label = "John — nam Mỹ",
        approxBytes = 67_200_000,
        licenseNote = "Dữ liệu CC0 1.0",
    )

    val ALL: List<PiperVoice> = listOf(VI_VAIS1000, EN_KRISTIN, EN_JOHN)

    fun forLang(langCode: String): List<PiperVoice> =
        ALL.filter { it.langCode == langCode }

    fun byId(id: String?): PiperVoice? = ALL.firstOrNull { it.id == id }

    /** Giọng Piper mặc định cho ngôn ngữ đích khi chưa chọn. */
    fun defaultFor(langCode: String): PiperVoice = forLang(langCode).first()
}

/** Logic thuần chọn/đặt tên giọng, có unit test. */
object VoiceLogic {

    /**
     * Đoán nam/nữ từ tên giọng hệ thống. Google TTS đặt tên kiểu
     * "vi-vn-x-vif-network" (vif = nữ), "en-us-x-sfg#female_1" (sfg = nữ),
     * "en-us-x-iom#male_2" (iom = nam); mã khác như "gft" không rõ giới
     * nên để trống, tránh nhận nhầm. Chỉ khớp nguyên token mã giọng,
     * không khớp chuỗi con tùy tiện.
     */
    fun genderLabel(voiceName: String): String {
        val n = voiceName.lowercase(Locale.ROOT)
        val tokens = n.split('-', '#', '_').filter { it.isNotEmpty() }
        return when {
            "female" in n || "-f-" in n || n.endsWith("-f") ||
                tokens.any { it in FEMALE_VOICE_CODES } -> "nữ"
            "male" in n || "-m-" in n || n.endsWith("-m") ||
                tokens.any { it in MALE_VOICE_CODES } -> "nam"
            else -> ""
        }
    }

    /** Mã giọng Google TTS đã biết là nữ (vif: Việt nữ, sfg: Anh nữ). */
    private val FEMALE_VOICE_CODES = setOf("vif", "sfg")

    /** Mã giọng Google TTS đã biết là nam (iom: Anh nam). */
    private val MALE_VOICE_CODES = setOf("iom")

    /** Tên dễ hiểu cho giọng hệ thống: ngôn ngữ + nam/nữ + offline/online. */
    fun systemVoiceLabel(
        voiceName: String,
        localeTag: String,
        networkRequired: Boolean,
    ): String {
        val parts = mutableListOf<String>()
        parts += when {
            localeTag.startsWith("vi") -> "Tiếng Việt"
            localeTag.startsWith("en") -> "English"
            else -> localeTag
        }
        genderLabel(voiceName).takeIf { it.isNotEmpty() }?.let { parts += it }
        parts += if (networkRequired) "cần mạng" else "offline"
        // Giữ đuôi tên gốc để phân biệt các giọng cùng mô tả.
        val tail = voiceName.substringAfterLast('-').takeIf {
            it.isNotBlank() && it.length <= 12
        }
        if (tail != null && genderLabel(voiceName).isEmpty()) parts += tail
        return parts.joinToString(" · ")
    }

    /** Giọng hệ thống có thuộc ngôn ngữ đích không. */
    fun matchesLang(localeTag: String, langCode: String): Boolean =
        localeTag.lowercase(Locale.ROOT).startsWith(langCode)

    /**
     * Chọn giọng hệ thống: đúng tên đã lưu nếu còn; không còn thì null
     * (dùng giọng mặc định của máy) kèm cờ báo cho người dùng.
     */
    fun pickSystemVoice(
        availableNames: List<String>,
        savedName: String?,
    ): Pair<String?, Boolean> {
        if (savedName.isNullOrBlank()) return null to false
        return if (savedName in availableNames) {
            savedName to false
        } else {
            null to true
        }
    }

    /** Câu mẫu nghe thử theo ngôn ngữ. */
    fun sampleText(langCode: String): String =
        if (langCode == "vi") {
            "Xin chào, đây là giọng đọc tiếng Việt của NgheRaChữ."
        } else {
            "Hello, this is the English voice of NgheRaChu."
        }
}

/** Quản lý gói giọng Piper đã tải: tải, giải nén tar.bz2, xóa. */
object PiperVoiceStore {

    class VoiceDownloadException(message: String) : Exception(message)

    fun voicesDir(context: Context): File =
        File(context.filesDir, "piper-voices").apply { if (!exists()) mkdirs() }

    fun voiceDir(context: Context, voice: PiperVoice): File =
        File(voicesDir(context), voice.dirName)

    /**
     * Đã tải đủ chưa: giọng chuẩn cần .onnx lớn + tokens.txt +
     * espeak-ng-data/lexicon; giọng tự nhập cần .onnx + .onnx.json +
     * tokens.txt (espeak-ng-data dùng chung của giọng chuẩn, xem
     * [espeakDataDir]).
     */
    fun isInstalled(context: Context, voice: PiperVoice): Boolean {
        val dir = voiceDir(context, voice)
        val onnx = dir.listFiles { f -> f.extension == "onnx" }
            ?.maxByOrNull { it.length() }
        if (onnx == null || onnx.length() <= 10_000_000 ||
            !File(dir, "tokens.txt").isFile
        ) {
            return false
        }
        return if (voice.custom) {
            File(dir, "voice.onnx.json").isFile
        } else {
            File(dir, "espeak-ng-data").isDirectory ||
                File(dir, "lexicon.txt").isFile
        }
    }

    /** Tìm giọng theo id: danh mục chuẩn trước, rồi giọng tự nhập. */
    fun find(context: Context, id: String?): PiperVoice? =
        PiperCatalog.byId(id) ?: CustomVoiceStore.byId(context, id)

    /** Giọng chuẩn + giọng tự nhập của một ngôn ngữ đích. */
    fun allForLang(context: Context, langCode: String): List<PiperVoice> =
        PiperCatalog.forLang(langCode) +
            CustomVoiceStore.list(context).filter { it.langCode == langCode }

    /**
     * Thư mục espeak-ng-data dùng được cho giọng: của chính giọng, hoặc
     * dùng chung từ một giọng chuẩn đã tải (gói sherpa chứa dữ liệu mọi
     * ngôn ngữ). Null nếu chưa tải giọng chuẩn nào có espeak-ng-data.
     */
    fun espeakDataDir(context: Context, voice: PiperVoice): File? {
        val own = File(voiceDir(context, voice), "espeak-ng-data")
        if (own.isDirectory) return own
        for (standard in PiperCatalog.ALL) {
            val shared = File(voiceDir(context, standard), "espeak-ng-data")
            if (shared.isDirectory) return shared
        }
        return null
    }

    /**
     * File lexicon dùng được: của chính giọng, hoặc của giọng chuẩn cùng
     * ngôn ngữ (gói tiếng Việt sherpa dùng lexicon thay espeak-ng-data).
     */
    fun lexiconFile(context: Context, voice: PiperVoice): File? {
        val own = File(voiceDir(context, voice), "lexicon.txt")
        if (own.isFile) return own
        if (!voice.custom) return null
        for (standard in PiperCatalog.forLang(voice.langCode)) {
            val shared = File(voiceDir(context, standard), "lexicon.txt")
            if (shared.isFile) return shared
        }
        return null
    }

    /** Giọng có đủ dữ liệu phát âm (espeak-ng-data hoặc lexicon) chưa. */
    fun hasPronunciationData(context: Context, voice: PiperVoice): Boolean =
        espeakDataDir(context, voice) != null ||
            lexiconFile(context, voice) != null

    fun installedBytes(context: Context, voice: PiperVoice): Long {
        val dir = voiceDir(context, voice)
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun delete(context: Context, voice: PiperVoice) {
        voiceDir(context, voice).deleteRecursively()
    }

    /** Chặn tải khi bật “Chỉ tải khi có Wi-Fi” mà chưa nối Wi-Fi. */
    fun checkWifiOrThrow(context: Context) {
        if (AppSettings.linkWifiOnly(context) && !isWifi(context)) {
            throw VoiceDownloadException(
                "Đang bật “Chỉ tải khi có Wi-Fi” mà máy chưa nối Wi-Fi. " +
                    "Hãy nối Wi-Fi hoặc tắt tùy chọn đó trong Cài đặt.",
            )
        }
    }

    private fun isWifi(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    /**
     * Tải + giải nén một giọng. Chạy ngoài UI thread. [onProgress] nhận
     * (byte đã tải, tổng byte ước tính, đang giải nén hay chưa).
     */
    fun download(
        context: Context,
        voice: PiperVoice,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long, Boolean) -> Unit,
    ) {
        checkWifiOrThrow(context)
        val tmpTar = File(voicesDir(context), "${voice.tarballName}.part")
        try {
            downloadFile(voice, tmpTar, isCancelled, onProgress)
            onProgress(tmpTar.length(), tmpTar.length(), true)
            extractTarBz2(context, voice, tmpTar, isCancelled)
            if (!isInstalled(context, voice)) {
                delete(context, voice)
                throw VoiceDownloadException(
                    "Gói giọng tải về thiếu file cần thiết. Hãy tải lại.",
                )
            }
        } finally {
            tmpTar.delete()
        }
    }

    private fun downloadFile(
        voice: PiperVoice,
        dest: File,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long, Boolean) -> Unit,
    ) {
        var url = URL(voice.downloadUrl)
        var connection: HttpURLConnection? = null
        // GitHub Release chuyển hướng sang CDN: tự theo tối đa 5 lần.
        for (hop in 0..5) {
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "NgheRaChu")
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                    ?: throw VoiceDownloadException("Máy chủ tải giọng lỗi chuyển hướng.")
                connection.disconnect()
                url = URL(url, location)
                connection = null
                continue
            }
            if (code != HttpURLConnection.HTTP_OK) {
                connection.disconnect()
                throw VoiceDownloadException(
                    "Tải giọng ${voice.label} lỗi HTTP $code. Hãy thử lại sau.",
                )
            }
            break
        }
        val conn = connection
            ?: throw VoiceDownloadException("Tải giọng lỗi chuyển hướng quá nhiều lần.")
        try {
            val total = conn.contentLengthLong.takeIf { it > 0 }
                ?: voice.approxBytes
            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        if (isCancelled()) {
                            throw VoiceDownloadException("Đã hủy tải giọng.")
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        onProgress(done, total, false)
                    }
                }
            }
            if (dest.length() < 10_000_000) {
                throw VoiceDownloadException(
                    "File giọng tải về quá nhỏ, có thể mạng đứt giữa chừng. Hãy tải lại.",
                )
            }
        } finally {
            conn.disconnect()
        }
    }

    /** Giải nén tar.bz2, chống path traversal, bỏ thư mục gốc của gói. */
    private fun extractTarBz2(
        context: Context,
        voice: PiperVoice,
        tarFile: File,
        isCancelled: () -> Boolean,
    ) {
        val destDir = voiceDir(context, voice)
        destDir.deleteRecursively()
        destDir.mkdirs()
        val canonicalDest = destDir.canonicalPath
        try {
            TarArchiveInputStream(
                BZip2CompressorInputStream(
                    BufferedInputStream(tarFile.inputStream()),
                ),
            ).use { tar ->
                var entry = tar.nextEntry
                while (entry != null) {
                    if (isCancelled()) {
                        throw VoiceDownloadException("Đã hủy tải giọng.")
                    }
                    // Bỏ thành phần thư mục đầu (vits-piper-<id>/).
                    val relative = entry.name.substringAfter('/', "")
                    if (relative.isNotBlank()) {
                        val outFile = File(destDir, relative)
                        if (!outFile.canonicalPath.startsWith(canonicalDest)) {
                            throw VoiceDownloadException(
                                "Gói giọng chứa đường dẫn không an toàn, đã dừng giải nén.",
                            )
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { output ->
                                tar.copyTo(output, 64 * 1024)
                            }
                        }
                    }
                    entry = tar.nextEntry
                }
            }
        } catch (e: VoiceDownloadException) {
            destDir.deleteRecursively()
            throw e
        } catch (e: Exception) {
            destDir.deleteRecursively()
            throw VoiceDownloadException(
                "Giải nén gói giọng lỗi (${e.message ?: e.javaClass.simpleName}). " +
                    "Hãy tải lại.",
            )
        }
    }
}

/**
 * Đọc bằng Piper ONNX qua sherpa-onnx (OfflineTts). API theo tài liệu
 * chính thức k2-fsa/sherpa-onnx v1.13.8: OfflineTtsConfig(
 * model = OfflineTtsModelConfig(vits = OfflineTtsVitsModelConfig(
 * model, tokens, dataDir), numThreads, provider)),
 * generate(text, sid, speed) trả GeneratedAudio(samples, sampleRate),
 * release() khi xong.
 */
class PiperSynth(context: Context, voice: PiperVoice) {
    private val tts: OfflineTts

    init {
        val dir = PiperVoiceStore.voiceDir(context, voice)
        val onnx = dir.listFiles { f -> f.extension == "onnx" }
            ?.maxByOrNull { it.length() }
            ?: throw IllegalStateException(
                "Chưa tải giọng Piper ${voice.label}. Hãy tải trong " +
                    "Cài đặt → Dịch & lồng tiếng → Giọng đọc.",
            )
        // Giọng tự nhập không kèm espeak-ng-data/lexicon: dùng chung của
        // giọng chuẩn đã tải. Chưa có thì báo rõ cần tải giọng chuẩn trước.
        val dataDir = PiperVoiceStore.espeakDataDir(context, voice)
        val lexicon = PiperVoiceStore.lexiconFile(context, voice)
        if (voice.custom && dataDir == null && lexicon == null) {
            val standard = PiperCatalog.defaultFor(voice.langCode)
            throw IllegalStateException(
                "Giọng ${voice.label} cần dữ liệu phát âm dùng chung. Hãy " +
                    "tải giọng chuẩn ${standard.label} một lần trong Cài " +
                    "đặt → Dịch & lồng tiếng → Giọng đọc, rồi dùng giọng " +
                    "này bình thường.",
            )
        }
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = onnx.absolutePath,
                    tokens = File(dir, "tokens.txt").absolutePath,
                    dataDir = (dataDir ?: File(dir, "espeak-ng-data"))
                        .absolutePath,
                    lexicon = lexicon?.absolutePath ?: "",
                ),
                numThreads = 2,
                provider = "cpu",
            ),
        )
        tts = OfflineTts(config = config)
    }

    /** Đọc một đoạn, trả PCM float mono + tần số lấy mẫu của giọng. */
    fun synthesize(text: String, speed: Float): Pair<FloatArray, Int> {
        val audio = tts.generate(
            text = text,
            sid = 0,
            speed = speed.coerceIn(0.5f, 2.0f),
        )
        return audio.samples to audio.sampleRate
    }

    fun shutdown() {
        try {
            tts.release()
        } catch (_: Exception) {
        }
    }
}

/** Liệt kê + nghe thử giọng hệ thống, dùng trong Cài đặt. */
object SystemVoices {

    data class Info(
        val name: String,
        val label: String,
        val networkRequired: Boolean,
    )

    /**
     * Khởi động TextToSpeech tạm, lấy giọng theo ngôn ngữ, tắt ngay.
     * Chạy ngoài UI thread; trả danh sách rỗng nếu máy không có giọng.
     */
    fun listForLang(context: Context, langCode: String): List<Info> {
        val latch = CountDownLatch(1)
        var status = TextToSpeech.ERROR
        val tts = TextToSpeech(context.applicationContext) { s ->
            status = s
            latch.countDown()
        }
        try {
            if (!latch.await(15, TimeUnit.SECONDS) ||
                status != TextToSpeech.SUCCESS
            ) {
                return emptyList()
            }
            return tts.voices.orEmpty()
                .filter { VoiceLogic.matchesLang(it.locale.toLanguageTag(), langCode) }
                .sortedWith(
                    compareBy<AndroidVoice> { it.isNetworkConnectionRequired }
                        .thenBy { it.name },
                )
                .map {
                    Info(
                        name = it.name,
                        label = VoiceLogic.systemVoiceLabel(
                            it.name,
                            it.locale.toLanguageTag(),
                            it.isNetworkConnectionRequired,
                        ),
                        networkRequired = it.isNetworkConnectionRequired,
                    )
                }
        } catch (_: Exception) {
            return emptyList()
        } finally {
            try {
                tts.shutdown()
            } catch (_: Exception) {
            }
        }
    }
}

/** Phát PCM float mono ra loa để nghe thử giọng Piper. */
object VoicePreview {
    private val playing = AtomicBoolean(false)

    fun playPcm(samples: FloatArray, sampleRate: Int) {
        if (!playing.compareAndSet(false, true)) return
        Thread {
            var track: AudioTrack? = null
            try {
                val pcm16 = ShortArray(samples.size) { i ->
                    (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(pcm16.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm16, 0, pcm16.size)
                track.play()
                Thread.sleep((samples.size * 1000L / sampleRate) + 300)
            } catch (_: Exception) {
            } finally {
                try {
                    track?.stop()
                    track?.release()
                } catch (_: Exception) {
                }
                playing.set(false)
            }
        }.start()
    }
}
