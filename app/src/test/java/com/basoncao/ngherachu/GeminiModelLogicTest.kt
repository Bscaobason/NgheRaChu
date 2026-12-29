package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiModelLogicTest {

    @Test
    fun primaryThenFallbackOrder() {
        assertEquals("gemini-3.5-flash-lite", GeminiModelLogic.PRIMARY_MODEL)
        assertEquals(
            "gemini-3.5-flash-lite",
            GeminiModelLogic.nextModel(emptyList()),
        )
        assertEquals(
            "gemini-3.1-flash-lite",
            GeminiModelLogic.nextModel(listOf("gemini-3.5-flash-lite")),
        )
        assertNull(
            GeminiModelLogic.nextModel(
                listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite"),
            ),
        )
    }

    @Test
    fun endpointAndDisplayName() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/" +
                "gemini-3.5-flash-lite:generateContent",
            GeminiModelLogic.endpoint(GeminiModelLogic.PRIMARY_MODEL),
        )
        assertEquals(
            "Gemini 3.5 Flash-Lite",
            GeminiModelLogic.displayName("gemini-3.5-flash-lite"),
        )
        assertEquals(
            "Gemini 3.1 Flash-Lite",
            GeminiModelLogic.displayName("gemini-3.1-flash-lite"),
        )
    }

    @Test
    fun modelAccess404TriggersFallback() {
        // Lỗi thật máy anh 29/12/2026 với model cũ.
        assertTrue(
            GeminiModelLogic.isModelAccessError(
                404,
                "This model models/gemini-2.5-flash-lite is no longer " +
                    "available to new users. Please update your code to " +
                    "use models/gemini-3.5-flash-lite",
            ),
        )
        assertTrue(
            GeminiModelLogic.isModelAccessError(
                404,
                "models/gemini-3.5-flash-lite is not found for API " +
                    "version v1beta, or is not supported for generateContent",
            ),
        )
    }

    @Test
    fun otherErrorsDoNotFallback() {
        assertFalse(GeminiModelLogic.isModelAccessError(429, "quota exceeded"))
        assertFalse(GeminiModelLogic.isModelAccessError(403, "API key invalid"))
        assertFalse(GeminiModelLogic.isModelAccessError(404, ""))
        assertFalse(
            GeminiModelLogic.isModelAccessError(500, "model overloaded"),
        )
    }
}
