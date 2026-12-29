package com.basoncao.ngherachu

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Trạng thái một lượt tạo video lồng tiếng, dùng chung service + giao diện. */
sealed class DubState {
    data object Idle : DubState()
    data class Running(val title: String, val stage: String, val progress: Float) : DubState()
    data class Done(val message: String) : DubState()
    data class Error(val message: String) : DubState()
    data object Cancelled : DubState()
}

object DubManager {
    @Volatile
    var state: DubState = DubState.Idle
        private set

    val cancelRequested = AtomicBoolean(false)
    private val listeners = mutableSetOf<(DubState) -> Unit>()

    @Synchronized
    fun addListener(listener: (DubState) -> Unit) {
        listeners += listener
        listener(state)
    }

    @Synchronized
    fun removeListener(listener: (DubState) -> Unit) {
        listeners -= listener
    }

    fun update(newState: DubState) {
        state = newState
        val snapshot: List<(DubState) -> Unit>
        synchronized(this) { snapshot = listeners.toList() }
        snapshot.forEach { it(newState) }
    }

    val isRunning: Boolean get() = state is DubState.Running
}

/**
 * Foreground service tạo video lồng tiếng: tải luồng hình (nếu từ link),
 * đọc bản dịch bằng TTS của máy, ghép tiếng vào timeline, mux MP4 và
 * xuất vào Downloads/NgheRaChu kèm SRT song ngữ.
 * Tiến trình giữ qua DubManager nên gập/mở máy không mất trạng thái.
 */
class DubbingService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                DubManager.cancelRequested.set(true)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (DubManager.isRunning) return START_NOT_STICKY
                val transcriptId = intent.getStringExtra(EXTRA_TRANSCRIPT_ID)
                if (transcriptId.isNullOrBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                DubManager.cancelRequested.set(false)
                startForegroundCompat("Đang chuẩn bị lồng tiếng…", -1)
                Thread {
                    runDub(transcriptId)
                }.apply {
                    name = "ngherachu-dub"
                    start()
                }
                return START_NOT_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        DubManager.cancelRequested.set(true)
        super.onDestroy()
    }

    private fun runDub(transcriptId: String) {
        val workDir = File(cacheDir, "dub").apply { mkdirs() }
        var title = "Video lồng tiếng"
        fun stage(stageText: String, progress: Float) {
            DubManager.update(DubState.Running(title, stageText, progress))
            updateNotification(stageText, progress)
        }
        try {
            val transcript = TranscriptStore(applicationContext).get(transcriptId)
                ?: throw IllegalStateException("Không tìm thấy bản ghi để lồng tiếng.")
            title = transcript.title
            if (!transcript.hasTranslation) {
                throw IllegalStateException(
                    "Chưa có bản dịch. Hãy bấm “Dịch” trước rồi tạo video lồng tiếng.",
                )
            }
            val keepOriginal = AppSettings.dubKeepOriginal(applicationContext)
            val sourceUrl = transcript.sourceUrl
            val sourceUri = transcript.sourceUri
            val videoFile: File
            var originalAudioFile: File? = null
            when {
                !sourceUrl.isNullOrBlank() -> {
                    stage("Đang lấy luồng hình…", 0.02f)
                    val videoPreview = LinkResolver.resolveVideoStream(
                        applicationContext, sourceUrl,
                    )
                    stage("Đang tải video ${videoPreview.formatLabel}…", 0.05f)
                    videoFile = LinkResolver.downloadToCache(
                        applicationContext,
                        videoPreview.copy(title = transcript.title + "-video"),
                        isCancelled = { DubManager.cancelRequested.get() },
                        onProgress = { p ->
                            stage("Đang tải video ${videoPreview.formatLabel}…", 0.05f + p * 0.2f)
                        },
                    )
                    if (keepOriginal && !DubEngine.hasAudioTrack(videoFile)) {
                        stage("Đang tải tiếng gốc để giữ nền…", 0.26f)
                        val audioPreview = LinkResolver.resolve(applicationContext, sourceUrl)
                        originalAudioFile = LinkResolver.downloadToCache(
                            applicationContext,
                            audioPreview.copy(title = transcript.title + "-audio"),
                            isCancelled = { DubManager.cancelRequested.get() },
                            onProgress = { p ->
                                stage("Đang tải tiếng gốc để giữ nền…", 0.26f + p * 0.09f)
                            },
                        )
                    }
                }
                !sourceUri.isNullOrBlank() -> {
                    stage("Đang sao chép video từ máy…", 0.05f)
                    videoFile = copyLocalVideo(Uri.parse(sourceUri), workDir) { p ->
                        stage("Đang sao chép video từ máy…", 0.05f + p * 0.15f)
                    }
                }
                else -> throw IllegalStateException(
                    "Bản ghi này không có video gốc (ghi trực tiếp hoặc lịch sử cũ) " +
                        "nên chưa lồng tiếng được. Hãy xử lý từ link YouTube hoặc file video.",
                )
            }

            val output = DubEngine.createDubbedVideo(
                context = applicationContext,
                transcript = transcript,
                videoFile = videoFile,
                originalAudioFile = originalAudioFile,
                keepOriginal = keepOriginal,
                workDir = workDir,
                isCancelled = { DubManager.cancelRequested.get() },
                onProgress = { stageText, progress -> stage(stageText, progress) },
            )
            val baseName = TextExport.safeFileBaseName(transcript.title) + "-long-tieng"
            val savedVideo = DubEngine.saveToDownloads(
                applicationContext, output, "$baseName.mp4", "video/mp4",
            )
            val srtFile = File(workDir, "$baseName.srt").apply {
                writeText(TextExport.toBilingualSrt(transcript), Charsets.UTF_8)
            }
            DubEngine.saveToDownloads(
                applicationContext, srtFile, "$baseName.srt", "application/x-subrip",
            )
            DubManager.update(
                DubState.Done(
                    "Đã tạo video lồng tiếng: Downloads/NgheRaChu/$savedVideo " +
                        "(kèm phụ đề song ngữ $baseName.srt).",
                ),
            )
        } catch (e: MediaDecoder.CancelledException) {
            DubManager.update(DubState.Cancelled)
        } catch (e: Exception) {
            DubManager.update(
                DubState.Error(
                    e.message ?: "Tạo video lồng tiếng thất bại (${e.javaClass.simpleName}).",
                ),
            )
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun copyLocalVideo(uri: Uri, workDir: File, onProgress: (Float) -> Unit): File {
        val target = File(workDir, "local-video.mp4")
        val input = contentResolver.openInputStream(uri)
            ?: throw IllegalStateException(
                "Không mở lại được file video gốc. File có thể đã bị xóa hoặc " +
                    "app mất quyền đọc; hãy chọn file và xử lý lại.",
            )
        input.use { stream ->
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(128 * 1024)
                var copied = 0L
                while (true) {
                    if (DubManager.cancelRequested.get()) {
                        throw MediaDecoder.CancelledException()
                    }
                    val read = stream.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    copied += read
                    if (copied % (8L * 1024 * 1024) < buffer.size) {
                        onProgress(0.5f)
                    }
                }
            }
        }
        if (!DubEngine.hasVideoTrack(target)) {
            throw IllegalStateException(
                "File gốc không có luồng hình (chỉ có tiếng) nên không ghép video được.",
            )
        }
        return target
    }

    private fun startForegroundCompat(stage: String, progressPercent: Int) {
        ensureChannel()
        val notification = buildNotification(stage, progressPercent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private var lastNotificationPercent = -2

    private fun updateNotification(stage: String, progress: Float) {
        val percent = if (progress < 0f) -1 else (progress * 100).toInt()
        if (percent == lastNotificationPercent) return
        lastNotificationPercent = percent
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(stage, percent))
    }

    private fun buildNotification(stage: String, progressPercent: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = PendingIntent.getService(
            this, 2,
            Intent(this, DubbingService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("NgheRaChữ đang lồng tiếng")
            .setContentText(stage)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel, "Hủy", cancelIntent,
                ).build(),
            )
        if (progressPercent in 0..100) {
            builder.setProgress(100, progressPercent, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "Lồng tiếng video",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { description = "Tiến độ tạo video lồng tiếng" },
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "dubbing"
        private const val NOTIFICATION_ID = 1002
        private const val ACTION_START = "com.basoncao.ngherachu.DUB_START"
        private const val ACTION_CANCEL = "com.basoncao.ngherachu.DUB_CANCEL"
        private const val EXTRA_TRANSCRIPT_ID = "transcript_id"

        fun start(context: Context, transcriptId: String) {
            val intent = Intent(context, DubbingService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_TRANSCRIPT_ID, transcriptId)
            context.startForegroundService(intent)
        }

        fun cancel(context: Context) {
            DubManager.cancelRequested.set(true)
            try {
                context.startService(
                    Intent(context, DubbingService::class.java).setAction(ACTION_CANCEL),
                )
            } catch (_: Exception) {
            }
        }
    }
}

/**
 * Máy lồng tiếng: TTS từng đoạn -> PCM timeline 22050 Hz mono ->
 * AAC (MediaCodec) -> mux MP4 copy video track (không nén lại hình).
 */
object DubEngine {

    private const val SAMPLE_RATE = 22_050
    private const val AAC_BITRATE = 96_000
    private const val DUCK_GAIN = 0.15f

    class DubException(message: String) : Exception(message)

    private data class PreparedSegment(
        val startSec: Double,
        val rawFile: File,
        val sampleCount: Long,
    )

    fun hasVideoTrack(file: File): Boolean = trackMime(file, "video/") != null
    fun hasAudioTrack(file: File): Boolean = trackMime(file, "audio/") != null

    private fun trackMime(file: File, prefix: String): String? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            var found: String? = null
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i)
                    .getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith(prefix)) {
                    found = mime
                    break
                }
            }
            found
        } catch (_: Exception) {
            null
        } finally {
            extractor.release()
        }
    }

    fun createDubbedVideo(
        context: Context,
        transcript: Transcript,
        videoFile: File,
        originalAudioFile: File?,
        keepOriginal: Boolean,
        workDir: File,
        isCancelled: () -> Boolean,
        onProgress: (String, Float) -> Unit,
    ): File {
        val videoMime = trackMime(videoFile, "video/")
            ?: throw DubException("Video gốc không có luồng hình để ghép tiếng.")
        if (videoMime != MediaFormat.MIMETYPE_VIDEO_AVC) {
            throw DubException(
                "Luồng hình dạng \"$videoMime\" chưa ghép trực tiếp được " +
                    "(chỉ hỗ trợ H264 để không nén lại). Hãy dùng video H264/MP4.",
            )
        }
        val targetLang = transcript.translatedLangCode ?: transcript.targetLangCode
        val durationSec = maxOf(
            transcript.durationSec,
            videoDurationSec(videoFile),
            transcript.segments.maxOfOrNull { it.endSec } ?: 0.0,
        )
        if (durationSec <= 0) throw DubException("Không xác định được thời lượng video.")

        // 1) Đọc bản dịch từng đoạn bằng TTS của máy.
        onProgress("Đang đọc bản dịch thành tiếng…", 0.36f)
        val prepared = synthesizeSegments(
            context, transcript, targetLang, workDir, isCancelled,
        ) { done, total ->
            onProgress(
                "Đang đọc bản dịch thành tiếng ($done/$total đoạn)…",
                0.36f + 0.24f * done / total.coerceAtLeast(1),
            )
        }

        // 2) Tiếng gốc nền (nếu giữ): giải mã về PCM16 16 kHz ra file tạm.
        var originalRaw: File? = null
        if (keepOriginal) {
            val audioSource = originalAudioFile
                ?: videoFile.takeIf { hasAudioTrack(it) }
            if (audioSource != null) {
                onProgress("Đang chuẩn bị tiếng gốc nền…", 0.62f)
                originalRaw = decodeOriginalToRaw(
                    context, audioSource, workDir, isCancelled,
                ) { p -> onProgress("Đang chuẩn bị tiếng gốc nền…", 0.62f + p * 0.08f) }
            }
        }

        // 3) Trộn timeline + mã hóa AAC ra file m4a tạm.
        onProgress("Đang ghép tiếng vào timeline…", 0.72f)
        val audioM4a = File(workDir, "dub-audio.m4a")
        encodeTimelineToAac(
            prepared, originalRaw, durationSec, audioM4a, isCancelled,
        ) { p -> onProgress("Đang ghép tiếng vào timeline…", 0.72f + p * 0.16f) }

        // 4) Mux hình gốc (copy, không nén lại) + tiếng lồng vào MP4.
        onProgress("Đang đóng gói MP4…", 0.9f)
        val output = File(workDir, "dubbed.mp4")
        muxVideoAndAudio(videoFile, audioM4a, output, isCancelled) { p ->
            onProgress("Đang đóng gói MP4…", 0.9f + p * 0.09f)
        }
        onProgress("Đã xong.", 1f)
        return output
    }

    // ------------------------------------------------------------ TTS

    private fun synthesizeSegments(
        context: Context,
        transcript: Transcript,
        targetLang: String,
        workDir: File,
        isCancelled: () -> Boolean,
        onSegment: (Int, Int) -> Unit,
    ): List<PreparedSegment> {
        val segments = transcript.segments.filter {
            !it.translatedText.isNullOrBlank()
        }
        if (segments.isEmpty()) {
            throw DubException("Bản dịch trống nên không đọc thành tiếng được.")
        }
        val tts = TtsSynth(context, targetLang)
        try {
            val result = mutableListOf<PreparedSegment>()
            for ((index, segment) in segments.withIndex()) {
                if (isCancelled()) throw MediaDecoder.CancelledException()
                val text = segment.translatedText!!.trim()
                val slotSec = (segment.endSec - segment.startSec).coerceAtLeast(0.4)
                val rate = TranslateLogic.ttsSpeechRate(text, targetLang, slotSec)
                val wav = File(workDir, "tts-$index.wav")
                tts.synthesize(text, rate, wav)
                val pcm = readWavMono(wav)
                wav.delete()
                // Vẫn dài hơn ô thời gian thì nén nhẹ cho vừa (tối đa tới
                // đầu đoạn sau hoặc slot + 0,5 giây) để không chồng tiếng.
                val nextStart = segments.getOrNull(index + 1)?.startSec
                val maxSec = if (nextStart != null) {
                    maxOf(slotSec, nextStart - segment.startSec)
                } else {
                    slotSec + 0.5
                }
                val fitted = fitDuration(pcm, maxSec)
                val raw = File(workDir, "tts-$index.raw")
                writePcm16(raw, fitted)
                result += PreparedSegment(segment.startSec, raw, fitted.size.toLong())
                onSegment(index + 1, segments.size)
            }
            return result
        } finally {
            tts.shutdown()
        }
    }

    /** Bọc TextToSpeech đồng bộ hóa bằng latch, chạy ngoài UI thread. */
    private class TtsSynth(context: Context, langCode: String) {
        private val initLatch = CountDownLatch(1)
        @Volatile
        private var initStatus: Int = TextToSpeech.ERROR
        private val pending = ConcurrentHashMap<String, CountDownLatch>()
        private val errors = ConcurrentHashMap<String, String>()

        private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
            initStatus = status
            initLatch.countDown()
        }

        init {
            if (!initLatch.await(30, TimeUnit.SECONDS) ||
                initStatus != TextToSpeech.SUCCESS
            ) {
                tts.shutdown()
                throw DubException(
                    "Không khởi động được giọng đọc của máy. Hãy kiểm tra " +
                        "Cài đặt → Chuyển văn bản thành giọng nói trên điện thoại.",
                )
            }
            val locale = if (langCode == "vi") Locale("vi", "VN") else Locale.US
            val langResult = tts.setLanguage(locale)
            if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                langResult == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                tts.shutdown()
                val langName = if (langCode == "vi") "tiếng Việt" else "tiếng Anh"
                throw DubException(
                    "Máy chưa có giọng đọc $langName. Hãy vào Cài đặt → " +
                        "Chuyển văn bản thành giọng nói, tải giọng $langName " +
                        "(Google TTS) rồi thử lại.",
                )
            }
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { pending.remove(it)?.countDown() }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    onError(utteranceId, TextToSpeech.ERROR)
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    if (utteranceId != null) {
                        errors[utteranceId] = "mã lỗi $errorCode"
                        pending.remove(utteranceId)?.countDown()
                    }
                }
            })
        }

        fun synthesize(text: String, rate: Float, output: File) {
            val utteranceId = "seg-${System.nanoTime()}"
            val latch = CountDownLatch(1)
            pending[utteranceId] = latch
            tts.setSpeechRate(rate)
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            }
            val queued = tts.synthesizeToFile(text, params, output, utteranceId)
            if (queued != TextToSpeech.SUCCESS) {
                pending.remove(utteranceId)
                throw DubException("Giọng đọc từ chối đoạn văn bản (quá dài?).")
            }
            if (!latch.await(120, TimeUnit.SECONDS)) {
                throw DubException("Giọng đọc quá lâu không xong một đoạn. Hãy thử lại.")
            }
            errors.remove(utteranceId)?.let {
                throw DubException("Giọng đọc lỗi khi tạo tiếng ($it). Hãy thử lại.")
            }
            if (!output.isFile || output.length() == 0L) {
                throw DubException("Giọng đọc không tạo được file tiếng cho một đoạn.")
            }
        }

        fun shutdown() {
            try {
                tts.stop()
            } catch (_: Exception) {
            }
            tts.shutdown()
        }
    }

    /** Đọc WAV do TTS tạo, trộn mono + resample về [SAMPLE_RATE]. */
    private fun readWavMono(file: File): FloatArray {
        val bytes = file.readBytes()
        if (bytes.size < 44 ||
            String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF"
        ) {
            throw DubException("File tiếng TTS không đúng định dạng WAV.")
        }
        var offset = 12
        var channels = 1
        var sampleRate = SAMPLE_RATE
        var bitsPerSample = 16
        var dataOffset = -1
        var dataSize = 0
        fun u16(at: Int): Int =
            (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)
        fun u32(at: Int): Long =
            (bytes[at].toLong() and 0xFF) or
                ((bytes[at + 1].toLong() and 0xFF) shl 8) or
                ((bytes[at + 2].toLong() and 0xFF) shl 16) or
                ((bytes[at + 3].toLong() and 0xFF) shl 24)
        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = u32(offset + 4).toInt()
            when (chunkId) {
                "fmt " -> {
                    channels = u16(offset + 10).coerceAtLeast(1)
                    sampleRate = u32(offset + 12).toInt().coerceAtLeast(1)
                    bitsPerSample = u16(offset + 22)
                }
                "data" -> {
                    dataOffset = offset + 8
                    dataSize = minOf(chunkSize, bytes.size - dataOffset)
                    break
                }
            }
            offset += 8 + chunkSize + (chunkSize % 2)
        }
        if (dataOffset < 0) throw DubException("File tiếng TTS thiếu dữ liệu âm thanh.")
        val interleaved: FloatArray = when (bitsPerSample) {
            16 -> AudioMath.pcm16ToFloat(bytes, dataOffset, dataSize)
            8 -> FloatArray(dataSize) { i ->
                ((bytes[dataOffset + i].toInt() and 0xFF) - 128) / 128f
            }
            else -> throw DubException(
                "Giọng đọc tạo PCM $bitsPerSample-bit, app chưa hỗ trợ định dạng này.",
            )
        }
        val mono = AudioMath.downmixToMono(interleaved, channels)
        return resample(mono, sampleRate, SAMPLE_RATE)
    }

    private fun resample(input: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        if (fromRate == toRate || input.isEmpty()) return input
        val outSize = (input.size.toLong() * toRate / fromRate).toInt().coerceAtLeast(1)
        val out = FloatArray(outSize)
        val step = fromRate.toDouble() / toRate.toDouble()
        for (i in 0 until outSize) {
            val pos = i * step
            val index = pos.toInt().coerceAtMost(input.size - 1)
            val frac = (pos - index).toFloat()
            val next = input[minOf(index + 1, input.size - 1)]
            out[i] = input[index] * (1f - frac) + next * frac
        }
        return out
    }

    /** Nén/giãn nhẹ PCM cho vừa [maxSec] nếu đang dài hơn. */
    private fun fitDuration(pcm: FloatArray, maxSec: Double): FloatArray {
        val maxSamples = (maxSec * SAMPLE_RATE).toInt()
        if (pcm.size <= maxSamples || maxSamples <= 0) return pcm
        val out = FloatArray(maxSamples)
        val step = pcm.size.toDouble() / maxSamples.toDouble()
        for (i in 0 until maxSamples) {
            val pos = i * step
            val index = pos.toInt().coerceAtMost(pcm.size - 1)
            val frac = (pos - index).toFloat()
            val next = pcm[minOf(index + 1, pcm.size - 1)]
            out[i] = pcm[index] * (1f - frac) + next * frac
        }
        return out
    }

    private fun writePcm16(file: File, pcm: FloatArray) {
        FileOutputStream(file).use { output ->
            val buffer = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (sample in pcm) {
                buffer.putShort(
                    (sample.coerceIn(-1f, 1f) * 32767f).toInt().toShort(),
                )
            }
            output.write(buffer.array())
        }
    }

    // ------------------------------------------------- tiếng gốc + trộn

    private fun decodeOriginalToRaw(
        context: Context,
        audioSource: File,
        workDir: File,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ): File {
        val raw = File(workDir, "original-16k.raw")
        FileOutputStream(raw).use { output ->
            MediaDecoder(context).decode(
                uri = Uri.fromFile(audioSource),
                isCancelled = isCancelled,
                onProgress = onProgress,
                onPcm = { pcm ->
                    val buffer = ByteBuffer.allocate(pcm.size * 2)
                        .order(ByteOrder.LITTLE_ENDIAN)
                    for (sample in pcm) {
                        buffer.putShort(
                            (sample.coerceIn(-1f, 1f) * 32767f).toInt().toShort(),
                        )
                    }
                    output.write(buffer.array())
                },
            )
        }
        return raw
    }

    /**
     * Sinh PCM timeline theo từng giây (không nạp cả video vào RAM),
     * trộn đoạn TTS + tiếng gốc ducking, mã hóa AAC vào [outputM4a].
     */
    private fun encodeTimelineToAac(
        prepared: List<PreparedSegment>,
        originalRaw: File?,
        durationSec: Double,
        outputM4a: File,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ) {
        val totalSamples = (durationSec * SAMPLE_RATE).toLong()
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1,
        ).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, AAC_BITRATE)
            setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC,
            )
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, SAMPLE_RATE * 2)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var audioTrack = -1
        val segmentFiles = prepared.map { RandomAccessFile(it.rawFile, "r") }
        val originalFile = originalRaw?.let { RandomAccessFile(it, "r") }
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val muxerInstance = MediaMuxer(
                outputM4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            )
            muxer = muxerInstance
            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var nextSample = 0L
            val chunkSamples = SAMPLE_RATE // 1 giây mỗi lượt
            while (!outputDone) {
                if (isCancelled()) throw MediaDecoder.CancelledException()
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                        if (inputBuffer == null || nextSample >= totalSamples) {
                            codec.queueInputBuffer(
                                inputIndex, 0, 0,
                                nextSample * 1_000_000L / SAMPLE_RATE,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            val count = minOf(
                                chunkSamples.toLong(), totalSamples - nextSample,
                            ).toInt()
                            val pcm = mixChunk(
                                prepared, segmentFiles, originalFile,
                                nextSample, count,
                            )
                            inputBuffer.clear()
                            inputBuffer.order(ByteOrder.nativeOrder())
                            for (sample in pcm) {
                                inputBuffer.putShort(
                                    (sample.coerceIn(-1f, 1f) * 32767f).toInt().toShort(),
                                )
                            }
                            codec.queueInputBuffer(
                                inputIndex, 0, count * 2,
                                nextSample * 1_000_000L / SAMPLE_RATE, 0,
                            )
                            nextSample += count
                            onProgress(
                                (nextSample.toFloat() / totalSamples.coerceAtLeast(1))
                                    .coerceIn(0f, 1f),
                            )
                        }
                    }
                }
                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        audioTrack = muxerInstance.addTrack(codec.outputFormat)
                        muxerInstance.start()
                        muxerStarted = true
                    }
                    outputIndex >= 0 -> {
                        val outputBuffer = codec.getOutputBuffer(outputIndex)
                        if (outputBuffer != null && bufferInfo.size > 0 && muxerStarted &&
                            bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                        ) {
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            muxerInstance.writeSampleData(audioTrack, outputBuffer, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }
            }
        } finally {
            segmentFiles.forEach { try { it.close() } catch (_: Exception) {} }
            try { originalFile?.close() } catch (_: Exception) {}
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
            if (muxerStarted) {
                try { muxer?.stop() } catch (_: Exception) {}
            }
            muxer?.release()
        }
    }

    /** Trộn một đoạn timeline [startSample, startSample+count). */
    private fun mixChunk(
        prepared: List<PreparedSegment>,
        segmentFiles: List<RandomAccessFile>,
        originalFile: RandomAccessFile?,
        startSample: Long,
        count: Int,
    ): FloatArray {
        val out = FloatArray(count)
        // Tiếng gốc nền: raw PCM16 16 kHz, đọc theo vị trí tương ứng.
        if (originalFile != null) {
            val origStart = startSample * 16_000L / SAMPLE_RATE
            val origCount = (count.toLong() * 16_000L / SAMPLE_RATE).toInt() + 2
            val bytes = ByteArray(origCount * 2)
            val read = try {
                originalFile.seek(origStart * 2)
                readFully(originalFile, bytes)
            } catch (_: Exception) {
                -1
            }
            if (read > 0) {
                val orig = AudioMath.pcm16ToFloat(bytes, 0, read)
                for (i in 0 until count) {
                    val pos = i.toDouble() * 16_000.0 / SAMPLE_RATE
                    val index = pos.toInt()
                    if (index < orig.size) {
                        out[i] += orig[index] * DUCK_GAIN
                    }
                }
            }
        }
        // Các đoạn TTS chồng lên khoảng này.
        for ((index, segment) in prepared.withIndex()) {
            val segStart = (segment.startSec * SAMPLE_RATE).toLong()
            val segEnd = segStart + segment.sampleCount
            val overlapStart = maxOf(startSample, segStart)
            val overlapEnd = minOf(startSample + count, segEnd)
            if (overlapEnd <= overlapStart) continue
            val overlapCount = (overlapEnd - overlapStart).toInt()
            val bytes = ByteArray(overlapCount * 2)
            val file = segmentFiles[index]
            val read = try {
                file.seek((overlapStart - segStart) * 2)
                readFully(file, bytes)
            } catch (_: Exception) {
                -1
            }
            if (read <= 0) continue
            val pcm = AudioMath.pcm16ToFloat(bytes, 0, read)
            val destOffset = (overlapStart - startSample).toInt()
            for (i in pcm.indices) {
                if (destOffset + i < count) out[destOffset + i] += pcm[i]
            }
        }
        return out
    }

    private fun readFully(file: RandomAccessFile, bytes: ByteArray): Int {
        var total = 0
        while (total < bytes.size) {
            val read = file.read(bytes, total, bytes.size - total)
            if (read < 0) break
            total += read
        }
        return if (total == 0) -1 else total
    }

    // ------------------------------------------------------------ mux

    private fun muxVideoAndAudio(
        videoFile: File,
        audioM4a: File,
        output: File,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioM4a.absolutePath)
            val videoTrackIn = findTrack(videoExtractor, "video/")
                ?: throw DubException("Video gốc không có luồng hình.")
            val audioTrackIn = findTrack(audioExtractor, "audio/")
                ?: throw DubException("Không tạo được luồng tiếng lồng.")
            videoExtractor.selectTrack(videoTrackIn)
            audioExtractor.selectTrack(audioTrackIn)

            val muxerInstance = MediaMuxer(
                output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            )
            muxer = muxerInstance
            val rotation = videoRotation(videoFile)
            if (rotation != 0) muxerInstance.setOrientationHint(rotation)
            val videoTrackOut = muxerInstance.addTrack(videoExtractor.getTrackFormat(videoTrackIn))
            val audioTrackOut = muxerInstance.addTrack(audioExtractor.getTrackFormat(audioTrackIn))
            muxerInstance.start()
            muxerStarted = true

            val durationUs = maxOf(
                trackDurationUs(videoExtractor, videoTrackIn),
                trackDurationUs(audioExtractor, audioTrackIn),
            ).coerceAtLeast(1)
            var buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var videoDone = false
            var audioDone = false
            while (!videoDone || !audioDone) {
                if (isCancelled()) throw MediaDecoder.CancelledException()
                val videoTime = if (videoDone) Long.MAX_VALUE
                else videoExtractor.sampleTime
                val audioTime = if (audioDone) Long.MAX_VALUE
                else audioExtractor.sampleTime
                if (videoTime == -1L && audioTime == -1L) break
                val useVideo = when {
                    videoDone || videoTime == -1L -> false
                    audioDone || audioTime == -1L -> true
                    else -> videoTime <= audioTime
                }
                val extractor = if (useVideo) videoExtractor else audioExtractor
                val sampleSize = extractor.sampleSize
                if (sampleSize < 0) {
                    if (useVideo) videoDone = true else audioDone = true
                    continue
                }
                if (sampleSize > buffer.capacity()) {
                    buffer = ByteBuffer.allocate(sampleSize.toInt())
                }
                buffer.clear()
                val read = extractor.readSampleData(buffer, 0)
                if (read < 0) {
                    if (useVideo) videoDone = true else audioDone = true
                    continue
                }
                info.set(
                    0, read,
                    extractor.sampleTime.coerceAtLeast(0),
                    if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    },
                )
                muxerInstance.writeSampleData(
                    if (useVideo) videoTrackOut else audioTrackOut, buffer, info,
                )
                onProgress(
                    (info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f),
                )
                if (!extractor.advance()) {
                    if (useVideo) videoDone = true else audioDone = true
                }
            }
        } finally {
            videoExtractor.release()
            audioExtractor.release()
            if (muxerStarted) {
                try { muxer?.stop() } catch (_: Exception) {}
            }
            muxer?.release()
        }
        if (!output.isFile || output.length() == 0L) {
            throw DubException("Đóng gói MP4 thất bại (file ra trống).")
        }
    }

    private fun findTrack(extractor: MediaExtractor, prefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i)
                .getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(prefix)) return i
        }
        return null
    }

    private fun trackDurationUs(extractor: MediaExtractor, track: Int): Long {
        val format = extractor.getTrackFormat(track)
        return if (format.containsKey(MediaFormat.KEY_DURATION)) {
            format.getLong(MediaFormat.KEY_DURATION)
        } else {
            0L
        }
    }

    private fun videoDurationSec(file: File): Double {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val millis = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION,
            )?.toLongOrNull() ?: 0L
            millis / 1000.0
        } catch (_: Exception) {
            0.0
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    private fun videoRotation(file: File): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION,
            )?.toIntOrNull() ?: 0
        } catch (_: Exception) {
            0
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    // -------------------------------------------------------- xuất file

    /**
     * Lưu file vào Downloads/NgheRaChu qua MediaStore (Android 10+).
     * Máy cũ hơn: thư mục Downloads riêng của app. Trả tên file đã lưu.
     */
    fun saveToDownloads(
        context: Context,
        source: File,
        displayName: String,
        mimeType: String,
    ): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/NgheRaChu",
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw DubException("Không tạo được file trong Downloads/NgheRaChu.")
            try {
                resolver.openOutputStream(uri)?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: throw DubException("Không ghi được file vào Downloads/NgheRaChu.")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                throw e
            }
            return displayName
        }
        val dir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "NgheRaChu",
        ).apply { mkdirs() }
        val target = File(dir, displayName)
        source.inputStream().use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output) }
        }
        return displayName
    }
}
