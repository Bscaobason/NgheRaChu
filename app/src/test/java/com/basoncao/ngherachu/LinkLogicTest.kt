package com.basoncao.ngherachu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkLogicTest {

    @Test
    fun extractFirstUrl() {
        assertEquals(
            "https://youtu.be/abc123",
            LinkLogic.extractFirstUrl("Xem video này https://youtu.be/abc123 hay lắm"),
        )
        assertEquals(
            "https://www.youtube.com/watch?v=xyz&t=10",
            LinkLogic.extractFirstUrl("(https://www.youtube.com/watch?v=xyz&t=10)"),
        )
        assertNull(LinkLogic.extractFirstUrl("không có link"))
        assertNull(LinkLogic.extractFirstUrl(null))
    }

    @Test
    fun classify() {
        assertEquals(
            LinkLogic.Kind.SERVICE,
            LinkLogic.classify("https://www.youtube.com/watch?v=abc"),
        )
        assertEquals(
            LinkLogic.Kind.SERVICE,
            LinkLogic.classify("https://youtube.com/shorts/abc"),
        )
        assertEquals(
            LinkLogic.Kind.SERVICE,
            LinkLogic.classify("https://youtu.be/abc"),
        )
        assertEquals(
            LinkLogic.Kind.SERVICE,
            LinkLogic.classify("https://soundcloud.com/artist/track"),
        )
        assertEquals(
            LinkLogic.Kind.SERVICE,
            LinkLogic.classify("https://bandcamp.com/track/x"),
        )
        assertEquals(
            LinkLogic.Kind.SERVICE,
            LinkLogic.classify("https://peertube.example.org/w/abc"),
        )
        assertEquals(
            LinkLogic.Kind.DIRECT_MEDIA,
            LinkLogic.classify("https://example.com/video.mp4?token=1"),
        )
        assertEquals(
            LinkLogic.Kind.DIRECT_MEDIA,
            LinkLogic.classify("https://example.com/audio.m4a"),
        )
        assertEquals(
            LinkLogic.Kind.UNSUPPORTED_SOCIAL,
            LinkLogic.classify("https://www.tiktok.com/@a/video/1"),
        )
        assertEquals(
            LinkLogic.Kind.UNSUPPORTED_SOCIAL,
            LinkLogic.classify("https://www.facebook.com/watch/?v=1"),
        )
        assertEquals(
            LinkLogic.Kind.UNKNOWN,
            LinkLogic.classify("https://example.com/bai-viet"),
        )
        assertEquals(LinkLogic.Kind.UNKNOWN, LinkLogic.classify("không phải link"))
    }

    @Test
    fun namesAndLabels() {
        assertEquals("mp3", LinkLogic.mediaExtension("https://x.com/a/b.MP3?dl=1"))
        assertNull(LinkLogic.mediaExtension("https://x.com/watch?v=1"))
        assertEquals("bai-giang.mp4", LinkLogic.fileNameFromUrl("https://x.com/f/bai-giang.mp4"))
        assertEquals("YouTube", LinkLogic.serviceLabel("https://youtu.be/abc"))
        assertEquals("SoundCloud", LinkLogic.serviceLabel("https://soundcloud.com/a/b"))
    }
}
