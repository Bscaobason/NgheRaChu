package com.basoncao.ngherachu

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ghi trực tiếp bằng micro 16 kHz và hiện chữ dần.
 *
 * Cách làm (bản đầu, ưu tiên chắc chắn): âm thanh được chia thành các đoạn
 * tối đa ~60 giây, cắt ở khoảng lặng. Trong lúc ghi, cứ vài giây app chạy
 * nhận dạng nhanh (beam=1) trên đoạn hiện tại để hiện bản nháp (partial);
 * khi đoạn kết thúc thì chạy bản chính xác (beam=0) và chốt (committed).
 * Chỉ dùng file API đã kiểm chứng của TinyASR, không phụ thuộc session API.
 *
 * Ngôn ngữ Tự động: đệm vài giây đầu, dùng tinylid nhận diện Anh/Việt một
 * lần cho cả bản ghi; không nhận diện được thì mặc định tiếng Việt.
 */
class LiveRecorder(
    private val context: Context,
    private val langChoice: LangChoice,
    initialListener: Listener,
    private val finalBeam: Int = 0,
) {
    interface Listener {
        fun onStage(stage: String)
        fun onLevel(rms: Float, elapsedSec: Double)
        fun onPartial(committed: List<Segment>, partial: List<Segment>)
        fun onFinished(transcript: Transcript?)
        fun onError(message: String)
    }

    // Giao diện có thể bị tạo lại (đổi chế độ tối/ngôn ngữ hệ thống) trong
    // lúc đang ghi: listener gắn lại được qua rebind(), và mọi sự kiện đều
    // được ghi nhớ để giao diện mới bắt kịp ngay trạng thái hiện tại.
    @Volatile
    private var delegate: Listener = initialListener
    @Volatile
    private var lastStage: String = ""
    @Volatile
    private var lastLevel: Float = 0f
    @Volatile
    private var lastElapsedSec: Double = 0.0
    @Volatile
    private var committedSnapshot: List<Segment> = emptyList()
    @Volatile
    private var partialSnapshot: List<Segment> = emptyList()
    @Volatile
    private var finishedTranscript: Transcript? = null
    @Volatile
    private var finished: Boolean = false
    @Volatile
    private var errorMessage: String? = null

    private val listener: Listener = object : Listener {
        override fun onStage(stage: String) {
            lastStage = stage
            delegate.onStage(stage)
        }

        override fun onLevel(rms: Float, elapsedSec: Double) {
            lastLevel = rms
            lastElapsedSec = elapsedSec
            delegate.onLevel(rms, elapsedSec)
        }

        override fun onPartial(committed: List<Segment>, partial: List<Segment>) {
            committedSnapshot = committed
            partialSnapshot = partial
            delegate.onPartial(committed, partial)
        }

        override fun onFinished(transcript: Transcript?) {
            finishedTranscript = transcript
            finished = true
            delegate.onFinished(transcript)
        }

        override fun onError(message: String) {
            errorMessage = message
            delegate.onError(message)
        }
    }

    /** Gắn giao diện mới (sau khi Activity tạo lại) và phát lại trạng thái. */
    fun rebind(newListener: Listener) {
        delegate = newListener
        if (lastStage.isNotEmpty()) newListener.onStage(lastStage)
        if (lastElapsedSec > 0.0) newListener.onLevel(lastLevel, lastElapsedSec)
        if (committedSnapshot.isNotEmpty() || partialSnapshot.isNotEmpty()) {
            newListener.onPartial(committedSnapshot, partialSnapshot)
        }
        val error = errorMessage
        when {
            error != null -> newListener.onError(error)
            finished -> newListener.onFinished(finishedTranscript)
        }
    }

    private val running = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ngherachu-live-asr")
    }
    private var recordThread: Thread? = null

    val isRunning: Boolean get() = running.get()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        stopRequested.set(false)
        lastStage = ""
        lastLevel = 0f
        lastElapsedSec = 0.0
        committedSnapshot = emptyList()
        partialSnapshot = emptyList()
        finishedTranscript = null
        finished = false
        errorMessage = null
        recordThread = Thread({ runLoop() }, "ngherachu-live-mic").apply { start() }
    }

    fun stop() {
        stopRequested.set(true)
    }

    @SuppressLint("MissingPermission")  // MainActivity xin quyền RECORD_AUDIO trước
    private fun runLoop() {
        var audioRecord: AudioRecord? = null
        try {
            listener.onStage("Đang chuẩn bị model…")
            val files = NativeEngine.prepareModels(context) { listener.onStage(it) }

            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) {
                listener.onError("Máy không hỗ trợ ghi âm 16 kHz mono.")
                return
            }
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, SAMPLE_RATE),  // ~0,5 giây đệm
            )
            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                listener.onError("Không mở được micro. Hãy kiểm tra quyền micro của app.")
                return
            }
            audioRecord.startRecording()
            listener.onStage(
                if (langChoice == LangChoice.AUTO) {
                    "Đang nghe… (tự nhận diện Anh/Việt)"
                } else {
                    "Đang nghe… (${langChoice.label})"
                },
            )

            var usedLang: String? = if (langChoice == LangChoice.AUTO) null else langChoice.code
            val committed = mutableListOf<Segment>()
            var chunk = ArrayList<Float>()          // PCM đoạn hiện tại
            var chunkStartSec = 0.0
            var totalSamples = 0L
            var silenceSamples = 0L
            var lastPartialAtSamples = 0L
            var partialInFlight = false
            val startedAt = System.currentTimeMillis()

            fun chunkPcm(): FloatArray = FloatArray(chunk.size) { chunk[it] }

            fun finalizeChunk() {
                if (chunk.isEmpty()) return
                val lang = usedLang ?: "vi"
                val pcm = chunkPcm()
                val offset = chunkStartSec
                chunk = ArrayList()
                chunkStartSec = totalSamples / SAMPLE_RATE.toDouble()
                silenceSamples = 0
                lastPartialAtSamples = totalSamples
                worker.execute {
                    try {
                        val words = NativeEngine.transcribeBuffer(files, lang, pcm, beam = finalBeam)
                        synchronized(committed) {
                            committed += SegmentGrouper.group(words, offset)
                            listener.onPartial(committed.toList(), emptyList())
                        }
                    } catch (e: Exception) {
                        listener.onError("Nhận dạng đoạn ghi thất bại: ${e.message}")
                    }
                }
            }

            val readBuffer = ShortArray(SAMPLE_RATE / 10)  // 100 ms
            while (!stopRequested.get()) {
                val read = audioRecord.read(readBuffer, 0, readBuffer.size)
                if (read < 0) {
                    listener.onError("Lỗi đọc micro (mã $read).")
                    break
                }
                if (read == 0) continue
                val pcm = FloatArray(read) { readBuffer[it] / 32768f }
                totalSamples += read
                for (sample in pcm) chunk.add(sample)

                val level = AudioMath.rms(pcm)
                if (level < SILENCE_RMS) {
                    silenceSamples += read
                } else {
                    silenceSamples = 0
                }
                val elapsed = (System.currentTimeMillis() - startedAt) / 1000.0
                listener.onLevel(level, elapsed)

                // Tự động: đủ ~6 giây đầu (hoặc 12 giây bất kể) thì nhận diện.
                if (usedLang == null &&
                    (chunk.size >= 6 * SAMPLE_RATE && silenceSamples > 0 ||
                        chunk.size >= 12 * SAMPLE_RATE)
                ) {
                    val head = chunkPcm()
                    usedLang = NativeEngine.detectLanguage(files, head) ?: "vi"
                    listener.onStage(
                        "Đang nghe… (${if (usedLang == "en") "English" else "Tiếng Việt"})",
                    )
                }

                val chunkSec = chunk.size / SAMPLE_RATE.toDouble()
                val silenceSec = silenceSamples / SAMPLE_RATE.toDouble()
                if ((chunkSec >= MIN_CHUNK_SEC && silenceSec >= SILENCE_CUT_SEC) ||
                    chunkSec >= MAX_CHUNK_SEC
                ) {
                    if (usedLang == null) {
                        usedLang = NativeEngine.detectLanguage(files, chunkPcm()) ?: "vi"
                    }
                    finalizeChunk()
                    continue
                }

                // Bản nháp: mỗi ~4 giây chạy nhận dạng nhanh trên đoạn hiện tại.
                val lang = usedLang
                if (lang != null && !partialInFlight &&
                    chunk.size >= 3 * SAMPLE_RATE &&
                    totalSamples - lastPartialAtSamples >= PARTIAL_EVERY_SAMPLES
                ) {
                    lastPartialAtSamples = totalSamples
                    partialInFlight = true
                    val snapshot = chunkPcm()
                    val offset = chunkStartSec
                    worker.execute {
                        try {
                            val words = NativeEngine.transcribeBuffer(files, lang, snapshot, beam = 1)
                            val partial = SegmentGrouper.group(words, offset)
                            synchronized(committed) {
                                listener.onPartial(committed.toList(), partial)
                            }
                        } catch (_: Exception) {
                            // Bản nháp lỗi thì bỏ qua, bản chốt vẫn chạy khi cắt đoạn.
                        } finally {
                            partialInFlight = false
                        }
                    }
                }
            }

            // Dừng ghi: chốt đoạn cuối rồi lưu lịch sử.
            try {
                audioRecord.stop()
            } catch (_: Exception) {
            }
            if (usedLang == null && chunk.isNotEmpty()) {
                usedLang = NativeEngine.detectLanguage(files, chunkPcm()) ?: "vi"
            }
            listener.onStage("Đang hoàn thiện văn bản…")
            finalizeChunk()
            worker.shutdown()
            worker.awaitTermination(120, java.util.concurrent.TimeUnit.SECONDS)

            val segments = synchronized(committed) { committed.toList() }
            if (segments.isEmpty()) {
                listener.onFinished(null)
                return
            }
            val store = TranscriptStore(context)
            val transcript = Transcript(
                id = store.newId(),
                title = "Ghi trực tiếp " +
                    java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale("vi", "VN"))
                        .format(java.util.Date(startedAt)),
                createdAtMillis = startedAt,
                langCode = usedLang ?: "vi",
                sourceType = "live",
                durationSec = totalSamples / SAMPLE_RATE.toDouble(),
                segments = segments,
            )
            store.save(transcript)
            listener.onFinished(transcript)
        } catch (e: SecurityException) {
            listener.onError("App chưa có quyền dùng micro. Hãy cấp quyền rồi thử lại.")
        } catch (e: Exception) {
            listener.onError("Ghi trực tiếp thất bại: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            try {
                audioRecord?.release()
            } catch (_: Exception) {
            }
            running.set(false)
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val SILENCE_RMS = 0.012f
        private const val SILENCE_CUT_SEC = 0.9
        private const val MIN_CHUNK_SEC = 15.0
        private const val MAX_CHUNK_SEC = 60.0
        private const val PARTIAL_EVERY_SAMPLES = 4L * SAMPLE_RATE
    }
}

/**
 * Phiên ghi trực tiếp đang chạy, giữ ngoài Activity: gập/mở máy không tạo
 * lại Activity (đã khai báo configChanges), còn khi Activity bị tạo lại vì
 * lý do khác thì phiên ghi vẫn sống và giao diện mới gắn lại qua
 * [LiveRecorder.rebind]. Chỉ dừng ghi khi người dùng bấm Dừng hoặc đóng hẳn
 * app (Activity isFinishing).
 */
object LiveSession {
    @Volatile
    var recorder: LiveRecorder? = null
}
