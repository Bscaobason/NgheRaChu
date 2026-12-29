package com.basoncao.ngherachu

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Cấp file APK cập nhật trong cacheDir/updates cho trình cài đặt hệ thống,
 * thay cho androidx FileProvider để app không cần dependency ngoài.
 * Chỉ phục vụ đúng thư mục updates, chặn đường dẫn thoát ra ngoài.
 */
class ApkFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun resolve(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException("Chưa có ngữ cảnh")
        val dir = File(ctx.cacheDir, "updates").canonicalFile
        val name = uri.lastPathSegment ?: throw FileNotFoundException("Thiếu tên file")
        val file = File(dir, name).canonicalFile
        if (file.parentFile != dir || !file.name.endsWith(".apk", ignoreCase = true)) {
            throw FileNotFoundException("Đường dẫn không hợp lệ")
        }
        return file
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = resolve(uri)
        if (!file.isFile) throw FileNotFoundException(file.name)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val file = resolve(uri)
        val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        if (file.isFile) {
            cursor.addRow(arrayOf<Any>(file.name, file.length()))
        }
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("Chỉ đọc")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("Chỉ đọc")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Chỉ đọc")

    companion object {
        const val AUTHORITY = "com.basoncao.ngherachu.fileprovider"

        fun uriFor(file: File): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(file.name)
                .build()

        fun updatesDir(context: Context): File =
            File(context.cacheDir, "updates").apply { mkdirs() }
    }
}
