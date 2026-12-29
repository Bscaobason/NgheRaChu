package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoredStringTest {

    @Test
    fun `chuoi null cua JSON doc thanh khong co gia tri`() {
        // JSONObject.NULL qua optString thành chữ "null": bản ghi trực tiếp
        // không được bị coi là có link gốc.
        assertNull(cleanStoredNullable("null"))
        assertNull(cleanStoredNullable("  null  "))
        assertNull(cleanStoredNullable(""))
        assertNull(cleanStoredNullable("   "))
        assertNull(cleanStoredNullable(null))
    }

    @Test
    fun `gia tri that giu nguyen`() {
        assertEquals(
            "https://www.youtube.com/watch?v=abc",
            cleanStoredNullable("https://www.youtube.com/watch?v=abc"),
        )
        assertEquals("vi", cleanStoredNullable("vi"))
    }
}
