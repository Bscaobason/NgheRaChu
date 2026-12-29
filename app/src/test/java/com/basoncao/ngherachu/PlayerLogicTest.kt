package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerLogicTest {

    private val segments = listOf(
        Segment(0.0, 3.0, "Hello", "Xin chào"),
        Segment(4.0, 7.0, "World", "Thế giới"),
        Segment(10.0, 12.0, "No translation"),
    )

    @Test
    fun cueIndexInsideAndGap() {
        assertEquals(0, PlayerLogic.cueIndexAt(segments, 1.5))
        assertEquals(0, PlayerLogic.cueIndexAt(segments, 3.5))
        assertEquals(-1, PlayerLogic.cueIndexAt(segments, 8.5))
        assertEquals(2, PlayerLogic.cueIndexAt(segments, 11.0))
    }

    @Test
    fun cueLinesModes() {
        val segment = segments[0]
        assertEquals(
            "Xin chào" to "Hello",
            PlayerLogic.cueLines(segment, WatchSubtitleMode.BILINGUAL),
        )
        assertEquals(
            "Xin chào" to "",
            PlayerLogic.cueLines(segment, WatchSubtitleMode.TRANSLATED),
        )
        assertEquals(
            "Hello" to "",
            PlayerLogic.cueLines(segment, WatchSubtitleMode.ORIGINAL),
        )
        assertEquals(
            "" to "",
            PlayerLogic.cueLines(segment, WatchSubtitleMode.OFF),
        )
        assertEquals(
            "No translation" to "",
            PlayerLogic.cueLines(segments[2], WatchSubtitleMode.BILINGUAL),
        )
    }

    @Test
    fun subtitleCycleSkipsTranslationWhenMissing() {
        assertEquals(
            WatchSubtitleMode.ORIGINAL,
            WatchSubtitleMode.OFF.next(hasTranslation = false),
        )
        assertEquals(
            WatchSubtitleMode.BILINGUAL,
            WatchSubtitleMode.OFF.next(hasTranslation = true),
        )
    }

    @Test
    fun dubStartAndPrepareOrder() {
        assertEquals(
            1,
            PlayerLogic.dubSegmentToStart(segments, 3.8, setOf(0)),
        )
        assertEquals(
            -1,
            PlayerLogic.dubSegmentToStart(segments, 3.8, setOf(0, 1)),
        )
        assertEquals(
            -1,
            PlayerLogic.dubSegmentToStart(segments, 10.5, emptySet()),
        )
        assertEquals(
            listOf(1, 0),
            PlayerLogic.prepareOrder(segments, 5.0),
        )
    }

    @Test
    fun audioModeVolumes() {
        assertEquals(0f, WatchAudioMode.DUBBED.originalVolume)
        assertEquals(1f, WatchAudioMode.ORIGINAL.originalVolume)
        assertEquals(0.15f, WatchAudioMode.BOTH.originalVolume)
    }

    @Test
    fun dubbedKeepsOriginalUntilDubReady() {
        // Chưa sẵn sàng tiếng lồng: không tắt tiếng gốc, tránh im lặng.
        assertEquals(
            1f,
            PlayerLogic.effectiveOriginalVolume(WatchAudioMode.DUBBED, false),
        )
        assertEquals(
            0f,
            PlayerLogic.effectiveOriginalVolume(WatchAudioMode.DUBBED, true),
        )
        assertEquals(
            1f,
            PlayerLogic.effectiveOriginalVolume(WatchAudioMode.ORIGINAL, false),
        )
        assertEquals(
            0.15f,
            PlayerLogic.effectiveOriginalVolume(WatchAudioMode.BOTH, false),
        )
    }

    @Test
    fun dubStartOffsetWhenLate() {
        assertEquals(0, PlayerLogic.dubStartOffsetMs(segments[1], 3.8))
        assertEquals(1500, PlayerLogic.dubStartOffsetMs(segments[1], 5.5))
    }
}
