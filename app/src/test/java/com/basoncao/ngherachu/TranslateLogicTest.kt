package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslateLogicTest {

    @Test
    fun batchesRespectItemAndCharLimits() {
        val texts = List(100) { "đoạn $it" }
        val batches = TranslateLogic.batches(texts, maxItems = 40, maxChars = 6000)
        assertEquals(3, batches.size)
        assertEquals(0 until 40, batches[0])
        assertEquals(80 until 100, batches[2])

        val longTexts = List(10) { "x".repeat(2000) }
        val byChars = TranslateLogic.batches(longTexts, maxItems = 40, maxChars = 6000)
        assertTrue(byChars.all { it.count() <= 3 })
        assertEquals(10, byChars.sumOf { it.count() })
    }

    @Test
    fun batchesEmptyAndSingle() {
        assertTrue(TranslateLogic.batches(emptyList()).isEmpty())
        assertEquals(listOf(0 until 1), TranslateLogic.batches(listOf("một")))
    }

    @Test
    fun parseGeminiJsonArray() {
        assertEquals(
            listOf("Xin chào", "thế giới"),
            TranslateLogic.parseJsonStringArray("""["Xin chào", "thế giới"]""", 2),
        )
        // Rào markdown + escape + unicode
        assertEquals(
            listOf("dòng 1\ndòng 2", "dấu \"ngoặc\"", "é"),
            TranslateLogic.parseJsonStringArray(
                "```json\n[\"dòng 1\\ndòng 2\", \"dấu \\\"ngoặc\\\"\", \"\\u00e9\"]\n```",
                3,
            ),
        )
    }

    @Test
    fun parseGeminiRejectsMismatchAndGarbage() {
        assertNull(TranslateLogic.parseJsonStringArray("""["một"]""", 2))
        assertNull(TranslateLogic.parseJsonStringArray("không phải json", 1))
        assertNull(TranslateLogic.parseJsonStringArray("""[123]""", 1))
        assertEquals(
            emptyList<String>(),
            TranslateLogic.parseJsonStringArray("[]", 0),
        )
    }

    @Test
    fun ttsRateClamped() {
        // Câu ngắn, ô dài -> đọc chậm nhất 0.7
        assertEquals(0.7f, TranslateLogic.ttsSpeechRate("Ngắn.", "vi", 10.0), 0.001f)
        // Câu rất dài, ô ngắn -> đọc nhanh nhất 1.6
        assertEquals(
            1.6f,
            TranslateLogic.ttsSpeechRate("x".repeat(500), "vi", 2.0),
            0.001f,
        )
        // Câu vừa ô -> quanh 1.0
        val rate = TranslateLogic.ttsSpeechRate("x".repeat(140), "vi", 10.0)
        assertTrue(rate in 0.9f..1.1f)
        assertEquals(1.6f, TranslateLogic.ttsSpeechRate("x", "vi", 0.0), 0.001f)
    }

    @Test
    fun bilingualAndTranslatedSrt() {
        val transcript = Transcript(
            id = "1",
            title = "Test",
            createdAtMillis = 0,
            langCode = "en",
            sourceType = "link",
            durationSec = 10.0,
            segments = listOf(
                Segment(0.0, 2.0, "Hello.", "Xin chào."),
                Segment(2.5, 4.0, "World.", null),
            ),
        )
        val bilingual = TextExport.toBilingualSrt(transcript)
        assertTrue(bilingual.contains("Hello.\nXin chào."))
        assertTrue(bilingual.contains("00:00:02,500 --> 00:00:04,000"))
        val translated = TextExport.toTranslatedSrt(transcript)
        assertTrue(translated.contains("Xin chào."))
        assertTrue(!translated.contains("Hello."))
        // Đoạn chưa dịch giữ bản gốc
        assertTrue(translated.contains("World."))
    }
}

class TranslateModelLogicTest {

    @org.junit.Test
    fun statusTextStates() {
        org.junit.Assert.assertTrue(
            TranslateModelLogic.statusText(true, true).contains("đã sẵn sàng"),
        )
        val partial = TranslateModelLogic.statusText(true, false)
        org.junit.Assert.assertTrue(partial.contains("Tiếng Việt: đã tải"))
        org.junit.Assert.assertTrue(partial.contains("English: chưa tải"))
    }

    @org.junit.Test
    fun classifyErrors() {
        org.junit.Assert.assertEquals(
            TranslateModelLogic.ErrorKind.TOO_LONG,
            TranslateModelLogic.classifyError("Timed out waiting for Task"),
        )
        org.junit.Assert.assertEquals(
            TranslateModelLogic.ErrorKind.PLAY_SERVICES,
            TranslateModelLogic.classifyError("Google Play services not available"),
        )
        org.junit.Assert.assertEquals(
            TranslateModelLogic.ErrorKind.NO_NETWORK,
            TranslateModelLogic.classifyError("Network error"),
        )
        org.junit.Assert.assertEquals(
            TranslateModelLogic.ErrorKind.OTHER,
            TranslateModelLogic.classifyError(null),
        )
    }

    @org.junit.Test
    fun elapsedLabelFormat() {
        org.junit.Assert.assertEquals("0:05", TranslateModelLogic.elapsedLabel(5))
        org.junit.Assert.assertEquals("12:34", TranslateModelLogic.elapsedLabel(754))
    }
}
