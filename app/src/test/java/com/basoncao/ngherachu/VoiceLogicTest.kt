package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLogicTest {

    @Test
    fun genderFromVoiceName() {
        assertEquals("nữ", VoiceLogic.genderLabel("vi-vn-x-vif-network"))
        assertEquals("nữ", VoiceLogic.genderLabel("en-us-x-sfg#female_1"))
        assertEquals("nam", VoiceLogic.genderLabel("en-us-x-iom#male_2"))
        assertEquals("", VoiceLogic.genderLabel("vi-vn-x-gft-local"))
    }

    @Test
    fun systemVoiceLabelReadable() {
        val label = VoiceLogic.systemVoiceLabel(
            "vi-vn-x-vif-network", "vi-VN", networkRequired = true,
        )
        assertTrue(label.contains("Tiếng Việt"))
        assertTrue(label.contains("cần mạng"))
        val en = VoiceLogic.systemVoiceLabel(
            "en-us-x-iom-local", "en-US", networkRequired = false,
        )
        assertTrue(en.contains("English"))
        assertTrue(en.contains("offline"))
    }

    @Test
    fun matchesLangByPrefix() {
        assertTrue(VoiceLogic.matchesLang("vi-VN", "vi"))
        assertTrue(VoiceLogic.matchesLang("en-GB", "en"))
        assertFalse(VoiceLogic.matchesLang("vi-VN", "en"))
    }

    @Test
    fun pickSystemVoiceFallbackWhenMissing() {
        val available = listOf("a", "b")
        assertEquals("a" to false, VoiceLogic.pickSystemVoice(available, "a"))
        assertEquals(null to true, VoiceLogic.pickSystemVoice(available, "gone"))
        val (picked, missing) = VoiceLogic.pickSystemVoice(available, null)
        assertNull(picked)
        assertFalse(missing)
    }

    @Test
    fun piperCatalogPerLangAndUrls() {
        assertEquals(1, PiperCatalog.forLang("vi").size)
        assertEquals(2, PiperCatalog.forLang("en").size)
        assertEquals(
            "vi_VN-vais1000-medium",
            PiperCatalog.defaultFor("vi").id,
        )
        for (voice in PiperCatalog.ALL) {
            assertTrue(voice.downloadUrl.endsWith(voice.tarballName))
            assertTrue(voice.downloadUrl.contains("tts-models"))
            assertTrue(voice.licenseNote.isNotBlank())
        }
        assertEquals(
            PiperCatalog.EN_JOHN,
            PiperCatalog.byId("en_US-john-medium"),
        )
        assertNull(PiperCatalog.byId("khong-co"))
    }

    @Test
    fun voiceSourceDefaultSystem() {
        assertEquals(VoiceSource.SYSTEM, VoiceSource.fromCode(null))
        assertEquals(VoiceSource.PIPER, VoiceSource.fromCode("piper"))
    }
}
