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
    fun systemVoiceLabelsDistinctNoGenericTail() {
        // Ảnh máy thật 29/12: nhiều giọng trùng nhãn "... · offline · local".
        val vifLocal = VoiceLogic.systemVoiceLabel(
            "vi-vn-x-vif-local", "vi-VN", networkRequired = false,
        )
        val gftLocal = VoiceLogic.systemVoiceLabel(
            "vi-vn-x-gft-local", "vi-VN", networkRequired = false,
        )
        val vifNetwork = VoiceLogic.systemVoiceLabel(
            "vi-vn-x-vif-network", "vi-VN", networkRequired = true,
        )
        assertTrue(vifLocal.contains("vif"))
        assertTrue(vifLocal.contains("nữ"))
        assertTrue(gftLocal.contains("gft"))
        assertTrue(vifLocal != gftLocal)
        assertTrue(vifLocal != vifNetwork)
        for (label in listOf(vifLocal, gftLocal, vifNetwork)) {
            assertFalse(label.contains("local"))
            assertFalse(label.contains("language"))
            assertFalse(label.contains("network"))
        }
        assertEquals(
            "sfg-1",
            VoiceLogic.voiceShortCode("en-us-x-sfg#female_1", "en-US"),
        )
        assertEquals(
            "iom-2",
            VoiceLogic.voiceShortCode("en-us-x-iom#male_2", "en-US"),
        )
        val gb = VoiceLogic.systemVoiceLabel(
            "en-gb-x-gba-local", "en-GB", networkRequired = false,
        )
        val us = VoiceLogic.systemVoiceLabel(
            "en-us-x-gba-local", "en-US", networkRequired = false,
        )
        assertTrue(gb.contains("(GB)"))
        assertTrue(gb != us)
    }

    @Test
    fun uniqueLabelsNumbersDuplicates() {
        assertEquals(
            listOf("A", "B", "A (2)", "A (3)"),
            VoiceLogic.uniqueLabels(listOf("A", "B", "A", "A")),
        )
        assertEquals(
            listOf("A", "B"),
            VoiceLogic.uniqueLabels(listOf("A", "B")),
        )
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
