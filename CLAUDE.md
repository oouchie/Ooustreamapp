# Ooustream IPTV Android TV

## Project Overview
Native Kotlin/Leanback IPTV app for Android TV (Fire TV Stick primary target).

- **Package**: `com.ooustream.iptv`
- **Server**: `https://bp-v2.net` (Xtream Codes API) — **hardcoded** in
  `res/values/strings.xml` → `default_server_url`, hidden from the user (the login screen asks
  only for username + password). Live since **v4.2.17 (released 2026-09-21)**; the old host
  `flarecoral.com` is switched off. `CredentialStore.load()` silently moves any saved login onto
  the canonical host, and `ProviderMigration` drops caches keyed by the old provider's ids and
  re-matches parental blocks by category name. As of 2026-09-24 the account authenticates
  (`auth=1`) and the panel carries 199 live categories incl. 20 "Replay" categories and 235
  channels with `tv_archive=1` (catch-up — not yet supported by the app). See
  `tasks/provider-cutover-bp-v2.md`.
- **Tech**: Kotlin 2.2 (KSP2, Hilt 2.57, Room 2.7), Compose for TV (Home, Movies, Series, Live TV screens since v5.2.0), Leanback, Media3 1.10.0 ExoPlayer, local FFmpeg video+audio extension (built from PR #1591), Hilt, Room, Retrofit, Coil
- **Min SDK**: 23 | **Target SDK**: 36 | **compileSdk**: 36 | **AGP**: 8.7.3
- **Theme**: Dark TV (#0A0A0A bg), gold focus (#FFC107), corner brackets
- **Current Version**: 5.3.3 (versionCode 123)

> ⚠️ **`update.json` is now a SUPPORT contract, not just the OTA manifest.** The
> customer portal's AI support assistant fetches it live
> (`ooustream-portal/src/lib/tv-release.ts` → `fetchTvRelease()`) to tell customers
> the current version and what changed. Consequences when releasing:
> - Keep `changelog` written **for customers**, not for engineers — it is quoted to
>   them verbatim.
> - Do not rename, move, or private the file/repo: the portal reads
>   `raw.githubusercontent.com/oouchie/Ooustreamapp/main/update.json`. It fails open
>   to a bundled snapshot, so a break is silent — the assistant just goes stale.
> - Bumping `version_name`/`version_code` here is all that is needed; **no portal
>   deploy** is required for the assistant to learn about a release.

## MultiView: when a tile may restart (v5.3.3, 2026-12-08)
Three rules, from .107 (onn 4K Pro) and .84 (AFTKRT) on 2026-12-08. Details in the v5.3.3 history entry.
- **A tile restarts only when its picture has stopped or its stream is gone.** `multiview/SlotLiveness.kt` (pure,
  `SlotLivenessTest`): ENDED, IDLE (after an error) and BUFFERING with a static buffer for 15s = source gone.
  Dropped frames (SLIGHT_STUTTER / CHOPPING) colour the dot and restart NOTHING: a reconnect cannot give a
  decoder more speed (four 60 fps tiles on .107 = 9-19 fps each and 42 pointless hard resets in 4 minutes).
- **A gone tile asks before it opens a connection.** `multiview/RestartGate.kt` (pure, `RestartGateTest`) via
  `MultiViewFragment.mayRestart`: it reads `active_cons` / `max_connections` from the player API. Full = the
  tile is HELD with "No free connection" and asks again every 20s; not full = restart, at most 3 restarts a
  minute across all tiles, then "Stream stopped" until the channel is picked again. Every path that opens a
  connection for a tile with no stream goes through it: the poll loop, a player error (which now only logs and
  leaves the IDLE player to the poll loop), and the 30s signal-lost retry. Without it the provider answers a
  5th stream by closing another one and the tiles take turns.
- **After a recovery call `stallDetector.rebindAfterRecovery()`, never `startMonitoring()`** (that zeroed the
  ladder and the cooldown: bugs.md B3). A tile leaves FROZEN / DEAD only once its frame counter has moved.
- Nothing is drawn over a tile's picture but the small badges (the bottom gradient was removed), and an empty
  tile is covered by an opaque view: a SurfaceView keeps its last frame after the player is released.
- **Release-build logcat:** `adb logcat -s OOUSTREAM_MV` shows source-gone, gate decisions (with the account's
  counts), recoveries and frozen / chopping changes. Diagnostic-log events: `MV_SOURCE_GONE`, `MV_RESTART_GATE`,
  `MV_RECOVERY`. A 1.5s OK hold for the tile menu can be sent with a monkey script (`DispatchKey` down,
  `UserWait(1900)`, `DispatchKey` up); `input keyevent --longpress` is too short.
- Tests: `./gradlew :app:testDebugUnitTest --tests '*SlotLivenessTest' --tests '*RestartGateTest'`.

## Parental filtering: one rule set for every list (released in v5.3.3, 2026-12-08; a block actually hiding content has NOT been seen on a device)
From the 2026-12-06 bug sweep (`tasks/bugs.md`): "blocked content is invisible everywhere" was untrue in nine
places (MultiView picker, every favorites list, Home's For You / Because You Watched / Live Now, Watch Next,
the offline search fallback, deep links). Rules for any new list, row or entry point:
- **Catalogue items** (they carry `categoryId`): `ContentFilterManager.filterCategories` / `filterContent`.
- **Saved rows** (favorites, recommendation picks, anything stored earlier): `filterSaved` / `isSavedVisible`.
  A row with NO category is hidden while filtering is on (fail closed), so anything that saves a row must
  save its `categoryId` (Search saved `null` until this change; `FavoriteRemapper` fills old rows in).
- **Rows that only know a category NAME** (the FTS search index): `filterByCategoryName`. Check the name is
  really stored before using it: `RecommendedChannel.categoryName` is ALWAYS null (the watch log is written with
  `onChannelStarted(channel, null)`), and filtering Live Now by it hid the whole row for every parental-ON
  customer on the first test build (.84, 2026-12-06). Live Now looks the category up from the channel list.
- **Fail closed can empty a row for everyone with controls on.** After any new filter, A/B the screen against
  the shipped build on a stick that has parental controls ON.
- The rules themselves are pure and unit-tested: `parental/BlockRules.kt` + `BlockRulesTest` (run with
  `./gradlew :app:testDebugUnitTest --tests '*BlockRulesTest'`). Change the rule there, not in a screen.
- A favorite is NOT exempt from a block (owner's decision 2026-12-06).
- `RecommendationEngine` re-checks its 30-minute cached lists on every read (`allowed()`), and returns nothing
  when `AdultContentGuard.ensure()` is null. Every `RecommendedItem` must carry `categoryId`.
- Deep links play only what the screens would show (`MainActivity.vodLinkAllowed`, filtered zap list).
- Parental Settings is a session: `ParentalControlManager.beginSettingsSession()` on a fresh
  `ParentalSettingsFragment`, `relock()` when it is destroyed and in `MainActivity.onStop`.
- Re-matching blocks after a provider move goes through `BlockRules.rebuild`; with `keepIdMatches = true`
  (the one-time repair, `ParentalRemapState.armRepair()`) it can add or move a block but never remove one
  whose id still exists. `BlockedCategoryDao.replaceSection` writes the section in one transaction.
- **`CredentialStore.load()` runs before `ProviderMigration`** (the diagnostic logger calls it while the app
  object is built). Anything that needs to know the host changed must read `rewrittenFromHost()`, not compare
  the saved host: that comparison always said "unchanged", which is why the v4.2.17 cleanup never ran on an
  install that was signed in before the move.
- **Restore never touches the login** (`BackupService.restoreBackupData`); only "Clear All Data" does, and it
  ends on the sign-in screen.
- **A debug build cannot be installed over the app on a stick** (different signing key, and uninstalling
  wipes the login and data). A device test of unreleased code needs `assembleRelease`, which overwrites the
  shipped APKs in `app/build/outputs/apk/release/` with a test build carrying the released version label. So:
  copy `release/` to `apk/shipped-<version>/` first, build, move the result to `apk/test-<name>/`, and copy the
  shipped files back (check the sha256). `load-firestick` installs from `release/`.

## Search ranks results (v5.2.5, released 2026-11-07)
`search/SearchRanker.kt` (pure Kotlin, JUnit: `app/src/test/.../SearchRankerTest.kt`, 7 cases from the live
catalogue; run `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew
:app:testDebugUnitTest --tests '*SearchRankerTest'`). **Why:** `ContentRepository.search` filtered with a raw
`contains` and `SearchFragment` showed `take(60)` of the list in CATALOGUE order = `added` ascending, i.e. the
60 OLDEST matches. "Scream" had 147 matches and "Scream (1996)" was #122 — never on screen (customer Cyrus
Snell, portal title request). "Scream 1996" matched nothing (the catalogue writes "Scream (1996)"); "Jay Z"
missed "JAŸ-Z in 8". **Now:** match on normalised text (lower, diacritics folded, punctuation → space), a
trailing year in the query is parsed and PREFERRED (other years still listed, lower), tiers exact > starts-with
> word boundary > substring, then year match, plain copy before its 4K/4KDV twins, newer release year, newer
`added`. Cast/director-only matches keep their place at the end. The 60-card cap is unchanged (heap). Cost:
ASCII fast path (no regex / Normalizer) + first-token `contains` pre-filter — 135k synthetic titles, best of 5
on an M-series Mac: "scream" 17 ms (old contains 7 ms), "a" 25 ms. Also used for live and series rows.
`testImplementation("junit:junit:4.13.2")` was added for this — the app had no JVM test source set before.
**Mirrored in the phone app** (`ooustream-mobile/lib/core/search/search_ranker.dart`, 1.0.3, 2026-11-11, same test
cases): a rule change here goes there too.
✅ Released as **v5.2.5 (versionCode 118)** on 2026-11-07 (commit bc20f68, GitHub release with both APKs, `update.json`
`mandatory:false`) together with the 2026-11-05 memory work. Downloader code 1125229 still serves 5.2.4 — a fresh install is
offered 5.2.5 in-app. ⚠️ Not yet verified on a device: type "scream", "scream 1996", "jay z", "doctor who 2005" on .82 / .129.

## PERFORMANCE REQUIREMENTS

Before writing any code that touches ExoPlayer, UI rendering, RecyclerView, image loading, memory, or network — read and follow `PERFORMANCE_AGENT.md` in the project root. Every ExoPlayer instance must use the standard configuration pattern. Every RecyclerView must follow the 60fps rules. Every player release must use the safe release pattern. No exceptions.

Key non-negotiables from the performance agent:
- `setEnableDecoderFallback(true)` on every ExoPlayer
- `android:largeHeap="true"` in manifest
- Device tier detection (HIGH/MID/LOW/ULTRA_LOW) applied to all configs
- Memory budget: browsing <150MB, playback <200MB, MultiView <350MB
- safeReleasePlayer() for every player.release() call
- DiffUtil for every RecyclerView adapter (never notifyDataSetChanged)
- Coil hardware bitmaps enabled, cache sizes per device tier
- MultiView: own HandlerThread per player, staggered startup, SurfaceView never GONE

## Build
```bash
./gradlew.bat assembleDebug
```
Since v3.6.2, `splits.abi` produces two APKs per variant — no universal APK:
- `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk`
- `app/build/outputs/apk/debug/app-armeabi-v7a-debug.apk`

x86 / x86_64 ABIs are intentionally dropped — every real streaming target is ARM.

## Release Process
When building a version for update/release, follow these steps in order:
1. **Bump version** in `app/build.gradle.kts` (`versionCode` + `versionName`)
2. **Update `update.json`** with new `version_name`, `version_code`, and **three** download URLs: `download_url` (fallback — point at the armeabi-v7a APK so pre-3.6.2 installs on 32-bit devices install cleanly), `download_url_arm64`, `download_url_arm32`. Also update `changelog`.
3. **Build release APKs**: `./gradlew.bat assembleRelease` (produces `app-arm64-v8a-release.apk` + `app-armeabi-v7a-release.apk`)
4. **Commit** the changed files (`app/build.gradle.kts`, source changes, `update.json`)
5. **Push** to remote
6. **Create GitHub release with BOTH APKs**:
   ```
   gh release create v<version> \
     app/build/outputs/apk/release/app-arm64-v8a-release.apk \
     app/build/outputs/apk/release/app-armeabi-v7a-release.apk \
     --title "<title>" --notes "<notes>"
   ```
   `UpdateManifest.resolveDownloadUrl()` on v3.6.2+ installs picks the right APK per device ABI. Fallback `download_url` field is used by pre-3.6.2 installs that don't know about the per-ABI URLs.

## Architecture
- **DI**: Hilt (`@AndroidEntryPoint`, `@HiltViewModel`, `@Singleton`)
- **Database**: Room v12 with FTS4 (not FTS5 — minSdk 21 compat), 17 entities, 14 DAOs
- **Background**: WorkManager (periodic score refresh every 6h, new episode sync every 6h)
- **Navigation**: Manual FragmentManager (no NavGraph)
- **State**: StateFlow / MutableStateFlow
- **Images**: Coil with progressive loading + dominant color placeholders (Palette)
- **Player**: Media3 1.10.0 ExoPlayer with Leanback PlaybackTransportControlGlue. Single engine. Local FFmpeg video+audio decoder extension (`app/libs/media3-decoder-ffmpeg-1.10.0-ooustream.aar`, built from PR #1591) handles DTS/AC3/EAC3/TrueHD audio AND HEVC / VC-1 / MPEG-2 / VP9 software video fallback via `EXTENSION_RENDERER_MODE_ON`. libVLC was removed in v3.7.0 — no dual-backend, no swap, no crash guard.
- **Audio Pipeline**: `AudioPipelineFactory` (single source of truth) → ExoPlayer → FFmpeg decode (AC3/DTS/EAC3) or hardware decode (AAC/MP3) → ChannelMixingAudioProcessor (1-8ch→stereo downmix) → DefaultAudioSink → AudioTrack. Four factory methods: `createRenderersFactory()` (hardware first, default), `createFfmpegPreferredRenderersFactory()` (FFmpeg first, for devices with broken hardware AC3/EAC3), `createSoftwareVideoRenderersFactory()` (platform software video decoder via OMX.google/c2.android), `createFfmpegVideoSoftwareRenderersFactory()` (FFmpeg software video — `ExperimentalFfmpegVideoRenderer` from PR #1591, manually prepended in `buildVideoRenderers` because `DefaultRenderersFactory`'s reflection probe only auto-registers `FfmpegAudioRenderer`).
- **External Players**: Intent-based launch to VLC app, MX Player, Kodi, or system default with position handoff (via `ExternalPlayerLauncher.kt`)
- **Security**: androidx.security.crypto EncryptedSharedPreferences for credentials

## Dependencies
- **Media3 ExoPlayer** 1.10.0 (core, HLS, UI, Leanback, Session, DataSource, OkHttp)
- **FFmpeg Decoder**: local AAR `app/libs/media3-decoder-ffmpeg-1.10.0-ooustream.aar` (5.6MB combined, covers both ARM ABIs). Built from our `ffmpeg-build/media3-source` clone at the `1.10.0` tag with PR #1591 applied. Enabled decoders: video `h264 hevc mpeg4 vp9 mpeg2video vc1` + audio `aac ac3 eac3 dca flac vorbis opus mp3 truehd mlp`. Note: `mpeg4` decoder MUST be enabled (msmpeg4/wmv cross-reference) or `libavcodec.so` fails `dlopen` with `UnsatisfiedLinkError: cannot locate symbol "ff_mpeg4_intra_vlc"`.
- **Core Library Desugaring**: `com.android.tools:desugar_jdk_libs:2.0.4` (required by FFmpeg decoder)
- **Hilt** 2.50 (DI framework + WorkManager integration)
- **Room** 2.6.1 (database + KSP compiler)
- **Retrofit** 2.9.0 + OkHttp 4.12.0 (networking)
- **Coil** 2.5.0 (image loading)
- **Leanback** 1.0.0 (TV UI framework)
- **ConstraintLayout** 2.1.4 (MultiView grid layouts)
- **ZXing** 3.5.2 (QR code generation for upgrade flow)
- **Shimmer** 0.5.0 (loading skeletons)
- **Palette** 1.0.0 (color extraction)
- **WorkManager** 2.9.0 (background tasks)

## Completed Features

### Phase 1 — Scaffold
DI, Room DB, Retrofit, Auth flow, themes

### Phase 2 — UI & Playback
All UI fragments (Home, LiveTV, VOD, Series, Search, Favorites, Settings), presenters, ExoPlayer playback, channel zapping

### Phase 3 — Tier 3+4 Enhancements (15 features)
- #13 Subscription Status Dashboard
- #14 Quick-Access Sidebar
- #15 Progressive Image Loading
- #16 FTS4 Full-Text Search
- #17 Adaptive Fragment Transitions
- #18 Audio Feedback for D-pad
- #19 Smart Onboarding Tutorial
- #20 Predictive Channel Pre-Fetching
- #21 Network-Aware Quality Adjustments
- #26 Deep Link Engine (ooustream:// scheme)
- #27 Live Channel Preview on Focus
- #28 Smart Category Ordering
- #29 Audio-Only Mode
- #31 AI-Powered "For You" Recommendations
- #35 Predictive Screen Pre-Warming

### Phase 4 — Premium Playback UX
- **Watch Next Suggestions** — End-of-movie overlay with AI-recommended movies (RecommendationEngine), HorizontalGridView poster cards, no auto-play (`player/WatchNextOverlay.kt`)
- **Channel Banner** — Pre-roll top banner on live TV showing channel name/number/logo, current + next EPG program with progress bar, auto-hides after 5s (`player/ChannelBannerOverlay.kt`)
- **Series Complete** — End-of-series overlay with Replay/Exit options when no more episodes (`player/SeriesCompleteOverlay.kt`)
- **Seek Feedback** — On-screen "+10s" / "-10s" text on DPAD seek, auto-dismiss after 800ms (`player/SeekFeedbackOverlay.kt`)
- **Content Info Overlay** — Long-press info sheet on VOD/Series poster cards showing metadata, plot, Play/Favorite buttons (`common/ContentInfoOverlay.kt`, `common/ContentInfoHelper.kt`)
- **Continue Watching fix** — Time-based filter (last 60s excluded) instead of percentage; 100% progress saved on STATE_ENDED
- **Gold progress bars** — Continue Watching card progress bars changed from cyan to gold (#FFC107), Netflix-style overlay on poster bottom edge
- **Live TV scroll performance** — Debounced EPG loading (400ms), debounced focus effects (60ms), cached overlay drawables, sound throttling, disabled child layout animations
- **Player controls visual polish** — Gold progress bar/icons via Leanback theme attrs, cinematic gradient scrim (`bg_playback_scrim.xml`), ColorStateList icon tints (gold focused, white unfocused)
- **Key handling refactor** — Moved ALL key handling from `setOnKeyInterceptListener` into `OoustreamPlaybackGlue.onKey()` (interceptor was unreliable — GlueHost overwrites it)
- **saveProgress race condition fix** — `withContext(NonCancellable)` prevents viewModelScope cancellation from dropping Room inserts on Back press
- **Home focus restoration** — Focus returns to last-focused row/item after returning from playback
- **Series binge from Continue Watching** — Selecting a series episode from Continue Watching properly loads series context for next-episode flow
- **Search reset via Back** — Back key in Search clears results and returns to empty state before exiting
- **Continue Watching completion fix** — `completed` column in watch_progress, save at all percentages (removed 0.95 guard), auto-mark completed at >95% or STATE_ENDED, series "Up Next" insertion on episode completion
- **Movie Trailer Button** — "Trailer" button on ContentInfoOverlay (long-press info sheet), launches YouTube app via ACTION_VIEW intent using `youtube_trailer` field from Xtream Codes API. Only shown when trailer data available.
- **Back button controls dismiss fix** — Back key now dismisses player controls overlay without exiting content. Fixed ACTION_UP leak via `backConsumedOnDown` flag in `OoustreamPlaybackGlue.onKey()`.
- **Audio & Subtitle Track Picker** — Right-side slide-in panel for switching audio/subtitle tracks during playback. D-pad navigable, radio-button selection, always shows Default audio + Off subtitles as fallbacks. Triggered from "Tracks" button on controls bar. Single-engine since v3.7.0: only `show(player: Player)` path is used (the `showCustom` libVLC entry point is still there as dead code — harmless, can be removed in a future cleanup pass). (`player/TrackPickerOverlay.kt`, `res/layout/overlay_track_picker.xml`)
- **Trending Series row** — Home screen row showing recently updated series sorted by `lastModified`, using PosterPresenter. Click navigates to SeriesDetailFragment.
- **D-pad seek fix** — Left/Right only seeks when progress bar/play button focused; navigates between action buttons when action row focused. `!actionButtonsRow.hasFocus()` guard in `PlayerControlsBar.dispatchKeyEvent()`.
- **OTA Update system fix** — UpdateFragment rewritten with fixed 2-slot action layout (info + button). GuidedStepSupportFragment doesn't support dynamic action count changes — `notifyActionChanged()` only works for in-place content updates, not structural changes.
- **Speed Test accuracy fix** — Download test uses `get_live_streams` (large payload) instead of `get_live_categories` (tiny ~1KB) for accurate throughput measurement.
- **Update Playlist** — Settings option to refresh all channels/content from server on demand.

### Phase 4b — Audio System Hardening (v2.2.0)
- **DefaultTrackSelector** — Proper ExoPlayer track selector with English audio preference, English subtitle preference, subtitles disabled by default. Stored as field for runtime access. (`player/OoustreamPlaybackFragment.kt`)
- **Label-based English fallback** — `isEnglishTrack()` helper matches by language code (`en`, `eng`) AND label (`English`, `eng`). `onTracksChanged` switches to English even if wrong language was auto-selected.
- **Audio status indicator** — Top-right overlay shown when stream has no audio tracks or unsupported codec. Persistent for no-audio, auto-dismiss for transient issues. (`player/AudioStatusOverlay.kt`)
- **Audio-specific error handling** — `ERROR_CODE_AUDIO_TRACK_INIT_FAILED` and `ERROR_CODE_AUDIO_TRACK_WRITE_FAILED` show codec unsupported indicator (video keeps playing).
- **Preview player audio hardening** — `LivePreviewManager` now sets AudioAttributes with `handleAudioFocus=true` and `setPreferredAudioLanguage("en")`.
- **Audio diagnostic logging** — `AudioLogger` with `OOUSTREAM_AUDIO` tag, `Log.w()` for Fire TV visibility (suppresses `Log.d()`). Logs track selection, language decisions, volume changes, errors. (`common/AudioLogger.kt`)
- **Crash logger** — Global uncaught exception handler saves crash traces to file. Settings > Crash Logs shows traces for customer troubleshooting. (`common/CrashLogger.kt`)

### Phase 5 — AI Features
- **"For You — Live Now"** — Personalized Home screen row surfacing live channels the user watches, ranked by time-of-day + day-of-week patterns. On-device only, no cloud. Data: `channel_watch_log` (raw sessions) → `ChannelRecommendationEngine` (frequency × recency × duration scoring) → `channel_scores` (precomputed). WatchSessionLogger logs LIVE sessions >30s. WorkManager refreshes scores every 6h. Row hidden until 3+ unique channels watched. (`recommendation/WatchSessionLogger.kt`, `recommendation/ChannelRecommendationEngine.kt`, `recommendation/ScoreRefreshWorker.kt`, `home/ForYouLivePresenter.kt`)
- **Smart EPG Gap Filler** — 3-tier EPG resolution when data is missing/garbage: (1) Real EPG → use as-is, learn pattern; (2) Pattern cache → historical match from `epg_pattern_cache` table; (3) Rule-based → infer from channel name (60+ networks mapped) + time of day. Styling: real=normal white, pattern=italic light blue #90CAF9, rule=italic dim white 47%. Integrated into ChannelBannerOverlay, PlayerControlsBar, LiveTvFragment channel cards, and Home "For You — Live Now" cards. (`epg/ChannelNameParser.kt`, `epg/SmartEpgFiller.kt`)

### Phase 6 — Aurora Cinema UI + FFmpeg Audio (v2.5.0)
- **Aurora Cinema Search redesign** — Complete search page rewrite with animated aurora background, frosted glass header, gold-glow animated search bar with pulse effect, filter tabs (All/Live TV/Movies/Series), Trending Now row with ranked poster cards, recent searches as styled chips, categorized results with section headers + poster art, voice search support, long-press info overlay integration, full D-pad navigation. (`search/SearchFragment.kt`, `search/SearchBarFocusAnimator.kt`, `search/SearchChipPresenter.kt`, `search/TrendingRankPresenter.kt`, `res/layout/fragment_search_aurora.xml`)
- **FFmpeg audio decoder integration** — Replaced native libVLC library (~15-20MB) with `org.jellyfin.media3:media3-ffmpeg-decoder:1.2.1+1` (~5.6MB). Jellyfin fork bundles pre-built native .so files for all ABIs (arm64-v8a, armeabi-v7a, x86, x86_64). Single unified ExoPlayer engine for all audio codecs — no dual-player complexity. `EXTENSION_RENDERER_MODE_ON` = hardware first, FFmpeg fallback for AC3/DTS/EAC3.
- **Stereo downmix** — `ChannelMixingAudioProcessor` via `AudioPipelineFactory` with ITU-R BS.775 matrices for all channel counts (1→1, 2→2 passthrough, 3→2, 4→2, 5→2, 6→2 5.1, 8→2 7.1) in custom `DefaultRenderersFactory.buildAudioSink()`. Budget devices (Ooustick) can't output multi-channel PCM. Shared by main player and MultiView.
- **FFmpeg runtime verification** — `AudioLogger.isFfmpegAvailable` (lazy-cached reflection) + `logFfmpegCodecs()` checks all MIME types at startup. Audio Decoder info row in Settings shows "FFmpeg (AC3, DTS, EAC3, AAC, FLAC)" or "Hardware Only".
- **ExoPlayer track picker cleanup** — TrackPickerOverlay shows all audio tracks (none hidden), with codec+channel labels.
- **AudioLogger upgrade** — All `Log.d()` changed to `Log.w()` for Fire TV Stick visibility (Fire TV suppresses debug logs).

### Hotfixes (v2.3.x)
- **Playback stall detector** (v2.3.0) — Content-aware retries (LIVE=3, SERIES=5, VOD=6) with escalating delays (1s→15s). Watchdog detects silent buffering hangs (15s LIVE, 30s VOD/SERIES) and forces recovery.
- **AppCompat AlertDialog crash fix** (v2.3.1) — ALL AlertDialogs use `android.app.AlertDialog` (not `androidx.appcompat.app.AlertDialog`) because Leanback theme is not AppCompat-compatible. Fixed in: SettingsFragment, OoustreamPlaybackFragment, MainActivity, FavoritesFragment, TrackSelectionHelper.
- **Crash log scroll fix** (v2.3.2) — ScrollView needs `isFocusable = true` + `isFocusableInTouchMode = true` for D-pad scrolling on TV. `setTextIsSelectable(true)` steals focus from ScrollView — don't use it.
- **Low-memory buffer sizing** (v2.3.3) — `ActivityManager.memoryClass <= 128` triggers `BufferConfigs.forLowMemory()` with capped buffers (30s max VOD instead of 90-120s) to prevent OOM on 1GB Fire Sticks.
- **Smart audio fallback** (v2.3.4) — Two-stage recovery when audio decoder fails: (1) `findSupportedAudioTrack()` searches for non-AC3/EAC3 tracks preferring English via `TrackSelectionOverride`, (2) disables all audio as last resort. `audioFallbackAttempted` flag prevents infinite loop.
- **AC3 audio root fix** (v2.3.5) — `setExceedRendererCapabilitiesIfNecessary(false)` on DefaultTrackSelector prevents ExoPlayer from selecting codecs the device can't decode. `setPreferredAudioMimeTypes(AAC, E-AC3, AC3)` makes AAC preferred over AC3. User-friendly error messages via `friendlyErrorMessage()` replace raw ExoPlayer dumps. Retry button resets audio state (re-enables audio, clears overrides).

### Hotfixes (v2.4.x)
- **Sleep timer dialog crash** (v2.4.1) — `SleepTimerManager.showTimerDialog()` was the last remaining use of `androidx.appcompat.app.AlertDialog`. Changed to `android.app.AlertDialog` for Leanback theme compatibility.

### Hotfixes (v2.5.x)
- **5.1 surround audio crash fix** (v2.5.1) — FFmpeg decodes EAC3/AC3/DTS 5.1 → 6ch PCM, but Ooustick can't create 6-channel AudioTrack. Fix: `ChannelMixingAudioProcessor` with ITU-R BS.775 downmix matrices (6→2, 8→2). FFmpeg verification and diagnostic logging added. Audio Decoder status in Settings.
- **Live TV 2ch AC3 audio crash fix** (v2.5.2) — `ChannelMixingAudioProcessor` throws `UnhandledAudioFormatException` when no matrix exists for a channel count. Added identity passthrough matrices for mono (1→1) and stereo (2→2). Changed from `EXTENSION_RENDERER_MODE_PREFER` to `EXTENSION_RENDERER_MODE_ON` — hardware handles AAC/MP3 natively, FFmpeg only for AC3/DTS/EAC3.

### Phase 7 — MultiView Sports Player (v2.6.0)
- **MultiView Fragment** — Full multi-screen live TV player. 4 layout modes: Quad (2x2), Main+3 (1 large + 3 sidebar), Dual (side-by-side), Triple (3 columns). ConstraintSet-based layout switching. D-pad navigation between slots with gold focus border. Auto-hide controls overlay (8s timeout). Exit confirmation dialog. `FLAG_KEEP_SCREEN_ON` while active. (`multiview/MultiViewFragment.kt`, `res/layout/fragment_multiview.xml`)
- **Multi-player audio management** — Up to 4 simultaneous ExoPlayer instances with independent audio control. Only the active audio slot has volume; all others muted at 0f. 200ms crossfade on audio switch. `setAudioSlot()` explicitly mutes ALL non-target players (belt-and-suspenders). Short-press OK on occupied slot switches audio. (`multiview/MultiViewPlayerManager.kt`)
- **Per-slot ExoPlayer pipeline** — Each slot gets its own ExoPlayer with stereo downmix (same `ChannelMixingAudioProcessor` pipeline as main player), `EXTENSION_RENDERER_MODE_ON`, AAC-preferred track selection. Non-focused slots capped to 480p resolution. Reduced buffer sizes for non-audio slots (3-10s vs 5-15s). (`multiview/MultiViewPlayerManager.kt`)
- **MultiViewSlotView** — Fully programmatic custom view (no XML). Shows channel name badge, pulsing LIVE dot, AUDIO indicator (gold), slot number badge, empty state with "Select Channel" prompt. Gold focus border via `bg_multiview_slot_focused` drawable. Non-focusable (focus lives on parent FrameLayout). (`multiview/MultiViewSlotView.kt`)
- **Channel Picker Dialog** — Dual-pane dialog (categories 30% left, channels 70% right). Reuses existing `CategoryListAdapter`. EPG loaded per channel in background. Click assigns channel to slot. (`multiview/ChannelPickerDialogFragment.kt`, `res/layout/dialog_channel_picker.xml`)
- **Auto-fill** — When entering MultiView with a seed channel, remaining slots auto-filled from same category first, then other categories. (`multiview/MultiViewAutoFillUseCase.kt`)
- **Long-press channel swap** — Long-press OK (500ms threshold) on an occupied slot opens channel picker to replace that slot's channel. Uses `onFullKeyEvent()` for ACTION_DOWN/UP timing. (`multiview/MultiViewFragment.kt`)
- **Top bar** — Layout mode selector buttons (2x2, 1+3, Dual, Triple) with gold active state, stream count, clock. Scale+gold focus feedback on layout buttons. D-pad UP from grid reaches layout buttons; DOWN returns to slot 1. Visibility set synchronously in `showControls()` so focus system finds buttons on same frame. (`multiview/MultiViewTopBarController.kt`, `res/layout/view_multiview_top_bar.xml`)
- **Bottom bar** — Audio slot selector buttons, scrolling EPG ticker with channel names and program titles. (`multiview/MultiViewBottomBarController.kt`, `res/layout/view_multiview_bottom_bar.xml`)
- **Pro plan gating** — `UserPlanManager` checks `maxConnections >= 4` for Pro status, `totalMem >= 1.4GB` for device capability. Basic users see locked popup → QR upgrade dialog. Pro badge on Home hero card. Plan refreshed on login and auto-login. (`data/UserPlanManager.kt`)
- **QR upgrade flow** — Full-screen dialog with QR code linking to `ooustream.com/subscribe/pro`, feature list, 5-minute countdown auto-dismiss. Uses ZXing for QR generation. (`multiview/QrUpgradeDialogFragment.kt`, `multiview/QrCodeGenerator.kt`, `res/layout/dialog_qr_upgrade.xml`)
- **Home hero card** — MultiView promotional card on Home screen with pulsing live dot, gold glow + corner brackets on focus, 1.03x scale. Click navigates to MultiView. Only shown when device is capable (RAM >= 1.4GB). (`home/MultiViewHeroPresenter.kt`, `res/layout/item_hero_multiview_card.xml`)
- **Live TV integration** — MultiView icon in Live TV header bar with focus animation (1.3x scale, gold border). Click seeds MultiView with current preview channel. (`livetv/LiveTvFragment.kt`)
- **Focus architecture** — Focus lives on outer FrameLayouts (slot_1–slot_4 in XML), NOT inner MultiViewSlotView children. `FOCUS_BLOCK_DESCENDANTS` prevents PlayerView/SurfaceView from stealing focus. `isSlotFocused()` guard ensures OK/Enter only intercepted when a slot has focus (not layout buttons). (`multiview/MultiViewFragment.kt`)
- **KeyEventHandler extension** — `onFullKeyEvent(event: KeyEvent)` added to `KeyEventHandler` interface for full ACTION_DOWN+ACTION_UP access. Dispatched in `MainActivity.dispatchKeyEvent()` before the ACTION_DOWN guard. Default implementation returns false. (`MainActivity.kt`)
- **Anti-chop auto-recovery** — 3-signal chop detection (dropped frames via AnalyticsListener, rendered frame stall via DecoderCounters, buffer health via bufferedPosition−currentPosition). 3-level recovery ladder: soft reset (seekToDefaultPosition), hard reset (stop/clearMediaItems/setMediaSource/prepare/play), nuclear reset (release player+thread, rebuild). 10s cooldown between attempts, staggered multi-slot recovery. Recovery fade mask hides visual glitches during reset. Emergency quality tier drops non-focused slots to 320p when any slot chops. (`multiview/MultiViewStallDetector.kt`, `multiview/PlaybackHealth.kt`)
- **Thread-isolated ExoPlayer instances** — Each MultiView slot gets its own `HandlerThread` with `setPlaybackLooper(thread.looper)`, preventing decoder stalls on one slot from starving others. Soft/hard/nuclear reset methods on `MultiViewPlayerManager`. Stream URLs stored for recovery without Fragment involvement. (`multiview/MultiViewPlayerManager.kt`)
- **Recovery fade mask** — Dark overlay (150ms fade-in) with optional gold spinner on MultiViewSlotView, shown during hard/nuclear reset to hide decoder glitches. Dismissed on `onRenderedFirstFrame` callback or safety timeout (3s hard, 5s nuclear). (`multiview/MultiViewSlotView.kt`)
- **Single player frame watchdog** — Polls `videoDecoderCounters.renderedOutputBufferCount` every 3s during STATE_READY. Forces hard reset (stop/prepare/play) if no new frames for 5+ seconds. Catches silent freezes that existing STATE_BUFFERING watchdog misses. (`player/OoustreamPlaybackFragment.kt`)
- **SurfaceView focus glitch fix** — Removed scaleX/scaleY animation on slot FrameLayouts (SurfaceView renders on separate hardware layer that doesn't scale with parent transforms). Removed `clipToOutline` on MultiViewSlotView (SurfaceView ignores view clipping, outline recomputation on background swap caused visual artifacts in 1+3 mode). (`multiview/MultiViewFragment.kt`, `multiview/MultiViewSlotView.kt`)

### Phase 8 — Audio Pipeline Audit + Watch Progress (v2.7.1)
- **AudioPipelineFactory** — Single source of truth for `DefaultRenderersFactory` shared by main player and MultiView. All downmix matrices (1→1, 2→2 passthrough, 3→2, 4→2, 5→2, 6→2, 8→2), `setEnableDecoderFallback(true)`, `EXTENSION_RENDERER_MODE_ON`, `setEnableAudioTrackPlaybackParams(true)`. Eliminates code duplication. (`common/AudioPipelineFactory.kt`)
- **Track selector hardening** — `setExceedRendererCapabilitiesIfNecessary(false)`, AAC-first MIME priority (matches stereo-only devices), `setTunnelingEnabled(false)` prevents bypassing audio processor chain. (`player/OoustreamPlaybackFragment.kt`)
- **Stage 2 audio fallback** — When `findAlternateAudioTrack()` returns null, auto-disables audio via `setTrackTypeDisabled(AUDIO, true)` and lets video continue playing. Shows codec unsupported overlay. (`player/OoustreamPlaybackFragment.kt`)
- **User track override protection** — `userTrackOverrideActive` flag prevents `onTracksChanged` from force-switching back to English after user manually selects a non-English track. Reset on channel switch/retry. `TrackPickerOverlay.onTrackSelected` callback sets the flag. (`player/OoustreamPlaybackFragment.kt`, `player/TrackPickerOverlay.kt`)
- **findAlternateAudioTrack hardening** — Added `isTrackSupported()` check to skip unsupported tracks in fallback loop. (`player/OoustreamPlaybackFragment.kt`)
- **isEnglishTrack tightening** — Replaced overly broad `startsWith("en")` with exact matches (`"en"`, `"eng"`, `"en-us"`, `"en-gb"`). Label matching uses `== "english"` instead of `contains("eng")`. (`player/OoustreamPlaybackFragment.kt`)
- **tuneToChannel state reset** — Resets `retryCount`, `audioFallbackAttempted`, `userTrackOverrideActive`, re-enables audio. Mutes player before `setMediaItem` and restores after `play()` to prevent audio pop on channel switch. (`player/OoustreamPlaybackFragment.kt`)
- **MultiView disabled track types fix** — All 4 `setDisabledTrackTypes` locations now preserve TEXT and METADATA disabled state. Previously only disabled AUDIO, accidentally re-enabling subtitle/metadata renderers on non-audio slots. (`multiview/MultiViewPlayerManager.kt`)
- **Preview player audio isolation** — `LivePreviewManager` now disables audio entirely at track selector level (`setTrackTypeDisabled(AUDIO, true)`), sets `handleAudioFocus = false`, and `volume = 0f`. Prevents FFmpeg decoder waste and audio focus conflicts. (`player/LivePreviewManager.kt`)
- **AudioLogger production error logging** — `logAudioError()` no longer gated behind `BuildConfig.DEBUG`, allowing codec failure diagnostics in release builds. `isFfmpegAvailable` cached via `lazy` val (reflection called once). (`common/AudioLogger.kt`)
- **Track picker codec labels** — Added FLAC, TrueHD, Vorbis to `formatCodecLabel()`. (`player/TrackPickerOverlay.kt`)
- **Stream stats audio row** — New audio stats line in StreamStatsOverlay showing bitrate, sample rate, and channel layout (Mono/Stereo/5.1/7.1). (`player/StreamStatsOverlay.kt`, `res/layout/overlay_stream_stats.xml`)
- **Logarithmic sleep fade** — Changed linear volume fade to `(1f - fadeProgress).pow(2)` for perceptually smooth volume reduction. Fast initial drop, slow final drop. (`player/SleepTimerManager.kt`)
- **External player position handoff** — `ExternalPlayerLauncher.launch()` accepts `positionMs` parameter. Passes `"position"` Long extra to VLC, `"position"` Int extra to MX Player. Call site in `OoustreamPlaybackFragment` passes `player?.currentPosition`. (`player/ExternalPlayerLauncher.kt`)
- **ProGuard FFmpeg keep rules** — `-keep class androidx.media3.decoder.ffmpeg.** { *; }` to prevent R8 from stripping reflection-accessed FFmpeg classes. (Jellyfin `org.jellyfin.**` rule removed in v3.7.0; libVLC `org.videolan.**` rule also gone.) (`app/proguard-rules.pro`)
- **Watch progress indicators** — Poster cards (VOD/Series) show watched badge (checkmark + dimmed) for completed content and gold progress bar for partially watched. Episode cards show same indicators with progress percentage. `PosterItem` extended with `watchCompleted`/`watchProgress` fields. `EpisodeRecyclerAdapter` accepts `watchProgressMap`. Progress refreshed on `onResume`. (`common/PosterPresenter.kt`, `series/EpisodeRecyclerAdapter.kt`, `series/SeriesDetailFragment.kt`, `series/SeriesDetailViewModel.kt`, `vod/VodFragment.kt`, `vod/VodViewModel.kt`, `vod/VodDetailFragment.kt`, `vod/VodDetailViewModel.kt`)
- **Batch watch progress query** — `WatchProgressDao.getProgressForIds()` and `WatchProgressRepository.getProgressForIds()` for efficient bulk lookup. (`data/local/dao/WatchProgressDao.kt`, `data/repository/WatchProgressRepository.kt`)
- **MultiView unlocked** — Removed "Coming Soon" dialogs from Home hero card and Live TV header icon. Both now navigate directly to `MultiViewFragment` via `MainActivity.navigateToMultiView()`. Device capability check (RAM >= 1.4GB) still gates visibility. (`home/HomeFragment.kt`, `livetv/LiveTvFragment.kt`)

### Hotfixes (v2.8.x)
- **Hero rotation divide-by-zero fix** (v2.8.1) — `startHeroRotation()` race condition: `featuredItems` could be replaced with empty list between size check and modulo. Fix: capture `size` as local val, use `getOrNull()` for safe access. (`home/HomeFragment.kt`)
- **VOD/Series grid IndexOutOfBoundsException fix** (v2.8.1) — Leanback `VerticalGridView` crashes with position -1 when `ArrayObjectAdapter.clear()` + `.add()` loop fires multiple layout notifications. Fix: replaced with atomic `setItems()` + `DiffCallback` in both VodFragment and SeriesFragment. (`vod/VodFragment.kt`, `series/SeriesFragment.kt`)
- **SafeAdapterUtils** (v2.8.1) — `safeReplaceAll()` for atomic adapter updates and `safeSetSelectedPosition()` with bounds checking. Applied to all Home screen rows (Continue Watching, For You, Trending, etc.). (`common/SafeAdapterUtils.kt`, `home/HomeFragment.kt`)
- **Favorites empty fallback** (v2.8.1) — Live TV, Movies, Series pages default to Favorites but now auto-select the first real API category when favorites is empty, instead of showing a blank screen. (`livetv/LiveTvViewModel.kt`, `vod/VodViewModel.kt`, `series/SeriesViewModel.kt`)

### Phase 9 — Watch History + Premium Home Redesign (v2.9.0)
- **New Episodes row** — SeriesTrackingEntity tracks last watched episode per series. NewEpisodeSyncWorker (6h periodic) compares against API via NewEpisodeDetector. Home row shows series with unwatched episodes (green "NEW" badge + gold count). (`data/local/entity/SeriesTrackingEntity.kt`, `data/local/dao/SeriesTrackingDao.kt`, `recommendation/NewEpisodeDetector.kt`, `recommendation/NewEpisodeSyncWorker.kt`, `home/NewEpisodesPresenter.kt`)
- **Watch It Again row** — Home row showing completed content (>95% watched) for easy rewatching. Deduped by COALESCE(seriesId, streamId). Gold checkmark badge. (`home/WatchItAgainPresenter.kt`)
- **Continue Watching enhancements** — Episode badge ("S1 E5") for series, time remaining ("Nm left") on cards. Progress bar 3→4dp. (`home/ContinueWatchingPresenter.kt`, `res/layout/item_continue_watching.xml`)
- **Clear Watch History** — Settings option to truncate watch_progress and series_tracking tables. (`settings/SettingsFragment.kt`, `settings/SettingsViewModel.kt`)
- **Premium poster card redesign** — 120×180dp → 180×270dp, 14dp corners, steeper gradient overlay, focus-revealed metadata line + micro-CTA ("▶ Watch"/"▶ Details") with slide-up animation, shimmer loading via ShimmerFrameLayout, focus scale 1.06→1.08x. (`common/PosterPresenter.kt`, `res/layout/item_poster_card.xml`, drawables)
- **Section card redesign** — 280×140dp → 320×160dp, glass border stroke (1dp #0DFFFFFF), shimmer accent line (3dp gold), CTA turns gold on focus. (`home/SectionCardPresenter.kt`, `res/layout/item_section_card.xml`)
- **Neighbor dimming** — BrowseCardFocusHelper spotlight effect: focused card alpha 1.0, ±2 cards 0.65, distant 0.50. 250ms animated, 100ms debounced. Applied to all 8 home rows. (`common/BrowseCardFocusHelper.kt`)
- **Row header highlighting** — Labels default white, turn gold (#FFC107) when any card in that row is focused. (`home/HomeFragment.kt`, `res/layout/fragment_home.xml`)
- **Track picker fix** — TrackPickerOverlay registers Player.Listener for onTracksChanged while visible, auto-refreshes track list after channel/episode switch. (`player/TrackPickerOverlay.kt`)
- **New app icon** — Cyan aurora TV icon across all mipmap densities + adaptive icon foreground. New branded TV banner for Fire TV home screen.
- **All card layouts resized** — CW, NE, WA, FY cards all 180×270dp with 14dp corners for consistency.

### Phase 10 — Streaming Cinema Experience (v3.0.0)
- **Hero Trailer Auto-Play** — After 4s dwell on hero item, muted VOD preview fades in over backdrop. ExoPlayer with TextureView, `resize_mode="zoom"` for full-bleed, seeks past 2min of logos. 15s max preview. Cross-protocol redirects enabled for IPTV 302s. Overlays/gradients fade out during playback, restore on release. Skip on low-memory devices. (`home/HomeFragment.kt`, `res/layout/fragment_home.xml`)
- **D-pad Hero Navigation** — Left/right on hero buttons cycles through featured items, releases active preview, resets hero rotation. (`home/HomeFragment.kt`)
- **Parallax Hero Scroll** — Hero backdrop moves at 40% scroll speed (`translationY = -scrollY * 0.4f`) with `clipChildren="true"` to prevent bleed. (`home/HomeFragment.kt`, `res/layout/fragment_home.xml`)
- **Time-of-Day Aurora Theming** — Aurora orb colors shift by time bucket: warm amber (morning), cool blue/teal (afternoon), deep purple/crimson (evening), near-black (night). Animated transitions via `ValueAnimator.ofArgb()`. (`common/AuroraBackgroundView.kt`)
- **Enhanced Aurora Visibility** — Orb alpha boosted ~2x (140/110/100), larger radii (0.7/0.6/0.65), more saturated palette colors for TV-visible atmospheric lighting. (`common/AuroraBackgroundView.kt`)
- **Quick Tune Channel Strip** — Circular 56dp channel logos with name labels in HorizontalGridView. Priority: personalized watch data → favorite live channels → first 20 live streams. Gold ring on focus, 1.1x scale. `centerInside` scaleType with 6dp padding for proper logo display. (`home/ChannelStripPresenter.kt`, `res/layout/item_channel_strip.xml`, `home/HomeViewModel.kt`)
- **"Because You Watched" Rows** — Up to 3 personalized rows seeded by recently watched VOD/series. Genre/cast overlap scoring (60% genre, 40% cast) via `getVodInfo()` API. Searches all VOD (40 random candidates) for variety, not just same category. Series use existing genre/cast fields. (`recommendation/RecommendationEngine.kt`, `home/HomeFragment.kt`, `home/HomeViewModel.kt`)
- **Live Sports Banner** — Full-width rotating banner showing live sports events. EPG-driven, auto-advances every 6s. Sports channels detected via `ChannelNameParser`. Personalized sort by channel scores. (`home/LiveSportsBannerView.kt`, `res/layout/view_live_sports_banner.xml`, `home/HomeViewModel.kt`)
- **Smart Trending Algorithm** — Replaced "recently added" sorting with composite score: Rating (50%, TMDB 0-10 normalized) + Recency (30%, logarithmic decay) + User Affinity (20%, from watch history category counts). Applied to both Trending Movies and Trending Series. (`home/HomeViewModel.kt`)
- **EPG Base64 Cache Fix** — `EpgCacheRepository` now applies `decodeBase64()` on cache reads, fixing stale pre-fix entries that showed raw base64 in sports banner. (`data/repository/EpgCacheRepository.kt`)
- **EPG Freshness Overhaul** — Cache TTL reduced 30min→5min. `forceRefresh(streamId)` bypasses cache when no current program found. Playback loop refreshes EPG every 5 minutes and force-refreshes from server when all cached programs are in the past. Prevents stale EPG showing wrong program info. (`data/repository/EpgCacheRepository.kt`, `player/OoustreamPlaybackFragment.kt`)
- **Live TV Auto-Retry on STATE_ENDED** — Live streams that hit STATE_ENDED (server connection drops) now auto-retry after 1s instead of freezing. Logged as `LIVE_STREAM_ENDED` event. (`player/OoustreamPlaybackFragment.kt`)
- **Favorites Live TV Logo Fix** — List mode uses `ChannelDisplayHelper.loadLogo()` with 48dp container, `centerInside` scaleType, and initials fallback — matching Live TV screen style. (`favorites/FavoritesAdapter.kt`, `res/layout/item_favorite_list.xml`)

## Deferred Features (Future Updates)

These features were scoped but deferred for a future release:

### #22 Graceful Offline Degradation
- Cache last-loaded category/channel lists for offline browsing
- Show cached EPG data when network unavailable
- Queue favorite toggles for sync when reconnected
- Estimated effort: Medium

### #23 Android TV Home Screen Integration (Watch Next + Channels API)
- Publish "Continue Watching" items to Android TV home screen Watch Next row
- Create branded Ooustream channel with recommended content
- Use TvProvider + PreviewChannelHelper APIs
- Estimated effort: Large (5+ days)

### #25 Multi-Profile Family Management
- Up to 5 user profiles per account
- Per-profile watch history, favorites, recommendations
- Profile switcher on home screen
- Estimated effort: Large (5+ days)

### #30 Multi-Server Quick Switch
- Save multiple Xtream Codes server credentials
- Quick-switch between servers without re-login
- Per-server favorites and watch history
- Estimated effort: Medium

### #32 Firebase Cloud Sync
- Sync favorites, watch progress, and preferences across devices
- Firebase Realtime Database or Firestore backend
- Conflict resolution for multi-device usage
- Estimated effort: Large (5+ days)

### #34 Secure Guest Mode
- Limited-access guest profile (no favorites, no history persistence)
- Auto-expire after configurable timeout
- Restricted category access
- Estimated effort: Medium

### Phase 11 — Mobile Touch Overhaul (v3.2.0)
- **Player touch gestures** — GestureDetector on OoustreamPlaybackFragment (phone only): single tap toggles controls, double tap play/pause, horizontal fling seeks ±10s (VOD/Series) or zaps channels (Live). (`player/OoustreamPlaybackFragment.kt`)
- **Responsive card sizing** — Phone poster cards reduced from 180×270dp to 110×165dp. Created `values-sw320dp/dimens.xml` for small phones (100×150dp). Section cards also dimensioned. All item layouts use `@dimen/` references instead of hardcoded dp. (`values/dimens.xml`, `values-sw320dp/dimens.xml`, 6 item layout XMLs)
- **Ripple touch feedback** — `android:foreground="?android:attr/selectableItemBackground"` on 8 FrameLayout card roots (poster, continue watching, for you, new episode, watch again, section, trending, channel). Touch-triggered so invisible on TV.
- **Stats button in player controls** — "Stats" action button added to PlayerControlsBar (phone only, TV has MENU key), wired to `statsOverlay?.toggle()`. New `ic_stream_stats.xml` icon. (`player/PlayerControlsBar.kt`)
- **Track picker scrim dismiss** — `scrim.setOnClickListener { dismiss() }` for tap-outside-to-close on phones. (`player/TrackPickerOverlay.kt`)
- **Hero swipe gesture** — Horizontal fling on hero container rotates featured items (phone only). (`home/HomeFragment.kt`)
- **Minimum text sizes** — Extracted 8-9sp hardcoded text to `@dimen/text_badge` (11sp phone, 9sp TV) and `@dimen/text_micro` (10sp phone, 8sp TV) across 8 item layouts. Readable on phone screens.
- **MultiView touch support** — Tap slot to select + switch audio, long-press to open channel picker. Phones locked to landscape via `requestedOrientation`. (`multiview/MultiViewFragment.kt`)
- **Track picker responsive width** — Panel width extracted to `@dimen/track_picker_width` (260dp phone, 320dp tablet/TV). Animation uses `resources.getDimension()`. (`overlay_track_picker.xml`, `player/TrackPickerOverlay.kt`)
- **Phone color adjustments** — `text_secondary` boosted from `#9CA3AF` to `#C0C8D3`, `text_muted` boosted for daylight readability. TV keeps dim originals via `values-television/colors.xml`.
- **VerticalGridView crash fix** — Replaced `setItems(list, DiffCallback)` with `setItems(list, null)` (atomic `notifyDataSetChanged()`) to prevent position -1 crash from granular diff notifications. Selected position saved/restored with bounds clamping. (`vod/VodFragment.kt`, `series/SeriesFragment.kt`)

### Phase 12 — Parental Controls: Category-Level Blocking (v3.3.0)
- **BlockedCategoryEntity + DAO** — Room entity with composite PK (section + categoryId), Flow-based queries, batch insert/delete. (`data/local/entity/BlockedCategoryEntity.kt`, `data/local/dao/BlockedCategoryDao.kt`)
- **DB Migration v10→v11** — Non-destructive migration adds `blocked_categories` table. (`di/DatabaseModule.kt`)
- **ContentFilterManager** — @Singleton filtering engine with in-memory `ConcurrentHashSet` kept in sync via Room Flow. O(1) per-item `isBlocked()` checks. `filterCategories()` and `filterContent()` methods used by all ViewModels. Respects `isEnabled` and `isTemporarilyUnlocked()`. (`parental/ContentFilterManager.kt`)
- **AdultCategoryDetector** — Regex-based detection of adult categories (adult/xxx/18+/late night/erotic/x-rated/nsfw/mature). Used for "Block All Adult" action and auto-block on first PIN setup. (`parental/AdultCategoryDetector.kt`)
- **ParentalControlManager upgrade** — Added 30-minute temporary unlock (in-memory, expires on app restart). Lockout upgraded from 3 attempts/30s to 5 attempts/60s. (`parental/ParentalControlManager.kt`)
- **Content filtering integration** — All ViewModels filter categories and content via ContentFilterManager: LiveTvViewModel (categories + channels), VodViewModel (categories + movies including Recently Added/New Releases), SeriesViewModel (categories + series), SearchViewModel (search results + trending), HomeViewModel (featured, trending movies/series, channel strip, live sports).
- **ParentalSettingsFragment** — Full settings UI with 3 tab buttons (Live TV/Movies/Series) showing blocked count badges, RecyclerView category list with toggle switches (green=allowed, red=blocked), blocked categories sorted to top with strikethrough + BLOCKED badge. Quick actions: Block All Adult, Allow All, Change PIN. D-pad navigable. (`parental/ParentalSettingsFragment.kt`, `parental/ParentalSettingsViewModel.kt`, `parental/CategoryToggleAdapter.kt`)
- **PIN → Settings navigation** — ParentalPinFragment now navigates to ParentalSettingsFragment on unlock (instead of popping back). First-time PIN setup auto-blocks adult categories across all sections.
- **Settings status indicator** — Parental Controls entry in SettingsFragment shows "ON" or "OFF" status, updates on resume.

### Phase 13 — Error Logging & Customer Diagnostics (v3.3.0)
- **StreamDiagnosticLogger** — @Singleton rolling file logger. Writes structured entries (`HH:mm:ss.SSS [CATEGORY/LEVEL] message`) to `filesDir/diagnostics/`. 30-min rotation, 5MB max, 3 files retained (90 min history). Device info header with Xtream username + ANDROID_ID for customer identification. URL credential masking. Export to single .txt. (`common/StreamDiagnosticLogger.kt`)
- **ExoPlayerDiagnosticListener** — Player.Listener + AnalyticsListener logging state changes, errors (5-line stack trace), first frame rendered, dropped frames (>3), decoder init (video/audio HW/SW), video size, bandwidth (30s throttle), track changes. Channel name updated on switch. (`player/ExoPlayerDiagnosticListener.kt`)
- **PlaybackHealthMonitor** — Coroutine-based periodic monitor: buffer health every 15s, memory every 60s. Black screen detection: polls renderedOutputBufferCount every 3s, logs after 3s of no new frames with decoder info, surface validity, audio state, buffer state. Auto-logs recovery when frames resume. (`player/PlaybackHealthMonitor.kt`)
- **SendDebugLogManager** — Packages diagnostic logs + crash logs into single .txt, uploads to Firebase Storage with QR code reference (TV) or email intent (phone). Log headers include Xtream username + ANDROID_ID for customer identification. Firebase metadata includes username, device_id, ref_id. Storage path: `debug-logs/{date}-{username}-{refId}.txt`. (`common/SendDebugLogManager.kt`)
- **NetworkMonitor diagnostic integration** — Network connect/disconnect/capability changes logged to StreamDiagnosticLogger. WiFi signal strength (dBm) via WifiManager. (`common/NetworkMonitor.kt`)
- **Player integration** — ExoPlayerDiagnosticListener + PlaybackHealthMonitor registered on player creation, channel name updated on tuneToChannel, health monitor stopped on onDestroyView. (`player/OoustreamPlaybackFragment.kt`)
- **Settings: Send Debug Log** — New action in SettingsFragment with confirmation dialog, optional issue description input, opens email chooser with pre-filled report. (`settings/SettingsFragment.kt`)
- **App startup logging** — StreamDiagnosticLogger wired into NetworkMonitor at app start, APP_START event logged with version. (`OoustreamApp.kt`)

### Reading crashes/ANRs off a stick over adb (no customer export needed)
- **`run-as` does NOT work.** The shipped build is not debuggable (`run-as: package not debuggable`)
  and the manifest sets `android:allowBackup="false"`, so `filesDir` — `crash_log.txt` and
  `diagnostics/*.log` — is **unreachable over adb**. Those are only readable through the app's own
  Settings → Crash Logs / Send Debug Log UI. Don't plan a triage around `adb ... cat files/...`.
- **The adb route is `adb shell "dumpsys dropbox --print"`.** Filter `data_app_anr` / `data_app_crash`
  plus `Package: com.ooustream.iptv`, then pull the `"main" prio` thread — and scope the extraction to
  the ooustream `Cmd line:` block, because an ANR entry contains a thread dump for EVERY process (a
  naive grep for our frames picks up background threads and misattributes the stall).
- **Dropbox survives reboots; logcat does not.** A stick that rebooted before you connected has empty
  `-b crash` / `-b events` buffers but intact dropbox history. Check `/proc/uptime` first.
- **But dropbox retention on these sticks is only ~1 hour.** It caps at 1000 entries, and
  `com.amazon.device.services` floods it with `system_app_wtf` — measured **993 entries in ~48
  minutes** on .84, which evicted every ooustream ANR recorded earlier the same day. So *capture
  immediately*; "no ooustream entries" may just mean the window rolled past them, NOT that there were
  no ANRs. Always print the oldest surviving timestamp before concluding anything from an empty result.
- Unlike `crash_log.txt`, dropbox entries **are** version-stamped (`Package: com.ooustream.iptv v97
  (4.2.9)`) — trust that field. Their headers also carry `AppLaunchType`, `TimeSinceAppLaunch`,
  `TimeSinceReboot`, `/proc/pressure/memory` and a per-process CPU table, which is usually what
  distinguishes "our bug" from "this box is thrashing".
- **ANRs read as "crashes" to users.** Twice now (v4.2.7, v4.2.10) a "the app keeps crashing" report
  turned out to be `Input dispatching timed out … Waited 5000ms for KeyEvent` with zero
  `data_app_crash`. Check which one it is before hunting for an exception.

### Debug-Log Triage Reference (reading customer `Repport.docx` exports)
Conventions for interpreting the exported debug report so customer reports aren't misdiagnosed:
- **The `RECENT CRASH LOG` section is NOT version-stamped.** It's a rolling file (`CrashLogger`) that survives app updates. The report **header** (`App: 3.8.0`) shows only the version installed *at export time*, NOT the version each crash ran on. Always line each `CRASH <date>` up against the ship dates in "Version Release History" before blaming the current build. (Real case: a customer on 3.8.0 had 5 `vod_grid` "Invalid item position -1" crashes that were all actually on 3.7.12, every one before the v3.7.13 fix shipped.) Only the per-session `DIAGNOSTIC LOG` blocks (which print `App Version:` in their header) tell you what version a given session ran on.
- **Buffering diagnosis — refill time is the signal, not the bandwidth estimate.** `BUFFER_COMPLETE took=Nms` is how long a `BUFFERING→READY` refill took. Consistent 13–15s refills while `event=BANDWIDTH estimate=` peaks at 9–11Mbps means the estimate is catching bursts but **sustained throughput is low/unstable** = customer-side network bottleneck, not a device/app defect. Confirm with: `fps=24` when buffer is full but `fps=1–2` only when buffer is near-empty (`dropped=0`) → decoder is fine, player is starved. IPTV VOD/series are single-bitrate (no ABR rung to drop to), so a shrinking pipe can only buffer→drain→rebuffer. `DEVICE_TIER ... goodMtk=true` (e.g. mt8696/AFTKA) rules out a hardware-capability cause.
- **Repeated `AUDIO_UNDERRUN` / `AUDIO_DISABLED` / `AUDIO_SINK_ERROR` usually ride on top of starvation** — the audio fallback ladder reacting to data not arriving in time (plus occasional source-stream timestamp discontinuities). Fix throughput first before treating these as an audio bug.
- **`EPG_EMPTY` spam for all live channels is cosmetic/data, not a crash** — either a server-side EPG gap for that account or a fetch issue; never the cause of a crash/buffering report.
- **`Playback init: step=… type=… elapsedMs=… runs=…`** (added v4.2.9+, appears as the first line of a
  `CRASH` entry) — breadcrumb from `PlaybackInitTrace` naming which section of the ~1400-line
  `OoustreamPlaybackFragment.onViewCreated` was executing. Read it BEFORE the stack trace: a raw
  obfuscated line inside that method has proven **not resolvable** — the Nawfatla1 NPE decoded (via an
  authentic rebuilt v4.2.8 mapping) to `ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)`, a
  statement containing no null dereference, while the stack's top frame was `onViewCreated` itself.
  Attribution inside this method is unreliable; do not name an expression from it. (An earlier note
  blamed R8 merging the ~12 identical `addView` statements — that was checked and is FALSE, all 12
  get distinct mapping entries. Don't repeat it.) **`step=complete` means the fault was NOT in view
  init** and the frame was misattributed — look elsewhere. `runs=` >1 on a single session means
  onViewCreated re-entered (fragment recreated), which is itself a lead.
- **A blind 30.0-second `BUFFERING → IDLE` cadence in a pre-v4.2.9 log is the app tearing itself
  down, not the stream dying** — `STALL_TIMEOUT_VOD_MS`. Count the gaps: if they are all exactly
  30.0s, that is `startStallDetector()` discarding partial buffering on a slow-but-working load.
  Fixed in v4.2.9 (progress-gated). On v4.2.9+ the same symptom logs `SOURCE_STALL` instead, which
  only fires when `bufferedPosition` is genuinely static.
- **An app update is not a crash.** Before v5.2.4 an update that landed while the app was on screen
  was logged as `UNCLEAN_SHUTDOWN` and copied into the crash log: the giveaway is an entry whose
  `version=` (the dead session's) differs from the version in its own header. v5.2.4+ logs
  `APP_UPDATED from= to=` in the diagnostic log only.
- **Pre-v5.2.4, one death could appear many times.** Identical `UNCLEAN_SHUTDOWN` entries (same
  `screen=` and `sessionLasted=`) about 16 minutes apart are ONE dead session re-reported by every
  background (WorkManager) wake. Count distinct sessions, not entries. Fixed in v5.2.4.
- **`WATCH_HISTORY_PRUNED` runs once per process.** A stick whose process stayed alive across a
  provider id change prunes on its first launch after the next update, so it reads as "the update
  wiped my history" when the cause was the id change (the pruner is identical 5.2.0–5.2.3). v5.2.4
  logs `WATCH_HISTORY_PRUNE_SKIPPED` instead when ≥3 and ≥50% of the history ids vanish at once.
- **Check `ADULT_GUARD items vod=` first on an ANR / low-memory wave.** On 2026-11-04 the provider's
  adult movie categories went 69k → 125k titles in an evening and the whole catalogue was re-imported
  (135k non-adult movies, 34.5k series "Recently Added"). Heap-full ANRs followed. Since the 2026-11-05
  working-tree fix: adult rows never enter `CatalogCache` (so not in Search/Home/Spotlight), the guard keeps
  sorted IntArrays in `filesDir/adult_content_guard.bin`, movie lists are streamed + slimmed
  (`VodListReader.Slimmer`), and the Movies/Series grids show the first 3,000 with a "use the search icon"
  note. Plan + measurements: `tasks/todo.md`.
- **Micro-rebuffers are the heap, not the pipe.** A burst of `BUFFER_COMPLETE took=` under ~200ms with
  `FRAMES_DROPPED rate=` above 10/s, `AUDIO_UNDERRUN`, and `SYSTEM/MEMORY free=0MB` (the ANR trace's
  `Heap: 0% free`) is the garbage collector stalling the player, not the network — the slow-connection tip
  fired on exactly that for kiarawil (2026-11-07). Read `BUFFER_CONFIG maxHeap= vodTargetBytes=` (v5.2.6)
  next to the title's bitrate. And `PROCESS_EXIT reason=LOW_MEMORY importance=400` is background reclaim
  the user never saw — not a crash (no longer mirrored to the crash log since v5.2.6).
- **Radio channels have no video track.** A live channel with only an audio track (the "Radio:"
  categories, AAC ~172 kbps) never logs `DECODER_INIT` video or a first frame. Before v5.2.4 the
  frame watchdog read that as a frozen picture and ended in a false "format not supported".

### Hotfixes (v3.3.x)
- **Software video decoder fallback** (v3.3.2) — Frame watchdog auto-switches to software AVC decoder (`c2.android.*`/`OMX.google.*`) when hardware decoder fails to render frames. `rebuildPlayerWithSoftwareDecoder()` preserves position, listeners, glue. `AudioPipelineFactory.createSoftwareVideoRenderersFactory()` uses custom `MediaCodecSelector` that filters to software-only for video, keeps all decoders for audio.
- **AC3/EAC3 FFmpeg audio fallback** (v3.3.3) — Fixes infinite crash loop on mt8695-based Fire TV Sticks (AFTSSS) where hardware MediaCodec falsely claims AC3/EAC3 `format_supported=YES` but crashes at runtime with `MediaCodecAudioRenderer error` (code 5001). Root cause: `onTracksChanged` re-enabled audio immediately after Stage 2 fallback disabled it (line `setTrackTypeDisabled(AUDIO, false)` in the English auto-select block). Three-stage audio recovery: (1) alternate track (different codec, prefer English), (1.5) `rebuildPlayerWithFfmpegPreferred()` — rebuilds ExoPlayer with `EXTENSION_RENDERER_MODE_PREFER` so FFmpeg handles AC3/EAC3 instead of hardware, (2) disable audio entirely. `audioDisabledByFallback` flag prevents `onTracksChanged` from undoing Stage 2. `isAudioDecoderError()` broadened to check `error.message` for "MediaCodecAudioRenderer". Core player listener (`corePlayerListener`) extracted to field for reuse across player rebuilds via `attachPlayerListener()`. (`player/OoustreamPlaybackFragment.kt`, `common/AudioPipelineFactory.kt`)
- **Faster software video decoder fallback** (v3.3.4) — Frame watchdog tuned for faster black screen recovery on devices without HEVC hardware support (mt8695). Interval 3s→2s, frozen threshold 5s→3s, software fallback on first failure instead of waiting for 2 (`SOFTWARE_FALLBACK_THRESHOLD` 2→1). Total recovery: ~5s instead of ~18s.

### Resource Qualifier Structure
- `values/` — Phone defaults (360dp+)
- `values-sw320dp/` — Extra-small phones (320-359dp)
- `values-sw600dp/` — Tablets (600dp+)
- `values-television/` — Android TV (Fire TV Stick)
- `layout-television/` — TV-only layouts (activity_main sidebar variant)

## Key Files (Most Modified)
1. `MainActivity.kt` — sidebar, transitions, deep links, MultiView navigation, onFullKeyEvent dispatch
2. `HomeFragment.kt` — onboarding, sidebar, For You row, For You Live Now row, pre-warming, MultiView hero card, hero swipe gesture (mobile)
3. `OoustreamPlaybackFragment.kt` — ExoPlayer + AudioPipelineFactory init, audio-only, quality policy, analytics, Watch Next, channel banner, series complete, seek feedback overlays, cinematic scrim, WatchSessionLogger, SmartEpgFiller, stall detector, frame watchdog, three-stage AC3/EAC3 audio fallback (alternate track → FFmpeg rebuild → disable audio), software video decoder fallback (`rebuildPlayerWithSoftwareDecoder`), FFmpeg audio rebuild (`rebuildPlayerWithFfmpegPreferred`), `audioDisabledByFallback` flag, `corePlayerListener` field + `attachPlayerListener()`, `cueListener` field + `attachCueListener()` (v3.6.3 — re-attach on all rebuilds), user track override protection, low-memory buffers, friendly error messages, mobile touch gestures (GestureDetector), VOD resume via `setMediaItem(item, positionMs)`. **v3.7.0 removals:** all libVLC methods/fields/crash-guard/swap code deleted; class no longer implements `KeyEventHandler`; `onKeyEvent` gone (libVLC-only); subtitle pipeline self-test + `SUBTITLE_FIRST_CUE` / `SUBTITLE_PICKED` retained.
4. `OoustreamPlaybackGlue.kt` — ALL key handling (DPAD, media buttons, channel zap, seek, back), gold-tinted action icons, Back-dismisses-controls fix
5. `OoustreamDatabase.kt` — v11, WatchAnalytics + SearchIndex + ChannelWatchLog + ChannelScore + EpgPattern + BlockedCategory entities
6. `PlayerViewModel.kt` — analytics recording, stream URL building, Watch Next suggestions (RecommendationEngine), NonCancellable saveProgress
7. `ChannelPresenter.kt` — channel list items with debounced focus effects for scroll perf
8. `LiveTvFragment.kt` — category/channel lists, debounced EPG loading, preview player, SmartEpgFiller for channel EPG text, MultiView icon. Preview panel (`previewContainer`) is deliberately **not** D-pad focusable (v3.6.4) — making it focusable on channel click stole focus from the channel item and caused the cursor to disappear. Fullscreen flow is "second OK on same channel" only.
9. `VodFragment.kt` / `SeriesFragment.kt` — ContentInfoHelper for long-press info overlay
10. `common/ContentInfoHelper.kt` — reusable long-press info overlay wiring for any fragment
11. `player/TrackPickerOverlay.kt` — audio/subtitle track picker slide-in panel. Primary entry point `show(player: Player)` for Media3 ExoPlayer. The `showCustom(audio, subs, onAudioSelect, onSubtitleSelect)` path was added in v3.6.6 for libVLC but is unused as of v3.7.0 (libVLC removed) — kept in place as dead-but-harmless code for potential future non-ExoPlayer backends.
12. `player/PlayerControlsBar.kt` — custom controls bar with action buttons (Tracks, Aspect, External Player, etc.)
13. `update/UpdateFragment.kt` — OTA update screen (fixed 2-slot GuidedStep layout). Calls `manifest.resolveDownloadUrl()` (v3.6.2) to pick the right APK per device ABI. `update/UpdateManifest.kt` — data class with `download_url`, `download_url_arm64`, `download_url_arm32` + `resolveDownloadUrl()` helper that reads `Build.SUPPORTED_ABIS[0]`. `update/UpdateService.kt` — `MAX_APK_SIZE=400MB` (raised from 100MB in v3.6.1 after Media3 1.9.0 + libVLC bloat).
14. `speedtest/SpeedTestService.kt` — ping + download speed test against IPTV server
15. `epg/SmartEpgFiller.kt` — 3-tier EPG resolution (real → pattern → rule), pattern learning
16. `epg/ChannelNameParser.kt` — 60+ network recognition, content type inference from channel names
17. `recommendation/ChannelRecommendationEngine.kt` — on-device channel scoring (frequency × recency × duration)
18. `recommendation/WatchSessionLogger.kt` — silent Live TV session logging (>30s threshold)
19. `common/AudioLogger.kt` — audio diagnostic logging (OOUSTREAM_AUDIO tag), FFmpeg verification (lazy-cached), release-build error logging
20. `common/AudioPipelineFactory.kt` — shared DefaultRenderersFactory with all downmix matrices (1-8ch), decoder fallback, FFmpeg extension mode. Three variants: `createRenderersFactory()` (MODE_ON, hardware first), `createFfmpegPreferredRenderersFactory()` (MODE_PREFER, FFmpeg first — for broken hardware AC3/EAC3), `createSoftwareVideoRenderersFactory()` (software-only video)
21. `player/AudioStatusOverlay.kt` — top-right audio status indicator (no audio, unsupported codec)
22. `common/CrashLogger.kt` — global crash logger, saves traces to file for customer troubleshooting
23. `search/SearchFragment.kt` — Aurora Cinema search UI with filter tabs, trending, voice search
24. `search/SearchBarFocusAnimator.kt` — gold-glow animated search bar
25. `player/ExternalPlayerLauncher.kt` — intent-based launch to VLC/MX Player/Kodi/system default with position handoff
26. `multiview/MultiViewFragment.kt` — multi-screen live TV player, layout switching, focus management, key handling
27. `multiview/MultiViewPlayerManager.kt` — up to 4 ExoPlayer instances, audio slot management, resolution caps, thread isolation, soft/hard/nuclear reset, emergency quality
28. `multiview/MultiViewSlotView.kt` — programmatic slot view with channel badge, LIVE dot, audio indicator, recovery fade mask
29. `multiview/MultiViewStallDetector.kt` — 3-signal chop detection (dropped frames, frame stall, buffer health), 3-level recovery ladder, watchdog timer, health StateFlow
30. `multiview/PlaybackHealth.kt` — PlaybackHealth enum (SMOOTH/SLIGHT_STUTTER/CHOPPING/FROZEN/DEAD), RecoveryAction enum
31. `multiview/ChannelPickerDialogFragment.kt` — dual-pane category/channel picker dialog
32. `multiview/MultiViewViewModel.kt` — layout mode, slot states, audio/focus tracking
33. `data/UserPlanManager.kt` — Pro plan detection (maxConnections >= 4), device capability check
34. `home/MultiViewHeroPresenter.kt` — Home screen MultiView promotional card
35. `common/BrowseCardFocusHelper.kt` — neighbor dimming + row header gold highlight utility
36. `home/NewEpisodesPresenter.kt` — New Episodes row presenter with green/gold badges
37. `home/WatchItAgainPresenter.kt` — Watch It Again row presenter with checkmark badge
38. `recommendation/NewEpisodeSyncWorker.kt` — periodic new episode detection worker

## Source File Inventory (214 Kotlin files, 60 XML layouts)

### By Package
| Package | Files | Key Components |
|---------|-------|----------------|
| `account/` | 3 | AccountDashboardFragment, AccountViewModel, ConnectionGaugeView |
| `auth/` | 2 | AuthViewModel, LoginFragment |
| `backup/` | 5 | BackupFragment, BackupService, BackupViewModel, BackupData, ClearConfirmFragment |
| `common/` | 40 | NetworkMonitor, QualityPolicy, DpadSoundManager, AudioLogger, AudioPipelineFactory, CrashLogger, SessionIntegrityTracker, StreamDiagnosticLogger, SendDebugLogManager, ContentInfoHelper, ContentInfoOverlay, Presenters (Channel, Poster, Category, Skeleton), FocusBracketDrawable, GoldGlowFocusDrawable, AuroraBackgroundView, ProgressiveImageLoader, QuickSidebar, RemoteHintOverlay, ScreenPreWarmer, Extensions, BrowseCardFocusHelper, ChannelDisplayHelper, PhoneGuidedStepFragment, DeviceUtils, PhoneToolbarHelper, PhoneFeedback, ResumePlaybackHelper, DisplayHdr (v5.2.4) |
| `data/local/dao/` | 14 | FavoriteDao, WatchProgressDao, EpgCacheDao, SearchHistoryDao, CrashRecoveryDao, ContentCacheDao, WatchAnalyticsDao, SearchIndexDao, ChannelWatchLogDao, ChannelScoreDao, EpgPatternDao, SeriesTrackingDao, BlockedCategoryDao, VodCastDao |
| `data/local/entity/` | 16 | FavoriteEntity, WatchProgressEntity, EpgCacheEntity, SearchHistoryEntity, CrashRecoveryEntity, CachedCategoryEntity, CachedStreamEntity, WatchAnalyticsEntity, SearchIndexEntity, SearchIndexFts, ChannelWatchLogEntity, ChannelScoreEntity, EpgPatternEntity, SeriesTrackingEntity, BlockedCategoryEntity, VodCastEntity |
| `data/local/` | 1 | OoustreamDatabase (Room v10) |
| `data/` | 1 | UserPlanManager |
| `data/model/` | 12 | AuthResponse, Category, ContentType, EpgProgram, LiveStream, Series, SeriesInfo, StreamUrlBuilder, VodInfo, VodStream, XtreamCredentials |
| `data/remote/` | 4 | AuthInterceptor, SafeSeriesInfoDeserializer, XtreamApiService, VodListReader (streaming `get_vod_streams` reader + `Slimmer`, 2026-11-05) |
| `data/repository/` | 9 | AuthRepository, ContentRepository, ContentCacheRepository, CredentialStore, EpgCacheRepository, FavoriteRepository, PredictivePreFetcher, SearchIndexRepository, WatchAnalyticsRepository, FavoriteRemapper + FavoriteNameMatch (v5.2.4) |
| `di/` | 3 | AppModule, DatabaseModule, NetworkModule |
| `epg/` | 2 | ChannelNameParser, SmartEpgFiller |
| `epg/guide/` | 7 | EpgGridFragment, EpgGridViewModel, GuideModels (GuideProgram/GuideRowData/GuideEpgNormalizer), GuideTimelineController, GuideProgramLaneView, GuideTimeHeaderView, GuideRowAdapter |
| `favorites/` | 2 | FavoritesFragment, FavoritesViewModel |
| `home/` | 10 | HomeFragment, HomeViewModel, ContinueWatchingPresenter, ForYouPresenter, ForYouLivePresenter, MultiViewHeroPresenter, PaletteExtractor, SectionCardPresenter, NewEpisodesPresenter, WatchItAgainPresenter |
| `livetv/` | 2 | LiveTvFragment (phone + `ooustream://oldlive`), LiveTvViewModel; `livetv/bleed/` LiveFullBleedFragment + LiveFullBleedScreen (the TV Live TV screen since v5.2.0; LEFT/RIGHT on a channel steps category since v5.2.4) |
| `multiview/` | 14 | MultiViewFragment, MultiViewViewModel, MultiViewPlayerManager, MultiViewSlotView, MultiViewStallDetector, PlaybackHealth, SlotActionPopup, MultiViewAutoFillUseCase, MultiViewTopBarController, MultiViewBottomBarController, MultiViewLockedPopup, ChannelPickerDialogFragment, QrUpgradeDialogFragment, QrCodeGenerator |
| `onboarding/` | 1 | OnboardingOverlay |
| `parental/` | 7 | ParentalControlManager, ParentalPinFragment, ParentalViewModel, ContentFilterManager, AdultCategoryDetector, ParentalSettingsFragment, ParentalSettingsViewModel, CategoryToggleAdapter |
| `player/` | 20 | OoustreamPlaybackFragment, OoustreamPlaybackGlue, PlayerViewModel, PlayerControlsBar, PlayerControlsManager, TrackPickerOverlay, ChannelBannerOverlay, ChannelZapOverlay, ChannelListHolder, WatchNextOverlay, SeriesCompleteOverlay, SeekFeedbackOverlay, AudioStatusOverlay, AudioOnlyOverlay, SlowConnectionTipOverlay (v5.2.4), StreamStatsOverlay, ExternalPlayerLauncher, LivePreviewManager, BufferConfigs, SleepTimerManager, ExoPlayerDiagnosticListener, PlaybackHealthMonitor (TrackSelectionHelper deleted in v4.0.0 — dead code) |
| `recommendation/` | 7 | ChannelRecommendationEngine, RecommendationEngine, ScoreRefreshWorker, WatchSessionLogger, NewEpisodeDetector, NewEpisodeSyncWorker, VodCastBackfillWorker |
| `search/` | 5 | SearchFragment, SearchViewModel, SearchBarFocusAnimator, SearchChipPresenter, TrendingRankPresenter |
| `series/` | 7 | SeriesFragment, SeriesViewModel, SeriesDetailFragment, SeriesDetailViewModel, EpisodeCardPresenter, EpisodeRecyclerAdapter, SeasonTabPresenter |
| `settings/` | 3 | SettingsFragment, SettingsViewModel, SettingsConfirmFragment |
| `speedtest/` | 3 | SpeedTestFragment, SpeedTestService, SpeedTestViewModel |
| `splash/` | 1 | IntroSplashFragment |
| `update/` | 4 | UpdateFragment, UpdateService, UpdateViewModel, UpdateManifest |
| `vod/` | 4 | VodFragment, VodViewModel, VodDetailFragment, VodDetailViewModel |
| Root | 2 | MainActivity, OoustreamApp |

## Layout Files (60 XML)
- **Fragments**: activity_main, fragment_account_dashboard, fragment_home, fragment_live_tv, fragment_login, fragment_multiview, fragment_search_aurora, fragment_series, fragment_series_detail, fragment_speed_test, fragment_vod, fragment_vod_detail, fragment_epg_grid
- **Items**: item_category, item_channel, item_channel_skeleton, item_channel_picker, item_continue_watching, item_episode_card, item_epg_program, item_guide_row, item_for_you, item_for_you_live, item_hero_multiview_card, item_new_episode, item_poster_card, item_poster_skeleton, item_search_chip, item_search_section_header, item_section_card, item_sidebar_shortcut, item_trending_rank, item_watch_again, item_watch_next_card, item_zap_channel
- **Overlays**: overlay_audio_only, overlay_binge_countdown, overlay_channel_banner, overlay_channel_zap, overlay_content_info, overlay_onboarding_step, overlay_player_controls, overlay_quick_sidebar, overlay_remote_hints, overlay_series_complete, overlay_stream_stats, overlay_track_picker, overlay_watch_next
- **Dialogs**: dialog_channel_picker, dialog_qr_upgrade
- **MultiView**: view_multiview_top_bar, view_multiview_bottom_bar
- **Utility**: include_screen_header, layout_row_header, view_channel_info_overlay

## Deployment
- **ADB (sideload)**: `adb connect <firestick-ip>:5555 && adb install -r app/build/outputs/apk/debug/app-armeabi-v7a-debug.apk` (or `app-arm64-v8a-debug.apk` — must match device ABI; AFTKRT and older Fire TV Sticks are `armeabi-v7a`).
- **GitHub Auto-Update**: App fetches `update.json` from repo root (`raw.githubusercontent.com`), compares `versionCode`, downloads the per-ABI APK via `UpdateService`. `UpdateService.MAX_APK_SIZE` is 400MB (v3.6.1). `UpdateManifest.resolveDownloadUrl()` (v3.6.2) reads `Build.SUPPORTED_ABIS[0]` and picks `download_url_arm64` or `download_url_arm32`, falling back to `download_url` for pre-v3.6.2 installs. Fallback `download_url` must always point at the armeabi-v7a APK — 64-bit devices can install 32-bit APKs, but 32-bit devices cannot install arm64 (fails with `INSTALL_FAILED_NO_MATCHING_ABIS -113`).
- **Primary test devices**: Fire TV Stick at 192.168.1.82, 192.168.1.84 (AFTKRT mt8696 — `armeabi-v7a`), Ooustick at 192.168.1.222.
- **A Fire TV pass is NOT sufficient sign-off.** Fire TV and Ooustick take *opposite* branches at every
  `DeviceUtils.isTV()` call (see "DEVICE CLASSIFICATION"). Any release touching UI, focus, navigation, or
  layout must be walked on an Ooustick too — v4.2.0 shipped Fire-TV-verified and bricked every Ooustick.

## DEVICE CLASSIFICATION (TV vs phone) — non-negotiable

Every TV-vs-phone branch in the app hangs off `DeviceUtils.isTV()` — **72 call sites across 37
files**. Getting it wrong on a set-top box is catastrophic, not cosmetic: the touch paths strip
`isFocusable` off every card (`TouchGridSetup.stripItemFocusForTouch`) and disable the quick sidebar,
leaving a D-pad user with no cursor and no menu.

**The Ooustick does NOT identify itself as a TV.** Allwinner H616 (`ro.hardware=sun50iw9p1`, model
`OOUSTICK`, droidlogic launcherH616, 1280x720 @ 213dpi → `sw540dp`):
- `mCurUiMode=0x11` (UI_MODE_TYPE_**NORMAL**) — Fire TV AFTKRT reports `0x14` (TELEVISION)
- declares **no** `android.software.leanback`, **no** `android.hardware.type.television`,
  **no** `android.hardware.touchscreen`

Rules:
1. **Never classify by `UI_MODE_TYPE_TELEVISION` alone.** `isTV()` ORs: leanback feature ‖ television
   feature ‖ uiMode television ‖ **no touchscreen**. The touchscreen test is the one that catches
   generic boxes — every certified phone/tablet must declare `FEATURE_TOUCHSCREEN`; a box cannot.
2. **Fail safe toward TV.** A TV-shaped UI is still usable by finger; a phone-shaped UI is unusable
   by remote. Phones are served by the separate Flutter app (`ooustream-mobile`).
3. **`-television` resource qualifiers are chosen by the OS from uiMode — Kotlin CANNOT change that.**
   The Ooustick still gets `values/` and `layout/` (phone) resources even with `isTV()` fixed.
   Therefore: **if a code path is gated on `isTV()`, its layout must be gated on `isTV()` too, never
   on the `-television` qualifier.** This is why `activity_main_tv.xml` lives in plain `layout/` and
   is selected at runtime — the phone `activity_main.xml`'s Material `BottomNavigationView` cannot
   inflate under the Leanback theme and hard-crashes `setContentView`.
4. **Before shipping any "mobile/touch UX" pass, ask which shipping devices get classified as phones,
   and test on an Ooustick — not just a Fire TV.** They take opposite branches. v4.2.0's phone touch
   overhaul bricked navigation on every Ooustick in the field for this exact reason.
5. `DEVICE_CLASS` is logged at startup (`OoustreamApp`) via `DeviceUtils.describe()` — a debug-log
   export now shows the raw classification signals, so a misclassified box self-identifies.

Known residual on Ooustick (accepted): still gets phone `values/` dimens (posters 110x165dp instead
of TV 180x270dp, hero 45% not 65%) and phone `layout/fragment_{vod,series,live_tv}.xml`, which
inflate a plain `RecyclerView` instead of a Leanback `VerticalGridView` — so focus-driven EPG loading
and preview-on-dwell don't fire on Live TV. Fix is the same de-qualification pattern as rule 3.

## Memory Constraints
Fire TV Stick has 1GB RAM. Total feature overhead: ~3-6MB. Audio-only mode saves memory by disabling video decoder. Low-memory buffer capping (BufferConfigs.forLowMemory()) for devices with memoryClass <= 128MB.

## Performance Patterns
- **Debounced focus effects**: ChannelPresenter defers expensive visuals (overlay drawables, scale animation, background resource inflation) behind 60ms delay — only lightweight background tint applied immediately during rapid D-pad scrolling
- **Debounced EPG loading**: LiveTvFragment delays EPG API calls by 400ms so fast-scrolling through channels skips intermediate loads
- **EPG cache**: 5-minute TTL in `EpgCacheRepository`. During live playback, periodic refresh every 5 minutes + force-refresh from server when no current program found in cache
- **Cached overlay drawables**: GoldGlowFocusDrawable and FocusBracketDrawable created once per view in onCreateViewHolder, reused via view tags
- **Sound throttling**: DpadSoundManager.playMove() throttled to max once per 80ms during rapid focus changes
- **VerticalGridView tuning**: `setAnimateChildLayout(false)` + `itemAnimator = null` for channel lists
- **Progressive image loading**: Low-res placeholder → dominant color extraction → full image load

## DB Version History
- v1-v4: Phase 1+2 (favorites, watch progress, EPG cache, search history, crash recovery, content cache)
- v5: Phase 3 (WatchAnalyticsEntity, SearchIndexEntity, SearchIndexFts)
- v6: Phase 4 (destructive migration — added columns; resets user data)
- v7: Continue Watching fix (completed/dismissed columns on watch_progress)
- v8: Phase 5 AI features (ChannelWatchLogEntity, ChannelScoreEntity, EpgPatternEntity — destructive, no users yet). Unchanged through v2.5.2.
- v9: poster_cache table (proper Migration, preserves user data)
- v10: series_tracking table (proper Migration, preserves user data)
- v11: blocked_categories table for parental controls (proper Migration, preserves user data)
- v12: vod_cast table (cast/director per movie, for actor/cast search). Proper Migration, additive (no user data touched).

### MANDATORY: Database Migration Rules
- **NEVER use destructive migration for new DB versions.** Users have real data (favorites, watch progress, series tracking) that must survive updates.
- Every new table or schema change MUST have an explicit `Migration(oldVersion, newVersion)` object in `DatabaseModule.kt` with the DDL SQL.
- `fallbackToDestructiveMigration()` remains ONLY as a safety net for ancient pre-v8 installs — it must NEVER be the primary migration strategy.
- All migrations are defined in `di/DatabaseModule.kt` and added via `.addMigrations(...)` before `.fallbackToDestructiveMigration()`.
- Test migrations by installing the old APK, creating data, then installing the new APK — verify favorites, watch progress, and series tracking survive.

## Version Release History

- **v5.3.3 (versionCode 123, released 2026-12-08) — MultiView restart rules + the 2026-12-06 parental /
  backup work.** Owner's go: "please ship this new release", after his MultiView test on .107.
  **(1) MultiView, a tile froze for good.** .107, four tiles, a 4-connection account with one stream on
  another TV: the provider closed the 4th tile's stream (decoder "Input EOS", 3 sockets for 4 tiles) and
  `MultiViewStallDetector.evaluateHealth()` returned unless the player was READY, so an ENDED tile kept its
  last frame and a green dot. Now `SlotLiveness` judges every state. **(2) The restart needed a gate.** With
  the tile restarting, the provider closed another stream for it, and so on; and a refused stream arrives as
  a player ERROR, which hard-reset with no question asked. `RestartGate` + `mayRestart` (see the MultiView
  section above). **(3) Dropped frames no longer restart a tile** (they did since v2.6.0): on .107 the three
  background tiles reported 50+ dropped frames a second with four 59.96 fps channels and were each hard-reset
  every 10s. Also `DROP_WINDOW_MS` 1s → 5s and the last full window's rate is carried (Media3 reports drops in
  batches of 50; the health flipped twice a second). **(4)** B3 fixed (`rebindAfterRecovery`); the tile's
  bottom gradient removed (owner: "remove the black film", it covered most of a small 1+3 tile: it was sized
  from the SCREEN height); an emptied tile is covered (owner: "the picture stayed").
  **(5) Parental / backup:** everything in "Parental filtering" below and `tasks/todo.md` (2026-12-06).
  **Device-verified, the released files (candidate build, sha256 9a70098b… arm64 / c2a6be61… armeabi), on .84
  (AFTKRT, parental ON) with .107 playing a channel = 5 streams wanted on 4:** installed over the test build,
  signed in; four tiles filled; 8s later tile 3 `source gone (ended)` → `HOLD_FULL active=4 max=4` → "No free
  connection" on the tile, the other three played 2 minutes with 0 recoveries; tile 4 removed → clean empty
  tile; the next recheck read `active=3` → RESTART → picture back in 1.5s. Cold start: Home complete inside
  30s with "For You — Live Now" present. 86 unit tests pass.
  **NOT verified:** the 1+3 / Dual / Triple layouts on screen (the gradient view no longer exists in any);
  four tiles on .107 with the final build (its run was on the build before (3): choppy at 9-19 fps per tile,
  which (3) does not cure, it only stops the resets); `HOLD_SUSPECTED`; the signal-lost retry through the
  gate; BUFFERING-static; a nuclear reset; the audio tile's stream ending; a panel that reports `active_cons`
  late or not at all; any blocked category actually hidden, the PIN re-lock, Restore / Clear All Data
  (needs the PIN on .84); Ooustick; phone. The first launch after the update on .84, minutes after the stick
  woke, took ~3 minutes to load the catalogue (picker empty, hero "Loading…"); a cold start right after took
  <30s. Not explained. **Seen, not changed:** the bottom bar's audio selector can put AUDIO on an empty tile;
  a paused MultiView (Home pressed) keeps its 4 sockets open; test key presses on .107 landed in the owner's
  own viewing (check the foreground screen before sending keys to a stick).

- **v5.3.2 (versionCode 122, 2026-11-30) — VLC stop/release off the main thread, silent-connection reconnect
  for files, Movies/Series lists page past 3,000.**
  **(1) The 5.3.1 ANR.** Crashlytics issue `32c92b78…` ("[libvlc.so] vlc_cond_wait", 18 events / 11 users on
  2026-11-29): main thread in `VlcEngine.stop → libvlc_media_player_stop → input_Close → vlc_join`, from the
  watchdog's `recover()` (8), Back / `onStop` (7), a zap (2) and the error dialog's Exit (1). Every libVLC
  stop ran on the main thread. Now `VlcEngine` RETIRES a stopped player: `detachViews` on main, then
  stop → release (and `LibVLC.release` on the final one) on its own `vlc-reaper-N` thread, and a fresh
  `MediaPlayer` is attached at once. The next `play()` waits for the retired player to close its connection
  (one-connection accounts), `REAP_WAIT_MS` = 1.5s at most. A stop that took ≥1s logs `SLOW_STOP ms=`.
  Rule: libVLC `stop()` / `release()` never run on the main thread.
  **(2) `VlcWatchdog.Verdict.SOURCE_SILENT`** (files only): started, read rate known, no byte for 8s, more
  than 180s from the end → reconnect at the position. From Fire Country S1E13 on .82 (2026-11-29): the
  connection went silent without closing and the 30s rule took 28s to reopen it. **Off for LIVE**
  (`SILENT_NEVER`): live bytes arrive in bursts with 8s+ gaps while the picture plays, and a test build
  reconnected FOX 5 every 15-35s until the error dialog. Events `SOURCE_SILENT` (logcat + diagnostic log).
  **(3) Movies / Series grids page instead of stopping at 3,000** (`common/GridPager.kt`, JUnit
  `GridPagerTest`; `TouchGridSetup.onPositionChanged`): one 3,000-card page, the next appended
  (`ArrayObjectAdapter.addAll`) when the cursor is within 60 cards of the end; the note reads "Showing 3,000
  of 14,936 titles. Keep scrolling for more…". A new category or search text starts again at one page; the
  same list keeps what was loaded. `VodViewModel.loadMoreWatchProgress` merges progress for the new page.
  **(4) Smaller:** `SeriesDetailFragment.playEpisode` takes the show name from `get_series_info`, not the
  opening argument (the Hub's Pick Up row passed a saved EPISODE title, which compounded); no STATS log line
  every 5s while stopped in the background; playtest links take `t=<seconds>`.
  **Device-verified on .82 (AFTKRT, the 5.3.2 release build, 2026-11-30 17:47-18:20):** 9 channel changes
  incl. a 5-press burst and two radio channels (first picture 1.3-2.6s, no `SLOW_STOP`); Back from live
  (main thread 2ms) and from a movie (39ms); Home mid-play and back; Inconceivable 21.5 Mbps from 10:00 for
  5 min with a seek, 0 `SOURCE_*`; Ted Lasso S1E1 from the show page → card → S1E2 (first picture 3.7s,
  title "Ted Lasso – S1 E2 – Biscuits"); 4K Movies list 3,000 → 6,000 → 9,000 of 14,936 with the cursor
  moving on; 4K Series to the last of 4,169, open a show, Back to the same card; after all of it no
  `vlc-reaper` thread and no video surface left, same pid throughout, no ANR / crash record for our package.
  (The `F/DEBUG` tombstones on that stick are Amazon's `alexamediaplayer.runtime.ftv:smbs`, 7 that day.)
  **NOT verified:** a stop on a stream that has stopped answering (the ANR's own condition: cannot be made
  on demand; proof = the Crashlytics issue going quiet on 5.3.2 and `SLOW_STOP` lines in exports);
  `SOURCE_SILENT` firing and recovering on the final build (the rule ran on .82's 08:27 test build all day);
  the Pick Up row path of the title fix; watch-progress marks on a later page; Ooustick; any mt8695 stick
  (Classic there); phone. Observed, not changed: ~310MB of graphics memory (poster images) on the long
  grids, flat between 6,000 and 9,000 cards. **Before a release, prove which build the stick runs**
  (`lastUpdateTime` vs source mtimes; pull `base.apk` and search the dex for a string each change added):
  test builds keep the released version label, and .82's "no errors" build predated (1) and (3).

- **v5.3.1 (versionCode 121, 2026-11-28) — the VLC player names itself on stream requests.** The CRM Live
  page (`ooustream-crm` `live/page.tsx` `fmtPlayer`) reads each connection's User-Agent as "OOUStream <version> ·
  <platform>" from `Ooustream/<ver> (<platform>; …)`. Classic sends `StreamingDataFactories.userAgent`
  (`… (Android TV; ExoPlayer)`); libVLC sent its default `VLC/3.0.25 LibVLC/3.0.25`, so 5.3.0 rows showed no app or
  version. Now `StreamingDataFactories.vlcUserAgent` = `Ooustream/<ver> (Android TV; VLC)`, set by `VlcEngine` on the
  instance (`LibVLC.setUserAgent`) AND per media (`:http-user-agent=`); `StreamErrorProbe` sends it too (was
  "Ooustream/1.0 (Mobile)"). 5.3.0 installs keep showing `VLC/3.0.25` until they update.

- **v5.3.0 (versionCode 120, released 2026-11-28) — libVLC is the fullscreen player; mt8695 HEVC on hardware;
  Live TV no-preview card.** (A standalone 5.2.7 for the mt8695 fix was built and dropped the same morning; its
  content is in here.) Plan: `~/.claude/plans/swift-mapping-dongarra-of-0b9cdb4c-a33f-4905-a6b9-1c28e8390dcf.md`,
  results: `tasks/todo.md`.
  **(1) VLC engine.** `player/vlc/VlcPlaybackFragment.kt` (libVLC 3.7.7, `libvlc-all`; reports "3.0.25") is the
  FULLSCREEN player for live, VOD, series and catch-up. Previews, MultiView, the Home trailer and the intro stay on
  ExoPlayer, and `OoustreamPlaybackFragment` (now called "Classic") is unchanged. Every caller opens the player
  through `player/PlayerLauncher.newInstance(...)` (same args as Classic) and tests for either player with
  `PlayerLauncher.isPlayer()`. Engine choice: `player/PlayerEnginePrefs.kt`, pure `decide()` (JUnit 8 cases), order
  phone → self-signed-cert setting → remote `force_classic` (until `force_until_version_code`) → local crash guard
  (this versionCode) → Settings choice → `classic_hardware` (built-in mt8695/mt8167 until a block is fetched) →
  remote `default` → VLC. Logged as `ENGINE_PICK` (logcat tag OOUSTREAM_VLC) and `PLAYER_ENGINE` at start.
  **`update.json` now carries a `player` block** (`default`, `classic_hardware`, `force_classic`,
  `force_until_version_code`): the kill switch. `UpdateService.fetchPlayerConfig()` runs once per process from
  `OoustreamApp`; a failed fetch keeps the saved block, a missing block reverts to built-in behaviour. The choice is
  read from SharedPreferences at open time, never the network. **Guard:** `SessionIntegrityTracker` counts
  UNCLEAN deaths with `screen == VlcPlaybackFragment`; 2 in a row → Classic for this versionCode
  (`VLC_ENGINE_GUARD`, also in the crash log); a clean exit resets the count, picking VLC in Settings clears it.
  **Settings → Player** (TV only): VLC / Classic. The error dialog has "Play with Classic player". About credits
  libVLC (LGPL-2.1). **Inside the VLC player:** `VlcEngine` (events re-posted to main with a generation guard),
  `VlcWatchdog` (pure, JUnit 14 cases: progress = position OR pictures OR audio buffers; SUPPLY_STALL 15s live / 30s
  VOD, 10s after a seek, 15s for an open with zero bytes; FROZEN_PICTURE scaled by the learned bitrate, 40s before
  the first picture), `StreamErrorProbe` (one range request AFTER stop → Classic's customer messages; JUnit 5),
  retries 1/3/5/8/12/15s (LIVE 3, SERIES 5, VOD 6) resuming at the position, catch-up / binge / Series Complete /
  Watch Next / zap list / banner / track picker / CC / seek coalescer / chapters / slow tip / stats HUD (MENU), all
  ported from Classic's behaviour. libVLC gotchas: `IMedia.Track.codec` is a DESCRIPTION ("H264 - MPEG-4 AVC (part
  10)"), use `originalCodec` (fourcc) for a mime; `Stats` fields are Int (`readBytes` unsigned); the "libvlc audio
  output: module not functional" error is noise (OpenSL ES takes over); cache-fill events below 100% after the first
  picture are not rebuffers. **Device-verified on .82 (AFTKRT, release build):** live first frame 1.6s, zap
  directions + AC3 5.1 zap with no snap-back, real EPG banner, CEA-608 CC, Stream Info, seek feedback, resume,
  EAC3 6ch series, Series Complete + Exit, a 20-minute jump playing straight through (after the 10s seek rule; it
  hung before), Settings → Player → Classic opens Classic (`reason=user`) and back to VLC, the crash guard (two
  `am crash` on the VLC screen → next title Classic `reason=crash_guard`, Settings reads "Classic (switched after a
  problem…)", picking VLC lifts it), Live TV returning to the last zapped channel, radio (audio-only screen, 40s,
  no stall), catch-up (first picture 0.9s), binge card → countdown → next episode (MobLand S2E4 → S2E5; the owner
  saw the card on the TV). **NOT verified:** the error dialog / "Play with Classic player", Watch Next after a
  movie, the 4K refusal, the slow tip; Ooustick; any mt8695 stick (they default to Classic). **Pre-existing, seen
  while testing (deep-link path, not changed by this release):** a cold start through `ooustream://vod|live/...`
  lands BACK on the finished intro (black), and a `vod/<id>` link saves the title as "Movie <id>".
  **(2) mt8695 HEVC on the hardware decoder.**
  kiarawil's AFTSS export (`2026-11-27_22-04-kiarawil-DL-6424B980`, mt8695, 900MB, 5.2.6): the NBA FHD
  channels (1080p HEVC `hvc1.1.6.L123`, 8-bit Main, ~60fps) decoded on `OMX.google.hevc.decoder` and logged
  50-55 dropped frames per second for the whole game; AVC channels (ESPN FHD) played on
  `OMX.MTK.VIDEO.DECODER.AVC` fine. The owner watched the same channel on another stick with no issue.
  **Cause:** `AudioPipelineFactory.createMtkAwareRenderersFactory` sorted OMX.MTK HEVC last on mt8695. Its
  history: v3.3.5 deprioritized all MTK video on AVC evidence; v3.3.8 restored AVC and kept HEVC on the
  unproven claim that the freeze was "HEVC-specific"; v3.7.9 proved mt8695's HW HEVC decoder plays 10-bit at
  full speed on .91. 10-bit already reached hardware (OMX.google can't decode profile 2), so the reorder only
  sent 8-bit HEVC to software. Only the main player's initial build used this factory (the FFmpeg-audio
  rebuild, previews and MultiView never reordered). **Fix:** mt8695 removed from the reorder (mt8167 kept, no
  evidence either way); a real freeze is still caught by the frame watchdog (known-bad-MTK ladder). Also
  `ExoPlayerDiagnosticListener` no longer logs `OMX.google.*` / `c2.android.*` / `ffmpeg*` decoders as
  `hw=true` — **exports from 5.2.6 and older mislabel software decoders as hardware.** **NOT verified on an
  mt8695 stick** (none on the LAN). Proof = an AFTSS on a Lakers/Spurs FHD channel showing
  `DECODER_INIT decoder=OMX.MTK.VIDEO.DECODER.HEVC, hw=true` without a FRAMES_DROPPED storm.

  **(3) Live TV no-preview card** (`livetv/bleed/LiveFullBleedScreen.kt` `NoPreviewCard`): on sticks where the
  preview is off (memoryClass ≤128) the space beside the list shows the channel logo/name, "Press OK to watch" and
  why. From Tanika Wyatt's AFTSSS report (DL-498D078C, 2026-11-13); promised to her in the reply. Never focusable.
  NOT seen on a TV (needs a 1GB stick).

- **v5.2.6 (versionCode 119, released 2026-11-08) — VOD/Series buffer capped by the heap, honest
  slow-connection tip, quieter crash log.** Driven by kiarawil's export
  (`2026-11-07_21-36-kiarawil-DL-99A47A99`, AFTKRT mt8696 1.6GB, 5.2.4, "buffering"). Verified from the
  log: Live TV all day and Reasonable Doubt S1E2 (49 min) were perfect; S1E3 (episode id 1216707) stopped
  being SERVED ~3.5 min in on all six attempts (184MB, then 0KB per 30s window, live channels fine in
  between) = provider, not app; Inconceivable (2017) (1080p AVC + DTS-HD 6ch, **21.5 Mbps** measured on .84
  via Fire OS `MediaCodecLogger StreamAvgBitrateInKbps`) took the Java heap 44MB → 219MB in 15s → 383/384MB
  in 5 min, 121 GC cycles avg 1s / max 4.1s, dropped frames to 27/s, audio underruns, seven 7–104ms
  BUFFERING flips, the slow tip fired ("rebuffers=3"), then ANR at 21:29:38 (pss 598MB). **Mechanism
  (Media3 1.10.0 `DefaultLoadControl`, read from the tagged source):** with
  `prioritizeTimeOverSizeThresholds(true)` loading ignores the byte target until `minBufferMs` (25s on HIGH)
  and then fills to `maxBufferMs` (60s) OR Media3's DEFAULT target (~141MB = 2000 video + 200 audio 64KB
  segments) — 141MB of buffer on top of the baseline is the 315–336MB live set in the export.
  **(1) `BufferConfigs`:** VOD/SERIES on every tier now `setTargetBufferBytes(heapTargetBufferBytes())` =
  20% of `Runtime.maxMemory()` (floor 20MB, ceiling 128MB: 384MB heap → 76MB, 256MB → 51MB) with
  `setPrioritizeTimeOverSizeThresholds(false)` — the v5.2.2 low-memory pattern (`shouldStartPlayback` also
  returns true once the target is reached, so a cap can never deadlock a start). LIVE unchanged; the Home
  hero trailer inherits via `forContentType(VOD)`. `BUFFER_CONFIG` now logs `maxHeap=` and `vodTargetBytes=`.
  JUnit `BufferConfigsTest` (5 cases). **(2) Slow-connection tip:** a rebuffer counts only once it has lasted
  500ms (`SLOW_TIP_MIN_REBUFFER_MS`; the job is cancelled by READY/ENDED/a new stream), and the tip is
  suppressed with `SLOW_CONNECTION_TIP_SUPPRESSED reason=heap` when the heap is ≥90% used — the three steps
  are about the stick and the router, and kiarawil was told to restart hers while our heap was the fault.
  **(3) `SessionIntegrityTracker`:** `LOW_MEMORY` exits reach the crash log only at importance ≤ VISIBLE
  (200). kiarawil's ten were all `importance=400` (cached background reclaim, invisible to her) and read as
  "crashed ten times". **Device-verified on .84 (AFTKRT, release build, Inconceivable via
  `ooustream://vod/171339`, `dumpsys meminfo` Dalvik HeapAlloc every 10–20s):** 5.2.5 climbed 153 → 230MB in
  160s and was still rising; 5.2.6 rose to 127MB (fresh process) / 174MB (later run) within 20s and stayed
  FLAT for 160–180s, PLAYING throughout, decoder at 23.96 fps, no ANR/LMK. One run saw the player replaced by
  a 4K HEVC title at 119s; the stick's input queue then held five remote presses that were not mine
  (someone in the room), it did not recur in two further runs, and it is not attributed to code. **.129
  (Ooustick, API 29, low-memory path unchanged):** same title played, heap 37 → 65MB over 90s, one expected
  audio rebuild at 8s, one rebuffer at 45–60s (the Ooustick pulled ~25 Mbps with short rebuffers on the
  stefanig repro too), same pid, no crash. **NOT verified:** the tip's 500ms gate and heap suppression on a
  device; the LOW_MEMORY importance filter against a real kill; a 4K remux under the cap (76MB ≈ 6–10s of a
  60–95 Mbps file — .84's connection did not sustain FNAF 4K at 95 Mbps before this either). Plan + review:
  `tasks/todo.md`. **Provider follow-up:** Reasonable Doubt S1 E3 (episode 1216707, `1216707.mkv`) stops
  serving a few minutes in — reproduce on .82/.84 before ticketing.

- **v5.2.4 (versionCode 117, released 2026-11-02; built 2026-11-01) — Favorites after the provider's id change, 4K
  trial out, remote-friendly Favorites, Live TV categories, radio channels.** Driven by the
  2026-10-29 customer exports and the provider re-keying its series ids that day (a renumbered
  title looks exactly like a deleted one to the app). Plan + review: `tasks/todo.md`.
  **(1) Favorites re-matched by name** — new `data/repository/FavoriteRemapper.kt` (+ pure
  `FavoriteNameMatch.kt`), run once per process per type from the two `HomeViewModel` prune
  launches with the same raw catalog lists. A vod/series favorite whose id is gone from the catalog
  moves to the ONE catalog title with the same `EpisodeNameResolver.normalize(name)` key (full name
  kept, so a 4K favorite only matches the 4K copy; ambiguous names are skipped; a new id that is
  already a favorite just drops the dead row). Insert-then-delete, no transaction: a death in between
  leaves the dead row, which the next run dedupes. Live favorites untouched. `FAVORITES_REMAP`.
  JVM run of the real matcher: 17/17. **(2) History guard** — `WatchHistoryPruner` deletes nothing
  when ≥3 AND ≥50% of the distinct history ids vanish at once (`WATCH_HISTORY_PRUNE_SKIPPED dead=N
  of=M`); small prunes unchanged. Kept rows still point at old ids, so those Continue Watching cards
  open to the "not available" message (re-matching history is not in this release). History already
  pruned on 5.2.0–5.2.3 is gone from the stick. **(3) The v5.2.3 4K trial is removed** —
  `HardwareFirst4k.kt` + `HardwareTrialJudge.kt` deleted, `AudioPipelineFactory` restored to
  `f0a9ba4` (byte-identical), every trial reference out of the playback fragment; the v5.2.2 refusal
  and the "title Mbps" readout stay. **(4) Favorites with a remote** — in edit mode OK on a card
  removes it (the in-card X is no longer focusable, so the D-pad lands on the card; footer reads
  "OK Remove"; TV-only toast hint); the Undo bar stays up while UNDO has focus; the info card's
  Favorites button is wired on the Favorites screen; `ContentInfoHelper` dismisses the card after a
  favorite toggle (Series, Movies, Search, Favorites — a second OK used to silently re-add); the
  Series/Movies "Favorites" list re-selects after a toggle so a removed title leaves at once.
  **(5) Crash log honesty** — `SessionIntegrityTracker`: a session recorded under another version is
  `APP_UPDATED` (diagnostic only, never the crash log); exit reasons `PACKAGE_STATE_CHANGE` /
  `PACKAGE_UPDATED` named; the open-session marker is consumed in `install()`, so a headless
  WorkManager wake no longer re-reports the same death (jwetransp's export: 8 copies ~16 min apart).
  **(6) `common/DisplayHdr.kt`** — the TV's HDR types ("DV, HDR10, HLG" / "none" / "unknown") in
  the export header ("Display HDR:") and on `DEVICE_TIER`; `DolbyVisionBaseLayer` delegates to it
  (no behavior change). **(7) Fresh player after a failed same-player retry** (cameron20's TCL TV:
  after a stall, 16 retries on the same player failed with `CodecException 0x80001000` while Back +
  Play worked in <1s every time). In `onPlayerError`, before the retry ladder: VOD/SERIES/catch-up
  only, a video renderer error 4001/4003/4006, a same-player retry already failed (`retryCount >= 1`
  or a 2nd video decoder error), a frame already rendered, not on a software decoder, no rebuild in
  flight, fewer than 2 fresh restarts, and not a player opened from Watch Next (`allowFreshRestart =
  false`: the screen under it is the previous movie's player). It stops the player (frees the
  connection), pops the back stack and replaces with a new `OoustreamPlaybackFragment` built from
  the ViewModel's CURRENT identity (`arguments` are stale after a gapless advance), passing
  `startPositionMs` + `freshRestarts`. Event `FRESH_RESTART`. LIVE excluded: popping back re-tunes
  Live TV's background player, which would take a 1-connection account's only slot. **(8) Live TV
  (TV full-bleed screen): LEFT/RIGHT on a channel steps the category** (Favorites, Recent, then the
  provider categories), skipping empty ones, no wrap. While the next list loads, the cursor is parked
  on a focusable list container (left on a row it went to the first chip and a held key moved along
  the chips); the chip row has its own `LazyListState` and follows the selection. The double-LEFT
  menu (`allowsSidebar() = listFocused && atFirstCategory`) works only where nothing to the left has
  channels. Background tune still waits for the 700ms dwell. **(9) Settings → Clear Cache keeps user
  data** — it ran `database.clearAllTables()`, wiping favorites, history AND parental category blocks
  for every customer told to clear the cache. Now: content cache, `CatalogCache`, EPG cache, memory +
  disk of both Coil loaders. **(10) Slow-connection tip** — new `player/SlowConnectionTipOverlay.kt`
  (TV only, top-center, never focusable, 14s): after 3 rebuffers within 5 min (not counting the pause
  after a seek or a decoder rebuild) or one 10s wait (first load included), at most once per stream
  and once per 10 min; the owner's three support steps (unplug the stick, restart router/VPN, Clear
  Cache). Event `SLOW_CONNECTION_TIP`. **(11) Radio / audio-only channels** ("Radio: 70s on 7",
  AAC-only): the frame watchdog counted zero video frames as a freeze → flush at ~9s, software
  rebuild, false "format not supported" at ~35s. It now stands down when the stream has no video
  track or Audio only mode is on; audio-only channels get `AudioOnlyOverlay` (channel name), placed
  directly above the video. Five overlays (AudioStatus, AudioOnly, AspectRatio, SeekFeedback,
  VolumeBrightness) and the new tip cancel only their OWN fade Runnable — `handler.
  removeCallbacksAndMessages(null)` is the whole window's queue, and it left the tip stuck on screen.
  **MultiView:** `MultiViewStallDetector` read the null decoder counters of a radio slot as 0 frames →
  FROZEN → reset every 4–8s; now no video track = no frame check, and `onNoVideoTrack` clears the
  slot's spinner/mask and keeps the logo up (`MultiViewSlotView.showAudioOnly`). A swap re-points
  the detector to the new slot numbers; `clearChannel()` drops the mask/logo. **Still open
  (pre-existing):** after a swap the manager's own `onPlayerError` listener reports the OLD slot
  number, so an error can reset the other tile.
  **Device-verified on .84 (AFTKRT, release builds, 2026-10-30):** installed over 5.2.3 while on
  screen → came back signed in, About "v5.2.4", and the crash log got NO entry for that install
  (5.2.3's own 5.2.2→5.2.3 install had added one); Favorites edit mode → focus on the card, OK
  removed it ("5 items"), focus stayed in the grid; Live TV RIGHT ×7 one press at a time with the chip
  row following (before the park change); radio on the main player: 70s on 7 played 67s with no
  flush/buffering/rebuild, the audio-only screen followed zaps (90s on 9), a video channel zapped
  through drew its first frame in 1.5s. **NOT verified:** LEFT and LEFT-LEFT (menu gate) on the final
  build; Undo with the remote after the fix; Clear Cache keeping data; the tip on screen; the fresh
  restart (needs the Realtek decoder failure); the trial removal on an mt8695 stick; the remapper and
  the pruner guard against real dead ids; the "Display HDR" line; MultiView with a radio slot; a VOD
  or episode played on the final build; Ooustick (.222/.129 not answering); phone. Released at the
  owner's direction ("ship 5.2.4").

- **v5.2.3 (versionCode 116, released 2026-10-29) — Hardware-first 4K on mt8695 + "title Mbps" on
  Stream Info.** ⚠️ **The 4K trial below was REMOVED in v5.2.4** (it failed in the field: cysnell's
  AFTSS ran it twice and the decoder refused 3840x2160 both times). `HardwareFirst4k.kt` and
  `HardwareTrialJudge.kt` are deleted, `AudioPipelineFactory` is byte-identical to v5.2.2, and 4K on
  HD sticks gets the v5.2.2 refusal again. The "title Mbps" readout is kept. Original entry:
  **(1) 4K on HD Fire TV sticks** (shanewi, AFTSS, Marshals S2E2 `hvc1.1.6.L150.90`
  3840x1920, refused by v5.2.2): the mt8695 HEVC decoder only DECLARES 1080p, so Media3 marked a 4K
  track EXCEEDS and the FFmpeg software renderer won it (~2fps, then the 128MB heap dies). IJKPlayer
  apps (IPTV Smarters) just configure the hardware decoder. New `common/HardwareFirst4k.kt`:
  `decision()` is TRIAL only on mt8695 + `video/hevc` + above 1080p and within 4096x2304 + no
  MediaCodec decoder declares the size (`VideoDecoderCapability` definite false) + a hardware HEVC
  decoder exists + fewer than 2 failed trials on this versionCode. A process death mid-trial counts as
  one failure (in-flight SharedPreferences mark; it stays set after a pass until the title ends
  cleanly, and is cleared while backgrounded). `HardwareFirst4kVideoRenderer` reports a TRIAL track as
  HANDLED + hardware and offers only hardware decoders; at HANDLED vs FFmpeg's HANDLED the earlier
  renderer (MediaCodec) wins. `AudioPipelineFactory` swaps it in for the stock MediaCodec video
  renderer ONLY on mt8695 and only where the caller passes `hardwareFirst4k = true`: the main player's
  initial build and the FFmpeg-preferred audio rebuild (the mt8695 Dolby rebuild fires on most 4K
  titles). Software-video and FFmpeg-video rebuilds, preview, MultiView and the hero trailer are
  unchanged. The swapped renderer is built like Media3's own — checked against the 1.10.0 source:
  DefaultRenderersFactory's extra settings (AV1 sample dependencies `true`, late-input drop threshold
  15ms, duration-to-progress `false`) equal the Builder's defaults. New `player/HardwareTrialJudge.kt`
  (pure JVM): fails after ~5s of time the DECODER owes frames (NO_FIRST_FRAME / FROZEN), or after 3
  consecutive (4 total) 1.5s windows below max(12, 0.75×fps) (TOO_SLOW); passes after 6 good windows;
  starvation, pauses, seeks and a frozen clock are not held against it. The fragment polls it every
  500ms, the frame watchdog stands down while it runs, a video renderer error during the trial = fail,
  and a fail shows the v5.2.2 refusal (no Retry). Events `HW_4K_TRIAL` / `HW_4K_TRIAL_PASSED` /
  `HW_4K_TRIAL_FAILED`; `VIDEO_SIZE_UNSUPPORTED` gains `hwTrial=` / `onHardware=`. Dolby Vision stays
  refused (its mime is dolby-vision, not hevc). **(2) "title X Mbps" on Stream Info** = network bytes
  ÷ the media time they added to the buffer, 5s windows from READY, restarted on seek / item change /
  IDLE; in a gapless binge, bytes stop counting once the episode is fully loaded
  (`StreamThroughputMeter.totalBytes()`). Read it next to "net": net below title while loading = the
  connection can't keep up. **Device-verified on .84 (AFTKRT mt8696, release build — the trial cannot
  fire there):** no 4K regression (FNAF 4K `dvhe.08.06` on `OMX.MTK.VIDEO.DECODER.HEVC`, Stomp the
  Yard AVC, PCM 2ch); the title readout matched Fire OS's `MediaCodecLogger` (FNAF 92.6-95.6 vs decoder
  90.8-95.3 Mbps). Finding: FNAF 4K is a ~95 Mbps remux that .84's connection doesn't sustain — that is
  .84's "buffer keeps dropping". Judge JVM run 19/19. **NOT verified:** anything on an mt8695 stick —
  the renderer swap (it is in place for EVERY title on mt8695: AFTSS, AFTSSS, AFTMM), the trial, and
  whether that decoder can decode 3840x1920 at all; the judge counts frames, not picture correctness;
  Ooustick. Owner released for field checks. Provider ticket #1626: "1080p versions will be added".
  Plan + review: `tasks/todo.md`.

- **v5.2.2 (versionCode 115, released 2026-10-29) — 4K memory cap, DV refusal fix, search off the
  heap, voice search wired.** **(1) Ooustick 4K LMK kill:** Marshals 4K died ~9s in on the 1GB
  Ooustick. `BufferConfigs.forLowMemory` VOD/SERIES now has a 20MB `setTargetBufferBytes` with
  `setPrioritizeTimeOverSizeThresholds(false)` (IPTV Smarters' IJK default `max-buffer-size`); 30s of
  a 4K remux was ~100MB of Java heap. **Device-verified on .129 (Ooustick, release build):** Marshals
  S1E1 3840x1920 on the Allwinner HW decoder, same pid for 90s, RSS flat 203-221MB, MemAvailable
  108-122MB; user confirmed it plays. Smarters on the same title measured ~168MB RSS. **(2) DV 4K on
  1080p sticks (shanewi, AFTSS, Marshals S2E3 at 1.9fps):** the upfront refusal probed
  `video/dolby-vision`, which a 1080p stick lists no decoder for → null (unknown) → software decode.
  It now probes HEVC for DV. The refusal dialog has no Retry (jwetransp, AFTSSS: Retry ran 4K
  through FFmpeg SW until the 128MB heap died). NOT verified on an AFTSS. **(3) Search:**
  `ContentRepository.search` filters lists from `CatalogCache` (now also caches live) instead of
  downloading all three per query; index rebuild + Trending share the cache; rows capped at 60
  cards (keithahg ANR at 0% of 163MB heap). **(4) Voice/system search:** `ACTION_SEARCH` +
  `SearchManager.QUERY` → `SearchFragment.newInstance(query)`; manifest gets `DEFAULT` category and
  `singleTop`. Verified on .129 via `am start -a android.intent.action.SEARCH` (results in ~50s
  cold on the Ooustick — slow). **(5) Tier resolution cap removed** (`DeviceTierDetector.maxVideoSize`
  deleted): it was a 1080p *preference* on LOW/ULTRA_LOW that never changed what played (series are
  FHD; single 4K tracks exceeded it anyway). Compiled only. **NOT verified:** Fire TV walk, AFTSS DV
  refusal, audio format on .129 — owner released for field checks.

- **v5.2.1 (versionCode 114, released 2026-10-28) — New opening intro + MultiView button on Home.**
  **Intro:** `res/raw/intro.mp4` replaced with the new Claude Design animation (1920x1080, H.264,
  trimmed from 9.5s to 5.6s because the source held a static logo for ~4s) muxed with the FULL
  original 5.27s brand sound (AAC stereo) — the owner's call: "the full sound, that's the brand".
  `IntroSplashFragment` safety cap 5s → 7s so the clip ends naturally; any key still skips. Old
  intro was 5.2MB, new 1.6MB. **MultiView button:** `home/hub/HomeHubScreen.kt` header gets a
  labelled "MultiView" button between Search and Settings, shown only when
  `UserPlanManager.isDeviceCapable()`; `HomeHubFragment` routes `"multiview"` →
  `MainActivity.navigateToMultiView()`. **Device-verified on .84 (AFTKRT, release build):** intro
  first frame + stereo PCM AudioTrack within 0.5s of ExoPlayer init, played to its end (~6.7s
  init→release); Home renders with the MultiView button. **NOT verified:** opening MultiView from
  the new button; Ooustick; phone.

- **v5.2.0 (versionCode 113, released 2026-10-20) — Kotlin 2.2 + Compose for TV screens + in-app
  trailers.** Merged from trial branch `try/kotlin-2.2` (plan/review: `tasks/todo.md`). **Toolchain:**
  Kotlin 2.2.21, KSP2, Hilt 2.57.2, Room 2.7.2 (Room schema hash unchanged — no migration), Compose
  BOM + tv-material + coil-compose; one lint check (`NullSafeMutableLiveData`) disabled because the
  Compose lifecycle lint jar crashes AGP 8.7.3 lint — needs an AGP bump. **New screens (TV only,
  Fragment hosting a ComposeView; the Leanback screens are untouched and still used for "See all"):**
  `home/hub/` (Hub with section tiles + Pick Up panel), `vod/spotlight/` + `series/spotlight/`
  ("Spotlight + Rows", cyan #00D4FF accent), `livetv/bleed/` (Full-Bleed: focused channel plays behind
  the list, audible, released before fullscreen for 1-connection accounts; off on memoryClass<=128).
  `MainActivity.liveTvScreen()` picks Live TV for every entry point (sidebar, Favorites, old Home).
  **Row scrolling:** `common/compose/PinFocusedRow.kt` — `PinnedRowList` overrides
  `LocalBringIntoViewSpec` with a no-op for the row LazyColumn (its default pivot scroll fought the
  pin and made the row above bounce), `WithRowScroll` gives LazyRows the original spec back.
  **Series detail (still Leanback/XML):** `sd_gold`/`sd_gold_drain` recoloured to cyan (shared by
  movie detail, Catch Up and the Watch Next card); rating shown out of 10; the season grid gets a
  top-edge `clipBounds` — the column is `clipChildren=false` (focus bleed), so seasons scrolled
  above the grid drew over "Start over" (setting the GRID's clipChildren does nothing: that clips
  each child to its own bounds). **In-app trailers:** `trailer/TrailerPlayerFragment.kt`
  (android-youtube-player 12.1.2 IFrame in a WebView, controls hidden, remote drives it, WebView
  never focusable, sets `origin` so YouTube accepts the embed; on an embed error OK opens the YouTube
  app). All three trailer buttons (movie detail, long-press info overlay, phone sheet) go through
  `TrailerPlayerFragment.open()`. **Device-verified on .82 (AFTKRT, release build):** row pinning
  (slow/fast RIGHT, UP, fast DOWN), series page cyan + ★ 8.0, season list at Season 8 and back, a
  movie trailer playing in-app (first frame 5.7s, RIGHT skips, Back returns to the detail page).
  **NOT verified:** Ooustick (.222) — shipped without the walk at the owner's direction, against the
  standing rule; Favorites → Live TV path; Movies screen after the scroll change; phone.

- **v5.1.1 (versionCode 112, released 2026-10-19) — Posters on Continue Watching / Pick Up & New.**
  **Bug:** some history cards were blank (The Drop, The First 48, Def Comedy Jam on .82) while the
  same show's series page rendered its art fine. History rows freeze their picture at play time —
  `watch_progress.icon` (episode `movie_image`; the `?: cover` fallback only fires on null, not "")
  and `series_tracking.posterUrl` (written once in `upsertSeriesTracking`, never updated) — so a
  link that stopped resolving stayed blank forever. **Fix (`home/HomeViewModel.kt`):** `historyArt`
  overrides the icon from the catalogue `loadFeaturedContent` already downloads (series → current
  `cover`, movie → current `stream_icon`; saved URL only when the catalogue has none), limited to ids
  in history, built on `Dispatchers.Default`, merged with `update{}` because the VOD and series loads
  finish concurrently. Applied to `continueWatching`, `newEpisodes`, `watchItAgain`. Series cards now
  show the show poster rather than an episode still (they are poster-shaped). **Not determined:**
  whether the dead links were old-provider hosts or blank stills (release build — no `run-as`).
  `common/PosterUrlResolver.kt` (TMDB fallback) is still referenced by nothing. **Device-verified on
  .82** (release, installed over 5.1.0): every CW and Pick Up card has art; no crash/ANR in logcat.
  Note: opening a show from a NEW card clears its NEW state (`clearNewEpisodes`), so it leaves Pick
  Up — expected, not a regression. **Also ships `de70ac5`** (FFmpeg-preferred audio rebuild keeps
  the FFmpeg video renderer, MODE_ON; hero-trailer timers check `heroPreviewPlayer === player`) —
  build-verified only; Home/trailer behaved normally on .82 but its playback path wasn't exercised.
  NOT walked on an Ooustick or phone.

- **v5.1.0 (versionCode 111, released 2026-10-09) — "Browse by" sidebar on Movies & Series + one
  shared catalog cache.** Plan + API survey: `tasks/catalog-layout-options-2026-10-09.md`,
  `tasks/todo.md`. **Why:** the bp-v2.net panel's categories are streaming SERVICES (Netflix, Prime,
  …, 36 movie / 33 series), with no genre or year grouping and no nesting (`parent_id` always 0);
  `get_vod_streams` carries NO genre/year/plot (only `rating`, `added`, `tmdb_id` — year is the
  title's trailing `(YYYY)`, 97.6%); `get_series` DOES carry genre/releaseDate/plot/cast/trailer.
  **New:** `data/repository/CatalogCache.kt` (@Singleton, 10-min TTL, single-flight, dropped on
  expiry + "Update Playlist") — before this Home hero/trending, the BYW rows and both screens'
  "Recently Added" EACH re-downloaded the 10 MB / 6.5 MB lists. `catalog/CatalogBrowse.kt` (pure
  index: movie decades from the title year, series genres ≥5 titles + decades from `releaseDate`,
  "Classics" fold before 1970 / 1990, per-category counts, 14-day recent count; stable ids
  `__genre__:Drama`, `__decade__:2010`, `__decade__:classics`). `catalog/BrowseSidebar.kt` builds
  the row list for BOTH fragments: fixed pseudo-rows → `BROWSE BY` header → `▸ By genre` /
  `▸ By decade` groups → `SERVICES` header → services with ≥50 titles (count pills) → "All Other
  Movies/Series" (was "Unlabeled …", 20% / 14% of the catalog) → `▸ More services` (the <50 tail).
  `CategoryItem` gained `kind` (ITEM / HEADER / GROUP), `emojiOverride`, `indent`;
  `CategoryListAdapter` has a second view type (`item_category_header.xml`, non-focusable).
  Groups are collapsed by default, live in the ViewModel (`expandedGroups`, survives back-nav), a
  selected child auto-opens its group, header search flattens the list. Virtual categories are
  filtered on `Dispatchers.Default` (the old Recently Added sorted 29k items on MAIN) through
  parental blocks AND adult exclusion (category NAME from the loaded list + `AdultContentGuard`
  ids) — adult titles only ever appear inside their own category. **"Recently Added" is now a real
  14-day window** (95% of the catalog shares the 2026-09-21 migration `added` day, so "newest
  first" showed arbitrary titles) and hides itself when empty. **`tmdb_id`:** the panel sends
  `tmdb_id`; the models read `tmdb` → `tmdbId` was null everywhere (poster fallback never fired).
  Fixed with `alternate = ["tmdb_id"]`; `EpisodeNameResolver.seasonNames(..., tmdbId)` skips the
  TMDB name search when the bulk list is in memory (`CatalogCache.seriesTmdbId`;
  `get_series_info` carries no id). **Device-verified on .82 (AFTKRT, release build):** Movies
  sidebar renders the groups; By decade → 2020s 9,329 / 2010s 8,764 / … ; 1990s grid newest-first;
  Recently Added (777) shows the 2026-10-07 drop with zero adult titles in view; "All Other Movies
  5897" + "More services (8)"; Series: By genre (16) → Drama 2,654 … Soap 19, Crime grid populates,
  By decade (5), Recently Added 1,195. No ANR/crash in logcat. **NOT verified:** the name-based
  adult exclusion path (this stick has parental ON, so parental filtering covered it); Ooustick;
  phone. **Observation, not changed:** Home's "genre rows" are built from the top VOD categories,
  which on this panel are SERVICES — the Home rows now read "Netflix", "Amazon Prime Video".
  Follow-up (plan item C): widen the `get_vod_info` backfill cache (genre/runtime/backdrop) to
  bring genre browsing to Movies at zero extra network cost.

- **v5.0.3 (versionCode 110, released 2026-10-08) — Adult content kept off Home + parental PIN crash.**
  **(1) Adult off Home, always.** The provider added a Movies category "18+ | Nutflix 🔞" (last in the
  list). Home only filtered when parental controls were ON, and the history rows (Continue Watching,
  Pick Up & New) plus For You / Because You Watched were never filtered at all. New
  `parental/AdultContentGuard.kt` (@Singleton, independent of parental controls): fetches the three
  category lists, picks adult ones by name (`AdultCategoryDetector`), then fetches ONLY those
  categories to get the item ids (vod stream ids, series ids, live channel ids). `ids` is null until
  the first resolve and the history rows wait on `filterNotNull()` (fail closed); last result persisted
  in SharedPreferences `adult_content_guard`, 15-min TTL. Every Home source filters through it
  (`HomeViewModel`: hero/trending/Top 10/genre rows/trending series/For You/BYW/For You Live Now/CW/
  new episodes/watch-again — a series history row matches on `seriesId`, not `streamId`, which is the
  EPISODE id). `RecommendationEngine` drops adult seeds, because the row title prints the seed
  ("Because You Watched …"). `AdultCategoryDetector` broadened: `+18`, `18 +`, `XXXX`, `adults`,
  `adultos/adulte/adulti`, playboy/hustler/brazzers. Adult content is still browsable in its category.
  **Device-verified on .82:** played "Amateur: OnlyFans" from the 18+ category to 35s → its detail
  page showed "Resume · 9m left" (progress saved) and Home showed it nowhere (uiautomator dump, 0 hits).
  **(2) Parental PIN crash on API <26.** Customer export `2026-10-08_00-48-Oouchie247-DL-79600E15`
  (AFTMM, Android 7.1 / API 25): 4 crashes on Confirm when setting a PIN —
  `NoSuchAlgorithmException: PBKDF2WithHmacSHA256 SecretKeyFactory not available` (that factory is
  API 26+). `ParentalControlManager.pbkdf2HmacSha256()` now computes PBKDF2 itself over `HmacSHA256`
  (all API levels). Byte-identical to the platform factory — verified on the JDK and on .82 via
  dalvikvm, 4 PINs each — so stored hashes still verify. One hash ≈1.3s on mt8696, so set/unlock/
  change PIN moved to `Dispatchers.Default` in `ParentalViewModel.runPinWork` (re-entrant Confirm
  ignored). **NOT verified on an API-25 stick** (the AFTMM wasn't on the LAN); PIN flow not walked on
  .82 (it already has a PIN set). Rule: never use `SecretKeyFactory` PBKDF2 names — minSdk is 23.

- **v5.0.2 (versionCode 109, released 2026-10-04) — Surround dialogue played in the LEFT ear only.**
  Customer keithahg (AFTKRT, 5.0.1, export `2026-10-02_20-30-keithahg-DL-BF5CD970`): a hearing-aid
  listener on an Oticon TV streamer heard "voices only in the left ear, background and music in
  both", on VOD and live. **Root cause:** Media3 `ChannelMixingMatrix` reads
  `coefficients[input * outputCount + output]` (INPUT-major — verified from media3-common 1.10.0
  bytecode and by running the class on the JVM), but every matrix in `AudioPipelineFactory` was
  written OUTPUT-major ("L row, R row"). For 5.1 that sent C (dialogue) → L only, FR → L, LFE → R,
  while FL/SL/SR still reached both sides. The bug had been there since v2.5.1; it surfaced when v4.2.13
  made every Dolby track decode to PCM through this matrix (previously a Dolby-capable TV got the
  bitstream and mixed it correctly). The 3/4/5/8-channel matrices were wrong the same way.
  **Fix:** one `stereoDownmixer()` (readable L/R rows + `transposed()`) replaces the three
  hand-copied matrix blocks (main, FFmpeg-preferred, FFmpeg-video; software-video inherits).
  **Verification:** JVM run of the real Media3 class — old matrix C→L=0.707/R=0, new C→L=0.707/R=0.707;
  `assembleRelease` clean. **NOT device-verified** (.84 offline, .82 adb unauthorized at release time).
  Rule: never hand-write input-major arrays; all downmixing goes through `stereoDownmixer()`.

- **v5.0.1 (versionCode 108, released 2026-09-30) — Channel surfing snapped back to the channel the
  player was OPENED on.** Reported twice as "everything says the channel changed but the picture
  never does". Reproduced on .84 (AFTKRT mt8696, v5.0.0): OK on NBC → DOWN (ESPN plays) → DOWN
  onto ABC 2 → banner/zap overlay say ABC 2, picture is NBC again; logcat shows `ExoPlayerImpl
  Release/Init` + `Loaded FfmpegAudioRenderer` 0.3s after that zap. **Root cause:** `tuneToChannel`
  called `setMediaItem` but never updated `viewModel.streamUrl`, and every `rebuildPlayerWith*` path
  re-loads `viewModel.streamUrl`. ABC 2 carries Dolby 5.1, so the mt8696 `MTK_MULTICHANNEL_FFMPEG_REBUILD`
  gate fired on the zap's first `onTracksChanged` and the rebuild re-tuned the ORIGINAL channel.
  The v4.2.13-era "could not reproduce" triage zapped between AAC channels, where no rebuild fires
  — **to reproduce a zap bug, zap ONTO a Dolby 5.1 channel.** Fixes (both in
  `player/OoustreamPlaybackFragment.kt`): (1) `tuneToChannel` sets `viewModel.streamUrl` +
  `streamIcon` before `setMediaItem` (identity follows the player, as the episode-advance paths
  already did); (2) the MTK gate also requires `!ffmpegAudioPreferred` — once the player is
  FFmpeg-first every later rebuild inherits it, and `mtkMultichannelFfmpegApplied` is per-channel
  (reset by every zap), so each Dolby channel used to tear the player down again. **Device-verified
  on .84** with the fixed release build: NBC → ESPN → ABC 2 → Reelz, banner and picture agree at
  every step; the one Dolby rebuild re-loads the right URL; Reelz triggers no rebuild. NOT walked on
  an Ooustick. Release-build triage tip: our own logs are absent, but
  `logcat | grep -E "ExoPlayerImpl|DefaultRenderersFactory"` exposes every rebuild, and a
  screenshot ~1.5s after a zap captures the banner (= what the app believes it tuned to).

- **v5.0.0 (versionCode 107) — Catch up, movie page redesign, polish, larrydaw fixes.** Plan +
  results: `tasks/v5.0-plan.md`. Device-verified on .84 (AFTKRT, release build); NOT walked on an
  Ooustick or a phone.
  - **Catch up (new)** — `catchup/CatchUpFragment.kt` + `CatchUpViewModel.kt`, Home card
    `SectionItem("catchup")`, deep link `ooustream://catchup`. Channels = `get_live_streams` rows with
    `tv_archive=1` (parental-filtered); shows = new `XtreamApiService.getSimpleDataTable` →
    `ContentRepository.getCatchUpProgrammes()` (has_archive=1, already finished, base64-decoded).
    URL = `StreamUrlBuilder.timeshift()` → `/timeshift/u/p/<min>/<YYYY-MM-DD:HH-MM>/<id>.ts`, start
    formatted in **UTC** from `start_timestamp` (panel `server_info.timezone=UTC`). VERIFIED by
    content: ABC East 16:00 UTC ("Eyewitness News at Noon") opens on the station clock at 11:58.
    Playback = VOD + new `catchUp=true` arg → `PlayerViewModel.isCatchUp` skips saveProgress,
    markCompleted and recordPlayStart (watch_progress is keyed by streamId alone, and the id here
    is a CHANNEL id), and STATE_ENDED backs out instead of Watch Next. Archive depth 2026-09-24:
    ~12-13h on every sampled channel; the provider advertises 2 days.
  - **Movie details (TV)** — `layout/fragment_vod_detail_tv.xml` + `vod/VodDetailTvScreen.kt`,
    chosen by `isTV()`; phone layout untouched. Scrolls (top section sized to screen minus a peek of
    "More like this"); `VodDetailViewModel.similar` = same category, parental-filtered, best rated.
    Back-navigation resets the restored ScrollView offset (`scroll.post { scrollTo(0,0) }`).
  - **Polish** — Continue Watching card: one title + one line (`S1 E6 · 47m left`), duplicate
    badges removed, stale poster cleared on recycle. Home hero keeps title/buttons over the trailer
    (only scrims lighten to 0.7). Live TV category count pill hidden when there is no count.
  - **Home memory (investigated, NOT changed)** — measured on .84: ~300-330MB PSS, of which ~145-167MB
    "Graphics" (image bitmaps); ~1,100 views. Trailer on vs off: no difference. Coil
    `Precision.EXACT` made it WORSE (+20-45MB — it upscales small images to view size); cache cap
    15%→8%: no measurable change (run-to-run noise ±20-36MB). Both reverted. A "recycling Home"
    rewrite would not address image memory — don't start it without a new measurement.

- **(Shipped in v5.0.0) — Watchdog trusts mt8696 hardware; rebuilds keep FFmpeg
  audio; honest message for a dead provider stream host.** Triaged from customer larrydaw's export
  (`2026-09-24_13-53-larrydaw-DL-45E0D3CE`, AFTKRT, 4.2.17), reported as "buffering". Two causes:
  **(1) provider outage, not app** — 13:15–13:25 every live stream 302'd to `xyakqielska.net`, a
  domain registered 2026-09-21 with NO DNS records (checked on 1.1.1.1, 8.8.8.8 and locally); 188 ×
  `UnknownHostException`. At 15:28 the same account/channel redirected to a raw IP and delivered
  30 Mbps MPEG-TS. **(2) app** — FOX 5 froze at 12:17:53 with a 12s buffer (`fps=0.0`, cause not in
  the log); the watchdog's step 2 on mt8696 (`WATCHDOG_MTK_SW_FALLBACK`, `hwProven=false` because
  the channel had only played 8s) moved to `c2.android.avc.decoder`, which failed every ~6s, and the
  ladder ended ~3 min later in a FALSE "format not supported". That software rebuild also reset
  audio from `ffmpegLavc-ac3` to `c2.dolby.ac3` (7th [[project_rebuild_clone_drift]] instance).
  **Fixes:** `DeviceTierDetector.isGoodMtkHardware()`; the watchdog treats a running `OMX.MTK`/`c2.mtk`
  decoder on a good-MTK chip like `hwDecoderProvenGood` (hard reset, LIVE rejoins the live edge via
  `seekToDefaultPosition`), and after `MAX_WATCHDOG_RESETS` gives up with "This channel stopped
  sending a picture…" (`WATCHDOG_GIVE_UP reason=hw_trusted_stalled`) instead of swapping decoders.
  New `ffmpegAudioPreferred` flag (set by `rebuildPlayerWithFfmpegPreferred`) is passed to
  `createSoftwareVideoRenderersFactory` / `createFfmpegVideoSoftwareRenderersFactory(preferFfmpegAudio)`.
  `causeChainMessage`: an `UnknownHostException` for a host other than our server now reads "Your
  provider's stream server can't be reached right now. This isn't your internet…" and logs
  `PROVIDER_STREAM_HOST_UNRESOLVED host=… server=…`. **Verification:** `assembleRelease` clean; .84
  FOX 5 live smoke — HW AVC video, FFmpeg AC3 → PCM 2ch, playing. The trusted-HW watchdog path and
  the new DNS message were NOT triggered on device (no way to force a full-buffer freeze or the
  provider's dead redirect on demand).

- **v4.2.18 (versionCode 106) — Series screen redesign + Watch Next card + real episode names.**
  Device-verified on .84 (AFTKRT, release build installed over the top) and installed on .82; NOT
  walked on an Ooustick or a phone. Plan + results: `tasks/series-detail-redesign.md`.
  - **TV series screen** — new `layout/fragment_series_detail_tv.xml`, picked at runtime by
    `DeviceUtils.isTV()` in `SeriesDetailFragment` (phone keeps `fragment_series_detail.xml`
    untouched). Driven by new `series/SeriesDetailTvScreen.kt` + `series/SeriesDetailTvAdapters.kt`
    (episodes + seasons in Leanback `VerticalGridView`s, so rows recycle). One primary action from
    new `SeriesDetailViewModel.resumeTarget` (RESUME / NEXT / START / REWATCH) + "Start over".
    Brand face bundled: `res/font/space_grotesk_bold.ttf` (OFL; Fire TV has no GMS font provider).
    Colors `values/colors_series_detail.xml` (`sd_*`), drawables `sd_*.xml`.
  - **Gotchas learned:** the Up Next placeholder row (`position 0, duration 1, 6%`) is not real
    progress — treat `position == 0` as "play next" (same test as `ContinueWatchingPresenter`).
    Leanback grids swallow UP at row 0 (`app:focusOutFront` defaults false) — it trapped focus in the
    season list. Don't give buttons a `minWidth` wider than the column (~274dp on a 1080p stick).
  - **Real episode names** — new `data/repository/EpisodeNameResolver.kt`: TMDB `search/tv` by name +
    year (exact normalized name, year ±1, otherwise no name — a wrong name is worse than "Episode 3"),
    then `tv/{id}/season/{n}`; 30-day SharedPreferences cache. The provider titles every episode
    "Show S01E01" and sends no TMDB id. `MediaTitleFormatter.episodeOwnTitle()` added for the rest.
  - **Watch Next card** (`overlay_binge_countdown.xml`, `player/BingeCountdownOverlay.kt`) — thumbnail
    + numeral + real name, gold fill draining out of Play now, no full-screen scrim. Shows at 20s left
    with a 15s countdown (`BINGE_SHOW_BEFORE_END_MS` / `BINGE_COUNTDOWN_SECONDS`), so the advance still
    lands ~5s before the end. `CountDownTimer` is the clock; the drain `ValueAnimator` is visual only
    (it obeys the system animator scale). BACK on the card = Cancel (was: exited the player); focused
    button now has a visible gold ring. `NextEpisodeResult` gained `episodeTitle` + `imageUrl`.

- **v4.2.17 (versionCode 105, released 2026-09-21 after a first attempt was reverted on 2026-09-20 — the historical notes below describe that first attempt)** — Provider cutover:
  flarecoral.com → bp-v2.net. The migration machinery below IS in the tree and shipping-ready;
  only the host string, the version bump and `update.json` were rolled back on 2026-09-20 after
  the new panel rejected a live account (it is not switched on yet). Re-applying is a three-line
  change. Kept here because the *reasoning* is the expensive part, not the diff.
  **The trap this release exists to avoid:** the host literal lives in exactly ONE place
  (`res/values/strings.xml` → `default_server_url`) and is read at exactly ONE call site
  (`LoginFragment:70`, on the login button). Everything else — auto-login, account refresh, every
  URL from `StreamUrlBuilder`, the speed test, the settings screen — reads the host **saved in
  EncryptedSharedPreferences at login time**. So swapping the string alone would have fixed only
  first-time logins and left the entire installed base hammering a retired host. **Fix (1):**
  `CredentialStore.load()` now rewrites a stale host onto `canonicalServerUrl` and re-persists it.
  `load()` is the single choke point all 8 consumers already go through, so one edit covers them
  all and nobody re-logs-in. Mirrors what `ooustream-mobile` shipped the day before
  (`lib/core/providers.dart:349`) — same shape on both clients, deliberately.
  **Fix (2) — new `data/repository/ProviderMigration.kt`,** run once per process from
  `OoustreamApp` on Dispatchers.IO, keyed on a `last_provider_host` marker. bp-v2.net is a
  **different panel**, so the provider's numeric ids are not guaranteed to carry over, and a stale
  row can resolve to *different* content rather than to nothing (the loud, easy failure). Drops
  `cached_categories`, `cached_streams`, `epg_cache`, `epg_pattern_cache`, `search_index`,
  `channel_scores`, `channel_watch_log`, `vod_cast` (new `VodCastDao.clearAll()`). Deliberately
  NOT dropped: `favorites` / `watch_progress` / `series_tracking` (real user data —
  `WatchHistoryPruner` already drops history rows absent from the live catalog, which beats a
  blanket wipe) and `poster_cache` (keyed by TMDB id, which is provider-independent). The marker
  is written LAST so a throw mid-way retries the whole cleanup next launch instead of leaving it
  half-applied. A fresh install records the marker and skips the work entirely.
  **Fix (3) — parental controls, the highest-severity consequence of an id-space change.** Blocks
  are stored as `(section, categoryId)`; on a new panel those ids either match nothing (adult
  categories silently reappear) or match a category the user never blocked. `BlockedCategoryEntity`
  already carries `categoryName`, which IS stable across panels, so new `ParentalRemapState` arms
  the three sections and `ContentFilterManager.remapBlockedCategories(section)` rebuilds the rows
  by name. Two details that are load-bearing: it **fetches the category list itself** rather than
  accepting the caller's (several callers pass filtered or favourites-only lists, and a partial
  list looks exactly like "these categories no longer exist" → silent deletion of blocks); and an
  **empty** catalogue is treated as a failed fetch, never as "block nothing". Until a section's
  re-match lands, `filterCategories` falls back to matching blocks BY NAME and re-asserts
  adult-by-name blocking for any section where the user had already blocked adult content — so
  there is no unprotected window. On failure the section stays armed and every later browse
  retries. Adult categories are re-blocked only where the user had blocked adult content before,
  so no preference is invented. New diagnostic events: `PROVIDER_MIGRATION`, `PARENTAL_REMAP`.
  **`update.json` `mandatory` set true** — note it is cosmetic (`UpdateFragment:131` only appends
  " (Required)" to a label), but an un-updated install cannot reach the service at all.
  **VERIFICATION — read this before trusting the release.** `assembleRelease` clean, both ABIs.
  On AFTKRT (192.168.1.82) a real 4.2.16 install was upgraded in place: it came up **still signed
  in** (no login prompt, greeting still "Oouchie247"), Home rendered, Continue Watching intact.
  **The app is provably talking to the new host** — the two panels have distinct signatures
  (`bp-v2.net/player_api.php` answers **401** to any request, `flarecoral.com` answers **404**),
  and the app logged `OOUSTREAM_PLAN: refreshPlan result=false failure=HTTP 401`. **But that 401
  also means the account was NOT yet accepted by bp-v2.net on 2026-09-20** — consistent with the
  provider saying the new URL goes live "tomorrow". So the credential migration and the host swap
  are verified; **playback against the new panel, and the parental re-match (which needs a real
  catalogue), are NOT.** Re-verify both on .82 after the provider cuts over, before releasing.
  **Files:** new `data/repository/ProviderMigration.kt`, `parental/ParentalRemapState.kt`;
  modified `res/values/strings.xml`, `data/repository/CredentialStore.kt`,
  `data/local/dao/VodCastDao.kt`, `parental/ContentFilterManager.kt`, `OoustreamApp.kt`,
  `app/build.gradle.kts`, `update.json`. Plan + evidence: `tasks/provider-cutover-bp-v2.md`.

- **v4.2.16** — LIVE supply-stall watchdog was never armed + track-selector reuse crash (versionCode
  104). Triaged from customer coachcdjo's debug export (`2026-09-12_16-11-coachcdjo-DL-CD3FC3C6`,
  AFTKM / mt8696 / 1.63GB / API 30, on 4.2.15). Report was "channels aren't playing". **Log shape:
  12 live tunes, ZERO ever reached `state=READY`, ZERO `DECODER_INIT`, and — the decisive detail —
  ZERO `SOURCE_STALL` / `WATCHDOG` / `RETRY` / `BUFFER_COMPLETE` events**, including across one
  101-second unbroken `BUFFERING` stretch that ended only when the user backed out (surfacing as
  `ExoTimeoutException: Detaching surface timed out`, i.e. a wedged playback thread). Exactly ONE
  `event=BANDWIDTH` in ~25 minutes, so essentially no bytes were arriving. Link was gigabit WiFi;
  `DEVICE_TIER tier=MID goodMtk=true`; `isTV=true`. Breakdown of the 12: **6** hung in BUFFERING
  forever, **3** were refused with HTTP 407, **3** crashed.
  **(1) ROOT CAUSE of "channels aren't playing" — `startStallDetector()` is edge-triggered and the
  LIVE path misses the edge.** Its ONLY call site is inside
  `corePlayerListener.onPlaybackStateChanged(STATE_BUFFERING)`. But `corePlayerListener` is created
  ~600 lines and attached (`attachPlayerListener()`) ~1100 lines AFTER the LIVE branch's
  synchronous `player?.prepare()` in the same `onViewCreated`. **Verified against the Media3 1.10.0
  sources in `ffmpeg-build/media3-source`** (not inferred): `ExoPlayerImpl.prepare()` masks state to
  `STATE_BUFFERING` and calls `updatePlaybackInfo` → `listeners.flushEvents()` **synchronously in
  that same call**, and `ListenerSet.queueEvent` does
  `CopyOnWriteArraySet listenerSnapshot = new CopyOnWriteArraySet<>(listeners)` — it **snapshots the
  listener set at queue time**, so attaching later in the very same main-thread block still misses
  the event. The initial BUFFERING edge therefore reaches only `diagnosticListener` (attached early,
  which is why `state=BUFFERING` IS in the log). A live channel that then never delivers enough to
  reach READY produces **no second state edge**, so the detector coroutine was never created at all
  — no stall escalation, no retry, no error, just an endless spinner. **LIVE-ONLY by construction:**
  VOD/SERIES take the `needsResume` branch whose `prepare()` sits inside a coroutine suspended on
  `getResumePositionSync()` (a Room query), resuming *after* `onViewCreated` returns and therefore
  after the listener is attached. This is why every prior stall-detector triage looked correct — it
  was, on VOD. **Fix:** call `startStallDetector()` once directly after the prepare if/else in
  `onViewCreated` (level-trigger, not edge-trigger). Safe unconditionally — the poll loop already
  no-ops while `playbackState != STATE_BUFFERING`. Also made `startStallDetector()` **idempotent**
  (`if (stallDetectorJob?.isActive == true) return`) instead of cancel-and-relaunch: the old form
  reset `lastBufferedMs`/`staticSinceMs` on every call, so a stream flapping BUFFERING↔READY faster
  than the ~20s arming window could never escalate — the same edge-retrigger starvation the frame
  watchdog already guards with `if (frameWatchdogJob?.isActive != true)`. New `SOURCE_STALL_ARMED`
  diagnostic event so a future export can distinguish "watchdog ran and stayed quiet" from "watchdog
  was never armed" — that ambiguity is precisely what hid this bug.
  **(2) Crash — a `TrackSelector` was handed to a second ExoPlayer while the first still owned it.**
  All 3 `rebuildPlayerWith*` paths passed the shared `trackSelector` field to
  `ExoPlayer.Builder.setTrackSelector()`. Media3 1.10.0 `TrackSelector.init()` opens with
  `checkState(this.listener == null)` and **only `release()` clears that field**;
  `ExoPlayerImplInternal.releaseInternal()` (which calls `trackSelector.release()`) runs on the
  **playback thread**, and `ExoPlayerImplInternal.release()` blocks for just
  `DEFAULT_RELEASE_TIMEOUT_MS = 500`ms waiting for it. `ExoPlayer.release()` does **not throw** when
  it loses that race (it reports `ExoTimeoutException` via `onPlayerError`), so `safeReleasePlayer`'s
  catch never fires and we proceed to build the next player → `IllegalStateException` out of
  `TrackSelector.init` → process death. On this customer's device the playback thread was demonstrably
  missing deadlines (6 × "Detaching surface timed out"), so it lost the race every time.
  **Correlation is exact: 3 × `TRACKS_CHANGED audio=[*audio/ac3 en 6ch]` → 3 ×
  `MTK_MULTICHANNEL_FFMPEG_REBUILD` → 3 × `PROCESS_EXIT reason=CRASH_JAVA`.** (mt8696 keeps the
  `channelCount >= 6` gate, so AC3 5.1 live channels hit it; AAC 2ch channels did not crash.)
  **Fix:** new `freshTrackSelector()` — builds a new `DefaultTrackSelector` and copies the outgoing
  one's `parameters` (every runtime mutation we make — language prefs, MIME order, resolution caps,
  per-track overrides, disabled track types — lives in `TrackSelectionParameters`, so state carries
  forward). Used by all 3 rebuild paths; the initial build site is unchanged. One shared helper, per
  [[project_rebuild_clone_drift]] — this is the **6th** instance of that family.
  **NOT fixed, deliberately (provider/network side, no app change can make these play):** the HTTP
  407 refusals arrive as OkHttp `ProtocolException("Received HTTP_PROXY_AUTH (407) code while not
  using proxy")`, NOT as `InvalidResponseCodeException`, so `httpStatusOf()` returns null,
  `isDeterministicHttpError()` is false, and the app burns the full retry ladder (measured: 5 retries
  / ~25s per channel) before showing a generic message. Worth a follow-up: teach `httpStatusOf` this
  OkHttp shape and add a 407 branch to `causeChainMessage`. Also note the account is
  `maxConnections=1`, and each crash killed the process without closing its stream socket, so the
  provider may have been holding a stale slot. **VERIFICATION STATUS — build-verified only
  (`compileDebugKotlin` + `assembleRelease` clean); NOT device-verified at release time** (shipped at
  the user's direction to get it to the reporting customer; the test sticks were not the fault path).
  Treat any live-playback regression report against this version with that in mind — the behaviour
  change is that a completely-static live buffer now triggers stop/retry after 15s (max 3 for LIVE)
  instead of hanging forever; a slow-but-progressing stream is untouched (250ms epsilon, v4.2.9
  design). **Files:** `player/OoustreamPlaybackFragment.kt`, `app/build.gradle.kts`, `update.json`.

- **v4.2.15** — Honest message + correct attribution for a provider HTTP 400; URL validation moved
  to the choke point (versionCode 103). **Device-verified on .82** (AFTKRT, release build).
  **The trigger was NOT an app defect** — proven, not inferred. User reported a 400 playing
  "Professor T (2021)". Direct probing of flarecoral with the real account showed the provider
  **lists but does not serve Season 5**: all 6 episodes (ids 2056173-2056178) return
  `400 Bad Request` + `Content-Type: video/x-matroska` + **zero bytes** from the delivery CDN
  (`74.119.149.x`, reached via a 302 from the origin), while **S1-S4 (24 episodes) return 206**
  with valid Matroska (`Content-Range: bytes 0-1/2735085614`, magic bytes `\x1aE`). Series
  `last_modified` = 2026-08-13 → S5 was added 4 days earlier and had never been servable. Scope
  checked: **0/10** of the most recently modified series have a dead newest episode, so this is
  per-title, not a provider-wide ingest failure. See
  `tasks/professor-t-400-triage-2026-08-17.md`. **This is a NEW SIGNATURE of the v4.2.2 "dead
  listing" class** — that one was HTTP **200** + `text/html` + empty body; this is HTTP **400** +
  `video/x-matroska` + empty body. The v4.2.2 `probeStreamContentType()` detector could never
  catch it: it only runs under `isUnrecognizedContainerError` (a 200 with an unreadable body),
  and a hard 400 throws `InvalidResponseCodeException` before any body parsing — and even if it
  ran, it greps for `text/html`. **Fixes:** (1) **`StreamUrlBuilder` is now the validation choke
  point** — `sanitizeExt()` (trim → strip leading dot → lowercase → accept only 2-5
  alphanumerics, else `"mp4"`) is applied INSIDE `vod()` and `series()`, fixing all ~10 scattered
  `containerExtension ?: "mp4"` sites at once instead of patching each; Kotlin's `?:` fires only
  on **null**, so an empty string survived every one of them and built a path ending in a bare
  `.`, which a panel answers with 400. The 2-5-alphanumeric rule is not invented — it is lifted
  from the already-correct `HomeFragment.containerExtFrom`. `episodeStreamId()` returns null for
  a non-numeric/≤0 id instead of coercing to `0`. (2) **`400 ->` branch in `causeChainMessage`**
  reusing the proven dead-listing copy; the old generic "Server returned error 400. Try again"
  invited a retry that can never succeed. (3) **Correct diagnostic attribution** — new
  `logFailFast()` logs `PROVIDER_DEAD_LISTING reason=http_400` instead of a bare
  `UNPLAYABLE_SOURCE`, so a customer export names the provider immediately; extracted
  `httpStatusOf()` and refactored `isDeterministicHttpError()` onto it (three sites did the same
  reflection walk). (4) **Clone drift closed** ([[project_rebuild_clone_drift]], 5th instance) —
  `PlayerViewModel.buildNextResult` was a byte-for-byte copy of the `SeriesDetailViewModel` pair;
  both now go through `StreamUrlBuilder`, and `buildNextResult` returns null for an unusable
  listing (which `resolveNextEpisode` already treats as "no more episodes"). That also stops a
  malformed URL being persisted into `watch_progress.extra` via `insertUpNextRow`
  (`PlayerViewModel.kt:203`) — see [[project_frozen_stream_urls]]. **Note:**
  `isDeterministicHttpError` **already** covered 400 (`code in 400..499 && != 408 && != 429`), so
  the app was correctly failing fast — it was NOT burning the retry ladder; the two 400s in the
  original log were the initial play plus a user-pressed **Retry**. **ON-DEVICE VERIFIED on .82:**
  S5 → dialog reads "This title isn't available from your provider right now. Try another title,
  or let your provider know." with correlated `Response code: 400`; S1 → `PlaybackState state=3`,
  `HW.omx.video.avc Got First Frame Render`, `1920x1080`, `error=null`, zero errors in that
  window — confirming `sanitizeExt` did not disturb working playback. Incidentally re-confirmed
  the v4.2.13 passthrough fix still holds (`AUDIOINFO: format: 2 … channels: 2` = decoded PCM,
  not bitstreamed). **Files:** `data/model/StreamUrlBuilder.kt`,
  `player/OoustreamPlaybackFragment.kt`, `player/PlayerViewModel.kt`,
  `series/SeriesDetailFragment.kt`, `series/SeriesDetailViewModel.kt`, `app/build.gradle.kts`,
  `update.json`. **Action for the provider:** series_id 43675 Season 5 is listed but not served.

- **v4.2.14** — Death records survive to the export: mirror ANR/native/LMK into the crash log
  (versionCode 102). **Device-verified on .82.** **The problem:** two "the app keeps crashing"
  reports on 2026-08-13 — td2733 (mt8696, v4.2.13) and gamalieland (AFTKA, v4.2.12), **both API 28**
  — came back with NO death record for that week, while both still carried a **February** stack
  trace from `crash_log.txt`. That asymmetry is the whole bug. `SessionIntegrityTracker` (v4.2.11)
  wrote `UNCLEAN_SHUTDOWN` / `PROCESS_EXIT` **only** to `StreamDiagnosticLogger`, which rotates —
  and the record is emitted at the start of the session **after** the death, so a customer whose
  app vanished, reopened it and kept watching had already rotated the evidence away before
  exporting. `crash_log.txt` is rolling but NOT time-based and survives app updates, which is
  exactly why six-month-old traces outlive this week's kills. **Fix:** new
  `CrashLogger.recordEvent(context, label, details)` writes a non-exception entry through the same
  append path (temp-file + rename, DELIM re-prefixing). The delimiter stays literally
  `"═══ CRASH "` so older files still split correctly; the kind is appended to the header instead
  (`═══ CRASH <ts> — v4.2.14 (102) — UNCLEAN_SHUTDOWN ═══`). `appendEntry` is now `@Synchronized`
  — the uncaught handler and the session-integrity worker are different threads doing
  read-modify-write on one file. `MAX_CRASHES` 5 → **12** so a run of low-memory kills cannot evict
  every real stack trace. **Deliberately filtered** to actual defects: `UNCLEAN_SHUTDOWN`, plus
  exits with reason ANR / CRASH_NATIVE / LOW_MEMORY / EXCESSIVE_RESOURCES / SIGNALED /
  INIT_FAILURE. `CRASH_JAVA` is **excluded** (the uncaught handler already wrote it *with* a stack
  trace — duplicating would evict a real trace from the capped file); reboots and backgrounded
  evictions stay diagnostic-only since both are normal and would bury the genuine entries; the ANR
  thread dump stays in the diagnostic log, only the one-line record has to survive.
  **ON-DEVICE VERIFIED on .82** (AFTKRT, debug build via `run-as`): `am crash` → untagged entry
  with stack trace at 20:38:25 → relaunch appended `— UNCLEAN_SHUTDOWN screen=OoustreamPlaybackFragment,
  foreground=true, sessionLasted=41265s, version=4.2.13 (101), freeRam=577MB` at 20:38:31; **zero**
  `PROCESS_EXIT` lines reached `crash_log.txt` (CRASH_JAVA and USER_REQUESTED both correctly
  excluded) while all three remained in the diagnostic log; July and August entries survived the
  write, confirming the raised cap. **Also learned this session (not a code change):**
  `StreamDiagnosticLogger.rotateIfNeeded` compares `now - file.lastModified()`, and every write
  refreshes `lastModified` — so an actively-used log **never** ages out (gamalieland's single file
  spans 10.7 hours) while an idle app spawns near-empty stubs. Real behaviour is "one file per
  usage burst", NOT the documented 30-min/90-min window. **Files:** `common/CrashLogger.kt`,
  `common/SessionIntegrityTracker.kt`, `app/build.gradle.kts`, `update.json`.

- **v4.2.13** — ROOT-CAUSE FIX: EAC3 HDMI passthrough freeze + inline S/E titles + new brand lockup
  (versionCode 101). **ON-DEVICE VERIFIED on .82** (AFTKRT mt8696, HDMI sink that advertises Dolby),
  release/R8 build. **(1) The freeze.** Customer report `2026-08-10_19-26-Oouchie-DL-23049E80.txt`
  (a THIRD AFTKRT, `3a6fa453c50e472e`, on 4.2.12) showed the 2026-08-08 passthrough stall twice in
  one day: 16:33 "The Closer — Show Yourself" `AUDIO_STALL silent=15001ms mime=audio/eac3 ch=2`
  mid-episode (recovered ~30s via the ladder + hard reset), and 19:24 "Flashpoint" resumed at 7:42 →
  frozen clock right after the resume-seek → the VIDEO watchdog burned HW → SW → FFmpeg
  (`WATCHDOG_MTK_SW_FALLBACK`, `MediaCodecVideoRenderer error` ×3) → `WATCHDOG_SLIDESHOW_GIVE_UP` →
  a FALSE "video format not supported" dialog. **Video was never the fault** — see
  `[[project_eac3_passthrough_stall]]`. **Fix:** `AudioPipelineFactory.buildAudioSinkSafely` now
  builds the sink with the **no-context** `DefaultAudioSink.Builder()`. Verified against the local
  Media3 1.10.0 clone: `Builder(context)` **ignores** `setAudioCapabilities` (it hands
  `AudioTrackAudioOutputProvider` the context so it probes the HDMI EDID live, and installs a
  capabilities receiver); the no-arg builder pins `DEFAULT_AUDIO_CAPABILITIES`, whose only profile is
  `AudioProfile(C.ENCODING_PCM_16BIT, …)` — so `supportsFormat(eac3/ac3/dts)` is false, the renderer
  must decode, and the existing ChannelMixing downmix applies. Null context costs only API-34
  virtual-device routing (irrelevant on a stick). One shared function ⇒ all four factory variants and
  every rebuild path ([[project_rebuild_clone_drift]]). **(1b) The Home hero trailer was a second,
  unguarded passthrough source** — found only because the release build still logged
  `audio_output: hdmi, format: eac3, channels: 6` after the sink fix: `HomeFragment.startHeroPreview`
  built a **bare** `DefaultRenderersFactory`, and the 4K hero titles carry EAC3 5.1, so merely
  sitting on Home bitstreamed Dolby to the TV. Now uses the shared factory. (`IntroSplashFragment`
  audited and deliberately left alone — `res/raw/intro.mp4` is AAC 2ch, ffprobe-confirmed.)
  **Verification:** every `AudioTrack` is now `format: 2` (PCM 16-bit) 2ch — trailer AND main player,
  on the same 6ch-EAC3 title that produced `format: 6` before; three seek bursts each advanced the
  clock with `speed=1.0`; zero `AUDIO_STALL` / `WATCHDOG` / crash. **Tradeoff (deliberate):** AVR and
  soundbar users get stereo PCM instead of bitstream Dolby. A "Dolby passthrough: Off / Auto" setting
  is the follow-up if anyone asks; correctness over format first. **(2) Season/episode inline on
  every display.** v4.2.12 stripped `SxxEyy` on the assumption a badge showed it — but only Continue
  Watching has that badge; the player title and Watch It Again have none. `MediaTitleFormatter` now
  RENDERS the token as its own segment ("The Closer – S1 E3 – The Big Picture"). Precedence, in
  order: caller season+episode → a token parsed from the raw string (it carries a real season) →
  partial caller info. `episodeTitle()` and `cleanDisplayTitle()` both take `seasonNum`/`episodeNum`;
  all 5 call sites pass them (`SeriesDetailFragment.playEpisode`, `PlayerViewModel.buildNextResult`,
  the playback-fragment entry sanitizer, ContinueWatching + WatchItAgain presenters). Idempotent, so
  re-cleaning a clean title is a no-op and legacy compounded strings still collapse. JVM-verified
  13/13 (incl. the screenshot string, VOD untouched, "Mission: Impossible" keeping both halves).
  **(3) New brand lockup on every screen.** The app was shipping the legacy raster logo, which
  carries the misspelled tagline "**Seamiess** Streaming Technology" — the exact typo the portal's
  `BrandLockup.tsx` was built to escape. Regenerated `logo_full.png` to match that lockup (TV mark on
  a cyan-ringed tile + "OOUStream" with OOU in the `#00d4ff`→`#7c3aed` gradient + "IPTV · LIVE TV",
  **no tagline**), rendered from the portal's own `logo-mark.png` and its real Space Grotesk 700 /
  JetBrains Mono 600 webfonts. One drawable feeds all 11 screens. `app_banner`/`tv_banner`
  regenerated too (they carried the same typo onto the Fire TV home row). **Also fixed:** the 7
  `header_center_logo` slots used `android:scaleType="center"`, which draws at native pixel size —
  with a correctly-sized asset that overflowed the header badly on device; changed to `fitCenter`
  (the right behavior for a logo, and the old logo only "worked" because ~64% of its canvas was
  transparent padding). **Files:** `common/AudioPipelineFactory.kt`, `common/MediaTitleFormatter.kt`,
  `home/HomeFragment.kt`, `home/ContinueWatchingPresenter.kt`, `home/WatchItAgainPresenter.kt`,
  `player/PlayerViewModel.kt`, `player/OoustreamPlaybackFragment.kt`, `series/SeriesDetailFragment.kt`,
  7 layout XMLs, 3 drawables, `app/build.gradle.kts`, `update.json`.

- **v4.2.12** — Clean series/movie display titles (versionCode 100). From a user photo (IMG_9314):
  player title read "The Closer (2005) - The Closer (2005) - S01E03 - The Big Picture - The Closer
  (2005) - S01E02 - About Face". Two stacked defects in the binge path: (1)
  `PlayerViewModel.buildNextResult` built `"$seriesName - $epTitle"` with no dedupe, but provider
  episode titles already embed "Series (Year) - SxxEyy - Title"; (2) its series-name fallback was
  `info.info?.name ?: streamName` — the CURRENT full display title — so titles compounded across
  every episode advance AND were persisted into `watch_progress`, which Continue Watching re-served
  forever. **Fix:** new shared `common/MediaTitleFormatter.kt` — `episodeTitle()` renders
  "The Closer – About Face" (strips series-name occurrences, SxxEyy tokens since the "S1 E2" badge
  already shows them, and the trailing catalog year from the series segment; falls back "Episode N");
  `cleanDisplayTitle()` is the display-time retro-cleaner (exact-duplicate segment dedupe; for
  series also SxxEyy strip + first+last-segment collapse for legacy compounded strings — the
  current episode's title is always the final appended piece). Deliberately conservative: only
  exact case-insensitive matches are ever removed, so "Mission: Impossible - Dead Reckoning" keeps
  both halves. Used at BOTH build sites (`SeriesDetailFragment.playEpisode` — replaced its ad-hoc
  prefix strip — and `buildNextResult`) and at display time (playback-fragment entry sanitizes
  `streamName` for VOD/SERIES so legacy stored garbage displays clean and SELF-HEALS in the DB on
  the next progress save; `ContinueWatchingPresenter` + `WatchItAgainPresenter` clean at bind).
  A real `seriesName` now flows through `newInstance` (new optional arg, default "") into a new
  `PlayerViewModel.seriesName` field; the fallback chain is API name → seriesName → first segment
  of streamName — never the full streamName again. Verification: formatter logic unit-verified on
  the JVM (9 cases incl. the exact screenshot string → "The Closer – About Face"); compileDebugKotlin
  + assembleRelease clean. NOT device-verified at release time (display-only change). **Files:** new
  `common/MediaTitleFormatter.kt`; modified `player/PlayerViewModel.kt`,
  `player/OoustreamPlaybackFragment.kt`, `series/SeriesDetailFragment.kt`,
  `home/ContinueWatchingPresenter.kt`, `home/WatchItAgainPresenter.kt`, `app/build.gradle.kts`,
  `update.json`.

- **v4.2.11** — Process-death visibility: crashes we could never see are now recorded (versionCode
  99). **The problem:** `CrashLogger` hooks only `Thread.setDefaultUncaughtExceptionHandler`, so it
  records an uncaught JVM `Throwable` and nothing else. The three things that actually end this
  app's processes in the field are all invisible to it — **ANR** (no Throwable exists), **native
  SIGSEGV** (dies inside FFmpeg/MediaCodec with no Java frame), and the **low-memory killer**
  (SIGKILL, uncatchable). Firebase Crashlytics was wired up but had the same holes:
  `firebase-crashlytics-ndk` was never a dependency. Net effect: a customer debug export could say
  "no crashes" while the customer watched the app vanish repeatedly — which is exactly what
  happened with kennywal (no crash section at all) and oneal738 (two entries, both ~5 months stale,
  while he was reporting crashes that day). **Proof it was real:** the moment the new code ran on
  .82 it recovered that stick's own hidden history — `PROCESS_EXIT reason=ANR, 2026-07-30 08:07:29,
  pss=384MB`; `reason=LOW_MEMORY, 2026-08-06 11:02:06, pss=386MB`; `reason=LOW_MEMORY, 2026-08-06
  12:33:23, pss=473MB`. **Two low-memory kills in one day on a 1.63GB AFTKRT**, none of which had
  ever appeared in any report. That corroborates the known Home footprint problem (~420MB RSS after
  a Home exercise; one `NestedScrollView` holding ~15 `HorizontalGridView`s) and is the mechanism
  behind the recurring "app keeps crashing" tickets. **Fix — new `common/SessionIntegrityTracker.kt`**
  (installed from `OoustreamApp.onCreate`), deliberately TWO mechanisms because they cover different
  fleets: **(1) a liveness marker that works on EVERY API level** — a SharedPreferences flag set at
  process start and cleared only in `onActivityDestroyed` when `isFinishing` (via `commit()`, not
  `apply()`: a lost write here manufactures a phantom crash). Still set at the next launch ⇒
  `UNCLEAN_SHUTDOWN` with last screen, foreground flag, session duration, version and free RAM.
  **This is the one that covers the actual problem fleet — AFTSS and AFTDCT31 are API 28.**
  **(2) `ApplicationExitInfo` on API 30+** — the system's authoritative reason plus the ANR thread
  dump, deduped by timestamp so old exits aren't re-logged every launch. Foreground state is tracked
  separately on purpose: Android evicting a *backgrounded* process is normal reclaim, logged quietly
  as `BACKGROUND_EVICTION`; only a death while on screen is `UNCLEAN_SHUTDOWN`. Screen name comes
  from ONE `registerActivityLifecycleCallbacks` + `registerFragmentLifecycleCallbacks(cb, true)`
  inside the tracker — no per-fragment edits anywhere. **Also fixed in `CrashLogger`:** every entry
  now carries `— vNAME (CODE)` (the file is rolling and survives app updates, so entries had no
  version while the report header showed only what was installed at export time — that
  misattribution burned two triages in one day); the split/join bug that ate the header off the
  FIRST entry (`joinToString(DELIM)` used it as a *separator*; now `joinToString("") { DELIM + it }`,
  which also retroactively repairs old files — verified: the previously headerless
  `2026-07-21 09:57:31` entry came back with its `═══ CRASH ` prefix); and the write is now
  temp-file + rename so a death mid-write can't truncate the one artifact we need. **Added
  `firebase-crashlytics-ndk`** for native SIGSEGV capture (+1.20MB arm64 / +0.67MB armeabi).
  **ON-DEVICE VERIFIED on .82** (AFTKRT, API 30, debug build via `run-as`): `am crash` →
  `UNCLEAN_SHUTDOWN screen=HomeFragment, foreground=true, sessionLasted=50s, version=4.2.10 (98),
  freeRam=535MB` + `PROCESS_EXIT reason=CRASH_JAVA`, dedup confirmed on the second launch, no
  leftover `.tmp`. Gotchas found: `write()` in `StreamDiagnosticLogger` is **already**
  `@Synchronized` (adding another fails with "This annotation is not repeatable"); `adb shell kill
  -9 <pid>` is **not permitted** for another app's uid — use `am crash <pkg>` or `am force-stop`.
  **Files:** new `common/SessionIntegrityTracker.kt`; modified `common/CrashLogger.kt`,
  `OoustreamApp.kt`, `gradle/libs.versions.toml`, `app/build.gradle.kts`, `update.json`.

- **v4.2.10** — Live-TV rebuffer loop (Media3 stuck-detector false positive) + 3 Home ANR fixes
  (versionCode 98). Triaged by **live instrumentation of two AFTKRT sticks (.82 / .84) running 4.2.9**,
  not from a customer export. Two separate user reports: "still buffering" and "still crashing a lot".
  **(1) Live TV rebuffered every ~2 minutes, forever.** Media3 1.10.0's `StuckPlayerDetector`
  ships a `StuckPlayingNotEndingDetector` that arms once `isPlaying && duration != C.TIME_UNSET &&
  position >= duration` and throws after `DEFAULT_STUCK_PLAYING_NOT_ENDING_TIMEOUT_MS` (60_000):
  `StuckPlayerException: Player stuck playing without ending for 60000 ms`. Our live channels are
  served as **progressive** media, so the extractor derives a finite **bogus duration (~60-70s)**;
  playback sails past it and 60s later the detector fires → `onPlayerError` → generic retry ladder →
  `showBufferingOverlay(true)` → `delay(RETRY_DELAYS_MS[0]=1s)` → re-`prepare()`. `STATE_READY` resets
  `retryCount`, which is *why it repeats forever* instead of surfacing as a hard failure. Measured on
  BOTH sticks: a metronomic **131.8s** period (.82: 23:47:00.1 → 23:49:11.9 → 23:51:23.6), each event
  tearing both codecs down with ~1.5s to first frame. **Network was ruled out on-device:** the stream
  arrived as a regular ~4MB burst every 5s (~5.5Mbps, matching the decoder's own
  `bitrateInKbps=4600-6300`) with zero gaps, and a VOD in the same session held a healthy **28→64s**
  buffer refilling at ~60Mbps (i.e. v4.2.9's load-control fix is confirmed working — this was a
  different bug wearing the same symptom). **Fix:** new `player/PlayerStuckDetection.kt` —
  `ExoPlayer.Builder.withoutBogusLiveDurationStuckDetection()` = `setStuckPlayingNotEndingTimeoutMs(
  Int.MAX_VALUE)` (the setter asserts `> 0`, so there is **no disable sentinel**; MAX_VALUE ms ≈ 24.8
  days). Applied at **all 7 stream-playing builder sites** — the 4 in `OoustreamPlaybackFragment`
  (initial + all three `rebuildPlayerWith*`), both in `MultiViewPlayerManager`, and
  `LivePreviewManager`. ONE shared function on purpose: hand-copied rebuild clones drifting from the
  initial path is now a 4-time repeat offender (v3.6.3 cues, v4.2.5 DV wrap, v4.2.9 load control +
  stats). Deliberately NOT gated to `ContentType.LIVE`: a VOD whose container advertises a wrong short
  duration falls into the identical loop, and a provider-supplied duration isn't trustworthy. Only this
  one detector is disabled; stuck-buffering / stuck-playing-no-progress / stuck-suppressed keep their
  defaults, and we already own better signals (frame watchdog for STATE_READY, `SOURCE_STALL` for
  STATE_BUFFERING). **(2) "Crashes" were ANRs on the Home screen — v4.2.7's fix did NOT close the
  class.** All four `data_app_anr` records on .84 were `Input dispatching timed out … Waited 5000ms for
  KeyEvent`, zero `data_app_crash` for our package. Three on 4.2.6, **one on 4.2.9** (07-29 17:07:55,
  26s into a COLD launch 1 min after a reboot, with `kswapd0` at 38% CPU, **4,841 major faults**, and
  `/proc/pressure/memory some avg10=31.54 full avg10=6.18`). Three distinct main-thread offenders,
  each verified against HEAD and each fixed: **(a)** `PosterPresenter.bindQualityBadge` called
  `setBackgroundResource()` on EVERY bind from `onBindViewHolder` — the 4.2.9 ANR froze in
  `AssetManager.nativeOpenXmlAsset` **holding the AssetManager lock** mid leanback layout. Now caches
  each badge's `Drawable.ConstantState` once and hands every view its own `newDrawable()` (sharing one
  Drawable instance across recycled views is unsafe — bounds/callback are per-instance; safe without a
  theme because all four badges are plain `<shape>`s with literal colors). Also collapsed the duplicated
  quality when-chain into the existing `resolveQualityLabel()`. **(b)** `HomeViewModel` genre-row block
  ran in a bare `launch {}` ⇒ inherited `viewModelScope` = **Dispatchers.Main**, filtering the FULL vod
  list per candidate category and sorting each — one ANR froze in `TimSort.mergeLo` →
  `Double.parseDouble`. Now `launch(Dispatchers.Default)`, plus decorate-sort-undecorate (
  `sortedByDescending { }` evaluates its selector INSIDE the comparator, so a String→Double parse there
  costs O(n log n) parses, not n). Moving it off-main also stops `_genreRows.value=` from resuming
  HomeFragment's `Main.immediate` collector **inline**, so row construction gets its own frame.
  **(c)** `HomeFragment.renderGenreRows` built up to 4 `HorizontalGridView`s + adapters in one
  main-thread frame (two ANRs froze in `HorizontalGridView.<init>` and `TextView.setTypeface`). Now
  extracted to `addGenreRow()` driven **one row per frame** via `awaitFrame()` from a cancellable
  `genreRowsBuildJob` (cancelled on a newer emission so pending continuations can't append into a
  just-cleared container). **ON-DEVICE VERIFIED on .84** (installed over the release build with
  `install -r`, same keystore, user data preserved): 6m40s of continuous live TV → **zero**
  `StuckPlayerException` (vs 3 expected in that window), zero codec teardowns, 76 unbroken 5s decoder
  heartbeats, pid stable; Home genre rows ("2025 Movies", "4K Movies") render with content; all three
  badge variants paint correctly (green 4K, gold HD, grey SD); no ANR or fatal in the session.
  **Known-unfixed (pre-existing, out of scope):** the app measures ~330MB RSS during playback and
  ~420MB after a full Home exercise, vs the CLAUDE.md budget of browsing <150MB / playback <200MB —
  Home is still one `NestedScrollView` holding ~15 `HorizontalGridView`s, which is the structural
  driver behind the memory pressure that triggers these ANRs. **Files:** new
  `player/PlayerStuckDetection.kt`; modified `common/PosterPresenter.kt`, `home/HomeViewModel.kt`,
  `home/HomeFragment.kt`, `player/OoustreamPlaybackFragment.kt`, `player/LivePreviewManager.kt`,
  `multiview/MultiViewPlayerManager.kt`, `app/build.gradle.kts`, `update.json`.

- **v4.2.9** — Buffer starvation after decoder rebuild + stall recovery + live stats (versionCode 97).
  Diagnosed by **live instrumentation of a running 4.2.8 session** on AFTKRT (mt8696, Fire TV Stick 4K
  Max) while the user was mid-movie — not from a customer log export. User report: "keeps buffering and
  I see no buffer or bitrate."
  **What the measurements ruled OUT (all on-device, same session):** ISP 330-370 Mbps from a machine on
  the same LAN; WiFi RSSI **-47 dBm @ 1201 Mbps** on 5 GHz; CPU **310% of 400% idle**; GC pauses
  100-220 **microseconds**; `MemFree` 52-70 MB and `SwapFree` **flat across every stall and recovery
  transition** (an early memory-pressure hypothesis was explicitly refuted by that flatness — worth
  remembering, ZRAM at 91% used looks alarming and was a red herring). Refill bursts were measured at
  **163 Mbps** (20,346 KB/s). The network was never the constraint.
  **How the root cause was found:** sampling `/proc/net/tcp` + `/proc/net/dev` + `dumpsys media_session`
  together, once per second. The stream socket (74.119.149.88:80) stayed ESTABLISHED with `rx_queue`
  pegged at a byte-identical 1,232,736 for 42 consecutive samples while the buffer drained. The buffer
  sawtooth refilled at **~12s** and ceilinged at **~28s** — the exact signature of
  `BufferConfigs.forLowMemory(VOD)` = **10s/30s**. AFTKRT should be on 15s/45s. The MediaSession id
  `ooustream_playback_ffmpeg_*` proved `rebuildPlayerWithFfmpegPreferred()` had fired.
  **Root cause 1 — load-control drift across rebuild clones (the real bug).** v4.2.4 raised the buffer
  for devices with >=1.4GB RAM (`memoryClass <= 192 && totalMemGb < 1.4f`) but only in the INITIAL build
  path. All three `rebuildPlayerWith*` paths kept the old `memoryClass <= 192` gate alone, so on AFTKRT
  (memoryClass 192, **1.63GB**) any decoder rebuild silently halved the buffer to the low-memory
  profile, and also downgraded `forContentTypeAndQuality(type, tier)` to the tier-blind
  `forContentType(type)`. **This is the THIRD time a rebuild clone drifted from the main path** (v3.6.3
  cueListener, v4.2.5 DolbyVisionBaseLayer wrap). Fix: one `buildLoadControl()` used by all four sites.
  **Root cause 2 — the STATE_BUFFERING watchdog fired on the wrong condition.** `startFrameWatchdog` is
  STATE_READY-only by design (double-guarded: the `:1994` state gate AND the v4.2.4
  `WATCHDOG_STARVATION_BUFFER_MS` check), so it is correctly silent on a supply fault — that belongs to
  `startStallDetector()`. **An adversarial verification pass caught a wrong assumption mid-implementation
  and it is worth recording: the stall detector DOES already call `p.stop()` before re-preparing** (it
  was confused with the `onPlayerError` retry path, which really does bare `prepare()`+`play()`). So the
  first draft — a second starvation watchdog inside the frame watchdog — was DISCARDED: it duplicated an
  existing recovery and raced it to re-prepare the same player. The shipped fix instead corrects the real
  flaw in the existing detector: it was a blind `delay(timeout)` that escalated on **time-in-BUFFERING
  alone**, so a slow-but-genuinely-progressing refill got torn down and restarted from scratch — the same
  pathology the v4.2.4 starvation guard exists to prevent, and strictly harmful on a thin connection. It
  now POLLS every 2s and escalates only when `bufferedPosition` has been **completely static** for the
  content's stall timeout (30s VOD/SERIES, 15s LIVE). A thin-but-live stream advances `bufferedPosition`
  every poll and is never touched; a dead source is caught. Recovery, the `retryCount` ladder and the
  exhaustion dialog are **unchanged** — only the trigger is gated. One mechanism per fault class: frame
  watchdog owns STATE_READY (decoder), stall detector owns STATE_BUFFERING (supply). New event:
  `SOURCE_STALL` (logs static duration, retry index, buffer depth, channel).
  **Root cause 3 — the instrument was disconnected by the thing it should have measured.**
  `stats.attachPlayer()` was called exactly once, on the initial player; the rebuild paths re-attached
  the core listener and cue listener but never the stats overlay, so after any rebuild it polled a
  **released** player → no buffer, no bitrate. Fix: `rebindPlayerDependents()` (listener + cues + stats)
  at every rebuild site, plus a try/catch in the overlay so a released player can never kill the polling
  coroutine.
  **Root cause 4 — bitrate could never display anyway.** The overlay read `videoFormat.bitrate`, which is
  `Format.NO_VALUE` for the progressive IPTV containers this app plays. It now shows **measured
  throughput** from the player's `DefaultBandwidthMeter` (tracked in a new `currentBandwidthMeter` field,
  re-pointed on every rebuild) alongside the declared rate when present, plus a **rebuffer counter** and
  a `(buffering)` state marker; poll interval 2s→1s so the sawtooth is legible.
  **Triage lesson worth keeping:** a constant `rx_queue` is ambiguous on its own (steady-state flow
  produces it too) — it only proves the app stopped reading when paired with simultaneous ~0 throughput.
  And coasting without reading *between* min and max buffer is normal `DefaultLoadControl` hysteresis,
  NOT a bug; the bug was the runway being half its intended size and nothing recovering at zero.
  **Files:** `player/OoustreamPlaybackFragment.kt` (buildLoadControl + rebindPlayerDependents +
  source-stall watchdog + currentBandwidthMeter), `player/StreamStatsOverlay.kt`.
  **Verification status:** see the release notes — build state and device-verification are recorded there
  honestly rather than assumed.

- **v4.2.8** — Fix 4K-series-binge LMK kill (concurrent pre-buffer decoder) (versionCode 96). The gapless
  binge pre-buffer ran a SECOND concurrent decoder near the end of an episode; on QHD/4K that pushed the
  process to ~1.4GB and the kernel low-memory killer foreground-killed the app, which users reported as
  "crashing". Gated pre-buffer off for high-resolution video (`isHighResVideo`); HD/1080p series still
  switch seamlessly. LMK dumps are not exceptions — read the RSS-vs-GpuMemory split.
  (Entry backfilled from the commit + memory index; see `[[project_4k_binge_lmk]]`.)

- **v4.2.7** — Fix Home/Movies/Series ANR (main-thread poster-card inflation) (versionCode 95). The
  "app keeps crashing" reports were ANRs, not crashes: main-thread poster-card inflation under heap/GC
  pressure (3813 views, free=0MB). Fix = ViewStub the ProgressBar + gate the shimmer animator. NOTE a
  shared `RecycledViewPool` is UNSAFE in leanback (viewType is keyed by presenter index).
  (Entry backfilled from the commit + memory index; see `[[project_anr_poster_inflate]]`.)

- **v4.2.6** — mt8695/mt8167 Dolby-audio-at-any-channel-count → FFmpeg (versionCode 94). Triaged from
  customer kiarawil's `Repport.docx` (AFTSS Fire TV Stick Lite, mt8695, 900MB, v4.2.5): BMF series MKVs
  (1080p AVC High + **EAC3 2ch**) froze after the FIRST video frame with a full, byte-frozen 30s buffer and
  `fps=0.0` — on the HW AVC decoder AND after the FFmpeg-video rebuild — ending in the honest "video format
  not supported" dialog (~26s). Same report: live AVC with **AC3 6ch→FFmpeg audio** played, AAC played.
  **Diagnosis (correlation, NOT device-verified — no mt8695 on the test network):** the v3.7.3
  `MTK_MULTICHANNEL_FFMPEG_REBUILD` gate required `channelCount >= 6`, so 2ch EAC3 stayed on the mt8695
  hardware decoder — the oldest documented false-claim failure on this chip (v2.3.5/v3.3.3). A silently
  stalled hardware audio decoder freezes the playback clock → video renders one frame and waits forever →
  the VIDEO watchdog misdiagnoses it and burns both video decoders. **Fix:** on known-bad MTK
  (mt8695/mt8167) the gate now fires for AC3/EAC3/DTS at ANY channel count (`isKnownBadMtkAudio ||
  ch >= 6`); mt8696 keeps >=6 (its hardware EAC3 works — device-verified via Black and Blue). Failure mode
  if the diagnosis is wrong = exactly v4.2.5's behavior (no worse); cost if hardware 2ch was fine = one
  rebuild inside the initial buffer window (v3.7.3 pattern, invisible). **Also:** removed the v3.7.12
  "720p cap retry" watchdog rung — unreachable (the FFmpeg rebuild restarts the watchdog, so the
  post-rebuild counter hits the give-up at reset=1 before `== 2` can match; kiarawil's log confirms
  `resets=1`) and a no-op lever anyway (`setMaxVideoSize` is a preference; can't deselect a single-bitrate
  track). Zero behavior change, code now matches reality. **Report also validated v4.2.4/5 in prod:**
  `WATCH_HISTORY_PRUNED type=vod removed=1 / type=series episodes=4` (pruner working),
  `VIDEO_TRACK_SUPPORT` diagnostic present, `isTV=true` correct on AFTSS. Files:
  `player/OoustreamPlaybackFragment.kt` (gate + dead rung).

- **v4.2.5** — 4K playback fix part 2: over-declared HEVC levels + rebuild-path format fixes (versionCode
  93). Fast-follow to v4.2.4 (which was emailed to 348 customers the same day but did NOT contain this fix).
  ON-DEVICE VERIFIED on AFTKRT with "4K: Black and Blue (2019)". **Bug class:** many 4K remuxes over-declare
  their HEVC tier/level — Black and Blue's codec string is `hvc1.2.4.H156.B0` (High tier Level 5.2, a
  4K@120-class claim) on 4K@24 content. The mt8696 HW decoder advertises ~L5.1, so Media3's paper
  profile-level check reports EXCEEDS_CAPABILITIES, and with our deliberate
  `setExceedRendererCapabilitiesIfNecessary(false)` the selector picks NO video renderer at all → audio over
  a black screen, fps=0.0 with a HEALTHY 10s buffer at 60-78Mbps, then the (misleading) "won't play smoothly
  on your current connection" watchdog give-up. FFmpeg players (IPTV Smarters) play the same file because
  they ignore declared levels. **Fix 1 (level normalization):** `DolbyVisionBaseLayer.maybeNormalizeHevcLevel`
  — at the same extractor seam as the DV rewrite, re-declare ONLY the tier+level token (H156→L150 etc.,
  derived from actual resolution/fps) under a triple fail-open gate: (1) declared string rejected by EVERY
  vendor HW HEVC decoder (`isFormatSupported`), (2) actual WxH@fps IS hardware-supported
  (`isVideoSizeAndRateSupportedV21`), (3) the normalized candidate provably passes. Profile byte untouched →
  Allwinner Main-10 protection intact. Every gate outcome logs (`HEVC normalize: ...`). **Fix 2 (the actual
  root of the on-device failure):** the v4.2.4 rewriter wrapped ONLY the main player's ExtractorsFactory;
  all three `rebuildPlayerWith*` paths were left unwrapped ("keep software fallback pristine" — wrong call:
  the rewrites are FORMAT-level, orthogonal to renderer choice). Black and Blue's EAC3 6ch audio triggers
  the v3.7.3 `MTK_MULTICHANNEL_FFMPEG_REBUILD` **3ms after** the main player had selected the normalized
  track; the rebuilt player re-extracted the raw H156 → video deselected again. Instrumented proof:
  `support=4 selected=true codecs=L150` → rebuild → `support=3 selected=false codecs=H156`. Now all four
  media-source-factory sites wrap with `DolbyVisionBaseLayer.wrap(...)`, so DV P7 + level fixes survive every
  rebuild. (This is also why Back to the Future worked in v4.2.4: TrueHD audio doesn't trigger that rebuild.)
  **Fix 3 (diagnostics):** permanent `VIDEO_TRACK_SUPPORT` event in onTracksChanged logging the selector's
  per-track verdict (`support=` 4 HANDLED / 3 EXCEEDS / 1 UNSUPPORTED_SUBTYPE, `selected=`, mime, codecs,
  res) — the audio-over-black-screen class is now identifiable from any customer debug export.
  **Verified sequence (15:43):** main player L150 selected → MTK audio rebuild → rebuilt player STILL L150
  selected → `DECODER_INIT OMX.MTK.VIDEO.DECODER.HEVC hw=true 46ms` → FIRST_FRAME in <1s → 24fps, dropped=0,
  buffer 15-24s. User-confirmed on screen. Files: `player/DolbyVisionBaseLayer.kt`,
  `player/OoustreamPlaybackFragment.kt` (4 factory sites + VIDEO_TRACK_SUPPORT).

- **v4.2.4** — 4K Dolby Vision → hardware decode + crash fix + buffer/CW fixes (versionCode 92). ON-DEVICE
  VERIFIED on AFTKRT (Fire TV Stick 4K Max, mt8696, 192.168.1.84) across a full diagnostic session.
  **Root cause (verified in Media3 1.10.0 source + on-device diagnostic logs):** the provider's "4K" catalog
  is largely **Dolby Vision Profile 7** remuxes (`dvhe.07.06`, 3840x2160 .mkv, + TrueHD 8ch). On a display
  that isn't Dolby Vision (the test TV is HDR10+HLG only), ExoPlayer must decode the DV **HEVC Main 10 base
  layer** — but `MediaCodecUtil.getAlternativeCodecMimeType()` maps DV profiles 4/8→hevc and returns **null
  for Profile 7** (deliberate: "deprecated / not always backward compatible"). So no HEVC decoder is ever
  offered; only the DV decoders (which reject P7) are tried → MediaCodecVideoRenderer reports
  FORMAT_EXCEEDS_CAPABILITIES(3) while the auto-registered FFmpeg video renderer reports FORMAT_HANDLED(4),
  and MappingTrackSelector picks the strictly-higher level → **single-threaded FFmpeg software HEVC** →
  ~0fps slideshow, black screen, and a **native SIGSEGV** (a ~4GB `malloc` integer-underflow allocating a 4K
  frame). The mt8696 HW HEVC decoder does Main 10 4K fine — it was simply never asked. IPTV Smarters plays
  the same files because IJKPlayer forces the HW HEVC decoder on the base layer.
  **Fixes (all this session, all device-verified on AFTKRT):**
  (1) **`player/DolbyVisionBaseLayer.kt`** (new) — wraps the main player's ExtractorsFactory and rewrites a
  DV Profile 7 video Format's `sampleMimeType` from `video/dolby-vision`→`video/hevc` (with a real Main 10
  codecs string), preserving the already-valid base-layer HEVC CSD (`initializationData`), colorInfo, and
  size/rate. Then the normal HEVC path selects `OMX.MTK.VIDEO.DECODER.HEVC` (index 0, FORMAT_HANDLED) over
  FFmpeg automatically. **Fail-open gate:** only fires when (a) mime==dolby-vision, (b) DV Profile 7 (codecs
  startsWith dvhe.07/dvh1.07 — NOT 4/8 which Media3 handles, NOT 5/9/10), (c) the display does NOT natively
  support DV, and (d) a real vendor HW HEVC decoder advertises Main 10 for the resolution (this is what keeps
  Allwinner/no-HW-HEVC boxes on the existing FFmpeg fallback). Verified: `DECODER_INIT=OMX.MTK.VIDEO.DECODER.HEVC`
  on the exact `dvhe.07.06` "Back to the Future 4K" title, steady 24fps, 0 dropped.
  (2) **Watchdog starvation guard** (`OoustreamPlaybackFragment.startFrameWatchdog`) — the frame watchdog was
  hard-resetting the (now hardware) decoder on a thin-buffer dip (throughput ≈ bitrate on these ~12Mbps
  files), which re-opened the connection and re-buffered from scratch in a 9-17s loop. Now: if
  `bufferedPosition − currentPosition < WATCHDOG_STARVATION_BUFFER_MS (2.5s)` when frames aren't advancing,
  it's data STARVATION, not a decoder stall — skip the reset and let ExoPlayer's own buffering ride it out.
  A genuinely stalled decoder stops consuming so its buffer GROWS → still caught. Verified: zero
  `WATCHDOG_HARD_RESET` after the guard; ~99s continuous play, then only brief settling.
  (3) **4K-DV watchdog crash guard** — the v4.2.3 4K-HEVC watchdog guard only matched `video/hevc`, so DV
  (`video/dolby-vision`) slipped past it into the generic ladder that rebuilds onto FFmpeg → the native
  crash. `is4kHevc` now also matches `VIDEO_DOLBY_VISION`, so 4K DV takes the HW-only recovery path and NEVER
  escalates to software. **Defense-in-depth:** `rebuildPlayerWithFfmpegVideoDecoder()` now hard-refuses any
  4K content (`FFMPEG_VIDEO_REBUILD_BLOCKED` + friendly error) since the FFmpeg renderer native-crashes on 4K.
  Verified: Back to the Future 4K DV played on the fix build (10:47) on HW with no crash, process stable 10+ min.
  (4) **RAM-gated bigger buffer** — a device can report `memoryClass<=192` (heapgrowthlimit) yet have plenty
  of RAM; AFTKRT is memoryClass 192 with 1.63GB total. It was being capped to the low-memory 30s buffer,
  starving high-bitrate 4K. Now `memoryClass<=192 && totalMem<1.4GB` gates `forLowMemory`; devices ≥1.4GB
  (AFTKRT) get the normal tier buffer (45-60s) — Ooustick (1GB) and AFTMM (1.28GB) stay capped. Safe now that
  video is off the Java heap (on HW). Verified: `BUFFER_CONFIG ... totalMem=1.63GB, lowMem=false`, deep 10-30s
  buffers on subsequent content.
  **Also bundled (per user "ship whole working tree" decision):** the Continue Watching provider-migration fix
  (`HomeFragment` rebuilds CW/Pick-Up URLs from current creds instead of replaying the frozen `watch_progress.extra`
  URL; new `WatchHistoryPruner` drops bookmarks whose ids are gone from the live catalog — see
  `[[project_frozen_stream_urls]]`), the upfront 4K refusal gate (`common/VideoDecoderCapability.kt`, fail-open),
  the streaming-client header fix (stream requests no longer carry the API `Accept: application/json` + double
  UA), and the Ooustick `isTV()` fix (`DeviceUtils` uses `!FEATURE_TOUCHSCREEN`; `layout-television/activity_main.xml`
  → runtime-selected `layout/activity_main_tv.xml` — see `[[project_ooustick_not_detected_as_tv]]`). **Verification
  status honestly split:** the DV/watchdog/buffer/crash fixes are device-verified on AFTKRT; the CW-migration +
  prune + 4K gate are build-verified + adversarially reviewed (4 rounds, all findings fixed) but NOT
  device-verified; the Ooustick fix is NOT verified here (no Ooustick connected). **Color caveat:** decoding the
  DV base layer as HDR10 drops the DV RPU/enhancement metadata — for dvhe.07.06 (HDR10-compatible base) it should
  look right, but not bit-for-bit the DV master. **Files:** new `player/DolbyVisionBaseLayer.kt`,
  `data/repository/WatchHistoryPruner.kt`, `common/VideoDecoderCapability.kt`; modified
  `player/OoustreamPlaybackFragment.kt`, `player/BufferConfigs.kt`, `player/StreamingDataFactories.kt`,
  `home/HomeFragment.kt`, `home/HomeViewModel.kt`, `common/DeviceTier.kt`, `common/DeviceUtils.kt`,
  `MainActivity.kt`, `OoustreamApp.kt`, DAOs, layout rename.

- **v4.2.3** — 4K HEVC fast-fail on Allwinner / generic Android-box decoders (versionCode 91). The frame
  watchdog recognizes a 4K HEVC title on a software decoder that can't sustain it and fails fast with an honest
  "this device can't decode it" message (~5s) instead of the ~2.5-minute thrash-then-error; on a HW decoder a
  4K stall hard-resets (network-dip recovery) and never swaps to software. See `[[project_allwinner_4k_hevc]]`.

- **v4.2.2** — Provider "dead listing" detection + message (versionCode 90). Follow-up to the v4.2.1 series
  triage. PROVEN root cause of the "series won't play" reports (direct fetch from flarecoral with a real
  account, 2026-06-17): the failing titles (The Chi all seasons, Power Book III/IV, By Blood, Will Trent) are
  **listed** by the provider (get_series_info returns them, so they appear in the app) but **not served** — the
  stream endpoint returns **HTTP 200 `content-type: text/html` with an empty body** instead of the normal
  `302 → CDN` that working titles return (verified: served titles redirect to `68.235.41.x/live/play/<token>`
  and deliver real Matroska; account was at 3/4 connections, ruling out the connection limit). A catalog scan
  (`tasks/series-playback-triage-2026-06-16.md`) measured **~21% of the series catalog dead** (15/72 probed;
  ~1,600 of 7,995 listings). This is provider-side — no app change can play a 0-byte response. The app change
  here makes the failure HONEST + diagnosable: on an `UnrecognizedInputFormatException` for VOD/SERIES, new
  `probeStreamContentType()` (shared OkHttp client, follows redirects, 8s call-timeout, range 0-1, self-closing)
  checks the stream's final Content-Type; if `text/html` → show "This title isn't available from your provider
  right now. Try another title, or let your provider know." and log a new **`PROVIDER_DEAD_LISTING`** diagnostic
  event (so future debug reports identify this instantly instead of a bare UnrecognizedInputFormat). Falls
  through to the existing container-ext retry when the probe fails or the type isn't html (no regression for
  real container mismatches). Single file: `player/OoustreamPlaybackFragment.kt`. `assembleRelease` clean; NOT
  on-device-verified at release time (error-path-only change). NOTE for triage: `PROVIDER_DEAD_LISTING` in a
  report = the provider isn't serving that title; escalate to the provider, not the app.
  **ALSO BUNDLED IN THE v4.2.2 RELEASE (the dead-listing entry above was authored as a single-file change, but
  the shipped APK also carries ~900 lines of TV Guide rework that was uncommitted in the working tree at
  release time):** EPG Guide upgrade in `epg/guide/*` (7 files) + `fragment_epg_grid.xml` (+273) +
  `item_guide_row.xml` + `strings.xml` + new drawables `bg_guide_pill.xml` / `ic_heart_outline.xml`. Adds: live
  channel preview pane while browsing the guide, a Now Playing / Up Next header for the selected channel, a
  toolbar (Global Search, Full Screen toggle, adjustable hours window, Jump to Now), hold-OK to favorite a
  channel (inline ★ hearts + reactive header indicator), paged timeline scrolling (⏩⏪ = Page, replacing the old
  ±2h), and back-from-playback focus-restore fixes (view recreated from XML while the fragment instance is
  retained — reset the header/preview gate on view recreation; selection committed in the adapter callback to
  avoid the v3.7.13 empty→populated focus -1 race, never via `post{}`). Device-verified informally by
  installing this exact APK on AFTMA08C15 sticks at 192.168.1.154 / .155 before release; not a formal
  guided walkthrough.

- **v4.2.1** — Series Playback & Connection Fixes (versionCode 89). Triaged from customer `Repport.docx`
  exports (`tasks/series-playback-triage-2026-06-16.md`, `tasks/repport-2026-06-12-triage.md`). Series
  episodes were failing on **4.2.0** with `UnrecognizedInputFormatException` → `CONTAINER_EXT_RETRY from=mkv
  to=mp4 authoritative=false` → **HTTP 551** → "server is having issues" (customers: rootzbar/AFTKRT,
  allinone/AFTSS; The Chi, Will Trent, By Blood; while VODs + The Newsroom played — so the engine is fine).
  Root cause = server-side 551 (Xtream stream-unavailable / **max-connections**), made worse + misdiagnosed by
  app bugs. Four fixes, all in `player/OoustreamPlaybackFragment.kt` (+ `home/HomeFragment.kt`):
  **(1) Series never swaps its container extension.** `PlayerViewModel.fetchRealVodExtension()` is VOD-only
  (returns null for SERIES → `authoritative=false`), so series fell into the `alternateContainerUrl` mkv↔mp4
  heuristic — but a series episode's extension is ALREADY authoritative (from `get_series_info` →
  `Episode.containerExtension`), so swapping mkv→mp4 requested a non-existent file → guaranteed 551 + a 2nd
  streaming connection. Now `viewModel.contentType == ContentType.SERIES -> null` in the `altUrl` when-block
  (~:1188) → series fail fast with the honest "broken or missing on your provider's server" message and use
  ONE connection per attempt. (VOD authoritative re-probe + heuristic unchanged.)
  **(2) Dedicated HTTP 551 message.** `causeChainMessage` mapped 551 via `in 500..599` → generic "server is
  having issues"; added a `551 ->` branch (before the 5xx catch-all) → "This title is unavailable right now.
  Your account may have hit its connection limit — close Ooustream on your other devices, then try again."
  **(3) Gapless binge pre-buffer gated on `maxConnections > 1`.** The pre-buffer `addMediaItem()`s the next
  episode while the current one streams — a 2nd concurrent connection — which 551s the playing episode on a
  1-connection account. `preBufferEnabled = (tier HIGH|MID) && userPlanManager.maxConnections.value > 1`
  (~:317; injected `userPlanManager`, @Singleton, refreshed at launch/login; default 1 → safe legacy fallback).
  New `PREBUFFER_GATE` diagnostic logs `enabled/tier/maxConnections`.
  **(4) Watch Next release-before-navigate.** The Watch-Next overlay (the only in-player nav spawning a 2nd
  player fragment) did `replace().commit()` without releasing the current player — the new player connected
  before the old fragment's `onDestroyView` released (async transaction) → momentary 2-connection overlap.
  Added `player?.stop()` before the transaction (ends the MediaSource / closes the socket); mirrors LiveTV's
  `stopPreview()`-before-commit. Also bundled: the v4.2.x `HomeFragment` "Pick Up & New" fix — reuse the saved
  `WatchProgressEntity.extra` URL (with its corrected extension) instead of a hardcoded `"mp4"` rebuild, so an
  `.m2ts` title plays first-try from that rail. Net for connection-limited accounts: the app now holds ONE
  streaming connection at a time on the series/Watch-Next paths instead of momentarily two; a persisting 551 is
  then a genuine 2nd device or the provider's slot-release lag (surfaced honestly by fix #2). **NOTE: shipped
  build-verified (`assembleRelease` clean), NOT on-device-verified at release time** — surgical defensive
  changes to the core player path; treat any playback regression report with that in mind.

- **v4.1.0** — Full-App Cursor Audit + MultiView Upgrade (versionCode 87). The v4.0.1 Live TV cursor
  audit applied to EVERY screen (on-device walkthrough + a parallel code sweep of all fragments), plus
  the MultiView world-class pass. **Cursor fixes (all the same v4.0.1 defect class — scroll-position
  restored but `requestFocus()` missing, so back-nav left the gold cursor invisible):** `VodFragment` +
  `SeriesFragment` grid restore, `LiveTvFragment` second restore site (skeleton-swap block),
  `EpgGridFragment` (new `onResume` re-focus — the first-load `requestFocus` was gated by
  `initialFetchDone` and never re-fired on back-return), `FavoritesFragment` (`savedFocusPosition` was
  written by both navigate-away paths but never consumed; restore added in the `displayItems` submitList
  callback; ViewModel default 0→-1). **Home (3 device-found defects):** (1) `saveFocusState()` ran only
  at `onDestroyView`, when the incoming fragment already held focus → `findFocus()==null` → restore
  always defaulted to the hero; now also called from `onPause()` while focus is alive (null-focus
  early-return prevents the later onDestroyView call from clobbering it). (2) Hero Play/More Info
  focused state was a gold glow on a gold button — invisible from 10ft; added a 2.5dp WHITE foreground
  ring (`heroFocusRing()`). (3) More Info was UNREACHABLE by D-pad — `onKeyEvent` rotated the featured
  item on every LEFT/RIGHT; now LEFT/RIGHT traverses Play↔More Info and only rotates at the edges.
  **MultiView (from a 20-finding audit; 7 implemented):** P0 background-decode leak fixed — new
  `onStop`/`onStart` with `MultiViewPlayerManager.pauseAll()/resumeAll()` (4 decoders used to keep
  running after Home press); P0 seed auto-fill fixed — `loadSeedChannel` built the seed with
  `categoryId=null` so the same-category fill NEVER ran; now resolves the real channel via
  ContentRepository before auto-fill; P0 `onPlayerError` rerouted through
  `MultiViewStallDetector.reportExternalError()` (was unconditional HARD_RESET every error → fade-mask
  flash-loop, no cooldown/ladder/signal-lost); slot channel-logo bridge (Coil logo + spinner via the
  recovery-mask machinery, dismissed by the same onRenderedFirstFrame signal) instead of black-until-
  first-frame; audio-switch gold border flash (600ms) on the target slot; slot labels 8-9sp→11sp;
  exit confirmation dialog replaced with double-Back-to-exit (2s window + toast). Also: stale "COMING
  SOON" badge on the Home MultiView card → "LIVE SPORTS". **Device-verified on AFTKRT:** hero ring +
  Play↔More Info traversal, Home BACK-restore into the CW row, MultiView picker→slot fill (~2s to live
  video, focus auto-advances to next empty slot), double-back exit, readable labels. **Deferred
  (documented in tasks/todo.md):** MultiView mode-aware tier gating (DUAL on LOW), 540p focused cap in
  QUAD, stagger tuning, real-EPG ticker, keep-alive live-edge check, swapSlots stall-monitor
  re-pointing, layout-transition SurfaceView exclusion, scrim sizing; Home CW reorder-aware restore;
  ParentalSettings focus restore; on-device QUAD soak (Media3 1.10.0 multi-decoder regression
  re-check on mt8696). Files: home/HomeFragment.kt, vod/VodFragment.kt, series/SeriesFragment.kt,
  livetv/LiveTvFragment.kt, favorites/FavoritesFragment.kt + FavoritesViewModel.kt,
  epg/guide/EpgGridFragment.kt, multiview/{MultiViewFragment, MultiViewPlayerManager,
  MultiViewStallDetector, MultiViewSlotView}.kt, res/layout/item_hero_multiview_card.xml.

- **v4.0.1** — Live TV Cursor Fix (versionCode 86). Two cursor-visibility bugs on the Live TV screen,
  found by navigating the screen on-device (user request: "cursor functionality on the live tv screen"),
  both **device-verified on AFTKRT before release**. **(1) Focus not restored on return from fullscreen**
  — `LiveTvFragment.resumePreviewIfReturning()` scrolled the channel list to the resumed channel
  (`selectedPosition = listIndex`) but never requested focus; the back-stack re-attach handed focus to the
  first focusable view (the category list), so the user saw NO cursor anywhere and had to blindly press
  D-pad (DOWN moved the cursor inside the CATEGORY list, revealing where focus had landed). Fix: the same
  `channelsList.post {}` block now calls `channelsList.requestFocus()` after setting the position — the
  gold cursor lands back on the exact channel that was playing. This is the FOURTH incarnation of the
  "Live TV cursor disappears" family (v3.5.6 focus-loss debounce, v3.6.4 preview focusability, v3.8.0
  preview D-pad dead-end) — this one was a missing-focus-restore, not a rendering symptom. **(2) Focused
  and selected category styles were indistinguishable** — `bg_sidebar_item_focused_v2` (state_focused) and
  `bg_sidebar_item_active` (state_selected) were near-identical layer-lists (same gold left bar + gold
  gradient; only difference gradient alpha #20 vs #14), so whenever the cursor sat on the already-selected
  category (the default Favorites row — exactly where focus landed after bug #1) it was invisible. Fix:
  `bg_sidebar_item_focused_v2` now adds a full 2dp gold outline + brighter two-stop gold fill; selected
  keeps the left-bar-only look. Drawable is referenced ONLY by `bg_category_states.xml` (verified) — no
  other surfaces affected. Files: `livetv/LiveTvFragment.kt` (+1 line + comment),
  `res/drawable/bg_sidebar_item_focused_v2.xml`.

- **v4.0.0** — TV Guide + Gapless Binge + Watch-Polish Sweep (versionCode 85). Major release, three
  workstreams, **device-verified on AFTKRT (192.168.1.84) before release** (screenshots + diagnostic log).
  **(1) Gapless binge pre-buffer** — at the 15s binge mark the next episode is `addMediaItem`'d onto the
  live player (playlist pre-buffer); advance goes through `seekToNextMediaItem()`; ALL bookkeeping lives
  in ONE choke point, `onMediaItemTransition` (reason AUTO|SEEK + `mediaId == pendingNextEpisode.episodeId`
  guard) → `handleGaplessEpisodeTransition()`: finalize prev (100% save via `lastKnownDurationMs` snapshot
  + markCompleted BEFORE the synchronous identity swap), swap ViewModel fields, `queueUpNextRow`,
  per-episode resets (binge/seek/retry/buffer-storm flags + `resetTrackStateForNewContent`), UI/diag swap
  (glue title, controlsBar, diagnosticListener+healthMonitor channelName), `recordPlayStart`. Consolidated
  `advanceToNextEpisode(source)` (playlist fast path → `legacyAdvanceToNextEpisode` fallback = old flow);
  binge Cancel REMOVES the queued item (Cancel = "no autoplay"); all 3 `rebuildPlayerWith*` drop the queued
  item (`PREBUFFER_DROPPED` → legacy advance at the boundary — rebuilds are exactly where a 2nd stream is
  least safe). Gated `preBufferEnabled = tier HIGH|MID` (ULTRA_LOW/LOW keep legacy; AFTKRT=MID exercises it).
  Diagnostic events: PREBUFFER_QUEUED/REMOVED/DROPPED, TRANSITION_REQUEST/AUTO/SEEK/FALLBACK. **On-device
  proof**: `PREBUFFER_QUEUED → TRANSITION_REQUEST mode=playlist → TRANSITION_SEEK` in 190ms (Sofia the
  First S1E2→S1E3, truly gapless); last-episode path correctly shows Series Complete; completed episode
  drops from CW and the new episode tracks progress. **CRITICAL race fixed while implementing**:
  `PlayerViewModel.saveProgress`/`markCompleted` used to read identity fields INSIDE their launched
  coroutines — after the synchronous swap they'd attribute the prev episode's 100% save to the NEW episode.
  Both now SNAPSHOT state at call time (also hardens the pre-existing legacy-advance paths).
  **(2) EPG Grid Guide (new feature, `epg/guide/`)** — classic TV-guide: fixed 180dp channel column
  (logo via ChannelDisplayHelper + number + name) + Canvas-drawn program lanes (`GuideProgramLaneView`,
  no nested RecyclerViews) sharing ONE 2h window via `GuideTimelineController`; 30-min ruler
  (`GuideTimeHeaderView`) + gold NOW line; horizontal focus is VIRTUAL (`focusAnchorMs` — UP/DOWN stays
  time-aligned, LEFT/RIGHT walks programs and auto-scrolls, FF/REW ±2h); vertical axis = Leanback
  VerticalGridView (real focus, recycling). UP at row 0 hands focus to the **category chip** → in-guide
  category picker (Favorites + all live categories; switching clears per-row EPG state and reloads —
  added after user caught the missing switcher). OK on now-airing → tune fullscreen with the guide's
  channel list seeded into ChannelListHolder (CH± zapping works — device-verified); OK on future →
  details dialog (android.app.AlertDialog, title/time/desc + Watch Channel). Data: category-scoped,
  viewport-driven `get_short_epg` ONLY for visible rows ±3 (400ms scroll-settle debounce, Semaphore(3),
  jobs cancelled for departed rows); new Xtream `limit` param (guide passes minPrograms=20 → 8-12h
  horizon; `EpgCacheRepository.getEpg(streamId, minPrograms)` re-fetches when a player-path ~4-listing
  cache entry is too short); lanes never blank — `GuideEpgNormalizer` clips/sorts real EPG and gap-fills
  >5min holes with hour-aligned `SmartEpgFiller.inferRuleBased` blocks (memoized per channel; styling:
  real=white, pattern=italic blue, rule=italic dim 47%). v1 horizon = NOW forward only (get_short_epg
  returns no past). Entry points: **TV Guide card on Home right after Live TV** (user-requested
  placement, `SectionItem("guide")`), guide icon in the Live TV header (category-scoped), `ooustream://guide`
  deep link. Phone: lane drag pans the timeline, tap = OK. Layouts: fragment_epg_grid, item_guide_row;
  drawable ic_guide.
  **(3) Watch-polish sweep** (remaining audit P2/P3s, all verified-open against HEAD first):
  WAKE_MODE_NETWORK on main player ×4 + MultiView ×2 (radio power-save mid-stall fix); buffering-overlay
  status label ("Waiting for network…" on loss / "Reconnecting…" past first stall retry); SubtitleView
  bringToFront above the controls bar + 8%→22% bottom padding while controls visible; **seek coalescer**
  — `requestDpadSeek`/`commitPendingSeek` accumulate rapid D-pad/FF/RW/button taps into ONE `seekTo`
  ~300ms after the last tap (optimistic seekbar + feedback UI; glue no longer seeks directly — callbacks
  delegate; commit-on-pause so the checkpoint saves the scrubbed position), `SeekParameters.CLOSEST_SYNC`
  for >30s coarse scrubs (DEFAULT restored after — message ordering on the playback thread); absolute
  landing timecode line in SeekFeedbackOverlay (device-verified: 75 rapid taps coalesced, landed at
  41:43); phantom Up-Next progress bar hidden (ContinueWatchingPresenter isUpNext); empty-category
  empty-state on Vod/Series (2.5s confirm so the initial empty StateFlow emission can't flash it);
  **slideshow guard** — SW/FFmpeg decoder <10fps for 5 consecutive watchdog polls → friendly error
  (`WATCHDOG_SLIDESHOW_GIVE_UP`, HDR-specific copy for HEVC Main 10) — DEVIATION from audit: the upfront
  ULTRA_LOW Main-10 fast-fail was NOT restored because v3.7.9 customer evidence shows mt8695 HW *does*
  decode Main 10; the guard catches the stranded-slideshow case without regressing working devices;
  **audio-stall recovery** — `PlaybackHealthMonitor.onAudioStall` + `ExoPlayerDiagnosticListener.onAudioSinkFault`
  → two-stage ladder (audio renderer re-init via TRACK_TYPE_AUDIO disable/enable → `rebuildPlayerWithFfmpegPreferred`),
  capped per content via `audioStallRecoveryStage` (reset in resetTrackStateForNewContent + tuneToChannel);
  `BufferConfigs.forLowMemory` LIVE minBuffer 3s→6s; deep-link Live now resolves the real channel
  name/icon and seeds the FULL channel list for zapping (was placeholder "Channel 1234" + dead zap);
  deleted dead `player/TrackSelectionHelper.kt`. **Deep-link fix**: `handleDeepLink(intent,
  deferToStartupFlow = savedInstanceState == null)` — on fresh creation the splash flow's
  replace+navigateToHome used to clobber an immediate deep-link navigation; deferred targets are consumed
  by navigateToHome (pre-existing bug affecting ALL deep links while logged in). **Deferred to next
  release** (deliberate): preview→fullscreen warm handoff, stream-host preconnect on focus,
  ComponentCallbacks2 dynamic buffer tightening, SW→HW decoder-swap re-probe (permanent-codec-limit
  rationale stands). Files (main): `player/OoustreamPlaybackFragment.kt`, `player/PlayerViewModel.kt`,
  `player/OoustreamPlaybackGlue.kt`, `player/SeekFeedbackOverlay.kt`, `player/PlaybackHealthMonitor.kt`,
  `player/ExoPlayerDiagnosticListener.kt`, `player/BufferConfigs.kt`, new `epg/guide/*` (7 files),
  `data/remote/XtreamApiService.kt`, `data/repository/ContentRepository.kt`,
  `data/repository/EpgCacheRepository.kt`, `home/HomeViewModel.kt`, `home/HomeFragment.kt`,
  `home/ContinueWatchingPresenter.kt`, `livetv/LiveTvFragment.kt`, `vod/VodFragment.kt`,
  `series/SeriesFragment.kt`, `multiview/MultiViewPlayerManager.kt`, `MainActivity.kt`,
  `deeplink/DeepLinkRouter.kt`; deleted `player/TrackSelectionHelper.kt`.

- **v3.9.3** — Movies/Series grid 2-columns-on-TV fix (versionCode 84). Bug: the Movies and Series
  poster grids rendered only 2 columns on Fire TV (wasting ~half the content area) instead of 4. Root
  cause is an Android resource-qualifier precedence trap, not a layout bug: column count came from
  `R.integer.poster_columns`, defined as 4 in `values-television/` + `values-sw600dp/`, 3 in `values/`,
  and **2 in `values-sw320dp/`** (added in Phase 11 for "320–359dp phones"). A `swNNNdp` qualifier means
  "this width **or wider**," not a bounded range, and `smallestWidth` (precedence #4) outranks the
  `-television` UI-mode qualifier (#13). AFTKRT measured via adb: 1920×1080 override @ 320dpi → density
  factor 2.0 → smallestWidth **540dp**. That's ≥320 (matches `sw320dp`=2) but <600 (`sw600dp`=4 doesn't
  apply), so `values-sw320dp` won over `values-television` → 2 columns on every Fire TV Stick. Fix
  (Option B, code not resources — immune to per-model density/resolution differences): force `4` when
  `DeviceUtils.isTV()`, else `R.integer.poster_columns`, in `VodFragment.kt:124` and
  `SeriesFragment.kt:114`. **Verified on-device** on AFTKRT (192.168.1.84): Movies grid now renders 4
  columns (Series carries the byte-identical change in the same APK but was not separately re-navigated
  on device). `assembleDebug` + `assembleRelease` clean. Files: `vod/VodFragment.kt`,
  `series/SeriesFragment.kt`.

- **v3.9.2** — Live TV preview controller fix (versionCode 83). Bug: Media3 `PlayerView`'s built-in
  transport controls popped up over the Live TV channel preview while scrolling down channels — the
  preview `preview_player_view` never had its controller disabled (`use_controller` defaults true; layout
  has no `app:` namespace), so each preview re-tune auto-showed the controller. Fix: `LiveTvFragment` sets
  `previewPlayerView.useController = false` + `controllerAutoShow = false` next to the existing
  `isFocusable = false` (`livetv/LiveTvFragment.kt:177`). Pre-existing bug (present in v3.9.1 and earlier),
  not a regression. One-line fix; `compileDebugKotlin` clean.

- **v3.9.1** — The 4 deferred watch-audit items (versionCode 82). Follow-up to v3.9.0's watch-experience sweep
  (`tasks/flawless-watch-audit.md` / `tasks/todo.md`). **NOTE: shipped build-verified, NOT on-device-verified
  at release time** — heavy core-player surgery. Two items full, two to their safe high-value part:
  **(A, #9) Silent resume + Restart** — `ResumePlaybackHelper` resumes silently with a "Resuming from H:MM"
  toast (no modal); new `res/drawable/ic_restart_24.xml` + a "Restart" action button on VOD/Series controls
  (`PlayerControlsBar.onRestart` → `seekTo(0)+play`). All 3 resume call sites unchanged (shared helper).
  **(B, #2) Last-frame hold** — `OoustreamPlaybackFragment.captureLastFrame()` PixelCopies the SurfaceView's
  current frame into the loading backdrop on every stop/rebuild/zap/rebuffer (freezes the frame instead of
  cutting to the poster). API24+; on any miss falls back to the poster (`hasRenderedFirstFrame` gate +
  `findSurfaceView`), so never worse than v3.9.0's art backdrop. **(C, #4) Quality — safe part:** mid-title
  resolution-cap re-probe (`clearVideoSizeConstraints()` ONCE after sustained-good playback,
  `upwardReprobeAttempted` reset per channel/episode). **DEFERRED (held blind):** the SW→HW *decoder*-swap
  re-probe — HW-decode failures are usually a permanent codec/chip limit, so a mid-title HW rebuild would
  almost always glitch then fall back (low reward, oscillation risk). **(D, #6) Binge — safe part:** both
  episode transitions hold the last frame over the load gap (`showBufferingOverlay(immediate)` → no black
  cut). **DEFERRED (held blind):** the true seamless ExoPlayer playlist pre-buffer
  (`addMediaItem`/auto-advance/`onMediaItemTransition`) — a rewrite of the working binge flow that conflicts
  with the single-item rebuild machinery. Files: `player/OoustreamPlaybackFragment.kt`,
  `player/PlayerControlsBar.kt`, `common/ResumePlaybackHelper.kt`, `res/drawable/ic_restart_24.xml`.

- **v3.9.0** — Smoother Playback + Phone Overhaul + Actor Search (versionCode 81). Batched release of FOUR
  work streams (commits `a7fb990` + `04d0b43`), all build-verified (`assembleRelease` clean). **NOTE: shipped
  build-verified but NOT on-device-verified at release time** — the watch-experience changes are heavy
  core-player surgery; treat any playback regression report against this version with that in mind.
  **(1) Mobile touch & scroll P0+P1 sweep** — runtime
  `DeviceUtils.isPhone()/isTV()` swaps on the single (TV-derived) layouts so the phone build stops being a
  10-foot UI squeezed into portrait; TV path preserved. Fixes: 3 real touch-scroll bugs (Favorites
  Grid/List toggle re-armed a per-row fade → flashes on scroll; Series-Detail load `requestFocus` yanked
  the header off-screen + `watchProgressMap` setter `submitList(null)` collapsed the episode list every
  onResume; player controls bar swallowed ALL gestures for its 15s visible window). Live TV phone re-stack
  (drop dead 45% preview panel, re-weight channels 32/68, keep touch header); Login keyboard fix
  (ScrollView + `adjustResize` in MainActivity + IME-Done submit + full-width card); nav bottom-bar no
  longer flashes over splash/Login + dead 56dp bar removed under fullscreen; VOD/Series in-screen search
  restored on phone; VOD-Detail portrait poster-over-metadata stack; Account 3-col → vertical; Home rows
  corrected to the `FOCUS_AFTER_DESCENDANTS`+`isFocusableInTouchMode=false` passthrough idiom; player
  action row wrapped in HorizontalScrollView; MultiView empty-slot tap opens the picker; all 7 GuidedStep
  screens widened to ~full width on phone via new `common/PhoneGuidedStepFragment` base +
  `Theme.Ooustream.GuidedStep.Phone` (`guidedActionContentWidthWeight` 0.714→40, phone-only via
  `onProvideTheme`); Parental quick-action row un-clipped; Backup gained a phone SAF "Import from File"
  that wires the previously-UI-less `importBackupEncrypted` (the export is AES/GCM-encrypted but the only
  import path fed the *unencrypted* parser → restore was impossible). Audit report: `tasks/mobile-touch-scroll-audit.md`.
  **(2) Home hero Play button** — hero primary is now `▶ Play` (plays the featured movie shown);
  `More Info` opens that movie's `VodDetailFragment`. Removed the confusing v3.8.0 "Resume: {other title}"
  hijack (`latestResumeItem`/`refreshHeroResumeCta` deleted) — resume lives in the Continue Watching row.
  **(3) Actor / cast search** — search now matches cast/director. Series are free (bulk list carries
  cast). Movies use a new `vod_cast` cache (DB v12): `ContentRepository.getVodInfo` upserts cast on every
  detail open (opportunistic), and `VodCastBackfillWorker` (15-min periodic, CONNECTED, ~150/run @200ms,
  resumable, daily-rescan-once-done) backfills the library gently. Cast-matched cards show a gold
  "Starring {actor}" line (`PosterItem.castMatch` → `poster_starring`). NOTE: main search is
  `ContentRepository.search` (client-side bulk-list filter), NOT the FTS index (offline fallback only).
  New files: `common/PhoneGuidedStepFragment.kt`, `data/local/entity/VodCastEntity.kt`,
  `data/local/dao/VodCastDao.kt`, `recommendation/VodCastBackfillWorker.kt`.
  **(4) Watch-experience P0+P1 sweep** (from `tasks/flawless-watch-audit.md`, a Netflix-benchmarked audit
  scoring the watch experience 5.5/10 — engine is well-hardened, gap is transient-moment polish + state
  bugs). Implemented in `player/OoustreamPlaybackFragment.kt` (+ `PlayerViewModel.kt`,
  `ExoPlayerDiagnosticListener.kt`): **P0 resume-save gate** — new `checkpointProgress()` gates onPause +
  the 5s autosave on a settled `STATE_READY` player, skips during decoder rebuilds (`rebuildInProgress`
  flag across all 3 rebuilds + STATE_READY safety net) and refuses a glitchy collapse of a deep bookmark
  (fixes silent progress regression to ~0). **Art backdrop** — the buffering overlay is now poster-art
  (Coil `streamIcon`) + scrim + spinner in ONE FrameLayout, shown immediately on play/zap/rebuild and
  crossfaded out on `onRenderedFirstFrame` (new callback on the diagnostic listener) with STATE_READY +
  6s fail-safes so it can never permanently cover video; dropped the 3 "Optimizing…/Switching…" toasts.
  **Spinner debounce** (600ms, immediate=true for guaranteed-black moments). **Episode state reset**
  (`resetTrackStateForNewContent()` in skipToNextEpisode + binge onPlayNext — stops disabled-audio /
  manual-track / subtitle leak into the next episode). **Binge false-stop fix** — `PlayerViewModel`
  session-caches `get_series_info` (`seriesInfoCached()`) so a network blip can't fake "No more episodes".
  **Quality cap clears on new content** — `clearVideoSizeConstraints()` in tuneToChannel + episode reset +
  Retry, so a stutter on one channel/episode no longer softens the next. **Reconnect-from-buffering** —
  network-return guard broadened to `STATE_BUFFERING` (+ `seekToDefaultPosition` for LIVE). **CC honesty**
  — toggle checks for a `TRACK_TYPE_TEXT` group before claiming "On". DEFERRED (device-verify follow-up,
  noted in `tasks/todo.md`): PixelCopy last-frame hold; next-episode ExoPlayer playlist pre-buffer;
  mid-title upward HW decoder re-probe; silent-resume + in-player Restart (a product decision).

- **v2.1.0** — Phase 4 premium playback UX (all overlays, track picker, controls bar)
- **v2.1.1** — OTA update system fix, speed test accuracy fix
- **v2.2.0** — Phase 4b audio system hardening (DefaultTrackSelector, AudioLogger, CrashLogger)
- **v2.3.0-v2.3.5** — Hotfixes (stall detector, AlertDialog crash, scroll fix, low-memory buffers, audio fallback, AC3 root fix)
- **v2.4.0** — Phase 5 AI features (For You Live Now, Smart EPG Filler)
- **v2.4.1** — Sleep timer dialog crash fix
- **v2.5.0** — Aurora Cinema Search redesign, removed native libVLC, added Jellyfin FFmpeg audio decoder extension
- **v2.5.1** — Surround audio (5.1/7.1) stereo downmix fix for Ooustick
- **v2.5.2** — Live TV 2ch AC3 crash fix (passthrough matrices + hardware-first renderer mode)
- **v2.6.0** — MultiView Sports Player (4 simultaneous live streams, Pro plan gating, QR upgrade flow)
- **v2.7.1** — Audio pipeline audit (AudioPipelineFactory, 3/4/5ch downmix, user track override, stage 2 fallback, preview audio isolation, stream stats audio row, logarithmic sleep fade, external player position handoff), watch progress indicators on poster/episode cards, MultiView unlocked
- **v2.8.0** — Poster quality overhaul (TMDB w500 rewriting), 4-column grid spacing, favorites default on VOD/Series/Live TV, improved image caching
- **v2.8.1** — Crash fixes (hero rotation divide-by-zero, VOD/Series grid IndexOutOfBoundsException), safe adapter updates via DiffCallback + SafeAdapterUtils, favorites fallback to first real category when empty
- **v2.9.0** — Watch history rows (New Episodes, Watch It Again, enhanced Continue Watching), premium home card redesign (bigger cards, shimmer, metadata reveal, neighbor dimming, row highlights), track picker fix, new app icon/banner
- **v2.9.1** — Proper Room migrations for favorites, watch progress, and series tracking (no more data loss on version bumps)
- **v3.0.0** — Streaming Cinema Experience: hero trailer auto-play, D-pad hero navigation, parallax scroll, time-of-day aurora theming, Quick Tune channel strip, "Because You Watched" genre/cast rows, Live Sports banner, smart trending algorithm, enhanced aurora visibility, favorites logo fix
- **v3.1.0** — Closed Captions & Subtitle System
- **v3.2.0** — Mobile Touch Overhaul: player touch gestures (tap/double-tap/swipe), responsive card sizing for phones, ripple touch feedback, stats button, hero swipe, track picker responsive width + scrim dismiss, MultiView touch support with landscape lock, minimum text sizes, phone color contrast boost, VerticalGridView position -1 crash fix
- **v3.3.0** — Parental Controls: Category-Level Blocking + Error Logging & Diagnostics. Block any category in Live TV/Movies/Series — blocked content invisible everywhere. PIN-gated settings with 3-section tabs, toggle switches, "Block All Adult" auto-detection. Auto-blocks on first PIN setup. 30-min temp unlock, 5-attempt/60s lockout. ContentFilterManager with O(1) filtering. Room DB v11. Stream Diagnostic Logger (rolling file "black box" for playback), ExoPlayer event listener, PlaybackHealthMonitor (buffer/memory/black screen detection), "Send Debug Log" button in Settings, network diagnostic logging.
- **v3.3.1** — Diagnostic logging fix, preview audio, Watch It Again query fix
- **v3.3.2** — Software video decoder fallback (auto-switch to SW AVC when HW fails), frame watchdog retry limit, track picker language persistence, health monitor bandwidth fix
- **v3.3.3** — AC3/EAC3 audio fix for mt8695 Fire TV Sticks: FFmpeg-preferred player rebuild when hardware falsely claims surround support, `audioDisabledByFallback` flag to prevent `onTracksChanged` from undoing Stage 2, broadened `isAudioDecoderError()` detection, three-stage audio recovery ladder
- **v3.3.4** — Faster software video decoder fallback: frame watchdog interval 3s→2s, frozen threshold 5s→3s, software fallback on first failure (was 2). HEVC black screen recovery ~5s instead of ~18s
- **v3.5.1** — Stability & Device Compatibility: DefaultAudioSink.Builder SOC_MODEL crash fix (API <31 safe fallback), UserPlanManager null userInfo guard, ExoPlayer release listener cleanup (code 1003 fix), amlogic HEVC buffer storm detection + FFmpeg audio rebuild, watchdog "Optimizing video playback" overlay, network capability log throttling (60s interval)
- **v3.5.2** — EPG Freshness & Diagnostics: EPG cache TTL 30min→5min, periodic EPG refresh every 5min during live playback, force-refresh from server when no current program found in cache, live TV auto-retry on STATE_ENDED (server connection drops), debug log user/device identification (Xtream username + ANDROID_ID in log headers and Firebase metadata), splash→login `commitAllowingStateLoss()` crash fix
- **v3.5.3** — Performance Hardening
- **v3.5.4** — Watchdog & Stability: fixed black screen loop on 1080p AVC (AFTMM/AFTSSS), OOM crash fix on 160-192MB heap devices, VOD/Series grid position -1 safety guards
- **v3.5.5** — Home Redesign & Hero Fix: Top 10 Today row (Netflix-style ranked cards), personalized Genre Rows (up to 4 by watch affinity), time-of-day greeting on hero ("Good Evening, username"), sports banner removed, mobile touch fixes (single-tap fullscreen Live TV, grid touch passthrough, search grid taps), hero container clipping fix (disabled Ken Burns scale, added programmatic `clipBounds` on hero_container — Fire TV `clipToOutline` doesn't clip hardware-accelerated transforms)
- **v3.5.6** — libVLC Fallback Player: auto-swap to libVLC secondary backend in-place when ExoPlayer can't decode content (HEVC Main 10 HDR, edge-case H.264). Early detection for HEVC Main 10 on MTK (~3s swap), MediaCodecVideoRenderer error repeat detection (3 errors in 30s), MTK watchdog shortcut (~20s instead of 2:17 for unrecoverable streams). "Optimizing playback for this content" transition overlay. Triple-layer screen-on defeats Fire TV screensaver during libVLC playback. Live TV cursor disappearing fix (debounced focus-loss in ChannelPresenter). Continue Watching integration for libVLC (progress saved + resumed via :start-time option + Vout safety-net seek + DB fallback). HomeFragment.playVodWithResumeCheck NPE fix, focus navigation crash fix (clearFocus before removeAllViews), IntroSplash state-loss crash fix.
- **v3.5.7** — VLC Stability & HEVC Slideshow Fix: added global `vlc_swap_pending` crash guard to stop the libVLC SIGSEGV crash loop on HEVC Main 10 streams on mt8695 MTK devices. HEVC slideshow detector (~8fps on software decoder) auto-swaps to libVLC after 6 seconds instead of playing unwatchably. See v3.5.8 for the regression this created.
- **v3.8.0** — Home Refresh + Live TV Overhaul (versionCode 80). Batched release of a Home-screen pass, a Live TV UI/UX redesign, and a Live TV functionality-audit fix set. **Home:** (1) **Quick Tune channel strip removed** — `ChannelStripPresenter`, `item_channel_strip.xml`, and `bg_channel_strip_circle*` drawables deleted; the `_channelStripItems` flows + the channel-strip loader (a recommendation recompute + channel fetch on every Home load) removed from `HomeViewModel`. (2) **Jump-back-in hero CTA** — `HomeFragment.latestResumeItem` tracks the most-recent Continue Watching item from `observeContinueWatching`; the hero primary button shows `▶ Resume: {title}` and resumes via `navigateToContinueWatching()`, while "More Info" plays the featured title (`playFeaturedHero()`). Falls back to "Watch Now" + featured when nothing to resume. (3) **Row lazy-loading** — `observeBecauseYouWatched` + `observeGenreRows` (the two dynamic-`addView` observers) deferred to first NestedScrollView scroll OR a 1200ms fallback via `startBelowFoldObservers()` (one-shot, `belowFoldStarted` reset per view). Static XML rows stay immediate so focus restore is unaffected. (4) **Content fade-in** — new `toggleRow(label,row,show)` helper fades each row in on first appearance; replaced 6 duplicated visibility blocks. (5) **"Pick Up & New" rail** — New Episodes + Watch It Again merged into one HorizontalGridView via `ClassPresenterSelector` (SeriesTrackingEntity→NewEpisodesPresenter, WatchProgressEntity→WatchItAgainPresenter; both cards share `card_poster_width/height`). `combine(newEpisodes, watchItAgain)` flows, new episodes first, watch-again series deduped against new-episode series. Old `watch_again` row/label/observers/focus-cases/XML removed. **Live TV UI/UX (Netflix-lead audit):** auto-preview on ~1s focus dwell (TV only, skips low-mem); "on now" line on EVERY channel row via new pure `SmartEpgFiller.inferRuleBased()` (no DB) wired through `ChannelPresenter.epgResolver`; OK always = fullscreen (removed the two-press preview/fullscreen model); bigger preview (panel weights 22/33/45, preview 60/40) + now-playing overlay (channel + ON NOW + live progress bar); killed instructional text (`nav_hints` bar + `preview_focus_hint` removed, placeholder is now a play glyph); MultiView header icon no longer 0.4 alpha; removed the redundant in-panel `category_search`; channel-card text bumped (name 13→15sp, epg 11→12sp); preview crossfade (alpha 0→1, 220ms). **Live TV functionality audit (4 specialist subagents, findings verified against code before fixing):** **P0** — `LivePreviewManager` was playing full-volume audio + grabbing audio focus + decoding AC3/EAC3 (`handleAudioFocus=true`, `volume=1f`, audio tracks enabled); with the new auto-preview this fired on every dwell. Fixed: `setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)` + `handleAudioFocus=false` + `volume=0f` (the Phase 8 "preview audio isolation" contract that had been lost). **P1** — channels `VerticalGridView` got the same "Invalid item position -1" guard as v3.7.13 (`updateChannelList` now `setItems(list, null)` + synchronous in-bounds `selectedPosition`); preview panel D-pad dead-end fixed (`nextFocusUp`/`Down`→channels_list); auto-preview dwell job guarded with `isAtLeast(RESUMED)` after the delay (no background decoder on pause); focus-driven EPG guess swap stopped (focused card only UPGRADES to a hedged "Likely:" `PATTERN_CACHE` result, never swaps one bare rule guess for another); `loadCategories`/`selectCategory` given single-flight `Job` guards (no overlapping collectors on back-stack re-entry / rapid category switch). One agent-claimed "P0 coroutine-scope crash" in `ChannelPresenter` was verified as a non-crash (job stored synchronously, cancelled in `onUnbindViewHolder`) and downgraded — not fixed. **Deferred P2 (verified, low urgency):** EPG inclusive-boundary off-by-one (1s cosmetic); `ChannelNameParser` re-sorts its 75-key network map per `parse()` (hoist to a `val`); `learnPattern` non-transactional write amplification; `ChannelPresenter` presenter-scoped `SupervisorJob` tidy-up. **Files (main):** `home/HomeFragment.kt`, `home/HomeViewModel.kt`, `livetv/LiveTvFragment.kt`, `livetv/LiveTvViewModel.kt`, `common/ChannelPresenter.kt`, `player/LivePreviewManager.kt`, `epg/SmartEpgFiller.kt`, `res/layout/fragment_home.xml`, `res/layout/fragment_live_tv.xml`, `res/layout/item_channel.xml`; deleted `home/ChannelStripPresenter.kt` + `res/layout/item_channel_strip.xml` + 2 drawables. Verification: `compileDebugKotlin` after each step, `assembleDebug` + `assembleRelease` clean; debug build sideload-tested on AFTKRT (192.168.1.84, mt8696). Low-memory auto-preview path (mt8695 AFTSS) not yet device-verified — gated off on that tier by design.
- **v3.7.13** — VOD/Series Grid "Invalid item position -1" Crash Fix (versionCode 79). Customer `dmlyons70` (AFTSS, mt8695, 900MB RAM / 164MB free) reported four `IndexOutOfBoundsException: Invalid item position -1(-1). Item count:12` crashes on the `vod_grid` VerticalGridView between 2026-04-23 and 2026-05-22, all on v3.7.12. This is the same leanback 1.0.0 `GridLayoutManager` IOOBE that was "fixed" three prior times (v2.8.1, v3.2.0, v3.5.4) and kept recurring on slow Fire Sticks. **Real root cause:** `ArrayObjectAdapter.setItems(list, null)` == `notifyDataSetChanged()`, which schedules a DEFERRED layout pass. On a category switch the `movies`/`seriesList` StateFlow frequently emits an empty loading list first, then the real list — the empty emit leaves leanback's `mFocusPosition = NO_POSITION (-1)`. The old guard `if (posterAdapter.size() > 0) grid.selectedPosition = 0` then SKIPPED the focus reset on exactly the empty→populated transition (old adapter size == 0), and the restore was in `grid.post{}` which loses the race to the deferred layout. So leanback ran `onLayoutChildren` → `Grid.appendVisibleItems` → `createItem(-1)` → IOOBE (item count == new list size, hence 12). Fast test devices coalesce the empty emission, hiding the bug — which is why prior fixes looked correct but never held on mt8695. Crash arrived via two paths (both in the log): a deferred posted layout (`u0.run` via Choreographer) and a parent layout traversal (`onLayout`). **Fix** in `VodFragment.updateMovieListInternal` and `SeriesFragment.updateSeriesListInternal`: removed the brittle pre-`setItems` `selectedPosition = 0`; after `setItems(newItems, null)`, force a valid in-bounds focus index **synchronously** (`grid.selectedPosition = (if (savedPos >= 0) savedPos else 0).coerceIn(0, size-1)`) whenever the new list is non-empty. Synchronous is load-bearing — two synchronous statements can't be interleaved by a layout pass on the main thread, so leanback never lays out against focus -1 again; a `grid.post{}` restore (the old approach) loses the race. Also bounds-coerced the back-nav `savedGridPosition` restore in both fragments' skeleton-swap blocks against `posterAdapter.size()`. **Files modified:** `VodFragment.kt`, `SeriesFragment.kt`, `app/build.gradle.kts` (versionCode 78→79, versionName 3.7.12→3.7.13), `update.json`. Verification: `:app:compileDebugKotlin` + `assembleRelease` clean. On-device repro is slow-hardware-only (AFTSS), so the synchronous-focus invariant was reasoned from the obfuscated stack rather than reproduced on a fast test device.
- **v3.7.12** — mt8695 VOD Crash-Loop Fix + Quieter Audio Decoder Swap (versionCode 78). Customer `vanaeym` (AFTMM, mt8695, ULTRA_LOW tier, 192MB heap) reported "Unable to play content" on three different 1080p H.264 High Profile + EAC3 MKV VODs ("Annihilator Unleashed", "The Calling Witch") on v3.7.11. Diagnostic log showed the v3.7.10 watchdog ladder kicking off as designed — HW `OMX.MTK.VIDEO.DECODER.AVC` rendered FIRST_FRAME then stalled at `fps=0`, watchdog escalated `SEEK_FLUSH` → `WATCHDOG_FFMPEG_VIDEO trigger=known_bad_mtk` → FFmpeg `ffmpegLavc60.3.100-h264` rebuild — but then FFmpeg ALSO stalled at fps=0 within seconds of `FIRST_FRAME_RENDERED`. The reason this turned into a "Unable to play content" instead of a clean error: `rebuildPlayerWithFfmpegVideoDecoder()` sets both `usingSoftwareVideoDecoder = true` AND `usingFfmpegVideoDecoder = true`, which means on the NEXT watchdog cycle both MTK shortcut blocks (line 1673 known-bad-mtk + line 1693 other-MTK) are skipped (their `!usingSoftwareVideoDecoder` guard fails). Execution fell through to the generic `when (watchdogResetCount)` ladder at line 1709, which at `case 2` calls `rebuildPlayerWithSoftwareDecoder()` — building a player around `OMX.google.h264.decoder`. mt8695 doesn't have a working platform SW H.264 decoder; `MediaCodec.native_configure()` throws `IllegalArgumentException` (Stagefright's `c2.android.avc.decoder` isn't registered in this Fire OS 5 / API 25 ROM). ExoPlayer then retries 6 times back-to-back (1s/1s/1s/1s/4s/15s delays), each retry fails with the same `Decoder init failed: OMX.google.h264.decoder`, and only after the retry budget is exhausted does `showErrorDialog(error)` fire — the user sat through ~30 seconds of black screen + spinner before the "Unable to play content" dialog. The `AUDIO_DISABLED` events in the log are not the cause — they fire because the per-renderer audio chain also tears down during each failed MediaCodec configure cycle. **Fix** in `OoustreamPlaybackFragment.startFrameWatchdog()` (~line 1707, after the existing two MTK escalation blocks): new guard branch `if (isKnownBadMtk && usingFfmpegVideoDecoder)`. At `watchdogResetCount == 2`, instead of falling into the generic SW rebuild, apply `setMaxVideoSize(1280, 720)` on the track selector and call `player.stop()` / `prepare()` / `play()` to give FFmpeg a 720p retry on the SAME renderer (fewer pixels per frame may unblock libavcodec on 4× A53 — IPTV Smarters on the same hardware uses `FF_THREAD_FRAME` to scale across cores, but ExoPlayer's `ExperimentalFfmpegVideoRenderer` is single-threaded for video; resolution drop is the only remaining lever). Logs `WATCHDOG_FFMPEG_720P_CAP reset=2`. At `watchdogResetCount >= 3` (720p FFmpeg also stalled), log `WATCHDOG_GIVE_UP reason=ffmpeg_failed_on_bad_mtk` and call `showFriendlyError("This content uses a video format not supported on this device.")` immediately — no more decoder swaps. **What this preserves:** the existing FFmpeg path still works for content where it DOES succeed (customer `andresi` "Beyond the Gates" use-case from v3.7.10), since `WATCHDOG_FFMPEG_720P_CAP` only fires when FFmpeg has already failed at 1080p on mt8695/mt8167 specifically. **What this eliminates:** ~30s of crash loop + the misleading "Unable to play content" dialog that customers conflated with "the app doesn't work" rather than "this specific encode can't decode here". Friendly error now fires in ~5-8s instead of ~30s. The `WATCHDOG_GIVE_UP` payload includes `codecs` and `mime` so future log exports identify the unplayable encode profile. **Also rolled into this version:** removed the user-visible `Toast.makeText(... "Switching to software audio decoder...", LENGTH_SHORT)` at the end of `rebuildPlayerWithFfmpegPreferred()` (~line 2102). The diagnostic `PLAYER_REBUILD decoder=ffmpeg_preferred` log entry is preserved so debug-log exports still show the decoder swap; only the on-screen message was removed. Customers using the same watchdog path for AC3/EAC3 hardware-decoder failures (mt8695 with broken Dolby AC3 codec) were getting two confusing toasts back-to-back ("Optimizing video decoder..." + "Switching to software audio decoder...") on top of any video recovery message. Audio rebuild is now silent. **Why no version bump on the v3.7.11 toast fix:** that change was queued as part of this customer's triage session and shipped together with the watchdog fix to avoid two GitHub releases in the same hour. **Files modified:** `app/src/main/java/com/ooustream/iptv/player/OoustreamPlaybackFragment.kt` (+~40 lines new branch, -1 line toast), `app/build.gradle.kts` (versionCode 77→78, versionName 3.7.11→3.7.12). Verification: `./gradlew :app:compileDebugKotlin` clean (only pre-existing warnings).
- **v3.7.11** — Phone Touch UX Overhaul (versionCode 77). Senior UI/UX audit (Netflix-mobile reference) found the phone build was a TV app squashed into a phone — touch gestures absent, TV slide-in panels covering half the screen, no Material affordances. This release lands the perceptual 80/20: every change is gated by `DeviceUtils.isTV()` so the AFTKRT/Fire TV experience is byte-identical. **Player gesture suite (`OoustreamPlaybackFragment.setupTouchGestures` rewrite at `~line 2295`):** double-tap LEFT half = -10s seek with circular ripple ([DoubleTapRippleOverlay]), RIGHT half = +10s; vertical drag LEFT half = brightness via `WindowManager.LayoutParams.screenBrightness` (clamped to 5% floor so screen never goes black) / RIGHT half = `AudioManager.STREAM_MUSIC` volume, both feedback'd via [VolumeBrightnessOverlay] (vertical pill, 800ms idle fade); long-press anywhere = `setPlaybackParameters(2f)` with `[SpeedBadgeOverlay]` "2× »»" badge top-center, restored on `ACTION_UP/CANCEL` via raw touch listener (GestureDetector doesn't fire long-press release events) — disabled for LIVE; pinch via `ScaleGestureDetector` cycles aspect ratio. Existing horizontal fling kept for channel zap (LIVE) / coarse seek (VOD). Pinch-active flag swallows other gestures while two fingers down. Vertical scroll mode latches direction on first deadband cross (24px) so a slight drift doesn't flip brightness↔volume mid-drag. **Aspect ratio HUD ([AspectRatioOverlay]):** replaces the v2.x Toast in `cycleAspectRatio()` — centered Material chip with current label (Fit / Crop-Fill), 1.5s auto-fade. Single source of truth for both pinch and Aspect button. **Search keyboard auto-show:** `SearchFragment` now calls `InputMethodManager.showSoftInput(searchEditText, SHOW_IMPLICIT)` after `requestFocus()` on phone. `requestFocus()` alone doesn't fire the IME on phones — TV path unchanged. **Track picker bottom sheet (PhoneTrackPickerSheet):** Material `BottomSheetDialogFragment` shown on phone via `showTrackPickerSurface(p)` branch. TV keeps the existing right-edge slide-in [TrackPickerOverlay]. Both surfaces share new `TrackPickerOverlay.Companion.applyTrack(player, track)` and `buildTrackList(player)` static helpers — extracted from the previously private overlay methods. Sheet renders gold dot for selected, outline circle for others; drag handle, drag-to-dismiss, scrim. **Long-press info bottom sheet (PhoneContentInfoSheet):** mirrors the existing [ContentInfoOverlay] (long-press on poster) as a `BottomSheetDialogFragment` — reuses `R.layout.overlay_content_info` with `info_backdrop_dim` hidden (sheet provides its own scrim). `ContentInfoHelper` branches on `isPhone`. **Detail-screen back arrow (PhoneToolbarHelper):** programmatic gradient-scrim + circular back button overlaid at top of `VodDetailFragment` and `SeriesDetailFragment` — phone only. Scrim height = 48dp + status-bar inset + 32dp fade tail so icons stay legible against bright movie backdrops. Title text inline. TV layouts unchanged (Leanback uses D-pad back). **Hero pagination dots tappable:** existing `updateHeroIndicators` in `HomeFragment` now wires `setOnClickListener` per dot on phone — tap any indicator to jump to that featured item, calls `displayHeroItem` + restarts the auto-rotation. TV stays D-pad-driven via the existing left/right hero handlers (line ~437). **48dp touch targets:** programmatic action button factory in `PlayerControlsBar.addActionButton` now sets `minimumWidth = 48.dp` `minimumHeight = 48.dp` regardless of weight — Material guideline minimum. Was previously falling below 48dp width on small phones with 5+ action buttons (Tracks/CC/Aspect/Stats/External). **Ripple audit:** added `android:foreground="?android:attr/selectableItemBackground"` to `item_channel_strip.xml`, `item_search_chip.xml`, `item_for_you_live.xml`, `item_watch_next_card.xml`, `item_episode_card.xml`, `item_hero_multiview_card.xml`. Other item layouts already had it. **Snackbar helper (`common/PhoneFeedback.kt`):** new `Activity/Fragment/View.snack(msg)` extension that uses `Snackbar` on phone, `Toast` on TV. Helper landed; user-facing Toast call-site migration is incremental (existing Toasts continue to work). **SwipeRefreshLayout dependency** added to `libs.versions.toml` for future use; pull-to-refresh on grids deferred — Netflix doesn't use it for streaming and IPTV servers don't update channel lists at the cadence that would justify a pull gesture. **Brightness restore:** `OoustreamPlaybackFragment` saves `screenBrightness` to a `Float` field on first brightness drag (NaN sentinel = "no override active") and restores in `onDestroyView` so leaving the player doesn't strand the system at our override. **Files added:** `player/DoubleTapRippleOverlay.kt`, `player/VolumeBrightnessOverlay.kt`, `player/AspectRatioOverlay.kt`, `player/SpeedBadgeOverlay.kt`, `player/PhoneTrackPickerSheet.kt`, `common/PhoneContentInfoSheet.kt`, `common/PhoneToolbarHelper.kt`, `common/PhoneFeedback.kt`. **Deferred to v3.7.12:** `GuidedStepSupportFragment` phone replacements (Settings, Update, Backup, ParentalPin, SubtitleSettings, ClearConfirm) — substantial scope, current screens are functional just TV-shaped, deserves its own focused release for settings-flow regression testing.
- **v3.7.10** — FFmpeg Software Video Decoder Wired Into Watchdog (versionCode 76). Customer `andresi` (AFTSS Fire TV Stick Lite, mt8695, ULTRA_LOW tier, 128MB heap) reported "Beyond the Gates" series episodes hitting `WATCHDOG_GIVE_UP` with `ERROR_DIALOG_SHOWN` on every play attempt. Diagnostic log showed the canonical mt8695 1080p H.264 High Profile failure: HW decoder `OMX.MTK.VIDEO.DECODER.AVC` reported `FIRST_FRAME_RENDERED` then sat at `fps=0.0` with no dropped frames and a healthy 30s buffer (decoder silently stalls after the first frame). Watchdog escalated: SEEK_FLUSH (no help) → MTK_SW_FALLBACK to `OMX.google.h264.decoder` (also `fps=0.0` — single-threaded Stagefright reference decoder can't sustain 1080p H.264 High Profile on 4× Cortex-A53 single-threaded; A/V sync drops every frame because they all arrive late) → 720P_CAP and 480P_CAP via `setMaxVideoSize()` on the track selector, both no-ops because IPTV streams are single-bitrate and the cap just rejects nothing → GIVE_UP. **Root cause** of the give-up: we had bundled an FFmpeg software h264 decoder in `media3-decoder-ffmpeg-1.10.0-ooustream.aar` since v3.7.0 (PR #1591's `ExperimentalFfmpegVideoRenderer` class with `libavcodec.so` containing the h264 decoder) but never registered it with the renderer factory. `DefaultRenderersFactory.buildVideoRenderers()`'s reflection probe only auto-registers `androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer` — it doesn't know about the experimental video class. So `EXTENSION_RENDERER_MODE_ON/PREFER` was a no-op for video. IPTV Smarters and TiviMate play this same content on the same device because they use IJKPlayer, which wraps the same libavcodec with frame-level multithreading (`FF_THREAD_FRAME`) — same hardware, same content, just a multi-threaded decoder vs. single-threaded. **Fix** — three pieces: (1) `AudioPipelineFactory.createFfmpegVideoSoftwareRenderersFactory()` overrides `buildVideoRenderers()` to manually instantiate `ExperimentalFfmpegVideoRenderer(allowedJoiningTimeMs, eventHandler, eventListener, 50)` and prepend it to the renderer list before calling `super.buildVideoRenderers()` (which adds MediaCodec as a fallback). Audio chain reuses the standard downmix matrices (1/2/3/4/5/6/8 → 2 channels). New helper `isFfmpegVideoAvailable(mimeType)` calls `FfmpegLibrary.isAvailable() && FfmpegLibrary.supportsFormat(mime)` to gate the rebuild — silent no-op on devices where the AAR's native libs failed `dlopen`. (2) `OoustreamPlaybackFragment.rebuildPlayerWithFfmpegVideoDecoder()` clones `rebuildPlayerWithSoftwareDecoder()` byte-for-byte (glue host detach, listener removal, `safeReleasePlayer`, new ExoPlayer with the new factory + low-memory load control on `memoryClass <= 192`, listener re-attachment via `attachPlayerListener` / `attachCueListener`, new MediaSession, `wireGlueCallbacks`, `forceHideLeanbackPlaybackDock`, position restore via `setMediaItem` + `seekTo`) but uses the new factory. Sets `usingSoftwareVideoDecoder = true` AND `usingFfmpegVideoDecoder = true` (orthogonal flags — `usingSoftwareVideoDecoder` is true for both `OMX.google.h264.decoder` and FFmpeg, but `usingFfmpegVideoDecoder` specifically prevents the watchdog give-up path from looping back to the same rebuild). Logs `PLAYER_REBUILD decoder=ffmpeg_video, position=…ms` and toasts "Switching to enhanced video decoder...". (3) Watchdog ladder gets two new escalation points: **(a)** at the existing MTK shortcut (reset=2 with `!hwDecoderProvenGood && !usingSoftwareVideoDecoder`), known-bad chipsets (`mt8695` and `mt8167`, gated by `Build.HARDWARE.lowercase().contains(...)`) now bypass `OMX.google.h264.decoder` entirely and call `rebuildPlayerWithFfmpegVideoDecoder()` directly — we have customer evidence this platform SW decoder doesn't work on this hardware class, no point trying it. mt8696 (AFTKRT) keeps the existing platform SW path because it's a faster CPU and the platform decoder works there. Logs `WATCHDOG_FFMPEG_VIDEO trigger=known_bad_mtk`. Falls through to the existing MTK_SW_FALLBACK if `isFfmpegVideoAvailable` returns false (defense in depth — never refuse to try something). **(b)** Just before `WATCHDOG_GIVE_UP` (`watchdogResetCount > MAX_WATCHDOG_RESETS || swDecoderFailedToInit`), if `!usingFfmpegVideoDecoder && isFfmpegVideoAvailable(mime)`, do one final escalation to FFmpeg video. Logs `WATCHDOG_FFMPEG_VIDEO trigger=pre_give_up`. Catches the non-MTK cases where the platform SW decoder also failed (Amlogic edge cases, etc.). Only after this also fails does the watchdog show the friendly "format not supported" error. The `WATCHDOG_GIVE_UP` payload now includes `ff=$usingFfmpegVideoDecoder` so a future report can confirm the FFmpeg path was actually tried and exhausted. **Code paths preserved:** the existing 720P_CAP / 480P_CAP steps stay in the ladder for HLS multi-bitrate cases where the cap is meaningful, even though they're no-ops for IPTV (the resolution-cap removal is a separate cleanup not in scope here). Existing `rebuildPlayerWithFfmpegPreferred` (audio-only FFmpeg rebuild for AC3/EAC3 hardware decoder failures) is unchanged. **Build environment fixed:** Gradle requires Java; `JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home` for `assembleDebug`. **Files modified:** `app/src/main/java/com/ooustream/iptv/common/AudioPipelineFactory.kt` (+~120 lines), `app/src/main/java/com/ooustream/iptv/player/OoustreamPlaybackFragment.kt` (+~110 lines, 1 import), `app/build.gradle.kts` (versionCode 75→76, versionName 3.7.9→3.7.10).
- **v3.7.0** — Single-Engine Playback: libVLC Removed, FFmpeg Video Extension, Media3 1.10.0 (versionCode 66). Track A from `tasks/v3.6.0-ffmpeg-video-extension.md`. Replaces the dual-backend ExoPlayer + libVLC architecture with a single Media3 engine whose software-decoder fallback is an FFmpeg video+audio extension built from PR #1591 on top of Media3 1.10.0. APK drops from ~55MB to ~19MB per ABI. ~800 lines of swap/guard/recovery code deleted. **Build artifact:** `app/libs/media3-decoder-ffmpeg-1.10.0-ooustream.aar` (5.6MB) produced from our local `ffmpeg-build/media3-source` clone. FFmpeg cross-compiled from source/6.0 with `h264 hevc mpeg4 vp9 mpeg2video vc1` video + `aac ac3 eac3 dca flac vorbis opus mp3 truehd mlp` audio decoders. The `mpeg4` decoder is required even though we don't target MPEG-4 content — `vc1` and some msmpeg4/wmv code paths reference the shared `ff_mpeg4_intra_vlc` table and the whole `libavcodec.so` fails `dlopen` with `UnsatisfiedLinkError` if that symbol is absent. This was discovered the hard way on first install: `LibraryLoader: Failed to load [ffmpegJNI] … cannot locate symbol "ff_mpeg4_intra_vlc"` → zero audio decoders available → the "no sound on 3.7.0 test build" symptom. **Dependency changes:** Media3 1.9.0 → 1.10.0 (requires AGP 8.6.0 → 8.7.3 and compileSdk 35 → 36); Jellyfin `org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1` removed (replaced by our combined AAR); `org.videolan.android:libvlc-all:3.5.1` removed entirely; `-keep class org.videolan.**` ProGuard rule deleted. **Code deletions in `OoustreamPlaybackFragment`:** `shouldStartWithVlc`, `swapToVlcInPlace`, `doSwapToVlcInPlace`, `initializeVlcBackend`, `handleVlcEvent`, `rewireControlsBarForVlc`, `startVlcPositionUpdates`, `applyVlcSubtitlePreferences`, `toggleVlcClosedCaptions`, `showVlcTrackPicker`, `showVlcTransitionOverlay`, `hideVlcTransitionOverlay`, `isDescendantOf`, `vlcCrashGuardPrefs`, `isVlcCrashGuardActive`, `armVlcCrashGuard`, `clearVlcCrashGuard`, the whole `onKeyEvent` (libVLC-only key routing), and all 5 `swapToVlcInPlace` call sites (upfront MKV routing, `MediaCodecVideoRenderer` error repeat, HEVC Main 10 MTK early-swap, watchdog give-up path, watchdog MTK shortcut, HEVC slideshow detector). Fields removed: `earlyVlcSwapAttempted`, `libVlc`, `vlcMediaPlayer`, `vlcVideoLayout`, `useVlcBackend`, `vlcPositionJob`, `vlcHasRenderedFirstFrame`, `vlcTransitionOverlay`, `recentVideoRendererErrors` deque, `consecutiveSlideshowPolls`, `HEVC_SLIDESHOW_POLLS` / `HEVC_SLIDESHOW_MIN_FRAMES` constants. Class declaration no longer implements `KeyEventHandler` (MainActivity's `fragment is KeyEventHandler` check falls through to Leanback's native glue handling now). **Settings cleanup:** "Reset Playback Recovery" action + `resetPlaybackRecovery()` method + `ACTION_RESET_PLAYBACK_RECOVERY` constant deleted — the libVLC crash guard they unwired is gone. **MtkAware factory fix (the 4K HEVC rescue):** `AudioPipelineFactory.createMtkAwareRenderersFactory` used to apply its MediaCodec selector that deprioritizes `OMX.MTK.VIDEO.DECODER.HEVC` (c2.mtk > c2.android > OMX.google > OMX.MTK) on ALL MediaTek devices as a workaround for the mt8695 black-screen bug. But mt8696 (AFTKRT / Fire TV Stick 4K Max 2nd gen, 2023) has working HW HEVC including 4K. The blanket deprioritization caused AFTKRT to fall back to `c2.android.hevc.decoder` for 4K content and slideshow at ~9fps. Now the HEVC deprioritization only applies on `hardware.contains("mt8695") || hardware.contains("mt8167")` — the actually-bad MTK chipsets. mt8696 gets default decoder priority so `OMX.MTK.VIDEO.DECODER.HEVC` is selected naturally. **DeviceTier rework:** `BAD_MTK_HARDWARE` list had `mt8696` (wrong — comment claimed "AFTMM variants" but AFTMM is a different device). Removed. New `GOOD_MTK_HARDWARE` list hoists known-4K-capable MTK SoCs past the `memoryClass`-based ULTRA_LOW/LOW tiering (their per-app heap often reports 192MB which would pin them to LOW tier → 1080p resolution cap → track selector rejects 4K → c2.android software HEVC). AFTKRT now tiers as MID, no resolution cap. **Modal overlay key-passthrough generalization:** glue's `isTrackPickerShowing` callback renamed `isModalOverlayShowing` and wired in the fragment to fire when ANY of trackPickerOverlay / bingeOverlay / watchNextOverlay / seriesCompleteOverlay is showing. Previous version only guarded the track picker — so OK presses on the binge countdown's "Watch Next" button were swallowed by the glue's `controlsHidden → mgr.show()` branch, making the button unclickable. SeriesCompleteOverlay got an `isShowing` property (the other three already had it). Glue also logs `OOUSTREAM_NAV DPAD_UP` events now so the "D-pad UP to skip episode doesn't work" customer report can be diagnosed without a debug build. **PlaybackHealthMonitor FPS clamp:** `BUFFER/HEALTH fps=-2515.5` on customer log was caused by `renderedOutputBufferCount` being reset by ExoPlayer on renderer re-init (format change, channel switch, SW rebuild) — `currentFrames < prevFrameCount` produced nonsensical negative fps. Added `currentFrames >= prevFrameCount` guard and `coerceAtLeast(0f)` safety. Normal reporting resumes on the next poll. **HEVC Main 10 ULTRA_LOW routing preserved:** on actually-ultra-low devices (mt8695), 10-bit HEVC still shows the friendly "your device can't play HDR" error — FFmpeg software HEVC Main 10 on Cortex-A53 is ~3fps regardless of which engine is driving it. Just moved the condition from "ULTRA_LOW tier → early VLC swap / error" to "ULTRA_LOW tier → error only (no swap to try)".
- **v3.6.8** — Subtitles Fully Working + Track Picker Input Fix + Pipeline Self-Test (versionCode 65). Two independent bugs that combined to produce "picking an English subtitle does nothing" on MKV VODs routed to libVLC, plus a permanent self-test guardrail. **Bug 1 — track picker input swallowed:** `OoustreamPlaybackGlue.onKey` (ExoPlayer path) and `OoustreamPlaybackFragment.onKeyEvent` (libVLC path) both had an `if (controlsHidden) { show(); return true }` branch for D-pad OK. When the TrackPickerOverlay was shown as a sibling of the controls bar, the auto-hide timer could fire while the user was navigating down through the panel's rows — and every subsequent OK press was consumed by the glue/fragment showing controls instead of propagating to the focused subtitle/audio row. `BACK` had an `isTrackPickerShowing` guard since v3.6.3 but OK and D-pad did not. Fix: early-return `false` from both `onKey` and `onKeyEvent` when `trackPickerOverlay?.isShowing == true && keyCode != KEYCODE_BACK`, letting every key flow to the overlay's focused child. The BACK guard in the glue at line 120 stays because it routes through `onDismissTrackPicker` callback. **Bug 2 — libVLC subtitle codec unidentifiable with avformat demuxer:** v3.6.0 added `Media.addOption(":demux=avformat")` to work around a malformed-EBML stall at offset 5.3GB in "Flight (2012)" — but libavformat's subtitle codec ID → libVLC fourcc mapping is lossy. Embedded MKV SPU tracks came through with fourccs libVLC's SPU decoder modules (subsdec / pgssubsdec / vobsub etc.) couldn't match. `setSpuTrack(id)` returned `true` and `mp.spuTrack` reported the new track was active, but the instant after, libVLC emitted `libvlc decoder: could not identify codec / Unidentified codec / VLC could not identify the audio or video codec` and no decoder ever initialized — so the subtitle surface (v3.6.7's `enableSubtitles=true` fix) had nothing to paint. Fix: removed `:demux=avformat`, reverting to libVLC's native Matroska demuxer which exposes SPU codec IDs in the native fourcc format. Accepts the Flight-class EBML regression risk for now — will be eliminated entirely by v3.7.0's FFmpeg video extension (Track A) which drops libVLC in favor of a Media3-native pipeline. **Guardrail — subtitle pipeline self-test:** new `runSubtitlePipelineSelfTest()` method in `OoustreamPlaybackFragment` that fires once per play session (guarded via `subtitleSelfTestRan` field, reset on `tuneToChannel` and on VLC swap). Hooked into `Player.STATE_READY` (ExoPlayer path) and `VLC_PLAYING` event (libVLC path). Checks the backend's subtitle infrastructure: ExoPlayer needs `player != null`, `subtitleView.parent != null`, `cueListener != null`; libVLC needs `vlcMediaPlayer != null`, `vlcVideoLayout.parent != null`, and `spuTracks` callable. Emits `SUBTITLE_PIPELINE_OK` or `SUBTITLE_PIPELINE_BROKEN` to the diagnostic log with full context (track counts, disabled state, pref enabled). Next time a customer reports "subs not working", the Send Debug Log export will have `SUBTITLE_PIPELINE_BROKEN` right at play start with exactly which invariant failed — no more speculative debug-build round trips. **Diagnostic cleanup:** removed throwaway `Log.w("OOUSTREAM_SUB")` calls from this session's investigation (click handler, cue count, setSpuTrack result). Promoted the two useful ones — `SUBTITLE_PICKED` (ExoPlayer track selection result) and `VLC_SET_SPU` (libVLC track selection result with before/after) — from transient `Log.w` to permanent `streamDiagnosticLogger.logAppEvent` entries. Also added `SUBTITLE_FIRST_CUE` (fires once when actual cue text reaches the SubtitleView) so future reports have proof the rendering pipeline ever flowed. Process note: this session surfaced that v3.6.7 was shipped based on a code-only inference ("the third arg is enableSubtitles and it's false, flipping to true should fix it") without on-device verification — the fix was correct but insufficient (two unrelated bugs masking the result). Going forward: OTA releases touching the subtitle path require on-device repro-and-confirm before the GitHub release is cut.
- **v3.6.7** — libVLC Subtitles Actually Render (versionCode 64). One-line bug from the v3.5.6 libVLC integration that stayed invisible until v3.6.6's unified track picker exposed it. `OoustreamPlaybackFragment.initializeVlcBackend` called `MediaPlayer.attachViews(vlcVideoLayout!!, null, false, false)` — the 3rd argument is `enableSubtitles` and we were passing `false`. libVLC refused to allocate the subtitle surface at attach time, so even though SPU tracks were decoded and showed up in `mp.spuTracks` (and in the v3.6.3 sequential AlertDialog picker, and in the v3.6.6 unified panel), calling `setSpuTrack(id)` had nothing to render into. The `can't get Subtitles Surface` vout warnings in logcat were the loud symptom that went unnoticed while users were still on the confusing sequential-AlertDialog picker. Discovered via AFTKRT customer test: `adb logcat` showed libVLC enumerating English SPU tracks, track picker displayed them, selection fired, but screen stayed subtitle-free. Fix: `attachViews(vlcVideoLayout!!, null, true, false)`. Verified by the absence of the vout warning after install. No other code changes — `v3.6.3` SPU track wiring (`applyVlcSubtitlePreferences`, `toggleVlcClosedCaptions`, `onSubtitleSelect` callback in v3.6.6) all works correctly; they just had nowhere to draw until this fix.
- **v3.6.6** — Unified Track Picker (versionCode 63). Makes the libVLC backend use the same `TrackPickerOverlay` (right-side slide-in panel, D-pad, gold focus, radio buttons) that ExoPlayer uses, instead of two sequential `android.app.AlertDialog` popups. The v3.6.3 VLC subtitle work shipped those plain dialogs as a stopgap because `TrackPickerOverlay` was hard-bound to ExoPlayer's `Player` / `Tracks` / `TrackSelectionOverride` types and libVLC's `TrackDescription` has a private constructor — can't fake an ExoPlayer track from a VLC one. Fix was to decouple the overlay from `Player`: `TrackInfo` promoted from private-nested to a public top-level-on-class data class and given a `customId: Int = Int.MIN_VALUE` field that carries the native libVLC track id while leaving the ExoPlayer fields (`groupIndex`, `trackIndex`) at -1. New public entry point `showCustom(audioTracks, subtitleTracks, onAudioSelect, onSubtitleSelect)` that skips the `Player.Listener` wiring and drives selection through caller callbacks. Existing `show(player: Player)` path refactored to build `TrackInfo` lists itself and go through a shared `renderTracks()` — the old `addTrackItem(container, track, player)` signature dropped its `player` parameter and now dispatches via `activePlayer != null` (ExoPlayer path: `applyTrackSelection`) vs custom callbacks (libVLC path). State hygiene: `show(player)` clears custom callbacks, `showCustom` detaches any prior `activePlayer`, `dismiss()` clears both. Fragment side: `OoustreamPlaybackFragment.showVlcTrackPicker()` replaces the `showVlcAudioPicker` + `showVlcSpuPicker` pair (~90 lines deleted) with a single builder that reads `mp.audioTracks` / `mp.spuTracks` / `mp.audioTrack` / `mp.spuTrack`, maps to `TrackInfo` (stripping libVLC's own "Disable" SPU row since we prepend our own "Off"), and feeds both lists to `overlay.showCustom(...)`. Subtitle callback preserves the existing `subtitlePreferences.subtitlesEnabled` + `controlsBar.updateCcState()` side effects. Zero behavioral change for ExoPlayer-backed playback. No user-facing text copy change except the picker now looks identical on both backends.
- **v3.6.5** — Audio Dropout Diagnostics (versionCode 62). Driven by a customer Reelz audio-loss report — our diagnostic logging silently missed the whole class of bug because `ExoPlayerDiagnosticListener` only captured hard audio errors via `onPlayerError` (`ERROR_CODE_AUDIO_TRACK_INIT_FAILED` / `_WRITE_FAILED`) and initial track selection. Mid-stream audio events that Reelz (and any PSIP channel that swaps elementary streams during ad breaks) relies on — `onAudioUnderrun`, `onAudioInputFormatChanged`, `onAudioSinkError`, `onAudioDisabled` — were all unimplemented, so silent dropouts never made it to the log. Added all four as `AnalyticsListener` overrides in `player/ExoPlayerDiagnosticListener.kt` with the payloads worth correlating later: underrun logs `bufSize`/`bufMs`/`gap` so we can tell buffer-starvation from decoder-halt; format-changed logs `mime`/`ch`/`rate`/`lang`/`reuse` (reuse=0 = full decoder re-init, which is the actual Reelz symptom — the AC3 renderer has to tear down and rebuild when the stream swaps between stereo and 5.1 during breaks); sink-error logs exception type + message; disabled has no payload (just confirms "it was us, not the decoder"). Also added an audio-didn't-advance watchdog in `player/PlaybackHealthMonitor.kt` — mirrors the existing black-screen watchdog but on `audioDecoderCounters.renderedOutputBufferCount` instead of video. Threshold 10s (vs. 3s for video because audio underruns of 1-3s are legitimately common on IPTV and not worth logging; 10s means something actually broke). Gated on `hasSelectedAudio && volume > 0` so muted preview players and audio-only mode don't generate false positives. Logs `AUDIO_STALL` with the current `audioFormat` snapshot when tripped, `AUDIO_STALL_RECOVERED` with elapsed duration when frames resume. No user-facing changes — pure instrumentation for the next Reelz report. Imports added: `androidx.media3.common.Format`, `androidx.media3.exoplayer.DecoderCounters`, `androidx.media3.exoplayer.DecoderReuseEvaluation` in ExoPlayerDiagnosticListener.
- **v3.6.4** — Branded Icon + Live TV Cursor Fix (versionCode 61). **Branding:** new Ooustream IPTV launcher icon, Fire TV banner, and adaptive icon foreground. Source assets: `logo-iptv.png` (1536×1024 landscape — TV symbol + "Ooustream IPTV" wordmark + "Seamless Streaming Technology" tagline) for the 320×180 Fire TV banner via `sips --resampleWidth 320 → -c 180 320` (fit-to-width with ~16px top/bottom whitespace cropped), and `logo-3.jpg` (1024×1024 square version of the same logo) for all 5 mipmap launcher densities (48/72/96/144/192) and the 432×432 adaptive icon foreground via `sips --resampleHeightWidth N N`. JPG → PNG conversion via `sips -s format png`. Files updated: `app/src/main/res/drawable-xhdpi/app_banner.png` (referenced by `AndroidManifest.application[android:banner]`), `app/src/main/res/drawable/tv_banner.png` (kept in sync — currently unreferenced but historically present), `app/src/main/res/drawable/ic_launcher_foreground_img.png`, `app/src/main/res/mipmap-{m,h,xh,xxh,xxxh}dpi/ic_launcher.png`. No round icon variant — `roundIcon` is not declared in the manifest. Driven by a customer asking for the app to be more discoverable on the Fire TV home screen — the previous generic-cyan icon blended in with other app banners. **Live TV cursor fix:** previously staged on main as commit `a3c6f54`, now shipped. Tapping a channel in Live TV was causing the gold focus cursor to disappear from the channel list; users had to D-pad back to the same channel to go fullscreen. Root cause: `LiveTvFragment.kt` lines 271 and 668 set `previewContainer.isFocusable = true` on the same frame as the click dispatch (and again on resume). That made the big preview panel a focus contender right as the SurfaceView visibility changed, and Android's focus search sometimes shifted focus off the channel item onto the preview container. The 100ms focus-loss debounce in `ChannelPresenter` only hides the symptom (visual cursor) — actual focus had moved. Fix: drop both `isFocusable = true` lines entirely. Preview stays non-focusable; the first OK on a channel starts preview (focus stays on channel), the second OK goes fullscreen. Users lose the ability to D-pad RIGHT into the preview — a feature that was cosmetic and rarely used. **Deferred from this version:** the planned spinner-suppression UX (don't show buffering spinner during <1s recoveries; hold last frame) is now a v3.6.5 candidate. One customer-facing "cycling spinner" report on AFTKRT WiFi turned out to be the customer's own flaky WiFi causing `LIVE_STREAM_ENDED → auto-retrying` every 30-60s on FOX 5 WAGA; app recovery in ~300-1000ms works correctly, just visible to the user because we flash the spinner every recovery.
- **v3.6.3** — Captions Fix + Faster Startup (versionCode 60). Subtitle regression root-cause fix plus six P0/P1 playback improvements from the senior-streaming-engineer audit. **Subtitles:** (a) orphaned `onCues` listener — the anonymous `Player.Listener` in `configureSubtitleView` was attached once to the initial ExoPlayer but never re-attached after `rebuildPlayerWithSoftwareDecoder()` or `rebuildPlayerWithFfmpegPreferred()`, silently killing captions on every rebuild path. Fixed by extracting to `cueListener` field + `attachCueListener()` helper called from both rebuild sites, mirroring the `corePlayerListener` / `attachPlayerListener()` pattern; also removed from dying ExoPlayer in `doSwapToVlcInPlace`. (b) libVLC backend had zero subtitle plumbing — `initializeVlcBackend` never touched SPU tracks and the Tracks button returned a "unavailable in compatible mode" toast. Added `applyVlcSubtitlePreferences()` (picks English/preferredLanguage SPU track by name match on `VLC_PLAYING`, falls back to first non-disabled), `toggleVlcClosedCaptions()` branch so the CC button routes to `setSpuTrack(-1)` / `applyVlcSubtitlePreferences()` on VLC backend, and `showVlcTrackPicker` → `showVlcAudioPicker` + `showVlcSpuPicker` sequential `android.app.AlertDialog` pickers using parallel `ids`/`labels` lists (can't instantiate `TrackDescription` — private ctor). CC button state synced via `controlsBar.updateCcState(subtitlePreferences.subtitlesEnabled)` in the VLC Playing handler. **Performance (from audit):** (1) `BufferConfigs.forContentType(LIVE)` now `setPrioritizeTimeOverSizeThresholds(true)` with `minPlaybackMs=500` (was 1000) — ~400-800ms faster live first frame. Same on LOW/HIGH quality tiers and `forLowMemory`. (2) `setForceHighestSupportedBitrate(true)` on `DeviceTier.HIGH` / `MID` only — Shield / AFTKRT / capable Android TVs no longer stall at 720p when 1080p variant exists. LOW/ULTRA_LOW unaffected (forcing top bitrate would stutter mt8695/mt8696/mt8167). (3) VOD/Series resume via `player.setMediaItem(item, resumePos)` — ExoPlayer now buffers from the resume offset directly instead of the old seek-after-prepare pattern that forced users to watch 2-3s of opening logo. Resume position fetched via existing `viewModel.getResumePositionSync()` in a `viewLifecycleOwner.lifecycleScope.launch` before `prepare()`. Removed the legacy `getResumePosition { callback → seekTo }` block. (4) Removed `imageLoader.memoryCache?.clear()` on player init — Coil LRU handles pressure, Home no longer re-shimmers on return from playback. (5) libVLC options — removed `--no-skip-frames` AND `--no-drop-late-frames`. Those flags forced libVLC to never drop late frames, causing decoder to fall behind audio on underpowered devices and drift lipsync. Default libVLC behavior (drop late frames) is correct for streaming. **Interaction fix:** libVLC `onKeyEvent` was intercepting `KEYCODE_DPAD_CENTER` / `KEYCODE_ENTER` and toggling play/pause regardless of which control button had focus — so Tracks, CC, Aspect, External Player all just paused the movie. Now only intercepts OK to *show* controls; when controls are already visible, returns `false` so the focused button's click listener fires. Hardware `KEYCODE_MEDIA_PLAY_PAUSE` still toggles play/pause unconditionally. Verified on AFTKRT (mt8696, armeabi-v7a): tap-to-first-frame 2.3s for DTS 5.1 MKV resuming at 1h51m position; libVLC crash guard still active for "Flight (2012)" URL so that specific movie runs ExoPlayer + FFmpeg audio path (crash guard armed pre-v3.5.11 days).
- **v3.6.2** — ABI Splits + Drop x86 (versionCode 59). APK size crushed from 190MB universal → 55MB arm64-v8a / 51MB armeabi-v7a. Added `splits.abi { include("arm64-v8a", "armeabi-v7a"); isUniversalApk = false }` in `app/build.gradle.kts`. Dropped x86 / x86_64 entirely — every real streaming target (Fire TV, Ooustick, Shield, Chromecast) is ARM; x86 Android runs only in emulators. `UpdateManifest.resolveDownloadUrl()` reads `Build.SUPPORTED_ABIS[0]` and picks between new optional `download_url_arm64` / `download_url_arm32` fields, falling back to legacy `download_url` for pre-3.6.2 installs. `UpdateFragment.onActionClicked` calls `resolveDownloadUrl()` instead of raw `downloadUrl`. **Hotfix on same release:** `update.json` fallback `download_url` initially pointed at arm64 APK → pre-3.6.2 installs on 32-bit devices (AFTKRT, ABI list `armeabi-v7a,armeabi`) got `INSTALL_FAILED_NO_MATCHING_ABIS (-113)` from `PackageInstallerSession: Failed to extract native libraries, res=-113`. Changed fallback to armeabi-v7a — every ARM device (32 or 64-bit) can install and run it; v3.6.2+ installs still get their native arch via `resolveDownloadUrl()`. As a side effect, v3.6.0 users stuck behind the 100MB download cap (see v3.6.1) can now OTA-update directly — 51MB armeabi APK fits comfortably.
- **v3.6.1** — OTA Download Cap Raised (versionCode 58). `UpdateService.MAX_APK_SIZE` bumped 100MB → 400MB. v3.6.0 APK ballooned to 190MB after the Media3 1.9.0 + libVLC native-lib additions, which tripped the in-app download guard — users saw "Update available" but the download threw `APK too large (190MB, max 100MB)`. **v3.6.1 does not self-heal for existing v3.6.0 users** (the size cap lives in the already-installed APK), but v3.6.2's ABI splits brought the APK back under the old 100MB cap so v3.6.0 users recover via the normal OTA flow.
- **v3.6.0** — Seamless MKV Playback + Media3 1.9.0 (versionCode 57). Fixes the 17-second silent-freeze window users hit when opening IPTV-transcoded `.mkv` VODs: the Media3 1.9.0 `MatroskaExtractor` is stricter than 1.2.1 and either throws `IllegalStateException: No valid varint length mask found` mid-stream or stops feeding frames without an error. Three-layer fix: (1) `OoustreamPlaybackFragment.shouldStartWithVlc()` routes VOD/SERIES `.mkv` URLs directly to libVLC at `onViewCreated` before any ExoPlayer frame — no watchdog wait, no mid-movie swap, single backend from tap to first frame. (2) libVLC `Media.addOption(":demux=avformat")` forces the FFmpeg/libavformat demuxer (the same one IPTV Smarters uses via ijkplayer) so malformed EBML blocks no longer stall mid-file. Confirmed against "Flight (2012)" which had a malformed EBML element at byte offset 5,356,650,496 — used to freeze both ExoPlayer and libVLC, now plays through. (3) `swapToVlcInPlace(silentTransition = true)` skips the "Optimizing playback for this content" overlay on the upfront path. Defense-in-depth: `isMkvVarintError()` handler in `onPlayerError` catches Media3's `VarintReader` throw and restarts from position 0 if it ever slips past the upfront gate. Media3 1.2.1 → 1.9.0, AGP 8.2.2 → 8.6.0, Gradle 8.5 → 8.9, compileSdk 34 → 35, targetSdk 34 → 35, minSdk 21 → 23 (drops Fire TV Stick Gen 1/2 — 2014/2016 hardware), Jellyfin `media3-ffmpeg-decoder:1.2.1+1 → 1.9.0+1`. Deprecation renames: `setEnableAudioTrackPlaybackParams → setEnableAudioOutputPlaybackParameters` (3 sites in `AudioPipelineFactory`), `MasterKeys → MasterKey.Builder` in `CredentialStore` / `ParentalControlManager`, `adapterPosition → bindingAdapterPosition` across 5 fragments. `MultiView temporarily gated off on LOW / ULTRA_LOW tier (mt8695/mt8696/mt8167)` — Media3 1.9.0 regressed simultaneous `OMX.MTK.VIDEO.DECODER.AVC` scheduling on those chipsets (3 decoders init but never report "First Frame Ready"; slots cascade into HARD_RESETs and the recovery fade mask covers the channel badges). `UserPlanManager.isDeviceCapable()` now combines `DeviceTier.tier()` AND `totalMem >= 1.4GB` — both must pass. MTK MultiView fix deferred to v3.6.x along with the FFmpeg video extension / libVLC removal work (Track A per `tasks/v3.6.0-ffmpeg-video-extension.md`).
- **v3.5.11** — libVLC ProGuard Root Cause Fix: added `-keep class org.videolan.** { *; }` to `proguard-rules.pro`. R8 was stripping `IMedia$Slave` and other libVLC interfaces that `libvlcjni.so` needs via JNI `FindClass()` during `JNI_OnLoad`. Every call to `swapToVlcInPlace()` → `LibVLC()` → native init → `FindClass` fails → `JNI_ERR` → `System.exit(1)`. **This was the root cause of ALL "VLC crash on MTK" reports since v3.5.6** — the crashes were ProGuard stripping JNI-accessed classes, NOT HEVC decoder failures. The v3.5.7 crash guard was catching this crash (correctly preventing repeated deaths) but misattributing it to decoder incompatibility. With this fix, libVLC actually initializes and plays HEVC Main 10 on devices with sufficient RAM. Also includes the v3.5.10 RAM-based threshold: `canDecodeHevcMain10()` uses `totalMem >= 1.2GB` instead of tier, so AFTKRT (1669MB) and AFTMM (1285MB) can play HDR via libVLC while AFTSS (900MB) is still blocked. Confirmed working on AFTKRT mt8696 with "Stolen by My Mother" (HEVC Main 10, hvc1.2.4.L120.90) — previously crashing, now plays via libVLC.
- **v3.5.10** — HEVC Main 10 Threshold Fix: v3.5.9's `canDecodeHevcMain10()` used device tier (ULTRA_LOW/LOW = blocked), which was too aggressive — AFTKRT (mt8696, 1669MB RAM, tier=ULTRA_LOW) was blocked even though it has plenty of RAM for libVLC. Changed to RAM-based gate: `totalMem >= 1.2GB → allowed`. AFTSS (900MB) still blocked. AFTKRT (1669MB) and AFTMM (1285MB) now allowed. Content that played before v3.5.9 plays again. One-function change in `DeviceTier.kt`.
- **v3.5.9** — Device-Aware Playback Routing: new `DeviceTierDetector` in `common/DeviceTier.kt` classifies Fire TV Sticks into HIGH/MID/LOW/ULTRA_LOW tiers based on chipset + heap. Known-bad MTK chipsets (mt8695, mt8696, mt8167) are hardcoded ULTRA_LOW regardless of RAM. HEVC Main 10 (10-bit HDR) streams on LOW/ULTRA_LOW tier devices now show a friendly "your device can't play HDR" error dialog in `onTracksChanged` BEFORE attempting any decode or libVLC swap — eliminates the slideshow and native-crash paths for these devices. MID/HIGH tier devices retain the existing early VLC swap for HEVC Main 10. Resolution cap for budget devices raised from 720p to 1080p (plain 1080p AVC hardware decode works on mt8695, only HEVC Main 10 needs filtering). New `STREAM_CAPABILITY_CHECK` and `DEVICE_TIER` diagnostic events logged at stream start for device/content capability telemetry. `DeviceTierDetector.canDecodeHevcMain10()`, `maxVideoSize()`, `describe()` helpers available to all player code.
- **v3.5.8** — VLC Crash Guard Regression Fix (hotfix for v3.5.7): the v3.5.7 crash guard was a global boolean with no URL scoping, so a single libVLC crash on one stream would permanently block ALL libVLC fallbacks on the device until reinstall. Customer `andresi` on a mt8695 Fire TV Stick hit this pattern and couldn't play any 1080p AVC content. v3.5.8 changes the guard storage schema to `(url, versionCode)` — only the exact URL that crashed is blocked, and the guard resets automatically on every app update. When the guard does block on an MTK device, the watchdog now falls through to software video decoder at 720p (via `rebuildPlayerWithSoftwareDecoder()`) instead of returning a hard error. Added Settings → "Reset Playback Recovery" manual escape hatch that wipes the `vlc_crash_guard` SharedPreferences. New helpers `isVlcCrashGuardActive()`, `armVlcCrashGuard()`, `clearVlcCrashGuard()` in `OoustreamPlaybackFragment.kt`. `swapToVlcInPlace()` signature changed from `Unit` to `Boolean` (false = blocked by guard); all 5 callers updated to branch on the return value. Legacy v3.5.7 keys (`vlc_swap_pending`, `vlc_swap_channel`) are wiped on first launch of 3.5.8 by `clearVlcCrashGuard()`.

### Phase 14 — Home Redesign & Hero Clipping (v3.5.5)
- **Top 10 Today row** — Netflix-style ranked row on Home showing top 10 VOD items from trending score (rating × recency × user affinity). `Top10Presenter.kt` custom presenter with rank numeral overlay, `item_top10_card.xml` layout, dimens for TV/phone/small phone. (`home/Top10Presenter.kt`, `res/layout/item_top10_card.xml`)
- **Personalized Genre Rows** — Up to 4 dynamic genre rows on Home, sorted by user watch affinity (most-watched categories first), 15 items each, rating-sorted. Dynamically generated at runtime in `HomeFragment.renderGenreRows()`. (`home/HomeFragment.kt`, `home/HomeViewModel.kt` — `GenreRow` data class, `_genreRows` StateFlow)
- **Time-of-day greeting** — Hero shows "Good Morning/Afternoon/Evening/Night, Username" above the metadata chips. Username pulled from `CredentialStore`. (`home/HomeFragment.setupGreeting()`, `res/layout/fragment_home.xml`)
- **Sports banner removed** — `observeLiveSports()` and `loadLiveSportsEvent()` call removed from HomeFragment/HomeViewModel. Saves a network call + EPG parsing on every Home load. Banner View hidden via `sportsBanner.visibility = GONE`.
- **Mobile touch fixes** — `isFocusableInTouchMode = true` on all 10 Home grid rows so touch events reach children instead of being intercepted by Leanback for focus. Live TV single-tap on mobile goes straight to fullscreen (skips preview-then-tap TV flow). Search result grids use `FOCUS_AFTER_DESCENDANTS` on mobile for touch passthrough. (`home/HomeFragment.kt`, `livetv/LiveTvFragment.kt`, `search/SearchFragment.kt`)
- **Hero container clipping fix** — Static hero backdrop was bleeding past the hero_container into the Continue Watching row on Fire TV. Root cause: Ken Burns 1.05x scale transform + Fire TV's `clipToOutline="true"` silently fails to clip hardware-accelerated transforms. Fix: disabled Ken Burns entirely (`startKenBurns` now no-op) and added programmatic `clipBounds` via `addOnLayoutChangeListener` on `hero_container` — `View.setClipBounds(Rect)` IS respected by the GPU rendering pipeline. Trailer wasn't affected because PlayerView's TextureView has its own hardware-layer clipping. (`home/HomeFragment.kt` `bindViews()` and `startKenBurns()`)


### Phase 15 — libVLC Fallback Player + Stability (v3.5.6)
- **libVLC secondary backend in-place** — When ExoPlayer can't decode content (HEVC Main 10 10-bit HDR on mt8696, edge-case H.264 encodes that trip both HW and SW decoders), the main `OoustreamPlaybackFragment` swaps to libVLC **inside the same fragment** without any fragment transaction. Releases ExoPlayer cleanly, adds `VLCVideoLayout` as a sibling of the Leanback `SurfaceView`, rewires `controlsBar` callbacks to drive libVLC. User sees zero UI change — same `PlayerControlsBar`, same scrim, same poster, same focus behavior. Fields: `libVlc`, `vlcMediaPlayer`, `vlcVideoLayout`, `useVlcBackend`, `vlcPositionJob`. Dependency: `org.videolan.android:libvlc-all:3.5.1` (~15-18MB native libs). (`player/OoustreamPlaybackFragment.kt` — `swapToVlcInPlace`, `doSwapToVlcInPlace`, `initializeVlcBackend`, `rewireControlsBarForVlc`, `startVlcPositionUpdates`, `handleVlcEvent`)
- **Early HEVC Main 10 detection** — `onTracksChanged` parses `Format.codecs` for `hvc1.2*` / `hev1.2*` (profile=2 = Main 10) on MTK devices and swaps to libVLC immediately. Cuts HEVC Main 10 wait from ~29s to ~3s. `earlyVlcSwapAttempted` flag prevents infinite swap loops.
- **MediaCodecVideoRenderer error repeat detection** — `recentVideoRendererErrors` deque tracks timestamps of `MediaCodecVideoRenderer error` events; 3 in 30s triggers immediate VLC swap. Cuts Chicago H.264 failure wait from ~2:17 to ~18s.
- **MTK watchdog shortcut** — frame watchdog step 2 on MTK devices with unproven HW decoder skips SW rebuild and goes straight to libVLC (`WATCHDOG_MTK_VLC_SHORTCUT`). SW c2.android rarely works on MTK for edge-case streams anyway. Total time for unrecoverable streams: ~20s instead of 60-90s.
- **VLC resume position from DB** — when swap fires before ExoPlayer has time to seek to Continue Watching position, `swapToVlcInPlace` fetches the saved position directly from the DB via `PlayerViewModel.getResumePositionSync()`. Two-layer position restore in libVLC: `:start-time=Xs` media option (reliable) + safety-net seek on `Vout` event if media option didn't take effect. (`player/PlayerViewModel.kt` — `getResumePositionSync()` suspend function)
- **Continue Watching integration for libVLC** — `startVlcPositionUpdates()` loop drives `controlsBar.updatePosition()` every 1s and persists watch progress every 5 ticks (5s) with 5% threshold, matching ExoPlayer cadence. `onPause` save-on-exit for libVLC backend. `EndReached` event marks content completed + saves 100% progress. Continue Watching / Watch It Again / Series Tracking rows stay in sync regardless of backend.
- **"Optimizing playback for this content" transition overlay** — full-screen 90% opaque black overlay with gold spinner + message "Optimizing playback for this content" and subtitle "Using compatible decoder. This may take a few seconds.". Shown during swap, auto-fades on `VLC_VOUT` (first frame rendered). Controls briefly shown on first frame so user sees familiar UI. (`OoustreamPlaybackFragment.showVlcTransitionOverlay` / `hideVlcTransitionOverlay`)
- **Triple-layer screensaver protection** — `window.addFlags(FLAG_KEEP_SCREEN_ON)` + `rootView.keepScreenOn = true` + `vlcVideoLayout.keepScreenOn = true`. Defeats Fire TV Amazon screensaver which is a separate foreground app triggered by user-input inactivity and isn't always blocked by FLAG_KEEP_SCREEN_ON alone.
- **`KeyEventHandler` on playback fragment** — `OoustreamPlaybackFragment` now implements `KeyEventHandler` so `MainActivity.dispatchKeyEvent` can route keys to `onKeyEvent()` BEFORE Leanback's stale glue sees them. When `useVlcBackend=true`, keys route to libVLC + `controlsManager.show()`; when false, returns false so Leanback handles normally.
- **Async MediaCodec queueing** — `forceEnableMediaCodecAsynchronousQueueing()` on all 3 `DefaultRenderersFactory` variants (`createRenderersFactory`, `createFfmpegPreferredRenderersFactory`, `createSoftwareVideoRenderersFactory` via inheritance). Matches how IJKPlayer feeds the MTK HEVC decoder. Didn't fix Main 10 alone but is a beneficial default.
- **Live TV cursor disappearing fix** — `ChannelPresenter.onFocusChange` focus-loss branch was immediate while focus-gain was deferred 60ms, causing asymmetric flicker when tapping a channel (sibling `previewContainer.isFocusable = true` triggers brief focus reshuffle). Fix: debounce focus-loss branch with 100ms cancellable delay. If focus returns within 100ms, the clear job is cancelled and the gold cursor never disappears. (`common/ChannelPresenter.kt`)
- **HomeFragment.playVodWithResumeCheck NPE fix** — `viewLifecycleOwner.lifecycleScope` crash when user taps hero Play button while fragment view is being destroyed. Added `view != null && isAdded && !isDetached` guards at 3 points (entry, after DB query, after dialog callback). Wrapped fragment transaction in try/catch with `commitAllowingStateLoss`. (`home/HomeFragment.kt`)
- **Focus navigation crash fix** — `IllegalArgumentException: parameter must be a descendant of this view` at `ViewRootImpl.performFocusNavigation`. Caused by `renderGenreRows()` / `renderBecauseYouWatchedRows()` calling `removeAllViews()` while a child had focus during D-pad navigation. Fix: `clearFocus()` before `removeAllViews()`. (`home/HomeFragment.kt`)
- **IntroSplash state-loss crash fix** — `MainActivity.navigateToHome` now checks `supportFragmentManager.isStateSaved` before calling `popBackStackImmediate`. Prevents `Can not perform this action after onSaveInstanceState` when splash animation finishes while app backgrounded.
