package com.basoncao.ngherachu

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.UnsupportedContentInCountryException
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder

/** Thông tin xem trước của một link, trước khi tải và chuyển thành chữ. */
data class LinkPreview(
    val sourceUrl: String,
    val title: String,
    val uploader: String,
    val durationSec: Long,          // -1 = chưa rõ
    val thumbnailUrl: String?,
    val downloadUrl: String,
    val fileExtension: String,
    val serviceLabel: String,
    val formatLabel: String,        // ví dụ "m4a · 128 kbps" hoặc "file trực tiếp"
    val sizeBytes: Long = -1,
    val videoHeight: Int = 0,       // chiều cao luồng hình (lồng tiếng), 0 = chưa rõ
)

/** Luồng phát trực tiếp trong app: hình + tiếng gốc (tách hoặc chung). */
data class PlaybackStreams(
    val videoUrl: String,
    val audioUrl: String?,      // null = luồng hình đã có tiếng
    val title: String,
    val videoHeight: Int = 0,
)

/** Logic phân loại link thuần, có unit test. */
object LinkLogic {

    enum class Kind { DIRECT_MEDIA, SERVICE, UNSUPPORTED_SOCIAL, UNKNOWN }

    private val MEDIA_EXTENSIONS = setOf(
        "mp4", "m4v", "mov", "mkv", "webm", "avi",
        "mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "amr", "3gp",
    )

    private val SERVICE_HOSTS = listOf(
        "youtube.com", "youtu.be", "youtube-nocookie.com",
        "soundcloud.com", "bandcamp.com",
    )

    private val SOCIAL_HOSTS = listOf(
        "facebook.com", "fb.watch", "tiktok.com", "instagram.com",
        "threads.net", "x.com", "twitter.com",
    )

    /** Lấy URL đầu tiên trong đoạn văn bản được chia sẻ/dán vào. */
    fun extractFirstUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val match = Regex("""https?://[^\s<>"']+""").find(text) ?: return null
        return match.value.trimEnd('.', ',', ')', ']', '}', '!', '?', ';')
    }

    fun classify(url: String): Kind {
        val uri = try {
            URI(url.trim())
        } catch (_: Exception) {
            return Kind.UNKNOWN
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return Kind.UNKNOWN
        val host = (uri.host ?: return Kind.UNKNOWN).lowercase().removePrefix("www.")
        if (SOCIAL_HOSTS.any { host == it || host.endsWith(".$it") }) {
            return Kind.UNSUPPORTED_SOCIAL
        }
        if (SERVICE_HOSTS.any { host == it || host.endsWith(".$it") } ||
            host.contains("peertube")
        ) {
            return Kind.SERVICE
        }
        val path = uri.path ?: ""
        val extension = path.substringAfterLast('.', "").lowercase()
        if (extension in MEDIA_EXTENSIONS) return Kind.DIRECT_MEDIA
        return Kind.UNKNOWN
    }

    fun mediaExtension(url: String): String? {
        val path = try {
            URI(url).path ?: return null
        } catch (_: Exception) {
            return null
        }
        val extension = path.substringAfterLast('.', "").lowercase()
        return extension.takeIf { it in MEDIA_EXTENSIONS }
    }

    fun fileNameFromUrl(url: String): String {
        val path = try {
            URI(url).path ?: ""
        } catch (_: Exception) {
            ""
        }
        val raw = path.substringAfterLast('/').ifBlank { "noi-dung-tu-link" }
        return try {
            URLDecoder.decode(raw, "UTF-8")
        } catch (_: Exception) {
            raw
        }
    }

    /**
     * Chọn luồng hình theo chất lượng: cao nhất không vượt [maxHeight]
     * (0 = Cao nhất). Không có luồng nào thấp hơn mức chọn thì lấy luồng
     * thấp nhất còn lại để vẫn lồng tiếng được (báo chất lượng thực tế).
     * Trả chỉ số trong [heights], -1 nếu danh sách trống.
     */
    fun pickBestHeightIndex(heights: List<Int>, maxHeight: Int): Int {
        if (heights.isEmpty()) return -1
        if (maxHeight <= 0) {
            return heights.indices.maxByOrNull { heights[it] } ?: -1
        }
        val within = heights.indices.filter { heights[it] in 1..maxHeight }
        if (within.isNotEmpty()) {
            return within.maxByOrNull { heights[it] } ?: -1
        }
        val above = heights.indices.filter { heights[it] > maxHeight }
        if (above.isNotEmpty()) {
            return above.minByOrNull { heights[it] } ?: -1
        }
        return 0
    }

    fun serviceLabel(url: String): String {
        val host = try {
            (URI(url).host ?: "").lowercase()
        } catch (_: Exception) {
            ""
        }
        return when {
            host.contains("youtu") -> "YouTube"
            host.contains("soundcloud") -> "SoundCloud"
            host.contains("bandcamp") -> "Bandcamp"
            host.contains("peertube") -> "PeerTube"
            else -> "Link trực tiếp"
        }
    }
}

/**
 * Lấy nội dung từ link: link media trực tiếp tải thẳng; YouTube/SoundCloud/
 * PeerTube/Bandcamp qua NewPipeExtractor (chỉ luồng audio-only, không cần
 * tài khoản hay API key). Phần nhận dạng vẫn chạy hoàn toàn trên máy.
 * Chỉ dùng với nội dung người dùng có quyền sử dụng.
 */
object LinkResolver {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    @Volatile
    private var extractorReady = false

    class LinkException(message: String) : Exception(message)

    fun ensureNetworkAllowed(context: Context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager?.activeNetwork
            ?: throw LinkException(
                "Không có kết nối mạng. Tính năng dán link cần Internet để tải nội dung; " +
                    "phần chuyển thành chữ vẫn chạy trên máy.",
            )
        val capabilities = manager.getNetworkCapabilities(network)
            ?: throw LinkException("Mạng hiện tại không vào được Internet. Hãy kiểm tra lại kết nối.")
        val hasInternet = capabilities.hasCapability(
            NetworkCapabilities.NET_CAPABILITY_INTERNET,
        )
        if (!hasInternet) {
            throw LinkException("Mạng hiện tại không vào được Internet. Hãy kiểm tra lại kết nối.")
        }
        if (AppSettings.linkWifiOnly(context)) {
            val onWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            if (!onWifi) {
                throw LinkException(
                    "Cài đặt đang bật “Chỉ tải link khi có Wi-Fi” nhưng máy chưa kết nối Wi-Fi. " +
                        "Hãy nối Wi-Fi hoặc tắt tùy chọn này trong Cài đặt.",
                )
            }
        }
    }

    /** Lấy thông tin xem trước. Chạy ngoài UI thread. */
    fun resolve(context: Context, rawUrl: String): LinkPreview {
        val url = LinkLogic.extractFirstUrl(rawUrl) ?: rawUrl.trim()
        ensureNetworkAllowed(context)
        return when (LinkLogic.classify(url)) {
            LinkLogic.Kind.DIRECT_MEDIA -> resolveDirect(url)
            LinkLogic.Kind.SERVICE -> resolveService(url)
            LinkLogic.Kind.UNSUPPORTED_SOCIAL -> throw LinkException(
                "NgheRaChữ chưa hỗ trợ link Facebook/TikTok/Instagram/X. " +
                    "Hãy tải file về máy rồi chọn file, hoặc dùng link YouTube/file media trực tiếp.",
            )
            LinkLogic.Kind.UNKNOWN -> {
                // Thử NewPipeExtractor cho các trang nó biết (PeerTube instance lạ...),
                // không được thì báo rõ cách dùng.
                try {
                    resolveService(url)
                } catch (e: LinkException) {
                    throw LinkException(
                        "Link này không phải file media trực tiếp và không thuộc trang được hỗ trợ " +
                            "(YouTube, SoundCloud, PeerTube, Bandcamp). Nếu đây là link tải file, " +
                            "hãy dùng link kết thúc bằng .mp4/.mp3/.m4a/.ogg/.wav… Chi tiết: ${e.message}",
                    )
                }
            }
        }
    }

    private fun resolveDirect(url: String): LinkPreview {
        var size = -1L
        var contentType = ""
        try {
            val connection = openConnection(url, method = "HEAD")
            val code = connection.responseCode
            if (code in 200..299) {
                size = connection.contentLengthLong
                contentType = connection.contentType ?: ""
            }
            connection.disconnect()
        } catch (_: Exception) {
            // HEAD không bắt buộc; vẫn cho tải thử bằng GET.
        }
        if (contentType.startsWith("text/html")) {
            throw LinkException(
                "Link này mở ra một trang web chứ không phải file media. " +
                    "Hãy dán link YouTube hoặc link file trực tiếp (.mp4/.mp3/.m4a…).",
            )
        }
        val name = LinkLogic.fileNameFromUrl(url)
        return LinkPreview(
            sourceUrl = url,
            title = name.substringBeforeLast('.', name),
            uploader = LinkLogic.serviceLabel(url),
            durationSec = -1,
            thumbnailUrl = null,
            downloadUrl = url,
            fileExtension = LinkLogic.mediaExtension(url) ?: "mp4",
            serviceLabel = "Link trực tiếp",
            formatLabel = "file trực tiếp" +
                if (size > 0) " · ${formatBytes(size)}" else "",
            sizeBytes = size,
        )
    }

    private fun resolveService(url: String): LinkPreview {
        ensureExtractor()
        val info = try {
            val service = NewPipe.getServiceByUrl(url)
                ?: throw LinkException("Trang này không thuộc dịch vụ được hỗ trợ.")
            StreamInfo.getInfo(service, url)
        } catch (e: LinkException) {
            throw e
        } catch (e: Exception) {
            throw LinkException(friendlyError(e))
        }

        if (info.streamType == StreamType.LIVE_STREAM ||
            info.streamType == StreamType.AUDIO_LIVE_STREAM
        ) {
            throw LinkException(
                "Nội dung này đang livestream nên chưa chuyển thành chữ được. " +
                    "Hãy chờ buổi live kết thúc rồi thử lại link bản ghi.",
            )
        }

        val audioStreams = (info.audioStreams ?: emptyList()).filter { stream ->
            stream.isUrl && stream.content.isNotBlank() &&
                stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
        }
        if (audioStreams.isEmpty()) {
            throw LinkException(
                "Không tìm thấy luồng tiếng tải được của nội dung này. " +
                    "Có thể video bị giới hạn, cần đăng nhập, hoặc YouTube vừa đổi cách truy cập " +
                    "và app cần cập nhật bản mới.",
            )
        }

        // Ưu tiên m4a/aac (MediaCodec giải mã chắc chắn), bitrate vừa đủ cho ASR.
        // So sánh enum trực tiếp: MediaFormat tự khai báo trường name nên
        // format.name bị Kotlin báo ambiguity với Enum.name.
        fun formatRank(format: MediaFormat?): Int = when (format) {
            MediaFormat.M4A -> 0
            MediaFormat.MP3 -> 1
            MediaFormat.OGG -> 2
            MediaFormat.OPUS -> 3
            MediaFormat.WEBMA_OPUS -> 4
            MediaFormat.WEBMA -> 5
            else -> 6
        }
        val chosen = audioStreams.minWithOrNull(
            compareBy(
                { formatRank(it.format) },
                {
                    val bitrate = if (it.averageBitrate > 0) it.averageBitrate else 96
                    kotlin.math.abs(bitrate - 128)
                },
            ),
        ) ?: throw LinkException("Không chọn được luồng tiếng phù hợp.")

        val extension = when (chosen.format) {
            MediaFormat.M4A -> "m4a"
            MediaFormat.MP3 -> "mp3"
            MediaFormat.OGG -> "ogg"
            MediaFormat.OPUS, MediaFormat.WEBMA_OPUS, MediaFormat.WEBMA -> "webm"
            else -> "m4a"
        }
        val bitrate = chosen.averageBitrate
        return LinkPreview(
            sourceUrl = url,
            title = info.name?.takeIf { it.isNotBlank() } ?: "Nội dung từ link",
            uploader = info.uploaderName ?: "",
            durationSec = info.duration,
            thumbnailUrl = info.thumbnails?.firstOrNull()?.url,
            downloadUrl = chosen.content,
            fileExtension = extension,
            serviceLabel = LinkLogic.serviceLabel(url),
            formatLabel = extension + if (bitrate > 0) " · $bitrate kbps" else "",
        )
    }

    /**
     * Lấy luồng hình để lồng tiếng theo chất lượng [quality]: ưu tiên
     * video-only H264 (MPEG_4) cao nhất không vượt mức chọn để mux MP4
     * không cần nén lại; không có thì dùng luồng progressive (có cả tiếng).
     * Chạy ngoài UI thread.
     */
    fun resolveVideoStream(
        context: Context,
        sourceUrl: String,
        quality: DubVideoQuality = DubVideoQuality.P720,
    ): LinkPreview {
        ensureNetworkAllowed(context)
        ensureExtractor()
        val info = try {
            val service = NewPipe.getServiceByUrl(sourceUrl)
                ?: throw LinkException("Trang này không thuộc dịch vụ được hỗ trợ.")
            StreamInfo.getInfo(service, sourceUrl)
        } catch (e: LinkException) {
            throw e
        } catch (e: Exception) {
            throw LinkException(friendlyError(e))
        }
        if (info.streamType == StreamType.LIVE_STREAM ||
            info.streamType == StreamType.AUDIO_LIVE_STREAM
        ) {
            throw LinkException("Nội dung đang livestream nên chưa lồng tiếng được.")
        }
        val videoOnly = (info.videoOnlyStreams ?: emptyList()).filter { stream ->
            stream.isUrl && stream.content.isNotBlank() &&
                stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                stream.format == MediaFormat.MPEG_4
        }
        val progressive = (info.videoStreams ?: emptyList()).filter { stream ->
            stream.isUrl && stream.content.isNotBlank() &&
                stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                stream.format == MediaFormat.MPEG_4
        }
        fun pick(streams: List<org.schabi.newpipe.extractor.stream.VideoStream>) =
            LinkLogic.pickBestHeightIndex(streams.map { it.height }, quality.maxHeight)
                .takeIf { it >= 0 }?.let { streams[it] }
        val chosen = pick(videoOnly) ?: pick(progressive)
            ?: throw LinkException(
                "Không tìm thấy luồng hình H264 tải được để lồng tiếng. " +
                    "Video có thể chỉ có định dạng VP9/AV1, bị giới hạn, hoặc " +
                    "YouTube vừa đổi cách truy cập và app cần cập nhật bản mới.",
            )
        val height = chosen.height
        return LinkPreview(
            sourceUrl = sourceUrl,
            title = info.name?.takeIf { it.isNotBlank() } ?: "Video từ link",
            uploader = info.uploaderName ?: "",
            durationSec = info.duration,
            thumbnailUrl = info.thumbnails?.firstOrNull()?.url,
            downloadUrl = chosen.content,
            fileExtension = "mp4",
            serviceLabel = LinkLogic.serviceLabel(sourceUrl),
            formatLabel = "video H264" + if (height > 0) " ${height}p" else "",
            videoHeight = height,
        )
    }

    /**
     * Lấy luồng hình + tiếng gốc để xem trực tiếp trong app (không tải
     * file). Hình theo chất lượng [quality] đã chọn trong Cài đặt, ưu
     * tiên H264; hình/tiếng tách thì trình phát ghép hai luồng. Link
     * media trực tiếp phát thẳng một luồng. Chạy ngoài UI thread.
     */
    fun resolvePlayback(
        context: Context,
        sourceUrl: String,
        quality: DubVideoQuality = DubVideoQuality.P720,
    ): PlaybackStreams {
        ensureNetworkAllowed(context)
        if (LinkLogic.classify(sourceUrl) == LinkLogic.Kind.DIRECT_MEDIA) {
            return PlaybackStreams(
                videoUrl = sourceUrl,
                audioUrl = null,
                title = LinkLogic.fileNameFromUrl(sourceUrl),
            )
        }
        ensureExtractor()
        val info = try {
            val service = NewPipe.getServiceByUrl(sourceUrl)
                ?: throw LinkException("Trang này không thuộc dịch vụ được hỗ trợ.")
            StreamInfo.getInfo(service, sourceUrl)
        } catch (e: LinkException) {
            throw e
        } catch (e: Exception) {
            throw LinkException(friendlyError(e))
        }
        if (info.streamType == StreamType.LIVE_STREAM ||
            info.streamType == StreamType.AUDIO_LIVE_STREAM
        ) {
            throw LinkException("Nội dung đang livestream nên chưa xem trực tiếp được.")
        }
        fun usable(streams: List<org.schabi.newpipe.extractor.stream.VideoStream>) =
            streams.filter {
                it.isUrl && it.content.isNotBlank() &&
                    it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
            }
        fun pick(
            streams: List<org.schabi.newpipe.extractor.stream.VideoStream>,
        ): org.schabi.newpipe.extractor.stream.VideoStream? {
            val h264 = streams.filter { it.format == MediaFormat.MPEG_4 }
            val pool = h264.ifEmpty { streams }
            val index = LinkLogic.pickBestHeightIndex(
                pool.map { it.height }, quality.maxHeight,
            )
            return if (index >= 0) pool[index] else null
        }
        val title = info.name?.takeIf { it.isNotBlank() } ?: "Video từ link"
        val videoOnly = pick(usable(info.videoOnlyStreams ?: emptyList()))
        if (videoOnly != null) {
            val audio = (info.audioStreams ?: emptyList())
                .filter {
                    it.isUrl && it.content.isNotBlank() &&
                        it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
                }
                .minWithOrNull(
                    compareBy(
                        { if (it.format == MediaFormat.M4A) 0 else 1 },
                        {
                            val bitrate =
                                if (it.averageBitrate > 0) it.averageBitrate else 96
                            kotlin.math.abs(bitrate - 128)
                        },
                    ),
                )
            if (audio != null) {
                return PlaybackStreams(
                    videoUrl = videoOnly.content,
                    audioUrl = audio.content,
                    title = title,
                    videoHeight = videoOnly.height,
                )
            }
            // Luồng hình không tiếng mà không có luồng tiếng riêng:
            // rơi xuống luồng progressive có sẵn tiếng ở dưới, tuyệt
            // đối không trả luồng câm cho chế độ Tiếng gốc.
        }
        val progressive = pick(usable(info.videoStreams ?: emptyList()))
            ?: throw LinkException(
                "Không tìm thấy luồng hình phát trực tiếp được. Video có " +
                    "thể bị giới hạn, cần đăng nhập, hoặc YouTube vừa đổi " +
                    "cách truy cập và app cần cập nhật bản mới.",
            )
        return PlaybackStreams(
            videoUrl = progressive.content,
            audioUrl = null,
            title = title,
            videoHeight = progressive.height,
        )
    }

    private fun friendlyError(e: Exception): String {
        val message = (e.message ?: "").lowercase()
        return when {
            e is PrivateContentException || "private" in message ->
                "Nội dung này ở chế độ riêng tư nên không lấy được. " +
                    "Hãy dùng link công khai hoặc tải file về máy rồi chọn file."
            e is AgeRestrictedContentException || "age" in message ||
                "sign in to confirm your age" in message ->
                "Nội dung bị giới hạn tuổi/cần đăng nhập nên app không lấy được " +
                    "(app không dùng tài khoản YouTube). Hãy tải file về máy rồi chọn file."
            e is GeographicRestrictionException ||
                e is UnsupportedContentInCountryException ||
                "country" in message || "region" in message ->
                "Nội dung bị chặn theo khu vực nên không lấy được từ mạng hiện tại."
            e is PaidContentException || "premium" in message || "paid" in message ->
                "Nội dung trả phí/premium nên không lấy được. App chỉ xử lý nội dung công khai miễn phí."
            "sign in" in message || "login" in message || "bot" in message ||
                "confirm you're not a bot" in message ->
                "Trang đang yêu cầu đăng nhập/xác minh không phải bot nên app chưa lấy được. " +
                    "Hãy thử lại sau, đổi mạng, hoặc tải file về máy rồi chọn file."
            e is ContentNotAvailableException ->
                "Nội dung không còn khả dụng (đã xóa, ẩn hoặc link sai). Hãy kiểm tra lại link."
            e is IOException ->
                "Không tải được thông tin từ link: ${e.message ?: "lỗi mạng"}. " +
                    "Hãy kiểm tra kết nối rồi thử lại."
            else ->
                "Không lấy được nội dung từ link (${e.javaClass.simpleName}: ${e.message ?: "không rõ"}). " +
                    "Có thể trang vừa đổi cách truy cập và app cần cập nhật bản mới; " +
                    "trước mắt anh có thể tải file về máy rồi chọn file."
        }
    }

    @Synchronized
    private fun ensureExtractor() {
        if (!extractorReady) {
            NewPipe.init(HttpDownloader())
            extractorReady = true
        }
    }

    /** Downloader cho NewPipeExtractor bằng HttpURLConnection, giữ cookie đơn giản. */
    private class HttpDownloader : Downloader() {
        private val cookies = mutableMapOf<String, String>()

        override fun execute(request: Request): Response {
            val connection = (URL(request.url()).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                requestMethod = request.httpMethod()
                setRequestProperty("User-Agent", LinkResolver.USER_AGENT)
                request.headers()?.forEach { (name, values) ->
                    values.forEach { value -> addRequestProperty(name, value) }
                }
                val host = URL(request.url()).host
                synchronized(cookies) {
                    cookies[host]?.let { setRequestProperty("Cookie", it) }
                }
            }
            val data = request.dataToSend()
            if (data != null && data.isNotEmpty()) {
                connection.doOutput = true
                connection.outputStream.use { it.write(data) }
            }
            val code = connection.responseCode
            val headers = connection.headerFields
                .filterKeys { it != null }
                .mapKeys { it.key!! }
            headers["Set-Cookie"]?.let { setCookies ->
                val host = URL(request.url()).host
                val pairs = setCookies.map { it.substringBefore(';') }
                synchronized(cookies) {
                    val existing = cookies[host]
                    cookies[host] = (listOfNotNull(existing) + pairs).joinToString("; ")
                }
            }
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return Response(
                code,
                connection.responseMessage ?: "",
                headers,
                body,
                connection.url.toString(),
            )
        }
    }

    /**
     * Tải file media về cacheDir/link, có tiến độ và hủy được.
     * Dùng tải theo đoạn Range 8 MB khi máy chủ hỗ trợ (tránh bị bóp tốc độ
     * kiểu googlevideo), không hỗ trợ thì tải thẳng một luồng.
     */
    fun downloadToCache(
        context: Context,
        preview: LinkPreview,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ): File {
        ensureNetworkAllowed(context)
        val dir = File(context.cacheDir, "link").apply { mkdirs() }
        val safeTitle = TextExport.safeFileBaseName(preview.title).ifBlank { "noi-dung" }
        val target = File(dir, "$safeTitle.${preview.fileExtension}")
        val tmp = File(dir, target.name + ".tmp")
        tmp.delete()
        try {
            val chunkSize = 8L * 1024 * 1024
            var downloaded = 0L
            var total = preview.sizeBytes
            var useRange = true
            FileOutputStream(tmp).use { output ->
                while (true) {
                    if (isCancelled()) throw MediaDecoder.CancelledException()
                    val connection = openConnection(
                        preview.downloadUrl,
                        method = "GET",
                        rangeStart = if (useRange) downloaded else -1,
                        rangeEnd = if (useRange) downloaded + chunkSize - 1 else -1,
                    )
                    val code = connection.responseCode
                    when {
                        code == 206 -> {
                            val contentRange = connection.getHeaderField("Content-Range") ?: ""
                            val totalFromHeader = contentRange.substringAfterLast('/')
                                .toLongOrNull()
                            if (totalFromHeader != null && totalFromHeader > 0) {
                                total = totalFromHeader
                            }
                            val copied = copyStream(
                                connection, output, isCancelled,
                            ) { written ->
                                if (total > 0) {
                                    onProgress(
                                        ((downloaded + written).toFloat() / total)
                                            .coerceIn(0f, 1f),
                                    )
                                }
                            }
                            downloaded += copied
                            connection.disconnect()
                            if (copied == 0L) break
                            if (total > 0 && downloaded >= total) break
                        }
                        code in 200..299 -> {
                            // Máy chủ bỏ qua Range: tải toàn bộ trong một lượt.
                            if (downloaded > 0) {
                                throw LinkException(
                                    "Máy chủ tải file thay đổi cách trả dữ liệu giữa chừng. Hãy thử lại.",
                                )
                            }
                            if (total <= 0) total = connection.contentLengthLong
                            downloaded += copyStream(
                                connection, output, isCancelled,
                            ) { written ->
                                if (total > 0) {
                                    onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                                }
                            }
                            connection.disconnect()
                            break
                        }
                        code == 416 && downloaded > 0 -> {
                            connection.disconnect()
                            break
                        }
                        else -> {
                            connection.disconnect()
                            throw LinkException(
                                "Tải nội dung từ link thất bại: máy chủ trả về lỗi $code. " +
                                    "Link tải có thể đã hết hạn; hãy bấm “Lấy nội dung” lại.",
                            )
                        }
                    }
                    if (!useRange) break
                }
            }
            if (tmp.length() == 0L) {
                throw LinkException("File tải về trống. Hãy bấm “Lấy nội dung” lại rồi thử tiếp.")
            }
            if (target.exists()) target.delete()
            check(tmp.renameTo(target)) { "Không lưu được file tạm vào bộ nhớ đệm." }
            onProgress(1f)
            return target
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    private fun copyStream(
        connection: HttpURLConnection,
        output: FileOutputStream,
        isCancelled: () -> Boolean,
        onWritten: (Long) -> Unit,
    ): Long {
        var written = 0L
        connection.inputStream.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                if (isCancelled()) throw MediaDecoder.CancelledException()
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                written += read
                onWritten(written)
            }
        }
        return written
    }

    private fun openConnection(
        url: String,
        method: String,
        rangeStart: Long = -1,
        rangeEnd: Long = -1,
    ): HttpURLConnection {
        var current = url
        var redirects = 0
        while (true) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                requestMethod = method
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "*/*")
                if (rangeStart >= 0) {
                    setRequestProperty("Range", "bytes=$rangeStart-$rangeEnd")
                }
            }
            if (method == "HEAD") return connection
            val code = connection.responseCode
            if (code in 301..308) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank() || redirects >= 5) {
                    throw LinkException("Link tải chuyển hướng không hợp lệ hoặc quá nhiều lần.")
                }
                current = URL(URL(current), location).toString()
                redirects++
                continue
            }
            return connection
        }
    }

    fun formatBytes(bytes: Long): String = when {
        bytes < 0 -> "chưa rõ"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.0f KB".format(bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
        else -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    }
}
