package com.ooustream.iptv.player.vlc

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageMatchTest {
    @Test fun isoCodesAndNames() {
        assertTrue(LanguageMatch.matches("en", "eng", "Track 1"))
        assertTrue(LanguageMatch.matches("eng", null, "English (SDH)"))
        assertTrue(LanguageMatch.matches("en-US", null, "Track 2 - [English]"))
        assertTrue(LanguageMatch.matches("es", "spa", null))
        assertFalse(LanguageMatch.matches("en", "fre", "Français"))
        assertFalse(LanguageMatch.matches("", "eng", "English"))
    }
}

class MimeForCodecTest {
    @Test fun fourccsAndDescriptions() {
        org.junit.Assert.assertEquals("video/avc", VlcPlaybackFragment.mimeForCodec("h264"))
        org.junit.Assert.assertEquals("video/avc", VlcPlaybackFragment.mimeForCodec("H264 - MPEG-4 AVC (part 10)"))
        org.junit.Assert.assertEquals("video/hevc", VlcPlaybackFragment.mimeForCodec("hevc"))
        org.junit.Assert.assertEquals("video/hevc", VlcPlaybackFragment.mimeForCodec("HEVC - H.265 / MPEG-H Part 2"))
        org.junit.Assert.assertEquals(null, VlcPlaybackFragment.mimeForCodec(null))
    }
}
