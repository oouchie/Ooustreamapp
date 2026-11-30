package com.ooustream.iptv.player.vlc

/**
 * Decides when a libVLC stream has stopped, from counters only (libVLC has no "buffering for
 * N seconds" signal we can trust: it reports cache fill, and a full prefetch buffer looks the
 * same as an idle one). Pure, so the JVM test drives it with a fake clock.
 *
 * The progress signal is the playback position, pictures shown, or audio buffers played when
 * there is no video (radio). While any advances, nothing is wrong, whatever the byte counter
 * does: libVLC stops reading once its prefetch buffer is full. (On .82 a 4K HEVC title showed
 * `displayedPictures=0` a second after its first picture, so pictures alone are not enough.)
 *
 *  - [Verdict.SUPPLY_STALL]: no progress AND no new bytes for [supplyStallMs] (15s live / 30s
 *    on demand, Classic's `STALL_TIMEOUT_*`). Also covers an open that never produced a picture
 *    (M0 saw one: decoded=1 shown=0, bytes stopped at 1MB).
 *  - [Verdict.FROZEN_PICTURE]: bytes keep arriving but nothing moves for [frozenMs] after
 *    playback had started, or for [startFrozenMs] before it ever started (a 4K Dolby Vision
 *    title took 9.5s to its first picture on .82): the decoder or the output is stuck.
 *    "Bytes keep arriving" is measured against the title's own bitrate (bytes per second of
 *    playback, learned while it plays): on .82 a 4K remux got ~32 Mbps, less than it needs, and
 *    a flat 2MB rule called that starvation "frozen" and restarted it again and again.
 *
 * Before playback has (re)started, two faster stall rules apply, both from .82 on 2026-11-27:
 *  - after a seek, no new bytes and no progress for [SEEK_STALL_MS]: a 20-minute jump in an
 *    mkv sent a range request that hung with zero bytes until the 30s rule caught it;
 *  - an open that has read zero bytes after [OPEN_NO_BYTES_MS] (the retry that followed got
 *    nothing for 30s; a slow 4K start had bytes well before 15s).
 *
 *  - [Verdict.SOURCE_SILENT]: playback has started and the title's read rate is known, yet no
 *    byte has arrived for [silentReconnectMs], even though the picture may still be playing from
 *    the buffer. On .82 (2026-11-29, Fire Country S1E13, 1080p ~10 Mbps through a VPN) the
 *    connection went silent without closing: libVLC played 11s from its buffer, the picture froze,
 *    and the 30s rule reopened it 28s later; the new connection pulled 20+ Mbps at once. While
 *    playing, libVLC reads as it consumes (steady 8-13 Mbps for minutes), so a long silence
 *    with a known rate means a dead connection. Not within [END_GUARD_MS] of the end, where the
 *    whole file may already be read.
 *
 * The caller resets it on every open, seek, resume and recovery.
 */
class VlcWatchdog(
    private val supplyStallMs: Long,
    private val frozenMs: Long = 10_000L,
    private val startFrozenMs: Long = 40_000L,
    private val silentReconnectMs: Long = SILENT_RECONNECT_MS,
) {
    enum class Verdict { OK, WAITING, SUPPLY_STALL, FROZEN_PICTURE, SOURCE_SILENT }

    data class Sample(
        val nowMs: Long,
        val readBytes: Long,
        val positionMs: Long,
        val displayedPictures: Long,
        val playedAudioBuffers: Long,
        val hasVideo: Boolean,
        /** The viewer paused: nothing is expected to move. */
        val userPaused: Boolean,
        /** Length minus position; [Long.MAX_VALUE] when unknown (live). */
        val remainingMs: Long = Long.MAX_VALUE,
    )

    private var baseline: Sample? = null
    private var progressAtMs = 0L
    private var bytesAtMs = 0L
    private var bytesSinceProgress = 0L
    /** Progress was seen since the last reset (playback has started). */
    private var started = false
    /** When progress started flowing without a pause; 0 while stalled. */
    var healthySinceMs = 0L
        private set

    /** Learned while playing: bytes read per millisecond of playback, for this title. */
    private var rateBytes = 0L
    private var rateMediaMs = 0L

    /** [newTitle]: a different stream (zap, next episode), so forget the learned bitrate. */
    private var afterSeek = false

    fun reset(newTitle: Boolean = false, afterSeek: Boolean = false) {
        baseline = null
        started = false
        this.afterSeek = afterSeek
        if (newTitle) { rateBytes = 0L; rateMediaMs = 0L }
        healthySinceMs = 0L
    }

    fun check(s: Sample): Verdict {
        val b = baseline
        if (b == null || s.userPaused) {
            baseline = s
            progressAtMs = s.nowMs
            bytesAtMs = s.nowMs
            bytesSinceProgress = 0L
            healthySinceMs = 0L
            return Verdict.OK
        }
        val progress = s.positionMs > b.positionMs ||
            (if (s.hasVideo) s.displayedPictures > b.displayedPictures
            else s.playedAudioBuffers > b.playedAudioBuffers)
        val newBytes = s.readBytes - b.readBytes
        baseline = s
        if (newBytes > 0) bytesAtMs = s.nowMs
        val posDelta = s.positionMs - b.positionMs
        if (posDelta in 1..MAX_RATE_STEP_MS && newBytes >= 0) {
            rateBytes += newBytes
            rateMediaMs += posDelta
        }
        val rateKnown = rateMediaMs >= MIN_RATE_MEDIA_MS
        val starvedFor = s.nowMs - bytesAtMs
        if (started && rateKnown && starvedFor >= silentReconnectMs && s.remainingMs > END_GUARD_MS) {
            healthySinceMs = 0L
            return Verdict.SOURCE_SILENT
        }
        if (progress) {
            progressAtMs = s.nowMs
            bytesSinceProgress = 0L
            started = true
            if (healthySinceMs == 0L) healthySinceMs = s.nowMs
            return Verdict.OK
        }
        healthySinceMs = 0L
        bytesSinceProgress += newBytes.coerceAtLeast(0L)
        val stillFor = s.nowMs - progressAtMs
        val frozenAfter = if (started && rateKnown) frozenMs else startFrozenMs
        val frozenBytes = if (rateKnown)
            maxOf(FROZEN_MIN_BYTES, (rateBytes.toDouble() / rateMediaMs * frozenMs * 1.5).toLong())
        else FROZEN_MIN_BYTES
        return when {
            starvedFor >= supplyStallMs && stillFor >= supplyStallMs -> Verdict.SUPPLY_STALL
            !started && afterSeek && starvedFor >= SEEK_STALL_MS && stillFor >= SEEK_STALL_MS -> Verdict.SUPPLY_STALL
            !started && s.readBytes == 0L && stillFor >= OPEN_NO_BYTES_MS -> Verdict.SUPPLY_STALL
            // More than 10s of playback's worth of bytes arrived and still nothing moved.
            stillFor >= frozenAfter && bytesSinceProgress >= frozenBytes && starvedFor < frozenMs ->
                Verdict.FROZEN_PICTURE
            else -> Verdict.WAITING
        }
    }

    companion object {
        /** 2MB: more than a few seconds of any SD stream, so a slow trickle is not "frozen". */
        const val FROZEN_MIN_BYTES = 2L * 1024 * 1024
        /** Playback needed before the learned bitrate is trusted. */
        const val MIN_RATE_MEDIA_MS = 3_000L
        /** A bigger position jump between two samples is a seek, not playback. */
        const val MAX_RATE_STEP_MS = 5_000L
        const val SEEK_STALL_MS = 10_000L
        const val OPEN_NO_BYTES_MS = 15_000L
        /** No byte for this long while playing = the connection is dead; reopen before the buffer runs out. */
        const val SILENT_RECONNECT_MS = 8_000L
        /** Live: the silent-connection rule is off (bursty delivery is normal there). */
        const val SILENT_NEVER = Long.MAX_VALUE
        /** Near the end the whole file may already be read: silence is normal there. */
        const val END_GUARD_MS = 180_000L
    }
}
