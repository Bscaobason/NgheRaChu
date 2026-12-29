package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CustomVoiceLogicTest {

    private fun piperJson(
        sampleRate: Int = 22050,
        espeakVoice: String = "vi",
    ): String {
        val phonemes = (0..20).joinToString(",") { i ->
            "\"p$i\":[$i]"
        }
        return """
            {
              "audio": {"sample_rate": $sampleRate, "quality": "medium"},
              "espeak": {"voice": "$espeakVoice"},
              "phoneme_id_map": {"_":[0],"^":[1],"$":[2],$phonemes},
              "num_speakers": 1
            }
        """.trimIndent()
    }

    @Test
    fun parseValidVietnameseConfig() {
        val info = PiperConfigLogic.parse(piperJson())
        assertEquals(22050, info.sampleRate)
        assertEquals("vi", info.langCode)
        assertEquals("vi", info.espeakVoice)
        assertTrue(info.phonemeIds.size >= 20)
        assertEquals(0, info.phonemeIds["_"])
    }

    @Test
    fun parseEnglishConfigVariants() {
        assertEquals("en", PiperConfigLogic.parse(piperJson(espeakVoice = "en-us")).langCode)
        assertEquals("en", PiperConfigLogic.parse(piperJson(espeakVoice = "en_GB")).langCode)
        assertEquals("vi", PiperConfigLogic.parse(piperJson(espeakVoice = "vi-vn-x-south")).langCode)
    }

    @Test
    fun parseRejectsInvalidConfigs() {
        // Thiếu sample_rate
        assertConfigFails("""{"espeak":{"voice":"vi"},"phoneme_id_map":{"_":[0]}}""")
        // Sample rate vô lý
        assertConfigFails(piperJson(sampleRate = 100))
        // Ngôn ngữ ngoài vi/en
        assertConfigFails(piperJson(espeakVoice = "fr"))
        // Thiếu phoneme_id_map
        assertConfigFails(
            """{"audio":{"sample_rate":22050},"espeak":{"voice":"vi"}}""",
        )
    }

    private fun assertConfigFails(json: String) {
        try {
            PiperConfigLogic.parse(json)
            fail("Phải ném ConfigException cho: $json")
        } catch (expected: PiperConfigLogic.ConfigException) {
            // đúng kỳ vọng
        }
    }

    @Test
    fun phonemeMapHandlesUnicodeEscapes() {
        val json = piperJson().replace(
            "\"p0\":[0]",
            "\"\\u0259\":[30],\"\\u02c8\":[31]",
        )
        val map = PiperConfigLogic.parsePhonemeIdMap(json)
        assertEquals(30, map["ə"])
        assertEquals(31, map["ˈ"])
    }

    @Test
    fun tokensTextSortedById() {
        val tokens = PiperConfigLogic.tokensText(
            mapOf("b" to 2, "_" to 0, "a" to 1, " " to 3),
        )
        assertEquals("_ 0\na 1\nb 2\n", tokens)
    }

    @Test
    fun tokensTextSkipsMultiCodepointPhonemes() {
        // Config piper1-gpl có phoneme nhiều ký tự (nguyên âm đôi,
        // dấu thanh tổ hợp): bảng token sherpa chỉ chứa một code point.
        val tokens = PiperConfigLogic.tokensText(
            mapOf(
                "_" to 0, "^" to 1, "$" to 2, "a" to 3,
                "a\u02d0" to 4, "\u02c8a" to 5, " " to 6,
            ),
        )
        assertEquals("_ 0\n^ 1\n$ 2\na 3\n", tokens)
    }

    @Test
    fun parseRequiresBosEosPadAndSpeakers() {
        val info = PiperConfigLogic.parse(piperJson())
        assertEquals(1, info.numSpeakers)
        assertEquals("Vietnamese", info.languageName)
        // Thiếu ^/$ thì chặn ngay lúc nhập.
        assertConfigFails(
            """{"audio":{"sample_rate":22050},"espeak":{"voice":"vi"},""" +
                """"phoneme_id_map":{"_":[0],"a":[1],"b":[2],"c":[3],""" +
                """"d":[4],"e":[5],"f":[6],"g":[7],"h":[8],"i":[9],"j":[10]}}""",
        )
    }

    @Test
    fun onnxMetadataStampAndReadRoundtrip() {
        // ONNX tối thiểu: trường 1 (ir_version, varint) + trường 7
        // (graph, length-delimited) + metadata cũ phải bị thay.
        fun varint(value: Long): ByteArray {
            var remaining = value
            val bytes = mutableListOf<Byte>()
            while (true) {
                val bits = (remaining and 0x7F).toInt()
                remaining = remaining ushr 7
                if (remaining == 0L) {
                    bytes += bits.toByte(); break
                }
                bytes += (bits or 0x80).toByte()
            }
            return bytes.toByteArray()
        }
        fun field(number: Int, payload: ByteArray): ByteArray =
            varint((number shl 3 or 2).toLong()) +
                varint(payload.size.toLong()) + payload
        val graph = ByteArray(1000) { (it % 251).toByte() }
        val oldEntry = field(1, "comment".toByteArray()) +
            field(2, "old".toByteArray())
        val onnx = varint((1 shl 3 or 0).toLong()) + varint(8) +
            field(7, graph) + field(14, oldEntry)
        val info = PiperConfigLogic.parse(piperJson())
        // File thô chưa đóng metadata sherpa.
        assertFalse(
            OnnxPiperMetadata.isStamped(
                OnnxPiperMetadata.readMetadata(
                    java.io.ByteArrayInputStream(onnx),
                ),
                info,
            ),
        )
        val out = java.io.ByteArrayOutputStream()
        OnnxPiperMetadata.stamp(
            java.io.ByteArrayInputStream(onnx), out,
            OnnxPiperMetadata.requiredMetadata(info),
        )
        val stamped = out.toByteArray()
        val metadata = OnnxPiperMetadata.readMetadata(
            java.io.ByteArrayInputStream(stamped),
        )
        assertTrue(OnnxPiperMetadata.isStamped(metadata, info))
        assertEquals("piper", metadata["comment"])
        assertEquals("22050", metadata["sample_rate"])
        assertEquals("1", metadata["n_speakers"])
        // Trường graph giữ nguyên byte-for-byte.
        assertTrue(
            stamped.toList().windowed(graph.size).any {
                it == graph.toList()
            },
        )
    }

    @Test
    fun prettyNameAndSlug() {
        assertEquals("Banmai", PiperConfigLogic.prettyName("banmai.onnx"))
        assertEquals(
            "Ngoc huyen",
            PiperConfigLogic.prettyName("ngoc_huyen.onnx.json"),
        )
        assertEquals("custom-ban-mai", PiperConfigLogic.customId("Ban Mai"))
        assertEquals(
            "custom-ngoc-huyen",
            PiperConfigLogic.customId("Ngọc Huyền"),
        )
        assertEquals("custom-giong", PiperConfigLogic.customId("!!!"))
    }

    @Test
    fun parseDriveLinks() {
        assertEquals(
            DriveLink.Folder("1f_pCpvgqfvO4fdNKM7WS4zTuXC0HBskL"),
            DriveVoiceLogic.parseLink(
                "https://drive.google.com/drive/folders/" +
                    "1f_pCpvgqfvO4fdNKM7WS4zTuXC0HBskL?usp=sharing",
            ),
        )
        assertEquals(
            DriveLink.Folder("1AbCdEfGhIjKlMnOpQrStUv"),
            DriveVoiceLogic.parseLink(
                "https://drive.google.com/drive/u/0/folders/1AbCdEfGhIjKlMnOpQrStUv",
            ),
        )
        assertEquals(
            DriveLink.SingleFile("1AbCdEfGhIjKlMnOpQrStUv"),
            DriveVoiceLogic.parseLink(
                "https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUv/view?usp=sharing",
            ),
        )
        assertEquals(
            DriveLink.SingleFile("1AbCdEfGhIjKlMnOpQrStUv"),
            DriveVoiceLogic.parseLink(
                "https://drive.google.com/open?id=1AbCdEfGhIjKlMnOpQrStUv",
            ),
        )
        assertNull(DriveVoiceLogic.parseLink("https://example.com/voice.onnx"))
        assertTrue(
            DriveVoiceLogic.isDriveUrl(
                "https://drive.google.com/drive/folders/abc",
            ),
        )
        assertFalse(DriveVoiceLogic.isDriveUrl("https://example.com"))
    }

    @Test
    fun driveUrlsBuilt() {
        assertEquals(
            "https://drive.google.com/embeddedfolderview?id=ABC123#list",
            DriveVoiceLogic.embeddedFolderUrl("ABC123"),
        )
        assertEquals(
            "https://drive.usercontent.google.com/download?id=ABC123" +
                "&export=download&confirm=t",
            DriveVoiceLogic.downloadUrl("ABC123"),
        )
    }

    @Test
    fun parseEmbeddedFolderHtml() {
        val html = """
            <div class="flip-entry" id="entry-1AAAaaaAAAaaaAAAaaaAAA">
              <div class="flip-entry-thumb"></div>
              <div class="flip-entry-info">
                <div class="flip-entry-title">banmai.onnx</div>
              </div>
            </div>
            <div class="flip-entry" id="entry-1BBBbbbBBBbbbBBBbbbBBB">
              <div class="flip-entry-info">
                <div class="flip-entry-title">banmai.onnx.json</div>
              </div>
            </div>
            <div class="flip-entry" id="entry-1CCCcccCCCcccCCCcccCCC">
              <div class="flip-entry-info">
                <div class="flip-entry-title">kinhphat.onnx</div>
              </div>
            </div>
        """.trimIndent()
        val files = DriveVoiceLogic.parseEmbeddedFolder(html)
        assertEquals(3, files.size)
        assertEquals("banmai.onnx", files[0].name)
        assertEquals("1AAAaaaAAAaaaAAAaaaAAA", files[0].id)
        val pairs = DriveVoiceLogic.pairVoices(files)
        assertEquals(1, pairs.size)
        assertEquals("banmai", pairs[0].baseName)
        assertEquals("Banmai", pairs[0].label)
    }

    @Test
    fun pairVoicesDedupesAndIgnoresUnpaired() {
        val files = listOf(
            DriveFileEntry("id1", "kinhphat.onnx"),
            DriveFileEntry("id2", "kinhphat.onnx"),
            DriveFileEntry("id3", "kinhphat.onnx.json"),
            DriveFileEntry("id4", "duyoryx3175.onnx"),
            DriveFileEntry("id5", "duyorynx3175.onnx.json"),
            DriveFileEntry("id6", "readme.txt"),
            DriveFileEntry("id7", "MAIPHUONG.ONNX"),
            DriveFileEntry("id8", "maiphuong.onnx.json"),
        )
        val pairs = DriveVoiceLogic.pairVoices(files)
        assertEquals(listOf("kinhphat", "maiphuong"), pairs.map { it.baseName })
        assertEquals("id1", pairs[0].onnx.id)
    }

    @Test
    fun contentDispositionFileName() {
        assertEquals(
            "banmai.onnx",
            DriveVoiceLogic.fileNameFromContentDisposition(
                "attachment; filename=\"banmai.onnx\"",
            ),
        )
        assertEquals(
            "giọng.onnx",
            DriveVoiceLogic.fileNameFromContentDisposition(
                "attachment; filename*=UTF-8''gi%E1%BB%8Dng.onnx",
            ),
        )
        assertNull(DriveVoiceLogic.fileNameFromContentDisposition(null))
    }

    @Test
    fun looksLikeHtmlDetection() {
        assertTrue(
            DriveVoiceLogic.looksLikeHtml(
                "<!DOCTYPE html><html>".toByteArray(), null,
            ),
        )
        assertTrue(
            DriveVoiceLogic.looksLikeHtml(
                byteArrayOf(0x08, 0x01), "text/html; charset=utf-8",
            ),
        )
        assertFalse(
            DriveVoiceLogic.looksLikeHtml(
                byteArrayOf(0x08, 0x01, 0x12, 0x03), "application/octet-stream",
            ),
        )
        assertFalse(
            DriveVoiceLogic.looksLikeHtml(
                "{\"audio\":{}}".toByteArray(), "application/json",
            ),
        )
    }
}
