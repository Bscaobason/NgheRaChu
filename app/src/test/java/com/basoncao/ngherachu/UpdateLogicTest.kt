package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogicTest {

    @Test
    fun versionFromTag() {
        assertEquals("1.0.0", UpdateLogic.versionFromTag("v1.0.0"))
        assertEquals("1.2.0", UpdateLogic.versionFromTag("1.2"))
        assertEquals("2.0.10", UpdateLogic.versionFromTag("release-2.0.10"))
        assertNull(UpdateLogic.versionFromTag("latest"))
    }

    @Test
    fun isNewer() {
        assertTrue(UpdateLogic.isNewer("1.0.1", "1.0.0"))
        assertTrue(UpdateLogic.isNewer("1.1.0", "1.0.9"))
        assertTrue(UpdateLogic.isNewer("2.0.0", "1.9.9"))
        assertFalse(UpdateLogic.isNewer("1.0.0", "1.0.0"))
        assertFalse(UpdateLogic.isNewer("0.9.9", "1.0.0"))
        assertFalse(UpdateLogic.isNewer("abc", "1.0.0"))
    }

    @Test
    fun updateApkName() {
        assertTrue(UpdateLogic.isUpdateApkName("NgheRaChu-1.0.1.apk"))
        assertTrue(UpdateLogic.isUpdateApkName("ngherachu-2.0.0.apk"))
        assertFalse(UpdateLogic.isUpdateApkName("app-release.apk"))
        assertFalse(UpdateLogic.isUpdateApkName("NgheRaChu-1.0.1.zip"))
    }
}
