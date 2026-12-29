package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiKeyLogicTest {

    @Test
    fun quotaAndInvalidErrorsRotateKey() {
        assertEquals(
            GeminiKeyLogic.FailureAction.ROTATE_QUOTA,
            GeminiKeyLogic.classifyFailure(429, "Quota exceeded"),
        )
        assertEquals(
            GeminiKeyLogic.FailureAction.ROTATE_INVALID,
            GeminiKeyLogic.classifyFailure(400, "API key not valid"),
        )
        assertEquals(
            GeminiKeyLogic.FailureAction.ROTATE_INVALID,
            GeminiKeyLogic.classifyFailure(401, "unauthorized"),
        )
        assertEquals(
            GeminiKeyLogic.FailureAction.ROTATE_INVALID,
            GeminiKeyLogic.classifyFailure(403, "permission denied"),
        )
    }

    @Test
    fun modelAccessErrorSwitchesModelNotKey() {
        // Lỗi 404 thật trên máy: model ngừng cấp cho người dùng mới.
        assertEquals(
            GeminiKeyLogic.FailureAction.SWITCH_MODEL,
            GeminiKeyLogic.classifyFailure(
                404,
                "This model models/gemini-2.5-flash-lite is no longer " +
                    "available to new users.",
            ),
        )
    }

    @Test
    fun serverAndOtherErrorsDoNotRotate() {
        assertEquals(
            GeminiKeyLogic.FailureAction.STOP,
            GeminiKeyLogic.classifyFailure(500, "internal error"),
        )
        assertEquals(
            GeminiKeyLogic.FailureAction.STOP,
            GeminiKeyLogic.classifyFailure(503, "unavailable"),
        )
        assertEquals(
            GeminiKeyLogic.FailureAction.STOP,
            GeminiKeyLogic.classifyFailure(404, "path not found"),
        )
    }

    @Test
    fun attemptOrderStartsFromLastGoodKey() {
        assertEquals(listOf(0, 1, 2), GeminiKeyLogic.attemptOrder(3, 0))
        assertEquals(listOf(2, 0, 1), GeminiKeyLogic.attemptOrder(3, 2))
        assertEquals(listOf(0), GeminiKeyLogic.attemptOrder(1, 0))
        assertEquals(emptyList<Int>(), GeminiKeyLogic.attemptOrder(0, 0))
        // Chỉ số cũ vượt danh sách (key đã bị xóa) thì kẹp về cuối.
        assertEquals(listOf(1, 0), GeminiKeyLogic.attemptOrder(2, 5))
    }

    @Test
    fun failedKeysAreSkippedForWholeRun() {
        // Quy tắc thử một lần: key đã lỗi bị loại khỏi mọi lô còn lại,
        // kể cả khi thứ tự vòng lại chạm tới nó.
        assertEquals(
            listOf(1, 2),
            GeminiKeyLogic.remainingOrder(3, 0, setOf(0)),
        )
        // Lô sau bắt đầu từ key tốt gần nhất (1) nhưng key 0 đã lỗi ở lô
        // trước thì không được thử lại khi vòng tới cuối danh sách.
        assertEquals(
            listOf(1, 2),
            GeminiKeyLogic.remainingOrder(3, 1, setOf(0)),
        )
        assertEquals(
            listOf(2),
            GeminiKeyLogic.remainingOrder(3, 1, setOf(0, 1)),
        )
        // Hết key chưa thử: rỗng để báo lỗi, không quay vòng lại từ đầu.
        assertEquals(
            emptyList<Int>(),
            GeminiKeyLogic.remainingOrder(3, 1, setOf(0, 1, 2)),
        )
        assertEquals(
            listOf(2, 0, 1),
            GeminiKeyLogic.remainingOrder(3, 2, emptySet()),
        )
    }

    @Test
    fun maskedShowsOnlyLastFourChars() {
        assertEquals("••••wxyz", GeminiKeyLogic.masked("AIzaSyExamplewxyz"))
        assertEquals("••••", GeminiKeyLogic.masked("abc"))
        assertEquals("••••", GeminiKeyLogic.masked("abcd"))
        assertFalse(GeminiKeyLogic.masked("AIzaSySecret1234").contains("Secret"))
    }

    @Test
    fun duplicateDetectionTrims() {
        assertTrue(
            GeminiKeyLogic.isDuplicate(listOf("key-a", "key-b"), " key-b "),
        )
        assertFalse(GeminiKeyLogic.isDuplicate(listOf("key-a"), "key-c"))
        assertFalse(GeminiKeyLogic.isDuplicate(emptyList(), "key-a"))
    }

    @Test
    fun statusLabels() {
        assertEquals("chưa dùng", GeminiKeyLogic.statusLabel("unused"))
        assertEquals("dùng được", GeminiKeyLogic.statusLabel("ok"))
        assertEquals("hết hạn mức", GeminiKeyLogic.statusLabel("quota"))
        assertEquals("không hợp lệ", GeminiKeyLogic.statusLabel("invalid"))
        assertEquals(
            GeminiKeyLogic.STATUS_QUOTA,
            GeminiKeyLogic.statusFor(GeminiKeyLogic.FailureAction.ROTATE_QUOTA),
        )
        assertEquals(
            GeminiKeyLogic.STATUS_INVALID,
            GeminiKeyLogic.statusFor(GeminiKeyLogic.FailureAction.ROTATE_INVALID),
        )
    }
}
