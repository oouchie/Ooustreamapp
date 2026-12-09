# Bug sweep: Ooustream v5.3.2 (main @ 94ba72e), 2026-12-06

Nine read-only reviewers read the app area by area. Nothing was run on a device and nothing was fixed.
Paths are under `app/src/main/java/com/ooustream/iptv/`.

**Status words**
- **Verified in code**: I re-read the lines myself after the reviewer and the code does what the entry says.
- **Reviewer only**: one reviewer reported it; I have not re-read it.
- Every entry also says what is still unproven (usually: the trigger on a real stick).

**Severity**: S1 = crash, lock-out, data loss or parental/adult exposure with a plain trigger. S2 = a feature
broken or a serious risk with a narrower trigger. S3 = wrong behaviour a customer can work around. S4 = cosmetic.
Severities are mine after verification, so some differ from the reviewer's.

Unit tests: `:app:testDebugUnitTest` passed, 8 suites / 51 tests, 0 failures (2026-12-06).

---

## Released in v5.3.3 (2026-12-08): everything in the table below, plus MultiView

| Entry | What changed | Proof |
|---|---|---|
| B3 MultiView ladder zeroed after every hard reset | `rebindAfterRecovery` keeps the counters and the cooldown | Build; a recovery on .84 logged `hard=1/3` and cleared on frames |
| NEW B19 (S2) MultiView: a tile whose live stream ENDED was never restarted | `SlotLiveness`: ENDED / IDLE / static BUFFERING = source gone | `SlotLivenessTest`; seen on .84 |
| NEW B20 (S2) MultiView: restarts on an account at its connection limit make the tiles take turns | `RestartGate` + `mayRestart`; errors and the 30s retry go through it | `RestartGateTest`; HOLD_FULL and the automatic return seen on .84 |
| NEW B21 (S2) MultiView: dropped frames hard-reset a tile every 10s for ever | Only a stopped picture or a gone source restarts a tile | Measured before on .107 (42 resets / 4 min); 0 recoveries in 2 min on .84 after |
| NEW B22 (S4) MultiView: a removed channel's last picture stayed in the tile | Opaque cover on an empty tile | Seen on .84 |
| Tile gradient ("black film") | Removed | Seen gone in 2x2 on .107 and .84; 1+3 not looked at |

B5 (MultiView not limited by the connection count) is still open and is the owner's call. New, not fixed: the
bottom bar's audio selector can put AUDIO on an empty tile (seen on .84, cause not read); a paused MultiView
keeps its sockets open (seen on .107 after Home).

## Fix status (release 1, working tree, 2026-12-06)

Changed in code, unit-tested where the logic is pure (72 tests pass), debug build clean, diff read by an
independent reviewer and its findings fixed. **Released in v5.3.3 (2026-12-08). Blocks hiding content not yet seen on a device.**
Plan and review: top of `tasks/todo.md`.

| Entry | What changed | Proof so far |
|---|---|---|
| P1 / A4 MultiView picker | Categories, channels and favorites go through the parental filter; auto-fill too | Build only |
| P2 Favorites lists | `ContentFilterManager.filterSaved` on the Favorites screen, Live TV chip, guide, Movies, Series | `BlockRulesTest` (rule), build |
| P3 Home For You / Because You Watched / Live Now | Picks carry their category; blocked skipped; cached lists re-checked on read | Build only |
| P4 Watch Next | Same engine; adult ids unknown = no picks (was: everything allowed) | Build only |
| P5 Search offline fallback | Filtered by category name; no-category rows hidden while filtering | `BlockRulesTest` (rule), build |
| P6 Deep links | Live and movie links (and playtest links) refuse a blocked or unknown title | Build only |
| P7 PIN stays open | `relock()` when Parental Settings is left and when the app is backgrounded | Build only |
| P8 / A1 Provider-move cleanup never ran | Host move is noted before the rewrite; one-time block re-match that cannot unblock | `BlockRulesTest` (rebuild), build |
| P9 Empty category list | `CatalogCache.loadVod()` fails instead of treating it as "no adult categories" | Build only |
| A3 Clear All Data / Restore | Restore keeps the login, refuses an empty backup, one transaction; Clear goes to sign-in | `BackupDataTest`, build |
| B9 First-category fallback | Uses the filtered list | Build only |

Device pass on .84 (2026-12-06, parental ON, PIN unknown): update keeps the login, Favorites 8 → 8, unknown
movie link refused, a normal movie link plays, Home rows identical to 5.3.2 after one fix (below). Not seen on a
device: any block actually hiding content, the PIN re-lock, Restore / Clear All Data. Details: `tasks/todo.md`.

**New from the device pass**
- **Fixed before release:** my first version hid Home's whole "For You — Live Now" row for every customer with
  parental controls on (filtered by a category name the watch log never stores). Verified on .84 after the fix.
- **B18 (S3, pre-existing, verified in code, not fixed):** "Because You Watched" appears only when the LAST thing
  watched was a movie. `PlayerViewModel.recordPlayStart` stores no category, so `RecommendationEngine`'s
  "one seed per category" keeps a single seed (all categories are null), and a series play is stored under the
  EPISODE id, which `buildSeriesRow` looks up as a series id and never finds.
  `player/PlayerViewModel.kt:228-239`, `recommendation/RecommendationEngine.kt:230-240, 348-355`. Same root as B-E4.
- **To check with the owner:** .84 shows parental controls ON while Live TV lists three "18+" categories, on
  5.3.2 and on the test build. Either nothing adult is in that stick's block list or the list did not survive
  the September provider move (A1). Needs the PIN to look.

Still open from sections A and B: A2, A5, B1 (planned as release 2) and B2–B8, B10–B17, B-E4.
The cache drop that A1 also skipped in September is deliberately not redone (those caches have been rebuilt
many times since). Search favorites saved before this change get their category from the catalogue on the
next Home load (movies, series) or the next Live TV / Favorites open with filtering on (live).

---

## The pattern that matters most: parental controls have gaps in nine places

The documented rule is "blocked content is invisible everywhere". The category screens, Home's catalogue rows,
Recent channels and the history rows follow it. These do not:

| # | Where | What gets through | Status |
|---|---|---|---|
| P1 | MultiView channel picker (`multiview/ChannelPickerDialogFragment.kt:175, 235`) | Every blocked or adult live category, playable in a tile, no PIN. No filter reference anywhere in `multiview/` | Verified in code |
| P2 | Favorites screen, Live TV "Favorites" chip, guide Favorites, Movies/Series Favorites (`favorites/` has no filter reference; `livetv/LiveTvViewModel.kt:139-157`; `epg/guide/EpgGridViewModel.kt:131-143`; `vod/VodViewModel.kt:141-158`; `series/SeriesViewModel.kt:131-152`) | A title or channel favorited before its category was blocked | Verified in code. Open question for the owner: are favorites meant to be exempt? |
| P3 | Home "Because You Watched", "For You", "For You: Live Now" (`home/HomeViewModel.kt:101-132`; `recommendation/RecommendationEngine.kt`, no ContentFilterManager reference) | Adult is filtered; other blocked categories are not | Verified in code |
| P4 | Watch Next card after a movie (`player/PlayerViewModel.kt:265-273` → `RecommendationEngine.kt:71-73, 128`) | Same engine, no parental filter, and `adult?.isAdultCategory(...) == true` lets adult categories through when the adult guard has not resolved | Verified in code. Reach today is narrow: see B-E4 (top categories are always empty, so picks come only from favorited movies' categories) |
| P5 | Search offline fallback (`search/SearchViewModel.kt:109-121, 132-146`) | Fallback results skip `filterSearchResults`, and carry `categoryId = null` | Verified in code. Only when the online search throws |
| P6 | Deep links `ooustream://live/<id>`, `vod/<id>` (`MainActivity.kt:536-583`) | Any id plays; the live zap list is the whole unfiltered channel list | Verified in code. Needs another app, a web link or adb to send the link |
| P7 | PIN asked once per app process (`parental/ParentalControlManager.kt:36, 110-112, 148`; `ParentalViewModel.kt:58-68, 178`) | After one unlock, Parental Settings open with no PIN until the process dies. `lockControls()` has no caller | Verified in code |
| P8 | Provider-move re-match never ran (see A1) | Blocks set before 2026-09-21 may point at old category ids | Code path verified; customer effect unknown |
| P9 | Adult strip fails open on an empty category list (`data/repository/CatalogCache.kt:71-74`) | If `get_vod_categories` returns `[]` with a full movie list, every adult title stays in the shared catalogue | Verified in code. No evidence the provider has ever done this |

Also reported, not re-read by me: Search may list adult **series and live channels** when parental controls are
off (only movies are stripped from the shared catalogue; `search/SearchViewModel.kt:101-107`,
`CatalogCache.kt:104-133`). The owner's own export on 2026-12-06 logged `ADULT_GUARD ... live=3 categories,
568 live items`, so adult live channels do exist on the panel.

---

## A. S1

**A1. Provider-move cleanup is skipped for every install it was written for**
- Files: `data/repository/ProviderMigration.kt:60-75`, `data/repository/CredentialStore.kt:54-65`,
  `common/StreamDiagnosticLogger.kt:48-51, 293-311, 324, 405-407`, `OoustreamApp.kt:41-43, 52, 103`
- What: Hilt builds `StreamDiagnosticLogger` during `super.onCreate()`. Its constructor writes a log header,
  which calls `credentialStore.load()`, which rewrites the saved host to the new one and saves it. When
  `providerMigration.runIfNeeded()` runs later, the saved host already equals the new host, so it takes the
  "host never changed" branch, writes the marker and returns. The cache drop and `armAllSections()` never run.
- Status: **Verified in code**, and the same lines are in the `v4.2.17` tag.
- Not proven: whether flarecoral and bp-v2 number categories differently. If they do, parental blocks from before
  the move silently stopped applying. Cheap check: an export from an upgraded stick should contain a
  `PROVIDER_MIGRATION` line; this predicts it will not.

**A2. Home runs whole-catalogue work on the main thread at every open**
- Files: `home/hub/HomeHubFragment.kt:81-83` → `home/HomeViewModel.kt:345-409, 515-588`
- What: `loadFeaturedContent()` is launched on the view's lifecycle scope (main). After the download it maps,
  parental-filters, adult-filters, sorts (parsing `added` inside the comparator) and scores ~135k movies, then
  the series list in a bare `launch {}`, all with no `withContext`. Only the genre rows were moved off main.
  `navigateToHome()` builds a new `HomeHubFragment` each time (`MainActivity.kt:629`).
- Status: **Verified in code.**
- Not proven: the freeze length at today's catalogue size. The 2026-11-02 measurement on .82 was 5.4 s of main
  CPU with a smaller list. This is the likely source of "app isn't responding" kills on Home.

**A3. "Clear All Data" and every backup Restore wipe the saved login and leave the app running**
- Files: `backup/BackupService.kt:172-198`, `backup/BackupViewModel.kt:78-83`,
  `data/repository/ContentRepository.kt:27-29`, `home/HomeViewModel.kt:290-294`, `home/hub/HomeHubFragment.kt:149, 177`
- What: `clearAllData()` ends with `credentialStore.clear()`, and `restoreBackupData()` starts by calling
  `clearAllData()`. Nothing navigates to Login (its only caller is Logout). The next play calls
  `buildLiveStreamUrl` / `buildVodStreamUrl`, which throw `IllegalStateException("Not logged in")` with no catch.
  A restore therefore signs the customer out, and restoring `{}` deletes favorites, history and the login and
  reports "Restored 0 items".
- Status: **Verified in code.** Not run on a device.

**A4. MultiView channel picker ignores parental blocks** = P1 above.

**A5. Intro restored from saved state has no "finished" callback: black screen, Back disabled**
- Files: `MainActivity.kt:93-111, 294`, `splash/IntroSplashFragment.kt:30, 76, 88`
- What: `onFinished` is a lambda set only when `savedInstanceState == null`. A restored `IntroSplashFragment`
  has `onFinished == null`, so the intro ends and nothing navigates; `onBackPressed` returns early for the splash.
- Status: **Verified in code.** Two reviewers found it independently.
- Not proven: that Fire OS restores the task with the splash saved (press Home during the intro, process killed
  in the background, reopen). That is standard Android behaviour, not observed here.

---

## B. S2

**B1. Classic: Retry on the "Stream stalled" dialog does nothing**
- `player/OoustreamPlaybackFragment.kt:2347-2353` shows the dialog without `p.stop()`, with the player still
  BUFFERING; the Retry handler (`:3453-3469`) calls `prepare(); play()`, which only acts on an idle player.
- Status: **Verified in code** for the two branches. "prepare() does nothing unless idle" is my knowledge of
  Media3, not re-read in the library source this session.

**B2. Classic: all three decoder rebuilds drop the M2TS reader**
- `player/OoustreamPlaybackFragment.kt:3031, 3162, 3277` use `MediaItem.fromUri(...)`; the first load goes through
  `setPlayerSource()` (`:3725-3736`), which builds the M2TS source for `.m2ts`. `:3835` (legacy next episode) too.
- Status: **Verified in code.** 8th case of rebuild paths drifting from the first-build path.
- Not proven: an `.m2ts` title on a stick where a rebuild fires (Dolby/DTS audio on mt8695/mt8167, or 6ch on mt8696).

**B3. MultiView: every hard reset zeroes the recovery counters, so a failing tile resets forever**
- `multiview/MultiViewFragment.kt:297-304` calls `stallDetector.startMonitoring()` after `hardReset`;
  `MultiViewStallDetector.kt:144-150, 106-116` → `state.reset()` clears `hardResetCount`, `nuclearResetCount`
  and `lastRecoveryMs`. NUCLEAR and "Signal Lost" cannot be reached.
- Status: **Verified in code.** Undoes the v4.1.0 fix.

**B4. MultiView: in fullscreen the D-pad can move to hidden 1-pixel tiles**
- `multiview/MultiViewFragment.kt:1001-1019, 1154-1161` shrinks the other tiles to 1×1 but leaves them VISIBLE;
  `enterFullscreen` (`:974-989`) does not clear the QUAD next-focus ids (`:570-577`); nothing in the file changes
  `isFocusable`; D-pad keys are not intercepted in fullscreen.
- Status: **Verified in code.** Not seen on a TV. Dual/Triple reach is the reviewer's reasoning only.

**B5. MultiView is not limited by the account's connection count**
- `data/UserPlanManager.kt:69-83`: `isMultiViewAvailable() = isDeviceCapable()`. `MultiViewLockedPopup` and
  `QrUpgradeDialogFragment` are never called.
- Status: **Verified in code.** Owner decision: v2.7.1 "unlocked" MultiView on purpose; whether a 1-connection
  account should be able to fill four tiles is a product call. CLAUDE.md Phase 7 still describes Pro gating.

**B6. Cast backfill re-downloads the full movie list every 15 minutes**
- `recommendation/VodCastBackfillWorker.kt:48-70` calls `catalogCache.vod()`; cache TTL is 10 min
  (`CatalogCache.kt:163`), the worker period 15 min (`OoustreamApp.kt:159`), constraint CONNECTED only.
  150 titles per run against ~135k is ~900 runs. A title whose `get_vod_info` always fails is retried forever.
- Status: **Verified in code.** `tasks/todo.md` records this as fixed; the TTL defeats it.
- Not proven: the effect on playback (not measured). Two reviewers reported it.

**B7. "Update Playlist" starts three full search-index rebuilds at once**
- `data/repository/SearchIndexRepository.kt:45-56, 113-119` has no single-flight and stamps `last_indexed` only at
  the end; `ContentCacheRepository.kt:76-80` launches a rebuild from every category refresh on a throwaway scope;
  `settings/SettingsViewModel.kt:98-105` refreshes three category lists in a row after resetting the stamp.
- Status: **Verified in code.** Duplicate rows and the memory cost are the reviewer's reasoning, not measured.

**B8. Movies/Series: a slow category load can overwrite a newer one**
- `vod/VodViewModel.kt:136-138`, `series/SeriesViewModel.kt:126-128`: `selectCategory` launches with no Job kept
  and no check that the result still matches the selection (Live TV has `selectCategoryJob`).
- Status: **Verified in code.** Not reproduced.

**B9. Movies/Series: with no favorites, the fallback picks the unfiltered first category**
- `vod/VodViewModel.kt:82-88`, `series/SeriesViewModel.kt:77-84` use `categories.firstOrNull()` (raw), not
  `_categories.value` (filtered). If the provider's first category is blocked: empty screen.
- Status: **Verified in code.**

**B10. Favorites screen shows "no favorites" until every live favorite's guide is fetched, one at a time**
- `favorites/FavoritesViewModel.kt:107-113, 213-245`: the list is published only after `enrichFavorites`, which
  awaits `getEpg` per live favorite in a sequential `map`.
- Status: **Verified in code.** Wait time not measured.

**B11. Classic: Back from a Watch Next movie restarts the previous movie**
- `player/OoustreamPlaybackFragment.kt:870-893` replaces with `addToBackStack`; on Back the old fragment's
  `onViewCreated` (`:550-573`) sets the source and plays again.
- Status: **Verified in code.** Not seen on a device.

**B12. Both players re-read their original arguments in `onCreate`**
- `player/OoustreamPlaybackFragment.kt:5048-5062`, `player/vlc/VlcPlaybackFragment.kt:224-232`; manifest
  `configChanges` (`AndroidManifest.xml:40`) omits keyboard, navigation, uiMode, density.
- Status: overwrite **verified in code**. Not proven: that Fire OS recreates the activity mid-playback.

**B13. First-time PIN setup may corrupt the back stack**
- `parental/ParentalPinFragment.kt:234-239, 328-357`: the SETUP instance is swapped in outside the back stack,
  then `popBackStack()` + `replace().addToBackStack()`. Settings opens it with no mode (`SettingsFragment.kt:252`).
- Status: code read by me; the loop is **reasoned from FragmentManager rules, not run**. Needs a stick with no PIN.

**B14. Send Debug Log: upload dialog cannot be cancelled and has no timeout; export runs on main**
- `common/SendDebugLogManager.kt:48, 73, 93`.
- Status: **Verified in code** (non-cancelable dialog, no retry limit set, export on the caller's thread).
  How long Firebase retries by default is unverified.

**B15. Diagnostic logger can throw from its constructor or any log call if the file cannot be created**
- `common/StreamDiagnosticLogger.kt:48-51, 280-311`: `rotateIfNeeded()` is outside the try; `createNewLog()` opens
  a `FileWriter` unguarded. The logger is built in `Application.onCreate`.
- Status: **Verified in code.** Not proven: how these sticks behave when storage is full.

**B16. Unguarded encrypted storage at start-up**
- `data/repository/CredentialStore.kt:12-22`, `parental/ParentalControlManager.kt:21-31`.
- Status: **Verified in code.** No evidence it has happened on any stick; listed because it cannot self-recover.

**B17. External players are never listed on Android 11+**
- `player/ExternalPlayerLauncher.kt:25-34, 62-64` uses `getPackageInfo`; the manifest has no `<queries>`;
  `targetSdk = 36`.
- Status: **Verified in code.** Package-visibility filtering is standard Android 11+; not tested on a stick.

**B-E4. Play analytics never record a category, and record the episode id as the series id**
- `player/PlayerViewModel.kt:228-239`; all five callers pass no argument; the DAO queries need
  `categoryId IS NOT NULL` (`data/local/dao/WatchAnalyticsDao.kt:24, 34`).
- Status: **Verified in code.** Effect: "top categories" are always empty, so For You is favorites-only, the 20%
  affinity weight in trending is zero, genre rows are in provider order. (Series-id half: reviewer only.)

---

## C. S3 / S4 (reviewer only unless marked)

**VLC player** (`player/vlc/VlcPlaybackFragment.kt`)
- S3 Pause from another app taking audio focus is read as a stall and the stream reopens (`:1365, :1538`).
- S3 Live "ended" reopens once a second with no cap or message (`:639-649`). Suspected.
- S3 Dropped connection on an unknown-length file marks the title watched (`:651-663`). Suspected.
- S3 Up Next row can be lost when an episode ends after the binge card was cancelled (`:664-682`). Suspected.
- S3 Home then return after the title ended replays the end (`:357-384`). Suspected.
- S3 Connection hand-off to the next player is not serialised (`:831-840`, `VlcEngine.kt:158-170`). Suspected.
- S4 Home during start-up can leave a stream open; Play/Pause during a retry reopens twice; Replay never shows
  the binge card again (`:333-348, :864, :870-878`).

**Classic player** (`player/OoustreamPlaybackFragment.kt`)
- S3 Stall detector switches itself off after its first retry (`:2286, :2343-2346`).
- S3 Opening a live channel re-tunes a second time in `onResume` (`:4459-4469`).
- S3 No `onStop`: Home keeps the connection and buffer (`:4496-4508`).
- S3 FFmpeg-audio rebuild undoes a software-video rebuild while the flags still say software (`:3177-3285`). Suspected.
- S3 Audio fallback tries another language before FFmpeg, then skips FFmpeg (`:1246-1299`).
- S3 Failed next-episode lookup shows a false "Series complete"; binge depends on provider order
  (`PlayerViewModel.kt:282-334`).
- S4 Crop/Fill is lost after a rebuild (`:4625-4637`).

**Overlays and standalone**
- S3 Track picker rebuilds rows on every track change and drops focus (`player/TrackPickerOverlay.kt:65-72, 107-125`).
- S3 Track picker not rebound when Classic rebuilds the player. Suspected.
- S3 Placeholder "Default" audio row disables audio (`TrackPickerOverlay.kt:106, 456-461`).
- S3 Speed test: raw URL concatenation, ignores HTTP status, reports "Poor" (`speedtest/SpeedTestService.kt:73-87`).
- S3 Controls bar rebuilds action buttons on every bind (`player/PlayerControlsBar.kt:223-298`). Suspected.
- S3 Controls ignore `show()` during the 300 ms hide (`player/PlayerControlsManager.kt:31-61`).
- S3 Classic external hand-off pauses but keeps the connection (`:4443-4445`). Suspected.
- S4 Chapter at exactly the end (`player/ChapterManager.kt:24-31`); onboarding step 1 ignores UP/DOWN;
  phone ripple overlap.

**MultiView**
- S3 Release of four players runs on the main thread (`multiview/MultiViewPlayerManager.kt:564-570`; code
  verified, freeze not shown).
- S3 Tiles read occupied with no player after re-creation; slot-swap stale index and siblings; Home keeps four
  connections open; no watchdog for a tile stuck buffering; picker fires one guide lookup per channel; picker
  loses its callback when restored.

**Home**
- S3 A removed NEW card returns within 6 hours (`recommendation/NewEpisodeSyncWorker.kt:36-43`).
- S3 Focus restored by index lands on another card (`home/hub/HomeHubScreen.kt:87-89, 197`).
- S4 Pick Up & New title is the full episode title (`player/PlayerViewModel.kt:126`, splits on " - " but the
  formatter joins with an en dash).

**Movies / Series**
- S3 Back from the player resets the series page to Season 1 (`series/SeriesDetailViewModel.kt:91-146`).
- S3 Hidden search filter survives view re-creation (`vod/VodFragment.kt:50-51, 376`).
- S3 NEXT episode shows "Resuming from 0:00" (`common/ResumePlaybackHelper.kt:18-28` vs placeholder 0.06).
- S3 Cursor jumps to the old grid index on a category switch; page append with a watched title rebuilds every
  card; Specials season sorts first; several "Unlabeled" categories collapse to one. All suspected.
- S4 `PosterPresenter` `removeCallbacks(null)` does nothing.

**Live TV / guide / search / favorites / catch-up**
- S3 Guide keeps a stale time window after returning from playback (`epg/guide/EpgGridViewModel.kt:57-86`).
- S3 Live TV Favorites chip is a one-shot read: a removed channel stays listed (verified in code, `:139-157`).
- S3 A failed category load stays on "Loading channels…" (nothing collects `error`).
- S3 Stale guide data can overwrite the focused channel's (`livetv/LiveTvViewModel.kt:203-211`).
- S3 Channel up/down has no list when live is opened from Favorites or Search.
- S4 "Couldn't load" flashes in catch-up when a load is cancelled; Favorites Back restores the first visible card.

**Data layer**
- S2 (suspected) One odd field silently drops an episode; movie info and the series list have no tolerant
  parsing (`data/remote/SafeSeriesInfoDeserializer.kt:99-104`). No provider data was examined.
- S3 Opening Movies before Home finishes discards the first catalogue parse and repeats it
  (`data/repository/CatalogCache.kt:69-95`).
- S3 Guide never caches channels with fewer than 20 listings or none (`data/repository/EpgCacheRepository.kt`).
- S3 Catalogue expiry timer is shared, so lists outlive the 10-minute limit.
- S3 Delete-then-insert without a transaction on cached categories and parental blocks.
- S3 "Watch It Again" returns series only (`data/local/dao/WatchProgressDao.kt:58-67`). May be intentional.

**App shell**
- S3 Adult auto-block at first PIN setup runs in the PIN screen's scope and can be cancelled by its own
  navigation; it also runs when the PIN was rejected. Suspected.
- S3 Blocked-category set is cleared then refilled, so a filter can pass everything for a moment. Suspected.
- S3 Quick menu gives focus back to the screen being left. Suspected.
- S3 PIN errors are not shown the second time; the two confirm screens lose their callback after re-creation.
- Lower: crash-log redaction misses `/timeshift/` URLs; intro sound keeps playing after Home; Wi-Fi signal needs
  a permission the manifest lacks; update download cannot be cancelled; the self-signed-certificate setting
  also covers `update.json` and the player kill switch; `series/<id>` deep link ignores the id; Logout keeps
  history, favorites and the PIN for the next account.

---

## Read in full and found sound
- VLC: `VlcEngine` (retire off the main thread, generation guard), `VlcWatchdog`, retry and recover path,
  `PlayerLauncher`, `PlayerEnginePrefs`, `StreamErrorProbe`, the crash guard.
- Classic: all four player build sites (shared audio setup, stuck-detection setting, fresh track selector),
  shared load control, listener re-attachment, zap identity update, gapless transition, release order,
  `DolbyVisionBaseLayer` on every path, `BufferConfigs`, `StreamUrlBuilder`.
- Grid paging and the "position -1" guard, `GridPager`, Spotlight screens, detail pages' play paths.
- Guide virtual focus and paging, catch-up URL building, search debounce and ranking.
- Room v12 against all four migrations column by column, all DAOs, `WatchHistoryPruner` guards,
  `FavoriteRemapper`, Clear Cache scope.
- `LivePreviewManager`, bleed-screen and guide preview lifecycles, MultiView per-tile player setup.
- `MainActivity` key routing, deep-link parsing, manifest, ProGuard rules, `update.json` parsing,
  `CrashLogger`, `SessionIntegrityTracker`, PIN hashing, `AdultContentGuard` for the Home history rows.

## Not covered by this sweep
- No device walk (Fire TV, Ooustick, mt8695 stick, phone). Static reading cannot replace it.
- Layout XML and D-pad focus order were mostly not read.
- No real provider responses were examined, so every parsing finding is unproven against bp-v2 data.
- Reviewers did not read: most overlay bodies from the player side, `BackupService` beyond the clear/restore
  path, `SubtitleSettingsFragment`, `AccountDashboardFragment`, small Favorites helpers.

## Next step
Release 1 (table at the top) needs a device walk on a Fire TV and an Ooustick, then the owner's go to ship.
Release 2: A2, A5, B1. For each: a failing test (JVM where the logic is pure) or a device repro first, then the fix.
