package com.ooustream.iptv.multiview

/**
 * What a MultiView tile's player state says about its SOURCE.
 *
 * The frame-stall check only means something while the player is READY. Before 2026-12-08 the
 * detector returned early in every other state, so a tile whose live stream had ENDED (the
 * server closed the connection: the decoder gets an end-of-stream and the player goes to
 * STATE_ENDED) sat on its last frame with a green health dot, for good. Seen on .107 (onn 4K
 * Pro): US: Reelz froze 18s after it started and nothing restarted it for 4+ minutes.
 *
 * Pure (plain ints, mirroring `Player.STATE_*`) so the rule is unit-tested: `SlotLivenessTest`.
 */
internal object SlotLiveness {

    // Mirrors of androidx.media3.common.Player.STATE_* (checked in SlotLivenessTest).
    const val STATE_IDLE = 1
    const val STATE_BUFFERING = 2
    const val STATE_READY = 3
    const val STATE_ENDED = 4

    /**
     * How long a tile may sit in BUFFERING with its buffered position not moving at all before
     * the source is called gone. Same figure and the same progress gate as the main player's
     * live stall detector: a slow stream that is still arriving is never touched.
     */
    const val BUFFERING_STATIC_LIMIT_MS = 15_000L

    enum class Verdict {
        /** Paused on purpose (the screen is in the background): nothing to judge. */
        PAUSED,
        /** READY: frames are expected, the frame-stall check applies. */
        CHECK_FRAMES,
        /** Still loading, and either new or still making progress: leave it alone. */
        WAIT,
        /** The stream ended, the player stopped on an error, or loading has gone silent. */
        SOURCE_GONE,
    }

    /**
     * @param bufferingStaticMs how long the buffered position has not moved while BUFFERING
     *   (0 in any other state).
     */
    fun judge(playbackState: Int, playWhenReady: Boolean, bufferingStaticMs: Long): Verdict = when {
        !playWhenReady -> Verdict.PAUSED
        playbackState == STATE_READY -> Verdict.CHECK_FRAMES
        // A live channel has no end: ENDED is the server closing the connection.
        playbackState == STATE_ENDED -> Verdict.SOURCE_GONE
        // IDLE while we want to play = stopped on an error. The error callback asks for a
        // recovery once, and if that request lands inside the cooldown nothing asks again.
        playbackState == STATE_IDLE -> Verdict.SOURCE_GONE
        playbackState == STATE_BUFFERING && bufferingStaticMs >= BUFFERING_STATIC_LIMIT_MS -> Verdict.SOURCE_GONE
        else -> Verdict.WAIT
    }

    /** Short name for the diagnostic log. */
    fun reason(playbackState: Int): String = when (playbackState) {
        STATE_ENDED -> "ended"
        STATE_IDLE -> "idle"
        STATE_BUFFERING -> "buffering_static"
        else -> "state_$playbackState"
    }
}
