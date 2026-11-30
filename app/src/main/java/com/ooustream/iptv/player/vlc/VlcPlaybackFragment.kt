package com.ooustream.iptv.player.vlc

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import coil.load
import com.ooustream.iptv.BuildConfig
import com.ooustream.iptv.KeyEventHandler
import com.ooustream.iptv.R
import com.ooustream.iptv.common.AdaptiveImageLoader
import com.ooustream.iptv.common.DeviceTierDetector
import com.ooustream.iptv.common.DeviceUtils
import com.ooustream.iptv.common.MediaTitleFormatter
import com.ooustream.iptv.common.NetworkMonitor
import com.ooustream.iptv.common.PosterUrlRewriter
import com.ooustream.iptv.common.RemoteHintOverlay
import com.ooustream.iptv.common.StreamDiagnosticLogger
import com.ooustream.iptv.common.VideoDecoderCapability
import com.ooustream.iptv.data.model.ContentType
import com.ooustream.iptv.data.model.EpgProgram
import com.ooustream.iptv.data.model.LiveStream
import com.ooustream.iptv.data.repository.EpgCacheRepository
import com.ooustream.iptv.epg.SmartEpgFiller
import com.ooustream.iptv.player.AspectRatioOverlay
import com.ooustream.iptv.player.AudioOnlyOverlay
import com.ooustream.iptv.player.AudioStatusOverlay
import com.ooustream.iptv.player.BingeCountdownOverlay
import com.ooustream.iptv.player.ChannelBannerOverlay
import com.ooustream.iptv.player.ChannelListHolder
import com.ooustream.iptv.player.ChannelZapOverlay
import com.ooustream.iptv.player.ChapterManager
import com.ooustream.iptv.player.ExternalPlayerLauncher
import com.ooustream.iptv.player.NextEpisodeResult
import com.ooustream.iptv.player.OoustreamPlaybackFragment
import com.ooustream.iptv.player.PlayerControlsBar
import com.ooustream.iptv.player.PlayerControlsManager
import com.ooustream.iptv.player.PlayerEnginePrefs
import com.ooustream.iptv.player.PlayerLauncher
import com.ooustream.iptv.player.PlayerViewModel
import com.ooustream.iptv.player.SeekFeedbackOverlay
import com.ooustream.iptv.player.SeriesCompleteOverlay
import com.ooustream.iptv.player.SlowConnectionTipOverlay
import com.ooustream.iptv.player.StreamErrorProbe
import com.ooustream.iptv.player.SubtitlePreferences
import com.ooustream.iptv.player.TrackPickerOverlay
import com.ooustream.iptv.player.WatchNextOverlay
import com.ooustream.iptv.recommendation.WatchSessionLogger
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.videolan.libvlc.util.VLCVideoLayout
import javax.inject.Inject

/**
 * Fullscreen player on libVLC: the default engine since v5.3.0 (the ExoPlayer player stays as
 * "Classic", see [PlayerEnginePrefs]). A plain Fragment: the view tree is built in code (so no
 * `-television` resource qualifier can split Fire TV from the Ooustick), keys arrive through
 * [KeyEventHandler] before any view sees them, and everything that is not the engine is the
 * Classic player's own engine-neutral parts: [PlayerControlsBar], [PlayerViewModel] (progress,
 * next episode, Watch Next), [ChannelListHolder] and the overlays.
 *
 * Classic behaviours kept on purpose, each from a past bug (see CLAUDE.md):
 *  - One stream connection at a time: every open goes through [VlcEngine.play], which stops the
 *    previous input first; the error probe runs only after the player has stopped; nothing
 *    pre-buffers the next episode.
 *  - The view model's identity follows the player on every zap / episode change (v5.0.1).
 *  - Progress saves go through [PlayerViewModel], which snapshots identity at call time, and
 *    only from a settled player (watch-audit P0).
 *  - A 4K title the stick cannot decode is refused up front ([VideoDecoderCapability]).
 *
 * Not in this release: gapless episode change, last-frame hold between channels, caption
 * styling, MediaSession, phone gestures (phones always get Classic).
 */
@AndroidEntryPoint
class VlcPlaybackFragment : Fragment(), KeyEventHandler {

    private val viewModel: PlayerViewModel by viewModels()

    @Inject lateinit var streamDiagnosticLogger: StreamDiagnosticLogger
    @Inject lateinit var epgCacheRepository: EpgCacheRepository
    @Inject lateinit var smartEpgFiller: SmartEpgFiller
    @Inject lateinit var watchSessionLogger: WatchSessionLogger
    @Inject lateinit var subtitlePreferences: SubtitlePreferences
    @Inject lateinit var networkMonitor: NetworkMonitor
    @Inject lateinit var okHttpClient: OkHttpClient
    @Inject lateinit var adaptiveImageLoader: AdaptiveImageLoader

    private var engine: VlcEngine? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    // ── Views ───────────────────────────────────────────────────────────────────────────────
    private var root: FrameLayout? = null
    private var videoLayout: VLCVideoLayout? = null
    private var backdrop: FrameLayout? = null
    private var backdropArt: ImageView? = null
    private var backdropLabel: TextView? = null
    private var backdropScrim: View? = null
    private var controlsBar: PlayerControlsBar? = null
    private var controlsManager: PlayerControlsManager? = null
    private var zapOverlay: ChannelZapOverlay? = null
    private var channelBanner: ChannelBannerOverlay? = null
    private var bingeOverlay: BingeCountdownOverlay? = null
    private var seriesCompleteOverlay: SeriesCompleteOverlay? = null
    private var watchNextOverlay: WatchNextOverlay? = null
    private var seekFeedback: SeekFeedbackOverlay? = null
    private var aspectHud: AspectRatioOverlay? = null
    private var audioOnlyOverlay: AudioOnlyOverlay? = null
    private var audioStatusOverlay: AudioStatusOverlay? = null
    private var slowTipOverlay: SlowConnectionTipOverlay? = null
    private var trackPicker: TrackPickerOverlay? = null
    private var hintsOverlay: RemoteHintOverlay? = null
    private var statsHud: TextView? = null
    private var focusedBeforeTrackPicker: View? = null

    // ── Per-open state (reset by openStream) ────────────────────────────────────────────────
    private var firstFrameShown = false
    private var cacheFilledSinceOpen = false
    private var buffering = false
    private var subtitlePrefApplied = false
    private var noAudioChecked = false
    private var sizeChecked = false
    private var openedAtMs = 0L
    /** Where the current open started (resume point, seek-after-end, retry position). */
    private var openStartMs = 0L
    /** Target of a seek that has not produced playback yet; -1 = none. */
    private var seekTargetPendingMs = -1L

    // ── Session state ───────────────────────────────────────────────────────────────────────
    private var userPaused = false
    private var recovering = false
    private var errorShowing = false
    private var retryCount = 0
    private var retryJob: Job? = null
    private var tickJob: Job? = null
    private var tracksJob: Job? = null
    private var tuneJob: Job? = null
    private var backdropJob: Job? = null
    private var startedOnce = false
    /** Survives view re-creation (back from a Watch Next pick): one play-start per title. */
    private var playStartRecorded = false
    private var stoppedInBackground = false
    private var positionAtStopMs = 0L
    private var fill = false
    private var lastKnownPositionMs = 0L
    private var lastKnownLengthMs = 0L
    private var lastSavedPositionMs = 0L
    private var rebuffers = 0

    private lateinit var watchdog: VlcWatchdog
    private val chapterManager = ChapterManager()

    // Live
    private var currentEpg: List<EpgProgram> = emptyList()
    private var lastEpgRefreshMs = 0L
    private var liveEndedAtMs = 0L

    // Seeking
    private var pendingSeekTargetMs = -1L
    private var pendingSeekJob: Job? = null
    private var lastSeekAtMs = 0L

    // Series / end of title
    private var bingeShown = false
    private var bingeCancelled = false
    private var pendingNext: NextEpisodeResult? = null
    private var endHandled = false

    // Slow-connection tip (Classic's v5.2.4 / v5.2.6 rules)
    private var slowTipStreamUrl: String? = null
    private var slowTipShown = false
    private var lastSlowTipAtMs = 0L
    private val slowTipRebuffersMs = ArrayDeque<Long>()
    private var slowTipRebufferJob: Job? = null
    private var slowTipWaitJob: Job? = null

    // Stats
    private var lastReadBytes = 0L
    private var lastStatsAtMs = 0L
    private var lastKbps = 0L

    // Platform
    private var audioFocusRequest: AudioFocusRequest? = null
    private var pausedForFocus = false
    private var wifiLock: WifiManager.WifiLock? = null

    /** Keys whose ACTION_DOWN we consumed: the matching ACTION_UP must not leak. */
    private val consumedDown = HashSet<Int>()

    private val isLive get() = viewModel.contentType == ContentType.LIVE

    // ═════════════════════════════════════════════════════════════════════════════════════════
    // Lifecycle
    // ═════════════════════════════════════════════════════════════════════════════════════════

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let {
            viewModel.streamUrl = it.getString("stream_url", "")
            viewModel.contentType = ContentType.valueOf(it.getString("content_type", "LIVE"))
            viewModel.streamId = it.getString("stream_id", "")
            viewModel.streamName = it.getString("stream_name", "")
            viewModel.streamIcon = it.getString("stream_icon", "")
            viewModel.seriesName = it.getString("series_name", "")
            viewModel.seriesId = it.getInt("series_id", 0)
            viewModel.seasonNum = it.getInt("season_num", 0)
            viewModel.episodeNum = it.getInt("episode_num", 0)
            viewModel.isCatchUp = it.getBoolean("catch_up", false)
        }
        if (!isLive) {
            viewModel.streamName = MediaTitleFormatter.cleanDisplayTitle(
                viewModel.streamName, isSeries = viewModel.contentType == ContentType.SERIES,
                seasonNum = viewModel.seasonNum, episodeNum = viewModel.episodeNum
            )
        } else {
            // consume() clears the holder: exactly one player fragment may be built per launch.
            val (channels, idx) = ChannelListHolder.consume()
            if (channels.isNotEmpty()) viewModel.setChannels(channels, idx)
        }
        watchdog = VlcWatchdog(
            supplyStallMs = if (isLive) STALL_TIMEOUT_LIVE_MS else STALL_TIMEOUT_VOD_MS,
            // The silent-connection rule is for files only. A live channel arrives in bursts with
            // 8s+ of no bytes between them while the picture plays on (FOX 5 on .82, 2026-11-30:
            // the rule reconnected a healthy channel every 15-35s until the error dialog).
            silentReconnectMs = if (isLive) VlcWatchdog.SILENT_NEVER else VlcWatchdog.SILENT_RECONNECT_MS,
        )
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val ctx = requireContext()
        val r = FrameLayout(ctx).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(MATCH, MATCH)
        }
        root = r
        videoLayout = VLCVideoLayout(ctx).also { r.addView(it, full()) }

        // Order = drawing order. The audio-only screen stands in for the picture, so it sits
        // directly above the video and under everything else (as in Classic).
        audioOnlyOverlay = AudioOnlyOverlay(ctx).also { r.addView(it, full()) }
        buildBackdrop(r)
        channelBanner = if (isLive) ChannelBannerOverlay(ctx).also { r.addView(it, full()) } else null
        zapOverlay = ChannelZapOverlay(ctx).also { r.addView(it, full()) }
        seekFeedback = SeekFeedbackOverlay(ctx).also { r.addView(it, full()) }
        aspectHud = AspectRatioOverlay(ctx).also { r.addView(it, full()) }
        audioStatusOverlay = AudioStatusOverlay(ctx).also { r.addView(it, full()) }
        slowTipOverlay = SlowConnectionTipOverlay(ctx).also { r.addView(it, full()) }
        if (viewModel.contentType == ContentType.SERIES) {
            bingeOverlay = BingeCountdownOverlay(ctx).also { r.addView(it, full()) }
            seriesCompleteOverlay = SeriesCompleteOverlay(ctx).also { r.addView(it, full()) }
        }
        if (viewModel.contentType == ContentType.VOD && !viewModel.isCatchUp) {
            watchNextOverlay = WatchNextOverlay(ctx).also { r.addView(it, full()) }
        }
        hintsOverlay = RemoteHintOverlay(ctx).also { r.addView(it, full()) }
        controlsBar = PlayerControlsBar(ctx).also { r.addView(it, full()); it.visibility = View.GONE }
        trackPicker = TrackPickerOverlay(ctx).also { r.addView(it, full()) }
        statsHud = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0xB0000000.toInt())
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setPadding(24, 16, 24, 16)
            visibility = View.GONE
        }
        r.addView(statsHud, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply {
            topMargin = 32; leftMargin = 32
        })
        return r
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val verbose = arguments?.getBoolean(ARG_VERBOSE, false) == true
        val eng = VlcEngine(requireContext(), verbose).also { engine = it }
        eng.listener = engineListener
        videoLayout?.let { eng.attach(it) }

        wireControls()
        wireOverlays()
        adaptiveImageLoader.trimForPlayback()
        if (!playStartRecorded) {
            playStartRecorded = true
            viewModel.recordPlayStart()
        }
        if (isLive) currentChannel()?.let { watchSessionLogger.onChannelStarted(it, null) }

        val decision = PlayerEnginePrefs.resolve(requireContext())
        log("ENGINE", "engine=vlc reason=${decision.reason} libvlc=${VlcEngine.libVlcVersion} " +
            "type=${viewModel.contentType} id=${viewModel.streamId} catchUp=${viewModel.isCatchUp} " +
            "${DeviceTierDetector.describe(requireContext())}")
        streamDiagnosticLogger.logStreamStart(
            channelName = viewModel.streamName, url = viewModel.streamUrl, codec = null,
            resolution = null, protocol = if (viewModel.streamUrl.contains(".m3u8", true)) "HLS" else "HTTP"
        )

        hintsOverlay?.showHints(
            getString(when (viewModel.contentType) {
                ContentType.LIVE -> R.string.hint_player_live
                ContentType.SERIES -> R.string.hint_player_series
                ContentType.VOD -> R.string.hint_player_vod
            }), 5000
        )

        viewLifecycleOwner.lifecycleScope.launch {
            val args = arguments
            val handedOver = args?.getLong("start_position_ms", -1L) ?: -1L
            val startMs = when {
                isLive || viewModel.isCatchUp -> 0L
                handedOver >= 0 -> handedOver
                args?.getBoolean("force_start_from_beginning", false) == true -> 0L
                else -> viewModel.getResumePositionSync()
            }
            viewModel.hasResumed = startMs > 0
            if (startMs > 0) {
                Toast.makeText(requireContext(), "Resuming from ${formatTime(startMs)}", Toast.LENGTH_SHORT).show()
            }
            openStream(startMs, "start")
            startedOnce = true
        }
        if (isLive) {
            viewLifecycleOwner.lifecycleScope.launch { delay(500); refreshLiveInfo(showBanner = true) }
        }
        startTick()
        watchNetwork()
        requestAudioFocus()
    }

    override fun onStart() {
        super.onStart()
        if (stoppedInBackground && startedOnce && !errorShowing) {
            stoppedInBackground = false
            openStream(positionAtStopMs, "foreground")
        }
    }

    override fun onPause() {
        super.onPause()
        if (isLive) watchSessionLogger.onPlayerExit()
        writeLastPlayed()
        commitPendingSeek()
        checkpointProgress()
    }

    override fun onStop() {
        super.onStop()
        // Never keep a stream connection open while off screen (Home button, screensaver).
        val eng = engine ?: return
        if (activity?.isChangingConfigurations == true) return
        positionAtStopMs = if (isLive) 0L else eng.positionMs.takeIf { it > 0 } ?: lastKnownPositionMs
        retryJob?.cancel()
        val ms = eng.stop()
        stoppedInBackground = true
        setPlayingFlags(false)
        log("STOPPED_IN_BACKGROUND", "stopMs=$ms pos=$positionAtStopMs")
    }

    /**
     * Where Live TV lands when this player closes. Written on every tune and on pause, not only
     * in onDestroyView: on a back press the Live TV screen's view can be created (and read this)
     * before this fragment's view is destroyed.
     */
    private fun writeLastPlayed() {
        if (!isLive) return
        ChannelListHolder.lastPlayedIndex = viewModel.currentChannelIndex.value
        ChannelListHolder.lastPlayedChannel = currentChannel()
        ChannelListHolder.lastPlayedStreamId = viewModel.streamId.toIntOrNull() ?: -1
    }

    override fun onDestroyView() {
        writeLastPlayed()
        listOf(tickJob, retryJob, tracksJob, tuneJob, backdropJob, pendingSeekJob,
            slowTipRebufferJob, slowTipWaitJob).forEach { it?.cancel() }
        mainHandler.removeCallbacksAndMessages(null)
        controlsManager?.destroy()
        controlsBar?.cleanup()
        zapOverlay?.dismiss()
        channelBanner?.dismiss()
        bingeOverlay?.dismiss()
        seriesCompleteOverlay?.dismiss()
        watchNextOverlay?.dismiss()
        seekFeedback?.dismiss()
        aspectHud?.dismiss()
        audioOnlyOverlay?.dismiss()
        audioStatusOverlay?.dismiss()
        slowTipOverlay?.dismiss()
        trackPicker?.dismiss()
        hintsOverlay?.dismiss()
        val stopMs = engine?.release() ?: 0L
        log("RELEASED", "stopMs=$stopMs rebuffers=$rebuffers retries=$retryCount")
        engine = null
        abandonAudioFocus()
        setPlayingFlags(false)
        context?.let { PlayerEnginePrefs.noteVlcCleanExit(it) }
        // The fragment instance can come back (back stack); onViewCreated opens the stream then,
        // so onStart must not open it a second time.
        startedOnce = false
        stoppedInBackground = false
        root = null; videoLayout = null; backdrop = null; backdropArt = null; backdropLabel = null; backdropScrim = null
        controlsBar = null; controlsManager = null; zapOverlay = null; channelBanner = null
        bingeOverlay = null; seriesCompleteOverlay = null; watchNextOverlay = null; seekFeedback = null
        aspectHud = null; audioOnlyOverlay = null; audioStatusOverlay = null; slowTipOverlay = null
        trackPicker = null; hintsOverlay = null; statsHud = null; focusedBeforeTrackPicker = null
        super.onDestroyView()
    }

    // ═════════════════════════════════════════════════════════════════════════════════════════
    // Opening a stream
    // ═════════════════════════════════════════════════════════════════════════════════════════

    /** The ONE way a stream is (re)opened: start, zap, next episode, retry, foreground, network. */
    private fun openStream(startMs: Long, reason: String) {
        val eng = engine ?: return
        firstFrameShown = false
        cacheFilledSinceOpen = false
        buffering = true
        subtitlePrefApplied = false
        noAudioChecked = false
        sizeChecked = false
        endHandled = false
        recovering = false
        userPaused = false
        openedAtMs = SystemClock.elapsedRealtime()
        openStartMs = startMs
        seekTargetPendingMs = -1L
        lastReadBytes = 0L
        lastStatsAtMs = openedAtMs
        // A retry, a foreground return or a network return keeps the learned bitrate.
        watchdog.reset(newTitle = reason == "start" || reason == "zap" || reason == "next_episode")
        audioStatusOverlay?.dismiss()
        syncSlowTipStream()
        showBackdrop(immediate = true)
        eng.play(viewModel.streamUrl, live = isLive, startPositionMs = startMs)
        armSlowTipWait()
        log("PLAY", "reason=$reason type=${viewModel.contentType} startMs=$startMs name=${viewModel.streamName} " +
            "retry=$retryCount")
    }

    // ═════════════════════════════════════════════════════════════════════════════════════════
    // Engine events
    // ═════════════════════════════════════════════════════════════════════════════════════════

    private val engineListener = object : VlcEngine.Listener {
        override fun onBuffering(percent: Float) {
            if (percent >= 100f) {
                cacheFilledSinceOpen = true
                if (buffering) {
                    buffering = false
                    slowTipRebufferJob?.cancel()
                    if (firstFrameShown || engine?.hasVideoTrack == false) showBackdrop(false)
                }
                return
            }
            // libVLC can show its first picture before the initial cache fill reaches 100%, and
            // keeps reporting that fill afterwards: only a drop after a full cache is a rebuffer.
            if (!buffering && firstFrameShown && cacheFilledSinceOpen && !userPaused) {
                buffering = true
                rebuffers++
                showBackdrop(immediate = false, overPicture = true)
                noteRebufferForSlowTip()
            }
        }

        override fun onPlaying() {
            controlsBar?.updatePlayPauseIcon(true)
            setPlayingFlags(true)
            if (!firstFrameShown) log("PLAYING", "t=${sincePlay()}ms")
        }

        override fun onPaused() {
            controlsBar?.updatePlayPauseIcon(false)
            setPlayingFlags(false)
        }

        override fun onFirstFrame() {
            if (firstFrameShown) return
            firstFrameShown = true
            buffering = false
            slowTipWaitJob?.cancel()
            showBackdrop(false)
            val v = engine?.videoInfo()
            log("FIRST_FRAME", "t=${sincePlay()}ms video=${v?.originalCodec}/${v?.codec} p${v?.profile} ${v?.width}x${v?.height} " +
                "fps=${fps(v?.frameRateNum, v?.frameRateDen)} length=${engine?.lengthMs}ms")
            controlsBar?.setQualityBadge(v?.height)
            checkVideoSize()
            scheduleTrackReview()
        }

        override fun onLengthChanged(lengthMs: Long) {
            if (lengthMs > 0) lastKnownLengthMs = lengthMs
        }

        override fun onTracksChanged() = scheduleTrackReview()

        override fun onEnded() = handleEnded()

        override fun onError() {
            log("ERROR", "t=${sincePlay()}ms pos=${engine?.positionMs} firstFrame=$firstFrameShown")
            recover("vlc_error", probeFirst = true)
        }
    }

    /** Track lists settle over a second or two after opening; act once they stop changing. */
    private fun scheduleTrackReview() {
        tracksJob?.cancel()
        tracksJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(TRACK_SETTLE_MS)
            reviewTracks()
        }
    }

    private fun reviewTracks() {
        val eng = engine ?: return
        if (!eng.hasAnyTrack) return
        val hasVideo = eng.hasVideoTrack
        val audioCount = eng.audioTrackCount
        // Radio channels have no video track: no first frame will ever come.
        if (!hasVideo && audioCount > 0) {
            if (audioOnlyOverlay?.isShowing != true) {
                audioOnlyOverlay?.show(viewModel.streamName)
                log("AUDIO_ONLY", "reason=no_video_track tracks=[${eng.describeAudioTracks()}]")
            }
            buffering = false
            showBackdrop(false)
        } else if (hasVideo) {
            audioOnlyOverlay?.dismiss()
        }
        if (!noAudioChecked && (firstFrameShown || !hasVideo)) {
            noAudioChecked = true
            if (audioCount == 0 && hasVideo) {
                audioStatusOverlay?.showNoAudio()
                log("NO_AUDIO_TRACK", "")
            }
        }
        if (!subtitlePrefApplied) {
            subtitlePrefApplied = true
            applySubtitlePreference()
        }
        if (!sizeChecked) checkVideoSize()
        log("TRACKS", "audio=[${eng.describeAudioTracks()}] audioSel=${eng.selectedAudioTrackId} " +
            "subs=${eng.subtitleTracks().count { it.id >= 0 }} subSel=${eng.selectedSubtitleTrackId} hasVideo=$hasVideo")
    }

    // ═════════════════════════════════════════════════════════════════════════════════════════
    // Recovery, end of stream, errors
    // ═════════════════════════════════════════════════════════════════════════════════════════

    private fun maxRetries(): Int = when (viewModel.contentType) {
        ContentType.LIVE -> MAX_RETRIES_LIVE
        ContentType.SERIES -> MAX_RETRIES_SERIES
        ContentType.VOD -> MAX_RETRIES_VOD
    }

    /**
     * Stop, wait, reopen where we were. [probeFirst]: ask the server why (after stopping) before
     * retrying, so a 404 / dead listing is answered at once instead of after the whole ladder.
     */
    private fun recover(reason: String, probeFirst: Boolean) {
        if (errorShowing || recovering) return
        val eng = engine ?: return
        recovering = true
        val pos = resumePointForRecovery()
        eng.stop()
        setPlayingFlags(false)
        showBackdrop(immediate = true, label = getString(R.string.reconnecting).takeIf { firstFrameShown })
        retryJob?.cancel()
        retryJob = viewLifecycleOwner.lifecycleScope.launch {
            if (probeFirst || retryCount >= maxRetries()) {
                val expl = probeExplanation()
                if (expl.permanent || retryCount >= maxRetries()) {
                    recovering = false
                    showError(expl.message, allowRetry = !expl.permanent, reason = reason)
                    return@launch
                }
            }
            val delayMs = RETRY_DELAYS_MS.getOrElse(retryCount) { 15_000L }
            retryCount++
            log("RETRY", "reason=$reason n=$retryCount/${maxRetries()} delayMs=$delayMs pos=$pos")
            delay(delayMs)
            openStream(pos, "retry_$reason")
        }
    }

    private fun resumePointForRecovery(): Long {
        if (isLive) return 0L
        // A seek that has not started playing yet: go where the viewer asked (it may be
        // backwards, so never max() it against the old position).
        if (seekTargetPendingMs >= 0) return seekTargetPendingMs
        val p = engine?.positionMs ?: 0L
        // Before libVLC reports a position (a slow start) the place to go back to is where this
        // open started, not 0: a resumed film must not restart from the beginning.
        return when {
            p > 0 -> p
            lastKnownPositionMs > 0 -> lastKnownPositionMs
            else -> openStartMs.coerceAtLeast(0L)
        }
    }

    private suspend fun probeExplanation(): StreamErrorProbe.Explanation {
        val url = viewModel.streamUrl
        val outcome = StreamErrorProbe.probe(okHttpClient, url)
        val ourHost = runCatching { android.net.Uri.parse(url).host }.getOrNull()
        val expl = StreamErrorProbe.explain(outcome, ourHost)
        log("PROBE", "outcome=$outcome permanent=${expl.permanent} ${expl.detail}")
        expl.event?.let { streamDiagnosticLogger.logAppEvent(it, "${expl.detail}, engine=vlc, name=${viewModel.streamName}") }
        return expl
    }

    private fun handleEnded() {
        val eng = engine ?: return
        if (isLive) {
            // Live streams never end: the server closed the connection. Re-open (Classic: 1s).
            log("LIVE_STREAM_ENDED", "channel=${viewModel.streamName} auto-retrying")
            streamDiagnosticLogger.logAppEvent("LIVE_STREAM_ENDED", "channel=${viewModel.streamName}, engine=vlc")
            liveEndedAtMs = SystemClock.elapsedRealtime()
            retryJob?.cancel()
            retryJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(1000)
                openStream(0L, "live_ended")
            }
            return
        }
        val length = eng.lengthMs.takeIf { it > 0 } ?: lastKnownLengthMs
        val pos = lastKnownPositionMs
        // A connection that drops mid-file can surface as "end": far from the real end, reopen.
        if (length > 0 && pos > 0 && length - pos > PREMATURE_END_MS) {
            log("PREMATURE_END", "pos=$pos length=$length")
            recover("premature_end", probeFirst = false)
            return
        }
        if (endHandled) return
        endHandled = true
        setPlayingFlags(false)
        if (length > 0) viewModel.saveProgress(length, length, 1.0f)
        viewModel.markCompleted()
        if (viewModel.contentType == ContentType.SERIES) {
            viewLifecycleOwner.lifecycleScope.launch { viewModel.advanceSeriesOnCompletion() }
        }
        when {
            viewModel.isCatchUp -> leave()
            viewModel.contentType == ContentType.VOD -> viewLifecycleOwner.lifecycleScope.launch {
                val suggestions = viewModel.getWatchNextSuggestions()
                if (suggestions.isNotEmpty()) watchNextOverlay?.show(suggestions) else leave()
            }
            // Series: the binge card advances ~5s before the end. Reaching the end means the
            // viewer cancelled it (or the card is still counting): leave unless the
            // Series Complete card is up, which has its own Replay / Exit.
            seriesCompleteOverlay?.isShowing == true -> {}
            bingeOverlay?.isShowing == true -> {
                bingeOverlay?.dismiss()
                pendingNext?.let { advanceTo(it) } ?: leave()
            }
            else -> leave()
        }
    }

    private fun showError(message: String, allowRetry: Boolean, reason: String, allowClassic: Boolean = true) {
        val act = activity ?: return
        if (errorShowing) return
        errorShowing = true
        retryJob?.cancel()
        engine?.stop()
        setPlayingFlags(false)
        showBackdrop(false)
        controlsManager?.hide()
        val pos = resumePointForRecovery()
        log("ERROR_DIALOG_SHOWN", "msg=$message retry=$allowRetry reason=$reason")
        streamDiagnosticLogger.logAppEvent("ERROR_DIALOG_SHOWN", "msg=$message, retry=$allowRetry, engine=vlc")
        try {
            val b = AlertDialog.Builder(act)
                .setTitle(R.string.error_stream)
                .setMessage(message)
                .setCancelable(false)
                .setNegativeButton(R.string.cancel) { _, _ -> errorShowing = false; leave() }
            if (allowRetry) b.setPositiveButton(R.string.retry) { _, _ ->
                errorShowing = false
                retryCount = 0
                openStream(pos, "user_retry")
            }
            if (allowClassic) b.setNeutralButton(R.string.play_with_classic_player) { _, _ ->
                errorShowing = false
                openInClassic(pos)
            }
            b.show()
        } catch (e: Exception) {
            Toast.makeText(act, message, Toast.LENGTH_LONG).show()
            leave()
        }
    }

    /** "Play with Classic player": this title only; the Settings choice is not touched. */
    private fun openInClassic(positionMs: Long) {
        val fm = activity?.supportFragmentManager ?: return
        if (fm.isStateSaved) return
        engine?.stop()
        if (isLive) {
            ChannelListHolder.channels = viewModel.channels.value
            ChannelListHolder.currentIndex = viewModel.currentChannelIndex.value
        }
        val classic = OoustreamPlaybackFragment.newInstance(
            streamUrl = viewModel.streamUrl,
            contentType = viewModel.contentType,
            streamId = viewModel.streamId,
            streamName = viewModel.streamName,
            streamIcon = viewModel.streamIcon,
            seriesId = viewModel.seriesId,
            seasonNum = viewModel.seasonNum,
            episodeNum = viewModel.episodeNum,
            seriesName = viewModel.seriesName,
            catchUp = viewModel.isCatchUp,
            startPositionMs = if (isLive || viewModel.isCatchUp) -1L else positionMs,
        )
        log("OPEN_IN_CLASSIC", "pos=$positionMs")
        fm.popBackStack()
        fm.beginTransaction().replace(R.id.main_container, classic).addToBackStack(null).commit()
    }

    private fun leave() {
        activity?.onBackPressedDispatcher?.onBackPressed()
    }

    /** A 4K title on a stick whose decoders can't do it: say so now, not after a slideshow. */
    private fun checkVideoSize() {
        if (sizeChecked) return
        val eng = engine ?: return
        val t = eng.demuxedVideoTrack() ?: eng.videoInfo() ?: return
        if (t.width <= 0 || t.height <= 0) return
        sizeChecked = true
        val mime = mimeForCodec(t.originalCodec) ?: mimeForCodec(t.codec) ?: return
        val fpsVal = if (t.frameRateDen > 0) t.frameRateNum.toFloat() / t.frameRateDen else 0f
        if (VideoDecoderCapability.canDecode(mime, t.width, t.height, fpsVal) != false) return
        val is4k = t.height >= 1440 || t.width >= 2560
        val tenBit = t.profile == 2 && mime == "video/hevc"
        streamDiagnosticLogger.logAppEvent("VIDEO_SIZE_UNSUPPORTED",
            "res=${t.width}x${t.height}, codec=${t.codec}, profile=${t.profile}, fps=$fpsVal, engine=vlc, " +
                DeviceTierDetector.describe(requireContext()))
        showError(
            when {
                is4k && tenBit -> "This is a 4K HDR (10-bit) title — this device can't decode it. Try a 1080p or HD version."
                is4k -> "This is a 4K title — this device can't decode it. Try a 1080p or HD version."
                else -> "This video is too high-resolution for this device. Try an HD version."
            },
            allowRetry = false, reason = "video_size", allowClassic = false
        )
    }

    // ═════════════════════════════════════════════════════════════════════════════════════════
    // Controls bar and overlays
    // ═════════════════════════════════════════════════════════════════════════════════════════

    private fun wireControls() {
        val bar = controlsBar ?: return
        val mgr = PlayerControlsManager(bar, viewModel.contentType).also { controlsManager = it }
        mgr.onVisibilityChanged = { visible -> if (visible) bar.requestFocusOnPlayPause() }
        bar.onScrimTap = { mgr.hide() }
        bar.onPlayPause = { togglePlayPause() }
        bar.onSeekBack = { requestSeek(-10_000) }
        bar.onSeekForward = { requestSeek(10_000) }
        bar.onDpadSeek = { delta -> requestSeek(delta) }
        bar.onRestart = { restartFromBeginning() }
        bar.onAspectRatio = {
            fill = !fill
            engine?.setFill(fill)
            aspectHud?.show(if (fill) "Crop/Fill" else "Fit")
        }
        bar.onStatsToggle = { toggleHud() }
        bar.onTracksClicked = { showTrackPicker() }
        bar.onCcToggle = { toggleCaptions() }
        bar.updateCcState(subtitlePreferences.subtitlesEnabled)
        bar.onExternalPlayer = { showExternalPlayerDialog() }
        bar.onPrevChannel = { zap(-1) }
        bar.onNextChannel = { zap(+1) }
        bar.onChannelList = { zapOverlay?.show(viewModel.channels.value, viewModel.currentChannelIndex.value) }
        bar.onPrevChapter = {
            val pos = chapterManager.prevChapterMs(currentPositionForSeek())
            seekNow(pos)
            bar.updateChapterIndicator(chapterManager.formatChapter(pos))
        }
        bar.onNextChapter = {
            chapterManager.nextChapterMs(currentPositionForSeek())?.let { pos ->
                seekNow(pos)
                bar.updateChapterIndicator(chapterManager.formatChapter(pos))
            }
        }
        when (viewModel.contentType) {
            ContentType.LIVE -> currentChannel()?.let { bar.bindLive(it, emptyList(), viewModel.currentChannelIndex.value) }
            ContentType.VOD -> bar.bindVod(viewModel.streamName, viewModel.streamIcon)
            ContentType.SERIES -> bar.bindSeries(viewModel.streamName, viewModel.streamIcon,
                viewModel.seasonNum, viewModel.episodeNum)
        }
    }

    private fun wireOverlays() {
        zapOverlay?.onChannelSelected = { channel -> tune(channel) }
        bingeOverlay?.onPlayNext = { pendingNext?.let { advanceTo(it) } ?: advanceToNextEpisode("binge_overlay") }
        bingeOverlay?.onCancel = { bingeCancelled = true; log("BINGE_CANCELLED", "") }
        seriesCompleteOverlay?.onReplay = { restartFromBeginning() }
        seriesCompleteOverlay?.onExit = { leave() }
        watchNextOverlay?.onMovieSelected = { item ->
            val fm = activity?.supportFragmentManager
            if (fm != null && !fm.isStateSaved) {
                // Free this stream's connection before the next player opens its own.
                engine?.stop()
                val next = PlayerLauncher.newInstance(
                    streamUrl = viewModel.buildVodStreamUrl(item.streamId, item.containerExtension ?: "mp4"),
                    contentType = ContentType.VOD,
                    streamId = item.streamId.toString(),
                    streamName = item.name,
                    streamIcon = item.icon ?: "",
                    allowFreshRestart = false,
                )
                fm.beginTransaction().replace(R.id.main_container, next).addToBackStack(null).commit()
            }
        }
        trackPicker?.onDismissed = {
            controlsManager?.resumeAutoHide()
            val target = focusedBeforeTrackPicker
            focusedBeforeTrackPicker = null
            if (target != null && target.isAttachedToWindow && target.isShown) target.requestFocus()
            else controlsBar?.requestFocusOnPlayPause()
        }
    }

    private fun currentChannel(): LiveStream? =
        viewModel.channels.value.getOrNull(viewModel.currentChannelIndex.value)

    private fun togglePlayPause() {
        val eng = engine ?: return
        if (eng.isPlaying) {
            eng.pause()
            userPaused = true
            checkpointProgress()
        } else {
            userPaused = false
            watchdog.reset()
            if (endHandled || !eng.hasAnyTrack && !buffering) openStream(lastKnownPositionMs, "resume_after_end")
            else eng.resume()
        }
        controlsBar?.updatePlayPauseIcon(!userPaused)
    }

    private fun restartFromBeginning() {
        val eng = engine ?: return
        seriesCompleteOverlay?.dismiss()
        if (endHandled) openStream(0L, "restart") else {
            eng.seekTo(0)
            if (!eng.isPlaying) { userPaused = false; eng.resume() }
            watchdog.reset()
            controlsBar?.updatePosition(0, eng.lengthMs)
        }
    }

    // ── Seeking: Classic's coalescer (one seek per burst of presses) ───────────────────────

    private fun currentPositionForSeek(): Long =
        if (pendingSeekTargetMs >= 0) pendingSeekTargetMs else engine?.positionMs ?: 0L

    private fun requestSeek(deltaMs: Long) {
        val eng = engine ?: return
        if (isLive) return
        val length = eng.lengthMs.takeIf { it > 0 } ?: lastKnownLengthMs
        var target = currentPositionForSeek() + deltaMs
        if (target < 0) target = 0
        if (length > 0 && target > length - 1000) target = (length - 1000).coerceAtLeast(0)
        pendingSeekTargetMs = target
        seekFeedback?.showSeek(deltaMs, target)
        controlsBar?.updatePosition(target, length)
        controlsManager?.resetAutoHideTimer()
        pendingSeekJob?.cancel()
        pendingSeekJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(SEEK_COALESCE_MS)
            commitPendingSeek()
        }
    }

    private fun commitPendingSeek() {
        pendingSeekJob?.cancel()
        pendingSeekJob = null
        val target = pendingSeekTargetMs
        pendingSeekTargetMs = -1L
        if (target >= 0) seekNow(target)
    }

    private fun seekNow(target: Long) {
        val eng = engine ?: return
        if (isLive) return
        lastSeekAtMs = SystemClock.elapsedRealtime()
        lastKnownPositionMs = target
        if (endHandled) { openStream(target, "seek_after_end"); return }
        eng.seekTo(target)
        seekTargetPendingMs = target
        watchdog.reset(afterSeek = true)
        controlsBar?.updatePosition(target, eng.lengthMs)
        controlsManager?.resetAutoHideTimer()
    }

    // ── Live: zap, tune, banner, EPG ────────────────────────────────────────────────────────

    private fun zap(direction: Int) {
        if (!isLive) return
        val channel = viewModel.switchChannel(direction) ?: return
        zapOverlay?.show(viewModel.channels.value, viewModel.currentChannelIndex.value)
        tuneJob?.cancel()
        tuneJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(ZAP_DEBOUNCE_MS)
            tune(channel)
        }
    }

    private fun tune(channel: LiveStream) {
        tuneJob?.cancel()
        if (trackPicker?.isShowing == true) trackPicker?.dismiss()
        retryJob?.cancel()
        retryCount = 0
        // Identity follows the player: anything that re-opens the stream later reads these.
        viewModel.streamUrl = viewModel.buildLiveUrl(channel)
        viewModel.streamId = channel.streamId.toString()
        viewModel.streamName = channel.name
        viewModel.streamIcon = channel.streamIcon ?: ""
        val channels = viewModel.channels.value
        val idx = channels.indexOf(channel)
        if (idx >= 0) viewModel.setChannels(channels, idx)
        watchSessionLogger.endCurrentSession()
        watchSessionLogger.onChannelStarted(channel, null)
        audioOnlyOverlay?.dismiss()
        controlsBar?.bindLive(channel, emptyList(), viewModel.currentChannelIndex.value)
        writeLastPlayed()
        log("CHANNEL_SWITCH", "to=${channel.name} id=${channel.streamId}")
        streamDiagnosticLogger.logAppEvent("CHANNEL_SWITCH", "to=${channel.name}, engine=vlc")
        openStream(0L, "zap")
        viewLifecycleOwner.lifecycleScope.launch { delay(500); refreshLiveInfo(showBanner = true) }
    }

    /** Current programme for the bar (and the banner): real EPG, else SmartEpgFiller's guess. */
    private suspend fun refreshLiveInfo(showBanner: Boolean, forceIfNoCurrent: Boolean = false) {
        val channel = currentChannel() ?: return
        val idx = viewModel.currentChannelIndex.value
        var epg = try { epgCacheRepository.getEpg(channel.streamId) } catch (_: Exception) { emptyList() }
        var current = currentProgramme(epg)
        if (current == null && forceIfNoCurrent) {
            epg = try { epgCacheRepository.forceRefresh(channel.streamId) } catch (_: Exception) { emptyList() }
            current = currentProgramme(epg)
        }
        if (currentChannel()?.streamId != channel.streamId) return   // zapped meanwhile
        currentEpg = epg
        lastEpgRefreshMs = System.currentTimeMillis()
        val inferred = if (current?.title == null) {
            smartEpgFiller.getSmartEpg(null, channel.streamId, channel.name, null)
        } else {
            smartEpgFiller.learnPattern(channel.streamId, channel.name, current.title!!)
            null
        }
        controlsBar?.bindLive(channel, epg, idx, inferred)
        if (showBanner) channelBanner?.show(channel, idx, epg, inferred)
    }

    private fun currentProgramme(epg: List<EpgProgram>): EpgProgram? {
        val now = System.currentTimeMillis() / 1000
        return epg.find { p ->
            val s = p.startTimestamp?.toLongOrNull() ?: return@find false
            val e = p.stopTimestamp?.toLongOrNull() ?: return@find false
            now in s..e
        }
    }

    // ── Series ──────────────────────────────────────────────────────────────────────────────

    private fun checkBinge(pos: Long, length: Long) {
        if (viewModel.contentType != ContentType.SERIES || bingeShown) return
        if (length <= 0 || pos <= 0 || length - pos >= BINGE_SHOW_BEFORE_END_MS) return
        bingeShown = true
        viewLifecycleOwner.lifecycleScope.launch {
            val next = viewModel.resolveNextEpisode()
            if (next != null) {
                pendingNext = next
                bingeOverlay?.show(
                    episodeNum = next.episodeNum,
                    episodeTitle = next.episodeTitle,
                    imageUrl = next.imageUrl,
                    newSeason = next.season.takeIf { it > 0 && viewModel.seasonNum > 0 && it != viewModel.seasonNum } ?: 0,
                    countdownSeconds = BINGE_COUNTDOWN_SECONDS
                )
            } else {
                seriesCompleteOverlay?.show(viewModel.streamName)
            }
        }
    }

    private fun advanceToNextEpisode(source: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            val next = pendingNext ?: viewModel.resolveNextEpisode()
            when {
                next != null -> advanceTo(next)
                source == "binge_overlay" -> seriesCompleteOverlay?.show(viewModel.streamName)
                else -> Toast.makeText(requireContext(), R.string.no_more_episodes, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Sequential (not gapless): the open stops the current episode first: one connection. */
    private fun advanceTo(next: NextEpisodeResult) {
        viewModel.markCompleted()   // snapshots the CURRENT episode's id before the swap below
        viewModel.streamUrl = next.url
        viewModel.streamId = next.episodeId
        viewModel.streamName = next.name
        viewModel.seasonNum = next.season
        viewModel.episodeNum = next.episodeNum
        pendingNext = null
        bingeShown = false
        bingeCancelled = false
        lastSavedPositionMs = 0L
        lastKnownPositionMs = 0L
        lastKnownLengthMs = 0L
        retryCount = 0
        bingeOverlay?.dismiss()
        seriesCompleteOverlay?.dismiss()
        controlsBar?.bindSeries(viewModel.streamName, viewModel.streamIcon, viewModel.seasonNum, viewModel.episodeNum)
        viewModel.recordPlayStart()
        log("NEXT_EPISODE", "s${next.season}e${next.episodeNum} id=${next.episodeId}")
        openStream(0L, "next_episode")
        context?.let { Toast.makeText(it, next.name, Toast.LENGTH_SHORT).show() }
    }

    // ── Progress ────────────────────────────────────────────────────────────────────────────

    /**
     * Classic's gated checkpoint: only from a settled player (picture up, playing or paused by
     * the viewer, not mid-recovery), never a glitchy collapse of a deep bookmark to ~0.
     */
    private fun checkpointProgress() {
        if (isLive) return
        val eng = engine ?: return
        if (!firstFrameShown && eng.hasVideoTrack) return
        if (recovering || errorShowing) return
        if (!eng.isPlaying && !userPaused) return
        val pos = eng.positionMs
        val length = eng.lengthMs
        if (length <= 0 || pos <= 0) return
        if (pos < 3_000 && lastSavedPositionMs > 30_000) return
        val pct = pos.toFloat() / length
        if (pct <= 0.05f) return
        lastSavedPositionMs = pos
        viewModel.saveProgress(pos, length, pct)
    }

    // ── Tracks and captions ─────────────────────────────────────────────────────────────────

    private fun showTrackPicker() {
        val eng = engine ?: return
        val picker = trackPicker ?: return
        controlsManager?.pauseAutoHide()
        focusedBeforeTrackPicker = view?.findFocus()
        val audioSel = eng.selectedAudioTrackId
        val subSel = eng.selectedSubtitleTrackId
        val audio = eng.audioTracks().filter { it.id >= 0 }.map {
            TrackPickerOverlay.TrackInfo(it.name.ifBlank { "Track ${it.id}" }, -1, -1, it.id == audioSel,
                C.TRACK_TYPE_AUDIO, customId = it.id)
        }
        val subs = listOf(TrackPickerOverlay.TrackInfo("Off", -1, -1, subSel < 0, C.TRACK_TYPE_TEXT, customId = -1)) +
            eng.subtitleTracks().filter { it.id >= 0 }.map {
                TrackPickerOverlay.TrackInfo(it.name.ifBlank { "Subtitle ${it.id}" }, -1, -1, it.id == subSel,
                    C.TRACK_TYPE_TEXT, customId = it.id)
            }
        picker.showCustom(
            audioTracks = audio,
            subtitleTracks = subs,
            onAudioSelect = { t ->
                val ok = engine?.selectAudioTrack(t.customId) == true
                log("AUDIO_PICKED", "id=${t.customId} name=${t.name} ok=$ok")
            },
            onSubtitleSelect = { t -> selectSubtitle(t.customId, t.name, fromUser = true) }
        )
    }

    private fun selectSubtitle(id: Int, name: String, fromUser: Boolean) {
        val eng = engine ?: return
        val ok = eng.selectSubtitleTrack(id)
        if (fromUser) {
            subtitlePreferences.subtitlesEnabled = id >= 0
            if (id >= 0) eng.subtitleLanguages()[id]?.takeIf { it.isNotBlank() }?.let {
                subtitlePreferences.preferredLanguage = it
            }
            controlsBar?.updateCcState(id >= 0)
        }
        log("SUBTITLE_PICKED", "id=$id name=$name ok=$ok user=$fromUser")
    }

    /** Off by default (Classic); when on, the preferred language, else the first track. */
    private fun applySubtitlePreference() {
        val eng = engine ?: return
        val subs = eng.subtitleTracks().filter { it.id >= 0 }
        if (!subtitlePreferences.subtitlesEnabled) {
            if (eng.selectedSubtitleTrackId >= 0) selectSubtitle(-1, "Off", fromUser = false)
            return
        }
        if (subs.isEmpty()) return
        val pick = preferredSubtitle(subs) ?: subs.first()
        if (pick.id != eng.selectedSubtitleTrackId) selectSubtitle(pick.id, pick.name, fromUser = false)
    }

    private fun preferredSubtitle(subs: List<VlcEngine.Track>): VlcEngine.Track? {
        val langs = engine?.subtitleLanguages().orEmpty()
        val pref = subtitlePreferences.preferredLanguage
        return subs.firstOrNull { LanguageMatch.matches(pref, langs[it.id], it.name) }
    }

    private fun toggleCaptions() {
        val eng = engine ?: return
        val subs = eng.subtitleTracks().filter { it.id >= 0 }
        val enable = eng.selectedSubtitleTrackId < 0
        if (enable && subs.isEmpty()) {
            controlsBar?.updateCcState(false)
            Toast.makeText(requireContext(), "No subtitles available for this content", Toast.LENGTH_SHORT).show()
        } else if (enable) {
            val pick = preferredSubtitle(subs) ?: subs.first()
            selectSubtitle(pick.id, pick.name, fromUser = true)
            Toast.makeText(requireContext(), "Subtitles On", Toast.LENGTH_SHORT).show()
        } else {
            selectSubtitle(-1, "Off", fromUser = true)
            Toast.makeText(requireContext(), "Subtitles Off", Toast.LENGTH_SHORT).show()
        }
        if (controlsManager?.isVisible != true) controlsManager?.show()
    }

    private fun showExternalPlayerDialog() {
        val ctx = context ?: return
        val players = ExternalPlayerLauncher.getAvailablePlayers(ctx)
        AlertDialog.Builder(ctx)
            .setTitle("Open in External Player")
            .setItems(players.map { it.displayName }.toTypedArray()) { _, which ->
                val chosen = players[which]
                val pos = engine?.positionMs ?: 0L
                engine?.pause()
                userPaused = true
                val launched = ExternalPlayerLauncher.launch(ctx, chosen, viewModel.streamUrl,
                    viewModel.streamName, positionMs = pos)
                if (!launched) {
                    Toast.makeText(ctx, "Could not launch ${chosen.displayName}", Toast.LENGTH_SHORT).show()
                    userPaused = false
                    engine?.resume()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ═════════════════════════════════════════════════════════════════════════════════════════
    // Loading backdrop (Classic's art + scrim + spinner)
    // ═════════════════════════════════════════════════════════════════════════════════════════

    private fun buildBackdrop(parent: FrameLayout) {
        val ctx = parent.context
        val container = FrameLayout(ctx).apply { setBackgroundColor(0xFF0A0A0A.toInt()); visibility = View.GONE }
        val art = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
        val scrim = View(ctx).apply { setBackgroundColor(0x99000000.toInt()) }
        val spinner = ProgressBar(ctx).apply { isIndeterminate = true }
        val label = TextView(ctx).apply {
            setTextColor(0xCCFFFFFF.toInt())
            textSize = 14f
            setShadowLayer(6f, 0f, 2f, 0xCC000000.toInt())
            visibility = View.GONE
        }
        container.addView(art, full())
        container.addView(scrim, full())
        container.addView(spinner, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        container.addView(label, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER).apply {
            topMargin = (72 * ctx.resources.displayMetrics.density).toInt()
        })
        parent.addView(container, full())
        backdrop = container
        backdropArt = art
        backdropScrim = scrim
        backdropLabel = label
    }

    /**
     * [immediate] for guaranteed-black moments (open, zap, retry); mid-play rebuffers wait
     * [SPINNER_DEBOUNCE_MS] so a short hitch never flashes it. A fail-safe hides it after
     * [BACKDROP_FAILSAFE_MS] even if no first-frame signal arrives.
     */
    private fun showBackdrop(
        show: Boolean = true, immediate: Boolean = false, label: String? = null,
        /** Keep the last picture visible: spinner only, no art, no dark background. */
        overPicture: Boolean = false,
    ) {
        backdropJob?.cancel()
        val ov = backdrop ?: return
        if (!show) {
            backdropJob = null
            if (ov.visibility == View.VISIBLE) {
                ov.animate().alpha(0f).setDuration(200).withEndAction { ov.visibility = View.GONE; ov.alpha = 1f }.start()
            }
            return
        }
        backdropJob = viewLifecycleOwner.lifecycleScope.launch {
            if (!immediate) delay(SPINNER_DEBOUNCE_MS)
            val art = backdropArt
            val url = viewModel.streamIcon
            ov.setBackgroundColor(if (overPicture) Color.TRANSPARENT else 0xFF0A0A0A.toInt())
            backdropScrim?.visibility = if (overPicture) View.GONE else View.VISIBLE
            if (art != null && overPicture) {
                art.visibility = View.GONE
            } else if (art != null) {
                if (url.isNotBlank()) { art.load(PosterUrlRewriter.rewriteBackdrop(url)) { crossfade(true) }; art.visibility = View.VISIBLE }
                else art.visibility = View.GONE
            }
            backdropLabel?.apply { text = label.orEmpty(); visibility = if (label.isNullOrBlank()) View.GONE else View.VISIBLE }
            ov.animate().cancel()
            ov.alpha = 1f
            ov.visibility = View.VISIBLE
            if (controlsManager?.isVisible == true) controlsBar?.bringToFront()
            delay(BACKDROP_FAILSAFE_MS)
            if (ov.visibility == View.VISIBLE) {
                ov.animate().alpha(0f).setDuration(200).withEndAction { ov.visibility = View.GONE; ov.alpha = 1f }.start()
            }
        }
    }

    // ═════════════════════════════════════════════════════════════════════════════════════════
    // Slow-connection tip
    // ═════════════════════════════════════════════════════════════════════════════════════════

    private fun syncSlowTipStream() {
        val url = viewModel.streamUrl
        if (url == slowTipStreamUrl) return
        slowTipStreamUrl = url
        slowTipShown = false
        slowTipRebufferJob?.cancel()
        slowTipRebuffersMs.clear()
    }

    /** One wait of [SLOW_TIP_LONG_WAIT_MS] (first load included) shows the tip. */
    private fun armSlowTipWait() {
        slowTipWaitJob?.cancel()
        slowTipWaitJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(SLOW_TIP_LONG_WAIT_MS)
            if (buffering && !userPaused && engine?.hasVideoTrack != false) showSlowTip("waitedMs=$SLOW_TIP_LONG_WAIT_MS")
        }
    }

    private fun noteRebufferForSlowTip() {
        syncSlowTipStream()
        if (slowTipShown) return
        val now = SystemClock.elapsedRealtime()
        // Not the viewer's connection: the reconnect after the server closed a live stream, and
        // the refill right after a seek.
        if (now - liveEndedAtMs < SLOW_TIP_RECONNECT_GRACE_MS) return
        if (now - lastSeekAtMs < SLOW_TIP_SEEK_GRACE_MS) return
        slowTipRebufferJob?.cancel()
        slowTipRebufferJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(SLOW_TIP_MIN_REBUFFER_MS)
            if (!buffering || userPaused) return@launch
            val at = SystemClock.elapsedRealtime()
            slowTipRebuffersMs.addLast(at)
            while (at - slowTipRebuffersMs.first() > SLOW_TIP_WINDOW_MS) slowTipRebuffersMs.removeFirst()
            if (slowTipRebuffersMs.size >= SLOW_TIP_REBUFFERS) showSlowTip("rebuffers=${slowTipRebuffersMs.size}")
        }
        armSlowTipWait()
    }

    private fun showSlowTip(reason: String) {
        val ctx = context ?: return
        if (slowTipShown || !DeviceUtils.isTV(ctx)) return
        val now = SystemClock.elapsedRealtime()
        if (lastSlowTipAtMs != 0L && now - lastSlowTipAtMs < SLOW_TIP_COOLDOWN_MS) return
        val rt = Runtime.getRuntime()
        val heapUsed = rt.totalMemory() - rt.freeMemory()
        if (heapUsed > rt.maxMemory() * SLOW_TIP_HEAP_SUPPRESS_FRACTION) {
            streamDiagnosticLogger.logAppEvent("SLOW_CONNECTION_TIP_SUPPRESSED",
                "reason=heap, used=${heapUsed shr 20}MB, max=${rt.maxMemory() shr 20}MB, $reason, engine=vlc")
            return
        }
        slowTipShown = true
        lastSlowTipAtMs = now
        streamDiagnosticLogger.logAppEvent("SLOW_CONNECTION_TIP",
            "$reason, type=${viewModel.contentType}, channel=${viewModel.streamName}, engine=vlc")
        slowTipOverlay?.let { it.bringToFront(); it.show() }
    }

    // ═════════════════════════════════════════════════════════════════════════════════════════
    // 1s tick: bar, EPG, chapters, progress, binge, watchdog, stats
    // ═════════════════════════════════════════════════════════════════════════════════════════

    private fun startTick() {
        tickJob?.cancel()
        tickJob = viewLifecycleOwner.lifecycleScope.launch {
            var n = 0
            while (isActive) {
                delay(1000)
                n++
                val eng = engine ?: continue
                // Stopped behind the screensaver / Home: nothing to update, and a STATS line every
                // 5s rolled the stick's log buffer past the evidence (2026-11-29, .82).
                if (stoppedInBackground) continue
                val bar = controlsBar
                val pos = eng.positionMs
                val length = eng.lengthMs
                if (pos > 0 && !recovering) lastKnownPositionMs = pos
                if (length > 0) lastKnownLengthMs = length
                if (isLive) {
                    val needsReload = bar?.updateLiveProgress(currentEpg) == true
                    if (needsReload || System.currentTimeMillis() - lastEpgRefreshMs > EPG_REFRESH_MS) {
                        lastEpgRefreshMs = System.currentTimeMillis()
                        launch { refreshLiveInfo(showBanner = false, forceIfNoCurrent = true) }
                    }
                } else if (pendingSeekTargetMs < 0) {
                    bar?.updatePosition(pos, length)
                    if (length > 0) {
                        chapterManager.generate(length)
                        bar?.updateChapterIndicator(chapterManager.formatChapter(pos))
                    }
                    checkBinge(pos, length)
                    if (n % 5 == 0) checkpointProgress()
                }
                runWatchdog(eng)
                val hudVisible = statsHud?.visibility == View.VISIBLE
                if (n % 5 == 0 || hudVisible) {
                    val line = statsLine(eng, advance = n % 5 == 0)
                    if (hudVisible) statsHud?.text = line.replace(" | ", "\n")
                    if (n % 5 == 0) Log.w(VlcEngine.TAG, "STATS $line")
                }
            }
        }
    }

    private fun runWatchdog(eng: VlcEngine) {
        if (recovering || errorShowing || endHandled || stoppedInBackground) return
        val s = eng.stats() ?: return
        val now = SystemClock.elapsedRealtime()
        val verdict = watchdog.check(VlcWatchdog.Sample(
            nowMs = now,
            readBytes = s.readBytes.toLong() and 0xFFFFFFFFL,
            positionMs = eng.positionMs,
            displayedPictures = s.displayedPictures.toLong(),
            playedAudioBuffers = s.playedAbuffers.toLong(),
            hasVideo = eng.hasVideoTrack || firstFrameShown,
            userPaused = userPaused || pendingSeekTargetMs >= 0,
            remainingMs = eng.lengthMs.takeIf { !isLive && it > 0 }
                ?.let { it - eng.positionMs } ?: Long.MAX_VALUE,
        ))
        val healthy = watchdog.healthySinceMs
        if (healthy > 0) seekTargetPendingMs = -1L
        if (retryCount > 0 && healthy > 0 && now - healthy > RETRY_RESET_HEALTHY_MS) {
            log("RECOVERED", "after retries=$retryCount")
            retryCount = 0
        }
        when (verdict) {
            VlcWatchdog.Verdict.SUPPLY_STALL -> {
                log("SOURCE_STALL", "pos=${eng.positionMs} read=${s.readBytes / 1024}KB shown=${s.displayedPictures} " +
                    "firstFrame=$firstFrameShown")
                streamDiagnosticLogger.logAppEvent("SOURCE_STALL", "engine=vlc, retry=$retryCount, channel=${viewModel.streamName}")
                recover("source_stall", probeFirst = !firstFrameShown)
            }
            VlcWatchdog.Verdict.SOURCE_SILENT -> {
                log("SOURCE_SILENT", "pos=${eng.positionMs} read=${s.readBytes / 1024}KB shown=${s.displayedPictures}")
                streamDiagnosticLogger.logAppEvent("SOURCE_SILENT", "engine=vlc, retry=$retryCount, channel=${viewModel.streamName}")
                recover("source_silent", probeFirst = false)
            }
            VlcWatchdog.Verdict.FROZEN_PICTURE -> {
                log("FROZEN_PICTURE", "pos=${eng.positionMs} read=${s.readBytes / 1024}KB shown=${s.displayedPictures} " +
                    "decoded=${s.decodedVideo}")
                recover("frozen_picture", probeFirst = false)
            }
            else -> {}
        }
    }

    private fun statsLine(eng: VlcEngine, advance: Boolean): String {
        val s = eng.stats()
        val now = SystemClock.elapsedRealtime()
        val read = (s?.readBytes?.toLong() ?: 0L) and 0xFFFFFFFFL
        if (advance && s != null) {
            val dt = (now - lastStatsAtMs).coerceAtLeast(1)
            lastKbps = ((read - lastReadBytes).coerceAtLeast(0)) * 8 / dt
            lastReadBytes = read
            lastStatsAtMs = now
        }
        val rt = Runtime.getRuntime()
        val v = eng.videoInfo()
        return "VLC ${VlcEngine.libVlcVersion} · ${viewModel.contentType}" +
            " | pos=${eng.positionMs / 1000}s len=${eng.lengthMs / 1000}s playing=${eng.isPlaying}" +
            " | net=${lastKbps}kbps read=${read / 1024}KB" +
            " | video=${v?.codec} ${v?.width}x${v?.height} shown=${s?.displayedPictures} lost=${s?.lostPictures}" +
            " | audio=${eng.describeAudioTracks()} played=${s?.playedAbuffers} lost=${s?.lostAbuffers}" +
            " | rebuffers=$rebuffers retries=$retryCount" +
            " | heap=${(rt.totalMemory() - rt.freeMemory()) shr 20}MB/${rt.maxMemory() shr 20}MB"
    }

    private fun toggleHud() {
        statsHud?.let { it.visibility = if (it.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
    }

    // ═════════════════════════════════════════════════════════════════════════════════════════
    // Keys — Classic's glue map (OoustreamPlaybackGlue.onKey)
    // ═════════════════════════════════════════════════════════════════════════════════════════

    override fun onKeyEvent(keyCode: Int): Boolean = false

    override fun onFullKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_UP) return consumedDown.remove(code)
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val handled = handleKeyDown(code, event.repeatCount)
        if (handled) consumedDown.add(code) else consumedDown.remove(code)
        return handled
    }

    private fun modalShowing(): Boolean =
        trackPicker?.isShowing == true || bingeOverlay?.isShowing == true ||
            watchNextOverlay?.isShowing == true || seriesCompleteOverlay?.isShowing == true

    private fun handleKeyDown(code: Int, repeat: Int): Boolean {
        val mgr = controlsManager
        val barVisible = mgr?.isVisible == true

        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (repeat > 0) return true
            return when {
                trackPicker?.isShowing == true -> { trackPicker?.dismiss(); true }
                barVisible -> { mgr?.hide(); true }
                // BACK on the binge card = Cancel (stay on this episode), not "leave".
                bingeOverlay?.isShowing == true -> { bingeOverlay?.cancel(); true }
                zapOverlay?.isShowing == true -> { zapOverlay?.dismiss(); true }
                else -> false   // the activity pops this screen
            }
        }
        // Modal overlays own the D-pad and OK (the binge card's "Play now", Watch Next posters…).
        if (modalShowing()) return false

        return when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (repeat == 0) togglePlayPause(); mgr?.show(); true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (repeat == 0 && engine?.isPlaying != true) togglePlayPause(); mgr?.show(); true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (repeat == 0 && engine?.isPlaying == true) togglePlayPause(); mgr?.show(); true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { requestSeek(10_000); mgr?.show(); true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { requestSeek(-10_000); mgr?.show(); true }
            KeyEvent.KEYCODE_MENU -> { if (repeat == 0) toggleHud(); true }
            KeyEvent.KEYCODE_CAPTIONS -> { if (repeat == 0) toggleCaptions(); true }

            // Channel keys always zap on live, bar or not.
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> if (isLive) { zap(-1); true } else false
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> if (isLive) { zap(+1); true } else false

            KeyEvent.KEYCODE_DPAD_UP -> when {
                barVisible -> { mgr?.resetAutoHideTimer(); false }   // the bar navigates
                isLive -> { zap(-1); true }
                viewModel.contentType == ContentType.SERIES -> { if (repeat == 0) advanceToNextEpisode("skip_button"); true }
                else -> true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> when {
                barVisible -> { mgr?.resetAutoHideTimer(); false }
                isLive -> { zap(+1); true }
                else -> true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> when {
                barVisible -> { mgr?.resetAutoHideTimer(); false }   // bar seeks or moves between buttons
                isLive -> true
                else -> {
                    val delta = seekDeltaForRepeat(repeat)
                    requestSeek(if (code == KeyEvent.KEYCODE_DPAD_LEFT) -delta else delta)
                    mgr?.show()
                    true
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> when {
                isLive && zapOverlay?.isShowing == true -> { zapOverlay?.dismiss(); true }
                !barVisible -> { if (repeat == 0) mgr?.show(); true }
                else -> { mgr?.resetAutoHideTimer(); false }
            }
            else -> false
        }
    }

    private fun seekDeltaForRepeat(repeatCount: Int): Long = when {
        repeatCount > 10 -> 60_000L
        repeatCount > 3 -> 30_000L
        else -> 10_000L
    }

    // ═════════════════════════════════════════════════════════════════════════════════════════
    // Platform: screen, Wi-Fi, audio focus, network
    // ═════════════════════════════════════════════════════════════════════════════════════════

    /** Screen on and Wi-Fi awake only while playing: a paused title may let the screensaver in. */
    private fun setPlayingFlags(playing: Boolean) {
        val window = activity?.window
        if (playing) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root?.keepScreenOn = playing
        videoLayout?.keepScreenOn = playing
        try {
            if (playing) {
                if (wifiLock == null) {
                    val wm = context?.applicationContext?.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    @Suppress("DEPRECATION")
                    wifiLock = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ooustream:vlc")
                        ?.apply { setReferenceCounted(false) }
                }
                if (wifiLock?.isHeld == false) wifiLock?.acquire()
            } else if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        } catch (_: Exception) {}
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        mainHandler.post {
            val eng = engine ?: return@post
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    if (eng.isPlaying) { eng.pause(); pausedForFocus = true }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> eng.setVolume(30)
                AudioManager.AUDIOFOCUS_GAIN -> {
                    eng.setVolume(100)
                    if (pausedForFocus && !userPaused) { eng.resume(); watchdog.reset() }
                    pausedForFocus = false
                }
            }
        }
    }

    private fun requestAudioFocus() {
        val am = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                    .setOnAudioFocusChangeListener(focusListener, mainHandler)
                    .build()
                audioFocusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        } catch (_: Exception) {}
    }

    private fun abandonAudioFocus() {
        val am = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= 26) audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
            else @Suppress("DEPRECATION") am.abandonAudioFocus(focusListener)
        } catch (_: Exception) {}
        audioFocusRequest = null
    }

    /** Network back after a real drop: reopen at once instead of waiting for the watchdog. */
    private fun watchNetwork() {
        viewLifecycleOwner.lifecycleScope.launch {
            var wasConnected = true
            networkMonitor.state.collect { st ->
                if (!st.isConnected && wasConnected) {
                    wasConnected = false
                    showBackdrop(immediate = true, label = getString(R.string.waiting_for_network))
                    log("NETWORK_LOST", "")
                } else if (st.isConnected && !wasConnected) {
                    wasConnected = true
                    log("NETWORK_BACK", "playing=${engine?.isPlaying}")
                    if (engine?.isPlaying != true && !userPaused && !errorShowing && !stoppedInBackground) {
                        retryJob?.cancel()
                        retryCount = 0
                        openStream(resumePointForRecovery(), "network_back")
                    } else showBackdrop(false)
                }
            }
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────────────────────

    private fun sincePlay(): Long = SystemClock.elapsedRealtime() - openedAtMs

    private fun fps(num: Int?, den: Int?): String =
        if (num != null && den != null && den > 0) "%.2f".format(num.toFloat() / den) else "?"

    private fun formatTime(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun full() = FrameLayout.LayoutParams(MATCH, MATCH)

    /** Log.w so it is visible on Fire OS release builds, and into the customer diagnostic log. */
    private fun log(event: String, details: String) {
        Log.w(VlcEngine.TAG, "$event $details")
        streamDiagnosticLogger.logAppEvent("VLC_$event", details)
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val ARG_VERBOSE = "vlc_verbose"

        // Same numbers as Classic (OoustreamPlaybackFragment companion).
        private const val ZAP_DEBOUNCE_MS = 300L
        private const val SEEK_COALESCE_MS = 300L
        private const val BINGE_SHOW_BEFORE_END_MS = 20_000L
        private const val BINGE_COUNTDOWN_SECONDS = 15
        private const val MAX_RETRIES_LIVE = 3
        private const val MAX_RETRIES_SERIES = 5
        private const val MAX_RETRIES_VOD = 6
        private val RETRY_DELAYS_MS = longArrayOf(1_000, 3_000, 5_000, 8_000, 12_000, 15_000)
        private const val STALL_TIMEOUT_LIVE_MS = 15_000L
        private const val STALL_TIMEOUT_VOD_MS = 30_000L
        private const val SPINNER_DEBOUNCE_MS = 600L
        private const val SLOW_TIP_REBUFFERS = 3
        private const val SLOW_TIP_WINDOW_MS = 5 * 60_000L
        private const val SLOW_TIP_LONG_WAIT_MS = 10_000L
        private const val SLOW_TIP_SEEK_GRACE_MS = 2_000L
        private const val SLOW_TIP_RECONNECT_GRACE_MS = 5_000L
        private const val SLOW_TIP_COOLDOWN_MS = 10 * 60_000L
        private const val SLOW_TIP_MIN_REBUFFER_MS = 500L
        private const val SLOW_TIP_HEAP_SUPPRESS_FRACTION = 0.90
        private const val EPG_REFRESH_MS = 5 * 60_000L

        // VLC-only.
        /** Classic hides it at 6s; libVLC's first 4K picture took 5–10s on .84 (M0). */
        private const val BACKDROP_FAILSAFE_MS = 12_000L
        private const val TRACK_SETTLE_MS = 1_500L
        /** An "end" further than this from the known length is a dropped connection. */
        private const val PREMATURE_END_MS = 60_000L
        /** Retries count again from zero after this much healthy playback. */
        private const val RETRY_RESET_HEALTHY_MS = 20_000L

        /** libVLC codec name → the MIME type [VideoDecoderCapability] asks MediaCodec about. */
        fun mimeForCodec(codec: String?): String? {
            // libVLC gives a fourcc ("h264", "hevc") in originalCodec and a description
            // ("H264 - MPEG-4 AVC (part 10)") in codec: match either.
            val c = codec?.lowercase()?.trim().orEmpty()
            return when {
                c.isEmpty() -> null
                listOf("hevc", "h265", "hvc1", "hev1", "dvhe", "dvh1").any { c.startsWith(it) } -> "video/hevc"
                listOf("h264", "avc1", "avc").any { c.startsWith(it) } -> "video/avc"
                c.startsWith("mpgv") || c.startsWith("mp2v") || c.contains("mpeg-2") || c.contains("mpeg-1/2") -> "video/mpeg2"
                c.startsWith("vp90") || c.startsWith("vp9") -> "video/x-vnd.on2.vp9"
                c.startsWith("av01") || c.startsWith("av1") -> "video/av01"
                else -> null
            }
        }

        /** Same arguments as the Classic player's `newInstance`, so one launcher can build either. */
        fun newInstance(
            streamUrl: String,
            contentType: ContentType,
            streamId: String,
            streamName: String,
            streamIcon: String = "",
            seriesId: Int = 0,
            seasonNum: Int = 0,
            episodeNum: Int = 0,
            forceStartFromBeginning: Boolean = false,
            seriesName: String = "",
            catchUp: Boolean = false,
            startPositionMs: Long = -1L,
            verbose: Boolean = false,
        ): VlcPlaybackFragment = VlcPlaybackFragment().apply {
            arguments = Bundle().apply {
                putString("stream_url", streamUrl)
                putString("content_type", contentType.name)
                putString("stream_id", streamId)
                putString("stream_name", streamName)
                putString("stream_icon", streamIcon)
                putString("series_name", seriesName)
                putInt("series_id", seriesId)
                putInt("season_num", seasonNum)
                putInt("episode_num", episodeNum)
                putBoolean("force_start_from_beginning", forceStartFromBeginning)
                putBoolean("catch_up", catchUp)
                putLong("start_position_ms", startPositionMs)
                putBoolean(ARG_VERBOSE, verbose)
            }
        }
    }
}

/** Subtitle language matching across ISO 639-1 ("en"), 639-2 ("eng"/"fre"/"ger") and names. */
object LanguageMatch {
    private val groups = listOf(
        setOf("en", "eng", "english"), setOf("es", "spa", "spanish", "español", "espanol"),
        setOf("fr", "fre", "fra", "french", "français"), setOf("de", "ger", "deu", "german", "deutsch"),
        setOf("it", "ita", "italian"), setOf("pt", "por", "portuguese"), setOf("nl", "dut", "nld", "dutch"),
        setOf("ar", "ara", "arabic"), setOf("ru", "rus", "russian"), setOf("tr", "tur", "turkish"),
        setOf("pl", "pol", "polish"), setOf("ja", "jpn", "japanese"), setOf("ko", "kor", "korean"),
        setOf("zh", "chi", "zho", "chinese"), setOf("hi", "hin", "hindi"),
    )

    fun matches(pref: String, language: String?, name: String?): Boolean {
        val p = pref.lowercase().trim().substringBefore('-')
        if (p.isEmpty()) return false
        val group = groups.firstOrNull { p in it } ?: setOf(p)
        val lang = language?.lowercase()?.trim()?.substringBefore('-')
        if (lang != null && lang in group) return true
        val n = name?.lowercase().orEmpty()
        return group.any { it.length > 3 && n.contains(it) } ||
            Regex("\\[(\\w+)]").findAll(n).any { it.groupValues[1] in group }
    }
}
