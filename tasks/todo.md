# 2026-12-08 — v5.3.3 RELEASED: MultiView restart rules + the parental / backup work below

Owner on .107 (onn 4K Pro): "check the multi player now one channel frozen", "remove the black film over the
channels especially for the 1 x 3 view", "when i removed slot 4 channel, the picture stayed, clean that up",
then "please ship this new release".

## Plan
- [x] 1. Why the tile froze: the provider closed its stream (5 wanted on a 4-connection account) and MultiView
  never looked at a tile that was not READY. `SlotLiveness` + `SlotLivenessTest` (7).
- [x] 2. B3: `rebindAfterRecovery` keeps the ladder and the cooldown.
- [x] 3. A gone tile asks the account before reconnecting: `RestartGate` + `RestartGateTest` (7),
  `MultiViewFragment.mayRestart`; player errors and the 30s retry go through it too.
- [x] 4. Dropped frames no longer restart a tile (measured: 42 hard resets in 4 minutes on .107, none useful).
- [x] 5. Bottom gradient removed from the tiles; an emptied tile is covered.
- [x] 6. Release-visible log `OOUSTREAM_MV`.
- [x] 7. 86 unit tests, release build, device check on .84, version 5.3.3 (123), `update.json`, release.

## Review
- Seen on .84 with the released files, .107 playing a channel at the same time: tile 3 closed by the provider →
  `HOLD_FULL active=4 max=4` → "No free connection" → 0 recoveries on the other three for 2 minutes → tile 4
  removed (clean tile) → `active=3` → tile 3 back in 1.5s. Cold start <30s, Home rows complete.
- Seen on .107 on the build BEFORE step 4: four 59.96 fps tiles show 9-19 fps each (SurfaceFlinger), the
  background tiles reset every 10s. Step 4 stops the resets; it does not make that box decode four 60 fps
  streams at full rate. Whether three tiles are smooth there was not measured.
- Not seen: 1+3 / Dual / Triple on screen; .107 on the final build; the other gate branches; Ooustick; the
  parental blocks (still needs the PIN on .84). Full list: CLAUDE.md v5.3.3.
- **.84 runs the released 5.3.3. .107 still runs a TEST build labelled 5.3.2** (the 18:51 one: gate in, step 4
  not in); the owner was watching on it, so it was left alone. It will be offered 5.3.3 in the app.
- Open for the owner: B5 (should MultiView limit its tiles to the account's free connections up front?);
  the choppy four-tile picture on the onn box.

# 2026-12-06 — Release 1 from the bug sweep: parental gaps + Clear All Data / Restore — RELEASED in v5.3.3 (2026-12-08); blocks not yet seen on a device

Owner: "lets go with your recommend" (one release for the parental gaps plus the Clear All Data / Restore
wipe; a second for the Home main-thread work, the intro and Classic's Retry; Smarters' features wait).
Decisions taken with that go: a favorite is NOT exempt from a block; MultiView's connection limit is not in this.

## Plan
- [x] 1. One shared rule set: `parental/BlockRules.kt` (pure, JUnit) + `ContentFilterManager.filterSaved /
  isSavedVisible / filterByCategoryName`. A saved row with no known category is hidden while filtering is on.
- [x] 2. Favorites everywhere (P2): Favorites screen, Live TV chip, guide, Movies, Series, MultiView picker.
- [x] 3. Search saves the category with a favorite; old rows saved without one are filled from the catalogue
  (`FavoriteRemapper`: movies/series when Home loads, live when Live TV or Favorites opens with filtering on).
- [x] 4. MultiView picker + auto-fill filtered (P1 / A4).
- [x] 5. `RecommendationEngine` (P3, P4): picks carry their category, blocked categories skipped, adult ids
  unknown = no picks, cached lists re-checked on every read. Home "For You: Live Now" filtered by category name.
- [x] 6. Search offline fallback filtered by category name (P5).
- [x] 7. Deep links (P6): `ooustream://live|vod` and the playtest links refuse a blocked or unknown title.
- [x] 8. PIN re-lock (P7): leaving Parental Settings, or the app going to the background, asks for the PIN again.
- [x] 9. Provider-move repair (A1 / P8): `CredentialStore.load()` notes the host it moved from, the migration
  reads that note, and a one-time re-match of blocks runs on every install (never unblocks an id blocked today).
- [x] 10. `CatalogCache`: an empty movie category list is a failed load (P9).
- [x] 11. Restore keeps the login, refuses an empty backup, one transaction; Clear All Data goes to sign-in (A3).
- [x] 12. B9: Movies / Series open on the first VISIBLE category.
- [x] 13. Unit tests + debug build.
- [x] 14. Independent review of the diff (reviewer agent), findings fixed (list below).
- [ ] 15. Device walk on a Fire TV AND an Ooustick. PARTLY done on .84 (owner: "84"); see "Device pass" below.
  Blocked on the PIN that is already set on .84. No Ooustick yet.
- [x] 16. Owner's go (2026-12-08, "please ship this new release") → version 5.3.3 (123), released.

## Review (2026-12-06, 23:10)
- `:app:testDebugUnitTest` 10 suites / 72 tests, 0 failures (21 new: `BlockRulesTest` 17, `BackupDataTest` 4),
  re-run after the review fixes (23:06).
  `:app:assembleDebug` clean → `app/build/outputs/apk/debug/` (both ABIs).
- `assembleRelease` was started and STOPPED on purpose: it writes to `app/build/outputs/apk/release/`, where the
  shipped 5.3.2 files still are (dated 2026-11-30, untouched), and the working tree still carries the 5.3.2
  label. A release build of this tree before the version bump would be a test build named 5.3.2.
  So R8 / the release variant has NOT been built with these changes.
- Nothing was run on a device. None of the parental paths has been seen on a TV.
- Behaviour a customer will notice with parental controls ON: a favorite in a blocked category disappears from
  every favorites list; the PIN is asked again each time Parental Settings is opened; if one adult-named category
  was blocked, the one-time repair re-blocks every adult-named category (the documented v4.2.17 rule).
- With parental controls OFF every new filter is a pass-through (`BlockRules.keepSaved(active = false)`).
- Independent review of the diff: found no way to unblock anything blocked today and no way round the PIN.
  Its findings, and what was done:
  1. Blocks are read from the database a moment after start, so a cold-start deep link could be judged against
     an empty set → `ContentFilterManager.awaitLoaded()`, awaited by the deep links and the recommendation engine.
  2. The favorites category fill ran once per process and not from every list → `FavoriteRemapper.
     fillMissingCategories(type)`, called by every favorites list while filtering is on; each row is looked up
     once per process, a failed load retries.
  3. A block added during a re-match could be lost between the read and the write → `BlockedCategoryDao.
     rebuildSection` (read + rebuild + write in one transaction); cancellation is no longer swallowed.
  4. Two categories with the same name: only the first was re-blocked → all of them are (new test).
  5. A real provider move could run in the repair's keep-ids mode → `armAllSections()` switches it off, and the
     repair is skipped (marked done) on a launch that is itself a real move.
  6. `CatalogCache` threw on ANY empty movie category list, which would also hit an account with no movies →
     it now fails only when there ARE movies and no categories.
  7. Kept on purpose: with the adult id list not yet known, For You and Watch Next show nothing, also for
     customers with parental controls off (the same rule Because You Watched already had; adult is kept off
     Home for everyone since v5.0.3). The list is saved on the device, so this is the first minutes of a fresh
     install or a failed first fetch.
  8. Accepted: leaving the app (an external player, the YouTube app) in the middle of Change PIN re-locks, and
     the parent re-enters the PIN.
- Left as it was: parental controls switched off with a PIN still set opens Parental Settings without the PIN
  (`relock()` follows `setEnabled`); the 30-minute temporary unlock; MultiView's connection limit.

## Device pass on .84 (AFTKRT, 2026-12-06 23:08–23:45), parental controls already ON, PIN not known to me
Build proof: release-signed test build of the working tree (still labelled 5.3.2 / 122), installed with
`install -r` over the app; `lastUpdateTime` 23:40:42, installed size 57,730,254 = the test file; the pulled
`base.apk` of the first test build contained `PARENTAL_REPAIR`, `DEEP_LINK_BLOCKED`, `FAVORITES_CATEGORY_FILLED`.
The shipped 5.3.2 files are back in `app/build/outputs/apk/release/` (sha256 daccf22f… / 14e500e1…, copy in
`apk/shipped-5.3.2/`); the test build is in `apk/test-parental-2026-12-06/`. **.84 is running the test build.**
**.107 (onn 4K Pro, Google TV, Android 14, amlogic s7d, 3GB, armeabi-v7a; a fresh device, no login, parental
controls never set) is running the test build too** since 2026-12-08 17:52 (installed size 57,730,254, over a
5.3.2 installed minutes earlier). The owner asked for it to test MultiView. Nothing walked on it yet.

Seen:
- Update over 5.3.2: came up signed in, Home rendered, same process alive throughout, no crash / ANR record.
- Favorites: 8 items before (5.3.2) and 8 after, with filtering on.
- `ooustream://vod/999999999` (unknown title): toast "That isn't available with parental controls on.", nothing played.
- `ooustream://vod/171339` (Inconceivable): played (VLC, resumed at 8:05).
- MultiView picker: opens, lists categories and the favorite channels.
- Parental Controls in Settings asks for the PIN.
- **Regression caught by this walk and fixed:** Home lost "For You — Live Now" on the first test build. The
  picks were filtered by category NAME, and the watch log never stores one (`onChannelStarted(channel, null)`),
  so every pick was hidden while filtering was on. Now the category comes from the channel list by channel id.
  A/B on the same stick: 5.3.2 → Continue Watching, For You — Live Now, Because You Watched Inconceivable,
  Top 10, Pick Up & New, Trending Now, Trending Series; fixed build → the same seven rows.

NOT seen (all need a block I can set, which needs the PIN):
- A blocked category hidden in each of the nine places; a blocked favorite hidden; a blocked deep link refused.
- The PIN re-lock (leave Parental Settings, come back; background the app).
- What the one-time repair did on this stick (the events go to the diagnostic log, not logcat).
- Clear All Data / Restore: not run on the owner's stick (it replaces favorites and history).
- Ooustick. Parental controls OFF on a device.

Finding to raise with the owner: with parental controls showing ON, .84's Live TV lists "18+ | Nutflix",
"18+ | Nutflix 4K" and "18+ | Adult Time" on 5.3.2 AND on the test build. So no adult-named live category is in
this stick's block list today (or the list is empty). Whether that is the September provider move (A1) or the
owner's own choice cannot be told without opening Parental Settings.

# 2026-12-06 — Full-app bug sweep (v5.3.2, main) — FOUND AND LOGGED, waiting on the owner's picks

Owner: "we need to do a bug sweep of the full app. Lets use the agents we can use."
Method (replica-test's, adapted): find → verify → log → owner picks → failing test first, then the fix.
Nothing is fixed in this pass.

- [x] 1. Nine read-only reviewers in parallel, one area each (no edits, no gradle, no adb: the sticks are in use)
  - A VLC player (`player/vlc`, launcher, engine prefs, error probe)
  - B Classic player core (`OoustreamPlaybackFragment`, glue, `PlayerViewModel`, buffers, audio pipeline)
  - C Player overlays + trailer + intro
  - D MultiView + live preview
  - E Home (Leanback Home, Hub, recommendations, workers)
  - F Movies / Series (grids, Spotlight, detail, catalog sidebar, shared card code)
  - G Live TV, guide, search, favorites, catch-up
  - H Data layer (repositories, Room, network, migrations)
  - I App shell: MainActivity, deep links, auth, parental, settings, update, backup, diagnostics, manifest
- [x] 2. JVM unit tests run once (`:app:testDebugUnitTest`)
- [x] 3. Every S1/S2 finding re-read in the code by me before it is logged (a reviewer's claim is not a fact)
- [x] 4. Log to `tasks/bugs.md`: S1–S4, file:line, trigger, confirmed / suspected
- [ ] 5. STOP: owner picks what to fix
- [ ] 6. Not in this pass: a device walk (Fire TV + Ooustick), which static reading cannot replace

## Review (2026-12-06)
- All nine reviewers reported. Unit tests: 8 suites / 51 tests, 0 failures.
- `tasks/bugs.md`: 5 S1, 18 S2, about 60 S3/S4. Every S1 and S2 was re-read in the code by me; none was
  overturned. Three were lowered from the reviewer's S1 (adult strip on an empty category list, unguarded
  encrypted storage, Watch Next) because the trigger is hypothetical or the reach is narrow. S3/S4 are logged
  as the reviewers reported them.
- The pattern: parental controls have gaps in nine places (table at the top of `tasks/bugs.md`).
- Nothing was run on a device and nothing was fixed.
- Same evening, also for the owner: IPTV Smarters 3.1.5.1 static comparison, functionality only →
  `tasks/smarters-comparison-2026-12-06.md` (no decompiler on this Mac, so no control flow; confidence labels inside).

# 2026-11-30 — v5.3.2 (versionCode 122): RELEASED after a device test on .82

Owner: "lets release update, i havent had any errors" (17:40). Checked before shipping:
- Working tree = VLC stop/release off the main thread (`VlcEngine` retire, the 5.3.1 Crashlytics ANR),
  `SOURCE_SILENT` reconnect (files only, off for live), no STATS lines while stopped in the background,
  Movies/Series grid paging (`GridPager`, replaces the 3,000 cap), series show-name fix
  (`SeriesDetailFragment`), playtest `t=` start second.
- **.82 does NOT run that tree.** `lastUpdateTime=2026-11-30 08:27:34`; `VlcEngine.kt` was saved 08:28:14, the
  paging files 08:56, the APK in `app/build/outputs` was built 09:07. Pulled `base.apk` from .82 and searched
  the dex: `vlc-reaper-` 0, `SLOW_STOP` 0, `Keep scrolling for more` 0, `Showing the first` 2,
  `SOURCE_SILENT` 1. So the stick has the watchdog change + title fix, not the retire change, not paging.
- .82 at 17:42: FOX-type live channel on VLC for 57 min, `rebuffers=0 retries=0`, no `SOURCE_*` lines in the
  logcat buffer. Not touched (someone is watching). .84 / .93 / .129 / .222 / .245 did not answer.
- JVM tests 51/51 (`GridPagerTest` 5, `VlcWatchdogTest` 19, `PlayerEnginePrefsTest` 8, `StreamErrorProbeTest` 5,
  `BufferConfigsTest` 5, `SearchRankerTest` 7, `LanguageMatchTest` 1, `MimeForCodecTest` 1).

## Plan
- [x] Bump `app/build.gradle.kts` to 5.3.2 / 122, `assembleRelease`.
- [x] Owner (17:5x): "go ahead and take .82, test it".
- [x] Device pass on .82 with the 5.3.2 release build (installed 17:47:02).
- [x] `update.json` (customer changelog, 3 URLs), CLAUDE.md entry.
- [x] Commit `99fdc75`, tag pushed first, GitHub release v5.3.2 with both APKs, then `main` pushed (so the
      manifest never pointed at missing files). Checked: both asset URLs answer with the right sizes
      (73,860,663 / 57,713,851 bytes) and raw `update.json` reads 5.3.2 / 122.

## Review — device pass on .82 (AFTKRT mt8696, release build 5.3.2 / 122)
| Check | Result |
|---|---|
| Live from the Live TV screen (ESPN 2) | first picture 1.5s |
| 6 spaced channel changes + a 5-press burst + 2 back up (two radio channels in the run) | first picture 1.3-2.6s each, no `SLOW_STOP`, no retry, same pid |
| Back from live | `STOPPED_IN_BACKGROUND stopMs=2`, `RELEASED stopMs=0` |
| Home mid-play, then back to the app | main thread 128ms; re-opened, first picture 1.8s |
| Movie (Inconceivable, 21.5 Mbps, from 10:00), 5 min + one 120s seek | 0 `SOURCE_*` / retry lines; Back: 39ms |
| Episode hand-off (Ted Lasso S1E1 from the show page, skipped to the last 90s) | `NEXT_EPISODE s1e2`, first picture 3.7s, name "Ted Lasso – S1 E2 – Biscuits" |
| Movies → All Movies → 4K Movies (14,936) | note 3,000 → 6,000 → 9,000 as the cursor passed each mark; 40 presses back up fine |
| Series → All Series → 4K Series (4,169) | to the last card; note gone at the end; open a show, Back = same card |
| After all of it | no `vlc-reaper` thread, no SurfaceView layer, 112 threads, Java heap 59-75MB, no ANR / crash record for us |
| Live soak, ESPN 2, 18:09:09-18:16:16 (7 min; someone then took the remote) | 0 `SOURCE_*` / retry / `LIVE_STREAM_ENDED`; 1 short rebuffer + 57 late frames while Fire OS's low-memory killer was closing background Amazon apps |
| FOX 5 WAGA (the channel the 8s rule broke that morning), opened by the viewer 18:16:24 | playing, 0 reconnects in the first 3.5 min read |

Not a defect: the playtest link `find/series` opens an episode with no show id, so it ends on Series
Complete (same in 5.3.0). The hand-off must be tested from the show page.
Seen, not ours: `com.amazon.alexamediaplayer.runtime.ftv:smbs` SIGBUS tombstones (7 on 2026-11-30).
Seen, not changed: Graphics ~310MB on the long poster grids (TOTAL PSS 500-577MB), flat from 6,000 to 9,000.
Memory, measured during the soak (not changed in this release): TOTAL PSS 480-650MB, Graphics 316MB with
fullscreen video playing. `dumpsys gfxinfo`: 185.5MB GPU memory, 169.5MB of it purgeable (Skia scratch
textures 121.5MB / 516 entries) = left from drawing the poster grids, not from the player. Flat 308 → 312MB
between 3,280 and 9,000 cards, so the 3,000 cap reached the same ceiling (inferred; 5.3.1 not measured).
Two `NDK MediaCodec_` looper threads stay after ~25 decoder opens (3 with one player open): not per-open,
cause unknown, 5.3.1 not compared.
**Follow-up for 5.3.3 (needs its own device test):** drop the image caches (Coil memory cache + hwui
`trimMemory`) when the fullscreen player opens; Fire OS was killing background apps for memory while we
held 170MB of purgeable poster textures.
Not verified: a stop on a stream that stopped answering; `SOURCE_SILENT` firing on this build; Pick Up row
title path; watch-progress marks on page 2; Ooustick; mt8695; phone.


# 2026-11-23 — VLC (libVLC) as the default fullscreen player; current player kept as "Classic"

Branch `feat/vlc-engine`. Approved plan: `~/.claude/plans/swift-mapping-dongarra-of-0b9cdb4c-a33f-4905-a6b9-1c28e8390dcf.md`.
Owner decisions: fullscreen only (previews / MultiView / trailer stay on ExoPlayer); Classic stays as a
Settings switch, no automatic mid-title switching; default on + kill switch in `update.json`;
mt8695 / mt8167 default to Classic until one is tested (`classic_hardware`).
Why: the provider says VLC is the best player for its content. NOT yet verified on our sticks: M0 measures it.

## M0 — spike and numbers (stop and report to the owner before M1)
- [x] `libvlc-all:3.7.7` (2026-10-01; 3.7.8 was hours old) in `libs.versions.toml` + `app/build.gradle.kts`.
      Checked in the AAR: minSdk 17, sha1 matches Maven Central, no consumer R8 rules, native libs
      arm64 52.8MB raw / armeabi-v7a 38.6MB raw (libvlc.so + libc++_shared.so + libvlcjni.so).
- [x] R8: `-keep class org.videolan.** { *; }` (+ interfaces) in `proguard-rules.pro`.
- [x] `player/vlc/VlcEngine.kt` (options, stereo PCM device, attach/play/stop/release, tracks, stats).
- [x] `player/vlc/VlcPlaybackFragment.kt` (plain Fragment, controls bar, keys, zap, measurement HUD on MENU).
      No progress saves, banner/EPG, stall recovery or error messages yet.
- [x] Hidden entry `ooustream://playtest/{live|vod|series}/{id}?engine=vlc|classic&ext=mkv&v=1`.
- [x] `assembleRelease` clean (R8). APK: arm64-v8a 73.8MB (was 18.4MB), armeabi-v7a 57.7MB (was 17.0MB).
      Under the 400MB OTA cap. The `libvlc-all:3.7.7` AAR reports itself as libVLC `3.0.25 Vetinari`.
- [x] Test link also resolves by name: `playtest/find/series?q=ted+lasso&s=3&e=4`, `playtest/find/vod?q=…&p=4k`
      (`p` = name prefix; search strips the "4K:" tag). adb: do NOT backslash-escape `&` inside single quotes.
- [x] .84 (AFTKRT mt8696, release build, 2026-11-23), VLC vs Classic, same titles:
      | Test | VLC | Classic |
      |---|---|---|
      | FOX 5 live (720p60 AVC + AC3 5.1), link → first frame | 1.7s | 2.3s |
      | Zap ×4 (key sent → first frame, incl. ~0.7s adb) | 1.4–2.0s | 1.2–1.5s |
      | Inconceivable 1080p 21.5 Mbps (vod 171339), link → first frame | 3.3s | 2.0s |
      | same, PSS at 2 min | 193MB flat (Java 8MB) | 277MB rising (Java 106MB) |
      | Ted Lasso S3E4 (episode 1224119, mkv, 1080p AVC + DTS 6ch, 44 subs, 16–30 Mbps), 5 min | no stall, lost=0, PSS 104–127MB | no stall, PSS 171–192MB |
      | same, 3 jumps of +10 min | playing again within ~3s each | playing again within 15s check each |
      | 4K Black and Blue (HEVC, over-declared level) | OMX.MTK HEVC hardware, 8 late frames / 54s | (not re-run today; fixed in v4.2.5) |
      | 4KDV Back to the Future (vod 85269, 60–88 Mbps) | OMX.MTK HEVC hardware, hdrType=5, no rewrite needed; first frame 5–10s; network-bound on .84 | (not re-run today; v4.2.4 rewrite) |
      Decoder: `mediacodec_ndk` → `OMX.MTK.VIDEO.DECODER.AVC/HEVC` in every run. Audio: libVLC picks
      **OpenSL ES** on Amazon devices (`aout=opensles`), output `s16l 48000 Hz Stereo`, AC3/DTS decoded by
      libavcodec and mixed down (`simple_channel_mixer`) → no passthrough possible on Fire OS.
      `setAudioOutputDevice("stereo")` only matters where AudioTrack is used (Ooustick: unverified).
      Exit: `stop()` 572ms on the main thread. 0 crashes / ANRs in all runs.
- [ ] **Seen once, not reproduced (1 of ~20 starts):** first play after install, live: `decoded=1 shown=0`,
      no audio, bytes stopped at 1,056KB for 15s. No vout was opened. 6/6 later cold starts fine. The M1
      watchdog (`readBytes` static / `displayedPictures` static) must cover it either way.
- [ ] NOT done: Ooustick (.129/.222 not answering), .82 (not answering), mt8695; subtitles on screen;
      radio; 1080i; catch-up/timeshift length; a provider-dead title; one-connection account; picture and
      both-ears sound judged by a person (screencap cannot see the hardware video layer).
- [ ] Report the numbers. Go / no-go is the owner's.

**2026-11-27: owner said "let's finish the VLC work" = go.** The design-review parity list was never
copied here; rebuilt from Classic (`OoustreamPlaybackFragment.kt`, `OoustreamPlaybackGlue.kt`) below.

## M1 — Live TV (in `player/vlc/VlcPlaybackFragment.kt`)
- [x] Keys = Classic glue: UP/CH+ = channel −1, DOWN/CH− = +1 (bar hidden); OK shows bar / confirms zap list;
      MENU = Stream Info; CAPTIONS = CC; modal overlays get every key except BACK; BACK closes picker → bar → binge → leave
- [x] Zap list (`ChannelZapOverlay`) + 300ms debounced tune; identity follows the player (`streamUrl` etc.)
- [x] Channel banner + bar EPG (`EpgCacheRepository` + `SmartEpgFiller`), live progress, 5-min refresh / force-refresh
- [x] Loading backdrop (art + scrim + spinner, 600ms debounce, immediate on start/zap, 6s fail-safe)
- [x] Watchdog (`VlcWatchdog`): supply stall = `readBytes` static 15s live / 30s VOD; frozen picture = `displayedPictures`
      static while bytes arrive; live end → re-open after 1s; retry ladder 3 / 6 / 5 then error dialog
- [x] Radio (no video track) → `AudioOnlyOverlay`; no audio track → `AudioStatusOverlay.showNoAudio`
- [x] Tracks + CC via `TrackPickerOverlay.showCustom`; subtitle preference (off by default, preferred language) applied per stream
- [x] Aspect (`AspectRatioOverlay`), Stream Info HUD, slow-connection tip (same rules as v5.2.6), `WatchSessionLogger`
- [x] Network return re-opens; background stops the stream (no connection while off screen); audio focus; Wi-Fi lock;
      keep-screen-on only while playing; `ChannelListHolder` write-back
## M2 — Movies, series, catch-up
- [x] Resume; 5s checkpoints with Classic's guards (playing, length known, >5%, no collapse of a deep bookmark); save on pause
- [x] Seek coalescer (300ms) + repeat acceleration + `SeekFeedbackOverlay`; LEFT/RIGHT seek with the bar hidden; chapters; restart
- [x] Binge card at 20s left / 15s countdown → next episode (stop, then open: one connection); UP with bar hidden = next episode;
      Series Complete; Watch Next for movies (stop before opening the pick)
- [x] End: 100% save + completed + Up Next row; catch-up backs out, no history
- [x] 4K refusal via `VideoDecoderCapability` on the first video track
- [x] `StreamErrorProbe` (one range request AFTER VLC stopped) → Classic's messages; dialog: Retry / Play with Classic / Cancel
      (+ external player for VOD)
## M3 — Switch
- [x] `PlayerEnginePrefs` (force → guard → user → remote default/classic_hardware → VLC; phone + self-signed = Classic) + JVM test
- [x] `PlayerLauncher.create(...)` at all 22 call sites; `MainActivity` type checks know both players
- [x] Settings row "Player: VLC / Classic"; About carries the libVLC LGPL notice
- [x] `update.json` `player` block + one fail-open fetch per launch (`UpdateService.fetchManifest`, cached)
- [x] Local guard: 2 unclean deaths in a row on the VLC screen → Classic until next version (`VLC_ENGINE_GUARD`)
**Status 2026-11-27 21:45:** M1–M3 code written, builds (`compileDebugKotlin` + `assembleRelease`), JVM tests
22/22 (`PlayerEnginePrefsTest` 8, `StreamErrorProbeTest` 5, `VlcWatchdogTest` 8, `LanguageMatchTest` 1).
Boxes above = code in place, NOT device-verified. Release APK (versionCode still 119) installed on .82; the
first device test was stopped at the owner's request ("wait on test"). Note: `LiveFullBleedFragment.kt`
now holds both the unrelated earlier edit and the PlayerLauncher swap: stage it with `git add -p`.
## M4 — Device matrix + release (owner go-ahead needed for the release)
- [ ] Release build on .82 (only stick answering 2026-11-27): live / zap / movie / episode / catch-up / search → play /
      Favorites → play / Live TV → fullscreen → back / Home mid-play; Classic via the switch; `am crash` trips the guard
- [ ] Ooustick + .84 when they answer; mt8695 not available (covered by `classic_hardware`)
- [ ] v5.3.0 (120), customer changelog, both APKs, GitHub release, CLAUDE.md: only on the owner's word


# 2026-11-07 — v5.2.6 (versionCode 119): byte-capped VOD buffer, honest slow-tip, quieter crash log

Source: kiarawil's export `2026-11-07_21-36-kiarawil-DL-99A47A99` (AFTKRT mt8696, 1.6GB, 5.2.4), reported as
"buffering". Verified from the log: Live TV + Reasonable Doubt S1E2 (49 min) were perfect; S1E3 stopped being
served by the provider 3.5 min in (6 attempts, 184MB then 0KB/30s windows, live channels fine in between);
Inconceivable (2017) (1080p AVC + DTS-HD 6ch) took the Java heap 44MB → 219MB (15s) → 383/384MB (5 min),
121 GC cycles avg 1s / max 4.1s, dropped frames up to 27/s, audio underruns, seven 7–104ms BUFFERING flips,
the slow-connection tip fired ("rebuffers=3"), then ANR at 21:29:38 (pss 598MB). Ten LOW_MEMORY PROCESS_EXIT
rows in the crash log were all importance=400 (cached) = invisible background reclaim.

Mechanism (Media3 1.10.0 `DefaultLoadControl`, verified from the tagged source): with
`prioritizeTimeOverSizeThresholds(true)` loading ignores the byte target until `minBufferMs` (25s on HIGH),
then stops at `maxBufferMs` (60s) OR the DEFAULT target (~141MB = 2000+200 × 64KB segments). 141MB of
buffer + ~200MB baseline = the observed 315–336MB live set on a 384MB heap.

## Plan
- [x] `BufferConfigs`: VOD/SERIES on every tier get `setTargetBufferBytes(heapTargetBufferBytes())` =
      20% of `Runtime.maxMemory()` (floor 20MB, ceiling 128MB; 384MB heap → 76MB, 256MB → 51MB) and
      `setPrioritizeTimeOverSizeThresholds(false)` — the v5.2.2 low-memory pattern, device-verified then.
      LIVE unchanged. Hero trailer inherits (it uses `forContentType(VOD)`). JUnit for the cap maths.
- [x] `buildLoadControl()` logs `maxHeap=` and `vodTargetBytes=` on `BUFFER_CONFIG`.
- [x] Slow-connection tip: a rebuffer counts only after it has lasted 500ms (job cancelled by READY/ENDED);
      the tip is suppressed (`SLOW_CONNECTION_TIP_SUPPRESSED reason=heap`) when the heap is ≥90% used.
- [x] `SessionIntegrityTracker`: LOW_MEMORY exits persist to the crash log only at importance ≤ VISIBLE (200).
- [x] Bump 5.2.6 / 119, `update.json` (customer changelog), `assembleRelease`, device check on .84 (AFTKRT,
      same model as kiarawil) + .129 (Ooustick), commit, push, GitHub release with both APKs, CLAUDE.md.

## Review (2026-11-08)
- JVM: `BufferConfigsTest` 5/5, `SearchRankerTest` 7/7. `assembleRelease` clean (the `lintVitalAnalyzeRelease`
  ASM `NegativeArraySizeException` is the known non-fatal Compose-lint noise; BUILD SUCCESSFUL).
- .84 AFTKRT, Inconceivable (2017) = 1080p AVC + DTS-HD, 21.5 Mbps (Fire OS MediaCodecLogger):
  5.2.5 Dalvik HeapAlloc 153 → 230MB over 160s, still rising. 5.2.6: 101 → 127MB by 20s then flat to 160s
  (fresh process); 2nd run 128 → 130MB flat; 3rd run 146 → 174MB by 20s then flat to 180s, one fragment,
  PLAYING the whole time. One run switched to a 4K HEVC title at 119s with five non-adb remote presses in the
  input queue soon after — not reproduced, not attributed to code.
- .129 Ooustick (API 29, low-memory 20MB cap unchanged): same title, HeapAlloc 37 → 65MB over 90s, one
  rebuffer at 45–60s, same pid, no crash.
- Not device-verified: 500ms rebuffer gate, heap suppression of the tip, LOW_MEMORY importance filter.


# 2026-11-04 triage — 4 customer exports (Oouchie247, stefanig, qwen2384, ckp912) — built + device-checked, NOT released

## What the logs show (verified from the exports)
- **Oouchie247** (AFTKRT .742f, 5.2.4): two "crashes" = ANRs, both with the Java heap FULL
  (`Heap: 0% free, 384MB/384MB` at 19:48 on MoviesSpotlight, `328MB/328MB; 8,047,557 objects` at 23:28 on
  VodFragment). GC marking up to 17.7s. Also 6 LOW_MEMORY kills since 10-30 (pss up to 524MB).
  `ADULT_GUARD items vod=` 69,280 (19:45) → **125,768** (23:28), 2 adult VOD categories.
  The 19:48 ANR came ~25s after leaving "18+: 4K CFNM" (AVC 3840x2160 on HW, played fine).
- **stefanig** (AFTSS mt8695, 900MB, 5.2.4) "buffering": `ADULT_GUARD vod=` 66,754 → 85,221 → 87,274 → 89,234
  in one hour. Heap `used=208MB total=208MB free=0MB` 4s after the 89k resolve, as Ted Lasso S2E4 started.
  Ted Lasso (mkv, AVC 1080p + DTS-HD 6ch, 43 subtitle tracks, lowMem=true) stalls every attempt ~2s in with
  `buffered≈200ms` STATIC for 30s, then the socket idles (`loaded=0KB` ×3) and dies `SocketTimeoutException`.
  Her live channels the same evening refilled in ~1s at 10–21 Mbps.
- **qwen2384** (AFTDCT31, **still on 5.1.1**): adult only 694 titles (different bouquet). "Badland Rising (2026)"
  (168423.mkv) fails `No valid varint length mask found` at the same spot (~1h37m in) on two separate days →
  damaged file at that point; retries re-hit it. 12 UNCLEAN_SHUTDOWNs on Search/Settings/Home (API 28 = no
  exit reason available). Long binges otherwise play fine.
- **ckp912** (AFTKRT, 5.2.4): from 21:21 every live channel gets `state=ENDED` (server closed the stream
  cleanly, no error) every ~15–35s, app reconnects in ~1–2s. 1 Gbps wifi. App holds ONE stream (full-bleed
  preview is released before fullscreen — checked `goFullscreen()`). Earlier that night CNN ran 18 min clean.
  The slow-connection tip fired and told them to restart their router — wrong advice for this pattern.

## Root cause (main one) — the adult catalogue exploded tonight and the app holds all of it
NOT verified against the panel (portal DB access was denied) — inferred from the app's own counts.
1. `AdultContentGuard.resolve()` downloads every adult category's full `VodStream` list (125k objects,
   transient), keeps a boxed `Set<Int>`, and **persists 125k ids as a SharedPreferences StringSet** — held
   in memory forever by SharedPreferencesImpl, re-written as XML every 15 min, `apply()` is waited on by
   the main thread at onPause/onStop (QueuedWork).
2. `CatalogCache.vod()` (Home, Spotlight, Movies, Search, recommendations) is the bulk `get_vod_streams` —
   which (inferred) now also carries the adult titles: ~30k normal → up to ~155k objects.
3. Opening the adult category: 60k+ `VodStream` → 60k+ `PosterItem` built ON THE MAIN THREAD (twice:
   movies + watchProgressMap emissions), plus a Room `IN (...)` with 60k params (fails silently).

## Fix plan
- [x] 1. AdultContentGuard: derive adult ids from the bulk list already in memory (no second download);
      hold them as a sorted `IntArray`; persist to a small binary file in filesDir, not SharedPreferences;
      one-time delete of the old huge prefs keys.
- [x] 2. CatalogCache: drop adult-category items while parsing (streaming Gson read of `get_vod_streams`,
      skipping rows whose category is adult) so they are never materialized. Adult titles stay reachable
      only through their own category (same rule as today).
- [x] 3. Movies/Series category grid: build PosterItems off the main thread; chunk the watch-progress
      query (≤900 ids) and only for what's visible; cap a giant category (e.g. first 3,000 + "use Search")
      — owner decision.
- [x] 4. stefanig: confirm whether the 20MB low-memory byte cap deadlocks on this file (cap full while
      buffered stays 0.2s → loading stops, `prioritizeTimeOverSizeThresholds=false`). Repro on a 1GB box
      (Ooustick) with Ted Lasso S2E4 (id 1224083). If confirmed: let loading continue below minBuffer
      even when the byte cap is hit.
- [x] 5. Slow-connection tip: don't count `LIVE_STREAM_ENDED` reconnects as rebuffers (ckp912).
- [ ] 6. (optional) MKV varint error mid-file: skip ~10s past the bad spot instead of retrying the same byte.
- [x] Verify: install on .82/.84 (release build), open the adult 4K category, Home, Movies; `dumpsys meminfo`
      before/after; no ANR in `dumpsys dropbox`. Ooustick walk for #3/#4.

## Review (2026-11-05, release builds on .82 AFTKRT + .129 Ooustick)
**What changed**
- `data/remote/VodListReader.kt` (new): streams `get_vod_streams` item by item (Gson JsonReader, Retrofit
  `@Streaming` `getVodStreamsRaw`); `Slimmer` shares one copy of repeated values (type, category, ext,
  rating, added) and drops num/custom_sid/direct_source (read nowhere for movies).
- `CatalogCache`: the bulk movie list is streamed + slimmed and adult-category rows are never kept;
  their ids go to a sorted IntArray (`vodAdult()`). Behaviour change: app-wide Search, Home, Spotlight and
  the Movies "By decade"/"Recently Added" no longer contain adult titles; adult categories now sit in
  "More services" without a count (their titles aren't in the index). Still browsable in their category.
- `AdultContentGuard`: sorted IntArrays + binary file `filesDir/adult_content_guard.bin` (temp+rename);
  movie ids come from `CatalogCache.vodAdult()` (no second download); old prefs XML deleted unopened.
- `FavoriteRemapper` / `WatchHistoryPruner` take the adult ids as `alsoLive`, so adult favorites/history
  are not treated as deleted now that the catalogue leaves them out.
- Movies grid (`VodFragment`): shows the first 3,000; note "Showing the first 3,000 of N titles. Select
  the search icon…" in the hint line (also on phone layouts when capped); the header search filters the
  whole category. Watch progress only for the shown titles; `getProgressForIds` chunked at 900.
  Per-category list in `VodViewModel` streamed + slimmed.
- Series grid (`SeriesFragment`): same 3,000 cap + note ("Recently Added" = 34,533 series). Verified on .82:
  note shown, grid scrolls, Dalvik alloc ~86 MB.
- `VodDetailViewModel` "More like this": streamed, keeps the best 20 (was: whole category in memory).
- `VodCastBackfillWorker`: uses the shared catalogue (was a full 165k download every 15 min).
- `RecommendationEngine`: never fetches an adult category.
- Slow-connection tip ignores the reconnect after a live `STATE_ENDED` (5s grace).

**Measured**
- .82, adult "18+ | 4K Nutflix" (65,218 titles): opens, note shown, grid scrolls, detail page + More like
  this (20) fill. Dalvik alloc 127–135 MB before slimming → 90–100 MB after. Header search "Angels"
  filters all 65k, note gives way to the normal hint. Home: 0 adult titles on screen.
- Home cold start alloc: .82 153 → ~99–109 MB; .129 115 → ~80 MB (single samples, no forced GC).
- `dumpsys dropbox`: no ooustream ANR/crash on either stick during the session.
- stefanig repro on .129 (same low-memory 20 MB byte cap): Ted Lasso S2E4 "SD" copy is really 1080p AVC +
  DTS-HD 6ch at ~28 Mbps (position vs bytes). Ooustick pulled ~25 Mbps and played with short rebuffers —
  NO deadlock. Her log: ~2 Mbps delivered → the file can't play on her connection. Cause #4 rejected,
  no BufferConfigs change.
- The provider re-imported everything: Movies "Recently Added" = 135,578 non-adult titles (was ~29k in
  October); Series "Recently Added" 34,533; categories are now genres + 4K + language + 2 services.

**NOT verified**
- The guard's binary file and the old prefs delete (release build: no `run-as`).
- An AFTSS (stefanig's model) and .84; phone.
- The slow-tip change on a real server-closed live stream (needs ckp912's pattern).
- Item 6 (MKV varint skip) not done.
- Finding, not changed: the "SD" quality badge is shown for a 1080p remux.

## Customer replies (no app change needed)
- qwen2384: update to 5.2.4 (Settings → Check for updates). Badland Rising is damaged ~1h37m in — report
  to the provider.
- ckp912: ask whether another device uses the same login; check active connections for the line on the panel.

# v5.2.4 (versionCode 117) — favorites after the id change, 4K trial out, remote-friendly Favorites, Live TV categories — 2026-10-29

Why: the 2026-10-29 reports (cysnell, cameron20, keithahg, forevery, allinone) and the provider's
series-id re-key that day. Plan: `~/.claude/plans/snug-tickling-star.md`. Released 2026-11-01 on the owner's go-ahead ("ship 5.2.4").

- [x] 1. `data/repository/FavoriteRemapper.kt` — re-match dead vod/series favorites by unique exact normalized
      name; called from the two HomeViewModel prune launches; `FAVORITES_REMAP`; pure `matchByName` JVM-tested
- [x] 2. `WatchHistoryPruner` — skip the delete when >=3 AND >=50% of history ids vanish (`WATCH_HISTORY_PRUNE_SKIPPED`)
- [x] 3. Remove the v5.2.3 4K hardware-first trial (2 files deleted, APF restored to f0a9ba4, ~60 refs out of the
      playback fragment); keep the v5.2.2 refusal + the "title Mbps" readout
- [x] 4. Favorites with a remote: edit-mode OK removes; info-card Favorites button removes on the Favorites screen;
      ContentInfoHelper dismisses the card after a favorite toggle; Series/Movies Favorites list refreshes on toggle
- [x] 5. SessionIntegrityTracker: version change → `APP_UPDATED` (diagnostic only, not the crash log);
      PACKAGE_STATE_CHANGE / PACKAGE_UPDATED reason names
- [x] 6. `common/DisplayHdr.kt` — TV HDR/DV types in the export header + DEVICE_TIER; DolbyVisionBaseLayer delegates
- [x] 7. Fresh player screen after a failed same-player retry on a video decoder error (VOD/SERIES only, max 2)
- [x] 8. Live TV (TV, full-bleed): LEFT/RIGHT on a channel steps category; skips empty ones; chip row follows;
      menu only from Favorites
- [x] 9. Settings → Clear Cache clears only caches (content, catalog, EPG, both Coil loaders); keeps favorites,
      history, parental settings
- [x] 10. Slow-connection tip in the player (`SlowConnectionTipOverlay`, owner's three support steps)
- [x] 11. SessionIntegrityTracker consumes the open-session marker in `install()` (one death = one entry)
- [x] 12. Favorites Undo bar keeps focus while UNDO is focused; Live TV category-step focus fixes
- [x] 13. Radio channels (2026-10-30, "Radio: 70s on 7" on .84): frame watchdog stands down when there's no
      picture (no video track, or Audio only mode); audio-only screen shown for audio-only channels, placed
      directly above the video; the 5 player overlays cancel only their own fade timer (they wiped the whole
      window's queue, which left the slow-connection card stuck on screen)
      Verified on .84 (release build, 10:30-10:33): 70s on 7 played 67s with no flush, buffering or rebuild
      (old build: flush at 9s, give-up at ~35s); radio screen shows the channel name and follows zaps (90s on 9);
      `dumpsys activity top` shows it directly above the video, under the backdrop, zap list, banner and controls;
      a video channel zapped through still drew its first frame in 1.5s. NOT verified: the stuck-card fix
      (no repro attempted), the watchdog's normal ladder on a frozen video channel, Ooustick.
      MultiView (owner OK 2026-10-30): `MultiViewStallDetector` had the same null-as-0 frame rule, so a radio
      slot read FROZEN and got reset (8s on the audio slot, 4s elsewhere). Now: no video track = frame check
      stands down; `onNoVideoTrack` (from onTracksChanged, or at attach when tracks are already known) clears
      the slot's spinner/mask and keeps the channel logo up (`MultiViewSlotView.showAudioOnly`). Before this a
      radio tile's mask was only ever cleared by the bogus reset. A swap now re-points the detector to the new
      slot numbers (it judged health and cleared masks on the wrong tile); `clearChannel()` drops the mask/logo.
      Built 10:50. NOT device-tested yet: .84 was in use. Still open (pre-existing): after a swap the manager's
      own onPlayerError listener still reports the OLD slot number, so an error can reset the other tile.
- [x] Release bookkeeping: versionCode 117 / 5.2.4, update.json, CLAUDE.md
- [x] Verify: assembleRelease, static greps, JVM matchByName, device walk if a stick answers

## Review (2026-11-01, released as v5.2.4 / 117)
All 13 items are built and shipped; "[x]" means built, not device-verified. What was actually checked:
- **Build:** assembleRelease clean for both ABIs (versionCode 117 / 5.2.4 read back from each APK).
- **JVM:** the real `FavoriteNameMatch` matcher, 17/17 (exact, case/punctuation, 4K vs HD, duplicates, dedupe).
- **Static:** no `HardwareFirst4k|HardwareTrialJudge|Hardware4kTrial|HW_4K` left; `AudioPipelineFactory`
  identical to `f0a9ba4`.
- **.84 (AFTKRT, release builds, 2026-10-30):** install over 5.2.3 while on screen → signed in, About
  "v5.2.4", no crash-log entry for the install; Favorites edit mode → OK removed the focused card, focus
  stayed in the grid; Live TV RIGHT ×7 with the chip row following (before the park change); radio
  (70s on 7) 67s with no flush/rebuild, audio-only screen followed zaps, a video channel drew its first
  frame in 1.5s.
- **NOT verified:** LEFT / LEFT-LEFT menu gate on the final build; Undo with the remote; Clear Cache keeping
  data; the slow tip on screen; the fresh restart (needs the Realtek decoder failure); the trial removal on
  an mt8695 stick; remapper + pruner guard against real dead ids; "Display HDR" line; MultiView with a
  radio slot; a VOD/episode on the final build; Ooustick (.222/.129 not answering); phone.
- **Owner to-do on .84:** the walk removed two of the stick's live-channel favorites, "GA | Atlanta | NBC
  WXIA" and "US: ESPN FHD" (screenshots before/after); re-add them.
- **Still open (pre-existing):** after a MultiView swap the manager's onPlayerError reports the OLD slot
  number.


# Hardware-first 4K on mt8695 + title bitrate readout — 2026-10-29

Why: shanewi (AFTSS, mt8695, 5.2.2) gets the 4K refusal on Marshals S2E2 (`hvc1.1.6.L150.90`,
3840x1920). The stick's HEVC decoder only DECLARES 1080p, so Media3 marks the track EXCEEDS and the
FFmpeg software renderer wins (~2fps → LMK). IPTV Smarters ignores declared limits and configures
the hardware decoder. Whether this chip can really do 4K is NOT verified — so the app tries and watches.

- [x] `common/HardwareFirst4k.kt` — one predicate shared by the renderer and the fragment
      (mt8695 only, video/hevc only, above 1080p, no MediaCodec decoder declares the size, a hardware
      HEVC decoder exists, < 2 failed trials on this app version; a process death mid-trial = 1 failure)
      + `HardwareFirst4kVideoRenderer` (reports HANDLED + offers hardware decoders only for that case)
- [x] `AudioPipelineFactory` — opt-in `hardwareFirst4k` on createRenderersFactory /
      createMtkAwareRenderersFactory / createFfmpegPreferredRenderersFactory; swaps the stock MediaCodec
      video renderer only on mt8695. Software-video, FFmpeg-video, preview, MultiView, hero: unchanged.
- [x] `player/HardwareTrialJudge.kt` — pure verdict logic (JVM-testable): no first frame after 5s of
      data-ready time → fail; 3 windows of 1.5s below max(12, 0.75×fps) → fail; 6 good windows → pass.
      Starvation, pauses, seeks and a frozen clock are not held against the decoder.
- [x] Fragment: trial instead of refusal when the decision is TRIAL; frame watchdog stands down while
      it runs; a video-renderer error during the trial = fail; fail → the same v5.2.2 refusal message.
      Both player builds that can run 4K on mt8695 opt in (initial + FFmpeg-preferred audio rebuild).
- [x] Stats overlay: "title X Mbps" = bytes per second of media loaded, next to "net".
- [x] JVM-run the judge; compileReleaseKotlin; assembleRelease; install on .84 (no 4K regression,
      readout works). Do NOT release without asking.

## Review (2026-10-29, .84 AFTKRT mt8696, release build installed over 5.2.2 — NOT committed)
- Build: `assembleRelease` clean, both ABIs. `HardwareTrialJudge` JVM run: 19/19 scenarios as expected.
- .84 regression (the trial can't fire on mt8696): "4K: Five Nights at Freddy's" (`dvhe.08.06`
  3840x2160, TrueHD 7.1) on `OMX.MTK.VIDEO.DECODER.HEVC`; "Stomp the Yard" (`avc1.640029`, DTS-HD 5.1)
  on `OMX.MTK.VIDEO.DECODER.AVC`; audio PCM 2ch both (`AUDIOINFO format: 2`). Dropbox: no new
  ANR/crash (only ooustream entry is a 5.2.0 ANR from 10-27; retention back to 10-26).
- Title readout, checked against Fire OS's own `MediaCodecLogger ... bitrateInKbps` (video only):
  FNAF title 92.6 / 95.6 Mbps vs decoder 90.8-95.3 Mbps; Stomp the Yard title 32.9 / 33.9 Mbps vs
  decoder 28.5-31.2 Mbps (+ DTS-HD audio). Reading is there on the first open (window starts at READY).
- Finding: FNAF 4K is a ~95 Mbps remux. Net read 58-110 Mbps, buffer stayed under 7s, and the decoder
  logged two starvation gaps (6.5s, 8.0s) in the first ~50s. That is the .84 "buffer keeps dropping":
  the title needs more than the connection sustains. Stomp the Yard (33 Mbps) built a 30s buffer.
- Added after the first device pass: during a gapless binge, once the episode is fully loaded the next
  one's bytes no longer count against it (`hasNextMediaItem` + buffered >= duration).
- NOT verified: the trial on a 1080p mt8695 stick (none here); whether that hardware decodes
  3840x1920; IPTV Smarters on AFTSS; DV P7 4K stays refused; the judge counts frames, not picture
  correctness. Side effect: FNAF and Stomp the Yard resume points on .84 moved ~1 min.
- Provider ticket **#1626** opened 2026-10-29 (panel API, read back byte-identical): Marshals S2E2
  (episode 390204) / S1E1 / S2E3 are 4K; asks them to move 4K copies into their existing 4K section,
  put 1080p (H.264 or 8-bit HEVC) in the regular series listings, and send a list of 4K-only series.
  No customer names. Not included: the ~95 Mbps 4K-movie buffering (server-side limit unverified).
  - Provider replied 2026-10-29 19:20 UTC (28 min later): "hello, 1080p versions will be added".
    No date, no list of 4K-only series, nothing on moving the 4K copies. Status `answered`, still open.
  - Follow-up sent 2026-10-29 21:20 UTC (message 4580, read back exact): "Thanks! We have customers who
    can't watch their shows right now. Roughly when will the 1080p versions be up?" Dropped the 4K-list ask
    (owner: we have the 4K category list). Gap: that list won't show 4K episodes inside regular series.
- **Released as v5.2.3 (versionCode 116), 2026-10-29**, at the owner's "lets release update": full OTA
  (update.json), both ABIs on GitHub release v5.2.3. Field check needed on an AFTSS/AFTSSS: a debug export
  should show `HW_4K_TRIAL` then `HW_4K_TRIAL_PASSED` or `HW_4K_TRIAL_FAILED reason=...`.

# Trial (branch try/kotlin-2.2): Movies direction B in Compose for TV — 2026-10-19

Design: canvas https://claude.ai/artifact/KrpBfRTj1LbBvsN3vBhGox, board "B — Spotlight + Rows".
Scope: a test screen on the trial branch only. NOT for main until reviewed on .82 + an Ooustick.

- [x] Compose + tv-material + coil-compose deps, Kotlin compose compiler plugin
- [x] `vod/spotlight/MoviesSpotlightViewModel` — rows from data the panel really has:
      Recently Added (14-day window), Top rated 2020s, top services by size, decades.
      Same parental + adult exclusion as VodViewModel.visibleCatalog().
- [x] `vod/spotlight/MoviesSpotlightFragment` + `MoviesSpotlightScreen` (ComposeView)
      hero follows the focused card (debounced get_vod_info for backdrop/plot/genre/runtime)
      Play → same resume flow as VodDetailFragment; More Info → VodDetailFragment; card OK → detail
- [x] Route sidebar "vod" + Home Movies card to it (trial branch only); keep sidebar double-LEFT
- [x] Build release, install on .82, walk: D-pad through rows, hero updates, Play, Back focus,
      sidebar, memory (dumpsys meminfo) vs old VodFragment
- [x] Review section

## Review (2026-10-19, .82 AFTKRT, release build)
- Works on device: hero follows focus (plot/runtime/backdrop from get_vod_info after a 450ms dwell),
  rows pin under the hero, OK → detail, Play → resume flow, Back → same card, "See all ›" at the end
  of every row → full Leanback grid on that category (2020s verified), "All Movies" button, left
  rail (design B) navigates (Settings verified). Old double-LEFT sidebar disabled on this screen.
- Accent is cyan #00D4FF (user choice). Detail page is still the gold one.
- PSS on this screen: ~172 MB (budget says browsing <150 MB). Not compared against VodFragment yet.
- Lint: Compose BOM 2026.06.01 pulls a lifecycle lint jar that crashes AGP 8.7.3 lint
  (`NullSafeMutableLiveData`) — disabled that one check on this branch. Needs an AGP bump before main.
- Trial-only: `ooustream://movies` deep link (adb couldn't trigger the double-LEFT sidebar).
- Not done: LEFT into the rail lands on the nearest icon, not Movies; "Top Rated" drops flat 10.0
  ratings on the ASSUMPTION they are panel defaults (unverified); no Ooustick / phone test.

# Catalog "Browse by" release — plan (2026-10-09)

Source: `tasks/catalog-layout-options-2026-10-09.md` (items 1–3 = this release; 4–5 follow-up).

## Scope
- [x] 1. `tmdb_id` alternate name on `VodStream` + `Series` (panel sends `tmdb_id`; app read `tmdb` → always null).
      Feed a known series TMDB id into `EpisodeNameResolver` (skip the name search when we have it).
- [x] 2. `CatalogCache` — ONE in-memory copy of the bulk movie / series lists (10-min TTL, single-flight,
      cleared on expiry + on "Update Playlist"). Today every full-list consumer (Home hero/trending, BYW rows,
      Movies "Recently Added", Series "Recently Added") re-downloads 10 MB / 6.5 MB.
- [x] 3. `CatalogBrowse` — index builder: series genres (≥5 titles), decades (movies from `(YYYY)` in the
      title, series from `releaseDate`; "Classics" fold before 1970 / 1990), per-category counts, recent count.
- [x] 4. Sidebar groups in `CategoryListAdapter` / `CategoryItem`: HEADER rows (non-focusable), GROUP rows
      (▸/▾ toggle), indented children. Fold services with < 50 titles under "More services". Rename
      "Unlabeled Movies/Series" → "All Other Movies/Series" and move to the end of the main list. Counts on
      every service row.
- [x] 5. Movies + Series ViewModels: browse index flow, expanded-group state, virtual-category selection
      (genre / decade / classics) filtered through parental blocks AND adult exclusion (adult titles only
      ever appear inside their own category).
- [x] 6. "Recently Added" → true 14-day window on `added` / `last_modified`; row hides when the window is
      empty (unless it is the selected row).
- [x] 7. Home + RecommendationEngine read the bulk lists from `CatalogCache` (no behavior change, fewer downloads).
- [x] 8. Build (`compileDebugKotlin` + `assembleRelease`), device-walk Movies + Series sidebars on .82:
      groups expand/collapse by D-pad, focus stays sane, genre/decade grids populate, adult titles absent from
      every virtual category, Recently Added shows the 2026-10-07 drop.
- [x] 9. CLAUDE.md + release notes; version bump 5.1.0 (111); `update.json`; GitHub release.

## Decisions
- Recently Added window = **14 days** (plan said 7; with the catalog's lumpy drops a 7-day row would blink
  in and out weekly). Label stays "Recently Added".
- Virtual categories exclude adult content by category NAME (always available from the loaded category
  list) plus `AdultContentGuard` ids when they are known — no network wait, no unprotected window.
- Groups default collapsed; a group auto-expands when its child is the selected category (back-nav restore).
- Sidebar search (header search) flattens the list: no headers/groups while a filter is typed.
- NOT in this release: movie genre rows (needs the widened `get_vod_info` cache — item C), season art.

## Review (2026-10-09)
Built + device-walked on .82 (AFTKRT, release build) via uiautomator-driven D-pad scripts: Movies and
Series sidebars render the BROWSE BY / SERVICES blocks, groups expand/collapse, decade + genre grids
populate (1990s newest-first; Crime by rating), Recently Added = the 2026-10-07 drop, no adult titles
in view, "All Other Movies 5897", "More services (8)" (8, not the 16 estimated — the <50 floor folds
fewer than the <100 count in the survey). Zero FATAL/ANR in logcat across the walks.
Not verified: name-based adult exclusion (stick has parental ON), Ooustick, phone, the TMDB-id
episode-name path (needs a series open while the bulk list is cached).
Found while verifying: the `ooustream://vod` deep link does not open the Movies screen (it needs an
id); Home's genre rows are service rows on this panel. Neither changed.

## Home Hub (design 3, cyan) — trial, 2026-10-20
- [x] `home/hub/HomeHubFragment` + `HomeHubScreen` (Compose), shares `HomeViewModel`; `navigateToHome` opens it
- [x] Header (greeting, search, settings, clock), featured hero, "Pick up where you left off" panel, 6 section tiles
- [x] All old Home rows: Continue Watching, For You — Live Now, For You / Because You Watched, Top 10,
      Pick Up & New, Trending Now, Trending Series, genre rows (For You moved under CW at user's request)
- [x] Hold-OK on Pick Up & New → "Remove from list" (NEW card: clears flag; watched card: `dismissed=1`,
      `getCompletedContent` now filters `dismissed = 0` — query only, no migration)
- [x] Double-LEFT menu only from the hero Play button (Compose is one View, focusSearch can't see edges)
- [x] Dedupe 4K/HD copies in Trending/Top 10/genre rows (`CatalogBrowse.sameTitleKey`, also used by Movies)
- [x] Rows edge-to-edge so a focused poster isn't clipped; cold start focuses Play at top
- [x] `ooustream://oldhome` trial deep link to compare with the Leanback Home
- Verified on .82 (release build): every row renders; remove flow (Turtles removed from Pick Up, focus moved
  to next card); menu gate; For You/BYW are empty on this account in the OLD Home too (checked)
- NOT verified: Back focus restore from detail/player on the Hub; Ooustick; phone; PSS
- Next: Series 1 (Spotlight + Rows) and Live TV 2 (Full-Bleed), cyan

## Live TV Full-Bleed (cyan) — trial, 2026-10-20
`livetv/bleed/LiveFullBleed{Fragment,Screen}.kt`; TV routes "live" here, phones keep `LiveTvFragment`
(`ooustream://oldlive` opens the old screen for comparison).
- [x] Focused channel plays behind the screen with sound after a 700ms rest (one player, stream swapped;
      FFmpeg-preferred audio). Verified .82: tunes in 0.4–1.2s; fast presses tune only the last channel.
- [x] Chips (Favorites / Recent / categories), list with rule-based "on now" (italic) or real EPG,
      bottom line: channel · times · title · progress · Next.
- [x] OK = full screen (background stream released first); Back lands on the channel the player ended on.
- [x] Hold OK = favourite toggle (verified add + remove on LA 1, net unchanged).
- [x] Dead stream → "This channel isn't playing right now" (INTL 4K UHD: 6 provider 404s); next channel recovers.
- [x] Double-LEFT menu only from the channel list (`SidebarGate`, also used by Home Hub).
- [ ] Not checked: Ooustick, low-memory stick (no background video by design), PSS while playing.
- Seen, not fixed: a dark strip on NFL Network's right edge (ESPN 2 fills) — looks like the stream.
- Detail-page season list overlaps "Start over" on All American (8 seasons) — check before Series.


## Search ranking — "Scream (1996)" never showed (2026-11-07)
Found via the portal's title requests: Cyrus Snell asked for "Scream 1996" (also Doctor Who 2005, Warehouse 13).
Reproduced against the live list with the owner line and the app's exact filter: "scream" → 147 non-adult
matches in `added`-ascending order, "Scream (1996)" at #122, row shows 60. "scream 1996" → 0 (parentheses).
- [x] `search/SearchRanker.kt` — normalise, parse a trailing year, tier score, tie-breaks (year, plain copy,
      release year, added); ASCII fast path + first-token pre-filter.
- [x] `ContentRepository.search` ranks live / vod / series through it; cast-only matches still last.
- [x] JUnit 4 added to the build; `SearchRankerTest` 7 cases pass (`:app:testDebugUnitTest`).
- [x] `:app:assembleDebug` clean (both ABIs). Timing at 135k synthetic titles: 17 ms vs 7 ms old.
- [ ] Device check on .82 / .129: type "scream", "scream 1996", "jay z", "doctor who 2005".
- [x] Released v5.2.5 (118) 2026-11-07 — commit bc20f68, GitHub release v5.2.5 (arm64 18.4 MB, arm32 17.0 MB), `update.json`
      live. The 2026-11-05 adult-guard / streamed-list work shipped in the same build.

## 2026-11-09 — shanewi export (`2026-11-09_08-14-shanewi-DL-60A6DE61`, AFTSS mt8695, 900MB, 256MB heap, 5.2.4)
- Same fault as kiarawil, on the Lite stick: `ADULT_GUARD items vod=125999`; Java heap `255MB/255MB free=0`
  3s after a plain 1080p AVC + AAC movie started and for the whole play; fps 1.2–8, 2,842 frames dropped in
  3.5 min, 34 audio underruns, 40+ BUFFERING flips of 6–66ms with 6–20s buffered (GC thrash, not network);
  20s initial load; the slow tip fired at the 10s wait (customer photographed it). Live TV: FOX 5 33 min + FX
  20 min at 60 fps, 0 drops. Three UNCLEAN_SHUTDOWNs that morning (MoviesSpotlight 2200s, VodFragment 170s +
  450s, the last ~60s after leaving the player with the heap full) + six on 11-05 right after installing
  5.2.4. API 28 → no exit reason; no Java stack → ANR or LMK (ANR inferred, matches Oouchie247's 11-04 traces).
- Told the customer (email from oouchie@ooustream.com): not the internet, update to 5.2.6, send a log after a
  movie. Then a transactional notice to all 438 Active customers (portal script
  `send-app-update-5.2.6-notice-2026-11-09-email.mjs`) because no per-customer app version exists anywhere.
- [ ] shanewi's next export = the FIRST measurement of 5.2.5/5.2.6 on an AFTSS (256MB heap). Look for
      `BUFFER_CONFIG maxHeap=` and `SYSTEM/MEMORY` during a movie; the 5.2.5 catalogue numbers were only
      measured on .82 (384MB heap) and .129.
- [ ] Open question: the app has no version telemetry. The stream UA carries the version but only the
      provider sees it. A `last_app_version` ping from the app to the portal would let the next notice be
      targeted instead of fleet-wide.

## 2026-11-11 — four customer exports (twhy5277, hezu3201, homebea, shanewi)
- **homebea** (`2026-11-10_21-07-homebea-DL-644DC227`, AFTSS mt8695, 5.2.4) — REAL APP BUG, not fixed in 5.2.6:
  NBA event channels are 1080p HEVC Main 8-bit (`hvc1.1.6.L123.B0`, AAC). The main player's
  `AudioPipelineFactory.createMtkAwareRenderersFactory` ranks `OMX.MTK.VIDEO.DECODER.HEVC` LAST on mt8695/mt8167,
  so every HEVC stream lands on `OMX.google.hevc.decoder` (software, logged as `hw=true` — the label is wrong):
  fps 0–7, ~50 dropped/s, sustained. After 5 buffer storms the FFmpeg-preferred rebuild (no custom selector) picked
  `OMX.MTK.VIDEO.DECODER.HEVC` on the same stick: `dropped=0`, one `fps=60.0` sample (the fps=0.0 samples right after
  each re-tune are the counter-reset clamp). One stick, one title class — the deprioritisation dates from the
  pre-v3.7 Main 10 black-screen era. Candidate fix: on mt8695 keep OMX.MTK first for 8-bit HEVC (profile 1) and
  rely on the frame watchdog for a frozen first frame; needs an AFTSS to verify (none on the LAN).
  Also in that log: Java heap 198/198MB free=0 during the game then UNCLEAN_SHUTDOWN at ~20:49 (5.2.4 catalogue,
  fixed in 5.2.5/5.2.6); NBA 03 = provider 404; NBA 01 hit `LIVE_STREAM_ENDED` every 1–30s (cause not determined);
  after a stick reboot at ~20:57 the API and US: MSG timed out for ~4 min (cause not determined).
- **hezu3201** (AFTSS, already on 5.2.6): no deaths since updating; 3 in-player UNCLEAN_SHUTDOWNs 11-05/06 on 5.2.4.
  Emailed us 11-10: "24/7 Gangland and 24/7 Halloween don't work". Verified 11-11 on the owner line: all 10
  "UK◈ Halloween Movie N" (2071127–2071136, cat "24/7 Halloween 🎃") return 404 = provider switched off, still listed;
  Gangland 1541359 / 110233 / 376635 / 376636 all serve video/mp2t. His log has no STREAM/START.
- **twhy5277** (AFTKA mt8696, 5.2.4): log holds only NETWORK/CAPABILITIES lines (long-lived process, nothing played in
  the retained files); crash entries are June–Oct on old versions. Nothing to diagnose.
- **shanewi** `2026-11-09_08-14` = the export already triaged + answered on 11-09 (above). Not re-emailed.
- Emailed 2026-11-11 from Outlook (oouchie@ooustream.com) at the owner's go-ahead: twhy5277, hezu3201 (threaded reply), homebea. Charles was told "looking into a fix" for the HEVC choppiness — owes a follow-up.

## mt8695 HEVC on hardware (2026-11-27, kiarawil AFTSS export `2026-11-27_22-04-kiarawil-DL-6424B980`)
- Symptom: NBA FHD channels (1080p HEVC `hvc1.1.6.L123`, 8-bit Main) dropped 50-55 frames/s on
  `OMX.google.hevc.decoder`; AVC channels fine on `OMX.MTK.VIDEO.DECODER.AVC`. Owner watching the same
  channel on another stick: no issue.
- Cause: `createMtkAwareRenderersFactory` put OMX.MTK HEVC last on mt8695. History: v3.3.5 (AVC evidence) →
  v3.3.8 kept HEVC on a guess → v3.7.9 proved mt8695 HW HEVC works (10-bit, .91). 10-bit already reached
  hardware (Google can't do profile 2); only 8-bit went to software.
- [x] mt8695 removed from the reorder (mt8167 kept). DECODER_INIT no longer labels OMX.google/ffmpeg `hw=true`.
- [x] Compiles, unit tests pass.
- [ ] NOT verified on an mt8695 stick (none on the LAN). Proof = kiarawil (or any AFTSS) on Lakers/Spurs FHD:
      expect `DECODER_INIT decoder=OMX.MTK.VIDEO.DECODER.HEVC, hw=true` and no FRAMES_DROPPED storm.
- [ ] Ship decision (owner): this sits on feat/vlc-engine; a 5.2.7 hotfix from main would reach her sooner.

## v5.3.0 device check on .82 (2026-11-28, release build versionCode 120)
- [x] VOD in VLC by default; 20-minute jump plays straight through (yesterday's hang fixed by the 10s seek rule)
- [x] Settings → Player → Classic → title opens in Classic (`ENGINE_PICK engine=CLASSIC reason=user`); back to VLC
- [x] Crash guard: 2× `am crash` on the VLC screen → `reason=crash_guard`; Settings explains; picking VLC lifts it
- [x] Live TV returns on the last zapped channel (ESPN 2 → NFL → SEC, back on SEC Network)
- [x] Radio: audio-only screen, audio buffers rising, 40s, no stall/retry
- [x] Catch-up (DAZN 1, first picture 0.9s)
- [x] Binge: card at 20s (owner saw it), countdown, NEXT_EPISODE MobLand S2E4 → S2E5
- [ ] Error dialog / "Play with Classic player", Watch Next after a movie, 4K refusal, slow tip, Ooustick, mt8695
- Pre-existing (deep-link only): cold-start `ooustream://` link → BACK lands on the dead intro; `vod/<id>` saves
  "Movie <id>" as the title (a Continue Watching card "Movie 171339" now exists on this account from the test).
