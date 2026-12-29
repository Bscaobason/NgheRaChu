package com.basoncao.ngherachu

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes as AndroidAudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Xem trực tiếp trong app: phát video từ link (YouTube...) hoặc file
 * local, phụ đề đè lên hình theo mốc đoạn, tiếng lồng tổng hợp theo
 * đoạn và phát đồng bộ — không cần ghép/xuất MP4 mới xem được.
 * Cần nhận dạng (và dịch, nếu muốn tiếng lồng) xong trước; xem link
 * cần mạng. Gập/mở máy giữ vị trí + trạng thái phát.
 */
class PlayerActivity : Activity() {

    private lateinit var transcript: Transcript
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var cueMain: TextView
    private lateinit var cueSub: TextView
    private lateinit var statusText: TextView
    private lateinit var audioButton: Button
    private lateinit var subtitleButton: Button
    private lateinit var speedButton: Button

    private var audioMode = WatchAudioMode.ORIGINAL
    private var subtitleMode = WatchSubtitleMode.BILINGUAL
    private var speed = 1f
    private var retriedStream = false
    private var resumePositionMs = 0L
    private var resumePlay = true

    private val handler = Handler(Looper.getMainLooper())
    private val startedDub = mutableSetOf<Int>()
    private var dubPlayer: MediaPlayer? = null
    private var dubPlayingIndex = -1
    private val prepareExecutor = Executors.newSingleThreadExecutor()
    private val preparing = AtomicBoolean(false)
    @Volatile
    private var dubReady = false
    @Volatile
    private var dubFailed = false
    @Volatile
    private var destroyed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_ID)
        val loaded = id?.let { TranscriptStore(this).get(it) }
        if (loaded == null) {
            Toast.makeText(this, "Không tìm thấy bản ghi để xem.", Toast.LENGTH_LONG)
                .show()
            finish()
            return
        }
        transcript = loaded
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        audioMode = if (transcript.hasTranslation) {
            WatchAudioMode.DUBBED
        } else {
            WatchAudioMode.ORIGINAL
        }
        subtitleMode = if (transcript.hasTranslation) {
            WatchSubtitleMode.BILINGUAL
        } else {
            WatchSubtitleMode.ORIGINAL
        }
        if (savedInstanceState != null) {
            resumePositionMs = savedInstanceState.getLong(KEY_POSITION, 0L)
            resumePlay = savedInstanceState.getBoolean(KEY_PLAY, true)
            audioMode = WatchAudioMode.entries.getOrElse(
                savedInstanceState.getInt(KEY_AUDIO, audioMode.ordinal),
            ) { audioMode }
            subtitleMode = WatchSubtitleMode.entries.getOrElse(
                savedInstanceState.getInt(KEY_SUBTITLE, subtitleMode.ordinal),
            ) { subtitleMode }
            speed = savedInstanceState.getFloat(KEY_SPEED, 1f)
        }
        buildUi()
        hideSystemBars()
        loadMedia()
        handler.post(tick)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playerView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            useController = true
            setShowNextButton(false)
            setShowPreviousButton(false)
        }
        root.addView(playerView)

        val cueBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ).apply {
                bottomMargin = dp(96)
                marginStart = dp(24)
                marginEnd = dp(24)
            }
        }
        fun cueView(size: Float, color: Int) = TextView(this).apply {
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.argb(178, 0, 0, 0))
            }
            visibility = View.GONE
        }
        cueMain = cueView(19f, Color.WHITE)
        cueSub = cueView(15f, Color.rgb(165, 243, 252)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(5) }
        }
        cueBox.addView(cueMain)
        cueBox.addView(cueSub)
        root.addView(cueBox)

        statusText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.argb(160, 8, 47, 73))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            ).apply { topMargin = dp(14) }
            text = "Đang lấy luồng phát…"
        }
        root.addView(statusText)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END,
            ).apply {
                topMargin = dp(12)
                marginEnd = dp(12)
            }
        }
        fun controlButton(onClick: () -> Unit) = Button(this).apply {
            isAllCaps = false
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.argb(170, 15, 23, 42))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(8) }
            setOnClickListener { onClick() }
        }
        audioButton = controlButton {
            if (!transcript.hasTranslation) {
                Toast.makeText(
                    this,
                    "Chưa có bản dịch nên chưa có tiếng lồng. Hãy dịch trước rồi xem lại.",
                    Toast.LENGTH_LONG,
                ).show()
                return@controlButton
            }
            audioMode = audioMode.next()
            dubFailed = false
            stopDub()
            startedDub.clear()
            applyAudioMode()
            refreshButtons()
            if (audioMode.playsDub) prepareDubAhead()
        }
        subtitleButton = controlButton {
            subtitleMode = subtitleMode.next(transcript.hasTranslation)
            refreshButtons()
            updateCue()
        }
        speedButton = controlButton {
            val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
            speed = speeds[(speeds.indexOf(speed) + 1).mod(speeds.size)]
            player?.playbackParameters = PlaybackParameters(speed)
            refreshButtons()
        }
        val backButton = controlButton { finish() }.apply { text = "Đóng" }
        controls.addView(audioButton)
        controls.addView(subtitleButton)
        controls.addView(speedButton)
        controls.addView(backButton)
        root.addView(controls)
        setContentView(root)
        refreshButtons()
    }

    private fun refreshButtons() {
        audioButton.text = audioMode.label
        subtitleButton.text = "Phụ đề: ${subtitleMode.label}"
        speedButton.text = "${speed}×"
    }

    private fun hideSystemBars() {
        window.insetsController?.let { controller ->
            controller.hide(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars(),
            )
            controller.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun loadMedia() {
        val sourceUrl = transcript.sourceUrl
        val sourceUri = transcript.sourceUri
        when {
            !sourceUrl.isNullOrBlank() -> {
                Thread {
                    try {
                        val streams = LinkResolver.resolvePlayback(
                            this,
                            sourceUrl,
                            AppSettings.dubVideoQuality(this),
                        )
                        runOnUiThread {
                            if (!destroyed) startPlayer(streams)
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            if (!destroyed) {
                                statusText.text =
                                    "Không lấy được luồng phát: ${e.message}"
                            }
                        }
                    }
                }.start()
            }
            !sourceUri.isNullOrBlank() -> startPlayer(
                PlaybackStreams(sourceUri, null, transcript.title),
            )
            else -> statusText.text =
                "Bản ghi này không còn link/file gốc để xem trực tiếp."
        }
    }

    private fun startPlayer(streams: PlaybackStreams) {
        val exo = player ?: ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            .build().also { created ->
            player = created
            playerView.player = created
            created.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    onPlaybackError(error)
                }

                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                        stopDub()
                        startedDub.clear()
                        if (audioMode.playsDub) prepareDubAhead()
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (!isPlaying) stopDub() else startedDub.clear()
                }

                override fun onTracksChanged(
                    tracks: androidx.media3.common.Tracks,
                ) {
                    val audioTracks = tracks.groups.count {
                        it.type == C.TRACK_TYPE_AUDIO
                    }
                    VoiceErrorLog.log(
                        this@PlayerActivity,
                        "Xem trực tiếp: trình phát có $audioTracks " +
                            "track tiếng, chế độ ${audioMode.label}, " +
                            "âm lượng gốc ${created.volume}.",
                    )
                    if (audioTracks == 0 &&
                        audioMode == WatchAudioMode.ORIGINAL
                    ) {
                        statusText.text =
                            "Luồng phát không có tiếng gốc. Hãy đóng " +
                                "rồi mở lại, hoặc tạo video MP4 để xem."
                    }
                }
            })
        }
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36",
            )
            .setAllowCrossProtocolRedirects(true)
        val sourceFactory = ProgressiveMediaSource.Factory(httpFactory)
        val videoSource = sourceFactory.createMediaSource(
            MediaItem.fromUri(streams.videoUrl),
        )
        val mediaSource = if (streams.audioUrl != null) {
            MergingMediaSource(
                videoSource,
                sourceFactory.createMediaSource(
                    MediaItem.fromUri(streams.audioUrl),
                ),
            )
        } else {
            videoSource
        }
        VoiceErrorLog.log(
            this,
            "Xem trực tiếp: luồng hình ${streams.videoHeight}p, " +
                if (streams.audioUrl != null) {
                    "có luồng tiếng riêng."
                } else {
                    "tiếng nằm trong luồng hình."
                },
        )
        exo.setMediaSource(mediaSource)
        exo.playbackParameters = PlaybackParameters(speed)
        if (resumePositionMs > 0) exo.seekTo(resumePositionMs)
        exo.prepare()
        exo.playWhenReady = resumePlay
        applyAudioMode()
        statusText.text = if (streams.videoHeight > 0) {
            "${streams.title} · ${streams.videoHeight}p"
        } else {
            streams.title
        }
        if (audioMode.playsDub) prepareDubAhead()
    }

    private fun onPlaybackError(error: PlaybackException) {
        val sourceUrl = transcript.sourceUrl
        if (!retriedStream && !sourceUrl.isNullOrBlank()) {
            // Luồng YouTube hết hạn/403: lấy lại luồng mới một lần.
            retriedStream = true
            resumePositionMs = player?.currentPosition ?: resumePositionMs
            statusText.text = "Luồng phát hết hạn, đang lấy lại…"
            loadMedia()
        } else {
            statusText.text =
                "Không phát được video (${error.errorCodeName}). " +
                    "Hãy kiểm tra mạng rồi mở lại, hoặc tạo video MP4 để xem."
        }
    }

    private fun applyAudioMode() {
        // Tiếng lồng chưa sẵn sàng/đang lỗi thì giữ tiếng gốc, không
        // bao giờ để trình phát im lặng hoàn toàn.
        // Chỉ tắt tiếng gốc khi đoạn hiện tại đã có tiếng lồng sẵn
        // hoặc đang phát; đoạn chưa kịp tổng hợp thì nghe tiếng gốc.
        val index = PlayerLogic.cueIndexAt(transcript.segments, positionSec())
        val currentReady = dubPlayingIndex >= 0 ||
            (index >= 0 && dubFile(index).let { it.isFile && it.length() > 0 })
        player?.volume = PlayerLogic.effectiveOriginalVolume(
            audioMode,
            currentReady && !dubFailed,
        )
    }

    /** Tiếng lồng lỗi: báo rõ và tự bật tiếng gốc. */
    private fun onDubError(message: String) {
        dubFailed = true
        dubReady = false
        VoiceErrorLog.log(this, "Xem trực tiếp, tiếng lồng lỗi: $message")
        runOnUiThread {
            if (destroyed) return@runOnUiThread
            stopDub()
            if (audioMode.playsDub) {
                audioMode = WatchAudioMode.ORIGINAL
                refreshButtons()
            }
            applyAudioMode()
            statusText.text =
                "Tiếng lồng lỗi ($message). Đã tự bật tiếng gốc."
            Toast.makeText(
                this,
                "Tiếng lồng lỗi, đã tự bật tiếng gốc.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (destroyed) return
            updateCue()
            maybeStartDub()
            applyAudioMode()
            handler.postDelayed(this, 200)
        }
    }

    private fun positionSec(): Double =
        (player?.currentPosition ?: 0L) / 1000.0

    private fun updateCue() {
        val index = PlayerLogic.cueIndexAt(transcript.segments, positionSec())
        val segment = transcript.segments.getOrNull(index)
        val (main, sub) = PlayerLogic.cueLines(segment, subtitleMode)
        cueMain.text = main
        cueMain.visibility = if (main.isEmpty()) View.GONE else View.VISIBLE
        cueSub.text = sub
        cueSub.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
    }

    // ------------------------------------------------------ tiếng lồng

    private fun voiceKey(): String {
        val lang = transcript.translatedLangCode ?: transcript.targetLangCode
        val source = AppSettings.voiceSource(this, lang)
        val name = if (source == VoiceSource.PIPER) {
            AppSettings.piperVoice(this, lang).id
        } else {
            AppSettings.systemVoiceName(this, lang) ?: "default"
        }
        return "${source.code}-$name".replace(Regex("[^A-Za-z0-9._-]"), "_")
    }

    private fun dubCacheDir(): File {
        val lang = transcript.translatedLangCode ?: transcript.targetLangCode
        return File(
            cacheDir,
            "watch-dub/${transcript.id}-$lang-${voiceKey()}",
        ).apply { mkdirs() }
    }

    private fun dubFile(index: Int): File {
        val text = transcript.segments[index].translatedText.orEmpty()
        return File(dubCacheDir(), "seg-$index-${text.hashCode()}.wav")
    }

    /** Tổng hợp trước các đoạn từ vị trí hiện tại, không chặn hình. */
    private fun prepareDubAhead() {
        if (!transcript.hasTranslation || dubFailed) return
        if (!preparing.compareAndSet(false, true)) return
        val order = PlayerLogic.prepareOrder(
            transcript.segments, positionSec(),
        )
        val lang = transcript.translatedLangCode ?: transcript.targetLangCode
        VoiceErrorLog.log(
            this,
            "Xem trực tiếp: bắt đầu chuẩn bị tiếng lồng " +
                "(${order.size} đoạn, giọng " +
                "${AppSettings.voiceSource(this, lang).code}).",
        )
        runOnUiThread {
            if (!destroyed && audioMode.playsDub && !dubReady) {
                statusText.text =
                    "Đang chuẩn bị tiếng lồng… (đang nghe tiếng gốc)"
                applyAudioMode()
            }
        }
        prepareExecutor.execute {
            // Dùng lại MỘT bộ tổng hợp cho mọi đoạn: nạp lại model
            // Piper/khởi động TTS từng đoạn chậm hơn nhịp đoạn, tiếng
            // lồng không bao giờ kịp phát.
            var piperSynth: PiperSynth? = null
            var systemTts: TextToSpeech? = null
            try {
                if (AppSettings.voiceSource(this, lang) == VoiceSource.PIPER) {
                    val voice = AppSettings.piperVoice(this, lang)
                    if (!PiperVoiceStore.isInstalled(this, voice)) {
                        throw IllegalStateException(
                            "Chưa tải giọng Piper ${voice.label}. Hãy tải " +
                                "trong Cài đặt → Dịch & lồng tiếng → Giọng đọc.",
                        )
                    }
                    piperSynth = PiperSynth(this, voice)
                } else {
                    systemTts = openSystemTts(lang)
                }
                var prepared = 0
                for (index in order) {
                    if (destroyed || dubFailed) break
                    val file = dubFile(index)
                    if (!file.isFile || file.length() == 0L) {
                        synthesizeSegment(index, file, piperSynth, systemTts)
                    }
                    prepared++
                    if (prepared == 1 && !dubReady) {
                        dubReady = true
                        VoiceErrorLog.log(
                            this,
                            "Xem trực tiếp: tiếng lồng đã sẵn sàng " +
                                "(đoạn đầu xong).",
                        )
                        runOnUiThread {
                            if (!destroyed && audioMode.playsDub) {
                                statusText.text =
                                    "Tiếng lồng đã sẵn sàng · ${transcript.title}"
                                applyAudioMode()
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                onDubError(e.message ?: e.javaClass.simpleName)
            } finally {
                piperSynth?.shutdown()
                try {
                    systemTts?.stop()
                } catch (_: Exception) {
                }
                systemTts?.shutdown()
                preparing.set(false)
            }
        }
    }

    private fun synthesizeSegment(
        index: Int,
        output: File,
        piperSynth: PiperSynth?,
        systemTts: TextToSpeech?,
    ) {
        val segment = transcript.segments[index]
        val text = segment.translatedText?.trim().orEmpty()
        if (text.isEmpty()) return
        val lang = transcript.translatedLangCode ?: transcript.targetLangCode
        val slotSec = (segment.endSec - segment.startSec).coerceAtLeast(0.4)
        val rate = TranslateLogic.ttsSpeechRate(text, lang, slotSec)
        val tmp = File(output.parentFile, output.name + ".tmp")
        if (piperSynth != null) {
            val (samples, sampleRate) = piperSynth.synthesize(text, rate)
            writeWav(tmp, samples, sampleRate)
        } else if (systemTts != null) {
            synthesizeSystemTts(systemTts, text, rate, tmp)
        } else {
            throw IllegalStateException("Chưa mở được giọng đọc.")
        }
        if (tmp.isFile && tmp.length() > 0) {
            output.delete()
            tmp.renameTo(output)
        } else {
            tmp.delete()
            throw IllegalStateException("Giọng đọc không tạo được tiếng.")
        }
    }

    /** Mở giọng hệ thống một lần, dùng lại cho mọi đoạn. */
    private fun openSystemTts(lang: String): TextToSpeech {
        val initLatch = CountDownLatch(1)
        var initStatus = TextToSpeech.ERROR
        val tts = TextToSpeech(applicationContext) { status ->
            initStatus = status
            initLatch.countDown()
        }
        try {
            if (!initLatch.await(20, TimeUnit.SECONDS) ||
                initStatus != TextToSpeech.SUCCESS
            ) {
                throw IllegalStateException(
                    "Không khởi động được giọng đọc của máy.",
                )
            }
            val savedName = AppSettings.systemVoiceName(this, lang)
            val (pickedName, _) = VoiceLogic.pickSystemVoice(
                tts.voices.orEmpty().map { it.name }, savedName,
            )
            val picked = pickedName?.let { name ->
                tts.voices.orEmpty().firstOrNull { it.name == name }
            }
            if (picked != null) {
                tts.voice = picked
            } else {
                val locale = if (lang == "vi") Locale("vi", "VN") else Locale.US
                val result = tts.setLanguage(locale)
                if (result == TextToSpeech.LANG_MISSING_DATA ||
                    result == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    throw IllegalStateException(
                        "Máy chưa có giọng đọc " +
                            if (lang == "vi") "tiếng Việt." else "tiếng Anh.",
                    )
                }
            }
            return tts
        } catch (e: Throwable) {
            try {
                tts.shutdown()
            } catch (_: Exception) {
            }
            throw e
        }
    }

    private fun synthesizeSystemTts(
        tts: TextToSpeech,
        text: String,
        rate: Float,
        output: File,
    ) {
        val done = CountDownLatch(1)
        var failed = false
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                done.countDown()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                failed = true
                done.countDown()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                failed = true
                done.countDown()
            }
        })
        tts.setSpeechRate(rate)
        val utteranceId = "watch-${System.nanoTime()}"
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }
        if (tts.synthesizeToFile(text, params, output, utteranceId) !=
            TextToSpeech.SUCCESS
        ) {
            throw IllegalStateException("Giọng đọc từ chối đoạn văn bản.")
        }
        if (!done.await(90, TimeUnit.SECONDS) || failed) {
            throw IllegalStateException("Giọng đọc lỗi khi tạo tiếng.")
        }
    }

    private fun writeWav(file: File, samples: FloatArray, sampleRate: Int) {
        val pcm = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val value = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
            pcm[i * 2] = (value and 0xff).toByte()
            pcm[i * 2 + 1] = ((value shr 8) and 0xff).toByte()
        }
        file.outputStream().use { out ->
            fun writeInt(value: Int) {
                out.write(value and 0xff)
                out.write((value shr 8) and 0xff)
                out.write((value shr 16) and 0xff)
                out.write((value shr 24) and 0xff)
            }
            fun writeShort(value: Int) {
                out.write(value and 0xff)
                out.write((value shr 8) and 0xff)
            }
            out.write("RIFF".toByteArray(Charsets.US_ASCII))
            writeInt(36 + pcm.size)
            out.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
            writeInt(16)
            writeShort(1)
            writeShort(1)
            writeInt(sampleRate)
            writeInt(sampleRate * 2)
            writeShort(2)
            writeShort(16)
            out.write("data".toByteArray(Charsets.US_ASCII))
            writeInt(pcm.size)
            out.write(pcm)
        }
    }

    private fun maybeStartDub() {
        val exo = player ?: return
        if (!audioMode.playsDub || !exo.isPlaying) return
        if (dubPlayer?.isPlaying == true) return
        val index = PlayerLogic.dubSegmentToStart(
            transcript.segments, positionSec(), startedDub,
        )
        if (index < 0) return
        val file = dubFile(index)
        if (!file.isFile || file.length() == 0L) {
            statusText.text =
                "Đang chuẩn bị tiếng lồng… (đang nghe tiếng gốc)"
            applyAudioMode()
            prepareDubAhead()
            return
        }
        startedDub += index
        try {
            stopDub()
            dubPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AndroidAudioAttributes.Builder()
                        .setUsage(AndroidAudioAttributes.USAGE_MEDIA)
                        .setContentType(
                            AndroidAudioAttributes.CONTENT_TYPE_SPEECH,
                        )
                        .build(),
                )
                setVolume(1f, 1f)
                setDataSource(file.absolutePath)
                prepare()
                if (speed != 1f) {
                    playbackParams = playbackParams.setSpeed(speed)
                }
                // Tổng hợp xong muộn: nhảy tới chỗ tương ứng trong đoạn.
                val offsetMs = PlayerLogic.dubStartOffsetMs(
                    transcript.segments[index], positionSec(),
                )
                if (offsetMs in 300 until duration - 200) {
                    seekTo(offsetMs)
                }
                setOnCompletionListener {
                    stopDub()
                    applyAudioMode()
                }
                setOnErrorListener { _, what, extra ->
                    onDubError("phát tiếng lồng lỗi ($what/$extra)")
                    true
                }
                start()
            }
            dubPlayingIndex = index
            dubReady = true
            applyAudioMode()
            VoiceErrorLog.log(
                this,
                "Xem trực tiếp: phát tiếng lồng đoạn ${index + 1}.",
            )
        } catch (e: Exception) {
            onDubError(e.message ?: "không phát được tiếng lồng")
        }
    }

    private fun stopDub() {
        try {
            dubPlayer?.stop()
        } catch (_: Exception) {
        }
        dubPlayer?.release()
        dubPlayer = null
        dubPlayingIndex = -1
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(KEY_POSITION, player?.currentPosition ?: resumePositionMs)
        outState.putBoolean(KEY_PLAY, player?.playWhenReady ?: resumePlay)
        outState.putInt(KEY_AUDIO, audioMode.ordinal)
        outState.putInt(KEY_SUBTITLE, subtitleMode.ordinal)
        outState.putFloat(KEY_SPEED, speed)
    }

    override fun onPause() {
        super.onPause()
        resumePositionMs = player?.currentPosition ?: resumePositionMs
        resumePlay = player?.playWhenReady ?: resumePlay
        player?.pause()
        stopDub()
    }

    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        stopDub()
        playerView.player = null
        player?.release()
        player = null
        prepareExecutor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_ID = "transcript_id"
        private const val KEY_POSITION = "position"
        private const val KEY_PLAY = "play"
        private const val KEY_AUDIO = "audio_mode"
        private const val KEY_SUBTITLE = "subtitle_mode"
        private const val KEY_SPEED = "speed"

        fun intent(context: Context, transcriptId: String): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_ID, transcriptId)
    }
}
