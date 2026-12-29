package com.basoncao.ngherachu

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import java.util.concurrent.atomic.AtomicBoolean

/** Trạng thái một lượt xử lý file, dùng chung giữa service và giao diện. */
sealed class JobState {
    data object Idle : JobState()
    data class Running(
        val fileName: String,
        val stage: String,
        val progress: Float,  // 0..1, -1 = chưa rõ
    ) : JobState()

    data class Done(val transcript: Transcript) : JobState()
    data class Error(val message: String) : JobState()
    data object Cancelled : JobState()
}

object JobManager {
    @Volatile
    var state: JobState = JobState.Idle
        private set

    val cancelRequested = AtomicBoolean(false)

    private val listeners = mutableSetOf<(JobState) -> Unit>()

    @Synchronized
    fun addListener(listener: (JobState) -> Unit) {
        listeners += listener
        listener(state)
    }

    @Synchronized
    fun removeListener(listener: (JobState) -> Unit) {
        listeners -= listener
    }

    fun update(newState: JobState) {
        state = newState
        val snapshot: List<(JobState) -> Unit>
        synchronized(this) { snapshot = listeners.toList() }
        snapshot.forEach { it(newState) }
    }

    val isRunning: Boolean get() = state is JobState.Running
}

/**
 * Foreground service xử lý file dài: giải mã luồng tiếng, nhận diện ngôn ngữ
 * nếu chọn Tự động, đẩy PCM vào TinyASR, lưu lịch sử khi xong.
 */
class TranscribeService : Service() {

    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                JobManager.cancelRequested.set(true)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (JobManager.isRunning) return START_NOT_STICKY
                val uriString = intent.getStringExtra(EXTRA_URI) ?: run {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val fileName = intent.getStringExtra(EXTRA_NAME) ?: "File đã chọn"
                val langChoice = LangChoice.fromCode(intent.getStringExtra(EXTRA_LANG))
                val beam = intent.getIntExtra(EXTRA_BEAM, 0)
                val sourceUrl = intent.getStringExtra(EXTRA_SOURCE_URL)
                val downloadUrl = intent.getStringExtra(EXTRA_DOWNLOAD_URL)
                val linkPreview = if (sourceUrl != null && downloadUrl != null) {
                    LinkPreview(
                        sourceUrl = sourceUrl,
                        title = fileName,
                        uploader = intent.getStringExtra(EXTRA_UPLOADER) ?: "",
                        durationSec = intent.getLongExtra(EXTRA_DURATION, -1),
                        thumbnailUrl = null,
                        downloadUrl = downloadUrl,
                        fileExtension = intent.getStringExtra(EXTRA_EXTENSION) ?: "m4a",
                        serviceLabel = intent.getStringExtra(EXTRA_SERVICE) ?: "Link",
                        formatLabel = intent.getStringExtra(EXTRA_FORMAT) ?: "",
                        sizeBytes = intent.getLongExtra(EXTRA_SIZE, -1),
                    )
                } else {
                    null
                }
                JobManager.cancelRequested.set(false)
                startForegroundCompat(fileName, "Đang chuẩn bị…", -1)
                worker = Thread {
                    runJob(Uri.parse(uriString), fileName, langChoice, beam, linkPreview)
                }.apply {
                    name = "ngherachu-transcribe"
                    start()
                }
                return START_NOT_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        JobManager.cancelRequested.set(true)
        super.onDestroy()
    }

    private fun runJob(
        initialUri: Uri,
        fileName: String,
        langChoice: LangChoice,
        beam: Int,
        linkPreview: LinkPreview?,
    ) {
        var uri = initialUri
        var tempFile: java.io.File? = null
        var sessionToClose: NativeEngine.FileSession? = null
        fun stage(stageText: String, progress: Float) {
            JobManager.update(JobState.Running(fileName, stageText, progress))
            updateNotification(fileName, stageText, progress)
        }
        try {
            if (linkPreview != null) {
                stage("Đang tải nội dung từ ${linkPreview.serviceLabel}…", 0f)
                tempFile = LinkResolver.downloadToCache(
                    applicationContext,
                    linkPreview,
                    isCancelled = { JobManager.cancelRequested.get() },
                    onProgress = { progress ->
                        stage(
                            "Đang tải nội dung từ ${linkPreview.serviceLabel}…",
                            progress * 0.3f,
                        )
                    },
                )
                uri = Uri.fromFile(tempFile)
            }
            stage("Đang chuẩn bị model…", -1f)
            val files = NativeEngine.prepareModels(applicationContext) { text ->
                stage(text, -1f)
            }
            if (JobManager.cancelRequested.get()) throw MediaDecoder.CancelledException()

            val words = mutableListOf<Word>()
            var session: NativeEngine.FileSession? = null
            var usedLang: String? = if (langChoice == LangChoice.AUTO) null else langChoice.code
            var totalSamples = 0L

            // Tự động: đệm tối đa 12 giây đầu để tinylid nhận diện Anh/Việt,
            // rồi mới mở lượt nhận dạng bằng model tương ứng.
            val headBuffer = ArrayList<Float>()
            val headTargetSamples = 12 * 16_000
            var headFlushed = usedLang != null

            fun openSession(lang: String) {
                usedLang = lang
                session = NativeEngine.openFileSession(files, lang, beam = beam)
                sessionToClose = session
            }
            fun flushHead() {
                if (headFlushed) return
                headFlushed = true
                stage("Đang nhận diện ngôn ngữ…", 0.02f)
                val pcm = FloatArray(headBuffer.size) { headBuffer[it] }
                headBuffer.clear()
                val detected = NativeEngine.detectLanguage(files, pcm) ?: "vi"
                openSession(detected)
                if (pcm.isNotEmpty()) {
                    words += session!!.push(pcm)
                }
            }

            if (usedLang != null) openSession(usedLang!!)
            stage("Đang chuyển thành chữ…", 0f)

            val decoder = MediaDecoder(applicationContext)
            val info = try {
                decoder.decode(
                    uri = uri,
                    isCancelled = { JobManager.cancelRequested.get() },
                    onProgress = { progress ->
                        val base = if (linkPreview != null) 0.3f else 0f
                        stage(
                            "Đang chuyển thành chữ…",
                            base + progress * (0.97f - base),
                        )
                    },
                    onPcm = { pcm ->
                        totalSamples += pcm.size
                        val active = session
                        if (active != null) {
                            words += active.push(pcm)
                        } else {
                            for (sample in pcm) headBuffer.add(sample)
                            if (headBuffer.size >= headTargetSamples) flushHead()
                        }
                    },
                )
            } finally {
                // session đóng ở dưới sau khi finish
            }
            if (!headFlushed) flushHead()
            val active = session
                ?: throw IllegalStateException("Không mở được lượt nhận dạng.")
            stage("Đang hoàn thiện văn bản…", 0.98f)
            words += active.finish()
            active.close()
            session = null
            sessionToClose = null

            val durationSec = if (info.durationSec > 0) {
                info.durationSec
            } else {
                totalSamples / 16_000.0
            }
            val segments = SegmentGrouper.group(words)
            if (segments.isEmpty()) {
                JobManager.update(
                    JobState.Error(
                        "Không nghe thấy lời nói rõ trong file này. " +
                            "Hãy kiểm tra lại tiếng trong file, hoặc chọn đúng ngôn ngữ " +
                            "(Tiếng Việt / English) rồi thử lại.",
                    ),
                )
                return
            }
            val store = TranscriptStore(applicationContext)
            val transcript = Transcript(
                id = store.newId(),
                title = fileName,
                createdAtMillis = System.currentTimeMillis(),
                langCode = usedLang ?: "vi",
                sourceType = if (linkPreview != null) "link" else "file",
                durationSec = durationSec,
                segments = segments,
                sourceUrl = linkPreview?.sourceUrl,
                sourceUri = if (linkPreview == null) initialUri.toString() else null,
            )
            store.save(transcript)
            JobManager.update(JobState.Done(transcript))
        } catch (e: MediaDecoder.CancelledException) {
            JobManager.update(JobState.Cancelled)
        } catch (e: LinkResolver.LinkException) {
            JobManager.update(JobState.Error(e.message ?: "Không lấy được nội dung từ link."))
        } catch (e: MediaDecoder.DecodeException) {
            JobManager.update(JobState.Error(e.message ?: "Không giải mã được file."))
        } catch (e: Exception) {
            JobManager.update(
                JobState.Error(
                    "Xử lý file thất bại: ${e.message ?: e.javaClass.simpleName}. " +
                        "Hãy thử lại; nếu vẫn lỗi, thử file ngắn hơn hoặc định dạng MP4/M4A/MP3.",
                ),
            )
        } finally {
            try {
                sessionToClose?.close()
            } catch (_: Exception) {
            }
            if (tempFile != null && !AppSettings.keepTempLinkFile(applicationContext)) {
                tempFile.delete()
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startForegroundCompat(fileName: String, stage: String, progressPercent: Int) {
        ensureChannel()
        val notification = buildNotification(fileName, stage, progressPercent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private var lastNotificationPercent = -2

    private fun updateNotification(fileName: String, stage: String, progress: Float) {
        val percent = if (progress < 0f) -1 else (progress * 100).toInt()
        if (percent == lastNotificationPercent) return
        lastNotificationPercent = percent
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(fileName, stage, percent))
    }

    private fun buildNotification(fileName: String, stage: String, progressPercent: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, TranscribeService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("NgheRaChữ đang xử lý")
            .setContentText("$fileName · $stage")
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
                    CHANNEL_ID,
                    "Xử lý file",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Tiến độ chuyển video/audio thành chữ"
                },
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "transcribe"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_START = "com.basoncao.ngherachu.START"
        private const val ACTION_CANCEL = "com.basoncao.ngherachu.CANCEL"
        private const val EXTRA_URI = "uri"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_LANG = "lang"
        private const val EXTRA_BEAM = "beam"
        private const val EXTRA_SOURCE_URL = "source_url"
        private const val EXTRA_DOWNLOAD_URL = "download_url"
        private const val EXTRA_UPLOADER = "uploader"
        private const val EXTRA_DURATION = "duration"
        private const val EXTRA_EXTENSION = "extension"
        private const val EXTRA_SERVICE = "service"
        private const val EXTRA_FORMAT = "format"
        private const val EXTRA_SIZE = "size"

        fun start(context: Context, uri: Uri, fileName: String, langChoice: LangChoice) {
            val intent = Intent(context, TranscribeService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_URI, uri.toString())
                .putExtra(EXTRA_NAME, fileName)
                .putExtra(EXTRA_LANG, langChoice.code)
                .putExtra(EXTRA_BEAM, AppSettings.beam(context))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startForegroundService(intent)
        }

        fun startLink(context: Context, preview: LinkPreview, langChoice: LangChoice) {
            val intent = Intent(context, TranscribeService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_URI, preview.sourceUrl)
                .putExtra(EXTRA_NAME, preview.title)
                .putExtra(EXTRA_LANG, langChoice.code)
                .putExtra(EXTRA_BEAM, AppSettings.beam(context))
                .putExtra(EXTRA_SOURCE_URL, preview.sourceUrl)
                .putExtra(EXTRA_DOWNLOAD_URL, preview.downloadUrl)
                .putExtra(EXTRA_UPLOADER, preview.uploader)
                .putExtra(EXTRA_DURATION, preview.durationSec)
                .putExtra(EXTRA_EXTENSION, preview.fileExtension)
                .putExtra(EXTRA_SERVICE, preview.serviceLabel)
                .putExtra(EXTRA_FORMAT, preview.formatLabel)
                .putExtra(EXTRA_SIZE, preview.sizeBytes)
            context.startForegroundService(intent)
        }

        fun cancel(context: Context) {
            JobManager.cancelRequested.set(true)
            try {
                context.startService(
                    Intent(context, TranscribeService::class.java).setAction(ACTION_CANCEL),
                )
            } catch (_: Exception) {
                // Service có thể đã dừng; cờ hủy ở trên là đủ.
            }
        }
    }
}
