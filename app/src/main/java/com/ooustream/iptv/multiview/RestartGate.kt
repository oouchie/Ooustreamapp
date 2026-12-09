package com.ooustream.iptv.multiview

/**
 * Decides whether a MultiView tile whose stream went away may open a NEW connection.
 *
 * Why this exists (.107, 2026-12-08, a 4-connection account with one stream playing on another
 * TV, four tiles): the provider answers a connection over the limit by closing the OLDEST one.
 * Restarting the closed tile therefore closed another tile, whose restart closed the next: the
 * tiles took turns for as long as the screen was open, a decoder restart every 2-6 seconds, and
 * the other TV's stream was in the rotation too. Before any restart existed the tile simply
 * froze, which hid all of this.
 *
 * Two rules:
 *  1. If the account says every connection is in use (`active_cons >= max_connections` from the
 *     player API, a request that is not itself a stream), do not connect: hold the tile and ask
 *     again later. It comes back by itself when a connection frees up.
 *  2. Whatever the account says, allow only [freeRestarts] restarts per [windowMs] across ALL
 *     tiles. A panel that reports the count late or wrong is caught by what actually happens:
 *     streams that keep being closed. After that the tile is held until the user picks a
 *     channel again.
 *
 * Pure, one instance per MultiView screen: `RestartGateTest`.
 */
internal class RestartGate(
    private val windowMs: Long = 60_000L,
    private val freeRestarts: Int = 3,
) {
    enum class Decision {
        /** Open a new connection for this tile. */
        RESTART,
        /** The account reports no free connection. Ask again later with [recheckFull]. */
        HOLD_FULL,
        /** Too many closed streams in a short time: stop until the user acts. */
        HOLD_SUSPECTED,
    }

    private val restarts = ArrayDeque<Long>()

    /** A tile's source just went away (or its last restart failed). */
    fun onSourceGone(nowMs: Long, activeConnections: Int?, maxConnections: Int?): Decision {
        if (isFull(activeConnections, maxConnections)) return Decision.HOLD_FULL
        return if (takeRestart(nowMs)) Decision.RESTART else Decision.HOLD_SUSPECTED
    }

    /**
     * A tile held as [Decision.HOLD_FULL] asks again. Only a clear answer showing a free
     * connection lifts the hold; no answer keeps it (the tile was closed for a reason).
     */
    fun recheckFull(nowMs: Long, activeConnections: Int?, maxConnections: Int?): Decision {
        if (activeConnections == null || maxConnections == null || maxConnections < 1) return Decision.HOLD_FULL
        if (activeConnections >= maxConnections) return Decision.HOLD_FULL
        return if (takeRestart(nowMs)) Decision.RESTART else Decision.HOLD_FULL
    }

    private fun isFull(active: Int?, max: Int?): Boolean =
        active != null && max != null && max >= 1 && active >= max

    private fun takeRestart(nowMs: Long): Boolean {
        while (restarts.isNotEmpty() && nowMs - restarts.first() >= windowMs) restarts.removeFirst()
        if (restarts.size >= freeRestarts) return false
        restarts.addLast(nowMs)
        return true
    }
}
