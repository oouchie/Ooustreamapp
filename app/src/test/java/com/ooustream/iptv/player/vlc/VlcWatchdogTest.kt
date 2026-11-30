package com.ooustream.iptv.player.vlc

import com.ooustream.iptv.player.vlc.VlcWatchdog.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class VlcWatchdogTest {
    private fun s(t: Long, bytes: Long, pics: Long, audio: Long = 0, video: Boolean = true, paused: Boolean = false, pos: Long = 0,
                  remaining: Long = Long.MAX_VALUE) =
        VlcWatchdog.Sample(t, bytes, pos, pics, audio, video, paused, remaining)

    /** 10s of healthy ~10 Mbps playback (1.25MB per second of media) from [pos0]. */
    private fun playHealthy(w: VlcWatchdog, pos0: Long = 965_000, remaining: Long = Long.MAX_VALUE): Long {
        w.check(s(0, 0, 0, pos = pos0, remaining = remaining))
        for (i in 1..10) assertEquals(Verdict.OK,
            w.check(s(i * 1000L, i * 1_250_000L, i * 24L, pos = pos0 + i * 1000L, remaining = remaining - i * 1000L)))
        return 12_500_000L
    }

    /** .82 2026-11-29: bytes stop, the picture keeps playing from the buffer: reopen at 8s, not after a 30s freeze. */
    @Test fun silentConnectionReopensWhileStillPlaying() {
        val w = VlcWatchdog(30_000)
        val bytes = playHealthy(w)
        for (i in 11..17) assertEquals("t=$i", Verdict.OK,
            w.check(s(i * 1000L, bytes, i * 24L, pos = 965_000 + i * 1000L)))
        assertEquals(Verdict.SOURCE_SILENT, w.check(s(18_000, bytes, 18 * 24L, pos = 983_000)))
    }

    /**
     * .82 2026-11-30, FOX 5: a live channel arrives in bursts with 8s+ of no bytes between them
     * while the picture plays on. With the rule on (the first test build) this reconnected a
     * healthy channel every 15-35s; live runs with the rule off.
     */
    @Test fun liveBurstsNeverCountAsSilence() {
        val w = VlcWatchdog(15_000, silentReconnectMs = VlcWatchdog.SILENT_NEVER)
        var bytes = playHealthy(w)
        for (i in 11..130) {
            if (i % 12 == 0) bytes += 14_000_000L   // one burst every 12s
            assertEquals("t=$i", Verdict.OK,
                w.check(s(i * 1000L, bytes, i * 60L, pos = 965_000 + i * 1000L)))
        }
    }

    @Test fun silenceNearTheEndIsNormal() {
        val w = VlcWatchdog(30_000)
        val bytes = playHealthy(w, remaining = 120_000)
        for (i in 11..40) assertEquals("t=$i", Verdict.OK,
            w.check(s(i * 1000L, bytes, i * 24L, pos = 965_000 + i * 1000L, remaining = 120_000 - i * 1000L)))
    }

    @Test fun pausedIsNeverSilent() {
        val w = VlcWatchdog(30_000)
        val bytes = playHealthy(w)
        for (i in 11..60) assertEquals(Verdict.OK, w.check(s(i * 1000L, bytes, 240, pos = 975_000, paused = true)))
    }

    /** After the reopen, nothing fires early until playback has started again. */
    @Test fun reopenWaitsForPlaybackBeforeTheSilentRule() {
        val w = VlcWatchdog(30_000)
        playHealthy(w)
        w.reset()
        w.check(s(20_000, 0, 0, pos = 975_000))
        for (i in 21..33) assertEquals("t=$i", Verdict.WAITING, w.check(s(i * 1000L, 0, 0, pos = 975_000)))
    }

    @Test fun progressingIsOkEvenWithoutNewBytes() {
        val w = VlcWatchdog(30_000)
        w.check(s(0, 5_000_000, 0))
        for (i in 1..60) assertEquals(Verdict.OK, w.check(s(i * 1000L, 5_000_000, i * 24L)))
    }

    @Test fun supplyStallAfterTimeout() {
        val w = VlcWatchdog(15_000)
        w.check(s(0, 1_000_000, 100))
        var v = Verdict.OK
        for (i in 1..14) { v = w.check(s(i * 1000L, 1_000_000, 100)); assertEquals(Verdict.WAITING, v) }
        assertEquals(Verdict.SUPPLY_STALL, w.check(s(15_000, 1_000_000, 100)))
    }

    @Test fun openThatNeverShowsAPicture() {
        val w = VlcWatchdog(30_000)
        w.check(s(0, 0, 0))
        w.check(s(1000, 1_000_000, 0))
        var last = Verdict.OK
        for (i in 2..31) last = w.check(s(i * 1000L, 1_000_000, 0))
        assertEquals(Verdict.SUPPLY_STALL, last)
    }

    @Test fun frozenPictureWhileBytesArrive() {
        val w = VlcWatchdog(30_000)
        // 4s of healthy SD playback: 4s of media for 2MB (~4 Mbps).
        w.check(s(0, 0, 0, pos = 0))
        for (i in 1..4) w.check(s(i * 1000L, i * 500_000L, i * 24L, pos = i * 1000L))
        // Then bytes arrive at twice that rate (12MB in 12s, > 1.5 × 10s of media = 7.5MB) and nothing moves.
        var last = Verdict.OK
        for (i in 5..16) last = w.check(s(i * 1000L, 2_000_000L + (i - 4) * 1_000_000L, 96, pos = 4000))
        assertEquals(Verdict.FROZEN_PICTURE, last)
    }

    /** .82, 4KDV Flight: ~32 Mbps arriving for a title that needs more: starvation, not frozen. */
    @Test fun starvedHighBitrateTitleIsNotFrozen() {
        val w = VlcWatchdog(30_000)
        // Learned rate: 130MB for 7s of media (the prefetch makes it look even higher).
        w.check(s(0, 0, 0, pos = 2_183_000))
        for (i in 1..7) w.check(s(i * 1000L, i * 18_500_000L, i * 24L, pos = 2_183_000 + i * 1000L))
        var last = Verdict.OK
        for (i in 8..20) last = w.check(s(i * 1000L, 129_500_000L + (i - 7) * 4_000_000L, 168, pos = 2_190_000))
        assertEquals(Verdict.WAITING, last)
    }

    @Test fun learnedRateSurvivesRetryButNotZap() {
        val w = VlcWatchdog(30_000)
        w.check(s(0, 0, 0, pos = 0))
        for (i in 1..4) w.check(s(i * 1000L, i * 500_000L, i * 24L, pos = i * 1000L))
        w.reset(newTitle = true)
        // No rate, playback not started: the 40s start rule applies.
        w.check(s(10_000, 0, 0))
        var last = Verdict.OK
        for (i in 11..30) last = w.check(s(i * 1000L, (i - 10) * 500_000L, 0))
        assertEquals(Verdict.WAITING, last)
    }

    @Test fun slowTrickleIsNotFrozen() {
        val w = VlcWatchdog(30_000)
        w.check(s(0, 0, 50))
        var last = Verdict.OK
        for (i in 1..12) last = w.check(s(i * 1000L, i * 50_000L, 50))
        assertEquals(Verdict.WAITING, last)
    }

    @Test fun pauseResetsTheClock() {
        val w = VlcWatchdog(15_000)
        w.check(s(0, 1_000_000, 100))
        for (i in 1..60) assertEquals(Verdict.OK, w.check(s(i * 1000L, 1_000_000, 100, paused = true)))
        assertEquals(Verdict.WAITING, w.check(s(61_000, 1_000_000, 100)))
    }

    @Test fun radioUsesAudioBuffers() {
        val w = VlcWatchdog(15_000)
        w.check(s(0, 0, 0, audio = 0, video = false))
        for (i in 1..30) assertEquals(Verdict.OK, w.check(s(i * 1000L, 0, 0, audio = i * 40L, video = false)))
    }

    @Test fun healthySinceTracksProgress() {
        val w = VlcWatchdog(15_000)
        w.check(s(0, 0, 0))
        w.check(s(1000, 100, 24))
        assertEquals(1000L, w.healthySinceMs)
        w.check(s(2000, 100, 24))
        assertEquals(0L, w.healthySinceMs)
    }

    /** .82, 4KDV Flight: 9.5s to the first picture with bytes flowing; must not be "frozen". */
    @Test fun slowStartIsNotFrozenUntilStartTimeout() {
        val w = VlcWatchdog(30_000)
        w.check(s(0, 0, 0))
        for (i in 1..39) assertEquals(Verdict.WAITING, w.check(s(i * 1000L, i * 1_000_000L, 0)))
        assertEquals(Verdict.FROZEN_PICTURE, w.check(s(40_000, 40_000_000, 0)))
    }

    @Test fun advancingPositionCountsAsProgress() {
        val w = VlcWatchdog(15_000)
        w.check(s(0, 0, 0, pos = 0))
        for (i in 1..30) assertEquals(Verdict.OK, w.check(s(i * 1000L, i * 1_000_000L, 0, pos = i * 1000L)))
    }

    /** .82, Chicago Fire: a 20-minute jump hung with no bytes; caught at 10s, not 30s. */
    @Test fun hungSeekIsCaughtQuickly() {
        val w = VlcWatchdog(30_000)
        w.reset(afterSeek = true)
        w.check(s(0, 235_000_000, 2173, pos = 2_404_708))
        var last = Verdict.OK
        for (i in 1..9) { last = w.check(s(i * 1000L, 235_000_000, 2173, pos = 2_404_708)); assertEquals(Verdict.WAITING, last) }
        assertEquals(Verdict.SUPPLY_STALL, w.check(s(10_000, 235_000_000, 2173, pos = 2_404_708)))
    }

    @Test fun openWithZeroBytesIsCaughtAt15s() {
        val w = VlcWatchdog(30_000)
        w.check(s(0, 0, 0))
        for (i in 1..14) assertEquals(Verdict.WAITING, w.check(s(i * 1000L, 0, 0)))
        assertEquals(Verdict.SUPPLY_STALL, w.check(s(15_000, 0, 0)))
    }
}
