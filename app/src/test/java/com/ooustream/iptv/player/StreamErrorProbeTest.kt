package com.ooustream.iptv.player

import com.ooustream.iptv.player.StreamErrorProbe.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamErrorProbeTest {
    private fun e(o: Outcome) = StreamErrorProbe.explain(o, "bp-v2.net")

    @Test fun deadListingHtml200() {
        val x = e(Outcome.Http(200, "text/html; charset=UTF-8"))
        assertTrue(x.permanent); assertEquals(StreamErrorProbe.DEAD_LISTING, x.message)
        assertEquals("PROVIDER_DEAD_LISTING", x.event)
    }

    @Test fun http400IsDeadListing() = assertEquals(StreamErrorProbe.DEAD_LISTING, e(Outcome.Http(400, "video/x-matroska")).message)

    @Test fun reachableVideoIsNotPermanent() = assertFalse(e(Outcome.Http(206, "video/mp2t")).permanent)

    @Test fun permanentAndTransientCodes() {
        assertTrue(e(Outcome.Http(404, null)).permanent)
        assertTrue(e(Outcome.Http(403, null)).permanent)
        assertFalse(e(Outcome.Http(551, null)).permanent)
        assertFalse(e(Outcome.Http(407, null)).permanent)
        assertFalse(e(Outcome.Http(503, null)).permanent)
        assertTrue(e(Outcome.Http(551, null)).message.contains("connection limit"))
    }

    @Test fun providerHostUnresolved() {
        val x = e(Outcome.HostUnresolved("xyakqielska.net"))
        assertEquals("PROVIDER_STREAM_HOST_UNRESOLVED", x.event)
        assertTrue(x.message.contains("isn't your internet"))
        assertEquals(null, e(Outcome.HostUnresolved("bp-v2.net")).event)
    }
}
