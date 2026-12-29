package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FastScrollLogicTest {

    @Test
    fun `chi hien khi noi dung dai hon mot ruoi man hinh`() {
        assertFalse(FastScrollLogic.shouldShow(1000, 1000))
        assertFalse(FastScrollLogic.shouldShow(1500, 1000))
        assertTrue(FastScrollLogic.shouldShow(1501, 1000))
        assertFalse(FastScrollLogic.shouldShow(5000, 0))
    }

    @Test
    fun `ti le cuon va vi tri nguoc nhau`() {
        assertEquals(0f, FastScrollLogic.fraction(0, 3000, 1000), 0.001f)
        assertEquals(0.5f, FastScrollLogic.fraction(1000, 3000, 1000), 0.001f)
        assertEquals(1f, FastScrollLogic.fraction(9999, 3000, 1000), 0.001f)
        assertEquals(0, FastScrollLogic.scrollYFor(0f, 3000, 1000))
        assertEquals(1000, FastScrollLogic.scrollYFor(0.5f, 3000, 1000))
        assertEquals(2000, FastScrollLogic.scrollYFor(1f, 3000, 1000))
        assertEquals(0, FastScrollLogic.scrollYFor(0.5f, 800, 1000))
    }

    @Test
    fun `cham track ra ti le theo tam thumb`() {
        // track cao 1000, thumb 64: tâm thumb ở 32 -> 0, ở 968 -> 1
        assertEquals(0f, FastScrollLogic.fractionForTouch(32f, 0f, 1000f, 64f), 0.001f)
        assertEquals(0.5f, FastScrollLogic.fractionForTouch(500f, 0f, 1000f, 64f), 0.001f)
        assertEquals(1f, FastScrollLogic.fractionForTouch(968f, 0f, 1000f, 64f), 0.001f)
        assertEquals(1f, FastScrollLogic.fractionForTouch(2000f, 0f, 1000f, 64f), 0.001f)
    }

    @Test
    fun `nhan bong bong moc thoi gian va phan tram`() {
        assertEquals("0%", FastScrollLogic.percentLabel(0f))
        assertEquals("50%", FastScrollLogic.percentLabel(0.5f))
        assertEquals("06:38 · 50%", FastScrollLogic.timeLabel(0.5f, 796.0))
        assertEquals("13:16 · 100%", FastScrollLogic.timeLabel(1f, 796.0))
    }
}
