package com.ooustream.iptv.multiview

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.ooustream.iptv.common.AudioLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Per-slot chop detector, auto-recovery engine, and watchdog for MultiView.
 *
 * Detects playback degradation from ACTUAL DAMAGE — three signals:
 *   1. Dropped frame rate (via AnalyticsListener.onDroppedVideoFrames)
 *   2. Rendered frame stall (via DecoderCounters.renderedOutputBufferCount), while READY
 *   3. The source itself, in every other state: the live stream ENDED (server closed it), the
 *      player stopped on an error, or loading has been silent for 15s (see [SlotLiveness])
 *
 * Buffer depth (bufferedPosition - currentPosition) is logged as a DIAGNOSTIC only and no
 * longer escalates anything. It is not a reliable signal on a live progressive source: the two
 * positions can sit in different reference frames (giving a nonsense inflated value), and the
 * real depth is legitimately only a few hundred ms because the stream is consumed as it
 * arrives. See the comment in evaluateHealth() for the measurements.
 *
 * Drives a 3-level recovery ladder:
 *   Soft reset → Hard reset → Nuclear reset → Signal lost
 *
 * Includes a brute-force watchdog timer as safety net.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MultiViewStallDetector(private val scope: CoroutineScope) {

    companion object {
        // Detection thresholds — background (non-audio) slots
        private const val DROPS_PER_SEC_STUTTER = 15
        private const val DROPS_PER_SEC_CHOPPING = 25
        // Non-audio slots on mt8696 with 4 simultaneous AVC decoders routinely stall for 1-2s
        // under GPU contention. Raising from 1s → 4s eliminates false-positive HARD_RESETs
        // that flashed the recovery fade mask over otherwise-healthy channel slots.
        private const val FROZEN_THRESHOLD_MS = 4_000L

        // Detection thresholds — active (audio) slot: much more lenient
        // Recovery kills audio + shows fade mask — far worse UX than riding out a stutter.
        // Active slot ONLY recovers from true freezes (no frames rendered at all).
        private const val ACTIVE_FROZEN_THRESHOLD_MS = 8_000L

        // Recovery limits
        private const val MAX_SOFT_RESETS = 2
        private const val MAX_HARD_RESETS = 3
        private const val RECOVERY_COOLDOWN_MS = 10_000L
        private const val ACTIVE_RECOVERY_COOLDOWN_MS = 30_000L

        // Polling
        private const val POLL_INTERVAL_MS = 500L
        // Media3 reports dropped frames in batches of 50, so a 1s window read "47, 0, 47, 0" on a
        // tile dropping steadily and the health flipped twice a second. 5s averages the batches.
        private const val DROP_WINDOW_MS = 5_000L

        // Watchdog (brute-force safety net)
        private const val WATCHDOG_INTERVAL_MS = 3_000L
        private const val WATCHDOG_FROZEN_THRESHOLD_MS = 5_000L
        private const val ACTIVE_WATCHDOG_FROZEN_THRESHOLD_MS = 15_000L

        // Signal lost auto-retry
        private const val AUTO_RETRY_INTERVAL_MS = 30_000L

        // Largest configured maxBufferMs across all slot profiles is 10_000, so anything
        // beyond this is not a buffer depth at all — see the MV_LIVE_POSITION_SPLIT guard
        // in evaluateHealth().
        private const val MAX_PLAUSIBLE_BUFFER_MS = 20_000L

        // Stagger delay between multi-slot recoveries
        private const val MULTI_SLOT_STAGGER_MS = 500L

        // How often a held tile asks the restart gate again
        private const val HELD_RECHECK_MS = 20_000L

        /**
         * Log.w so a RELEASE build shows it in logcat (AudioLogger.log is debug-only, and the
         * diagnostic log file cannot be read over adb). A few lines per recovery, none while
         * the tiles play. `adb logcat -s OOUSTREAM_MV`.
         */
        private fun mvLog(msg: String) {
            android.util.Log.w("OOUSTREAM_MV", msg)
        }
    }

    // Per-slot monitoring state
    private class SlotState {
        var player: ExoPlayer? = null
        var analyticsListener: AnalyticsListener? = null
        var playerListener: Player.Listener? = null
        var monitorJob: Job? = null
        var autoRetryJob: Job? = null

        // Signal 1: Dropped frames
        var dropsInWindow: Int = 0
        var windowStartMs: Long = 0L

        // Signal 2: Rendered frame stall
        var lastRenderedFrameCount: Int = -1
        var noNewFramesSinceMs: Long = 0L
        /** The frame counter was seen to move since the last (re)start of this tile's player. */
        var framesAdvanced: Boolean = false

        // Buffer depth is read in the poll loop for diagnostics only.

        // Signal 3: the source itself (ended, stopped on an error, or loading gone silent)
        var lastBufferedPositionMs: Long = Long.MIN_VALUE
        var bufferingStaticSinceMs: Long = 0L
        var sourceGoneReported: Boolean = false
        /** Last full window's dropped-frame rate, carried while the next window fills. */
        var lastDropsPerSec: Int = 0
        /** The restart gate said no: the tile waits without a connection (see [restartGate]). */
        var held: Boolean = false
        var lastGateAskMs: Long = 0L

        // Recovery state
        var currentHealth: PlaybackHealth = PlaybackHealth.SMOOTH
        var softResetCount: Int = 0
        var hardResetCount: Int = 0
        var nuclearResetCount: Int = 0
        var lastRecoveryMs: Long = 0L

        /** What was MEASURED. Cleared after every restart of the player; the ladder is not. */
        fun resetSignals() {
            lastDropsPerSec = 0
            dropsInWindow = 0
            windowStartMs = SystemClock.elapsedRealtime()
            lastRenderedFrameCount = -1
            noNewFramesSinceMs = 0L
            framesAdvanced = false
            lastBufferedPositionMs = Long.MIN_VALUE
            bufferingStaticSinceMs = 0L
            sourceGoneReported = false
        }

        /** A new channel in the tile: measurements AND the recovery ladder start over. */
        fun reset() {
            resetSignals()
            held = false
            lastGateAskMs = 0L
            currentHealth = PlaybackHealth.SMOOTH
            softResetCount = 0
            hardResetCount = 0
            nuclearResetCount = 0
            lastRecoveryMs = 0L
        }
    }

    private val slotStates = Array(4) { SlotState() }
    private var watchdogJob: Job? = null

    /** Which slot currently has audio — uses relaxed thresholds */
    var audioSlot: Int = 0

    private val _healthStates = MutableStateFlow(Array(4) { PlaybackHealth.SMOOTH })
    val healthStates: StateFlow<Array<PlaybackHealth>> = _healthStates

    /** Triggered when a recovery action should be executed by the Fragment */
    var onRecoveryAction: ((slotIndex: Int, action: RecoveryAction) -> Unit)? = null

    /** Triggered on any health state change (for quality tier escalation) */
    var onHealthChanged: ((slotIndex: Int, health: PlaybackHealth) -> Unit)? = null

    /** Triggered when first frame renders after recovery (for fade mask dismiss) */
    var onFirstFrameAfterRecovery: ((slotIndex: Int) -> Unit)? = null

    /** Triggered when a slot's stream turns out to have no video track (a radio channel). */
    var onNoVideoTrack: ((slotIndex: Int) -> Unit)? = null

    /**
     * Triggered once each time a tile's source is found gone: "ended" (the server closed a live
     * stream), "idle" (stopped on an error) or "buffering_static" (loading went silent). For the
     * diagnostic log; the recovery itself comes through [onRecoveryAction].
     */
    var onSourceGone: ((slotIndex: Int, reason: String) -> Unit)? = null

    /**
     * Asked before a tile whose source is gone is given a NEW connection; true = restart it.
     * It may suspend (the fragment asks the account how many connections are in use).
     * `recheck` is true when the tile is already being held and is asking again.
     *
     * Without this a restart on an account that is at its connection limit makes the provider
     * close the oldest stream, and the tiles take turns being closed (see [RestartGate]).
     */
    var restartGate: (suspend (slotIndex: Int, reason: String, recheck: Boolean) -> Boolean)? = null

    /**
     * Start monitoring a slot's player for chop/freeze.
     * Attaches AnalyticsListener for dropped frames and starts the polling coroutine.
     */
    fun startMonitoring(slotIndex: Int, player: ExoPlayer) {
        stopMonitoring(slotIndex)

        val state = slotStates[slotIndex]
        state.player = player
        state.reset()
        updateHealthFlow(slotIndex, PlaybackHealth.SMOOTH)

        // Signal 1: Dropped frame tracking via AnalyticsListener
        val analyticsListener = object : AnalyticsListener {
            override fun onDroppedVideoFrames(
                eventTime: AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long
            ) {
                state.dropsInWindow += droppedFrames
            }

            override fun onRenderedFirstFrame(
                eventTime: AnalyticsListener.EventTime,
                output: Any,
                renderTimeMs: Long
            ) {
                // Signal recovery complete — dismiss fade mask
                onFirstFrameAfterRecovery?.invoke(slotIndex)
            }
        }
        state.analyticsListener = analyticsListener
        player.addAnalyticsListener(analyticsListener)

        // Player state listener for buffering/error detection
        val playerListener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        // READY alone does NOT clear the recovery ladder (it did until
                        // 2026-12-08). READY only says the first frame is decodable; a tile that
                        // reaches READY and then shows nothing would get its counters zeroed on
                        // every attempt. The ladder is cleared when frames are seen ADVANCING:
                        // evaluateHealth() scores SMOOTH and setHealth() resets it.
                        //
                        // NO keep-alive here. A periodic seekToDefaultPosition() on an Xtream
                        // progressive .ts is not a jump to the live edge — Media3 excludes
                        // unknown-length live progressive sources from its in-buffer seek path
                        // and an unseekable stream forces the position to 0, so the seek
                        // reconnects the stream while TsExtractor keeps the OLD timestamp
                        // baseline. Every frame then looks ~60s early, the release control
                        // holds all of them (its threshold is 50ms), and the slot freezes with
                        // drops/s=0 until a hard reset rebuilds the media item. Measured on
                        // AFTKRT 2026-09-17: one freeze per slot per minute, self-inflicted.
                    }
                    Player.STATE_BUFFERING -> {
                        // Don't count initial buffering as frozen
                        state.noNewFramesSinceMs = 0L
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                mvLog("slot=$slotIndex player error ${error.errorCodeName}")
                // Nothing is restarted from here. An error leaves the player IDLE, which the
                // next poll (0.5s) reads as "source gone" and takes to the restart gate. Until
                // 2026-12-08 this called setHealth(FROZEN): a hard reset with no question asked,
                // so a stream the provider REFUSED (account at its limit) was reopened every
                // cooldown and the tiles took turns.
            }

            override fun onTracksChanged(tracks: Tracks) {
                // A radio channel never renders a first frame, so whatever waits for one
                // (the slot's loading mask) has to hear about it here instead (v5.2.4).
                if (tracks.isAudioOnly()) onNoVideoTrack?.invoke(slotIndex)
            }
        }
        state.playerListener = playerListener
        player.addListener(playerListener)

        // Re-pointed after a swap, the tracks are already known and no onTracksChanged follows.
        if (player.currentTracks.isAudioOnly()) onNoVideoTrack?.invoke(slotIndex)

        // Start the per-slot health monitor coroutine
        state.monitorJob = scope.launch {
            state.windowStartMs = SystemClock.elapsedRealtime()
            while (isActive) {
                delay(POLL_INTERVAL_MS)
                evaluateHealth(slotIndex)
            }
        }

        // Start watchdog if not already running
        startWatchdog()

        AudioLogger.log("MultiView slot $slotIndex: chop detector started")
    }

    /**
     * Call after a recovery restarted a tile's player: a hard reset (same player) or a nuclear
     * reset (a new one). Clears what was measured and moves the listeners to the new player, and
     * KEEPS the recovery ladder: reset counts, the cooldown clock, the health and the auto-retry
     * timer.
     *
     * Before 2026-12-08 the fragment called [startMonitoring] here, whose `reset()` zeroed the
     * counters and the cooldown after every hard reset. NUCLEAR and "Signal Lost" could never be
     * reached and a failing tile was reset with no pause between attempts (bugs.md B3; on .107
     * three tiles were each reset twice within 5-9 seconds).
     */
    fun rebindAfterRecovery(slotIndex: Int, player: ExoPlayer) {
        val state = slotStates[slotIndex]
        if (state.monitorJob == null) {
            // Not being monitored (should not happen): start from scratch.
            startMonitoring(slotIndex, player)
            return
        }
        val old = state.player
        if (old !== player) {
            old?.let { o ->
                state.analyticsListener?.let { o.removeAnalyticsListener(it) }
                state.playerListener?.let { o.removeListener(it) }
            }
            state.analyticsListener?.let { player.addAnalyticsListener(it) }
            state.playerListener?.let { player.addListener(it) }
            state.player = player
        }
        state.resetSignals()
    }

    /**
     * Stop monitoring a slot.
     */
    fun stopMonitoring(slotIndex: Int) {
        val state = slotStates[slotIndex]
        state.monitorJob?.cancel()
        state.monitorJob = null
        state.autoRetryJob?.cancel()
        state.autoRetryJob = null

        // Remove listeners from player
        state.player?.let { player ->
            state.analyticsListener?.let { player.removeAnalyticsListener(it) }
            state.playerListener?.let { player.removeListener(it) }
        }
        state.analyticsListener = null
        state.playerListener = null
        state.player = null
    }

    fun stopAll() {
        for (i in 0 until 4) stopMonitoring(i)
        watchdogJob?.cancel()
        watchdogJob = null
    }

    // ── Health Evaluation ──────────────────────────────────────────────

    private suspend fun evaluateHealth(slotIndex: Int) {
        val state = slotStates[slotIndex]
        val player = state.player ?: return

        val now = SystemClock.elapsedRealtime()

        // Signal 3 first: is there a source at all? Everything below needs READY, and until
        // 2026-12-08 this function simply returned in every other state, so a tile whose live
        // stream had ENDED was never looked at again (see SlotLiveness).
        val playbackState = player.playbackState
        val bufferingStaticMs = if (playbackState == Player.STATE_BUFFERING) {
            val buffered = player.bufferedPosition
            if (buffered != state.lastBufferedPositionMs || state.bufferingStaticSinceMs == 0L) {
                state.lastBufferedPositionMs = buffered
                state.bufferingStaticSinceMs = now
            }
            now - state.bufferingStaticSinceMs
        } else {
            state.bufferingStaticSinceMs = 0L
            0L
        }
        when (SlotLiveness.judge(playbackState, player.playWhenReady, bufferingStaticMs)) {
            SlotLiveness.Verdict.PAUSED, SlotLiveness.Verdict.WAIT -> return
            SlotLiveness.Verdict.SOURCE_GONE -> {
                // Signal-lost tiles (ladder exhausted) are retried by the auto-retry timer alone.
                if (state.currentHealth == PlaybackHealth.DEAD && !state.held) return
                val reason = SlotLiveness.reason(playbackState)
                if (!state.sourceGoneReported) {
                    state.sourceGoneReported = true
                    mvLog("slot=$slotIndex source gone ($reason)")
                    onSourceGone?.invoke(slotIndex, reason)
                    // Red dot at once; the restart itself waits for the cooldown and the gate.
                    if (state.currentHealth != PlaybackHealth.DEAD) {
                        state.currentHealth = PlaybackHealth.FROZEN
                        updateHealthFlow(slotIndex, PlaybackHealth.FROZEN)
                    }
                }
                // This runs on every poll. Ask the gate only when a recovery could start now
                // (same cooldown as triggerRecovery), and a held tile only every 20s.
                val cooldown = if (slotIndex == audioSlot) ACTIVE_RECOVERY_COOLDOWN_MS else RECOVERY_COOLDOWN_MS
                if (now - state.lastRecoveryMs < cooldown) return
                if (state.held && now - state.lastGateAskMs < HELD_RECHECK_MS) return
                state.lastGateAskMs = now
                val gate = restartGate
                val allowed = gate == null || gate(slotIndex, reason, state.held)
                // The gate may have suspended: the tile can have been changed or removed meanwhile.
                if (state.player !== player) return
                if (SlotLiveness.judge(player.playbackState, player.playWhenReady, bufferingStaticMs) !=
                    SlotLiveness.Verdict.SOURCE_GONE
                ) return
                if (!allowed) {
                    if (!state.held) {
                        // Shown as signal-lost (red dot, overlay); the fragment puts the reason
                        // on the tile. No auto-retry timer: only the gate lifts a hold.
                        state.held = true
                        state.currentHealth = PlaybackHealth.DEAD
                        updateHealthFlow(slotIndex, PlaybackHealth.DEAD)
                    }
                    return
                }
                if (state.held) {
                    // A hold was lifted: start the ladder fresh so the restart happens now.
                    state.held = false
                    state.softResetCount = 0
                    state.hardResetCount = 0
                    state.nuclearResetCount = 0
                    cancelAutoRetry(slotIndex)
                }
                setHealth(slotIndex, PlaybackHealth.FROZEN)
                return
            }
            SlotLiveness.Verdict.CHECK_FRAMES -> Unit
        }

        // Signal 1: Dropped frame rate
        val windowDuration = (now - state.windowStartMs).coerceAtLeast(1)
        val dropsPerSec = if (windowDuration >= DROP_WINDOW_MS) {
            val rate = (state.dropsInWindow * 1000.0 / windowDuration).toInt()
            // Reset window
            state.dropsInWindow = 0
            state.windowStartMs = now
            state.lastDropsPerSec = rate
            rate
        } else {
            // Window still filling: keep the last full window's figure. Returning 0 here scored
            // a steadily dropping tile SMOOTH on every other poll.
            state.lastDropsPerSec
        }

        // Signal 2: Rendered frame stall.
        // A radio channel has no video track, so it has no decoder counters. Reading that as
        // "0 frames, still 0 frames" scored a playing radio slot FROZEN and reset it over and
        // over (v5.2.4). No video track means there is no picture that can freeze.
        val hasVideo = player.currentTracks.containsType(C.TRACK_TYPE_VIDEO)
        val counters = player.videoDecoderCounters
        val currentFrameCount = counters?.renderedOutputBufferCount ?: 0

        if (!hasVideo) {
            // Nothing to watch: keep the baseline unset
            state.lastRenderedFrameCount = -1
            state.noNewFramesSinceMs = 0L
        } else if (state.lastRenderedFrameCount < 0) {
            // First check — initialize baseline
            state.lastRenderedFrameCount = currentFrameCount
            state.noNewFramesSinceMs = 0L
        } else if (currentFrameCount == state.lastRenderedFrameCount) {
            // No new frames since last check
            if (state.noNewFramesSinceMs == 0L) {
                state.noNewFramesSinceMs = now
            }
        } else {
            // Frames are progressing — clear frozen state
            state.noNewFramesSinceMs = 0L
            state.lastRenderedFrameCount = currentFrameCount
            state.framesAdvanced = true
        }

        val frozenDuration = if (state.noNewFramesSinceMs > 0L) {
            now - state.noNewFramesSinceMs
        } else {
            0L
        }

        // Signal 3: Buffer health.
        // NOT always a buffer depth: for a live progressive source getBufferedPositionUs()
        // returns the ABSOLUTE largestQueuedTimestamp while currentPosition is measured from a
        // clock that gets re-based to 0 on every reconnect, so after a reconnect this
        // subtraction compares two different reference frames and inflates wildly. Because the
        // branches below only match small values, an inflated figure silently scored a wedged
        // slot as SMOOTH — which is how the keep-alive freeze survived three audits. Treat an
        // implausible value as "no buffer signal" and say so out loud.
        val bufferMs = player.bufferedPosition - player.currentPosition
        val bufferSignalUsable = bufferMs <= MAX_PLAUSIBLE_BUFFER_MS
        if (!bufferSignalUsable && state.currentHealth == PlaybackHealth.SMOOTH) {
            AudioLogger.log(
                "MV_LIVE_POSITION_SPLIT slot=$slotIndex posMs=${player.currentPosition} " +
                    "bufferedMs=${player.bufferedPosition} (buffer signal ignored)"
            )
        }

        // Active (audio) slot: only detect true freezes — recovery is far more disruptive
        // than riding out stutters/chop. Background slots keep aggressive detection.
        val isActive = slotIndex == audioSlot

        val health = if (isActive) {
            // Active slot: ONLY frozen detection (no frames for 8s+)
            // Stutter and chop are tolerable — recovery is not
            when {
                frozenDuration >= ACTIVE_FROZEN_THRESHOLD_MS -> PlaybackHealth.FROZEN
                else -> PlaybackHealth.SMOOTH
            }
        } else {
            // Background slots. Only ACTUAL DAMAGE escalates: frames stalled, or frames dropped.
            //
            // Buffer depth is deliberately NOT a trigger any more, only a logged diagnostic.
            // Measured on AFTKRT 2026-09-17 with the keep-alive removed: 71 of 89 escalations
            // came from the buffer branches with zero dropped frames, at depths of 20-325ms,
            // producing 8 needless HARD_RESETs in 100 seconds. A live progressive stream cannot
            // be seeked and is consumed as it arrives, so a few hundred ms is its NORMAL depth —
            // the old 500ms/1000ms thresholds were calibrated while this signal was returning
            // the ~56s timestamp skew instead of a real depth, so they effectively never fired
            // and were never validated. Worse, the escalation was self-reinforcing: a hard reset
            // empties the buffer, which instantly re-trips "buffer empty", which resets again.
            //
            // Nothing is lost by dropping it: if a buffer genuinely runs dry, frames stop
            // advancing and the frozen-frame signal catches it — that signal measures the
            // outcome the user actually sees, rather than predicting it.
            when {
                frozenDuration >= FROZEN_THRESHOLD_MS -> PlaybackHealth.FROZEN
                dropsPerSec > DROPS_PER_SEC_CHOPPING -> PlaybackHealth.CHOPPING
                dropsPerSec > DROPS_PER_SEC_STUTTER -> PlaybackHealth.SLIGHT_STUTTER
                else -> PlaybackHealth.SMOOTH
            }
        }

        // A signal-lost tile leaves that state one way only: frames seen advancing. Scoring it
        // FROZEN here would walk the exhausted ladder again, which re-marks it DEAD and RESTARTS
        // the 30s auto-retry timer every cooldown, so the retry would never fire.
        if (state.currentHealth == PlaybackHealth.DEAD && health == PlaybackHealth.FROZEN) return

        // "Not frozen yet" is not "recovered". After a restart a tile is not FROZEN by this
        // scoring for the first 4 seconds whether or not a picture ever comes, and leaving
        // FROZEN / DEAD clears the recovery ladder. So a tile under recovery only leaves that
        // state once its frame counter has been seen to move (a radio tile has no frames).
        if (health != PlaybackHealth.FROZEN && state.currentHealth.isStuck() &&
            hasVideo && !state.framesAdvanced
        ) return

        if (health != state.currentHealth &&
            (health.isStuck() || state.currentHealth.isStuck() ||
                health == PlaybackHealth.CHOPPING || state.currentHealth == PlaybackHealth.CHOPPING)
        ) {
            mvLog(
                "slot=$slotIndex health ${state.currentHealth} -> $health " +
                    "(drops/s=$dropsPerSec, buf=${bufferMs}ms, frozen=${frozenDuration}ms)"
            )
        }

        setHealth(slotIndex, health)
    }

    private fun setHealth(slotIndex: Int, health: PlaybackHealth) {
        val state = slotStates[slotIndex]
        val previousHealth = state.currentHealth
        state.currentHealth = health
        updateHealthFlow(slotIndex, health)

        when {
            !health.isStuck() && previousHealth.isStuck() -> {
                // The picture is moving again (smooth or not): the ladder starts over.
                state.softResetCount = 0
                state.hardResetCount = 0
                state.nuclearResetCount = 0
                cancelAutoRetry(slotIndex)
            }
            // ONLY a stopped picture (or a gone source, which arrives here as FROZEN) restarts a
            // tile. Dropped frames (SLIGHT_STUTTER / CHOPPING) colour the dot and nothing else.
            //
            // Until 2026-12-08 they triggered a hard reset. Measured on .107 (onn 4K Pro,
            // amlogic s7d) with four 59.96 fps channels: every tile got 9-19 frames per second
            // on screen (SurfaceFlinger), the three background tiles reported 50+ dropped
            // frames per second without a pause, and each was hard-reset every 10 seconds for as
            // long as the screen was open: 42 resets in 4 minutes, a new connection each. A
            // reconnect cannot give a decoder more speed. It adds decoder start-ups on a box
            // that is already short, flashes the tile, and on an account near its limit every
            // one of those connections can get another stream closed.
            health == PlaybackHealth.FROZEN -> triggerRecovery(slotIndex, health)
        }
    }

    // ── Recovery Engine ──────────────────────────────────────────────

    private fun triggerRecovery(slotIndex: Int, health: PlaybackHealth) {
        val state = slotStates[slotIndex]
        val now = SystemClock.elapsedRealtime()
        val isActive = slotIndex == audioSlot

        // Active slot gets longer cooldown — recovery kills audio
        val cooldown = if (isActive) ACTIVE_RECOVERY_COOLDOWN_MS else RECOVERY_COOLDOWN_MS
        if (now - state.lastRecoveryMs < cooldown) return

        // Active slot: ONLY recover from FROZEN — anything less is tolerable
        if (isActive && health != PlaybackHealth.FROZEN) return

        val action = if (isActive) {
            // Active slot ladder: hard → nuclear → signal lost.
            //
            // SOFT_RESET is deliberately skipped here. The active slot only ever reaches this
            // code on FROZEN (guarded above), and on a live progressive source a soft reset is
            // a no-op by design (see MultiViewPlayerManager.softReset) because the seek it used
            // to issue was itself a stream-reconnect. With a 30s active cooldown, burning two
            // no-op rungs first would leave the audio tile frozen for a minute before reaching
            // the rung that actually rebuilds the media item and recovers.
            when {
                state.hardResetCount < MAX_HARD_RESETS -> {
                    state.hardResetCount++
                    RecoveryAction.HARD_RESET
                }
                state.nuclearResetCount < 2 -> {
                    state.nuclearResetCount++
                    RecoveryAction.NUCLEAR_RESET
                }
                else -> {
                    setHealth(slotIndex, PlaybackHealth.DEAD)
                    startAutoRetry(slotIndex)
                    RecoveryAction.MARK_SIGNAL_LOST
                }
            }
        } else {
            // Background slot ladder, reached on FROZEN only: hard → nuclear → signal lost.
            when {
                state.hardResetCount < MAX_HARD_RESETS -> {
                    state.hardResetCount++
                    RecoveryAction.HARD_RESET
                }
                state.nuclearResetCount < 2 -> {
                    state.nuclearResetCount++
                    RecoveryAction.NUCLEAR_RESET
                }
                else -> {
                    setHealth(slotIndex, PlaybackHealth.DEAD)
                    startAutoRetry(slotIndex)
                    RecoveryAction.MARK_SIGNAL_LOST
                }
            }
        }

        state.lastRecoveryMs = now

        mvLog(
            "slot=$slotIndex recovery $action for $health " +
                "(soft=${state.softResetCount}/$MAX_SOFT_RESETS, " +
                "hard=${state.hardResetCount}/$MAX_HARD_RESETS, " +
                "nuclear=${state.nuclearResetCount}/2)"
        )

        // Stagger multi-slot recoveries: don't reset all 4 at once
        scope.launch {
            val pendingRecoveries = slotStates.count {
                it.currentHealth != PlaybackHealth.SMOOTH && it.currentHealth != PlaybackHealth.DEAD
            }
            if (pendingRecoveries > 1) {
                delay(slotIndex * MULTI_SLOT_STAGGER_MS)
            }
            onRecoveryAction?.invoke(slotIndex, action)
        }
    }

    // ── Watchdog Timer ──────────────────────────────────────────────

    /**
     * Brute-force safety net: checks every 3s if any PLAYING slot
     * has stopped rendering frames for 5+ seconds.
     * Independent from the per-slot evaluator — catches edge cases.
     */
    private fun startWatchdog() {
        if (watchdogJob?.isActive == true) return

        watchdogJob = scope.launch {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                val now = SystemClock.elapsedRealtime()

                for (i in 0 until 4) {
                    val state = slotStates[i]
                    val player = state.player ?: continue

                    // Only check slots that think they're playing
                    if (player.playbackState != Player.STATE_READY || !player.playWhenReady) continue

                    // Skip slots already in DEAD state
                    if (state.currentHealth == PlaybackHealth.DEAD) continue

                    val counters = player.videoDecoderCounters ?: continue
                    val currentFrames = counters.renderedOutputBufferCount

                    if (state.noNewFramesSinceMs > 0L &&
                        currentFrames == state.lastRenderedFrameCount
                    ) {
                        val frozenDuration = now - state.noNewFramesSinceMs
                        val threshold = if (i == audioSlot) ACTIVE_WATCHDOG_FROZEN_THRESHOLD_MS
                            else WATCHDOG_FROZEN_THRESHOLD_MS
                        if (frozenDuration >= threshold) {
                            mvLog("slot=$i watchdog: no frames for ${frozenDuration}ms")
                            // Force FROZEN state — this triggers the recovery engine
                            setHealth(i, PlaybackHealth.FROZEN)
                        }
                    }
                }
            }
        }
    }

    // ── Auto-Retry ───────────────────────────────────────────────────
    //
    // The 60s "keep-alive seek-to-live" that used to live here was DELETED
    // (2026-09-17). It could not do either job it was written for: it cannot
    // reduce live latency (MediaItem.LiveConfiguration is inert on a progressive
    // source — ProgressiveMediaSource hardcodes isDynamic=false, so the live
    // playback-speed control is never engaged), and it cannot rescue a wedged
    // slot (its own guard required STATE_READY, the one state a wedged slot is
    // not in). What it DID do was reconnect the stream every 60s and freeze the
    // slot. Do not reintroduce a periodic seek here.

    /**
     * Auto-retry from signal lost: every 30s, reset counters and try hard reset.
     */
    private fun startAutoRetry(slotIndex: Int) {
        slotStates[slotIndex].autoRetryJob?.cancel()
        slotStates[slotIndex].autoRetryJob = scope.launch {
            while (isActive) {
                delay(AUTO_RETRY_INTERVAL_MS)
                val state = slotStates[slotIndex]
                // A retry opens a connection. If the tile has no stream, ask the gate first: on
                // an account at its limit a retry every 30s closes somebody else's stream.
                val p = state.player
                val sourceGone = p != null && SlotLiveness.judge(
                    p.playbackState, p.playWhenReady, Long.MAX_VALUE
                ) == SlotLiveness.Verdict.SOURCE_GONE
                if (sourceGone) {
                    val gate = restartGate
                    val allowed = gate == null || gate(slotIndex, "auto_retry", false)
                    if (!isActive) return@launch
                    if (!allowed) {
                        mvLog("slot=$slotIndex auto-retry stopped by the restart gate")
                        state.held = true
                        state.lastGateAskMs = SystemClock.elapsedRealtime()
                        state.autoRetryJob = null
                        return@launch
                    }
                }
                mvLog("slot=$slotIndex auto-retry from signal lost")
                // The tile STAYS signal-lost (overlay up, ladder exhausted) while this timer
                // tries one hard reset per interval; frames advancing is what ends it
                // (setHealth(SMOOTH) cancels this job). It used to zero the counters and the
                // cooldown and publish CHOPPING, which hid the overlay and restarted the whole
                // ladder on a tile that was still dead.
                slotStates[slotIndex].lastRecoveryMs = SystemClock.elapsedRealtime()
                onRecoveryAction?.invoke(slotIndex, RecoveryAction.HARD_RESET)
            }
        }
    }

    private fun cancelAutoRetry(slotIndex: Int) {
        slotStates[slotIndex].autoRetryJob?.cancel()
        slotStates[slotIndex].autoRetryJob = null
    }

    // ── External Error Reporting ──────────────────────────────────────────────

    /**
     * An error seen outside the stall detector (the manager's onPlayerError callback). Kept as the
     * one entry point for it; the recovery itself comes from the poll loop, so the cooldown, the
     * ladder and the restart gate all apply.
     */
    fun reportExternalError(slotIndex: Int) {
        // Deliberately restarts nothing: the errored player is IDLE and the poll loop takes
        // that to the restart gate within 0.5s (see onPlayerError in startMonitoring).
        AudioLogger.log("MultiView slot $slotIndex: external error, left to the poll loop")
    }

    // ── Health State Flow ──────────────────────────────────────────────

    private fun updateHealthFlow(slotIndex: Int, health: PlaybackHealth) {
        val current = _healthStates.value.copyOf()
        current[slotIndex] = health
        _healthStates.value = current
        onHealthChanged?.invoke(slotIndex, health)
    }
}

/** Tracks are known and none of them is video: a radio channel. */
private fun Tracks.isAudioOnly(): Boolean = !isEmpty && !containsType(C.TRACK_TYPE_VIDEO)

/** No picture: frozen, or given up on. Everything else is a picture that is moving. */
private fun PlaybackHealth.isStuck(): Boolean =
    this == PlaybackHealth.FROZEN || this == PlaybackHealth.DEAD
