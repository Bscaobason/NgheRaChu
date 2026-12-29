package com.basoncao.ngherachu

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.graphics.BitmapFactory
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Giao diện NgheRaChữ kiểu iOS: tab Chọn file / Ghi trực tiếp / Lịch sử /
 * Cài đặt (kèm Giới thiệu), chọn ngôn ngữ Tự động|Việt|English, dán link
 * video/audio, kết quả có mốc thời gian + Sao chép / Chia sẻ / Xuất TXT/SRT.
 * Dựng bằng view framework, không phụ thuộc AndroidX.
 */
class MainActivity : Activity() {

    private enum class Tab { FILE, LIVE, HISTORY, SETTINGS }

    private var tab: Tab = Tab.FILE
    private var langChoice: LangChoice = LangChoice.AUTO
    private var currentTranscript: Transcript? = null

    // Phiên ghi giữ ngoài Activity (LiveSession) để gập/mở máy hay Activity
    // bị tạo lại đều không dừng ghi.
    private val liveRecorder: LiveRecorder? get() = LiveSession.recorder
    private var pendingExportText: String? = null

    // Cột nội dung + thanh tab: giới hạn bề rộng và căn giữa ở màn trong
    // máy gập/màn rộng, giữ nguyên toàn bề rộng khi gập (màn ngoài).
    private lateinit var scrollView: ScrollView
    private lateinit var fastScrollBar: FastScrollBar
    private var liveElapsedSec: Double = 0.0
    private lateinit var contentColumn: LinearLayout
    private lateinit var tabBarView: LinearLayout

    private lateinit var langButtons: Map<LangChoice, Button>
    private lateinit var tabButtons: Map<Tab, Button>
    private lateinit var filePane: LinearLayout
    private lateinit var livePane: LinearLayout
    private lateinit var historyPane: LinearLayout
    private lateinit var historyList: LinearLayout
    private lateinit var jobStatus: TextView
    private lateinit var jobProgress: ProgressBar
    private lateinit var cancelJobButton: Button
    private lateinit var chooseFileButton: Button
    private lateinit var liveStatus: TextView
    private lateinit var liveElapsed: TextView
    private lateinit var liveLevel: ProgressBar
    private lateinit var liveText: TextView
    private lateinit var liveToggleButton: Button
    private lateinit var resultCard: LinearLayout
    private lateinit var resultTitle: TextView
    private lateinit var resultMeta: TextView
    private lateinit var resultText: TextView
    private lateinit var resultTimestampSwitch: Switch
    private var settingsTimestampSwitch: Switch? = null
    private var syncingTimestampSwitch = false
    private lateinit var openSourceButton: Button
    private lateinit var watchButton: Button
    private lateinit var deleteResultButton: Button
    private lateinit var settingsPane: LinearLayout
    private lateinit var linkInput: EditText
    private lateinit var fetchLinkButton: Button
    private lateinit var linkStatus: TextView
    private lateinit var linkPreviewCard: LinearLayout
    private lateinit var linkThumbnail: ImageView
    private lateinit var linkPreviewTitle: TextView
    private lateinit var linkPreviewMeta: TextView
    private lateinit var startLinkButton: Button
    private var linkPreview: LinkPreview? = null
    private var downloadedUpdate: File? = null
    private lateinit var updateStatus: TextView
    private lateinit var installUpdateButton: Button
    private lateinit var settingsInfo: TextView
    private var beamButtons: Map<Int, Button> = emptyMap()
    private lateinit var translateButton: Button
    private lateinit var dubButton: Button
    private lateinit var dubStatus: TextView
    private lateinit var dubProgress: ProgressBar
    private lateinit var cancelDubButton: Button
    private var translateEngineButtons: Map<String, Button> = emptyMap()
    private var qualityButtons: Map<DubVideoQuality, Button> = emptyMap()
    private var subtitleButtons: Map<SubtitleMode, Button> = emptyMap()
    private var audioModeButtons: Map<AudioMode, Button> = emptyMap()
    private lateinit var modelSettingsStatus: TextView
    private lateinit var modelSettingsProgress: ProgressBar
    private lateinit var cancelModelSettingsButton: Button
    private var modelSettingsDownloadButtons: List<Button> = emptyList()
    private lateinit var translateModelStatus: TextView
    private lateinit var translateModelDownloadButton: Button
    private lateinit var translateModelCancelButton: Button
    private lateinit var translateModelDeleteButton: Button
    @Volatile
    private var translateModelBusy = false
    private val translateModelCancel =
        java.util.concurrent.atomic.AtomicBoolean(false)
    private lateinit var cancelTranslateButton: Button
    private lateinit var geminiKeyInput: EditText
    private lateinit var geminiKeyStatus: TextView
    private lateinit var geminiKeyList: LinearLayout
    private lateinit var voiceContainer: LinearLayout
    private var systemVoicesCache: Map<String, List<SystemVoices.Info>> = emptyMap()
    private val voiceDownloadCancel =
        java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile
    private var voiceDownloading: String? = null
    private var voiceDownloadStatusText = ""
    private var voiceDownloadStatusView: TextView? = null
    // Giọng Piper tự nhập (file/Drive): trạng thái giữ ngoài view vì mục
    // Giọng đọc dựng lại mỗi lần refreshVoiceSection().
    private var customVoiceStatusText = ""
    private var customVoiceStatusView: TextView? = null
    private var driveLinkInput: EditText? = null
    private var driveVoiceLinkText = ""
    private var driveVoicePairs: List<DriveVoicePair> = emptyList()
    private val customVoiceCancel =
        java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile
    private var customVoiceBusy: String? = null
    private var pendingVoicePickUri: Uri? = null
    private var pendingVoicePickName: String? = null
    private var pendingDriveSingle: File? = null
    private var pendingDriveSingleName: String? = null
    @Volatile
    private var translating = false
    private val translateCancel = java.util.concurrent.atomic.AtomicBoolean(false)

    private val jobListener: (JobState) -> Unit = { state ->
        runOnUiThread { renderJobState(state) }
    }

    private val dubListener: (DubState) -> Unit = { state ->
        runOnUiThread { renderDubState(state) }
    }

    private val modelListener: (ModelDownloadState) -> Unit = { state ->
        runOnUiThread { renderModelDownloadState(state) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        langChoice = savedInstanceState?.getString(KEY_LANG)
            ?.let { LangChoice.fromCode(it) }
            ?: AppSettings.defaultLang(this)
        buildUi()
        selectLang(langChoice)
        // Khôi phục trạng thái giao diện nếu Activity bị hệ thống tạo lại
        // (đổi chế độ tối/ngôn ngữ/cỡ chữ hệ thống...). Gập/mở máy không
        // đi qua đường này vì đã khai báo configChanges trong manifest.
        if (savedInstanceState != null) {
            restoreUiState(savedInstanceState)
        } else {
            selectTab(Tab.FILE)
        }
        // Tiến trình file chạy trong TranscribeService + JobManager dùng
        // chung: gắn listener là nhận ngay trạng thái/tiến độ/kết quả hiện
        // tại, kể cả khi giao diện vừa mở lại giữa chừng.
        JobManager.addListener(jobListener)
        DubManager.addListener(dubListener)
        ModelDownloadManager.addListener(modelListener)
        refreshModelStatus()
        // Ghi trực tiếp đang chạy dở thì gắn giao diện mới vào phiên ghi cũ.
        liveRecorder?.let { recorder ->
            if (recorder.isRunning) {
                liveToggleButton.text = "Dừng ghi"
            }
            recorder.rebind(liveListener())
        }
        if (savedInstanceState == null) {
            // Chỉ xử lý intent mở/chia sẻ ở lần tạo đầu; lần tạo lại mà xử
            // lý nữa sẽ chạy lại job hoặc lấy lại link ngoài ý muốn.
            handleIncomingIntent(intent)
            maybeAutoCheckUpdate()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    /**
     * Gập/mở máy gập, xoay màn, chia đôi màn hình: Activity không bị tạo
     * lại (configChanges trong manifest), chỉ co giãn cột nội dung theo bề
     * rộng mới. Tab, ngôn ngữ, link đã dán, kết quả, tiến độ và ghi trực
     * tiếp đều giữ nguyên vì không có view nào bị dựng lại.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyContentWidth(newConfig.screenWidthDp)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_TAB, tab.name)
        outState.putString(KEY_LANG, langChoice.code)
        outState.putString(KEY_LINK_TEXT, linkInput.text?.toString().orEmpty())
        outState.putString(KEY_TRANSCRIPT_ID, currentTranscript?.id)
        outState.putInt(KEY_SCROLL_Y, scrollView.scrollY)
        linkPreview?.let { preview ->
            outState.putString(KEY_PREVIEW_SOURCE, preview.sourceUrl)
            outState.putString(KEY_PREVIEW_TITLE, preview.title)
            outState.putString(KEY_PREVIEW_UPLOADER, preview.uploader)
            outState.putLong(KEY_PREVIEW_DURATION, preview.durationSec)
            outState.putString(KEY_PREVIEW_THUMBNAIL, preview.thumbnailUrl)
            outState.putString(KEY_PREVIEW_DOWNLOAD, preview.downloadUrl)
            outState.putString(KEY_PREVIEW_EXTENSION, preview.fileExtension)
            outState.putString(KEY_PREVIEW_SERVICE, preview.serviceLabel)
            outState.putString(KEY_PREVIEW_FORMAT, preview.formatLabel)
            outState.putLong(KEY_PREVIEW_SIZE, preview.sizeBytes)
        }
    }

    private fun restoreUiState(savedInstanceState: Bundle) {
        linkInput.setText(savedInstanceState.getString(KEY_LINK_TEXT).orEmpty())
        val previewSource = savedInstanceState.getString(KEY_PREVIEW_SOURCE)
        val previewDownload = savedInstanceState.getString(KEY_PREVIEW_DOWNLOAD)
        if (!previewSource.isNullOrBlank() && !previewDownload.isNullOrBlank()) {
            showLinkPreview(
                LinkPreview(
                    sourceUrl = previewSource,
                    title = savedInstanceState.getString(KEY_PREVIEW_TITLE).orEmpty(),
                    uploader = savedInstanceState.getString(KEY_PREVIEW_UPLOADER).orEmpty(),
                    durationSec = savedInstanceState.getLong(KEY_PREVIEW_DURATION, -1),
                    thumbnailUrl = savedInstanceState.getString(KEY_PREVIEW_THUMBNAIL),
                    downloadUrl = previewDownload,
                    fileExtension = savedInstanceState.getString(KEY_PREVIEW_EXTENSION)
                        ?: "m4a",
                    serviceLabel = savedInstanceState.getString(KEY_PREVIEW_SERVICE)
                        ?: "Link",
                    formatLabel = savedInstanceState.getString(KEY_PREVIEW_FORMAT).orEmpty(),
                    sizeBytes = savedInstanceState.getLong(KEY_PREVIEW_SIZE, -1),
                ),
            )
        }
        savedInstanceState.getString(KEY_TRANSCRIPT_ID)?.let { id ->
            TranscriptStore(this).get(id)?.let { showTranscript(it) }
        }
        val restoredTab = savedInstanceState.getString(KEY_TAB)
            ?.let { name -> Tab.entries.firstOrNull { it.name == name } }
            ?: Tab.FILE
        selectTab(restoredTab)
        val scrollY = savedInstanceState.getInt(KEY_SCROLL_Y, 0)
        if (scrollY > 0) {
            scrollView.post { scrollView.scrollTo(0, scrollY) }
        }
    }

    override fun onDestroy() {
        JobManager.removeListener(jobListener)
        DubManager.removeListener(dubListener)
        ModelDownloadManager.removeListener(modelListener)
        // Chỉ dừng ghi khi đóng hẳn app; Activity bị tạo lại (đổi cấu hình
        // ngoài configChanges) thì phiên ghi tiếp tục, giao diện mới gắn lại.
        if (isFinishing) {
            liveRecorder?.stop()
            LiveSession.recorder = null
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------- giao diện

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.bg))
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
            )
        }
        scrollView = scroll
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        contentColumn = content
        scroll.addView(content)
        // Con trỏ kéo nhanh phủ cạnh phải vùng cuộn (văn bản kết quả dài,
        // ghi trực tiếp, Lịch sử): kéo thumb nhảy nhanh, bong bóng hiện
        // mốc thời gian + %; vuốt thường vẫn như cũ.
        val scrollFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
            )
        }
        scroll.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )
        scrollFrame.addView(scroll)
        fastScrollBar = FastScrollBar(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                dp(150), FrameLayout.LayoutParams.MATCH_PARENT,
            ).apply { gravity = Gravity.END }
            labelProvider = { fraction ->
                val transcript = currentTranscript
                when {
                    tab == Tab.LIVE && liveElapsedSec > 0 ->
                        FastScrollLogic.timeLabel(fraction, liveElapsedSec)
                    tab != Tab.HISTORY && transcript != null &&
                        resultCard.visibility == View.VISIBLE ->
                        FastScrollLogic.timeLabel(fraction, transcript.durationSec)
                    else -> FastScrollLogic.percentLabel(fraction)
                }
            }
        }
        scrollFrame.addView(fastScrollBar)
        root.addView(scrollFrame)
        fastScrollBar.attachTo(scroll)

        // Đầu trang
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBox.addView(text("NgheRaChữ", 30f, R.color.text_primary, bold = true))
        titleBox.addView(text("Video, audio → văn bản · chạy trên máy", 13f, R.color.text_secondary))
        header.addView(titleBox)
        header.addView(text("TRÊN MÁY", 12f, R.color.accent, bold = true).apply {
            background = rounded(R.color.surface, R.color.accent, 999)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        content.addView(header)

        // Chọn ngôn ngữ
        val langRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(R.color.surface_muted, null, 12)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) }
        }
        langButtons = LangChoice.entries.associateWith { choice ->
            Button(this).apply {
                text = choice.label
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { selectLang(choice) }
            }.also { langRow.addView(it) }
        }
        content.addView(langRow)

        filePane = buildFilePane()
        livePane = buildLivePane()
        historyPane = buildHistoryPane()
        settingsPane = buildSettingsPane()
        content.addView(filePane)
        content.addView(livePane)
        content.addView(historyPane)
        content.addView(settingsPane)

        resultCard = buildResultCard()
        content.addView(resultCard)

        // Thanh tab nổi bo góc, mờ kiểu iOS
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(R.color.tabbar, R.color.border, 28)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
                topMargin = dp(6)
                bottomMargin = dp(14)
            }
        }
        tabButtons = mapOf(
            Tab.FILE to tabButton("Chọn file", Tab.FILE),
            Tab.LIVE to tabButton("Ghi", Tab.LIVE),
            Tab.HISTORY to tabButton("Lịch sử", Tab.HISTORY),
            Tab.SETTINGS to tabButton("Cài đặt", Tab.SETTINGS),
        )
        tabButtons.values.forEach { tabBar.addView(it) }
        tabBarView = tabBar
        root.addView(tabBar)

        setContentView(root)
        applyContentWidth(resources.configuration.screenWidthDp)
    }

    /**
     * Co giãn theo bề rộng màn hình hiện tại: màn ngoài máy gập (hẹp) dùng
     * toàn bề rộng như điện thoại thường; màn trong (rộng) giới hạn cột nội
     * dung và thanh tab ở [MAX_CONTENT_WIDTH_DP] rồi căn giữa, tránh thẻ và
     * nút bị kéo giãn xấu. Chỉ đổi layoutParams, không dựng lại view nên
     * trạng thái đang làm giữ nguyên khi gập/mở.
     */
    private fun applyContentWidth(screenWidthDp: Int) {
        if (!::contentColumn.isInitialized || !::tabBarView.isInitialized) return
        val wide = screenWidthDp > MAX_CONTENT_WIDTH_DP
        val columnWidth = if (wide) {
            dp(MAX_CONTENT_WIDTH_DP)
        } else {
            LinearLayout.LayoutParams.MATCH_PARENT
        }
        contentColumn.layoutParams = FrameLayout.LayoutParams(
            columnWidth,
            FrameLayout.LayoutParams.WRAP_CONTENT,
        ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val sidePadding = dp(if (wide) 24 else 18)
        contentColumn.setPadding(sidePadding, dp(18), sidePadding, dp(18))
        tabBarView.layoutParams = LinearLayout.LayoutParams(
            columnWidth,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            marginStart = dp(16)
            marginEnd = dp(16)
            topMargin = dp(6)
            bottomMargin = dp(14)
        }
        contentColumn.requestLayout()
        tabBarView.requestLayout()
    }

    private fun buildFilePane(): LinearLayout {
        val pane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) }
        }
        val drop = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(R.color.surface, R.color.border, 20)
            setPadding(dp(18), dp(20), dp(18), dp(20))
        }
        drop.addView(text("Chọn file video hoặc audio", 17f, R.color.text_primary, bold = true))
        drop.addView(
            text(
                "MP4, MKV, MOV, WebM, MP3, M4A, AAC, OGG, Opus, WAV, FLAC\n" +
                    "Cũng có thể chia sẻ file từ Telegram/Files sang NgheRaChữ.",
                13f, R.color.text_secondary,
            ).apply { gravity = Gravity.CENTER },
        )
        chooseFileButton = primaryButton("Chọn file") { pickFile() }
        drop.addView(chooseFileButton)
        pane.addView(drop)

        // Dán link video/audio (YouTube, SoundCloud, PeerTube, Bandcamp,
        // hoặc link file media trực tiếp)
        val linkCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(R.color.surface, R.color.border, 20)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) }
        }
        linkCard.addView(text("Dán link video/audio", 17f, R.color.text_primary, bold = true))
        linkCard.addView(
            text(
                "YouTube, SoundCloud, PeerTube, Bandcamp hoặc link file trực tiếp. " +
                    "App chỉ tải luồng tiếng; nhận dạng vẫn chạy trên máy. " +
                    "Chỉ dùng với nội dung anh có quyền sử dụng.",
                13f, R.color.text_secondary,
            ),
        )
        linkInput = EditText(this).apply {
            hint = "Dán link YouTube hoặc link file media…"
            setSingleLine(false)
            maxLines = 3
            textSize = 15f
            setTextColor(color(R.color.text_primary))
            setHintTextColor(color(R.color.text_secondary))
            background = rounded(R.color.surface_muted, null, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        linkCard.addView(linkInput)
        val linkButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        linkButtons.addView(actionButton("Dán từ clipboard") { pasteLinkFromClipboard() })
        fetchLinkButton = Button(this).apply {
            text = "Lấy nội dung"
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(color(R.color.on_accent))
            background = rounded(R.color.accent, null, 12)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            setOnClickListener { fetchLink() }
        }
        linkButtons.addView(fetchLinkButton)
        linkCard.addView(linkButtons)
        linkStatus = text("", 14f, R.color.text_secondary).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        linkCard.addView(linkStatus)

        linkPreviewCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(R.color.surface_muted, null, 16)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
            visibility = View.GONE
        }
        linkThumbnail = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(180),
            )
            visibility = View.GONE
        }
        linkPreviewCard.addView(linkThumbnail)
        linkPreviewTitle = text("", 16f, R.color.text_primary, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        linkPreviewCard.addView(linkPreviewTitle)
        linkPreviewMeta = text("", 13f, R.color.text_secondary)
        linkPreviewCard.addView(linkPreviewMeta)
        startLinkButton = primaryButton("Chuyển thành chữ") { startLinkJob() }
        linkPreviewCard.addView(startLinkButton)
        linkCard.addView(linkPreviewCard)
        pane.addView(linkCard)

        jobStatus = text("", 14f, R.color.text_secondary).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) }
        }
        pane.addView(jobStatus)
        jobProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        pane.addView(jobProgress)
        cancelJobButton = secondaryButton("Hủy xử lý") {
            TranscribeService.cancel(this)
        }.apply { visibility = View.GONE }
        pane.addView(cancelJobButton)
        return pane
    }

    private fun buildLivePane(): LinearLayout {
        val pane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(R.color.surface, R.color.border, 20)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        liveStatus = text("Bấm nút dưới để bắt đầu ghi.", 15f, R.color.text_primary, bold = true)
        card.addView(liveStatus)
        liveElapsed = text("00:00", 28f, R.color.accent, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        card.addView(liveElapsed)
        liveLevel = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        card.addView(liveLevel)
        liveToggleButton = primaryButton("Bắt đầu ghi") { toggleLive() }
        card.addView(liveToggleButton)
        pane.addView(card)

        liveText = text("", 16f, R.color.text_primary).apply {
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.35f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) }
        }
        pane.addView(liveText)
        return pane
    }

    private fun buildHistoryPane(): LinearLayout {
        val pane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) }
        }
        historyList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pane.addView(historyList)
        return pane
    }

    private fun buildResultCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(R.color.surface, R.color.border, 20)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) }
            visibility = View.GONE
        }
        resultTitle = text("", 17f, R.color.text_primary, bold = true)
        card.addView(resultTitle)
        resultMeta = text("", 13f, R.color.text_secondary)
        card.addView(resultMeta)
        val timestampRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        val timestampBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            )
        }
        timestampBox.addView(text("Hiện mốc thời gian", 15f, R.color.text_primary))
        timestampBox.addView(
            text(
                "Tắt thì sao chép/chia sẻ/xuất TXT cũng không mốc; " +
                    "xuất SRT luôn giữ mốc theo chuẩn phụ đề.",
                13f, R.color.text_secondary,
            ),
        )
        timestampRow.addView(timestampBox)
        resultTimestampSwitch = Switch(this).apply {
            isChecked = AppSettings.showTimestamps(this@MainActivity)
            setOnCheckedChangeListener { _, value ->
                if (!syncingTimestampSwitch) setShowTimestamps(value)
            }
        }
        timestampRow.addView(resultTimestampSwitch)
        card.addView(timestampRow)
        resultText = text("", 16f, R.color.text_primary).apply {
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.4f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        card.addView(resultText)

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) }
        }
        row1.addView(actionButton("Sao chép") { copyResult() })
        row1.addView(actionButton("Chia sẻ") { shareResult() })
        card.addView(row1)
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        row2.addView(actionButton("Xuất TXT") { exportResult(srt = false) })
        row2.addView(actionButton("Xuất SRT") { exportResult(srt = true) })
        card.addView(row2)
        val row3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        translateButton = actionButton("Dịch") { translateResult() }
        row3.addView(translateButton)
        row3.addView(actionButton("SRT bản dịch") { exportTranslatedSrt(bilingual = false) })
        card.addView(row3)
        val row4 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        row4.addView(actionButton("SRT song ngữ") { exportTranslatedSrt(bilingual = true) })
        dubButton = actionButton(AppSettings.audioMode(this).buttonLabel) { startDub() }
        row4.addView(dubButton)
        card.addView(row4)
        dubStatus = text("", 14f, R.color.text_secondary).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
            visibility = View.GONE
        }
        card.addView(dubStatus)
        cancelTranslateButton = secondaryButton("Hủy dịch") {
            translateCancel.set(true)
        }.apply { visibility = View.GONE }
        card.addView(cancelTranslateButton)
        dubProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
            visibility = View.GONE
        }
        card.addView(dubProgress)
        cancelDubButton = secondaryButton("Hủy tạo video") {
            DubbingService.cancel(this)
        }.apply { visibility = View.GONE }
        card.addView(cancelDubButton)
        // Xem trực tiếp trong app: phụ đề + tiếng lồng chạy theo video,
        // không cần ghép/xuất MP4 mới xem được.
        watchButton = primaryButton("Xem trực tiếp") {
            currentTranscript?.let {
                startActivity(PlayerActivity.intent(this, it.id))
            }
        }.apply { visibility = View.GONE }
        card.addView(watchButton)
        openSourceButton = secondaryButton("Mở link gốc") {
            currentTranscript?.sourceUrl?.let { openUrl(it) }
        }.apply {
            setTextColor(color(R.color.accent))
            visibility = View.GONE
        }
        card.addView(openSourceButton)
        // Xóa ngay tại thẻ kết quả, không phải vào Lịch sử mới xóa được.
        deleteResultButton = secondaryButton("Xóa bản ghi") {
            deleteCurrentTranscript()
        }.apply { setTextColor(color(R.color.danger)) }
        card.addView(deleteResultButton)
        return card
    }

    /** Xóa bản ghi đang xem khỏi lịch sử ngay trên thẻ kết quả. */
    private fun deleteCurrentTranscript() {
        val transcript = currentTranscript ?: return
        if (translating) {
            toast("Đang dịch bản ghi này, hãy hủy dịch hoặc chờ dịch xong rồi xóa.")
            return
        }
        if (DubManager.isRunning) {
            toast("Đang tạo video từ bản ghi này, hãy hủy tạo video hoặc chờ xong rồi xóa.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Xóa bản ghi này?")
            .setMessage("${transcript.title}\n\nXóa khỏi lịch sử trên máy, không khôi phục được.")
            .setPositiveButton("Xóa") { _, _ ->
                TranscriptStore(this).delete(transcript.id)
                if (currentTranscript?.id == transcript.id) {
                    currentTranscript = null
                    resultCard.visibility = View.GONE
                }
                refreshHistory()
                toast("Đã xóa bản ghi.")
            }
            .setNegativeButton("Không", null)
            .show()
    }

    private fun buildSettingsPane(): LinearLayout {
        val pane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) }
        }

        fun sectionCard(title: String): LinearLayout {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(R.color.surface, R.color.border, 20)
                setPadding(dp(18), dp(16), dp(18), dp(16))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(14) }
            }
            card.addView(text(title, 17f, R.color.text_primary, bold = true))
            pane.addView(card)
            return card
        }

        fun switchRow(
            card: LinearLayout,
            label: String,
            description: String,
            checked: Boolean,
            onChange: (Boolean) -> Unit,
        ): Switch {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(12) }
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                )
            }
            box.addView(text(label, 15f, R.color.text_primary))
            if (description.isNotEmpty()) {
                box.addView(text(description, 13f, R.color.text_secondary))
            }
            row.addView(box)
            val switch = Switch(this).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, value -> onChange(value) }
            }
            row.addView(switch)
            card.addView(row)
            return switch
        }

        // Nhận dạng
        val recognition = sectionCard("Nhận dạng")
        recognition.addView(
            text("Chất lượng nhận dạng", 15f, R.color.text_primary).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(14) }
            },
        )
        val beamRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(R.color.surface_muted, null, 12)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        beamButtons = mapOf(
            0 to "Chính xác",
            1 to "Nhanh",
        ).mapValues { (beam, label) ->
            Button(this).apply {
                text = label
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                )
                setOnClickListener {
                    AppSettings.setBeam(this@MainActivity, beam)
                    refreshBeamButtons()
                }
            }.also { beamRow.addView(it) }
        }
        recognition.addView(beamRow)
        recognition.addView(
            text(
                "“Chính xác” dùng beam mặc định của engine; “Nhanh” dùng beam 1, " +
                    "xử lý nhanh hơn nhưng có thể kém chính xác hơn một chút.",
                13f, R.color.text_secondary,
            ),
        )
        settingsTimestampSwitch = switchRow(
            recognition,
            "Hiện mốc thời gian",
            "Hiển thị [mm:ss] trước mỗi đoạn trong kết quả và ghi trực tiếp; " +
                "sao chép/chia sẻ/xuất TXT theo lựa chọn này, xuất SRT luôn " +
                "giữ mốc. Cũng bật/tắt ngay trên thẻ kết quả được.",
            AppSettings.showTimestamps(this),
        ) { value ->
            if (!syncingTimestampSwitch) setShowTimestamps(value)
        }

        // Model nhận dạng (tải lần đầu, APK không nhúng model)
        val modelSection = sectionCard("Model nhận dạng")
        modelSection.addView(
            text(
                "Từ bản 1.2.0 model không nằm trong APK để app nhẹ. Tải một lần " +
                    "rồi nhận dạng offline như cũ; cập nhật từ bản cũ thì model đã có " +
                    "sẵn được dùng luôn, không tải lại. VAD và nhận diện ngôn ngữ " +
                    "tự kèm theo. Tiếng Việt khoảng 37 MB, English khoảng 33 MB.",
                13f, R.color.text_secondary,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(10) }
            },
        )
        modelSettingsStatus = text("", 14f, R.color.text_secondary).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        modelSection.addView(modelSettingsStatus)
        val modelSettingsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        val downloadVi = actionButton("Tải tiếng Việt") {
            ModelDownloadManager.start(this, wantVi = true, wantEn = false)
        }
        val downloadEn = actionButton("Tải English") {
            ModelDownloadManager.start(this, wantVi = false, wantEn = true)
        }
        val downloadBoth = actionButton("Tải cả hai") {
            ModelDownloadManager.start(this, wantVi = true, wantEn = true)
        }
        modelSettingsDownloadButtons = listOf(downloadVi, downloadEn, downloadBoth)
        modelSettingsRow.addView(downloadVi)
        modelSettingsRow.addView(downloadEn)
        modelSettingsRow.addView(downloadBoth)
        modelSection.addView(modelSettingsRow)
        modelSettingsProgress = ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal,
        ).apply {
            max = 100
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        modelSection.addView(modelSettingsProgress)
        cancelModelSettingsButton = secondaryButton("Hủy tải model") {
            ModelDownloadManager.cancel()
        }.apply {
            visibility = View.GONE
            setTextColor(color(R.color.accent))
        }
        modelSection.addView(cancelModelSettingsButton)
        modelSection.addView(secondaryButton("Xóa model tiếng Việt") {
            confirmDeleteModel(ModelInstaller.VI)
        })
        modelSection.addView(secondaryButton("Xóa model English") {
            confirmDeleteModel(ModelInstaller.EN)
        })
        modelSection.addView(secondaryButton("Xóa toàn bộ model") {
            confirmDeleteAllModels()
        })

        // Dịch & lồng tiếng
        val translate = sectionCard("Dịch & lồng tiếng")
        translate.addView(
            text("Cách dịch Anh ↔ Việt", 15f, R.color.text_primary).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(12) }
            },
        )
        val engineRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(R.color.surface_muted, null, 12)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        translateEngineButtons = mapOf(
            "offline" to "Offline ML Kit",
            "gemini" to "Gemini",
        ).mapValues { (engine, label) ->
            Button(this).apply {
                text = label
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                )
                setOnClickListener {
                    AppSettings.setTranslateEngine(this@MainActivity, engine)
                    refreshTranslateEngineButtons()
                }
            }.also { engineRow.addView(it) }
        }
        translate.addView(engineRow)
        translate.addView(
            text(
                "Offline ML Kit dịch ngay trên máy (lần đầu cần mạng tải model " +
                    "khoảng 30 MB). Gemini dịch hay hơn, hiểu thuật ngữ, nhưng " +
                    "văn bản đoạn sẽ được gửi lên Google và cần API key riêng.",
                13f, R.color.text_secondary,
            ),
        )
        translate.addView(
            text("Model dịch offline (tiếng Việt ↔ English)", 15f, R.color.text_primary).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(14) }
            },
        )
        translateModelStatus = text(
            "Đang kiểm tra model dịch offline…", 13f, R.color.text_secondary,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        }
        translate.addView(translateModelStatus)
        val translateModelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        translateModelDownloadButton = actionButton("Tải model dịch ngay") {
            downloadTranslateModel()
        }
        translateModelRow.addView(translateModelDownloadButton)
        translateModelCancelButton = actionButton("Hủy tải") {
            translateModelCancel.set(true)
        }.apply { visibility = View.GONE }
        translateModelRow.addView(translateModelCancelButton)
        translateModelDeleteButton = actionButton("Xóa model dịch") {
            deleteTranslateModel()
        }
        translateModelRow.addView(translateModelDeleteButton)
        translate.addView(translateModelRow)
        translate.addView(
            text(
                "Model do Google Play services tải ngầm (khoảng 30 MB mỗi ngôn ngữ); " +
                    "nên tải trước bằng Wi-Fi. Hủy chỉ ngừng chờ, Play services có " +
                    "thể vẫn tải ngầm tiếp.",
                13f, R.color.text_secondary,
            ),
        )
        translate.addView(
            text(
                "Model Gemini: 3.5 Flash-Lite (tự chuyển 3.1 Flash-Lite " +
                    "nếu tài khoản chưa được cấp model 3.5).",
                13f, R.color.text_secondary,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(12) }
            },
        )
        geminiKeyInput = EditText(this).apply {
            hint = "Dán thêm API key Gemini (AIza…)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = rounded(R.color.surface_muted, R.color.border, 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        translate.addView(geminiKeyInput)
        val keyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        keyRow.addView(actionButton("Thêm key") { saveGeminiKey() })
        keyRow.addView(actionButton("Xóa tất cả key") {
            if (!SecureKeyStore.hasGeminiKey(this)) {
                toast("Chưa có API key Gemini nào để xóa.")
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Xóa tất cả API key Gemini?")
                    .setMessage(
                        "Toàn bộ key Gemini đã lưu sẽ bị xóa khỏi máy. " +
                            "Dịch Gemini sẽ không dùng được cho tới khi thêm key mới.",
                    )
                    .setPositiveButton("Xóa tất cả") { _, _ ->
                        SecureKeyStore.clearGeminiKeys(this)
                        geminiKeyInput.setText("")
                        refreshGeminiKeyStatus()
                        toast("Đã xóa tất cả API key Gemini khỏi máy.")
                    }
                    .setNegativeButton("Để lại", null)
                    .show()
            }
        })
        translate.addView(keyRow)
        geminiKeyList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        translate.addView(geminiKeyList)
        geminiKeyStatus = text("", 13f, R.color.text_secondary).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        translate.addView(geminiKeyStatus)
        translate.addView(
            text("Âm thanh trong video xuất ra", 15f, R.color.text_primary).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(14) }
            },
        )
        for (mode in AudioMode.entries) {
            val modeButton = secondaryButton(mode.label) {
                AppSettings.setAudioMode(this, mode)
                refreshAudioModeButtons()
            }
            audioModeButtons = audioModeButtons + (mode to modeButton)
            translate.addView(modeButton)
        }
        translate.addView(
            text(
                "Lồng tiếng: chỉ tiếng dịch đọc thành tiếng. Tiếng gốc: giữ nguyên " +
                    "tiếng gốc, chỉ ghép phụ đề. Cả hai track: video có 2 track tiếng " +
                    "chọn được khi xem (lồng tiếng mặc định, tiếng gốc thứ hai) — " +
                    "VLC/MX Player chọn được, một số trình phát mặc định chỉ phát " +
                    "track đầu tiên.",
                13f, R.color.text_secondary,
            ),
        )
        switchRow(
            translate,
            "Giữ tiếng gốc nhỏ ở nền",
            "Chỉ áp dụng chế độ Lồng tiếng: tiếng gốc còn khoảng 15% âm lượng " +
                "kiểu thuyết minh. Tắt thì thay hẳn bằng tiếng dịch.",
            AppSettings.dubKeepOriginal(this),
        ) { value -> AppSettings.setDubKeepOriginal(this, value) }

        // Giọng đọc: hệ thống hoặc Piper ONNX tải thêm, riêng từng
        // ngôn ngữ đích. Nội dung dựng động trong refreshVoiceSection().
        translate.addView(
            text("Giọng đọc", 15f, R.color.text_primary).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(14) }
            },
        )
        translate.addView(
            text(
                "Giọng hệ thống dùng giọng đọc sẵn của máy. Piper ONNX là " +
                    "giọng AI chạy offline trên máy, tải một lần khoảng " +
                    "67 MB mỗi giọng rồi dùng không cần mạng.",
                13f, R.color.text_secondary,
            ),
        )
        voiceContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        translate.addView(voiceContainer)
        translate.addView(
            text("Chất lượng video lồng tiếng (từ link)", 15f, R.color.text_primary).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(14) }
            },
        )
        val qualityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(R.color.surface_muted, null, 12)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        qualityButtons = DubVideoQuality.entries.associateWith { quality ->
            Button(this).apply {
                text = quality.label
                isAllCaps = false
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                )
                setOnClickListener {
                    AppSettings.setDubVideoQuality(this@MainActivity, quality)
                    refreshQualityButtons()
                }
            }.also { qualityRow.addView(it) }
        }
        translate.addView(qualityRow)
        translate.addView(
            text(
                "App lấy luồng hình H264 cao nhất không vượt mức chọn; video không có " +
                    "mức đó thì lấy mức gần nhất còn lại và báo chất lượng thực tế. " +
                    "File video trên máy giữ nguyên chất lượng gốc.",
                13f, R.color.text_secondary,
            ),
        )
        translate.addView(
            text("Phụ đề ghép vào video (phụ đề mềm)", 15f, R.color.text_primary).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(14) }
            },
        )
        for (mode in SubtitleMode.entries) {
            val modeButton = secondaryButton(mode.label) {
                AppSettings.setSubtitleMode(this, mode)
                refreshSubtitleButtons()
            }
            subtitleButtons = subtitleButtons + (mode to modeButton)
            translate.addView(modeButton)
        }
        translate.addView(
            text(
                "Phụ đề mềm là track chữ tắt/bật được trong trình phát (VLC, MX Player), " +
                    "không đốt cứng vào hình. Một số trình phát mặc định có thể bỏ qua " +
                    "track phụ đề MP4; file SRT rời vẫn được xuất kèm.",
                13f, R.color.text_secondary,
            ),
        )

        // Link
        val link = sectionCard("Link video/audio")
        switchRow(
            link,
            "Chỉ tải khi có Wi-Fi",
            "Áp dụng cho tải nội dung từ link, tải model nhận dạng, giọng Piper và model dịch offline.",
            AppSettings.linkWifiOnly(this),
        ) { value -> AppSettings.setLinkWifiOnly(this, value) }
        switchRow(
            link,
            "Giữ file tạm sau khi xử lý",
            "Mặc định xóa file đã tải từ link sau khi chuyển thành chữ xong.",
            AppSettings.keepTempLinkFile(this),
        ) { value -> AppSettings.setKeepTempLinkFile(this, value) }

        // Dữ liệu trên máy
        val data = sectionCard("Dữ liệu trên máy")
        settingsInfo = text("", 14f, R.color.text_secondary).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        data.addView(settingsInfo)
        data.addView(secondaryButton("Xóa toàn bộ lịch sử") {
            AlertDialog.Builder(this)
                .setTitle("Xóa toàn bộ lịch sử?")
                .setMessage("Mọi bản ghi đã lưu trên máy sẽ bị xóa. Không khôi phục được.")
                .setPositiveButton("Xóa hết") { _, _ ->
                    TranscriptStore(this).deleteAll()
                    currentTranscript = null
                    resultCard.visibility = View.GONE
                    refreshSettingsInfo()
                    toast("Đã xóa toàn bộ lịch sử.")
                }
                .setNegativeButton("Không", null)
                .show()
        })
        data.addView(secondaryButton("Quyền micro") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                openAppSettings()
            } else {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            }
        }.apply { setTextColor(color(R.color.accent)) })

        // Cập nhật
        val update = sectionCard("Cập nhật ứng dụng")
        update.addView(
            text(
                "Phiên bản đang dùng: ${UpdateChecker.currentVersionName(this)} " +
                    "(${UpdateChecker.currentVersionCode(this)}). Bản mới lấy từ GitHub " +
                    "Release Bscaobason/NgheRaChu, ký cùng khóa nên cài đè giữ nguyên lịch sử.",
                14f, R.color.text_secondary,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(10) }
            },
        )
        switchRow(
            update,
            "Tự kiểm tra cập nhật",
            "Kiểm tra tối đa 1 lần/ngày khi mở app. Chỉ hỏi GitHub phiên bản mới nhất.",
            AppSettings.autoCheckUpdate(this),
        ) { value -> AppSettings.setAutoCheckUpdate(this, value) }
        update.addView(primaryButton("Kiểm tra cập nhật") {
            checkForUpdate(manual = true)
        })
        updateStatus = text("", 14f, R.color.text_secondary).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        update.addView(updateStatus)
        installUpdateButton = primaryButton("Cài bản đã tải") {
            downloadedUpdate?.let { installUpdate(it) }
        }.apply { visibility = View.GONE }
        update.addView(installUpdateButton)

        // Giới thiệu
        val about = sectionCard("Giới thiệu")
        val aboutHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        aboutHeader.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
        })
        val aboutTitle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(14) }
        }
        aboutTitle.addView(text("NgheRaChữ", 22f, R.color.text_primary, bold = true))
        aboutTitle.addView(
            text(
                "Phiên bản ${UpdateChecker.currentVersionName(this)} · Tác giả: Dr Sơn",
                14f, R.color.text_secondary,
            ),
        )
        aboutHeader.addView(aboutTitle)
        about.addView(aboutHeader)
        about.addView(
            text(
                "Chuyển video/audio tiếng Việt và tiếng Anh thành văn bản ngay trên điện thoại, " +
                    "dùng TinyASR của Telegram và Silero VAD. Từ bản 1.2.0 model Anh–Việt " +
                    "tải lần đầu cho APK nhẹ, tải xong chạy offline; cập nhật từ bản cũ " +
                    "thì model đã có sẵn được dùng luôn.\n\n" +
                    "Riêng tư: nhận dạng chạy hoàn toàn trên máy. Âm thanh ghi trực tiếp và file " +
                    "trên máy không rời khỏi điện thoại. Dịch Offline ML Kit cũng chạy trên máy; " +
                    "chỉ khi anh chọn dịch Gemini, văn bản đoạn mới được gửi lên Google bằng " +
                    "API key riêng của anh (key lưu mã hóa trong máy). Mạng còn dùng khi tải model " +
                    "lần đầu, khi anh dán " +
                    "link để tải nội dung, hoặc kiểm tra/tải bản cập nhật.\n\n" +
                    "Xem trực tiếp trong app từ thẻ kết quả (link YouTube/file): " +
                    "phụ đề song ngữ/bản dịch/gốc đè lên hình, tiếng lồng đọc theo " +
                    "từng đoạn, không cần ghép MP4 mới xem được. Xem link cần mạng; " +
                    "phải nhận dạng (và dịch, nếu muốn tiếng lồng) xong trước, " +
                    "không dịch thời gian thực.\n\n" +
                    "Dịch Anh–Việt (ML Kit offline hoặc Gemini 3.5 Flash-Lite, " +
                    "tự chuyển 3.1 nếu tài khoản chưa được cấp; lưu được nhiều " +
                    "API key Gemini, key hết hạn mức/không dùng được app tự " +
                    "chuyển key khác), tạo MP4 lưu ở " +
                    "Downloads/NgheRaChu với âm thanh chọn được: lồng tiếng, tiếng gốc, " +
                    "hoặc cả hai track chọn khi xem (lồng tiếng mặc định); chất lượng " +
                    "video 360p–1080p/Cao nhất và phụ đề mềm (track chữ tắt/bật được " +
                    "trong VLC/MX Player, không hardsub). Một số trình phát mặc định " +
                    "chỉ phát track tiếng đầu tiên.\n\n" +
                    "Link YouTube/SoundCloud/PeerTube/Bandcamp dùng NewPipeExtractor, chỉ lấy " +
                    "luồng tiếng. Chỉ dùng với nội dung anh có quyền sử dụng.\n\n" +
                    "Giọng đọc chọn riêng từng ngôn ngữ đích trong Cài đặt: giọng " +
                    "hệ thống của máy hoặc giọng Piper ONNX tải thêm lần đầu " +
                    "(khoảng 67 MB/giọng, chạy offline). Giọng tiếng Việt " +
                    "Vais1000 dùng dữ liệu VAIS-1000 (CC BY 4.0); giọng Anh " +
                    "Kristin (public domain), John (CC0). Anh cũng nhập " +
                    "được giọng Piper riêng từ file .onnx + .onnx.json " +
                    "hoặc link Google Drive công khai trong Cài đặt; " +
                    "giọng tự nhập do anh tự chịu trách nhiệm quyền sử " +
                    "dụng.\n\n" +
                    "Mã nguồn mở GPL-3.0. TinyASR: GPL-3.0-or-later · Silero VAD: MIT · " +
                    "NewPipeExtractor: GPL-3.0 · sherpa-onnx: Apache-2.0 · " +
                    "Piper/espeak-ng: GPL-3.0.",
                14f, R.color.text_secondary,
            ).apply {
                setLineSpacing(0f, 1.35f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(14) }
            },
        )
        about.addView(secondaryButton("Mở mã nguồn trên GitHub") {
            openUrl(UpdateChecker.REPO_URL)
        }.apply { setTextColor(color(R.color.accent)) })

        return pane
    }

    private fun refreshBeamButtons() {
        val current = AppSettings.beam(this)
        for ((beam, button) in beamButtons) {
            val selected = beam == current
            button.background = if (selected) {
                rounded(R.color.surface, R.color.border, 9)
            } else {
                rounded(android.R.color.transparent, null, 9)
            }
            button.setTextColor(
                color(if (selected) R.color.text_primary else R.color.text_secondary),
            )
            button.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun refreshSettingsInfo() {
        if (!::settingsInfo.isInitialized) return
        refreshBeamButtons()
        refreshTranslateEngineButtons()
        refreshGeminiKeyStatus()
        refreshTranslateModelStatus()
        refreshQualityButtons()
        refreshSubtitleButtons()
        refreshAudioModeButtons()
        refreshVoiceSection()
        refreshModelStatus()
        selectLang(langChoice)
        val store = TranscriptStore(this)
        val historyCount = store.list().size
        val modelInfo = ModelInstaller.installedInfo(this)
        val modelLines = modelInfo.joinToString("\n") { (label, bytes) ->
            "  · Model $label: ${if (bytes > 0) LinkResolver.formatBytes(bytes) else "chưa tải"}"
        }
        val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        settingsInfo.text =
            "Lịch sử: $historyCount mục · ${LinkResolver.formatBytes(store.totalBytes())}\n" +
                "Model trên máy: ${LinkResolver.formatBytes(ModelInstaller.totalInstalledBytes(this))}\n" +
                modelLines + "\n" +
                "Quyền micro: ${if (micGranted) "đã cấp" else "chưa cấp"}"
    }

    private fun modelStatusText(): String {
        fun line(spec: ModelInstaller.ModelSpec): String {
            val bytes = ModelInstaller.installedBytes(this, spec)
            return if (ModelInstaller.isInstalled(this, spec)) {
                "✓ Model ${spec.label}: đã tải (${LinkResolver.formatBytes(bytes)})"
            } else {
                "✗ Model ${spec.label}: chưa tải " +
                    "(khoảng ${LinkResolver.formatBytes(spec.approxGzipBytes)})"
            }
        }
        return listOf(
            line(ModelInstaller.VI),
            line(ModelInstaller.EN),
            line(ModelInstaller.VAD),
            line(ModelInstaller.LID),
        ).joinToString("\n")
    }

    private fun refreshModelStatus() {
        if (::modelSettingsStatus.isInitialized) {
            modelSettingsStatus.text = modelStatusText()
        }
    }

    private fun renderModelDownloadState(state: ModelDownloadState) {
        val running = state is ModelDownloadState.Running
        if (::modelSettingsProgress.isInitialized) {
            modelSettingsProgress.visibility = if (running) View.VISIBLE else View.GONE
            if (state is ModelDownloadState.Running) {
                modelSettingsProgress.progress = (state.progress * 100).toInt()
            }
        }
        if (::cancelModelSettingsButton.isInitialized) {
            cancelModelSettingsButton.visibility =
                if (running) View.VISIBLE else View.GONE
        }
        modelSettingsDownloadButtons.forEach { it.isEnabled = !running }
        when (state) {
            is ModelDownloadState.Running -> {
                if (::modelSettingsStatus.isInitialized) {
                    modelSettingsStatus.text = state.stage +
                        " ${(state.progress * 100).toInt()}%"
                }
            }
            is ModelDownloadState.Done -> {
                refreshModelStatus()
                toast(state.message)
            }
            is ModelDownloadState.Error -> {
                refreshModelStatus()
                toast(state.message)
            }
            is ModelDownloadState.Cancelled -> {
                refreshModelStatus()
                toast("Đã hủy tải model.")
            }
            is ModelDownloadState.Idle -> refreshModelStatus()
        }
    }

    private fun confirmDeleteModel(spec: ModelInstaller.ModelSpec) {
        if (!ModelInstaller.isInstalled(this, spec)) {
            toast("Model ${spec.label} chưa tải.")
            return
        }
        if (JobManager.isRunning || liveRecorder?.isRunning == true) {
            toast("Đang xử lý/ghi, hãy chờ xong rồi xóa model.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Xóa model ${spec.label}?")
            .setMessage(
                "Giải phóng ${LinkResolver.formatBytes(ModelInstaller.installedBytes(this, spec))}. " +
                    "Khi cần dùng lại, app sẽ tải lại model này.",
            )
            .setPositiveButton("Xóa") { _, _ ->
                ModelInstaller.deleteLanguage(this, spec)
                refreshSettingsInfo()
                toast("Đã xóa model ${spec.label}.")
            }
            .setNegativeButton("Không", null)
            .show()
    }

    private fun confirmDeleteAllModels() {
        if (JobManager.isRunning || liveRecorder?.isRunning == true) {
            toast("Đang xử lý/ghi, hãy chờ xong rồi xóa model.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Xóa toàn bộ model?")
            .setMessage(
                "Giải phóng ${LinkResolver.formatBytes(ModelInstaller.totalInstalledBytes(this))}. " +
                    "Lần dùng sau app cần tải lại model mới nhận dạng được.",
            )
            .setPositiveButton("Xóa hết") { _, _ ->
                ModelInstaller.deleteAll(this)
                refreshSettingsInfo()
                toast("Đã xóa toàn bộ model.")
            }
            .setNegativeButton("Không", null)
            .show()
    }

    /**
     * Kiểm model đủ cho [choice] trước khi xử lý/ghi. Thiếu thì hiện hộp
     * thoại dẫn tải ngay (không crash, không bắt đầu job).
     */
    private fun ensureModelOrGuide(choice: LangChoice): Boolean {
        val missing = ModelInstaller.missingFor(this, choice)
        if (missing.isEmpty()) return true
        val wantVi = missing.any { it.id == "vi" } || choice == LangChoice.AUTO
        val wantEn = missing.any { it.id == "en" } || choice == LangChoice.AUTO
        val plan = ModelInstaller.downloadPlan(this, wantVi, wantEn)
        val names = missing.joinToString(", ") { it.label }
        AlertDialog.Builder(this)
            .setTitle("Chưa tải model nhận dạng")
            .setMessage(
                "Cần model $names (khoảng " +
                    "${LinkResolver.formatBytes(ModelInstaller.planApproxBytes(plan))}). " +
                    "Từ bản 1.2.0 model không nằm trong APK để app nhẹ; " +
                    "tải một lần rồi dùng offline như cũ.",
            )
            .setPositiveButton("Tải model ngay") { _, _ ->
                ModelDownloadManager.start(this, wantVi, wantEn)
                // Tiến độ/hủy tải nằm ở Cài đặt → Model nhận dạng.
                selectTab(Tab.SETTINGS)
            }
            .setNeutralButton("Mở Cài đặt") { _, _ -> selectTab(Tab.SETTINGS) }
            .setNegativeButton("Để sau", null)
            .show()
        return false
    }

    private fun refreshQualityButtons() {
        val current = AppSettings.dubVideoQuality(this)
        for ((quality, button) in qualityButtons) {
            val selected = quality == current
            button.background = if (selected) {
                rounded(R.color.surface, R.color.border, 9)
            } else {
                rounded(android.R.color.transparent, null, 9)
            }
            button.setTextColor(
                color(if (selected) R.color.text_primary else R.color.text_secondary),
            )
            button.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun refreshSubtitleButtons() {
        val current = AppSettings.subtitleMode(this)
        for ((mode, button) in subtitleButtons) {
            val selected = mode == current
            button.text = (if (selected) "✓ " else "") + mode.label
            button.setTextColor(color(if (selected) R.color.accent else R.color.text_primary))
            button.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun refreshAudioModeButtons() {
        val current = AppSettings.audioMode(this)
        for ((mode, button) in audioModeButtons) {
            val selected = mode == current
            button.text = (if (selected) "✓ " else "") + mode.label
            button.setTextColor(color(if (selected) R.color.accent else R.color.text_primary))
            button.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        if (::dubButton.isInitialized) dubButton.text = current.buttonLabel
    }


    // ---------------------------------------------------------- giọng đọc

    /** Dựng lại mục Giọng đọc: riêng tiếng Việt đích và English đích. */
    private fun refreshVoiceSection() {
        if (!::voiceContainer.isInitialized) return
        driveLinkInput?.text?.toString()?.let { driveVoiceLinkText = it }
        voiceContainer.removeAllViews()
        for (langCode in listOf("vi", "en")) {
            val langLabel = if (langCode == "vi") "Đọc tiếng Việt" else "Đọc English"
            voiceContainer.addView(
                text(langLabel, 15f, R.color.text_primary, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(14) }
                },
            )
            val source = AppSettings.voiceSource(this, langCode)
            // Thanh nguồn gọn một hàng: Giọng hệ thống | Piper ONNX.
            val sourceRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = rounded(R.color.surface_muted, null, 12)
                setPadding(dp(3), dp(3), dp(3), dp(3))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) }
            }
            for (option in VoiceSource.entries) {
                val selected = option == source
                sourceRow.addView(Button(this).apply {
                    text = option.label
                    isAllCaps = false
                    textSize = 14f
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                    )
                    background = if (selected) {
                        rounded(R.color.surface, R.color.border, 9)
                    } else {
                        rounded(android.R.color.transparent, null, 9)
                    }
                    setTextColor(
                        color(
                            if (selected) {
                                R.color.text_primary
                            } else {
                                R.color.text_secondary
                            },
                        ),
                    )
                    typeface = if (selected) {
                        Typeface.DEFAULT_BOLD
                    } else {
                        Typeface.DEFAULT
                    }
                    setOnClickListener {
                        AppSettings.setVoiceSource(
                            this@MainActivity, langCode, option,
                        )
                        if (option == VoiceSource.PIPER) {
                            val voice = AppSettings.piperVoice(
                                this@MainActivity, langCode,
                            )
                            if (!PiperVoiceStore.isInstalled(
                                    this@MainActivity, voice,
                                )
                            ) {
                                toast(
                                    "Giọng Piper ${voice.label} chưa tải. " +
                                        "Bấm “Đổi giọng” rồi “Tải” để tải " +
                                        "khoảng " +
                                        "${voice.approxBytes / 1_000_000} MB.",
                                )
                            }
                        }
                        refreshVoiceSection()
                    }
                })
            }
            voiceContainer.addView(sourceRow)
            if (source == VoiceSource.SYSTEM) {
                buildSystemVoiceSummary(langCode)
            } else {
                buildPiperVoiceSummary(langCode)
            }
        }
        buildCustomVoiceSection()
        buildVoiceErrorLogSection()
        // Nạp danh sách giọng hệ thống một lần (ngoài UI thread).
        if (systemVoicesCache.isEmpty()) {
            Thread {
                val loaded = mapOf(
                    "vi" to SystemVoices.listForLang(this, "vi"),
                    "en" to SystemVoices.listForLang(this, "en"),
                )
                systemVoicesCache = loaded
                runOnUiThread { refreshVoiceSection() }
            }.start()
        }
    }

    /** Nút nhỏ gọn trong hàng giọng đang chọn / hộp thoại chọn giọng. */
    private fun smallVoiceButton(
        label: String,
        colorRes: Int = R.color.accent,
        onClick: () -> Unit,
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setTextColor(color(colorRes))
            background = rounded(R.color.surface_muted, null, 10)
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(40)
            minimumHeight = dp(40)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(6) }
            setOnClickListener { onClick() }
        }
    }

    /**
     * Một hàng gọn duy nhất cho giọng đang chọn: tên giọng + Nghe thử +
     * Đổi giọng. Danh sách đầy đủ nằm trong hộp thoại khi bấm Đổi giọng,
     * không bày hàng chục nút lớn trong Cài đặt nữa.
     */
    private fun currentVoiceRow(
        label: String,
        onPreview: () -> Unit,
        onChange: () -> Unit,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(R.color.surface, R.color.border, 12)
            setPadding(dp(12), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        row.addView(text(label, 15f, R.color.text_primary).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            )
        })
        row.addView(smallVoiceButton("Nghe thử") { onPreview() })
        row.addView(smallVoiceButton("Đổi giọng") { onChange() })
        return row
    }

    /** Hàng gọn trong hộp thoại chọn giọng: nhãn + dấu ✓ nếu đang chọn. */
    private fun voicePickerRow(
        label: String,
        selected: Boolean,
        onClick: () -> Unit,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            setOnClickListener { onClick() }
        }
        row.addView(
            text(
                label, 15f,
                if (selected) R.color.accent else R.color.text_primary,
                bold = selected,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                )
            },
        )
        row.addView(text(
            if (selected) "✓" else "", 16f, R.color.accent, bold = true,
        ).apply {
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                dp(28), LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        })
        return row
    }

    /** Hộp thoại danh sách giọng cuộn được, hàng gọn. */
    private fun showVoicePickerDialog(
        title: String,
        content: LinearLayout,
    ): AlertDialog {
        val scroll = ScrollView(this).apply { addView(content) }
        return AlertDialog.Builder(this)
            .setTitle(title)
            .setView(scroll)
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun buildSystemVoiceSummary(langCode: String) {
        val voices = systemVoicesCache[langCode]
        if (voices == null) {
            voiceContainer.addView(
                text("Đang đọc danh sách giọng của máy…", 13f, R.color.text_secondary),
            )
            return
        }
        if (voices.isEmpty()) {
            voiceContainer.addView(
                text(
                    "Máy chưa có giọng đọc " +
                        (if (langCode == "vi") "tiếng Việt" else "tiếng Anh") +
                        ". Hãy cài giọng trong Cài đặt hệ thống → Chuyển văn " +
                        "bản thành giọng nói, hoặc dùng Piper ONNX.",
                    13f, R.color.text_secondary,
                ),
            )
            return
        }
        val saved = AppSettings.systemVoiceName(this, langCode)
        val (picked, missing) = VoiceLogic.pickSystemVoice(
            voices.map { it.name }, saved,
        )
        if (missing) {
            voiceContainer.addView(
                text(
                    "Giọng đã chọn trước đây không còn trên máy, app sẽ dùng " +
                        "giọng mặc định. Bấm “Đổi giọng” để chọn lại.",
                    13f, R.color.danger,
                ),
            )
        }
        val currentLabel = voices.firstOrNull { it.name == picked }?.label
            ?: "Mặc định của máy"
        voiceContainer.addView(currentVoiceRow(
            label = currentLabel,
            onPreview = { previewSystemVoice(langCode) },
            onChange = { showSystemVoicePicker(langCode, voices, picked) },
        ))
    }

    /** Danh sách giọng hệ thống trong hộp thoại: bấm hàng là chọn + nghe thử. */
    private fun showSystemVoicePicker(
        langCode: String,
        voices: List<SystemVoices.Info>,
        picked: String?,
    ) {
        var dialog: AlertDialog? = null
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        content.addView(voicePickerRow("Mặc định của máy", picked == null) {
            AppSettings.setSystemVoiceName(this, langCode, null)
            dialog?.dismiss()
            refreshVoiceSection()
            previewSystemVoice(langCode)
        })
        for (voice in voices) {
            content.addView(voicePickerRow(voice.label, voice.name == picked) {
                AppSettings.setSystemVoiceName(this, langCode, voice.name)
                dialog?.dismiss()
                refreshVoiceSection()
                previewSystemVoice(langCode)
            })
        }
        dialog = showVoicePickerDialog(
            if (langCode == "vi") {
                "Chọn giọng đọc tiếng Việt"
            } else {
                "Chọn giọng đọc English"
            },
            content,
        )
    }

    private fun piperVoiceStatusText(voice: PiperVoice): String {
        val installed = PiperVoiceStore.isInstalled(this, voice)
        return when {
            voice.custom && installed ->
                "giọng của anh · đã tải ${LinkResolver.formatBytes(
                    PiperVoiceStore.installedBytes(this, voice),
                )}"
            installed ->
                "đã tải ${LinkResolver.formatBytes(
                    PiperVoiceStore.installedBytes(this, voice),
                )}"
            else -> "chưa tải · khoảng ${voice.approxBytes / 1_000_000} MB"
        }
    }

    private fun buildPiperVoiceSummary(langCode: String) {
        val chosen = AppSettings.piperVoice(this, langCode)
        val chosenInstalled = PiperVoiceStore.isInstalled(this, chosen)
        voiceContainer.addView(currentVoiceRow(
            label = "${chosen.label}\n${piperVoiceStatusText(chosen)}",
            onPreview = {
                if (chosenInstalled) {
                    previewPiperVoice(chosen)
                } else {
                    toast(
                        "Giọng ${chosen.label} chưa tải. Bấm “Đổi giọng” " +
                            "rồi “Tải” để tải khoảng " +
                            "${chosen.approxBytes / 1_000_000} MB.",
                    )
                }
            },
            onChange = { showPiperVoicePicker(langCode) },
        ))
        if (chosen.custom && chosenInstalled &&
            !PiperVoiceStore.hasPronunciationData(this, chosen)
        ) {
            val standard = PiperCatalog.defaultFor(langCode)
            voiceContainer.addView(
                text(
                    "Giọng này cần dữ liệu phát âm dùng chung: hãy tải " +
                        "giọng chuẩn ${standard.label} một lần (trong " +
                        "“Đổi giọng”) rồi giọng này dùng được.",
                    12f, R.color.danger,
                ),
            )
        }
        // Tiến độ tải giọng Piper của ngôn ngữ này, hiện ngay dưới hàng
        // giọng đang chọn kèm nút hủy, không cần mở hộp thoại.
        val downloading = voiceDownloading?.let {
            PiperVoiceStore.find(this, it)
        }
        if (downloading != null && downloading.langCode == langCode) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) }
            }
            val status = text(
                voiceDownloadStatusText.ifEmpty {
                    "Đang tải giọng ${downloading.label}…"
                },
                13f, R.color.text_secondary,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                )
            }
            voiceDownloadStatusView = status
            row.addView(status)
            row.addView(smallVoiceButton("Hủy tải", R.color.danger) {
                voiceDownloadCancel.set(true)
                voiceDownloadStatusText = "Đang hủy tải giọng…"
                voiceDownloadStatusView?.text = voiceDownloadStatusText
            })
            voiceContainer.addView(row)
        }
    }

    /**
     * Danh sách giọng Piper (chuẩn + tự nhập) trong hộp thoại: bấm hàng
     * là chọn (đã tải thì nghe thử luôn và đóng), tải/xóa/đổi tên bằng
     * nút nhỏ ngay trong từng hàng.
     */
    private fun showPiperVoicePicker(langCode: String) {
        var dialog: AlertDialog? = null
        val chosen = AppSettings.piperVoice(this, langCode)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        for (voice in PiperVoiceStore.allForLang(this, langCode)) {
            val installed = PiperVoiceStore.isInstalled(this, voice)
            val selected = voice.id == chosen.id
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
                isClickable = true
                setOnClickListener {
                    AppSettings.setPiperVoice(this@MainActivity, voice)
                    if (installed) {
                        dialog?.dismiss()
                        refreshVoiceSection()
                        previewPiperVoice(voice)
                    } else {
                        refreshVoiceSection()
                        toast(
                            "Đã chọn giọng ${voice.label}, giọng chưa tải. " +
                                "Bấm “Tải” ngay trong danh sách này.",
                        )
                        dialog?.dismiss()
                        showPiperVoicePicker(langCode)
                    }
                }
            }
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(
                text(
                    "${voice.label} · ${piperVoiceStatusText(voice)}", 15f,
                    if (selected) R.color.accent else R.color.text_primary,
                    bold = selected,
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                    )
                },
            )
            titleRow.addView(text(
                if (selected) "✓" else "", 16f, R.color.accent, bold = true,
            ).apply {
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    dp(28), LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            })
            item.addView(titleRow)
            item.addView(text(voice.licenseNote, 12f, R.color.text_secondary))
            if (voice.custom && installed &&
                !PiperVoiceStore.hasPronunciationData(this, voice)
            ) {
                val standard = PiperCatalog.defaultFor(langCode)
                item.addView(
                    text(
                        "Cần dữ liệu phát âm dùng chung: tải giọng chuẩn " +
                            "${standard.label} một lần rồi giọng này dùng được.",
                        12f, R.color.danger,
                    ),
                )
            }
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(6) }
            }
            // Đẩy các nút hành động sang phải, hàng vẫn gọn một dòng.
            actions.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                )
            })
            if (!installed) {
                if (voiceDownloading == voice.id) {
                    actions.addView(smallVoiceButton("Hủy tải", R.color.danger) {
                        voiceDownloadCancel.set(true)
                        dialog?.dismiss()
                        refreshVoiceSection()
                    })
                } else {
                    actions.addView(smallVoiceButton("Tải") {
                        dialog?.dismiss()
                        downloadPiperVoice(voice)
                    })
                }
            } else {
                actions.addView(smallVoiceButton("Nghe thử") {
                    previewPiperVoice(voice)
                })
                if (voice.custom) {
                    actions.addView(smallVoiceButton(
                        "Đổi tên", R.color.text_primary,
                    ) {
                        dialog?.dismiss()
                        renameCustomVoice(voice)
                    })
                }
                actions.addView(smallVoiceButton("Xóa", R.color.danger) {
                    dialog?.dismiss()
                    if (voice.custom) {
                        confirmDeleteCustomVoice(voice)
                    } else {
                        PiperVoiceStore.delete(this@MainActivity, voice)
                        toast("Đã xóa giọng ${voice.label} khỏi máy.")
                        refreshVoiceSection()
                    }
                })
            }
            item.addView(actions)
            content.addView(item)
        }
        dialog = showVoicePickerDialog(
            if (langCode == "vi") {
                "Chọn giọng Piper tiếng Việt"
            } else {
                "Chọn giọng Piper English"
            },
            content,
        )
    }

    private fun downloadPiperVoice(voice: PiperVoice) {
        if (voiceDownloading != null) {
            toast("Đang tải một giọng khác, hãy chờ xong hoặc hủy trước.")
            return
        }
        voiceDownloading = voice.id
        voiceDownloadCancel.set(false)
        voiceDownloadStatusText = "Đang tải giọng ${voice.label}…"
        refreshVoiceSection()
        toast("Đang tải giọng ${voice.label}…")
        Thread {
            try {
                PiperVoiceStore.download(
                    this, voice,
                    isCancelled = { voiceDownloadCancel.get() },
                ) { done, total, extracting ->
                    runOnUiThread {
                        voiceDownloadStatusText = when {
                            extracting ->
                                "Đang giải nén giọng ${voice.label}…"
                            total > 0 ->
                                "Đang tải giọng ${voice.label}: " +
                                    "${done * 100 / total}% (" +
                                    "${LinkResolver.formatBytes(done)} / " +
                                    "${LinkResolver.formatBytes(total)})"
                            else ->
                                "Đang tải giọng ${voice.label}: " +
                                    LinkResolver.formatBytes(done)
                        }
                        voiceDownloadStatusView?.text =
                            voiceDownloadStatusText
                    }
                }
                runOnUiThread {
                    voiceDownloading = null
                    voiceDownloadStatusText = ""
                    toast("Đã tải xong giọng ${voice.label}.")
                    refreshVoiceSection()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    voiceDownloading = null
                    voiceDownloadStatusText = ""
                    toast(e.message ?: "Tải giọng lỗi. Hãy thử lại.")
                    refreshVoiceSection()
                }
            } finally {
                voiceDownloading = null
            }
        }.start()
    }

    /** Nhật ký lỗi giọng đọc gần nhất + nút xóa, để có dữ kiện sửa lỗi. */
    private fun buildVoiceErrorLogSection() {
        voiceContainer.addView(
            text("Nhật ký lỗi giọng đọc", 15f, R.color.text_primary, bold = true)
                .apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(18) }
                },
        )
        voiceContainer.addView(
            text(
                "Ghi giai đoạn mở/tạo tiếng Piper gần nhất. Nếu app bị " +
                    "văng khi nghe thử/lồng tiếng, mở lại Cài đặt xem " +
                    "dòng cuối cùng rồi chụp gửi để sửa đúng chỗ.",
                13f, R.color.text_secondary,
            ),
        )
        voiceContainer.addView(
            text(VoiceErrorLog.read(this), 12f, R.color.text_secondary)
                .apply {
                    background = rounded(R.color.surface_muted, null, 12)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(8) }
                },
        )
        voiceContainer.addView(secondaryButton("Xóa nhật ký lỗi giọng đọc") {
            VoiceErrorLog.clear(this)
            refreshVoiceSection()
        })
    }

    private fun previewSystemVoice(langCode: String) {
        Thread {
            val latch = java.util.concurrent.CountDownLatch(1)
            var status = android.speech.tts.TextToSpeech.ERROR
            val tts = android.speech.tts.TextToSpeech(applicationContext) { s ->
                status = s
                latch.countDown()
            }
            try {
                if (!latch.await(15, java.util.concurrent.TimeUnit.SECONDS) ||
                    status != android.speech.tts.TextToSpeech.SUCCESS
                ) {
                    runOnUiThread { toast("Không khởi động được giọng đọc của máy.") }
                    return@Thread
                }
                val saved = AppSettings.systemVoiceName(this, langCode)
                val picked = saved?.let { name ->
                    tts.voices.orEmpty().firstOrNull { it.name == name }
                }
                if (picked != null) {
                    tts.voice = picked
                } else {
                    tts.setLanguage(
                        if (langCode == "vi") java.util.Locale("vi", "VN")
                        else java.util.Locale.US,
                    )
                }
                tts.speak(
                    VoiceLogic.sampleText(langCode),
                    android.speech.tts.TextToSpeech.QUEUE_FLUSH,
                    null,
                    "preview-$langCode",
                )
                Thread.sleep(6000)
            } catch (_: Exception) {
            } finally {
                try {
                    tts.shutdown()
                } catch (_: Exception) {
                }
            }
        }.start()
    }

    private fun previewPiperVoice(voice: PiperVoice) {
        toast("Đang tạo tiếng nghe thử ${voice.label}…")
        VoiceErrorLog.log(this, "Nghe thử giọng ${voice.label}: bắt đầu.")
        Thread {
            var synth: PiperSynth? = null
            try {
                synth = PiperSynth(this, voice)
                val (samples, sampleRate) = synth.synthesize(
                    VoiceLogic.sampleText(voice.langCode), 1.0f,
                )
                VoiceErrorLog.log(
                    this,
                    "Nghe thử giọng ${voice.label}: tạo tiếng OK " +
                        "(${samples.size} mẫu, $sampleRate Hz).",
                )
                VoicePreview.playPcm(samples, sampleRate) { error ->
                    VoiceErrorLog.log(
                        this,
                        "Nghe thử giọng ${voice.label}: $error",
                    )
                    runOnUiThread { toast(error) }
                }
            } catch (e: Throwable) {
                // Bắt cả Error phía Kotlin; native đã được kiểm tra
                // hợp lệ trước khi gọi nên không còn đường _Exit.
                VoiceErrorLog.log(
                    this,
                    "Nghe thử giọng ${voice.label}: lỗi — " +
                        (e.message ?: e.javaClass.simpleName),
                )
                runOnUiThread {
                    toast(
                        "Không đọc thử được giọng ${voice.label}: " +
                            (e.message ?: e.javaClass.simpleName) +
                            " Chi tiết trong Nhật ký lỗi giọng đọc.",
                    )
                    refreshVoiceSection()
                }
            } finally {
                synth?.shutdown()
            }
        }.start()
    }

    // ------------------------------------------- giọng Piper tự nhập

    private fun setCustomVoiceStatus(message: String) {
        customVoiceStatusText = message
        runOnUiThread { customVoiceStatusView?.text = message }
    }

    /** Mục nhập giọng Piper từ file hoặc link Google Drive. */
    private fun buildCustomVoiceSection() {
        voiceContainer.addView(
            text("Giọng Piper của anh", 15f, R.color.text_primary, bold = true)
                .apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(18) }
                },
        )
        voiceContainer.addView(
            text(
                "Nhập giọng Piper (.onnx + .onnx.json) từ file trên máy, " +
                    "hoặc dán link thư mục/file Google Drive công khai để " +
                    "app tự tải về. Giọng nhập hiện trong hộp thoại “Đổi " +
                    "giọng” của Piper " +
                    "theo ngôn ngữ của giọng. Anh tự chịu trách nhiệm về " +
                    "quyền sử dụng giọng mình nhập.",
                13f, R.color.text_secondary,
            ),
        )
        voiceContainer.addView(
            secondaryButton("Nhập giọng từ file (.onnx + .onnx.json)") {
                pickVoiceFiles()
            }.apply { setTextColor(color(R.color.accent)) },
        )
        if (pendingVoicePickName != null) {
            voiceContainer.addView(
                text(
                    "Đã chọn ${pendingVoicePickName}. Bấm “Nhập giọng từ " +
                        "file” lần nữa để chọn file còn lại của cặp.",
                    13f, R.color.accent,
                ),
            )
        }
        val input = EditText(this).apply {
            hint = "Dán link thư mục/file Google Drive chứa giọng Piper…"
            setSingleLine(false)
            maxLines = 3
            textSize = 15f
            setText(driveVoiceLinkText)
            setTextColor(color(R.color.text_primary))
            setHintTextColor(color(R.color.text_secondary))
            background = rounded(R.color.surface_muted, null, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        driveLinkInput = input
        voiceContainer.addView(input)
        val driveButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        driveButtons.addView(actionButton("Dán từ clipboard") {
            val clipboard =
                getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(this)?.toString()
            val url = LinkLogic.extractFirstUrl(clipText)
            if (url == null) {
                toast("Clipboard chưa có link Drive nào.")
            } else {
                driveVoiceLinkText = url
                input.setText(url)
                fetchDriveVoices()
            }
        })
        driveButtons.addView(actionButton("Lấy danh sách giọng") {
            driveVoiceLinkText = input.text?.toString().orEmpty()
            fetchDriveVoices()
        })
        voiceContainer.addView(driveButtons)
        customVoiceStatusView = text(
            customVoiceStatusText, 13f, R.color.text_secondary,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        voiceContainer.addView(customVoiceStatusView)
        if (customVoiceBusy != null) {
            voiceContainer.addView(secondaryButton("Hủy tải/nhập giọng") {
                customVoiceCancel.set(true)
            }.apply { setTextColor(color(R.color.danger)) })
        }
        for (pair in driveVoicePairs) {
            val already = CustomVoiceStore.exists(
                this, PiperConfigLogic.customId(pair.label),
            )
            voiceContainer.addView(
                secondaryButton(
                    (if (already) "✓ Đã có trong app: " else "Tải giọng ") +
                        "${pair.label} (${pair.onnx.name})",
                ) { downloadDriveVoicePair(pair) }.apply {
                    setTextColor(color(R.color.accent))
                },
            )
        }
    }

    private fun pickVoiceFiles() {
        if (customVoiceBusy != null) {
            toast("Đang tải/nhập một giọng khác, hãy chờ xong hoặc hủy trước.")
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_PICK_VOICE)
    }

    /** Nhận file giọng đã chọn: đủ cặp thì nhập, thiếu thì chờ lượt sau. */
    private fun handleVoicePick(uris: List<Uri>) {
        val picked = uris.map { it to displayName(it) }.toMutableList()
        pendingVoicePickUri?.let { uri ->
            picked += uri to (pendingVoicePickName ?: displayName(uri))
        }
        val jsonPick = picked.firstOrNull {
            it.second.lowercase(Locale.ROOT).endsWith(".onnx.json")
        }
        val onnxPick = picked.firstOrNull {
            val name = it.second.lowercase(Locale.ROOT)
            name.endsWith(".onnx") && !name.endsWith(".onnx.json")
        }
        if (onnxPick == null && jsonPick == null) {
            toast(
                "Chưa thấy file giọng nào. Hãy chọn cặp .onnx và " +
                    ".onnx.json cùng tên.",
            )
            return
        }
        if (onnxPick == null || jsonPick == null) {
            val only = onnxPick ?: jsonPick!!
            pendingVoicePickUri = only.first
            pendingVoicePickName = only.second
            setCustomVoiceStatus(
                "Đã chọn ${only.second}. Bấm “Nhập giọng từ file” lần " +
                    "nữa để chọn file còn lại của cặp.",
            )
            refreshVoiceSection()
            return
        }
        pendingVoicePickUri = null
        pendingVoicePickName = null
        val jsonText = try {
            contentResolver.openInputStream(jsonPick.first)?.use { input ->
                // Đọc tối đa 2 MB + 1 byte để file đặt tên nhầm không
                // làm tràn bộ nhớ.
                val buffer = ByteArray(2_000_001)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read < 0) break
                    total += read
                }
                val bytes = buffer.copyOf(total)
                if (bytes.size > 2_000_000) {
                    throw IllegalStateException(
                        "File .onnx.json quá lớn, không phải cấu hình Piper.",
                    )
                }
                String(bytes, Charsets.UTF_8)
            } ?: throw IllegalStateException("Không đọc được file .onnx.json.")
        } catch (e: Exception) {
            toast(e.message ?: "Không đọc được file .onnx.json.")
            return
        }
        val info = try {
            PiperConfigLogic.parse(jsonText)
        } catch (e: Exception) {
            toast(e.message ?: "File .onnx.json không hợp lệ.")
            return
        }
        showVoiceNameDialog(
            PiperConfigLogic.prettyName(onnxPick.second), info,
        ) { label ->
            checkDuplicateVoice(label) { finalLabel, overwrite ->
                importVoiceFromUri(
                    onnxPick.first, finalLabel, info, jsonText, overwrite,
                )
            }
        }
    }

    private fun showVoiceNameDialog(
        defaultLabel: String,
        info: PiperConfigInfo,
        onChosen: (String) -> Unit,
    ) {
        val nameInput = EditText(this).apply {
            setText(defaultLabel)
            setSelection(text.length)
            hint = "Tên giọng hiện trong app"
        }
        AlertDialog.Builder(this)
            .setTitle("Tên giọng Piper")
            .setMessage(
                "Giọng đọc " +
                    (if (info.langCode == "vi") "tiếng Việt" else "tiếng Anh") +
                    " (${info.sampleRate} Hz). Anh sửa tên hiển thị nếu muốn.",
            )
            .setView(nameInput)
            .setPositiveButton("Nhập giọng") { _, _ ->
                val label = nameInput.text?.toString()?.trim().orEmpty()
                onChosen(label.ifEmpty { defaultLabel })
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    /** Trùng tên giọng đã nhập: hỏi ghi đè, đổi tên tự động, hoặc hủy. */
    private fun checkDuplicateVoice(
        label: String,
        proceed: (String, Boolean) -> Unit,
    ) {
        if (!CustomVoiceStore.exists(this, PiperConfigLogic.customId(label))) {
            proceed(label, false)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Đã có giọng “$label”")
            .setMessage("Anh muốn ghi đè giọng cũ hay nhập thành giọng mới?")
            .setPositiveButton("Ghi đè") { _, _ -> proceed(label, true) }
            .setNeutralButton("Đổi tên mới") { _, _ ->
                var suffix = 2
                var candidate = "$label $suffix"
                while (CustomVoiceStore.exists(
                        this, PiperConfigLogic.customId(candidate),
                    )
                ) {
                    suffix++
                    candidate = "$label $suffix"
                }
                proceed(candidate, false)
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun importVoiceFromUri(
        onnxUri: Uri,
        label: String,
        info: PiperConfigInfo,
        jsonText: String,
        overwrite: Boolean,
    ) {
        customVoiceBusy = label
        customVoiceCancel.set(false)
        setCustomVoiceStatus("Đang nhập giọng $label…")
        refreshVoiceSection()
        Thread {
            val tmp = File(cacheDir, "voice-import-${System.nanoTime()}.onnx")
            try {
                contentResolver.openInputStream(onnxUri)?.use { input ->
                    tmp.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            if (customVoiceCancel.get()) {
                                throw PiperVoiceStore.VoiceDownloadException(
                                    "Đã hủy nhập giọng.",
                                )
                            }
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            done += read
                            if (done % (8 * 1024 * 1024) < buffer.size) {
                                setCustomVoiceStatus(
                                    "Đang nhập giọng $label: " +
                                        LinkResolver.formatBytes(done),
                                )
                            }
                        }
                    }
                } ?: throw IllegalStateException("Không đọc được file .onnx.")
                val voice = CustomVoiceStore.install(
                    this, label, info, jsonText, tmp, overwrite,
                )
                runOnUiThread {
                    selectCustomVoice(voice)
                    setCustomVoiceStatus(
                        "Đã nhập giọng ${voice.label}. Bấm Nghe thử ở hàng " +
                            "giọng đang chọn để kiểm tra.",
                    )
                    toast("Đã nhập giọng ${voice.label}.")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setCustomVoiceStatus(
                        e.message ?: "Nhập giọng lỗi. Hãy thử lại.",
                    )
                    toast(e.message ?: "Nhập giọng lỗi. Hãy thử lại.")
                }
            } finally {
                tmp.delete()
                customVoiceBusy = null
                runOnUiThread { refreshVoiceSection() }
            }
        }.start()
    }

    /** Chọn giọng vừa nhập làm giọng Piper của ngôn ngữ đó. */
    private fun selectCustomVoice(voice: PiperVoice) {
        AppSettings.setVoiceSource(this, voice.langCode, VoiceSource.PIPER)
        AppSettings.setPiperVoice(this, voice)
    }

    private fun renameCustomVoice(voice: PiperVoice) {
        val nameInput = EditText(this).apply {
            setText(voice.label)
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Đổi tên giọng")
            .setView(nameInput)
            .setPositiveButton("Lưu") { _, _ ->
                val label = nameInput.text?.toString()?.trim().orEmpty()
                if (label.isNotEmpty()) {
                    CustomVoiceStore.rename(this, voice, label)
                    toast("Đã đổi tên giọng thành $label.")
                    refreshVoiceSection()
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun confirmDeleteCustomVoice(voice: PiperVoice) {
        AlertDialog.Builder(this)
            .setTitle("Xóa giọng ${voice.label}?")
            .setMessage(
                "Xóa giọng anh đã nhập khỏi máy. File gốc ngoài app " +
                    "không bị ảnh hưởng.",
            )
            .setPositiveButton("Xóa") { _, _ ->
                CustomVoiceStore.delete(this, voice)
                toast("Đã xóa giọng ${voice.label} khỏi máy.")
                refreshVoiceSection()
            }
            .setNegativeButton("Không", null)
            .show()
    }

    /** Dán link Drive: thư mục thì liệt kê giọng, file lẻ thì tải file đó. */
    private fun fetchDriveVoices() {
        if (customVoiceBusy != null) {
            toast("Đang tải/nhập một giọng khác, hãy chờ xong hoặc hủy trước.")
            return
        }
        val url = LinkLogic.extractFirstUrl(driveVoiceLinkText)
        if (url == null || !DriveVoiceLogic.isDriveUrl(url)) {
            toast("Hãy dán link Google Drive (thư mục hoặc file giọng Piper).")
            return
        }
        val link = DriveVoiceLogic.parseLink(url)
        if (link == null) {
            toast(
                "Link Drive này app chưa nhận diện được. Hãy dùng link " +
                    "thư mục hoặc link file dạng drive.google.com/file/d/…",
            )
            return
        }
        when (link) {
            is DriveLink.Folder -> {
                customVoiceBusy = "drive-folder"
                customVoiceCancel.set(false)
                setCustomVoiceStatus("Đang đọc danh sách giọng trong thư mục Drive…")
                refreshVoiceSection()
                Thread {
                    try {
                        val pairs = DriveVoiceDownloader.listFolderVoices(
                            this, link.id,
                        ) { customVoiceCancel.get() }
                        runOnUiThread {
                            driveVoicePairs = pairs
                            setCustomVoiceStatus(
                                "Thư mục có ${pairs.size} giọng Piper. Bấm " +
                                    "từng giọng bên dưới để tải về máy.",
                            )
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            setCustomVoiceStatus(
                                e.message ?: "Không đọc được thư mục Drive.",
                            )
                        }
                    } finally {
                        customVoiceBusy = null
                        runOnUiThread { refreshVoiceSection() }
                    }
                }.start()
            }
            is DriveLink.SingleFile -> downloadDriveSingleFile(link.id)
        }
    }

    /** Tải một cặp giọng từ thư mục Drive rồi cài vào app. */
    private fun downloadDriveVoicePair(pair: DriveVoicePair) {
        if (customVoiceBusy != null) {
            toast("Đang tải/nhập một giọng khác, hãy chờ xong hoặc hủy trước.")
            return
        }
        checkDuplicateVoice(pair.label) { label, overwrite ->
            customVoiceBusy = label
            customVoiceCancel.set(false)
            setCustomVoiceStatus("Đang tải giọng $label từ Drive…")
            refreshVoiceSection()
            Thread {
                val tmpOnnx = File(cacheDir, "voice-drive-${pair.baseName}.onnx")
                val tmpJson = File(cacheDir, "voice-drive-${pair.baseName}.json")
                try {
                    DriveVoiceDownloader.downloadFile(
                        this, pair.json.id, tmpJson,
                        isCancelled = { customVoiceCancel.get() },
                    ) { _, _ -> }
                    val jsonText = tmpJson.readText()
                    val info = PiperConfigLogic.parse(jsonText)
                    var lastPercent = -1
                    DriveVoiceDownloader.downloadFile(
                        this, pair.onnx.id, tmpOnnx,
                        isCancelled = { customVoiceCancel.get() },
                    ) { done, total ->
                        val percent =
                            if (total > 0) (done * 100 / total).toInt() else -1
                        if (percent != lastPercent) {
                            lastPercent = percent
                            setCustomVoiceStatus(
                                if (percent >= 0) {
                                    "Đang tải giọng $label: $percent% " +
                                        "(${LinkResolver.formatBytes(done)} / " +
                                        "${LinkResolver.formatBytes(total)})"
                                } else {
                                    "Đang tải giọng $label: " +
                                        LinkResolver.formatBytes(done)
                                },
                            )
                        }
                    }
                    val voice = CustomVoiceStore.install(
                        this, label, info, jsonText, tmpOnnx, overwrite,
                    )
                    runOnUiThread {
                        selectCustomVoice(voice)
                        setCustomVoiceStatus(
                            "Đã tải xong giọng ${voice.label}. Bấm Nghe " +
                                "thử ở hàng giọng đang chọn để kiểm tra.",
                        )
                        toast("Đã tải xong giọng ${voice.label}.")
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        setCustomVoiceStatus(
                            e.message ?: "Tải giọng từ Drive lỗi. Hãy thử lại.",
                        )
                    }
                } finally {
                    tmpOnnx.delete()
                    tmpJson.delete()
                    customVoiceBusy = null
                    runOnUiThread { refreshVoiceSection() }
                }
            }.start()
        }
    }

    /**
     * Tải một file Drive đơn lẻ. Giọng cần cả cặp: tải file đầu thì giữ
     * tạm và chờ anh dán link file còn lại.
     */
    private fun downloadDriveSingleFile(fileId: String) {
        customVoiceBusy = "drive-file"
        customVoiceCancel.set(false)
        setCustomVoiceStatus("Đang tải file giọng từ Drive…")
        refreshVoiceSection()
        Thread {
            val tmp = File(cacheDir, "voice-drive-single-${System.nanoTime()}")
            try {
                var lastPercent = -1
                val fileName = DriveVoiceDownloader.downloadFile(
                    this, fileId, tmp,
                    isCancelled = { customVoiceCancel.get() },
                ) { done, total ->
                    val percent =
                        if (total > 0) (done * 100 / total).toInt() else -1
                    if (percent != lastPercent) {
                        lastPercent = percent
                        setCustomVoiceStatus(
                            if (percent >= 0) {
                                "Đang tải file giọng: $percent% " +
                                    "(${LinkResolver.formatBytes(done)} / " +
                                    "${LinkResolver.formatBytes(total)})"
                            } else {
                                "Đang tải file giọng: " +
                                    LinkResolver.formatBytes(done)
                            },
                        )
                    }
                }
                val name = fileName ?: guessDriveFileName(tmp)
                val pending = pendingDriveSingle
                val pendingName = pendingDriveSingleName
                if (pending != null && pendingName != null &&
                    isVoicePair(pendingName, name)
                ) {
                    val onnxFile =
                        if (isOnnxName(name)) tmp else pending
                    val jsonFile =
                        if (isOnnxName(name)) pending else tmp
                    val onnxName =
                        if (isOnnxName(name)) name else pendingName
                    val jsonText = jsonFile.readText()
                    val info = PiperConfigLogic.parse(jsonText)
                    val label = PiperConfigLogic.prettyName(onnxName)
                    runOnUiThread {
                        checkDuplicateVoice(label) { finalLabel, overwrite ->
                            installDriveSinglePair(
                                onnxFile, jsonText, info, finalLabel, overwrite,
                            )
                        }
                    }
                } else {
                    pending?.delete()
                    pendingDriveSingle = tmp
                    pendingDriveSingleName = name
                    runOnUiThread {
                        setCustomVoiceStatus(
                            "Đã tải $name. Giọng Piper cần cả cặp .onnx + " +
                                ".onnx.json: hãy dán link Drive của file " +
                                "còn lại rồi bấm “Lấy danh sách giọng”.",
                        )
                    }
                }
            } catch (e: Exception) {
                tmp.delete()
                runOnUiThread {
                    setCustomVoiceStatus(
                        e.message ?: "Tải file giọng từ Drive lỗi. Hãy thử lại.",
                    )
                }
            } finally {
                customVoiceBusy = null
                runOnUiThread { refreshVoiceSection() }
            }
        }.start()
    }

    private fun installDriveSinglePair(
        onnxFile: File,
        jsonText: String,
        info: PiperConfigInfo,
        label: String,
        overwrite: Boolean,
    ) {
        Thread {
            try {
                val voice = CustomVoiceStore.install(
                    this, label, info, jsonText, onnxFile, overwrite,
                )
                runOnUiThread {
                    selectCustomVoice(voice)
                    setCustomVoiceStatus(
                        "Đã tải xong giọng ${voice.label}. Bấm “Đổi giọng” " +
                            "để chọn và nghe thử.",
                    )
                    toast("Đã tải xong giọng ${voice.label}.")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setCustomVoiceStatus(
                        e.message ?: "Cài giọng từ Drive lỗi. Hãy thử lại.",
                    )
                }
            } finally {
                pendingDriveSingle?.delete()
                pendingDriveSingle = null
                pendingDriveSingleName = null
                onnxFile.delete()
                runOnUiThread { refreshVoiceSection() }
            }
        }.start()
    }

    private fun isOnnxName(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower.endsWith(".onnx") && !lower.endsWith(".onnx.json")
    }

    private fun isVoicePair(first: String, second: String): Boolean =
        (isOnnxName(first) &&
            second.lowercase(Locale.ROOT).endsWith(".onnx.json")) ||
            (isOnnxName(second) &&
                first.lowercase(Locale.ROOT).endsWith(".onnx.json"))

    /** Drive không cho tên file: đoán theo nội dung (json bắt đầu bằng {). */
    private fun guessDriveFileName(file: File): String {
        val head = try {
            file.inputStream().use { input ->
                val bytes = ByteArray(64)
                val read = input.read(bytes)
                if (read > 0) String(bytes, 0, read, Charsets.UTF_8) else ""
            }
        } catch (_: Exception) {
            ""
        }
        return if (head.trimStart().startsWith("{")) {
            "voice.onnx.json"
        } else {
            "voice.onnx"
        }
    }

    private fun openAppSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (_: Exception) {
            toast("Không mở được cài đặt ứng dụng.")
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            toast("Không mở được link: $url")
        }
    }


    // ------------------------------------------------------------- trạng thái

    /** Thanh chọn ngôn ngữ đầu màn hình; lựa chọn lưu bền làm mặc định lần mở sau. */
    private fun selectLang(choice: LangChoice) {
        langChoice = choice
        AppSettings.setDefaultLang(this, choice)
        run {
            for ((key, button) in langButtons) {
                val selected = key == choice
                button.background = if (selected) {
                    rounded(R.color.surface, R.color.border, 9)
                } else {
                    rounded(android.R.color.transparent, null, 9)
                }
                button.setTextColor(
                    color(if (selected) R.color.text_primary else R.color.text_secondary),
                )
                button.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }
    }

    private fun selectTab(newTab: Tab) {
        tab = newTab
        filePane.visibility = if (tab == Tab.FILE) View.VISIBLE else View.GONE
        livePane.visibility = if (tab == Tab.LIVE) View.VISIBLE else View.GONE
        historyPane.visibility = if (tab == Tab.HISTORY) View.VISIBLE else View.GONE
        settingsPane.visibility = if (tab == Tab.SETTINGS) View.VISIBLE else View.GONE
        // Kết quả chỉ hiện ở tab Chọn file/Lịch sử để Cài đặt gọn kiểu iOS
        if (tab == Tab.SETTINGS || tab == Tab.LIVE) {
            resultCard.visibility = View.GONE
        } else if (currentTranscript != null) {
            resultCard.visibility = View.VISIBLE
        }
        for ((key, button) in tabButtons) {
            button.setTextColor(color(if (key == tab) R.color.accent else R.color.text_secondary))
            button.typeface = if (key == tab) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        if (tab == Tab.HISTORY) refreshHistory()
        if (tab == Tab.SETTINGS) refreshSettingsInfo()
    }

    private fun renderJobState(state: JobState) {
        when (state) {
            is JobState.Idle -> {
                jobStatus.text = ""
                jobProgress.visibility = View.GONE
                cancelJobButton.visibility = View.GONE
                chooseFileButton.isEnabled = true
                fetchLinkButton.isEnabled = true
                startLinkButton.isEnabled = true
            }
            is JobState.Running -> {
                jobStatus.text = "${state.fileName}\n${state.stage}" +
                    if (state.progress >= 0f) " ${(state.progress * 100).toInt()}%" else ""
                jobProgress.visibility = View.VISIBLE
                jobProgress.isIndeterminate = state.progress < 0f
                if (state.progress >= 0f) {
                    jobProgress.progress = (state.progress * 100).toInt()
                }
                cancelJobButton.visibility = View.VISIBLE
                chooseFileButton.isEnabled = false
                fetchLinkButton.isEnabled = false
                startLinkButton.isEnabled = false
            }
            is JobState.Done -> {
                jobStatus.text = "Đã xong: ${state.transcript.title}"
                jobProgress.visibility = View.GONE
                cancelJobButton.visibility = View.GONE
                chooseFileButton.isEnabled = true
                fetchLinkButton.isEnabled = true
                startLinkButton.isEnabled = true
                showTranscript(state.transcript)
            }
            is JobState.Error -> {
                jobStatus.text = state.message
                jobProgress.visibility = View.GONE
                cancelJobButton.visibility = View.GONE
                chooseFileButton.isEnabled = true
                fetchLinkButton.isEnabled = true
                startLinkButton.isEnabled = true
            }
            is JobState.Cancelled -> {
                jobStatus.text = "Đã hủy xử lý."
                jobProgress.visibility = View.GONE
                cancelJobButton.visibility = View.GONE
                chooseFileButton.isEnabled = true
                fetchLinkButton.isEnabled = true
                startLinkButton.isEnabled = true
            }
        }
    }

    /** Bật/tắt mốc thời gian: lưu bền, đồng bộ công tắc kết quả + Cài đặt. */
    private fun setShowTimestamps(value: Boolean) {
        AppSettings.setShowTimestamps(this, value)
        syncingTimestampSwitch = true
        if (::resultTimestampSwitch.isInitialized) {
            resultTimestampSwitch.isChecked = value
        }
        settingsTimestampSwitch?.isChecked = value
        syncingTimestampSwitch = false
        currentTranscript?.let { showTranscript(it) }
    }

    private fun showTranscript(transcript: Transcript) {
        currentTranscript = transcript
        resultTitle.text = transcript.title
        resultMeta.text = "${transcript.langLabel} · ${TextExport.formatClock(transcript.durationSec)} · " +
            SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("vi", "VN"))
                .format(Date(transcript.createdAtMillis))
        val showTimes = AppSettings.showTimestamps(this)
        syncingTimestampSwitch = true
        if (::resultTimestampSwitch.isInitialized) {
            resultTimestampSwitch.isChecked = showTimes
        }
        settingsTimestampSwitch?.isChecked = showTimes
        syncingTimestampSwitch = false
        resultText.text = TextExport.toPlainText(transcript, showTimes)
        if (::translateButton.isInitialized) {
            val targetLabel = if (transcript.targetLangCode == "vi") {
                "tiếng Việt"
            } else {
                "English"
            }
            translateButton.text = if (transcript.hasTranslation) {
                "Dịch lại sang $targetLabel"
            } else {
                "Dịch sang $targetLabel"
            }
            translateButton.isEnabled = !translating
        }
        if (::dubButton.isInitialized) {
            dubButton.isEnabled = !DubManager.isRunning
        }
        openSourceButton.visibility =
            if (transcript.sourceUrl.isNullOrBlank()) View.GONE else View.VISIBLE
        if (::watchButton.isInitialized) {
            watchButton.visibility =
                if (transcript.sourceUrl.isNullOrBlank() &&
                    transcript.sourceUri.isNullOrBlank()
                ) {
                    View.GONE
                } else {
                    View.VISIBLE
                }
        }
        resultCard.visibility = View.VISIBLE
    }

    private fun refreshHistory() {
        historyList.removeAllViews()
        val items = TranscriptStore(this).list()
        if (items.isEmpty()) {
            historyList.addView(
                text(
                    "Chưa có bản ghi nào.\nXử lý một file hoặc ghi trực tiếp, kết quả sẽ lưu ở đây.",
                    15f, R.color.text_secondary,
                ),
            )
            return
        }
        for (item in items) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(R.color.surface, R.color.border, 20)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(10) }
                setOnClickListener {
                    showTranscript(item)
                    selectTab(Tab.FILE)
                }
            }
            card.addView(text(item.title, 16f, R.color.text_primary, bold = true))
            card.addView(
                text(
                    "${item.langLabel} · ${TextExport.formatClock(item.durationSec)} · " +
                        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("vi", "VN"))
                            .format(Date(item.createdAtMillis)) +
                        when (item.sourceType) {
                            "live" -> " · Ghi trực tiếp"
                            "link" -> " · Từ link"
                            else -> ""
                        },
                    13f, R.color.text_secondary,
                ),
            )
            val preview = item.plainText.replace('\n', ' ').take(140)
            if (preview.isNotEmpty()) {
                card.addView(text(preview, 14f, R.color.text_secondary))
            }
            // Một hàng hành động gọn: Mở link gốc (chỉ khi có link thật)
            // bên trái, Xóa bên phải; nút thấp, không để thẻ thừa khoảng trắng.
            val actionRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(2) }
            }
            fun historyAction(label: String, colorRes: Int, onClick: () -> Unit) =
                Button(this).apply {
                    text = label
                    isAllCaps = false
                    minHeight = 0
                    minimumHeight = 0
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    setTextColor(color(colorRes))
                    background = rounded(android.R.color.transparent, null, 10)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                    setOnClickListener { onClick() }
                }
            val sourceUrl = item.sourceUrl
            if (!sourceUrl.isNullOrBlank()) {
                actionRow.addView(historyAction("Mở link gốc", R.color.accent) {
                    openUrl(sourceUrl)
                })
            }
            actionRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                )
            })
            actionRow.addView(historyAction("Xóa", R.color.danger) {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Xóa khỏi lịch sử?")
                    .setMessage(item.title)
                    .setPositiveButton("Xóa") { _, _ ->
                        TranscriptStore(this@MainActivity).delete(item.id)
                        if (currentTranscript?.id == item.id) {
                            currentTranscript = null
                            resultCard.visibility = View.GONE
                        }
                        refreshHistory()
                    }
                    .setNegativeButton("Không", null)
                    .show()
            })
            card.addView(actionRow)
            historyList.addView(card)
        }
    }

    // ------------------------------------------------------------- hành động

    private fun pickFile() {
        if (JobManager.isRunning) {
            toast("Đang xử lý một file khác, hãy chờ xong hoặc hủy trước.")
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*"))
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        startActivityForResult(intent, REQUEST_PICK_FILE)
    }

    private fun startFileJob(uri: Uri) {
        if (!ensureModelOrGuide(langChoice)) return
        if (JobManager.isRunning) {
            toast("Đang xử lý một file khác, hãy chờ xong hoặc hủy trước.")
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
        selectTab(Tab.FILE)
        TranscribeService.start(this, uri, displayName(uri), langChoice)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        // Chia sẻ link dạng text/plain (YouTube...) sang NgheRaChữ
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            val url = LinkLogic.extractFirstUrl(sharedText)
            if (url != null) {
                selectTab(Tab.FILE)
                linkInput.setText(url)
                fetchLink()
                return
            }
        }
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
            }
            else -> null
        }
        if (uri != null) {
            val scheme = uri.scheme?.lowercase()
            if (scheme == "http" || scheme == "https") {
                selectTab(Tab.FILE)
                linkInput.setText(uri.toString())
                fetchLink()
            } else {
                startFileJob(uri)
            }
        }
    }

    private fun displayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) {
                            cursor.getString(index)?.takeIf { it.isNotBlank() }?.let { return it }
                        }
                    }
                }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "File đã chọn"
    }

    private fun toggleLive() {
        val recorder = liveRecorder
        if (recorder != null && recorder.isRunning) {
            liveToggleButton.isEnabled = false
            liveToggleButton.text = "Đang dừng…"
            recorder.stop()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            return
        }
        startLive()
    }

    /**
     * Listener ghi trực tiếp gắn với giao diện hiện tại. Khi Activity bị tạo
     * lại giữa lúc ghi, giao diện mới gọi lại hàm này rồi
     * [LiveRecorder.rebind] để bắt kịp trạng thái/thời gian/chữ đã ghi.
     */
    private fun liveListener(): LiveRecorder.Listener = object : LiveRecorder.Listener {
        override fun onStage(stage: String) {
            runOnUiThread { liveStatus.text = stage }
        }

        override fun onLevel(rms: Float, elapsedSec: Double) {
            runOnUiThread {
                liveElapsedSec = elapsedSec
                liveElapsed.text = TextExport.formatClock(elapsedSec)
                liveLevel.progress = (rms * 400).toInt().coerceIn(0, 100)
            }
        }

        override fun onPartial(committed: List<Segment>, partial: List<Segment>) {
            runOnUiThread {
                val showTimes = AppSettings.showTimestamps(this@MainActivity)
                val committedText = committed.joinToString("\n\n") {
                    if (showTimes) {
                        "[${TextExport.formatClock(it.startSec)}] ${it.text}"
                    } else {
                        it.text
                    }
                }
                val partialText = partial.joinToString(" ") { it.text }
                liveText.text = when {
                    committedText.isEmpty() -> partialText
                    partialText.isEmpty() -> committedText
                    else -> "$committedText\n\n$partialText"
                }
            }
        }

        override fun onFinished(transcript: Transcript?) {
            runOnUiThread {
                LiveSession.recorder = null
                liveToggleButton.isEnabled = true
                liveToggleButton.text = "Bắt đầu ghi"
                liveLevel.progress = 0
                if (transcript != null) {
                    liveStatus.text = "Đã lưu vào lịch sử."
                    showTranscript(transcript)
                } else {
                    liveStatus.text = "Không nghe thấy lời nói rõ trong bản ghi."
                }
            }
        }

        override fun onError(message: String) {
            runOnUiThread {
                liveToggleButton.isEnabled = true
                liveToggleButton.text = "Bắt đầu ghi"
                liveStatus.text = message
            }
        }
    }

    private fun startLive() {
        if (!ensureModelOrGuide(langChoice)) return
        liveText.text = ""
        liveElapsed.text = "00:00"
        liveToggleButton.text = "Dừng ghi"
        // applicationContext: phiên ghi sống ngoài Activity nên không giữ
        // tham chiếu giao diện cũ khi Activity bị tạo lại.
        val recorder = LiveRecorder(
            applicationContext, langChoice, liveListener(),
            finalBeam = AppSettings.beam(this),
        )
        LiveSession.recorder = recorder
        recorder.start()
    }

    private fun refreshTranslateEngineButtons() {
        val current = AppSettings.translateEngine(this)
        for ((engine, button) in translateEngineButtons) {
            val selected = engine == current
            button.background = if (selected) {
                rounded(R.color.surface, R.color.border, 9)
            } else {
                rounded(android.R.color.transparent, null, 9)
            }
            button.setTextColor(
                color(if (selected) R.color.text_primary else R.color.text_secondary),
            )
            button.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun refreshGeminiKeyStatus() {
        if (!::geminiKeyStatus.isInitialized) return
        val keys = SecureKeyStore.geminiKeys(this)
        if (::geminiKeyList.isInitialized) {
            geminiKeyList.removeAllViews()
            val timeFormat = java.text.SimpleDateFormat(
                "HH:mm dd/MM", java.util.Locale("vi", "VN"),
            )
            keys.forEachIndexed { index, entry ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(6) }
                }
                val lastUsed = if (entry.lastUsedMs > 0) {
                    " · lần cuối " + timeFormat.format(java.util.Date(entry.lastUsedMs))
                } else {
                    ""
                }
                row.addView(
                    text(
                        "Key ${index + 1} · ${GeminiKeyLogic.masked(entry.key)} — " +
                            GeminiKeyLogic.statusLabel(entry.status) + lastUsed,
                        13f, R.color.text_primary,
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                        )
                    },
                )
                row.addView(
                    Button(this).apply {
                        text = "Xóa"
                        isAllCaps = false
                        setTextColor(color(R.color.danger))
                        background = rounded(R.color.surface_muted, null, 12)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { marginStart = dp(8) }
                        setOnClickListener {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Xóa key ${index + 1}?")
                                .setMessage(
                                    "Key ${GeminiKeyLogic.masked(entry.key)} sẽ bị " +
                                        "xóa khỏi máy.",
                                )
                                .setPositiveButton("Xóa") { _, _ ->
                                    SecureKeyStore.removeGeminiKey(
                                        this@MainActivity, index,
                                    )
                                    refreshGeminiKeyStatus()
                                    toast("Đã xóa key ${index + 1}.")
                                }
                                .setNegativeButton("Để lại", null)
                                .show()
                        }
                    },
                )
                geminiKeyList.addView(row)
            }
        }
        geminiKeyStatus.text = if (keys.isEmpty()) {
            "Chưa có API key Gemini. Lấy key miễn phí tại Google AI Studio, " +
                "dán vào ô trên rồi bấm Thêm key. Có thể lưu nhiều key: key này " +
                "hết hạn mức hoặc không dùng được, app tự chuyển sang key khác. " +
                "Key chỉ lưu mã hóa trên máy này."
        } else {
            "Đã lưu ${keys.size} API key Gemini (mã hóa trong máy, chỉ hiện " +
                "4 ký tự cuối). Key này hết hạn mức/không dùng được, app tự " +
                "chuyển sang key khác (mỗi key chỉ thử một lần trong một " +
                "lượt dịch). Lưu ý: hạn mức Gemini tính theo dự án " +
                "Google — nhiều key cùng một dự án vẫn chung hạn mức, muốn " +
                "cộng dồn phải lấy key từ các dự án khác nhau."
        }
    }

    private fun saveGeminiKey() {
        val key = geminiKeyInput.text?.toString().orEmpty().trim()
        if (key.isBlank()) {
            toast("Hãy dán API key Gemini trước.")
            return
        }
        try {
            val added = SecureKeyStore.addGeminiKey(this, key)
            geminiKeyInput.setText("")
            if (!added) {
                toast("Key này đã có trong danh sách rồi.")
                return
            }
            AppSettings.setTranslateEngine(this, "gemini")
            refreshTranslateEngineButtons()
            refreshGeminiKeyStatus()
            toast("Đã thêm API key và chuyển cách dịch sang Gemini.")
        } catch (e: Exception) {
            toast("Lưu API key thất bại: ${e.message}")
        }
    }

    private fun translateResult() {
        val transcript = currentTranscript ?: return
        if (translating) return
        if (AppSettings.translateEngine(this) == "gemini" &&
            !SecureKeyStore.hasGeminiKey(this)
        ) {
            AlertDialog.Builder(this)
                .setTitle("Chưa có API key Gemini")
                .setMessage(
                    "Cách dịch đang chọn là Gemini nhưng chưa lưu API key. " +
                        "Anh nhập key trong Cài đặt → Dịch & lồng tiếng, " +
                        "hoặc chuyển sang Offline ML Kit.",
                )
                .setPositiveButton("Mở Cài đặt") { _, _ -> selectTab(Tab.SETTINGS) }
                .setNegativeButton("Để sau", null)
                .show()
            return
        }
        if (AppSettings.translateEngine(this) != "gemini") {
            // Kiểm tra model trước: chưa có thì dẫn tải ngay, không chờ im rồi lỗi.
            dubStatus.visibility = View.VISIBLE
            dubStatus.text = "Đang kiểm tra model dịch offline…"
            Thread {
                val ready = try {
                    OfflineTranslateModel.status().ready
                } catch (_: Exception) {
                    false
                }
                runOnUiThread {
                    if (ready) {
                        startTranslate(transcript)
                    } else {
                        dubStatus.text = "Chưa có model dịch offline trên máy."
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Chưa có model dịch offline")
                            .setMessage(
                                "Dịch offline cần tải model tiếng Việt ↔ English " +
                                    "lần đầu (khoảng 30 MB mỗi ngôn ngữ, nên dùng " +
                                    "Wi-Fi). Tải xong các lần sau dịch không cần mạng.",
                            )
                            .setPositiveButton("Tải ngay và dịch") { _, _ ->
                                startTranslate(transcript)
                            }
                            .setNeutralButton("Mở Cài đặt") { _, _ ->
                                selectTab(Tab.SETTINGS)
                            }
                            .setNegativeButton("Để sau", null)
                            .show()
                    }
                }
            }.start()
            return
        }
        startTranslate(transcript)
    }

    private fun startTranslate(transcript: Transcript) {
        if (translating) return
        translating = true
        translateCancel.set(false)
        translateButton.isEnabled = false
        if (::cancelTranslateButton.isInitialized) {
            cancelTranslateButton.visibility = View.VISIBLE
        }
        dubStatus.visibility = View.VISIBLE
        dubStatus.text = "Đang dịch…"
        Thread {
            try {
                val translated = Translator.translate(
                    applicationContext, transcript,
                    isCancelled = { translateCancel.get() },
                ) { stage, progress ->
                    runOnUiThread {
                        dubStatus.text = stage +
                            if (progress >= 0f) " ${(progress * 100).toInt()}%" else ""
                    }
                }
                TranscriptStore(applicationContext).save(translated)
                runOnUiThread {
                    translating = false
                    cancelTranslateButton.visibility = View.GONE
                    showTranscript(translated)
                    dubStatus.text = "Đã dịch xong. Bấm “" +
                        AppSettings.audioMode(this@MainActivity).buttonLabel +
                        "” để tạo video."
                    toast("Đã dịch xong.")
                }
            } catch (e: MediaDecoder.CancelledException) {
                runOnUiThread {
                    translating = false
                    translateButton.isEnabled = true
                    cancelTranslateButton.visibility = View.GONE
                    dubStatus.text = "Đã hủy dịch."
                }
            } catch (e: Exception) {
                runOnUiThread {
                    translating = false
                    translateButton.isEnabled = true
                    cancelTranslateButton.visibility = View.GONE
                    dubStatus.text = e.message ?: "Dịch thất bại."
                }
            }
        }.start()
    }

    private fun refreshTranslateModelStatus() {
        if (!::translateModelStatus.isInitialized || translateModelBusy) return
        Thread {
            val status = try {
                OfflineTranslateModel.status()
            } catch (_: Exception) {
                null
            }
            runOnUiThread {
                if (translateModelBusy) return@runOnUiThread
                translateModelStatus.text = if (status == null) {
                    "Chưa kiểm tra được model dịch offline."
                } else {
                    TranslateModelLogic.statusText(status.viDownloaded, status.enDownloaded)
                }
                translateModelDownloadButton.isEnabled = status?.ready != true
                translateModelDeleteButton.isEnabled =
                    status != null && (status.viDownloaded || status.enDownloaded)
            }
        }.start()
    }

    private fun downloadTranslateModel() {
        if (translateModelBusy) return
        translateModelBusy = true
        translateModelCancel.set(false)
        translateModelDownloadButton.isEnabled = false
        translateModelDeleteButton.isEnabled = false
        translateModelCancelButton.visibility = View.VISIBLE
        translateModelStatus.text = "Đang bắt đầu tải model dịch offline…"
        Thread {
            try {
                OfflineTranslateModel.ensureDownloaded(
                    applicationContext,
                    isCancelled = { translateModelCancel.get() },
                ) { stage, _ ->
                    runOnUiThread { translateModelStatus.text = stage }
                }
                runOnUiThread { toast("Đã tải xong model dịch offline.") }
            } catch (e: MediaDecoder.CancelledException) {
                runOnUiThread {
                    toast("Đã ngừng chờ tải model dịch (Play services có thể vẫn tải ngầm).")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    translateModelStatus.text = e.message ?: "Tải model dịch thất bại."
                }
            } finally {
                runOnUiThread {
                    translateModelBusy = false
                    translateModelCancelButton.visibility = View.GONE
                    refreshTranslateModelStatus()
                }
            }
        }.start()
    }

    private fun deleteTranslateModel() {
        if (translateModelBusy) return
        AlertDialog.Builder(this)
            .setTitle("Xóa model dịch offline?")
            .setMessage(
                "Xóa model tiếng Việt ↔ English khỏi máy. Muốn dịch offline " +
                    "lại sẽ cần mạng để tải lại.",
            )
            .setPositiveButton("Xóa") { _, _ ->
                translateModelBusy = true
                translateModelDownloadButton.isEnabled = false
                translateModelDeleteButton.isEnabled = false
                translateModelStatus.text = "Đang xóa model dịch offline…"
                Thread {
                    try {
                        OfflineTranslateModel.delete()
                        runOnUiThread { toast("Đã xóa model dịch offline.") }
                    } catch (e: Exception) {
                        runOnUiThread {
                            translateModelStatus.text =
                                "Xóa model dịch thất bại: ${e.message ?: "không rõ"}"
                        }
                    } finally {
                        runOnUiThread {
                            translateModelBusy = false
                            refreshTranslateModelStatus()
                        }
                    }
                }.start()
            }
            .setNegativeButton("Để sau", null)
            .show()
    }

    private fun exportTranslatedSrt(bilingual: Boolean) {
        val transcript = currentTranscript ?: return
        if (!transcript.hasTranslation) {
            toast("Chưa có bản dịch. Hãy bấm Dịch trước.")
            return
        }
        pendingExportText = if (bilingual) {
            TextExport.toBilingualSrt(transcript)
        } else {
            TextExport.toTranslatedSrt(transcript)
        }
        val suffix = if (bilingual) "-song-ngu.srt" else "-ban-dich.srt"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(
                Intent.EXTRA_TITLE,
                TextExport.safeFileBaseName(transcript.title) + suffix,
            )
        }
        startActivityForResult(intent, REQUEST_EXPORT)
    }

    private fun startDub() {
        val transcript = currentTranscript ?: return
        if (DubManager.isRunning) {
            toast("Đang tạo một video khác, hãy chờ xong hoặc hủy trước.")
            return
        }
        if (AppSettings.audioMode(this)
                .needsTranslation(AppSettings.subtitleMode(this)) &&
            !transcript.hasTranslation
        ) {
            toast("Hãy bấm Dịch trước, có bản dịch rồi mới tạo video được.")
            return
        }
        if (transcript.sourceUrl.isNullOrBlank() && transcript.sourceUri.isNullOrBlank()) {
            AlertDialog.Builder(this)
                .setTitle("Chưa có video gốc")
                .setMessage(
                    "Bản ghi này không gắn với video gốc (ghi trực tiếp hoặc " +
                        "lịch sử cũ) nên chưa ghép tiếng được. Hãy xử lý từ " +
                        "link YouTube hoặc chọn file video.",
                )
                .setPositiveButton("Đã hiểu", null)
                .show()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
        DubbingService.start(this, transcript.id)
    }

    private fun renderDubState(state: DubState) {
        if (!::dubStatus.isInitialized) return
        when (state) {
            is DubState.Idle -> {
                dubProgress.visibility = View.GONE
                cancelDubButton.visibility = View.GONE
            }
            is DubState.Running -> {
                dubStatus.visibility = View.VISIBLE
                dubStatus.text = "${state.title}\n${state.stage}" +
                    if (state.progress >= 0f) " ${(state.progress * 100).toInt()}%" else ""
                dubProgress.visibility = View.VISIBLE
                dubProgress.isIndeterminate = state.progress < 0f
                if (state.progress >= 0f) {
                    dubProgress.progress = (state.progress * 100).toInt()
                }
                cancelDubButton.visibility = View.VISIBLE
                dubButton.isEnabled = false
            }
            is DubState.Done -> {
                dubStatus.visibility = View.VISIBLE
                dubStatus.text = state.message
                dubProgress.visibility = View.GONE
                cancelDubButton.visibility = View.GONE
                dubButton.isEnabled = true
            }
            is DubState.Error -> {
                dubStatus.visibility = View.VISIBLE
                dubStatus.text = state.message
                dubProgress.visibility = View.GONE
                cancelDubButton.visibility = View.GONE
                dubButton.isEnabled = true
            }
            is DubState.Cancelled -> {
                dubStatus.visibility = View.VISIBLE
                dubStatus.text = "Đã hủy tạo video."
                dubProgress.visibility = View.GONE
                cancelDubButton.visibility = View.GONE
                dubButton.isEnabled = true
            }
        }
    }

    private fun copyResult() {
        val transcript = currentTranscript ?: return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(
            ClipData.newPlainText(
                transcript.title,
                TextExport.toPlainText(transcript, AppSettings.showTimestamps(this)),
            ),
        )
        toast("Đã sao chép văn bản.")
    }

    private fun shareResult() {
        val transcript = currentTranscript ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, transcript.title)
            putExtra(
                Intent.EXTRA_TEXT,
                TextExport.toTxt(transcript, AppSettings.showTimestamps(this@MainActivity)),
            )
        }
        startActivity(Intent.createChooser(intent, "Chia sẻ văn bản"))
    }

    private fun exportResult(srt: Boolean) {
        val transcript = currentTranscript ?: return
        // SRT luôn giữ mốc theo chuẩn phụ đề; TXT theo công tắc mốc thời gian.
        pendingExportText = if (srt) {
            TextExport.toSrt(transcript)
        } else {
            TextExport.toTxt(transcript, AppSettings.showTimestamps(this))
        }
        val fileName = TextExport.safeFileBaseName(transcript.title) +
            if (srt) ".srt" else ".txt"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        startActivityForResult(intent, REQUEST_EXPORT)
    }

    @Deprecated("Dùng startActivityForResult cho gọn, không cần AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQUEST_PICK_FILE -> {
                val uri = data?.data ?: return
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                } catch (_: Exception) {
                    // Một số nguồn không cho giữ quyền lâu dài; vẫn đọc được ngay.
                }
                startFileJob(uri)
            }
            REQUEST_PICK_VOICE -> {
                val uris = mutableListOf<Uri>()
                data?.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i).uri?.let { uris += it }
                    }
                }
                if (uris.isEmpty()) data?.data?.let { uris += it }
                if (uris.isNotEmpty()) handleVoicePick(uris)
            }
            REQUEST_EXPORT -> {
                val uri = data?.data ?: return
                val text = pendingExportText ?: return
                pendingExportText = null
                try {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("Không mở được file đích.")
                    toast("Đã xuất file.")
                } catch (e: Exception) {
                    toast("Xuất file thất bại: ${e.message}")
                }
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MIC) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                startLive()
            } else {
                liveStatus.text = "App cần quyền micro để ghi trực tiếp."
            }
        }
    }

    // ------------------------------------------------------------- link

    private fun pasteLinkFromClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString()
        val url = LinkLogic.extractFirstUrl(text)
        if (url == null) {
            toast("Clipboard chưa có link nào. Hãy sao chép link video/audio rồi bấm Dán.")
            return
        }
        linkInput.setText(url)
        fetchLink()
    }

    private fun fetchLink() {
        if (JobManager.isRunning) {
            toast("Đang xử lý một nội dung khác, hãy chờ xong hoặc hủy trước.")
            return
        }
        val url = LinkLogic.extractFirstUrl(linkInput.text?.toString())
        if (url == null) {
            linkStatus.text = "Hãy dán link YouTube hoặc link file media trực tiếp " +
                "(.mp4/.mp3/.m4a/.ogg/.wav…) rồi bấm “Lấy nội dung”."
            return
        }
        linkInput.setText(url)
        fetchLinkButton.isEnabled = false
        fetchLinkButton.text = "Đang lấy…"
        linkStatus.text = "Đang lấy thông tin từ ${LinkLogic.serviceLabel(url)}…"
        linkPreviewCard.visibility = View.GONE
        linkPreview = null
        Thread {
            try {
                val preview = LinkResolver.resolve(applicationContext, url)
                runOnUiThread { showLinkPreview(preview) }
            } catch (e: Exception) {
                runOnUiThread {
                    linkStatus.text = e.message ?: "Không lấy được nội dung từ link."
                }
            } finally {
                runOnUiThread {
                    fetchLinkButton.isEnabled = true
                    fetchLinkButton.text = "Lấy nội dung"
                }
            }
        }.start()
    }

    private fun showLinkPreview(preview: LinkPreview) {
        linkPreview = preview
        linkStatus.text = "Đã lấy được thông tin. Kiểm tra rồi bấm “Chuyển thành chữ”."
        linkPreviewTitle.text = preview.title
        val duration = if (preview.durationSec > 0) {
            TextExport.formatClock(preview.durationSec.toDouble())
        } else {
            "chưa rõ thời lượng"
        }
        linkPreviewMeta.text = listOf(
            preview.serviceLabel,
            preview.uploader,
            duration,
            preview.formatLabel,
        ).filter { it.isNotBlank() }.joinToString(" · ")
        linkPreviewCard.visibility = View.VISIBLE
        val thumbnailUrl = preview.thumbnailUrl
        if (thumbnailUrl.isNullOrBlank()) {
            linkThumbnail.visibility = View.GONE
        } else {
            linkThumbnail.visibility = View.GONE
            Thread {
                try {
                    val connection = (URL(thumbnailUrl).openConnection() as HttpURLConnection)
                        .apply {
                            connectTimeout = 10_000
                            readTimeout = 15_000
                            setRequestProperty("User-Agent", "NgheRaChu")
                        }
                    val bitmap = connection.inputStream.use { BitmapFactory.decodeStream(it) }
                    if (bitmap != null) {
                        runOnUiThread {
                            if (linkPreview?.sourceUrl == preview.sourceUrl) {
                                linkThumbnail.setImageBitmap(bitmap)
                                linkThumbnail.visibility = View.VISIBLE
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Không có ảnh bìa vẫn xử lý bình thường.
                }
            }.start()
        }
    }

    private fun startLinkJob() {
        if (!ensureModelOrGuide(langChoice)) return
        val preview = linkPreview ?: run {
            toast("Hãy bấm “Lấy nội dung” trước.")
            return
        }
        if (JobManager.isRunning) {
            toast("Đang xử lý một nội dung khác, hãy chờ xong hoặc hủy trước.")
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
        linkStatus.text = "Đang tải luồng tiếng và chuyển thành chữ…"
        TranscribeService.startLink(this, preview, langChoice)
    }

    // ------------------------------------------------------------- cập nhật

    private fun maybeAutoCheckUpdate() {
        if (!AppSettings.autoCheckUpdate(this)) return
        val last = AppSettings.lastUpdateCheck(this)
        if (System.currentTimeMillis() - last < 24L * 60 * 60 * 1000) return
        checkForUpdate(manual = false)
    }

    private fun checkForUpdate(manual: Boolean) {
        if (manual) {
            updateStatus.text = "Đang kiểm tra bản mới trên GitHub…"
        }
        Thread {
            val result = UpdateChecker.check(applicationContext)
            AppSettings.setLastUpdateCheck(applicationContext, System.currentTimeMillis())
            runOnUiThread {
                when (result) {
                    is UpdateChecker.CheckResult.Available -> {
                        if (::updateStatus.isInitialized) {
                            updateStatus.text = "Có bản mới ${result.info.versionName}."
                        }
                        showUpdateDialog(result.info)
                    }
                    is UpdateChecker.CheckResult.UpToDate -> {
                        if (manual && ::updateStatus.isInitialized) {
                            updateStatus.text =
                                "Đang dùng bản mới nhất (${UpdateChecker.currentVersionName(this)})."
                        }
                    }
                    is UpdateChecker.CheckResult.Failed -> {
                        if (manual && ::updateStatus.isInitialized) {
                            updateStatus.text = result.message
                        }
                    }
                }
            }
        }.start()
    }

    private fun showUpdateDialog(info: UpdateChecker.UpdateInfo) {
        val notes = info.notes.take(600)
        val message = buildString {
            append("Phiên bản mới ${info.versionName} (đang dùng ")
            append(UpdateChecker.currentVersionName(this@MainActivity))
            append(").\nFile: ${info.apkName}")
            if (info.apkSizeBytes > 0) {
                append(" · ${LinkResolver.formatBytes(info.apkSizeBytes)}")
            }
            append("\nCài đè giữ nguyên lịch sử và cài đặt.")
            if (notes.isNotBlank()) append("\n\n$notes")
        }
        AlertDialog.Builder(this)
            .setTitle("Có bản cập nhật NgheRaChữ")
            .setMessage(message)
            .setPositiveButton("Tải và cài") { _, _ -> downloadUpdate(info) }
            .setNegativeButton("Để sau", null)
            .show()
    }

    private fun downloadUpdate(info: UpdateChecker.UpdateInfo) {
        if (::updateStatus.isInitialized) {
            updateStatus.text = "Đang tải bản ${info.versionName}… 0%"
        }
        Thread {
            try {
                val file = UpdateChecker.download(applicationContext, info) { progress ->
                    runOnUiThread {
                        if (::updateStatus.isInitialized) {
                            updateStatus.text =
                                "Đang tải bản ${info.versionName}… ${(progress * 100).toInt()}%"
                        }
                    }
                }
                runOnUiThread {
                    downloadedUpdate = file
                    if (::updateStatus.isInitialized) {
                        updateStatus.text = "Đã tải xong bản ${info.versionName}. " +
                            "Bấm “Cài bản đã tải” nếu trình cài đặt chưa mở."
                    }
                    if (::installUpdateButton.isInitialized) {
                        installUpdateButton.visibility = View.VISIBLE
                    }
                    installUpdate(file)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (::updateStatus.isInitialized) {
                        updateStatus.text = e.message ?: "Tải bản cập nhật thất bại."
                    }
                    toast(e.message ?: "Tải bản cập nhật thất bại.")
                }
            }
        }.start()
    }

    private fun installUpdate(apk: File) {
        if (!apk.isFile) {
            toast("Không thấy file cập nhật đã tải. Hãy kiểm tra cập nhật lại.")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            AlertDialog.Builder(this)
                .setTitle("Cho phép cài ứng dụng")
                .setMessage(
                    "Android cần anh cho phép NgheRaChữ cài ứng dụng từ nguồn này " +
                        "để cài bản cập nhật. Sau khi bật, quay lại app và bấm “Cài bản đã tải”.",
                )
                .setPositiveButton("Mở cài đặt") { _, _ ->
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:$packageName"),
                            ),
                        )
                    } catch (_: Exception) {
                        openAppSettings()
                    }
                }
                .setNegativeButton("Để sau", null)
                .show()
            if (::installUpdateButton.isInitialized) {
                installUpdateButton.visibility = View.VISIBLE
            }
            return
        }
        val uri = ApkFileProvider.uriFor(apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast("Không mở được trình cài đặt: ${e.message}")
        }
    }


    // ------------------------------------------------------------- tiện ích UI

    private fun text(value: String, sizeSp: Float, colorRes: Int, bold: Boolean = false): TextView {
        return TextView(this).apply {
            text = value
            textSize = sizeSp
            setTextColor(color(colorRes))
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
    }

    private fun primaryButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(color(R.color.on_accent))
            background = rounded(R.color.accent, null, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) }
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener { onClick() }
        }
    }

    private fun secondaryButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(color(R.color.danger))
            background = rounded(R.color.surface, R.color.border, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
            setOnClickListener { onClick() }
        }
    }

    private fun actionButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(color(R.color.text_primary))
            background = rounded(R.color.surface_muted, null, 12)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun tabButton(label: String, forTab: Tab): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            background = rounded(android.R.color.transparent, null, 10)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            )
            setOnClickListener { selectTab(forTab) }
        }
    }

    private fun rounded(fillColorRes: Int, strokeColorRes: Int?, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color(fillColorRes))
            if (strokeColorRes != null) {
                setStroke(dp(1), color(strokeColorRes))
            }
        }
    }

    private fun color(resId: Int): Int = getColor(resId)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val REQUEST_PICK_FILE = 2001
        private const val REQUEST_EXPORT = 2002
        private const val REQUEST_MIC = 2003
        private const val REQUEST_NOTIFICATIONS = 2004
        private const val REQUEST_PICK_VOICE = 2005

        // Bề rộng tối đa cột nội dung ở màn trong máy gập/màn rộng (dp):
        // đủ rộng đọc thoải mái mà không kéo giãn thẻ/nút xấu như điện thoại.
        private const val MAX_CONTENT_WIDTH_DP = 720

        // Khóa lưu trạng thái giao diện khi Activity bị tạo lại.
        private const val KEY_TAB = "state_tab"
        private const val KEY_LANG = "state_lang"
        private const val KEY_LINK_TEXT = "state_link_text"
        private const val KEY_TRANSCRIPT_ID = "state_transcript_id"
        private const val KEY_SCROLL_Y = "state_scroll_y"
        private const val KEY_PREVIEW_SOURCE = "state_preview_source"
        private const val KEY_PREVIEW_TITLE = "state_preview_title"
        private const val KEY_PREVIEW_UPLOADER = "state_preview_uploader"
        private const val KEY_PREVIEW_DURATION = "state_preview_duration"
        private const val KEY_PREVIEW_THUMBNAIL = "state_preview_thumbnail"
        private const val KEY_PREVIEW_DOWNLOAD = "state_preview_download"
        private const val KEY_PREVIEW_EXTENSION = "state_preview_extension"
        private const val KEY_PREVIEW_SERVICE = "state_preview_service"
        private const val KEY_PREVIEW_FORMAT = "state_preview_format"
        private const val KEY_PREVIEW_SIZE = "state_preview_size"
    }
}
