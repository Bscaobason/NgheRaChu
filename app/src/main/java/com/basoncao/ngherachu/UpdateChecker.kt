package com.basoncao.ngherachu

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Kiểm tra và tải cập nhật từ GitHub Release công khai của
 * Bscaobason/NgheRaChu. Đây là nơi DUY NHẤT app dùng mạng, và chỉ khi
 * người dùng bấm kiểm tra hoặc bật tự kiểm tra trong Cài đặt.
 * Âm thanh/văn bản không bao giờ được gửi đi.
 */
object UpdateChecker {

    const val REPO_URL = "https://github.com/Bscaobason/NgheRaChu"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/Bscaobason/NgheRaChu/releases/latest"

    data class UpdateInfo(
        val versionName: String,
        val tagName: String,
        val notes: String,
        val apkName: String,
        val apkUrl: String,
        val apkSizeBytes: Long,
    )

    sealed class CheckResult {
        data class Available(val info: UpdateInfo) : CheckResult()
        data object UpToDate : CheckResult()
        data class Failed(val message: String) : CheckResult()
    }

    fun currentVersionName(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.2.0"
    } catch (_: Exception) {
        "1.2.0"
    }

    fun currentVersionCode(context: Context): Long = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    } catch (_: Exception) {
        1L
    }

    /** Gọi API GitHub Release mới nhất. Chạy ngoài UI thread. */
    fun check(context: Context): CheckResult {
        val current = currentVersionName(context)
        return try {
            val connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "NgheRaChu/$current")
            }
            val code = connection.responseCode
            if (code == 404) {
                return CheckResult.Failed("Chưa có bản phát hành nào trên GitHub.")
            }
            if (code !in 200..299) {
                return CheckResult.Failed("GitHub trả về lỗi $code khi kiểm tra cập nhật.")
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name")
            val remoteVersion = UpdateLogic.versionFromTag(tag)
                ?: return CheckResult.Failed("Không đọc được phiên bản từ bản phát hành '$tag'.")
            if (!UpdateLogic.isNewer(remoteVersion, current)) {
                return CheckResult.UpToDate
            }
            val assets = json.optJSONArray("assets")
            var apkName: String? = null
            var apkUrl: String? = null
            var apkSize = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name")
                    if (UpdateLogic.isUpdateApkName(name)) {
                        apkName = name
                        apkUrl = asset.optString("browser_download_url")
                        apkSize = asset.optLong("size", 0L)
                        break
                    }
                }
            }
            if (apkName == null || apkUrl.isNullOrBlank()) {
                return CheckResult.Failed(
                    "Có bản $remoteVersion nhưng không thấy file APK NgheRaChu-*.apk đính kèm.",
                )
            }
            CheckResult.Available(
                UpdateInfo(
                    versionName = remoteVersion,
                    tagName = tag,
                    notes = json.optString("body").trim(),
                    apkName = apkName,
                    apkUrl = apkUrl,
                    apkSizeBytes = apkSize,
                ),
            )
        } catch (e: Exception) {
            CheckResult.Failed(
                "Không kiểm tra được cập nhật: ${e.message ?: e.javaClass.simpleName}. " +
                    "Hãy kiểm tra kết nối mạng rồi thử lại.",
            )
        }
    }

    /**
     * Tải APK về cacheDir/updates, kiểm tra dung lượng, gói và chữ ký
     * (phải cùng khóa ký với bản đang cài để cài đè được).
     * Chạy ngoài UI thread. Ném IllegalStateException với thông điệp tiếng Việt.
     */
    fun download(context: Context, info: UpdateInfo, onProgress: (Float) -> Unit): File {
        val dir = ApkFileProvider.updatesDir(context)
        val target = File(dir, info.apkName)
        val tmp = File(dir, info.apkName + ".tmp")
        try {
            var connection = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "NgheRaChu/${currentVersionName(context)}")
            }
            // GitHub chuyển hướng sang máy chủ lưu file; HttpURLConnection tự
            // theo chuyển hướng cùng giao thức https.
            var redirects = 0
            while (connection.responseCode in 301..308 && redirects < 5) {
                val location = connection.getHeaderField("Location")
                    ?: throw IllegalStateException("Máy chủ tải file chuyển hướng không hợp lệ.")
                connection.disconnect()
                connection = (URL(location).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "NgheRaChu/${currentVersionName(context)}")
                }
                redirects++
            }
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException(
                    "Tải bản cập nhật thất bại: máy chủ trả về ${connection.responseCode}.",
                )
            }
            val total = if (info.apkSizeBytes > 0) {
                info.apkSizeBytes
            } else {
                connection.contentLengthLong
            }
            connection.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (total > 0) {
                            onProgress((downloaded.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            if (info.apkSizeBytes > 0 && tmp.length() != info.apkSizeBytes) {
                throw IllegalStateException(
                    "File cập nhật tải về không đủ dung lượng " +
                        "(${tmp.length()}/${info.apkSizeBytes} byte). Hãy tải lại.",
                )
            }
            verifyApk(context, tmp, info)
            if (target.exists()) target.delete()
            check(tmp.renameTo(target)) { "Không lưu được file cập nhật vào bộ nhớ đệm." }
            onProgress(1f)
            return target
        } catch (e: IllegalStateException) {
            tmp.delete()
            throw e
        } catch (e: Exception) {
            tmp.delete()
            throw IllegalStateException(
                "Tải bản cập nhật thất bại: ${e.message ?: e.javaClass.simpleName}. " +
                    "Hãy kiểm tra kết nối mạng rồi thử lại.",
                e,
            )
        }
    }

    private fun verifyApk(context: Context, apk: File, info: UpdateInfo) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw IllegalStateException("File tải về không phải APK hợp lệ.")
        if (archive.packageName != context.packageName) {
            throw IllegalStateException(
                "File cập nhật thuộc gói '${archive.packageName}', không phải NgheRaChữ. Đã hủy cài đặt.",
            )
        }
        val archiveVersion = archive.versionName ?: ""
        if (!UpdateLogic.isNewer(archiveVersion, currentVersionName(context))) {
            throw IllegalStateException(
                "File tải về là phiên bản $archiveVersion, không mới hơn bản đang dùng.",
            )
        }
        // Chữ ký phải trùng bản đang cài, nếu không Android sẽ từ chối cài đè.
        val installed = pm.getPackageInfo(context.packageName, flags)
        val installedCerts = signingCertDigests(installed)
        val archiveCerts = signingCertDigests(archive)
        if (installedCerts.isNotEmpty() && archiveCerts.isNotEmpty() &&
            installedCerts.intersect(archiveCerts).isEmpty()
        ) {
            throw IllegalStateException(
                "Bản cập nhật ký bằng khóa khác bản đang cài nên không cài đè được. " +
                    "Đã hủy để tránh mất lịch sử; hãy báo lại nơi phát hành.",
            )
        }
    }

    private fun signingCertDigests(info: android.content.pm.PackageInfo): Set<String> {
        val digests = mutableSetOf<String>()
        try {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                info.signatures
            }
            signatures?.forEach { signature ->
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest(signature.toByteArray())
                digests += digest.joinToString("") { "%02x".format(it) }
            }
        } catch (_: Exception) {
        }
        return digests
    }
}

/** Logic so phiên bản thuần, có unit test. */
object UpdateLogic {

    /** "v1.2.3" / "1.2.3" -> "1.2.3"; không đọc được thì null. */
    fun versionFromTag(tag: String): String? {
        val match = Regex("""(\d+)\.(\d+)(?:\.(\d+))?""").find(tag.trim()) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: return null
        val patch = match.groupValues[3].toIntOrNull() ?: 0
        return "$major.$minor.$patch"
    }

    fun isNewer(remote: String, current: String): Boolean {
        val r = parse(remote) ?: return false
        val c = parse(current) ?: return false
        for (i in 0 until 3) {
            if (r[i] != c[i]) return r[i] > c[i]
        }
        return false
    }

    private fun parse(version: String): IntArray? {
        val normalized = versionFromTag(version) ?: return null
        val parts = normalized.split('.').map { it.toIntOrNull() ?: return null }
        return intArrayOf(parts[0], parts[1], parts[2])
    }

    fun isUpdateApkName(name: String): Boolean =
        Regex("""(?i)NgheRaChu-.*\.apk""").matches(name.trim())
}
