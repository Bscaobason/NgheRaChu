package com.basoncao.ngherachu

import android.content.Context
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.text.Normalizer
import java.util.Locale
import org.json.JSONObject

/**
 * Giọng Piper do người dùng tự nhập: từ cặp file .onnx + .onnx.json trên
 * máy, hoặc dán link Google Drive công khai để app tự tải. Giọng nhập lưu
 * trong thư mục riêng của app (piper-voices/custom-<slug>), dùng chung
 * pipeline sherpa-onnx với giọng tải sẵn. Người dùng tự chịu trách nhiệm
 * về quyền sử dụng giọng mình nhập.
 */

/** Thông tin đọc từ file .onnx.json của Piper. */
data class PiperConfigInfo(
    val sampleRate: Int,
    val espeakVoice: String,
    val langCode: String, // "vi" | "en"
    val phonemeIds: Map<String, Int>,
    val numSpeakers: Int = 1,
    val languageName: String = "Vietnamese",
)

/** Logic thuần kiểm tra cấu hình Piper + đặt tên giọng, có unit test. */
object PiperConfigLogic {

    class ConfigException(message: String) : Exception(message)

    /**
     * Đọc + kiểm tra nội dung .onnx.json: phải có audio.sample_rate hợp lệ,
     * espeak.voice thuộc tiếng Việt/Anh và phoneme_id_map đủ lớn.
     * Phân tích bằng biểu thức chính quy để logic chạy được trong unit
     * test JVM (không phụ thuộc org.json của Android).
     */
    fun parse(jsonText: String): PiperConfigInfo {
        val sampleRate = Regex(""""sample_rate"\s*:\s*(\d+)""")
            .find(jsonText)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw ConfigException(
                "File .onnx.json thiếu audio.sample_rate, không phải cấu " +
                    "hình giọng Piper hợp lệ.",
            )
        if (sampleRate !in 8000..48000) {
            throw ConfigException(
                "Tần số lấy mẫu $sampleRate Hz trong .onnx.json không hợp lệ.",
            )
        }
        val espeakVoice = Regex(""""voice"\s*:\s*"([^"]+)"""")
            .find(jsonText)?.groupValues?.get(1)?.trim()?.lowercase(Locale.ROOT)
            ?: throw ConfigException(
                "File .onnx.json thiếu espeak.voice nên app không biết " +
                    "giọng đọc ngôn ngữ nào.",
            )
        val langCode = when {
            espeakVoice == "vi" || espeakVoice.startsWith("vi-") ||
                espeakVoice.startsWith("vi_") -> "vi"
            espeakVoice == "en" || espeakVoice.startsWith("en-") ||
                espeakVoice.startsWith("en_") -> "en"
            else -> throw ConfigException(
                "Giọng này dùng espeak voice “$espeakVoice”, app hiện chỉ " +
                    "nhận giọng tiếng Việt (vi) hoặc tiếng Anh (en).",
            )
        }
        val phonemeIds = parsePhonemeIdMap(jsonText)
        if (phonemeIds.size < 10) {
            throw ConfigException(
                "File .onnx.json thiếu phoneme_id_map đầy đủ, không dùng " +
                    "được với sherpa-onnx.",
            )
        }
        // Ba ký hiệu bắt buộc của Piper: thiếu là sherpa-onnx tra bảng
        // token lỗi ở native, chặn ngay từ lúc nhập.
        val missing = listOf("_", "^", "$").filter { it !in phonemeIds }
        if (missing.isNotEmpty()) {
            throw ConfigException(
                "File .onnx.json thiếu ký hiệu bắt buộc " +
                    missing.joinToString(", ") +
                    " trong phoneme_id_map, không dùng được với sherpa-onnx.",
            )
        }
        val numSpeakers = Regex(""""num_speakers"\s*:\s*(\d+)""")
            .find(jsonText)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 1..1000 } ?: 1
        val languageName = Regex(""""name_english"\s*:\s*"([^"]+)"""")
            .find(jsonText)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: if (langCode == "vi") "Vietnamese" else "English"
        return PiperConfigInfo(
            sampleRate, espeakVoice, langCode, phonemeIds,
            numSpeakers, languageName,
        )
    }

    /** Trích phoneme_id_map: {"_":[0],"^":[1],...} kể cả khóa \uXXXX. */
    fun parsePhonemeIdMap(jsonText: String): Map<String, Int> {
        val keyIndex = jsonText.indexOf("\"phoneme_id_map\"")
        if (keyIndex < 0) return emptyMap()
        val open = jsonText.indexOf('{', keyIndex)
        if (open < 0) return emptyMap()
        // Tìm dấu đóng ngoặc khớp, bỏ qua ngoặc trong chuỗi.
        var depth = 0
        var inString = false
        var escaped = false
        var end = -1
        for (i in open until jsonText.length) {
            val c = jsonText[i]
            when {
                escaped -> escaped = false
                c == '\\' && inString -> escaped = true
                c == '"' -> inString = !inString
                !inString && c == '{' -> depth++
                !inString && c == '}' -> {
                    depth--
                    if (depth == 0) {
                        end = i
                        break
                    }
                }
            }
        }
        if (end < 0) return emptyMap()
        val body = jsonText.substring(open + 1, end)
        val entry = Regex(""""((?:\\.|[^"\\])*)"\s*:\s*\[\s*(\d+)""")
        val result = LinkedHashMap<String, Int>()
        for (match in entry.findAll(body)) {
            val phoneme = unescapeJsonString(match.groupValues[1])
            val id = match.groupValues[2].toIntOrNull() ?: continue
            if (phoneme.isNotEmpty()) result[phoneme] = id
        }
        return result
    }

    private fun unescapeJsonString(raw: String): String {
        if ('\\' !in raw) return raw
        val sb = StringBuilder()
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    'u' -> {
                        val hex = raw.substring(i + 2, minOf(i + 6, raw.length))
                        val code = hex.toIntOrNull(16)
                        if (code != null && hex.length == 4) {
                            sb.append(code.toChar())
                            i += 6
                        } else {
                            sb.append(next)
                            i += 2
                        }
                    }
                    'n' -> { sb.append('\n'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    else -> { sb.append(next); i += 2 }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    /**
     * Sinh tokens.txt cho sherpa-onnx từ phoneme_id_map: mỗi dòng
     * "phoneme id", xếp theo id tăng dần. Chỉ giữ phoneme đúng một
     * code point: bảng token của sherpa-onnx khóa theo từng ký tự,
     * phoneme nhiều ký tự (vd nguyên âm đôi trong config piper1-gpl)
     * và khoảng trắng phải bỏ, nếu không native đọc tokens lỗi.
     */
    fun tokensText(phonemeIds: Map<String, Int>): String =
        phonemeIds.entries
            .filter { (phoneme, _) ->
                phoneme.codePointCount(0, phoneme.length) == 1 &&
                    phoneme.none { it.isWhitespace() }
            }
            .sortedBy { it.value }
            .joinToString("\n") { (phoneme, id) -> "$phoneme $id" } + "\n"

    /** Tên hiển thị mặc định từ tên file: banmai.onnx -> Banmai. */
    fun prettyName(fileName: String): String {
        val base = fileName
            .removeSuffix(".onnx.json")
            .removeSuffix(".onnx")
            .replace('_', ' ')
            .replace('-', ' ')
            .trim()
        if (base.isEmpty()) return "Giọng Piper"
        return base.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
        }
    }

    /** Slug an toàn cho thư mục/id giọng: bỏ dấu tiếng Việt, a-z0-9-. */
    fun slug(label: String): String {
        val noAccent = Normalizer.normalize(label, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace('đ', 'd').replace('Đ', 'D')
        val slug = noAccent.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
        return slug.ifEmpty { "giong" }
    }

    fun customId(label: String): String = "custom-" + slug(label)
}

/** Một file trong thư mục Drive công khai. */
data class DriveFileEntry(val id: String, val name: String)

/** Cặp file tạo thành một giọng Piper trong thư mục Drive. */
data class DriveVoicePair(
    val baseName: String,
    val onnx: DriveFileEntry,
    val json: DriveFileEntry,
) {
    val label: String get() = PiperConfigLogic.prettyName(onnx.name)
}

sealed interface DriveLink {
    data class Folder(val id: String) : DriveLink
    data class SingleFile(val id: String) : DriveLink
}

/** Logic thuần cho link Google Drive, có unit test. */
object DriveVoiceLogic {

    private val ID = "[A-Za-z0-9_-]{10,}"

    /** Nhận diện link thư mục/file Drive ở các dạng phổ biến. */
    fun parseLink(url: String): DriveLink? {
        val trimmed = url.trim()
        Regex("""/drive/(?:u/\d+/)?folders/($ID)""").find(trimmed)?.let {
            return DriveLink.Folder(it.groupValues[1])
        }
        Regex("""/file/d/($ID)""").find(trimmed)?.let {
            return DriveLink.SingleFile(it.groupValues[1])
        }
        Regex("""[?&]id=($ID)""").find(trimmed)?.let {
            // open?id= / uc?id= / download?id= đều là file đơn lẻ.
            return DriveLink.SingleFile(it.groupValues[1])
        }
        return null
    }

    fun isDriveUrl(url: String): Boolean =
        url.contains("drive.google.com") || url.contains("drive.usercontent.google.com")

    /** Trang danh sách thư mục công khai, không cần API key/đăng nhập. */
    fun embeddedFolderUrl(folderId: String): String =
        "https://drive.google.com/embeddedfolderview?id=$folderId#list"

    /** Link tải trực tiếp; confirm=t bỏ qua trang cảnh báo quét virus. */
    fun downloadUrl(fileId: String): String =
        "https://drive.usercontent.google.com/download?id=$fileId" +
            "&export=download&confirm=t"

    /**
     * Đọc danh sách file từ HTML embeddedfolderview. Mỗi mục có dạng
     * <div class="flip-entry" id="entry-<id>">...<div
     * class="flip-entry-title">tên file</div>. Có đường dự phòng theo
     * href /file/d/<id> nếu Google đổi cấu trúc trang.
     */
    fun parseEmbeddedFolder(html: String): List<DriveFileEntry> {
        val entries = LinkedHashMap<String, DriveFileEntry>()
        val flip = Regex(
            """id="entry-($ID)"[\s\S]{0,2000}?class="flip-entry-title">([^<]+)<""",
        )
        for (match in flip.findAll(html)) {
            val name = unescapeHtml(match.groupValues[2]).trim()
            if (name.isNotEmpty()) {
                entries[match.groupValues[1]] =
                    DriveFileEntry(match.groupValues[1], name)
            }
        }
        if (entries.isEmpty()) {
            val href = Regex(
                """href="[^"]*/file/d/($ID)[^"]*"[^>]*>(?:<[^>]+>)*\s*([^<]+)""",
            )
            for (match in href.findAll(html)) {
                val name = unescapeHtml(match.groupValues[2]).trim()
                if (name.contains('.')) {
                    entries[match.groupValues[1]] =
                        DriveFileEntry(match.groupValues[1], name)
                }
            }
        }
        return entries.values.toList()
    }

    /**
     * Ghép cặp .onnx + .onnx.json cùng tên gốc (không phân biệt hoa
     * thường). File trùng tên (vd kinhphat.onnx lặp) chỉ lấy một.
     */
    fun pairVoices(files: List<DriveFileEntry>): List<DriveVoicePair> {
        val onnxByBase = LinkedHashMap<String, DriveFileEntry>()
        val jsonByBase = LinkedHashMap<String, DriveFileEntry>()
        for (file in files) {
            val lower = file.name.lowercase(Locale.ROOT)
            when {
                lower.endsWith(".onnx.json") ->
                    jsonByBase.putIfAbsent(lower.removeSuffix(".onnx.json"), file)
                lower.endsWith(".onnx") ->
                    onnxByBase.putIfAbsent(lower.removeSuffix(".onnx"), file)
            }
        }
        return onnxByBase.entries.mapNotNull { (base, onnx) ->
            jsonByBase[base]?.let { json -> DriveVoicePair(base, onnx, json) }
        }.sortedBy { it.baseName }
    }

    /** Tên file từ header Content-Disposition của Drive, nếu có. */
    fun fileNameFromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        Regex("""filename\*=UTF-8''([^;]+)""", RegexOption.IGNORE_CASE)
            .find(header)?.let {
                return try {
                    URLDecoder.decode(it.groupValues[1].trim('"'), "UTF-8")
                } catch (_: Exception) {
                    null
                }
            }
        Regex("""filename="([^"]+)"""").find(header)?.let {
            return it.groupValues[1]
        }
        Regex("""filename=([^;]+)""").find(header)?.let {
            return it.groupValues[1].trim().trim('"')
        }
        return null
    }

    /** Nội dung tải về là trang HTML (đăng nhập/cảnh báo) chứ không phải file. */
    fun looksLikeHtml(firstBytes: ByteArray, contentType: String?): Boolean {
        if (contentType?.contains("text/html", ignoreCase = true) == true) {
            return true
        }
        val head = String(firstBytes, Charsets.UTF_8)
            .trimStart().lowercase(Locale.ROOT)
        return head.startsWith("<!doctype") || head.startsWith("<html") ||
            head.startsWith("<?xml")
    }

    private fun unescapeHtml(text: String): String = text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
}

/** Lưu trữ giọng Piper người dùng tự nhập. */
object CustomVoiceStore {

    private const val META_FILE = "meta.json"
    private const val CONFIG_FILE = "voice.onnx.json"
    private const val MODEL_FILE = "voice.onnx"

    fun dirFor(context: Context, id: String): File =
        File(PiperVoiceStore.voicesDir(context), id)

    fun exists(context: Context, id: String): Boolean =
        File(dirFor(context, id), META_FILE).isFile

    /** Tất cả giọng đã nhập, đọc từ meta.json từng thư mục custom-*. */
    fun list(context: Context): List<PiperVoice> {
        val root = PiperVoiceStore.voicesDir(context)
        val dirs = root.listFiles { f ->
            f.isDirectory && f.name.startsWith("custom-")
        } ?: return emptyList()
        return dirs.mapNotNull { dir -> readMeta(dir) }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
    }

    fun byId(context: Context, id: String?): PiperVoice? {
        if (id.isNullOrBlank() || !id.startsWith("custom-")) return null
        return readMeta(dirFor(context, id))
    }

    private fun readMeta(dir: File): PiperVoice? {
        val meta = File(dir, META_FILE)
        if (!meta.isFile) return null
        return try {
            val json = JSONObject(meta.readText())
            PiperVoice(
                id = dir.name,
                langCode = json.optString("langCode", "vi"),
                label = json.optString("label", dir.name),
                approxBytes = File(dir, MODEL_FILE).length(),
                licenseNote = "Giọng anh tự nhập — anh tự chịu trách " +
                    "nhiệm quyền sử dụng giọng này.",
                custom = true,
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Cài một giọng từ file .onnx đã có trên máy (file tạm khi nhập/tải)
     * + nội dung .onnx.json đã kiểm tra. Sinh tokens.txt từ
     * phoneme_id_map. [overwrite] false mà trùng id thì ném lỗi để giao
     * diện hỏi ghi đè/đổi tên trước.
     */
    fun install(
        context: Context,
        label: String,
        info: PiperConfigInfo,
        configJsonText: String,
        onnxFile: File,
        overwrite: Boolean,
    ): PiperVoice {
        if (onnxFile.length() < 10_000_000) {
            throw PiperVoiceStore.VoiceDownloadException(
                "File .onnx chỉ ${onnxFile.length() / 1_000_000} MB, quá nhỏ " +
                    "so với giọng Piper (khoảng 60 MB). Hãy kiểm tra lại file.",
            )
        }
        val id = PiperConfigLogic.customId(label)
        val dir = dirFor(context, id)
        if (exists(context, id) && !overwrite) {
            throw PiperVoiceStore.VoiceDownloadException(
                "Đã có giọng tên “$label” trong app.",
            )
        }
        val tmpDir = File(PiperVoiceStore.voicesDir(context), "$id.tmp")
        tmpDir.deleteRecursively()
        tmpDir.mkdirs()
        try {
            onnxFile.inputStream().use { input ->
                FileOutputStream(File(tmpDir, MODEL_FILE)).use { output ->
                    input.copyTo(output, 64 * 1024)
                }
            }
            // Đóng metadata sherpa vào file model: giọng Piper thô
            // chưa có metadata, sherpa-onnx mở là _Exit ở native.
            val tmpModel = File(tmpDir, MODEL_FILE)
            if (!OnnxPiperMetadata.isStamped(
                    OnnxPiperMetadata.readMetadata(tmpModel), info,
                )
            ) {
                OnnxPiperMetadata.stampInPlace(tmpModel, info)
            }
            File(tmpDir, CONFIG_FILE).writeText(configJsonText)
            File(tmpDir, "tokens.txt")
                .writeText(PiperConfigLogic.tokensText(info.phonemeIds))
            val meta = JSONObject()
                .put("label", label)
                .put("langCode", info.langCode)
                .put("sampleRate", info.sampleRate)
                .put("espeakVoice", info.espeakVoice)
            File(tmpDir, META_FILE).writeText(meta.toString())
            dir.deleteRecursively()
            if (!tmpDir.renameTo(dir)) {
                tmpDir.copyRecursively(dir, overwrite = true)
                tmpDir.deleteRecursively()
            }
        } catch (e: Exception) {
            tmpDir.deleteRecursively()
            throw e
        }
        return byId(context, id) ?: PiperVoice(
            id = id,
            langCode = info.langCode,
            label = label,
            approxBytes = onnxFile.length(),
            licenseNote = "Giọng anh tự nhập.",
            custom = true,
        )
    }

    fun rename(context: Context, voice: PiperVoice, newLabel: String) {
        val dir = dirFor(context, voice.id)
        val metaFile = File(dir, META_FILE)
        val json = try {
            JSONObject(metaFile.readText())
        } catch (_: Exception) {
            JSONObject().put("langCode", voice.langCode)
        }
        json.put("label", newLabel)
        metaFile.writeText(json.toString())
    }

    fun delete(context: Context, voice: PiperVoice) {
        dirFor(context, voice.id).deleteRecursively()
    }
}

/** Tải giọng Piper từ link Google Drive công khai. */
object DriveVoiceDownloader {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    private fun openFollowingRedirects(
        urlText: String,
        isCancelled: () -> Boolean,
    ): HttpURLConnection {
        var url = URL(urlText)
        for (hop in 0..6) {
            if (isCancelled()) {
                throw PiperVoiceStore.VoiceDownloadException("Đã hủy tải giọng.")
            }
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) {
                    throw PiperVoiceStore.VoiceDownloadException(
                        "Google Drive chuyển hướng lỗi. Hãy kiểm tra lại link.",
                    )
                }
                url = URL(url, location)
                continue
            }
            if (code == HttpURLConnection.HTTP_NOT_FOUND ||
                code == HttpURLConnection.HTTP_FORBIDDEN ||
                code == 401
            ) {
                connection.disconnect()
                throw PiperVoiceStore.VoiceDownloadException(
                    "Không mở được link Drive (HTTP $code). Link có thể chưa " +
                        "đặt công khai “Bất kỳ ai có đường liên kết”, hoặc " +
                        "đã bị xóa/hết hạn chia sẻ.",
                )
            }
            if (code != HttpURLConnection.HTTP_OK) {
                connection.disconnect()
                throw PiperVoiceStore.VoiceDownloadException(
                    "Google Drive trả lỗi HTTP $code. Hãy thử lại sau.",
                )
            }
            return connection
        }
        throw PiperVoiceStore.VoiceDownloadException(
            "Link Drive chuyển hướng quá nhiều lần.",
        )
    }

    /** Đọc danh sách cặp giọng trong thư mục Drive công khai. */
    fun listFolderVoices(
        context: Context,
        folderId: String,
        isCancelled: () -> Boolean,
    ): List<DriveVoicePair> {
        PiperVoiceStore.checkWifiOrThrow(context)
        val connection = openFollowingRedirects(
            DriveVoiceLogic.embeddedFolderUrl(folderId), isCancelled,
        )
        val html = try {
            BufferedInputStream(connection.inputStream).use { input ->
                val bytes = input.readBytes()
                if (bytes.size > 8_000_000) {
                    throw PiperVoiceStore.VoiceDownloadException(
                        "Trang thư mục Drive quá lớn, app không đọc được danh sách.",
                    )
                }
                String(bytes, Charsets.UTF_8)
            }
        } finally {
            connection.disconnect()
        }
        val files = DriveVoiceLogic.parseEmbeddedFolder(html)
        if (files.isEmpty()) {
            throw PiperVoiceStore.VoiceDownloadException(
                "Không đọc được danh sách file trong thư mục Drive. Thư mục " +
                    "có thể chưa công khai, trống, hoặc Google vừa đổi cấu " +
                    "trúc trang. Hãy đặt chia sẻ “Bất kỳ ai có đường liên " +
                    "kết” rồi thử lại.",
            )
        }
        val pairs = DriveVoiceLogic.pairVoices(files)
        if (pairs.isEmpty()) {
            throw PiperVoiceStore.VoiceDownloadException(
                "Thư mục có ${files.size} file nhưng không thấy cặp giọng " +
                    "Piper nào (.onnx + .onnx.json cùng tên).",
            )
        }
        return pairs
    }

    /**
     * Tải một file Drive về [dest], báo tiến độ (byte đã tải, tổng byte
     * hoặc -1). Chặn trang HTML đăng nhập/cảnh báo quét virus giả danh
     * file. Trả tên file gốc nếu Drive cho biết.
     */
    fun downloadFile(
        context: Context,
        fileId: String,
        dest: File,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long) -> Unit,
    ): String? {
        PiperVoiceStore.checkWifiOrThrow(context)
        val connection = openFollowingRedirects(
            DriveVoiceLogic.downloadUrl(fileId), isCancelled,
        )
        try {
            val fileName = DriveVoiceLogic.fileNameFromContentDisposition(
                connection.getHeaderField("Content-Disposition"),
            )
            val total = connection.contentLengthLong
            BufferedInputStream(connection.inputStream).use { input ->
                // Đọc trước một đoạn để nhận diện trang HTML.
                val head = ByteArray(512)
                var headRead = 0
                while (headRead < head.size) {
                    val read = input.read(head, headRead, head.size - headRead)
                    if (read < 0) break
                    headRead += read
                }
                if (DriveVoiceLogic.looksLikeHtml(
                        head.copyOf(headRead), connection.contentType,
                    )
                ) {
                    throw PiperVoiceStore.VoiceDownloadException(
                        "Google Drive trả về trang web thay vì file giọng. " +
                            "Link có thể chưa công khai, cần đăng nhập, hoặc " +
                            "bị chặn quét virus với file lớn. Hãy đặt chia " +
                            "sẻ “Bất kỳ ai có đường liên kết” rồi thử lại.",
                    )
                }
                FileOutputStream(dest).use { output ->
                    output.write(head, 0, headRead)
                    var done = headRead.toLong()
                    onProgress(done, total)
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) {
                            throw PiperVoiceStore.VoiceDownloadException(
                                "Đã hủy tải giọng.",
                            )
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        onProgress(done, total)
                    }
                }
            }
            return fileName
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Metadata ONNX mà sherpa-onnx bắt buộc phải có trong file model Piper:
 * sherpa đọc `comment=piper`, `sample_rate`, `n_speakers`… từ
 * metadata_props của ONNX; thiếu khóa nào nó gọi _Exit(-1) ở native,
 * app văng hẳn không bắt được bằng try/catch. Giọng chuẩn tải từ
 * sherpa-onnx đã được đóng metadata sẵn, còn giọng Piper thô do người
 * dùng tự nhập (file .onnx + .onnx.json) thì chưa — đó là nguyên nhân
 * nghe thử giọng tự nhập làm văng app trong khi Vais1000 bình thường.
 *
 * Object này đọc/đóng metadata bằng cách duyệt protobuf cấp trên cùng
 * của file ONNX theo luồng (không nạp cả file 60 MB vào RAM): giữ
 * nguyên mọi trường trừ metadata_props (trường 14), rồi ghi lại bộ
 * metadata chuẩn như script add_meta_data.py của sherpa-onnx.
 */
object OnnxPiperMetadata {

    private const val FIELD_METADATA_PROPS = 14

    /** Metadata cần đóng cho một giọng Piper tự nhập. */
    fun requiredMetadata(info: PiperConfigInfo): Map<String, String> =
        linkedMapOf(
            "model_type" to "vits",
            "comment" to "piper",
            "language" to info.languageName,
            "voice" to info.espeakVoice,
            "version" to "1",
            "has_espeak" to "1",
            "has_g2pw" to "0",
            "n_speakers" to info.numSpeakers.toString(),
            // sherpa-onnx sửa sample_rate 22500 (lỗi ghi trong một số
            // config Piper) thành 22050 khi đóng metadata.
            "sample_rate" to
                (if (info.sampleRate == 22500) 22050 else info.sampleRate)
                    .toString(),
        )

    /** Metadata hiện có đủ và khớp cấu hình chưa. */
    fun isStamped(
        metadata: Map<String, String>,
        info: PiperConfigInfo,
    ): Boolean {
        val required = requiredMetadata(info)
        return required.all { (key, value) -> metadata[key] == value }
    }

    /** Đọc metadata_props của file ONNX; rỗng nếu file chưa đóng. */
    fun readMetadata(file: File): Map<String, String> =
        file.inputStream().buffered().use { readMetadata(it) }

    fun readMetadata(input: InputStream): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        while (true) {
            val tag = readVarint(input) ?: break
            val field = (tag ushr 3).toInt()
            when ((tag and 0x7).toInt()) {
                0 -> readVarint(input)
                    ?: throw IOException("File ONNX hỏng (varint cụt).")
                1 -> skipFully(input, 8)
                5 -> skipFully(input, 4)
                2 -> {
                    val length = readVarint(input)
                        ?: throw IOException("File ONNX hỏng (độ dài cụt).")
                    if (field == FIELD_METADATA_PROPS) {
                        val payload = readFully(input, length)
                        parseStringEntry(payload)?.let { (key, value) ->
                            result[key] = value
                        }
                    } else {
                        skipFully(input, length)
                    }
                }
                else -> throw IOException(
                    "File ONNX hỏng (wire type lạ ở trường $field).",
                )
            }
        }
        return result
    }

    /**
     * Đóng metadata vào [file] tại chỗ (ghi file tạm cùng thư mục rồi
     * đổi tên), giữ nguyên mọi trường protobuf khác byte-for-byte.
     */
    fun stampInPlace(file: File, info: PiperConfigInfo) {
        val tmp = File(file.parentFile, file.name + ".stamp-tmp")
        try {
            file.inputStream().buffered().use { input ->
                tmp.outputStream().buffered().use { output ->
                    stamp(input, output, requiredMetadata(info))
                }
            }
            if (tmp.length() < file.length() / 2) {
                throw IOException("Đóng metadata giọng lỗi (file ra quá nhỏ).")
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    /** Chép ONNX từ [input] sang [output], thay metadata_props. */
    fun stamp(
        input: InputStream,
        output: OutputStream,
        metadata: Map<String, String>,
    ) {
        while (true) {
            val tagBytes = readVarintBytes(input) ?: break
            val tag = decodeVarint(tagBytes)
            val field = (tag ushr 3).toInt()
            val keep = field != FIELD_METADATA_PROPS
            if (keep) output.write(tagBytes)
            when ((tag and 0x7).toInt()) {
                0 -> {
                    val value = readVarintBytes(input)
                        ?: throw IOException("File ONNX hỏng (varint cụt).")
                    if (keep) output.write(value)
                }
                1 -> copyOrSkip(input, output, 8, keep)
                5 -> copyOrSkip(input, output, 4, keep)
                2 -> {
                    val lengthBytes = readVarintBytes(input)
                        ?: throw IOException("File ONNX hỏng (độ dài cụt).")
                    if (keep) output.write(lengthBytes)
                    copyOrSkip(input, output, decodeVarint(lengthBytes), keep)
                }
                else -> throw IOException(
                    "File ONNX hỏng (wire type lạ ở trường $field).",
                )
            }
        }
        for ((key, value) in metadata) {
            val entry = ByteArrayOutputStream().apply {
                writeLengthDelimited(1, key.toByteArray(Charsets.UTF_8))
                writeLengthDelimited(2, value.toByteArray(Charsets.UTF_8))
            }.toByteArray()
            output.write(encodeVarint(
                (FIELD_METADATA_PROPS shl 3 or 2).toLong(),
            ))
            output.write(encodeVarint(entry.size.toLong()))
            output.write(entry)
        }
        output.flush()
    }

    private fun parseStringEntry(payload: ByteArray): Pair<String, String>? {
        var key: String? = null
        var value: String? = null
        val input = ByteArrayInputStream(payload)
        while (true) {
            val tag = readVarint(input) ?: break
            val field = (tag ushr 3).toInt()
            when ((tag and 0x7).toInt()) {
                0 -> readVarint(input)
                1 -> skipFully(input, 8)
                5 -> skipFully(input, 4)
                2 -> {
                    val length = readVarint(input) ?: break
                    val bytes = readFully(input, length)
                    when (field) {
                        1 -> key = String(bytes, Charsets.UTF_8)
                        2 -> value = String(bytes, Charsets.UTF_8)
                    }
                }
                else -> return null
            }
        }
        val k = key ?: return null
        return k to (value ?: "")
    }

    private fun ByteArrayOutputStream.writeLengthDelimited(
        field: Int,
        payload: ByteArray,
    ) {
        write(encodeVarint((field shl 3 or 2).toLong()))
        write(encodeVarint(payload.size.toLong()))
        write(payload)
    }

    private fun encodeVarint(value: Long): ByteArray {
        var remaining = value
        val bytes = mutableListOf<Byte>()
        while (true) {
            val bits = (remaining and 0x7F).toInt()
            remaining = remaining ushr 7
            if (remaining == 0L) {
                bytes += bits.toByte()
                break
            }
            bytes += (bits or 0x80).toByte()
        }
        return bytes.toByteArray()
    }

    private fun decodeVarint(bytes: ByteArray): Long {
        var result = 0L
        var shift = 0
        for (byte in bytes) {
            result = result or ((byte.toLong() and 0x7F) shl shift)
            shift += 7
        }
        return result
    }

    /** Đọc một varint, trả null nếu đã hết luồng ngay từ byte đầu. */
    private fun readVarint(input: InputStream): Long? =
        readVarintBytes(input)?.let { decodeVarint(it) }

    private fun readVarintBytes(input: InputStream): ByteArray? {
        val bytes = mutableListOf<Byte>()
        while (true) {
            val byte = input.read()
            if (byte < 0) {
                if (bytes.isEmpty()) return null
                throw IOException("File ONNX hỏng (varint cụt).")
            }
            bytes += byte.toByte()
            if (byte and 0x80 == 0) break
            if (bytes.size > 10) {
                throw IOException("File ONNX hỏng (varint quá dài).")
            }
        }
        return bytes.toByteArray()
    }

    private fun readFully(input: InputStream, length: Long): ByteArray {
        if (length < 0 || length > 1_000_000) {
            throw IOException("File ONNX hỏng (trường metadata quá lớn).")
        }
        val bytes = ByteArray(length.toInt())
        var done = 0
        while (done < bytes.size) {
            val read = input.read(bytes, done, bytes.size - done)
            if (read < 0) throw IOException("File ONNX hỏng (cụt file).")
            done += read
        }
        return bytes
    }

    private fun skipFully(input: InputStream, length: Long) =
        copyOrSkip(input, null, length, keep = false)

    private fun copyOrSkip(
        input: InputStream,
        output: OutputStream?,
        length: Long,
        keep: Boolean,
    ) {
        if (length < 0) throw IOException("File ONNX hỏng (độ dài âm).")
        var remaining = length
        val buffer = ByteArray(64 * 1024)
        while (remaining > 0) {
            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read < 0) throw IOException("File ONNX hỏng (cụt file).")
            if (keep && output != null) output.write(buffer, 0, read)
            remaining -= read
        }
    }
}
