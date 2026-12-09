package com.ooustream.iptv.multiview

import com.ooustream.iptv.multiview.RestartGate.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class RestartGateTest {

    /** .107 2026-12-08: 4-connection account, one stream on another TV, 3 tiles still playing. */
    @Test fun fullAccountHoldsTheTileAndOpensNothing() {
        val g = RestartGate()
        assertEquals(Decision.HOLD_FULL, g.onSourceGone(0, activeConnections = 4, maxConnections = 4))
        // A hold opens no connection, so it does not use up the restart allowance.
        for (i in 1..3) assertEquals(Decision.RESTART, g.onSourceGone(i * 1000L, 2, 4))
    }

    /** An ordinary drop with a connection to spare: restart at once. */
    @Test fun freeConnectionRestarts() {
        assertEquals(Decision.RESTART, RestartGate().onSourceGone(0, 3, 4))
    }

    /** The other TV stops: the held tile comes back by itself. */
    @Test fun heldTileComesBackWhenAConnectionFreesUp() {
        val g = RestartGate()
        assertEquals(Decision.HOLD_FULL, g.onSourceGone(0, 4, 4))
        assertEquals(Decision.HOLD_FULL, g.recheckFull(20_000, 4, 4))
        assertEquals(Decision.RESTART, g.recheckFull(40_000, 3, 4))
    }

    /** No answer from the account API never lifts a hold. */
    @Test fun heldTileStaysHeldWithoutAClearAnswer() {
        val g = RestartGate()
        assertEquals(Decision.HOLD_FULL, g.recheckFull(0, null, null))
        assertEquals(Decision.HOLD_FULL, g.recheckFull(0, 2, null))
        assertEquals(Decision.HOLD_FULL, g.recheckFull(0, 0, 0))
    }

    /**
     * The count is missing or wrong (reads as free while streams keep being closed): the tiles
     * must not take turns forever. Three restarts in a minute, then stop.
     */
    @Test fun closedStreamsThatKeepComingStopTheRestarts() {
        val g = RestartGate()
        assertEquals(Decision.RESTART, g.onSourceGone(0, null, null))
        assertEquals(Decision.RESTART, g.onSourceGone(10_000, null, null))
        assertEquals(Decision.RESTART, g.onSourceGone(20_000, 1, 4))
        assertEquals(Decision.HOLD_SUSPECTED, g.onSourceGone(30_000, 1, 4))
        assertEquals(Decision.HOLD_SUSPECTED, g.onSourceGone(59_999, null, null))
    }

    /** One drop now and then is normal on a live channel and is always restarted. */
    @Test fun allowanceComesBackAfterTheWindow() {
        val g = RestartGate()
        for (i in 0..2) assertEquals(Decision.RESTART, g.onSourceGone(i * 1000L, null, null))
        assertEquals(Decision.HOLD_SUSPECTED, g.onSourceGone(3_000, null, null))
        assertEquals(Decision.RESTART, g.onSourceGone(60_000, null, null))
    }

    /** A recheck that restarts uses the same allowance, so a flapping count cannot loop fast. */
    @Test fun recheckRestartsCountAgainstTheAllowance() {
        val g = RestartGate()
        for (i in 0..2) assertEquals(Decision.RESTART, g.recheckFull(i * 1000L, 3, 4))
        assertEquals(Decision.HOLD_FULL, g.recheckFull(3_000, 3, 4))
    }
}
