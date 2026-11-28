package com.ooustream.iptv.player.vlc

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.ooustream.iptv.player.StreamingDataFactories
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * The ONE place that owns libVLC: instance options, per-media options, audio output, views,
 * and release order. The fullscreen VLC player screen talks to this class only.
 *
 * Every rule below is a bug this project already shipped once (see CLAUDE.md):
 *  - Audio is pinned to the "stereo" AudioTrack device: PCM, at most 2 channels, and libVLC's
 *    HDMI passthrough detection is switched off by the explicit device. Bitstreaming Dolby to a
 *    TV that advertises it froze the playback clock (v4.2.13 root cause).
 *  - `attachViews(..., subtitles = true, ...)`: without the subtitle surface a selected track
 *    has nowhere to draw (v3.6.7).
 *  - Never `--no-drop-late-frames` / `--no-skip-frames`: lip-sync drift on slow sticks (v3.6.3).
 *  - Never `:demux=avformat`: embedded subtitle codecs become unidentifiable (v3.6.8).
 *  - R8 must keep `org.videolan.**` (proguard-rules.pro): libvlcjni.so finds its Java classes by
 *    name, and a stripped class exits the process on first use (v3.5.11).
 *  - One stream connection at a time: [play] stops the current input before opening the next.
 */
class VlcEngine(
    context: Context,
    /** `-vv` to logcat (tag "VLC"). For measurement builds only: it is very chatty. */
    verbose: Boolean = false,
) {

    interface Listener {
        fun onOpening() {}
        /** 0..100. libVLC reports its input cache fill; below 100 the picture is not advancing. */
        fun onBuffering(percent: Float) {}
        fun onPlaying() {}
        fun onPaused() {}
        /** A video output exists: the first picture is on screen. */
        fun onFirstFrame() {}
        fun onLengthChanged(lengthMs: Long) {}
        /** An audio / video / subtitle elementary stream appeared, went away or was selected. */
        fun onTracksChanged() {}
        /** The input ended. For LIVE this means the server closed the stream. */
        fun onEnded() {}
        fun onError() {}
        fun onStopped() {}
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val libVlc: LibVLC = LibVLC(appContext, buildInstanceOptions(verbose))
    private val player: MediaPlayer = MediaPlayer(libVlc)
    private var currentMedia: Media? = null
    private var viewsAttached = false
    private var released = false
    /**
     * Bumped on every [play]. libVLC events are re-posted to the main thread, so an EndReached
     * of the stream we just left could otherwise land after the next one opened.
     */
    @Volatile private var generation = 0

    var listener: Listener? = null

    /** `SystemClock.elapsedRealtime()` of the last [play] call, for time-to-first-frame logs. */
    var playRequestedAtMs: Long = 0L
        private set

    init {
        // Our name on every stream request (libVLC's default is "VLC/3.0.25 LibVLC/3.0.25").
        libVlc.setUserAgent("Ooustream", StreamingDataFactories.vlcUserAgent)
        // Explicit device = stereo PCM + no encoded-output detection. Must be set on every
        // MediaPlayer; it is not an instance option.
        val ok = player.setAudioOutputDevice(AUDIO_DEVICE_STEREO)
        Log.w(TAG, "init libvlc=${LibVLC.version()} audioDevice=$AUDIO_DEVICE_STEREO ok=$ok")
        player.setEventListener { event -> dispatch(event) }
    }

    fun attach(layout: VLCVideoLayout) {
        if (released || viewsAttached) return
        // (layout, displayManager, subtitles, textureView)
        player.attachViews(layout, null, true, false)
        viewsAttached = true
    }

    /**
     * Opens [url]. Any input already playing is stopped first, so a 1-connection account never
     * holds two streams. [startPositionMs] > 0 starts a VOD/series title at that point.
     */
    fun play(url: String, live: Boolean, startPositionMs: Long = 0L) {
        if (released) return
        stop()
        generation++
        val media = Media(libVlc, Uri.parse(url))
        // Caching first: setHWDecoderEnabled() only adds its own 1500 ms default when none is set.
        media.addOption(":network-caching=${if (live) LIVE_CACHING_MS else VOD_CACHING_MS}")
        // MediaCodec first, libVLC's software decoders after it (":codec=mediacodec_ndk,all").
        media.setHWDecoderEnabled(true, false)
        media.addOption(":http-reconnect")
        media.addOption(":http-user-agent=${StreamingDataFactories.vlcUserAgent}")
        if (!live && startPositionMs > 0) {
            media.addOption(":start-time=${startPositionMs / 1000}")
        }
        currentMedia = media
        player.media = media
        playRequestedAtMs = SystemClock.elapsedRealtime()
        player.play()
    }

    /** Stops the input and closes its connection. Returns how long libVLC took, in ms. */
    fun stop(): Long {
        if (released) return 0L
        val media = currentMedia ?: return 0L
        val t0 = SystemClock.elapsedRealtime()
        try { player.stop() } catch (e: Exception) { Log.w(TAG, "stop failed: $e") }
        generation++   // nothing the stopped stream reported may act after this
        currentMedia = null
        try { media.release() } catch (_: Exception) {}
        return SystemClock.elapsedRealtime() - t0
    }

    fun pause() { if (!released && player.isPlaying) player.pause() }
    fun resume() { if (!released && !player.isPlaying) player.play() }

    val isPlaying: Boolean get() = !released && player.isPlaying
    val isSeekable: Boolean get() = !released && player.isSeekable
    val positionMs: Long get() = if (released) 0L else player.time.coerceAtLeast(0L)
    /** 0 when libVLC does not know the length (live, and some progressive containers). */
    val lengthMs: Long get() = if (released) 0L else player.length.coerceAtLeast(0L)

    fun seekTo(positionMs: Long) {
        if (released) return
        player.time = positionMs.coerceAtLeast(0L)
    }

    fun setFill(fill: Boolean) {
        if (released) return
        player.setVideoScale(
            // FIT_SCREEN fills the screen by cropping (Classic's "Crop/Fill"); FILL would stretch.
            if (fill) MediaPlayer.ScaleType.SURFACE_FIT_SCREEN else MediaPlayer.ScaleType.SURFACE_BEST_FIT
        )
    }

    /** 0–100 (audio focus ducking). */
    fun setVolume(percent: Int) {
        if (released) return
        player.volume = percent.coerceIn(0, 100)
    }

    // ── Tracks ──────────────────────────────────────────────────────────────────────────────

    data class Track(val id: Int, val name: String)

    fun audioTracks(): List<Track> = if (released) emptyList() else
        player.audioTracks?.map { Track(it.id, it.name.orEmpty()) }.orEmpty()

    fun subtitleTracks(): List<Track> = if (released) emptyList() else
        player.spuTracks?.map { Track(it.id, it.name.orEmpty()) }.orEmpty()

    val selectedAudioTrackId: Int get() = if (released) -1 else player.audioTrack
    val selectedSubtitleTrackId: Int get() = if (released) -1 else player.spuTrack

    fun selectAudioTrack(id: Int): Boolean = !released && player.setAudioTrack(id)
    /** -1 turns subtitles off. */
    fun selectSubtitleTrack(id: Int): Boolean = !released && player.setSpuTrack(id)

    val hasVideoTrack: Boolean get() = !released && player.videoTracksCount > 0

    /** Width x height, codec and frame rate of the playing video track, or null before it exists. */
    fun videoInfo(): IMedia.VideoTrack? = if (released) null else try {
        player.currentVideoTrack
    } catch (_: Exception) { null }

    /** Codec / channels / rate of each audio track libVLC has demuxed so far. */
    fun describeAudioTracks(): String {
        val media = currentMedia ?: return "none"
        return try {
            (0 until media.trackCount).mapNotNull { media.getTrack(it) as? IMedia.AudioTrack }
                .joinToString(" | ") { "${it.codec} ${it.channels}ch ${it.rate}Hz ${it.language ?: ""}".trim() }
                .ifEmpty { "none" }
        } catch (e: Exception) { "unknown($e)" }
    }

    /** Counters for the watchdog and Stream Info. Null when nothing is open. */
    fun stats(): IMedia.Stats? = try { currentMedia?.stats } catch (_: Exception) { null }

    /**
     * The first video track as the demuxer describes it (size is known before any frame is
     * decoded for MKV / MP4; a TS stream may report 0x0 until the decoder starts).
     */
    fun demuxedVideoTrack(): IMedia.VideoTrack? {
        val media = currentMedia ?: return null
        return try {
            (0 until media.trackCount).firstNotNullOfOrNull { media.getTrack(it) as? IMedia.VideoTrack }
        } catch (_: Exception) { null }
    }

    /**
     * Language code per subtitle track id, from the demuxer ("eng", "en", "fre"…, or null).
     * libVLC 3 uses the elementary-stream id for both lists, so the keys match [subtitleTracks].
     */
    fun subtitleLanguages(): Map<Int, String?> {
        val media = currentMedia ?: return emptyMap()
        return try {
            (0 until media.trackCount).mapNotNull { media.getTrack(it) }
                .filter { it.type == IMedia.Track.Type.Text }
                .associate { it.id to it.language }
        } catch (_: Exception) { emptyMap() }
    }

    /** True once libVLC has listed at least one elementary stream (so "no audio" means no audio). */
    val hasAnyTrack: Boolean get() = try { (currentMedia?.trackCount ?: 0) > 0 } catch (_: Exception) { false }

    val audioTrackCount: Int get() = if (released) 0 else try { player.audioTracksCount } catch (_: Exception) { 0 }

    // ── Release ─────────────────────────────────────────────────────────────────────────────

    /** stop → detachViews → release player → release LibVLC. Returns the stop latency in ms. */
    fun release(): Long {
        if (released) return 0L
        val stopMs = stop()
        released = true
        listener = null
        mainHandler.removeCallbacksAndMessages(null)
        try { player.setEventListener(null) } catch (_: Exception) {}
        try { if (viewsAttached) player.detachViews() } catch (_: Exception) {}
        viewsAttached = false
        try { player.release() } catch (_: Exception) {}
        try { libVlc.release() } catch (_: Exception) {}
        return stopMs
    }

    // ── Events ──────────────────────────────────────────────────────────────────────────────

    /**
     * libVLC forbids calling back into the player from inside its own event callback (stop()
     * there deadlocks), so every event is re-posted and handled on a clean main-thread stack.
     */
    private fun dispatch(event: MediaPlayer.Event) {
        val type = event.type
        val buffering = if (type == MediaPlayer.Event.Buffering) event.buffering else 0f
        val vouts = if (type == MediaPlayer.Event.Vout) event.voutCount else 0
        val length = if (type == MediaPlayer.Event.LengthChanged) event.lengthChanged else 0L
        val gen = generation
        mainHandler.post {
            if (released || gen != generation) return@post
            val l = listener ?: return@post
            when (type) {
                MediaPlayer.Event.Opening -> l.onOpening()
                MediaPlayer.Event.Buffering -> l.onBuffering(buffering)
                MediaPlayer.Event.Playing -> l.onPlaying()
                MediaPlayer.Event.Paused -> l.onPaused()
                MediaPlayer.Event.Stopped -> l.onStopped()
                MediaPlayer.Event.EndReached -> l.onEnded()
                MediaPlayer.Event.EncounteredError -> l.onError()
                MediaPlayer.Event.Vout -> if (vouts > 0) l.onFirstFrame()
                MediaPlayer.Event.LengthChanged -> l.onLengthChanged(length)
                MediaPlayer.Event.ESAdded,
                MediaPlayer.Event.ESDeleted,
                MediaPlayer.Event.ESSelected -> l.onTracksChanged()
            }
        }
    }

    companion object {
        const val TAG = "OOUSTREAM_VLC"
        private const val AUDIO_DEVICE_STEREO = "stereo"
        // The values the v3.6.x integration ran with; M0 on .84 measured live first frame 1.7s and
        // no stall in 5 min of a 16–30 Mbps episode with them.
        private const val LIVE_CACHING_MS = 1500
        private const val VOD_CACHING_MS = 1500

        val libVlcVersion: String get() = try { LibVLC.version() } catch (_: Throwable) { "unknown" }

        private fun buildInstanceOptions(verbose: Boolean): ArrayList<String> = arrayListOf(
            "--http-reconnect",
            // English audio first, like the Classic player's track selector.
            "--audio-language=eng,en",
            if (verbose) "-vv" else "--quiet",
        )
    }
}
