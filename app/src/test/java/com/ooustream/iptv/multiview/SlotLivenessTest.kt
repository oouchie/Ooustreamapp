package com.ooustream.iptv.multiview

import androidx.media3.common.Player
import com.ooustream.iptv.multiview.SlotLiveness.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class SlotLivenessTest {

    /** The rule takes plain ints; they must stay the same numbers Media3 uses. */
    @Test fun stateConstantsMatchMedia3() {
        assertEquals(Player.STATE_IDLE, SlotLiveness.STATE_IDLE)
        assertEquals(Player.STATE_BUFFERING, SlotLiveness.STATE_BUFFERING)
        assertEquals(Player.STATE_READY, SlotLiveness.STATE_READY)
        assertEquals(Player.STATE_ENDED, SlotLiveness.STATE_ENDED)
    }

    /** .107 2026-12-08, US: Reelz: the server closed the stream, the tile froze for 4+ minutes. */
    @Test fun endedLiveStreamIsASourceThatIsGone() {
        assertEquals(Verdict.SOURCE_GONE, SlotLiveness.judge(Player.STATE_ENDED, true, 0))
    }

    /** Stopped on an error: the one recovery request may have been swallowed by the cooldown. */
    @Test fun idleWhileWantingToPlayIsGone() {
        assertEquals(Verdict.SOURCE_GONE, SlotLiveness.judge(Player.STATE_IDLE, true, 0))
    }

    @Test fun readyGoesToTheFrameCheck() {
        assertEquals(Verdict.CHECK_FRAMES, SlotLiveness.judge(Player.STATE_READY, true, 0))
    }

    @Test fun bufferingIsLeftAloneUntilItHasBeenSilentForTheLimit() {
        assertEquals(Verdict.WAIT, SlotLiveness.judge(Player.STATE_BUFFERING, true, 0))
        assertEquals(Verdict.WAIT,
            SlotLiveness.judge(Player.STATE_BUFFERING, true, SlotLiveness.BUFFERING_STATIC_LIMIT_MS - 1))
        assertEquals(Verdict.SOURCE_GONE,
            SlotLiveness.judge(Player.STATE_BUFFERING, true, SlotLiveness.BUFFERING_STATIC_LIMIT_MS))
    }

    /** onStop pauses every tile: none of them may be restarted behind the user's back. */
    @Test fun pausedTilesAreNeverJudged() {
        for (state in listOf(Player.STATE_IDLE, Player.STATE_BUFFERING, Player.STATE_READY, Player.STATE_ENDED)) {
            assertEquals("state=$state", Verdict.PAUSED, SlotLiveness.judge(state, false, 60_000))
        }
    }

    @Test fun reasonsForTheLog() {
        assertEquals("ended", SlotLiveness.reason(Player.STATE_ENDED))
        assertEquals("idle", SlotLiveness.reason(Player.STATE_IDLE))
        assertEquals("buffering_static", SlotLiveness.reason(Player.STATE_BUFFERING))
    }
}
