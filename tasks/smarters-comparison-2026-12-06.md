# IPTV Smarters Pro (Android TV) vs Ooustream: functional comparison

Date of analysis: 2026-12-06. Purpose: competitor feature comparison for the owner of Ooustream. Functionality only; no code, layouts, artwork or long text of theirs is reproduced here.

Confidence labels used throughout:
- CONFIRMED: several independent signs (for example a screen class that other screens launch, plus its own view ids, plus a stored setting key).
- LIKELY: one clear sign, or strings / views only.
- UNCLEAR: a name that may mean something else, or a screen that nothing else in the app refers to (possibly dead).
- "no sign": I searched for it and found nothing. That is not proof of absence.

---

## 1. What was analysed and how

**Artifact.** `/Users/oouchiebates/Downloads/smarters.apk`, 84 MB, SHA-256 `81fa604f…495ff4`, 5,741 zip entries. Package `com.nst.iptvsmarterstvbox`, label "IPTV Smarters Pro", versionName 3.1.5.1, versionCode 112, minSdk 17, targetSdk 30. The file was downloaded on 2026-08-20; **a newer version may exist and I did not check online**, so everything below describes this build only.

**Our side.** `/Users/oouchiebates/1865 Free Money Projects/Ooustreamapp`, v5.3.2 (versionCode 122), read only. Each Ooustream entry in the table was checked against the source (`app/src/main/java/com/ooustream/iptv/`) or the manifest, with CLAUDE.md used as the pointer. Nothing in that repo was edited and gradle was not run.

**Tools that worked.**
- REA MCP: `inspect_apk_signature` (v1 + v2 schemes, one signer; identity only, not a trust verdict), `open_binary` + `inspect_artifact` (archive inventory).
- Android SDK `aapt2` (manifest, resource table, string tables, arrays, menu and layout XML read straight from the APK) and `dexdump -d` (class, method and field names, string constants per class, which class refers to which class, which class loads which layout or calls which library API).
- `unzip`, `strings` on the bundled native libraries, and small `python3 -I` scripts of my own to filter the dumps (kept in `/private/tmp/claude-501/s/834014997238/scratchpad/smarters/scripts/`, outputs in `/private/tmp/claude-501/s/834014997238/scratchpad/smarters/out/`).

**Tools that did not work.**
- REA's Android code tools (`inspect_android_package`, class / method inspection, reference tracing) and `decode_android_resources`: they need JADX and apktool with a Java runtime, none of which is installed on this Mac. Nothing was installed or downloaded, as instructed.
- No native decompiler (Ghidra / Hopper / IDA), so the `.so` libraries were only read for names and embedded strings.

**What this method can and cannot tell you.**
- The app's own package (`com.nst.iptvsmarterstvbox`) keeps its real class names, and the resource names are intact, so screens, menus, settings, dialogs and stored setting keys are readable. Helper code (database, network, shared utilities) is name-obfuscated.
- Without a decompiler I have **no control flow**. I can see that a screen exists, what views and strings it has, which other classes mention it, and which settings keys it reads. I cannot see the conditions under which it is shown, default values, what is switched off by a server flag, what is hidden for non-premium users at run time, or how well anything works.
- A string or a layout existing does not prove the feature is reachable. Where a screen has no reference from any other class, I say so.
- Static analysis only: the APK was never installed or run, no device or adb was used, no server was contacted, no licensing was touched.

**Things noticed and deliberately not recorded.**
- **Embedded credentials present** (in the DEX string tables). No values are recorded anywhere in this report or in my notes to the caller.
- Nothing in the APK attempted to instruct an analyst (no prompt-injection style content seen). A bundled "what's new" HTML page and ExoPlayer sample files are ordinary data.

---

## 2. Smarters feature inventory

Evidence names are their class, resource or setting-key names. "`X` <- `Y`" means class Y refers to class X.

### 2.1 Device targets and packaging

| Feature | Evidence | Confidence |
|---|---|---|
| One APK for TV and for phones / tablets | LAUNCHER + LEANBACK_LAUNCHER on `SplashActivity`; TV banner; touchscreen and leanback both `required=false`; most layouts have a `_tv` twin | CONFIRMED |
| User can switch "device mode" (TV or mobile) | `ScreenTypeActivity` <- `SplashActivity`; `ScreenTypeSettingsActivity` <- `SettingsActivity` with radio views `rb_tv` / `rb_mobile`; key `pref.screen_type` | CONFIRMED |
| Android 4.2+ (minSdk 17), targetSdk 30 | `aapt2 dump badging` | CONFIRMED |
| 7 CPU ABIs in one file (arm64-v8a, armeabi, armeabi-v7a, mips, mips64, x86, x86_64) | `lib/*/` folders | CONFIRMED |

### 2.2 Login and playlist types

| Feature | Evidence | Confidence |
|---|---|---|
| Xtream Codes API login with user-entered server URL, username, password | `RoutingActivity` option `rl_login_with_xtream_codes_api`; `LoginActivity` fields `rl_server_url`, `rl_email`, `rl_password`; `player_api.php` actions for live / VOD / series / EPG in network code | CONFIRMED |
| M3U playlist by URL or by local file, with a playlist name | `LoginM3uActivity` <- `RoutingActivity`, radio `rb_m3u` / `rb_file`, browse button; `ImportM3uActivity`; parser tokens (`#EXTINF`, `tvg-id`, `tvg-logo`, `group-title`) | CONFIRMED |
| Play local video / audio files from the device | `Local_media_Activity` <- `RoutingActivity`; `VideoPickActivity`, `AudioPickActivity`; `HoneyPlayer` accepts VIEW intents for video / audio | CONFIRMED |
| Play a single stream URL without a playlist | `RoutingActivity` loads the `single_stream_pop_up_window` dialog (URL field + Play) and refers to `HoneyPlayer` | CONFIRMED |
| Multiple saved users / playlists: add, list, switch, edit, delete | `MultiUserActivity` <- 6 classes; menu `menu_card_multiuser` (login / edit / delete); tables `multi_user`, `multi_user_m3u`; dashboard "switch user" button | CONFIRMED |
| Login with an activation code instead of username / password | `LoginActivity` constant `activationCode`, view `link_transform`, strings for code entry, `ActivationCallBack` | LIKELY |
| Free-trial sign-up from the login screen | `FreeTrailActivity` <- `LoginActivity`, button `btn_free_trail`; a dashboard layout variant named "without free trail" also exists, so it may be hidden | LIKELY |
| "Refresh DNS" on the login screen (server address list refreshed remotely) | `rl_bt_refresh`, constant `multiDNS` in `LoginActivity` | LIKELY |
| Connect a VPN from the login screen | `rl_connect_vpn`; `vpn/ProfileActivity` <- `LoginActivity`, `LoginM3uActivity` | CONFIRMED |
| Show / hide password | view `eyepass` | LIKELY |
| MAG / portal (MAC address) login | a database table and column names only; no screen found | UNCLEAR |
| Whole catalogue is downloaded into a local database at login, with progress and per-section "last updated" | tables for live, VOD, series, EPG and import status; `ImportM3uActivity`; dashboard views `ll_last_updated_live/movies/series`, download icons | CONFIRMED |

### 2.3 Dashboard

| Feature | Evidence | Confidence |
|---|---|---|
| Tile dashboard: Live TV, Movies, Series, Live with EPG, Catch Up, Multi-screen, Recordings, Radio, Settings, Account, Switch User, Master Search, Notifications, VPN on/off | `NewDashboardActivity` view ids and the classes it launches (`LiveAllDataSingleActivity`, `VodAllDataSingleActivity`, `SeriesAllDataSingleActivity`, `NewEPGCategoriesActivity`, `TVArchiveActivityNewFlow`, `NSTIJKPlayerMultiActivity`, `RecordingActivity`, `SearchActivity`, `AccountInfoActivity`, `AnnouncementsActivity`) | CONFIRMED |
| Per-section refresh from the dashboard and a menu to reload channels / guide | views `ll_download_live/movies/series`; menu items "load channels", "load TV guide" | CONFIRMED |
| Expiry date shown on the dashboard | `tvExpiryDate` | CONFIRMED |
| "Buy premium" and "billing / subscription" entries on the dashboard | `tv_purchase`, `ll_billing`, `tv_billing_subscription`; `APPInPurchaseActivity` and `ServicesDashboardActivity` <- `NewDashboardActivity` | CONFIRMED |

### 2.4 Live TV

| Feature | Evidence | Confidence |
|---|---|---|
| Categories with channel lists; search in categories and in channels | `LiveAllDataSingleActivity`, adapters; live player layout with search field and category back / forward | CONFIRMED |
| List view or grid view | menu `menu_layout_view` (grid / linear); separate grid and linear layouts | CONFIRMED |
| Seven sort orders: default, last added, A-Z, Z-A, channel number up / down, top rated | `live_sorting_layout` loaded by the live, movies, series, EPG-category, catch-up and both live player classes; keys `LiveSort`, `VODSort`, `SeriesSort` | CONFIRMED |
| Favourites (add / remove from a context menu, also from the EPG) | menus `menu_card_live_streams`, `epg_popup_layout`; favourites tables for API and M3U users | CONFIRMED |
| Recently watched channels ("channels history"), remove entries, user-set limit | table `iptv_live_watched`; menu `menu_recently_watched`; setting `tv_recently_watched_limit_live` in General Settings | CONFIRMED |
| Radio as its own section | dashboard `tv_radio`; stream type `radio_streams`; a parental fragment for radio categories | CONFIRMED |
| In-player channel list with categories, next / previous channel, now / next programme with progress | live player layouts (`ll_channels_list`, `ll_previous_channel`, `ll_next_channel`, `tv_current_program`, `tv_next_program`) | CONFIRMED |
| On-screen channel number overlay when changing channel; number-key entry | views `ll_channel_jumping` / `app_channel_jumping_text` used by 5 live player classes; `CHANNEL_NUM` extra. Typing digits to jump is inferred from the overlay and digit constants | LIKELY |
| Video shown beside the channel list ("Sky" style live screen) | `NSTIJKPlayerSky*` / `NSTEXOPlayerSky*` activities and layout with list + EPG lines | LIKELY |
| Setting: auto-play the channel in the live screen | `auto_play_channel_in_live` in General Settings | LIKELY |
| Setting: show EPG in the channel list | `show_epg_in_channels_list` in General Settings | LIKELY |
| Show / hide channel names in grid | menu items | LIKELY |
| Start recording, cast, or open in VLC / MX from the channel context menu | `menu_players_selection_with_fav` | CONFIRMED |
| M3U users: move a category or item to Live / Movies / Series | `menu_move_categories`, `menu_card_vod_playlist` | LIKELY |
| Picture-in-picture | `supportsPictureInPicture` on 4 player activities; `PictureInPictureParams` built in `HoneyPlayer`, `NSTEXOPlayerSkyActivity`, `NSTIJKPlayerSkyActivity`; General Settings toggle `picinpic`; listed as a premium feature. The code checks the device's PiP feature flag, so it depends on the device | CONFIRMED (exists); device support UNCLEAR |
| Per-channel lock | no sign (locking is by category, see 2.9) | no sign |
| Open last channel at start | no sign | no sign |

### 2.5 EPG

| Feature | Evidence | Confidence |
|---|---|---|
| Grid TV guide with category picker and a small preview player | `NewEPGCategoriesActivity` <- dashboard; `NewEPGActivity`, `NewEPGFragment`, custom `EPG` view, `NSTIJKPlayerSmallEPG` | CONFIRMED |
| EPG from the provider's XMLTV feed, imported to a local table | `xmltv.php` request; `XMLTVCallback`; `epg` table; `ImportEPGActivity` | CONFIRMED |
| Add, edit and delete external EPG sources (XMLTV URLs) | `EPGSettingsActivity` views `ll_add_source`, `rv_epg_sources`; menu `menu_edit_epg`; source tables; listed as a premium feature | CONFIRMED |
| EPG time shift (hour offset, -12 to +12) | array `epg_time_shift_array`; `EPGSettingsActivity` `spinnerEPG`; key `selectedEPGShift` read by the guide view and the EPG player | CONFIRMED |
| EPG timeline: all channels or only channels that have EPG | `EPGSettingsActivity` radios `rballchannels` / `rbwithepg` | CONFIRMED |
| Refresh EPG on demand; prompt when the guide is out of date | `ll_refresh_epg`; an "expired" string | LIKELY |
| Automatic EPG refresh every N days | see 2.10 Automation | CONFIRMED |
| Time-zone setting | no sign (the hour offset above is the only control found) | no sign |

### 2.6 Catch-up and recording

| Feature | Evidence | Confidence |
|---|---|---|
| Catch-up (TV archive): channels with archive, programme list per day, play past programme | `TVArchiveActivityNewFlow` <- dashboard; `SubTVArchiveActivity` <- adapters; `get_simple_data_table`; `/timeshift/` URLs built in `HoneyPlayer` | CONFIRMED |
| Record a live channel to storage: file name, duration in minutes, folder | `recording_popup` dialog (name, duration, path, Browse, Start) loaded by a shared helper; menu item on the channel; storage permission | CONFIRMED |
| Choose and change the recording folder, create a folder | `RecordingActivity` views for current path / change; folder strings | CONFIRMED |
| Recordings list: play (built-in, VLC or MX), delete | `RecordingActivity` <- dashboard; menu `menu_recordings`; `RecordingAdapter` -> `HoneyPlayer` | CONFIRMED |
| Scheduled / timer recording from the guide | no schedule strings; no alarm scheduling calls from app classes | no sign |
| Which engine does the recording, and what container it writes | not visible without a decompiler | UNCLEAR |

### 2.7 Movies and Series

| Feature | Evidence | Confidence |
|---|---|---|
| Categories, lists, grid / list toggle, search, sort (same 7 options), show / hide titles | `VodAllDataSingleActivity`, `SeriesAllDataSingleActivity`; shared sort dialog; menus | CONFIRMED |
| Sub-categories | `VodActivityNewFlowSubCategories` and a second-level class are referenced by adapters; the top-level "new flow" class has no reference | LIKELY |
| Movie detail page: rating, director, release date, duration, genre, cast, plot with "read more", Play, Watch Trailer | `ViewDetailsActivity` <- 3 adapters; its layout | CONFIRMED |
| Detail data from TMDB when the panel has none | `ViewDetailsTMDBActivity` <- 2 adapters; TMDB search / cast / genre / person / trailer callbacks; TMDB API base in a helper | CONFIRMED |
| Cast row, and a person page (birth date, birthplace, known for, biography, photos) | `ViewDetailsCastActivity` <- `CastAdapter`; its layout | CONFIRMED |
| Trailer played in-app through a YouTube player | `YouTubePlayerActivity` <- 6 classes; raw YouTube player page | CONFIRMED |
| Series page: seasons, episodes tab, cast tab, trailer | `SeriesDetailActivity` <- 3 adapters; layout with season button and two tabs | CONFIRMED |
| Favourites for movies and series | context menus | CONFIRMED |
| Continue watching for movies and series, with "remove" | tables for movie and series recent watch; menu `menu_continue_watching` | CONFIRMED |
| Resume from last position, and a Restart button in the player | VOD player layout has "Restart"; player keeps a seek-time value. The explicit "resume or start over" dialog is only loaded by an older VOD player class that nothing refers to | LIKELY |
| Next episode button and episode list inside the player | VOD player layout (`next_episode`, episodes list) | LIKELY |
| Autoplay next episode: on/off, and number of seconds | General Settings `autoplay` + `tv_auto_play_in`; key `autoplay_seconds` read by the episodes player. The countdown popup itself is loaded by an older player widget | CONFIRMED (setting); countdown LIKELY |
| "Recently added" with a user-set limit | General Settings `tv_recently_added_limit`; strings | CONFIRMED |
| Cast to Chromecast or open in VLC / MX from the movie context menu | `menu_card_vod` | CONFIRMED |

### 2.8 Multi-screen

| Feature | Evidence | Confidence |
|---|---|---|
| Multi-screen player, up to 4 streams at once | `NSTIJKPlayerMultiActivity` <- dashboard and all four live player activities; four player widgets `NSTIJKPlayerMulti1..4` | CONFIRMED |
| Several screen layouts to choose from, with a chooser popup | 6 multi-player layouts loaded by that activity; `screen_selector_popup` (default + 5 choices) | CONFIRMED |
| Setting: default layout, and whether to show the chooser each time | `MultiSettingActivity` <- `SettingsActivity`; views `showPopup`, `screen_pic` | CONFIRMED |
| Per-tile channel pick, edit, remove | category / channel adapters; menu `menu_multiplayer` | LIKELY |
| Exact layout shapes, and which tile has sound | not determined | UNCLEAR |

### 2.9 Players

| Feature | Evidence | Confidence |
|---|---|---|
| IJKPlayer engine (FFmpeg-based) for live, VOD, series, EPG preview, multi-screen | `libijkplayer.so`, `libijkffmpeg.so`, `libijksdl.so`; IjkMediaPlayer calls from 22 app classes | CONFIRMED |
| ExoPlayer engine also present for live and for movies / series | `NSTEXOPlayerSkyActivity` / `...SkyTvActivity` (<- dashboard), `ExoPlayerMoviesSeriesActivity`; ExoPlayer FFmpeg, FLAC, Opus, VP9, AV1 extension libraries. Which engine a normal user gets, and when, is not visible | CONFIRMED (present); selection logic UNCLEAR |
| Decoder choice: hardware, software, or "native" (Android's own player) | `PlayerSettingsActivity` radios `rbHardwareDecoder`, `rbSoftwareDecoder`, `rbNative`; key `pref.using_media_codec` read by players | CONFIRMED |
| Toggles: OpenSL ES audio output, OpenGL rendering, unlimited buffer | checkboxes `cbOpenSLES`, `cbOpenGL`, `cbInfBuf`; matching keys and IJK options | CONFIRMED |
| Buffer size limit setting | `tv_buffer_size_limit`; key `pref.using_buffer_size` read by players; array with values 1 to 100 | CONFIRMED |
| Choose a player per section: Live, Movies, Series, Catch-up, Recordings, EPG; reset to default | `PlayerSelectionActivity` spinners `spLive`, `spVod`, `spSeries`, `spCatchup`, `spRecordings`, `spEpg`; reset button | CONFIRMED |
| External players: VLC and MX built in as choices, plus add any installed app as a player | package ids for VLC and MX; `ExternalPlayerActivity`, `AddedExternalPlayerActivity`; external player table; `PlayExternalPlayerActivity` <- 14 classes | CONFIRMED |
| Stream format for live: default, MPEG-TS (.ts) or HLS (.m3u8) | `StreamFormatActivity` radios `rbDefault`, `rbTs`, `rbM3u8`; key `allowedFormat` read by players | CONFIRMED |
| Custom user-agent | General Settings `etUserAgent`; key `user_agent` read by the IJK players | CONFIRMED |
| Aspect ratio modes: fit, fill, wrap, match, 16:9, 4:3 | 6 mode strings; button in player layouts; `16:9` / `4:3` constants in players | CONFIRMED |
| Playback speed 0.25x to 2x (movies / series / recordings player) | speed labels as constants in `HoneyPlayer`; `tv_speed` view; key `pref.using_playback_speed` | CONFIRMED |
| Audio, video and subtitle track selection | track dialog layouts with three radio groups; current-track keys in players | CONFIRMED |
| Subtitle font size; "subtitles on by default" setting | key `pref.using_sub_font_size` read by 8 player classes; General Settings `activesubtitle` | CONFIRMED |
| Subtitle delay (+ / - ms) and browse for an external subtitle file | only in a dialog loaded by `NSTIJKPlayerVODActivity`, which no other class refers to | UNCLEAR |
| Online subtitle search | no sign | no sign |
| Audio delay / sync | no sign | no sign |
| Sleep timer, equaliser, remote key mapping | no sign | no sign |
| Seek steps (10 s, 60 s), on-screen brightness and volume sliders, touch screen lock | player layout ids and constants | LIKELY |
| Stream / media information panel | `hud_view`; media-info strings | LIKELY |
| Auto-reconnect on playback error, with a message | one error string used by every player widget | LIKELY |
| Protocols beyond HTTP: RTMP, RTSP, MMS | protocol names in the IJK FFmpeg library; RTMP port and scheme handling in players | LIKELY |
| Codec names found in the bundled FFmpeg builds | IJK build (FFmpeg 3.4 based): H.264, HEVC, MPEG-2 video, E-AC-3, TrueHD, AAC, FLAC, Vorbis, Opus; subtitles SubRip, WebVTT, DVB, DVD, PGS, mov_text, CEA-608. ExoPlayer FFmpeg extension (FFmpeg 4.2 based): H.264, HEVC, MPEG-2, MPEG-4, WMV, AC-3 / E-AC-3, DTS, FLAC, Vorbis, Opus. These are name strings, not a tested decoder list | LIKELY |
| "Play in background" audio | one string | UNCLEAR |

### 2.10 Parental controls

| Feature | Evidence | Confidence |
|---|---|---|
| Parental password (set, change with old / new / confirm) | `ParentalControlActivitity` <- `SettingsActivity`; settings fragment; password tables | CONFIRMED |
| Lock categories, per section: Live, Movies, Series, Radio (and M3U playlists) | one fragment per section; "lock category" strings; lock-status tables | CONFIRMED |
| Listed as a premium feature | purchase screen feature list | LIKELY |
| Per-channel or per-title lock, PIN lockout, automatic adult detection | no sign | no sign |

### 2.11 Settings

All of these are separate screens launched from `SettingsActivity` (each class is referred to by it, and each has its own view ids):

| Setting | Evidence | Confidence |
|---|---|---|
| General: auto-start on boot | toggle `autoStart`; boot receiver `BootStartupActivity` -> `SplashActivity`; key `auto_start_on_bootup` | CONFIRMED |
| General: auto clear cache, and "clear now" | `auto_clear_cache`, `bt_clear_now`; cache-clear counter key | CONFIRMED |
| General: full EPG, subtitles on by default, autoplay next episode + seconds, PiP, auto-play channel in live, EPG in channel list, recently-added limit, recently-watched limit, user-agent | `GeneralSettingsActivity` view ids | CONFIRMED |
| General: app language, 20 languages | `language_array` (English, Polish, Portuguese, Turkish, Croatian, Spanish, Arabic, French, German, Italian, Romanian, Hungarian, Albanian, Korean, Hebrew, Ukrainian, Malay, Dutch, Indonesian, Swedish); language picker view | CONFIRMED |
| Automation: auto-update channels / movies / series every N days; auto-update EPG every N days | `AutomationActivity` checkboxes + day fields; keys `automation_channels[_days]`, `automation_epg[_days]` read at splash, login and dashboard | CONFIRMED |
| EPG: time shift, timeline, sources | see 2.5 | CONFIRMED |
| Time format: 12 h or 24 h | `TimeFormatActivity` radios | CONFIRMED |
| Stream format, Player settings, Player selection, External players | see 2.9 | CONFIRMED |
| Parental control | see 2.10 | CONFIRMED |
| Multi-screen settings | see 2.8 | CONFIRMED |
| Speed test (ping, download, upload against public speed-test servers; shows host location) | `SpeedTestActivity` <- `SettingsActivity`; a speed-test native library; public server-list address in a helper; listed as premium | CONFIRMED |
| VPN: OpenVPN profiles imported from a file or a URL (certificate / .zip), saved profiles, username / password, connect / disconnect, quick tile | `vpn/ProfileActivity`, `ImportVPNActivity`, `VPNLoginActivity`; OpenVPN native libraries and services; VPN tables | CONFIRMED |
| Backup and restore to the vendor's cloud | `BackupAndRestoreActivity` calls cloud storage upload / download / list / remove; it names the app's databases and settings files and a backup zip. Tied to a vendor account | CONFIRMED |
| Local (file) backup | no sign | no sign |
| Device mode (TV / mobile) | see 2.1 | CONFIRMED |
| Check for app update | `CheckAppupdateActivity` <- `SettingsActivity`. Whether it installs or just links is not visible | CONFIRMED (exists) |
| Rate us | `RateUsActivity` | CONFIRMED |
| Theme / colour choice | no sign | no sign |

### 2.12 Account, announcements, billing, ads

| Feature | Evidence | Confidence |
|---|---|---|
| Account info: username, status, expiry, trial flag, active and max connections, created date, logout | `AccountInfoActivity` view ids | CONFIRMED |
| Announcements list and push notifications | `AnnouncementsActivity` <- dashboard; `AnnouncementAlertActivity`; Firebase messaging service | CONFIRMED |
| In-app purchase of a premium version through Google Play, or "pay from website"; premium tied to a vendor account with a device limit and a device-management list | `APPInPurchaseActivity` calls the Play Billing client and is launched from the dashboard, Settings and Search; sign-up / sign-in fields; device list layout | CONFIRMED |
| What premium unlocks, by their own feature list: external EPG sources, master search, picture-in-picture, changing player and player settings, parental control, other settings such as stream and time format, speed test | purchase screen layout. Which of these are actually blocked for free users at run time is not visible | LIKELY |
| Advertising for non-premium users | Facebook Audience Network native ads are requested from the movie / series list adapters and an interstitial from a shared helper; ad layouts; a dashboard "purchase ad-free version" view. Whether ads are switched on in this build is not visible | LIKELY |
| Provider billing portal inside the app (services, invoices, support tickets, buy / renew) | a whole client module (`ServicesDashboardActivity` <- dashboard, invoices, tickets, buy-now). Probably only shown when the provider uses that billing system | LIKELY |

### 2.13 Casting, search, system integration

| Feature | Evidence | Confidence |
|---|---|---|
| Chromecast: cast live, movies and episodes; expanded controller; mini controller; a local web server so local files can be cast | `CastOptionsProvider`; Cast calls from 15 app classes; `ExpandedControlsActivity` <- 13 classes; `CastServerService`; menu items | CONFIRMED |
| Cast queue | `QueueListViewActivity` exists but nothing refers to it | UNCLEAR |
| Master search across live, movies and series (premium) | `SearchActivity` / `SearchActivityLowerSDK` <- dashboard; premium list | CONFIRMED |
| Voice search inside that search screen | microphone permission; Leanback search with speech; `searchable` XML | LIKELY |
| Android TV home-screen channels / Watch Next, widgets | no sign | no sign |
| Deep links into content | no sign (only "open with" for local media files) | no sign |

### 2.14 Leftovers worth knowing about

- ExoPlayer sample screens (`SampleChooserActivity`, a sample media list in assets) are shipped and exported but nothing refers to them. Treat as dead code.
- A string resource gives a different version label from the manifest's 3.1.5.1. I did not resolve which the app displays.

---

## 3. Comparison table

Smarters column: yes (CONFIRMED) / likely / unclear / no sign. Ooustream column: yes / partial / no, with where it is in our repo (paths are under `app/src/main/java/com/ooustream/iptv/` unless stated).

| Feature | Smarters | Ooustream | Note |
|---|---|---|---|
| Xtream login | yes, any server | partial: username + password only, server fixed (`auth/LoginFragment.kt`; CLAUDE.md "Project Overview") | Ours is a single-provider app by design |
| M3U playlist (URL / file) | yes | no (no M3U parser in source) | |
| Local media files / single stream URL | yes | no | |
| Multiple users / playlists | yes | no (CLAUDE.md Deferred #25, #30) | |
| Activation-code login | likely | no | |
| Phone and tablet in the same app | yes (mode switch) | no: TV build; phones use the separate Flutter app (CLAUDE.md "DEVICE CLASSIFICATION") | |
| Live categories + channel list | yes | yes (`livetv/`, `livetv/bleed/`) | |
| List / grid toggle | yes (live, movies, series) | partial: Favorites only (`favorites/FavoritesFragment.kt`) | |
| User sort orders | yes, 7 | partial: Favorites has 4 (`favorites/FavoritesViewModel.kt` `SortMode`); Movies / Series browse by genre / decade (`catalog/BrowseSidebar.kt`); no sort for live channels | |
| Channel search | yes | yes (`livetv/LiveTvFragment.kt`, `search/`) | |
| Global search | yes (premium) | yes (`search/SearchFragment.kt`, `search/SearchRanker.kt`), with ranking and actor search | |
| Voice search | likely | yes (`MainActivity.kt` ACTION_SEARCH; `search/SearchFragment.kt` RecognizerIntent) | |
| Favourites | yes | yes (`favorites/`) | |
| Recently watched channels | yes, with limit setting | yes ("Recent" in `livetv/LiveTvViewModel.kt`); no limit setting | |
| Radio | yes, own section | partial: radio channels play with an audio-only screen (`player/AudioOnlyOverlay.kt`; CLAUDE.md v5.2.4), no radio section | |
| Channel numbers shown | yes | yes (`livetv/bleed/LiveFullBleedScreen.kt`, `epg/guide/GuideRowAdapter.kt`) | |
| Type a channel number to jump | likely | no (no digit-key handling found) | |
| Live preview while browsing | likely | yes (`player/LivePreviewManager.kt`, `livetv/bleed/`) | Ours is off on low-memory sticks |
| Picture-in-picture | yes (premium; device-dependent) | no: manifest sets `supportsPictureInPicture` but no code enters PiP | |
| Grid TV guide | yes | yes (`epg/guide/`) | |
| External EPG sources (XMLTV URLs) | yes (premium) | no: panel EPG only (`data/remote/XtreamApiService.kt`) | |
| EPG time shift (hours) | yes | no | |
| EPG filter: only channels with EPG | yes | no | |
| EPG gap filling when the guide is empty | no sign | yes (`epg/SmartEpgFiller.kt`) | |
| Catch-up | yes | yes (`catchup/`) | |
| Record live TV to storage | yes | no | |
| Scheduled recording | no sign | no | |
| Movie detail page | yes | yes (`vod/VodDetailTvScreen.kt`) | |
| TMDB data | yes (full detail fallback) | partial: episode names and posters (`data/repository/EpisodeNameResolver.kt`) | |
| Cast list | yes | yes (names on detail page; actor search) | |
| Person / actor biography page | yes | no | |
| Trailers in-app | yes | yes (`trailer/TrailerPlayerFragment.kt`) | |
| Continue watching, resume | yes / likely | yes (`home/`, `common/ResumePlaybackHelper.kt`) | |
| Next-episode autoplay | yes, with on/off and seconds setting | yes (`player/BingeCountdownOverlay.kt`); no on/off or delay setting in `settings/SettingsFragment.kt` | |
| Recently added | yes, with limit | yes (14-day window; CLAUDE.md v5.1.0) | |
| Multi-screen | yes, up to 4 | yes, up to 4, 4 layouts (`multiview/`), gated by device capability (`data/UserPlanManager.kt`) | |
| Player engines | IJKPlayer + ExoPlayer + native | libVLC + ExoPlayer "Classic" (`player/PlayerEnginePrefs.kt`, `player/vlc/`) | |
| User picks engine / decoder | yes (hardware / software / native) | partial: Settings > Player picks VLC or Classic; decoder fallback is automatic | |
| Buffer size, OpenSL ES, OpenGL toggles | yes | no (automatic: `player/BufferConfigs.kt`) | |
| Stream format (.ts / .m3u8) | yes | no: live is always `.ts` (`data/model/StreamUrlBuilder.kt`) | |
| Custom user-agent | yes | no: fixed (`player/StreamingDataFactories.kt`) | |
| External players | yes: VLC, MX, any installed app, per-section default | partial: VLC, MX, Kodi or system default, launched from the player (`player/ExternalPlayerLauncher.kt`); no default per section | |
| Aspect ratio modes | yes, 6 | partial, 2: Fit and Crop/Fill (`player/OoustreamPlaybackFragment.kt`, `player/vlc/VlcPlaybackFragment.kt`) | |
| Playback speed | yes, 0.25x to 2x | partial: phone-only hold-for-2x in the Classic player; nothing on TV | |
| Audio / subtitle track picker | yes | yes (`player/TrackPickerOverlay.kt`) | |
| Subtitle styling | font size only | yes: size, colour, background, edge, language, auto-enable (`settings/SubtitleSettingsFragment.kt`) | |
| Subtitle delay / external subtitle file | unclear | no | |
| Audio delay | no sign | no | |
| Sleep timer | no sign | partial: Classic player only (`player/SleepTimerManager.kt`) | |
| Stream stats overlay | likely | yes (`player/StreamStatsOverlay.kt`; VLC stats HUD) | |
| Parental controls | yes: password + category lock (premium) | yes: PIN, category blocking, adult auto-detect, lockout, adult kept off Home (`parental/`) | |
| 12 h / 24 h time format | yes | no | |
| App language | yes, 20 | no: English only (no translated `values-xx` folders) | |
| Scheduled auto-update of channels / EPG | yes (every N days) | partial: automatic cache refresh + "Update Playlist" (`settings/SettingsFragment.kt`); no schedule setting | |
| Auto-start on boot | yes | no (no boot receiver) | |
| Clear cache | yes, plus automatic | yes, manual, keeps user data (`settings/SettingsFragment.kt`) | |
| Speed test | yes (premium): ping / download / upload on public servers | yes: ping + download against the IPTV server (`speedtest/`) | |
| VPN client | yes (OpenVPN) | no | |
| Backup / restore | yes: vendor cloud | yes: local encrypted file export / import (`backup/`) | Different kinds |
| Account info | yes | yes (`account/`) | |
| Announcements / push | yes | no | |
| In-app update | yes (check screen) | yes: downloads and installs (`update/`) | |
| Ads | likely (non-premium) | no | |
| In-app purchase / premium tier | yes | no (QR upgrade link only: `multiview/QrUpgradeDialogFragment.kt`) | |
| Chromecast | yes | no | |
| Android TV home channels / Watch Next | no sign | no (CLAUDE.md Deferred #23) | |
| Deep links | no sign | yes (`deeplink/DeepLinkRouter.kt`) | |
| Personalised home rows / recommendations | no sign | yes (`recommendation/`, `home/`) | |
| Send debug log / crash log to support | no sign | yes (`common/SendDebugLogManager.kt`, `common/CrashLogger.kt`) | |
| Theme choice | no sign | no | |

---

## 4. They have, we don't

Ranked by how much a paying Fire TV customer would notice. One sentence each on what it does; no recommendation about how to build it.

1. **Record live TV.** A viewer starts a recording of the channel they are on, sets a length in minutes and a folder, and plays it back later from a Recordings list.
2. **Playback speed.** Movies, episodes and recordings can be played from 0.25x to 2x with the remote.
3. **More picture shapes.** Six aspect modes including forced 16:9 and 4:3, where we offer Fit and Crop/Fill.
4. **Sort orders everywhere.** Channels, movies and series can be sorted A-Z, Z-A, by channel number, by last added or by rating.
5. **App language.** The whole interface can be switched among 20 languages.
6. **Type a channel number** (likely): number keys jump straight to a channel.
7. **Autoplay controls.** The viewer can turn next-episode autoplay off and choose how many seconds the countdown lasts.
8. **List or grid choice** for live, movies and series, not only for favourites.
9. **Radio as its own section** on the main screen.
10. **Guide corrections the viewer controls.** An hour offset for a guide that is shifted, a filter for channels that have guide data, and the option to add their own guide source.
11. **12 h / 24 h clock setting.**
12. **Start with the device.** The app can open by itself when the box boots.
13. **Picture-in-picture** on devices that support it (premium there).
14. **Chromecast sending** to another screen, and an actor page with biography and photos from the movie page.
15. **Power-user playback settings.** Hardware / software / native decoder, buffer size, audio output and rendering toggles, .ts or .m3u8 for live, custom user-agent, any installed app as the default player per section.
16. **Not relevant to a single-provider app but still gaps on paper:** M3U and single-stream playback, local file playback, several saved accounts with quick switching, a built-in OpenVPN client, cloud backup tied to a vendor account, in-app announcements and push messages, phone mode in the same APK.

Council check on this ranking (the owner's standing method, kept short):
- Opposer: items 1 to 4 are ranked on judgement, not on customer data; our own support history (buffering, crashes, 4K) says reliability matters more to these customers than any item here.
- First principles: a customer notices what they touch every day (picture shape, sorting, speed), then what they miss once (recording), then what they never look for (decoder toggles).
- Expander: several entries are settings on things we already have (autoplay, aspect, sort), so the visible gap is smaller than the list length suggests.
- Outsider: half of their list is paywalled or ad-supported on their side; "they have it" does not mean their free users do.
- Implementer: before acting on any of it, confirm items marked likely / unclear on a running copy (section 6).
- Ruling: treat 1 to 8 as the real customer-visible gaps, 9 to 15 as nice-to-have, and 16 as out of scope for a single-provider app unless the business model changes.

---

## 5. We have, they don't

"They don't" here means no sign was found in this Smarters build.

1. **No ads and no paywalled settings.** Their build carries ad code and a premium tier that, by their own list, covers search, parental control, speed test, PiP, player settings and external EPG.
2. **Zero-setup login.** Username and password only; the server is built in.
3. **Personalised home.** For You, Because You Watched, Top 10, new-episode detection, hero trailers (`home/`, `recommendation/`).
4. **Guide that is never blank.** Pattern and rule-based fill when the provider sends no EPG (`epg/SmartEpgFiller.kt`).
5. **Real episode names** looked up when the provider only sends "S01E01" (`data/repository/EpisodeNameResolver.kt`).
6. **Ranked search with actor / cast search** (`search/SearchRanker.kt`, the cast cache).
7. **Stronger parental controls.** PIN with lockout, automatic adult-category detection, adult titles kept off Home even with parental controls off (`parental/AdultContentGuard.kt`).
8. **Full subtitle styling.** Colour, background, edge style, preferred language and auto-enable, where they show font size only.
9. **Self-healing playback.** Two engines with automatic fallback, a remote kill switch, stall and frozen-picture watchdogs, automatic decoder and audio fallback (`player/PlayerEnginePrefs.kt`, `player/vlc/VlcWatchdog.kt`). Their side shows a generic reconnect message; how good their recovery is cannot be judged statically.
10. **Support tooling.** Send Debug Log with a reference code, crash log viewer, session-death tracking, stream stats HUD, slow-connection tip.
11. **Deep links and system voice search** (`deeplink/DeepLinkRouter.kt`, ACTION_SEARCH).
12. **In-app update that downloads and installs the right build per device** (`update/`).
13. **Local encrypted backup** that needs no vendor account (`backup/`).
14. **Sleep timer** (Classic player only) and **Kodi** as an external player option.
15. **MultiView extras.** Auto-fill from the same category, audio switching between tiles, per-tile stall recovery (`multiview/`). Their multi-screen exists; these details were not visible on their side either way.

---

## 6. Open questions

These need a decompiler (JADX) or a hands-on look at the running app.

1. **What is actually locked for free users?** The purchase screen lists seven premium features; whether Settings, Search, parental control and the speed test are blocked, nagged or fully open without paying is run-time logic.
2. **Are ads shown in this build, where, and how often?** The ad code is called from list adapters, but a server flag or the premium state may switch it off.
3. **Which engine plays what by default?** IJKPlayer and ExoPlayer are both wired to the dashboard; the choice logic, and what "Built-in (Default)", "(Hardware/Software Decoder)" and "(Native)" map to, is not visible.
4. **Is channel-number entry real?** The overlay exists; digit-key handling is inferred.
5. **Subtitle delay and external subtitle files**: present only in a player class nothing refers to. Live or dead?
6. **Resume behaviour** in the current movie player: silent resume, a prompt, or only the Restart button?
7. **Recording**: what does the recording (a stream copy or a re-encode), what file type results, can it run in the background or for several channels, and does it work on Fire OS storage rules?
8. **Picture-in-picture on Fire TV**: the code checks the device's PiP feature flag; whether any Fire TV stick passes it needs a device.
9. **Multi-screen**: the six layout shapes, which tile carries audio, and how it behaves on a 1 GB stick.
10. **EPG**: how long an import takes, how far ahead / back it keeps, and whether catch-up needs the imported EPG first (a string suggests it does).
11. **Activation code, free trial, the provider billing portal, the MAG table and "Refresh DNS"**: enabled in the stock app, or only in provider-branded builds?
12. **Cloud backup**: does it require the paid vendor account, and what exactly is restored?
13. **App update check**: does it download an APK or link out?
14. **Is 3.1.5.1 still current?** The file dates from 2026-08-20; newer builds may add or remove features.
