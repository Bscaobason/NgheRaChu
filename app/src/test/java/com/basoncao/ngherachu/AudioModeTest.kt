package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioModeTest {

    @Test
    fun `mac dinh long tieng khi ma la`() {
        assertEquals(AudioMode.DUBBED, AudioMode.fromCode(null))
        assertEquals(AudioMode.DUBBED, AudioMode.fromCode("khong-co"))
        assertEquals(AudioMode.ORIGINAL, AudioMode.fromCode("original"))
        assertEquals(AudioMode.BOTH, AudioMode.fromCode("both"))
    }

    @Test
    fun `nhu cau track theo che do`() {
        assertTrue(AudioMode.DUBBED.needsDubbed)
        assertFalse(AudioMode.DUBBED.needsOriginalTrack)
        assertFalse(AudioMode.ORIGINAL.needsDubbed)
        assertTrue(AudioMode.ORIGINAL.needsOriginalTrack)
        assertTrue(AudioMode.BOTH.needsDubbed)
        assertTrue(AudioMode.BOTH.needsOriginalTrack)
    }

    @Test
    fun `tieng goc chi can ban dich khi phu de ban dich hoac song ngu`() {
        assertFalse(AudioMode.ORIGINAL.needsTranslation(SubtitleMode.NONE))
        assertFalse(AudioMode.ORIGINAL.needsTranslation(SubtitleMode.ORIGINAL))
        assertTrue(AudioMode.ORIGINAL.needsTranslation(SubtitleMode.TRANSLATED))
        assertTrue(AudioMode.ORIGINAL.needsTranslation(SubtitleMode.BILINGUAL))
        for (mode in SubtitleMode.entries) {
            assertTrue(AudioMode.DUBBED.needsTranslation(mode))
            assertTrue(AudioMode.BOTH.needsTranslation(mode))
        }
    }

    @Test
    fun `nhan nut va hau to file theo che do`() {
        assertEquals("Tạo video lồng tiếng", AudioMode.DUBBED.buttonLabel)
        assertEquals("Tạo video phụ đề", AudioMode.ORIGINAL.buttonLabel)
        assertEquals("Tạo video 2 track tiếng", AudioMode.BOTH.buttonLabel)
        assertEquals("-long-tieng", AudioMode.DUBBED.fileSuffix)
        assertEquals("-phu-de", AudioMode.ORIGINAL.fileSuffix)
        assertEquals("-hai-tieng", AudioMode.BOTH.fileSuffix)
    }
}
