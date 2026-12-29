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
    private lateinit var openSourceButton: Button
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
    private var settingsLangButtons: Map<LangChoice, Button> = emptyMap()
    private var beamButtons: Map<Int, Button> = emptyMap()
    private lateinit var translateButton: Button
    private lateinit var dubButton: Button
    private lateinit var dubStatus: TextView
    private lateinit var dubProgress: ProgressBar
    private lateinit var cancelDubButton: Button
    private var translateEngineButtons: Map<String, Button> = emptyMap()
    private lateinit var geminiKeyInput: EditText
    private lateinit var geminiKeyStatus: TextView
    @Volatile
    private var translating = false
    private val translateCancel = java.util.concurrent.atomic.AtomicBoolean(false)

    private val jobListener: (JobState) -> Unit = { state ->
        runOnUiThread { renderJobState(state) }
    }

    private val dubListener: (DubState) -> Unit = { state ->
        runOnUiThread { renderDubState(state) }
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
        root.addView(scroll)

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
        dubButton = actionButton("Tạo video lồng tiếng") { startDub() }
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
        dubProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
            visibility = View.GONE
        }
        card.addView(dubProgress)
        cancelDubButton = secondaryButton("Hủy lồng tiếng") {
            DubbingService.cancel(this)
        }.apply { visibility = View.GONE }
        card.addView(cancelDubButton)
        openSourceButton = secondaryButton("Mở link gốc") {
            currentTranscript?.sourceUrl?.let { openUrl(it) }
        }.apply {
            setTextColor(color(R.color.accent))
            visibility = View.GONE
        }
        card.addView(openSourceButton)
        return card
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
        ) {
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
            row.addView(Switch(this).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, value -> onChange(value) }
            })
            card.addView(row)
        }

        // Nhận dạng
        val recognition = sectionCard("Nhận dạng")
        recognition.addView(
            text("Ngôn ngữ mặc định", 15f, R.color.text_primary).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(12) }
            },
        )
        val settingsLangRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(R.color.surface_muted, null, 12)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        settingsLangButtons = LangChoice.entries.associateWith { choice ->
            Button(this).apply {
                text = choice.label
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                )
                setOnClickListener { selectLang(choice) }
            }.also { settingsLangRow.addView(it) }
        }
        recognition.addView(settingsLangRow)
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
        switchRow(
            recognition,
            "Hiện mốc thời gian",
            "Hiển thị [mm:ss] trước mỗi đoạn trong kết quả và ghi trực tiếp.",
            AppSettings.showTimestamps(this),
        ) { value ->
            AppSettings.setShowTimestamps(this, value)
            currentTranscript?.let { showTranscript(it) }
        }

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
        geminiKeyInput = EditText(this).apply {
            hint = "Dán API key Gemini (AIza…)"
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
        keyRow.addView(actionButton("Lưu API key") { saveGeminiKey() })
        keyRow.addView(actionButton("Xóa API key") {
            SecureKeyStore.clearGeminiKey(this)
            geminiKeyInput.setText("")
            refreshGeminiKeyStatus()
            toast("Đã xóa API key Gemini khỏi máy.")
        })
        translate.addView(keyRow)
        geminiKeyStatus = text("", 13f, R.color.text_secondary).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        translate.addView(geminiKeyStatus)
        switchRow(
            translate,
            "Giữ tiếng gốc nhỏ ở nền",
            "Khi lồng tiếng, tiếng gốc còn khoảng 15% âm lượng kiểu thuyết minh. " +
                "Tắt thì thay hẳn bằng tiếng dịch.",
            AppSettings.dubKeepOriginal(this),
        ) { value -> AppSettings.setDubKeepOriginal(this, value) }

        // Link
        val link = sectionCard("Link video/audio")
        switchRow(
            link,
            "Chỉ tải link khi có Wi-Fi",
            "Tránh tốn dữ liệu di động khi tải nội dung từ link.",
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
        data.addView(secondaryButton("Giải nén lại model từ APK") {
            reinstallModels()
        }.apply { setTextColor(color(R.color.accent)) })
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
                    "dùng TinyASR của Telegram (model Anh–Việt nhúng sẵn trong app) và Silero VAD.\n\n" +
                    "Riêng tư: nhận dạng chạy hoàn toàn trên máy. Âm thanh ghi trực tiếp và file " +
                    "trên máy không rời khỏi điện thoại. Dịch Offline ML Kit cũng chạy trên máy; " +
                    "chỉ khi anh chọn dịch Gemini, văn bản đoạn mới được gửi lên Google bằng " +
                    "API key riêng của anh (key lưu mã hóa trong máy). Mạng còn dùng khi anh dán " +
                    "link để tải nội dung, hoặc kiểm tra/tải bản cập nhật.\n\n" +
                    "Dịch Anh–Việt (ML Kit offline hoặc Gemini), đọc bản dịch bằng giọng của máy " +
                    "và ghép vào video thành MP4 lồng tiếng lưu ở Downloads/NgheRaChu.\n\n" +
                    "Link YouTube/SoundCloud/PeerTube/Bandcamp dùng NewPipeExtractor, chỉ lấy " +
                    "luồng tiếng. Chỉ dùng với nội dung anh có quyền sử dụng.\n\n" +
                    "Mã nguồn mở GPL-3.0. TinyASR: GPL-3.0-or-later · Silero VAD: MIT · " +
                    "NewPipeExtractor: GPL-3.0.",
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
        selectLang(langChoice)
        val store = TranscriptStore(this)
        val historyCount = store.list().size
        val modelInfo = ModelInstaller.installedInfo(this)
        val modelLines = modelInfo.joinToString("\n") { (label, bytes) ->
            "  · Model $label: ${if (bytes > 0) LinkResolver.formatBytes(bytes) else "chưa giải nén"}"
        }
        val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        settingsInfo.text =
            "Lịch sử: $historyCount mục · ${LinkResolver.formatBytes(store.totalBytes())}\n" +
                "Model đã giải nén: ${LinkResolver.formatBytes(ModelInstaller.totalInstalledBytes(this))}\n" +
                modelLines + "\n" +
                "Quyền micro: ${if (micGranted) "đã cấp" else "chưa cấp"}"
    }

    private fun reinstallModels() {
        if (JobManager.isRunning || liveRecorder?.isRunning == true) {
            toast("Đang xử lý/ghi, hãy chờ xong rồi giải nén lại model.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Giải nén lại model?")
            .setMessage(
                "Model Anh–Việt sẽ được giải nén lại từ chính APK. " +
                    "Sau khi xong cần đóng và mở lại app để engine nạp model mới.",
            )
            .setPositiveButton("Giải nén lại") { _, _ ->
                settingsInfo.text = "Đang giải nén lại model…"
                Thread {
                    try {
                        ModelInstaller.forceReinstall(applicationContext)
                        runOnUiThread {
                            refreshSettingsInfo()
                            toast("Đã giải nén lại model. Hãy đóng và mở lại app.")
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            refreshSettingsInfo()
                            toast("Giải nén lại model thất bại: ${e.message}")
                        }
                    }
                }.start()
            }
            .setNegativeButton("Không", null)
            .show()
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

    private fun selectLang(choice: LangChoice) {
        langChoice = choice
        AppSettings.setDefaultLang(this, choice)
        for (buttons in listOf(langButtons, settingsLangButtons)) {
            for ((key, button) in buttons) {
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

    private fun showTranscript(transcript: Transcript) {
        currentTranscript = transcript
        resultTitle.text = transcript.title
        resultMeta.text = "${transcript.langLabel} · ${TextExport.formatClock(transcript.durationSec)} · " +
            SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("vi", "VN"))
                .format(Date(transcript.createdAtMillis))
        val showTimes = AppSettings.showTimestamps(this)
        resultText.text = transcript.segments.joinToString("\n\n") { segment ->
            val head = if (showTimes) {
                "[${TextExport.formatClock(segment.startSec)}] ${segment.text}"
            } else {
                segment.text
            }
            val translated = segment.translatedText?.takeIf { it.isNotBlank() }
            if (translated == null) head else head + "\n→ " + translated
        }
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
            val sourceUrl = item.sourceUrl
            if (!sourceUrl.isNullOrBlank()) {
                card.addView(Button(this).apply {
                    text = "Mở link gốc"
                    isAllCaps = false
                    setTextColor(color(R.color.accent))
                    background = rounded(android.R.color.transparent, null, 10)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { gravity = Gravity.START }
                    setOnClickListener { openUrl(sourceUrl) }
                })
            }
            val deleteButton = Button(this).apply {
                text = "Xóa"
                isAllCaps = false
                setTextColor(color(R.color.danger))
                background = rounded(android.R.color.transparent, null, 10)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { gravity = Gravity.END }
                setOnClickListener {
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
                }
            }
            card.addView(deleteButton)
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
        geminiKeyStatus.text = if (SecureKeyStore.hasGeminiKey(this)) {
            "Đã lưu API key Gemini (mã hóa trong máy, không hiện lại). " +
                "Dán key mới và bấm Lưu để thay."
        } else {
            "Chưa có API key Gemini. Lấy key miễn phí tại Google AI Studio, " +
                "dán vào ô trên rồi bấm Lưu. Key chỉ lưu mã hóa trên máy này."
        }
    }

    private fun saveGeminiKey() {
        val key = geminiKeyInput.text?.toString().orEmpty().trim()
        if (key.isBlank()) {
            toast("Hãy dán API key Gemini trước.")
            return
        }
        try {
            SecureKeyStore.saveGeminiKey(this, key)
            geminiKeyInput.setText("")
            AppSettings.setTranslateEngine(this, "gemini")
            refreshTranslateEngineButtons()
            refreshGeminiKeyStatus()
            toast("Đã lưu API key và chuyển cách dịch sang Gemini.")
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
        translating = true
        translateCancel.set(false)
        translateButton.isEnabled = false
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
                    showTranscript(translated)
                    dubStatus.text = "Đã dịch xong. Bấm “Tạo video lồng tiếng” " +
                        "để ghép tiếng dịch vào video."
                    toast("Đã dịch xong.")
                }
            } catch (e: MediaDecoder.CancelledException) {
                runOnUiThread {
                    translating = false
                    translateButton.isEnabled = true
                    dubStatus.text = "Đã hủy dịch."
                }
            } catch (e: Exception) {
                runOnUiThread {
                    translating = false
                    translateButton.isEnabled = true
                    dubStatus.text = e.message ?: "Dịch thất bại."
                }
            }
        }.start()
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
            toast("Đang tạo một video lồng tiếng khác, hãy chờ xong hoặc hủy trước.")
            return
        }
        if (!transcript.hasTranslation) {
            toast("Hãy bấm Dịch trước, có bản dịch rồi mới lồng tiếng được.")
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
                dubStatus.text = "Đã hủy tạo video lồng tiếng."
                dubProgress.visibility = View.GONE
                cancelDubButton.visibility = View.GONE
                dubButton.isEnabled = true
            }
        }
    }

    private fun copyResult() {
        val transcript = currentTranscript ?: return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(transcript.title, transcript.plainText))
        toast("Đã sao chép văn bản.")
    }

    private fun shareResult() {
        val transcript = currentTranscript ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, transcript.title)
            putExtra(Intent.EXTRA_TEXT, TextExport.toTxt(transcript))
        }
        startActivity(Intent.createChooser(intent, "Chia sẻ văn bản"))
    }

    private fun exportResult(srt: Boolean) {
        val transcript = currentTranscript ?: return
        pendingExportText = if (srt) TextExport.toSrt(transcript) else TextExport.toTxt(transcript)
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
