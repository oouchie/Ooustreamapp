# Lessons

## 2026-06-12 — Live TV "cursor disappears" is a FAMILY of bugs, not one bug (4th incarnation)
v3.5.6 (focus-loss debounce), v3.6.4 (preview focusability), v3.8.0 (preview D-pad dead-end), and now
v4.0.1 (focus not restored on return from fullscreen + focused/selected category styles identical) were
all reported as the same symptom: "the gold cursor is gone."
**Rule:** any change touching Live TV navigation/playback flow must end with the full loop test ON DEVICE:
open Live TV → scroll channels → OK to fullscreen → zap → BACK → *verify the gold cursor is visible and
on the channel that was playing*. Also verify the cursor is distinguishable on every list when it sits on
an already-"selected" item (focused state must differ from selected state by more than a gradient alpha).

## 2026-06-12 — A new screen isn't done until its in-screen context switching exists
User deliberately waited to see if I'd catch that the new TV Guide had no way to switch categories from
inside the guide (entry was category-scoped only). I didn't catch it; they did.
**Rule:** before declaring a new screen complete, walk its full UX loop: every entry point, every
navigation axis, *changing the screen's scope/context from within it*, and every exit. If the screen is
scoped by something (category, profile, date), there must be an in-screen way to change that scope.

## 2026-07-19 — A phone-touch "improvement" bricked every Ooustick; and isTV() code needs isTV() layouts
Customer Ooustick (Allwinner H616) could not leave the Home screen on v4.2.3. Root cause was NOT the
version or the ABI — the box reports `mCurUiMode=0x11` (NORMAL) and declares no `leanback` /
`television` / **`touchscreen`** feature, so `DeviceUtils.isTV()` (which tested uiMode ALONE) returned
false and `sw540dp < 600` made `isPhone()` true. All 72 `isTV()/isPhone()` call sites across 37 files
flipped to touch mode. v4.2.0's `TouchGridSetup.stripItemFocusForTouch()` then set
`isFocusable = false` on every card (10 call sites in HomeFragment) and `MainActivity`'s sidebar was
already TV-gated → no cursor, no menu, stranded. Git-verified: v4.1.0 had no card focus-strip; the
regression is v4.2.0 (`eef9171`).
**Rule 1:** never classify a device by `UI_MODE_TYPE_TELEVISION` alone. Generic boxes don't set it.
Use `!hasSystemFeature(FEATURE_TOUCHSCREEN)` as the discriminator and fail SAFE toward TV — a TV UI is
usable by finger, a phone UI is unusable by remote.
**Rule 2 (the one that bit me mid-fix):** `values-television/` and `layout-television/` are selected by
the **OS from uiMode**, which Kotlin cannot influence. Fixing `isTV()` alone made MainActivity skip the
Material theme while the OS still handed it the *phone* `activity_main.xml`, whose
`BottomNavigationView` can't inflate under Leanback → hard crash at `setContentView`. **If a code path
is gated on `isTV()`, its layout must be gated on `isTV()` too — never on the `-television` qualifier.**
Fix: moved it to `layout/activity_main_tv.xml`, chosen at runtime.
**Rule 3:** before shipping a "phone/mobile UX" pass, ask which shipping devices will be *classified*
as phones. Test on an Ooustick, not just a Fire TV — they take opposite branches.

## 2026-07-18 — Don't report a review's verdict from its in-progress journal
Read a review workflow's `journal.jsonl` while its verify pass was still running, saw only the
finished reviewers, and told the user "all 3 candidates refuted." The real final result was 12
candidates / **4 confirmed** — all genuine bugs in my own new code. Reporting a verification result I
hadn't finished collecting is exactly the No-Assume violation the global rule warns about.
**Rule:** a workflow's authoritative result is its FINAL synthesized return value (the task-completion
notification / the `return {...}` object), never the partial `journal.jsonl` mid-run. Do not state
"reviewed / all clear" until the workflow has actually completed and you've read its final output. If
you must peek at progress, label it explicitly as in-progress, not as the verdict.

## 2026-06-12 — Never read ViewModel identity fields inside launched coroutines
`PlayerViewModel.saveProgress`/`markCompleted` read `streamId` etc. inside `viewModelScope.launch` bodies;
any caller that synchronously swaps identity right after calling them (gapless binge advance; legacy
advance with cached series info) attributes the write to the WRONG content.
**Rule:** snapshot all identity state into locals/an entity BEFORE `launch`.

## 2026-09-26 — Project skills must be `.claude/skills/<name>/SKILL.md`, not flat `.md` files
- **What happened:** "firestick load skill 66" was run from memory and loaded only Ooustream on
  192.168.1.66; IPTV Smarters was skipped until the user corrected it. The `load-firestick` skill
  already said "both apps, always" — but it lived at `.claude/skills/load-firestick.md`, a layout
  Claude Code does not discover, so it never appeared in the skill list.
- **Rule:** When the user names a skill that isn't in the available-skills list, look for it on disk
  (`.claude/skills/`, `~/.claude/skills/`) before improvising. Keep project skills in the
  `<name>/SKILL.md` layout. `ooustream-dev.md` is still flat and therefore still invisible.

## 2026-10-29 — "Remove the block" meant the dialog the customer sees, not a line of code
- **What happened:** the user said "remove the block since most of the series are fhd". I offered
  code-level candidates and removed the device-tier resolution cap. The block they meant was the 4K
  refusal DIALOG ("This is a 4K title — this device can't decode it"), shown in a customer photo and
  debug log they sent afterwards. The cap removal was harmless but answered the wrong question.
- **Rule:** when a user names a behaviour loosely ("the block", "the error", "that screen"), ask what
  the customer sees on screen (or for the photo/log) before offering code-level options. Pick the
  options from the symptom, not from the code I happen to have open.

## 2026-11-29 — Don't identify a stick by `settings get secure android_id`
- **Mistake:** told the owner their report "isn't .82" because `adb shell settings get secure android_id` on .82
  (cd9aa456…) didn't match the report's Device ID (3a6fa453…). It WAS .82.
- **Why:** on Android 8+ ANDROID_ID is per app signing key; the shell's value is not the app's. The report's
  Device ID is the app's own `Settings.Secure.ANDROID_ID`.
- **Rule:** match a report to a stick by model + RAM + version + the crash-log timeline (or ask), never by the
  shell's android_id.

## 2026-11-30 — A watchdog rule verified on a movie is not verified on live TV
- **What happened:** the 8-second "silent connection" reconnect rule was built from a series-episode stall
  and checked on one 35-minute episode. On the owner's stick it then reconnected FOX 5 (live) every
  15-35 s until the error dialog: a live channel arrives in bursts with 8 s+ of no bytes between them
  while the picture plays on. The owner found it, not me.
- **Rule:** any change to stall/reconnect logic gets a run on BOTH a live channel and a file (10 min each,
  count `SOURCE_*` lines) before it goes on a stick someone is watching. A rule keyed on "no bytes for
  N seconds" is for files only unless live data shows the gap never reaches N.
- **Also:** read the full Crashlytics thread dump before designing a fix. The 5.3.1 `vlc_cond_wait` ANR
  looked like a network wait; the dump shows libVLC's audio output thread mid-call during teardown.
