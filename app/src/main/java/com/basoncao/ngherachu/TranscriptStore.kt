package com.basoncao.ngherachu

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Lịch sử lưu local trong filesDir/history, mỗi mục một file JSON. */
class TranscriptStore(context: Context) {

    private val dir: File = File(context.filesDir, "history").apply { mkdirs() }

    fun newId(): String = UUID.randomUUID().toString()

    @Synchronized
    fun save(transcript: Transcript) {
        val file = File(dir, transcript.id + ".json")
        val tmp = File(dir, transcript.id + ".json.tmp")
        tmp.writeText(toJson(transcript).toString())
        if (file.exists()) file.delete()
        tmp.renameTo(file)
    }

    @Synchronized
    fun list(): List<Transcript> {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?: return emptyList()
        return files.mapNotNull { file ->
            try {
                fromJson(JSONObject(file.readText()))
            } catch (_: Exception) {
                null  // file hỏng thì bỏ qua, không làm sập danh sách
            }
        }.sortedByDescending { it.createdAtMillis }
    }

    /** Đọc một mục theo id (khôi phục kết quả đang xem sau khi tạo lại Activity). */
    @Synchronized
    fun get(id: String): Transcript? {
        if (id.isBlank() || id.contains('/') || id.contains('\\')) return null
        val file = File(dir, "$id.json")
        if (!file.isFile) return null
        return try {
            fromJson(JSONObject(file.readText()))
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun delete(id: String) {
        File(dir, "$id.json").delete()
    }

    @Synchronized
    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }

    fun totalBytes(): Long =
        dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    private fun toJson(t: Transcript): JSONObject {
        val segments = JSONArray()
        for (segment in t.segments) {
            segments.put(
                JSONObject()
                    .put("s", segment.startSec)
                    .put("e", segment.endSec)
                    .put("t", segment.text)
                    .put("tt", segment.translatedText ?: JSONObject.NULL),
            )
        }
        return JSONObject()
            .put("id", t.id)
            .put("title", t.title)
            .put("createdAt", t.createdAtMillis)
            .put("lang", t.langCode)
            .put("source", t.sourceType)
            .put("duration", t.durationSec)
            .put("sourceUrl", t.sourceUrl ?: JSONObject.NULL)
            .put("sourceUri", t.sourceUri ?: JSONObject.NULL)
            .put("translatedLang", t.translatedLangCode ?: JSONObject.NULL)
            .put("segments", segments)
    }

    private fun fromJson(obj: JSONObject): Transcript {
        val segments = mutableListOf<Segment>()
        val array = obj.optJSONArray("segments") ?: JSONArray()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            segments += Segment(
                startSec = item.optDouble("s", 0.0),
                endSec = item.optDouble("e", 0.0),
                text = item.optString("t"),
                translatedText = item.optString("tt").takeIf { it.isNotBlank() },
            )
        }
        return Transcript(
            id = obj.getString("id"),
            title = obj.optString("title", "Không tên"),
            createdAtMillis = obj.optLong("createdAt", 0L),
            langCode = obj.optString("lang", "vi"),
            sourceType = obj.optString("source", "file"),
            durationSec = obj.optDouble("duration", 0.0),
            segments = segments,
            sourceUrl = obj.optString("sourceUrl").takeIf { it.isNotBlank() },
            sourceUri = obj.optString("sourceUri").takeIf { it.isNotBlank() },
            translatedLangCode = obj.optString("translatedLang").takeIf { it.isNotBlank() },
        )
    }
}
