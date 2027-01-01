# Core EQ changelog

Core EQ (`tv.corebuilds.eq`) keeps its own changelog. The repository-root
`CHANGELOG.md` belongs to the icon pack: `tools/prepare_release.py` turns its
`[Unreleased]` section into the icon pack's in-app What's New, so Core EQ notes
must never land there. Releases are `coreeq-v<version>` tags (see
`PUBLISHING.md`).

## [Unreleased]

## [1.15.0] — 2027-01-02

versionCode 31. Built and tested on the computer and on Android TV and phone
emulators. **Nothing in this release has been heard or measured on a real TV
yet**, so start at a low volume the first time.

**Upgrading from 1.14.0 can change your sound.** Where Android accepts it, the
25-band engine replaces the five-band Equalizer, so correction follows your
measured curve more closely. Your profiles and choices are kept, and Auto
loudness stays as it was until you choose the corrected one.

### Changed

- **One Listening screen.** Listening mode and Content type are now one question,
  "What are you watching?": Movies and TV, Everyday, Gaming, Music, or News and talk.
  Pick for me follows the app that plays, and the screen says why it chose what it did.
  Nothing you chose before changes until you change it here. The separate choices for
  anime, sitcoms, documentaries and podcasts are now part of these five.
- **A shorter menu.** Seven items. What this TV supports, the set-up check and picture
  calibration are under Advanced.
- **What this TV supports, in plain words.** It says whether correction works here and
  how many bands it really has, instead of always counting the older five-band engine.
- **Plain words everywhere.** Manual EQ, Extra effects, Profiles and Phone say what each
  setting does without the technical terms. The full figures for a profile are in Details.
- **The phone app matches the TV.** It has the same five choices as Listening when the TV
  has 1.15.0 or later, the same plain words, and shorter steps for pairing and measuring.
- **Set-up check starts with what matters.** The few settings on the TV come first.
  Everything that needs a computer is at the bottom, under its own heading.
- **Home is simpler.** It says what correction is doing in plain words and
  shows one large curve: the measured sound, and the sound expected with
  correction on. The line you are hearing is solid. The switch and "Hear it
  without" sit above it; mode, Night and measuring sit below.
- **Measuring is four short steps.** Pick the room size, sit down, let it
  listen, read the result in plain words. The exact figures, seats, repeats,
  target and range are under More choices.
- **Listen before you decide.** "Listen first" on the result plays a short
  music loop with and without the correction, at the same loudness both ways.
- **The curve is drawn against the target.** The straight line is the sound
  being aimed for. Targets ask for more bass and less treble, so a room that
  was right used to look uneven.
- **Details holds the exact information.** The engine, the bands, the profile's
  full line and the last message moved from Home to Details, one press away.
- **Auto loudness asks before it changes your sound.** If an earlier version
  left it on, it stays as it was (no effect) and Extra effects offers "Use
  corrected Auto loudness". Switching it on now always uses the corrected one,
  and the volume at that moment becomes the output's normal volume.
- **The 25-band engine is used where Android accepts it.** It replaces the
  Equalizer fallback (five bands on many devices), so correction follows the
  measured curve more closely and will sound different after this update.

### Fixed

- **Manual EQ answers faster.** Each press read the same saved sound about ten times.
- **You can pair a new phone.** With one phone already paired, Start pairing hid its own
  code at once, so a new phone only worked after removing the old one.
- **Phone buttons stay put.** A message at the top pushed the buttons down while you were
  tapping, so the next tap could hit the wrong one. Messages now sit above the tabs.
- **Deleting a profile keeps your place.** The highlight jumped back to Delete as the
  question closed. It now stays on the profile that took the deleted one's place.
- **Phone buttons answer the first tap.** The first tap only highlighted a button, so each
  one needed two.
- **Checking your TV no longer stops the correction.** Opening Capability while
  correction was running reset it to six flat bands until something reapplied it.
- **Correction comes back after a restart on Android 15 and later.** Android refused the
  way Core EQ started, so it stayed off until you opened the app. This needs one new
  permission, "special use" foreground service. If Android still refuses, a notification
  says to open Core EQ.
- **The computer permission finds players on Android 14.** Core EQ could not read how
  that version lists them, so it saw nothing playing.
- **The sound follows the app.** With automatic detection on, starting a different kind
  of app often left Bass boost, Loudness and the speech lift set for the last one.
- **The 25-band engine starts.** Core EQ refused its own setup because Android
  marks an unused stage "not in use, enabled", and fell back to Equalizer. The
  protection limiter and Night mode need this engine, so they could not run
  either. Seen and fixed on an Android 14 emulator; not checked on a TV.
- **Auto loudness works.** Since 1.10.2 it gave every band the same gain, which
  the headroom shift removed. It now follows the equal-loudness curve, up to
  +6 dB, and fades out below the speaker's measured roll-off. Everything else
  is lowered by the largest lift, so quiet listening is a little quieter
  overall.
- **One measurement, one profile.** Pressing the button after the automatic
  save no longer adds a second copy.
- **A profile with an unknown target opens.** A file from a newer version could
  close the Profiles screen; it now shows its curve without a target line.
- **A REW import keeps to the range you chose.** It ignored the correction
  ceiling set on the Measure screen.
- **One refusal no longer stops correction of the whole TV.** When Android
  refuses the output-mix effect, Core EQ asks again after 10 seconds, 1 minute
  and 5 minutes, and when the output changes, Core EQ is opened or a
  measurement ends. Before, it waited for correction to be switched off and on.

## [1.14.0] — 2026-11-12

versionCode 30. Holds #474 (listening, profile safety, Home status,
diagnostics), #476 (profile provenance, profile-store preservation and
locking, timing instrumentation) and #478, which carries #464's device-name
fix. Android build, lint and Robolectric pass on the merged tree: 1046 unit
tests in 111 classes, 0 failures; lint 0 errors; the DSP self-test and its 108
parity tests pass; CI installed the APK on two Android emulators (API 30 and
37.0, `google_apis` images, not TV images). **Nothing in this release has been
played, heard or measured on a TV or a phone yet**: emulator installs are not
audio validation, and the hardware
checklist (upgrade, correction and bypass, route switching, Night levels and
the Equalizer fallback, profile actions with the remote, unsaved
measurements, phone pairing and measurement, diagnostics and QR,
cancellation) is outstanding.

**Upgrading from 1.13.2 keeps your sound.** Dialogue boost on becomes Clarity
+2 dB and the night switch on becomes Night: Strong, both with the same bands
and limiter as before; off stays off. Profiles are not rewritten. A profile
this version saves gains a `provenance` object; 1.13.2 drops it on its next
save if you go back.

**Known issue, unchanged:** Auto loudness has had no effect on the sound since
1.10.2. Its band lookup gives every band the same gain, which the headroom
shift removes. Extra effects and Home now say so; the fix changes the sound
for anyone with the switch on, so it is a separate release that asks first.

**What Android does not tell an app:** Core EQ configures an effect, and
Android accepts it and reads it back; Android does not confirm which stream
passes through it. Bass boost and Loudness enhancer are Android's own effects,
outside Core EQ's headroom, and the order Android runs them in relative to
Core EQ's limiter is unknown on every TV. Dolby or DTS sent undecoded to a
soundbar (passthrough) reaches no app effect at all.

### Added

- **Night mode has a Light level.** Night mode is now Off, Light or Strong.
  Light (−6 dB, 3:1, 100 ms release) brings down only the loudest moments;
  Strong is the night switch that shipped before, unchanged. It retunes Core
  EQ's one limiter, adds no gain, and Home says when the Equalizer fallback
  cannot run it.
- **Home says what is applied apart from what is switched on.** A summary
  line names the state: applied by DynamicsProcessing or Equalizer, pending,
  paused while a room is measured, nothing measured for this output, output
  unknown, service not running, or not applied with the TV's reason. A second
  line lists the listening effects switched on. Neither claims a playing
  stream passes through the effect.
- **Profiles can be renamed, duplicated and inspected.** Details lists kind,
  date, output, target, microphone, capture, room, RT60, signal-to-noise,
  corrected range, repeat agreement, manual EQ and notes, and says "not
  recorded" where an older profile lacks a field. A duplicate is independent,
  keeps its mode overlays, and is not made active.
- **A diagnostics summary on Capability.** Built only when pressed and shown
  in full before Copy or Show as QR code: versions, TV model, the output and
  how Android reported it, the profile's kind (not its name), Home's two lines,
  the last service message, how the last measurement ended, and the
  background-work counters. Core EQ sends nothing. Recordings, curves and
  pairing keys are never included. Free-text lines, the profile's output and
  origin among them, are one line each with control characters removed.
  Masking in them is best effort and the screen says so: the names of saved profiles and reported
  outputs (3 characters or longer), IPv4 and MAC addresses, IPv6 addresses
  written in full and hex ids of 16 characters or more are masked. A name
  Core EQ has never seen, a shortened IPv6 address and a shorter id are not,
  so the header says to read it before sharing.
- **Profiles record their origin and which build last saved them.** A TV
  measurement records the build that recorded and analysed the sweep; a
  phone measurement, the TV build that analysed it (the phone does not
  report its own build, and Details says so); a REW import, the build that
  imported it, measured outside Core EQ; a manual profile, the build that
  created it. Rename and duplicate keep the origin; export carries it; import
  keeps the file's origin and records the importing build as the last save.
  Profiles saved before this say "not recorded"; nothing is guessed. An
  origin is a record, not a proof: Details says it is not verified, and an
  imported file's origin is only what the file says. A build version read
  from a file must be a short version number on one line ("1.14.0-rc1"),
  or it reads as not recorded; an origin kind this build does not know is
  shown in Details but not repeated in diagnostics.
- **Core EQ times its own work.** Apply, engine configure, player
  discovery, route probe and measurement analysis, and Home's and Profiles'
  first draw and readiness, each with a count, median, range and how it
  ended, since the process started. In memory only; shown in Capability's
  diagnostics summary and the service's `dumpsys` output, sent nowhere. No
  figure has been read on a TV yet, and none is a performance claim.
- **Extra effects has a Reset.** It turns every effect on that screen off and
  leaves room correction, profiles and manual EQ alone.

### Changed

- **Dialogue boost is now Clarity, Off to +3 dB in 1 dB steps.** Level rows
  step with OK, and Left and Right step down and up. Clarity does not stack
  with Stereo speakers' speech lift or with a Dialogue or House target's
  presence.
- **Profiles shows on screen whether the chosen profile is the one for the
  output in use.** It was a toast. The line says only that, or that the
  output is not identified; whether correction is applying it now is Home's
  answer. The route line and the profile actions sit under the list, so the
  curve keeps its full height.
- **Bass boost and Loudness enhancer say their gain is outside Core EQ's
  headroom.** Android does not report whether its limiter runs after them.
  `docs/CORE_EQ_HEADROOM_AUDIT.md` sets out the whole gain chain.
- **Repeat wording now separates the TV from the phone everywhere.** A
  same-position repeat started on the TV is averaged into the correction when
  its output and microphone match the first sweep (since 1.13.2); a repeat
  from the phone companion is compared only, never averaged. The release
  notes' limits paragraph said no repeat was ever averaged, and the TV
  Measure screen's repeat intro implied the same; both now say which path
  does what. `tests/test_core_eq_update_contract.py` holds the release text.

### Fixed

- **Saving one profile leaves the others as they are stored.** Untouched
  profiles keep every stored field, including ones a newer build added; an
  edit replaces only the fields it changed; an entry this build cannot read
  is kept; and opening, listing or choosing a profile writes nothing.
  Through 1.13.2 every save rewrote every profile from the fields the build
  knew.
- **Delete asks first.** One press of Delete removed a measured profile with
  no way back. It now asks, with Cancel focused, so a second OK does nothing.
  After a delete, focus moves to the profile that took its place, or the one
  above it when the last row went.
- **Back from an unsaved measurement asks before discarding it.** Save,
  Discard or Keep it, with Keep it focused. A finished sweep used to be lost
  to one press of Back.
- **Profiles keeps its place when you come back to it.** The list was rebuilt
  on every return, losing scroll position and focus.
- **Disabled menu rows look disabled.** They used the enabled text colour, so
  a row that did nothing looked usable.
- **A profile made while Android could not confirm the output is saved as
  "unknown output".** Manual EQ and measurements saved it as "unconfirmed",
  a key no route ever matches, so a manual-only curve made then was never
  applied, a repeat sweep counted the route as reported, and a first clean
  measurement could auto-apply on it. Ambiguous outputs were already saved
  as unknown. Profiles saved this way before are left as they are.
- **Saving profiles from two places at once no longer loses one of them.**
  Each save, rename, duplicate or delete reads the whole list and writes it
  back; a phone measurement saved by the companion server while the TV
  renamed or deleted a profile could drop one change. In a test with four
  writers saving 160 profiles, 63 to 67 survived. Every such write now holds
  one lock across the app, and the same test keeps all 160. This was
  possible in 1.13.2 too.
- **A saved profile list Core EQ cannot read is kept, not replaced.** If the
  stored list was not JSON at all, it read as empty and the next save wrote
  a new list over it. The next save now keeps the old text unchanged under
  its own key, in the same write, and Profiles and the diagnostics summary
  say an unreadable list is kept. Nothing repairs or deletes it. Reading
  still writes nothing, and a list with one damaged entry is handled as
  before: the entry stays in place.
- **Home no longer says Off twice.**
- **A device's maker is no longer named twice.** The first supporter test of
  1.13.1 (Samsung SM-S921U with an onn 4K Pro) showed "Connected to onn onn
  4K Pro Streaming Device" on the phone. Core EQ joined `Build.MANUFACTURER`
  and `Build.MODEL` by hand in 8 places, and onn's model already starts with
  "onn". `DeviceName` now drops a maker the model starts with as a whole
  word, so "Google Pixel 9 Pro XL" and "samsung SM-S921U" read as before. It
  covers the TV name on the phone, the phone name on the TV ("Paired to"),
  the recorder in a phone measurement, the device stored in a new profile,
  the setup report and the diagnostics summary's TV line. Saved profiles
  keep the name they were saved with; nothing is rewritten.

### Internal

- `DeviceNameTest` covers whole-word prefixes, all three Unicode
  combining-mark categories and blank inputs. `PhoneCompanionScreenTest`
  checks the onn label on a narrow phone; `ProfileJsonTest` checks new labels
  round-trip and older saved labels are not rewritten;
  `DiagnosticsScreenTest` checks the diagnostics TV line.
  `tests/test_core_eq_device_name.py` holds every call site to the helper,
  including formatting before the pairing and capture length limits, and
  rejects hand-joined maker and model strings. From #464 (which supersedes
  #456: the same production change with more tests).
- `tools/core_eq_device_bench.sh` measures a TV from a computer, outside the
  app. Starts after force-stop and after the Home key, Home and Profiles frame
  statistics, and the timings above, in one report;
  `docs/CORE_EQ_DEVICE_BENCHMARK.md` is the procedure. Each start keeps the
  LaunchState Android reported (COLD, WARM or HOT); a failed, unfinished or
  refused launch is reported as such, not as missing figures, and is not a
  sample. The in-app timings restart with the process, so the report's
  dump covers only what ran after the last force-stop. Not yet run on any
  device.

## [1.13.2] — 2026-11-10

versionCode 29. Android build, lint and Robolectric pass: 912 unit tests (877
before, 35 new), lint 0 errors; the DSP self-test and its 108 parity tests
pass. Not yet run on a TV: the report this answers (a stream that "lags very
much" in WuPlay with Core EQ on, and WuPlay closing) came without a device
model or log, so whether it fixes that TV is unverified until it is played
there. The WuPlay force close has no log yet and is not claimed fixed.
The measurement sweep's audio focus and the same-position repeat average
have not been run on a TV or a phone either; their acceptance record on #466
is outstanding.

### Added

- **A same-position repeat in a TV-started measurement can be averaged into
  the correction.** When its microphone, output and capture metadata match the
  first sweep, the average is computed on the analysis worker, path-gated, and
  the saved profile records it explicitly; refused averages keep the first
  sweep as the correction. Phone-companion repeats are still compared, not
  averaged.
- **Mode's diagnostics count Core EQ's background work.** "Background work
  since Core EQ started" lists route probes, player-discovery dumps, effect
  writes (and writes skipped as unchanged) and correction pauses. The same
  line is in the service log next to each route result, so a regression shows
  up as a number.

### Changed

- **A measurement sweep holds audio focus while it plays.** It asks Android
  for transient focus that lets other media duck rather than pause. If
  another app takes focus mid-sweep, the sweep stops with "Audio focus was
  lost during the sweep. Close the other app and measure again." If focus is
  refused, the sweep does not start.
- **Player discovery dumps at most once every 15 seconds.** With DUMP
  discovery granted, Core EQ made the audio server write out its state after
  every playback change, every few seconds on a buffering stream. It now does
  so at most once per 15 seconds, and looks once more when the window opens,
  so a new player is still found, up to 15 seconds later.
- **A re-apply that changes nothing writes nothing.** The service remembers
  what an effect's bands were computed from (profile, limiter, tone layers,
  A/B side). It skips the write, 25 bands per channel plus a read-back, when
  all four are unchanged and the effect is still its own and enabled.

### Fixed

- **Starting or resuming a stream no longer pauses the correction and opens
  a probe track beside it.** Every time any app started playing, including a
  stream resuming after buffering, Core EQ paused correction, played its own
  silent 250 ms probe track next to the player's and re-applied the effect.
  A player's audio clock can stall on that, and video waits for audio. On
  Android 13 and later Android names the actual media route, so a start is no
  longer a route check; a route that really moves still is. On Android 11 and
  12, where the hint is only the connected devices, a start still verifies the
  route, but quietly (no pause, and the effect changes only if the output
  really moved) and at most once every 5 minutes.
- **No probe track while something else plays.** A probe's answer expired
  after 2 seconds, so player discovery, a re-apply or a volume key opened
  another probe track whenever the last one was older. An answer now stands
  while Android's route hint reads the same as when the probe ran, for up to
  10 minutes; plugging or unplugging a device still re-probes at once. The
  answers that pause correction (UNCONFIRMED, AMBIGUOUS) and failed probes
  keep the 2-second window, because a fresh probe is how they recover.
- **The volume keys no longer rewrite the effect.** With Low-volume bass or
  Auto loudness on, every volume key reprogrammed all 25 bands even when the
  lift had not moved a step. The tone layers held their loudness gains in an
  array, which Kotlin compares by reference, so two identical layer sets were
  never equal. They now compare by content.

## [1.13.1] — 2026-11-05

versionCode 28. Android build, lint and Robolectric pass: 877 unit tests, lint
0 errors. The on-device Keystore test passes on the API 30 emulator in CI
(`OK (2 tests)`). Pairing on a physical phone has not been re-run yet.

### Fixed

- **Phone pairing works.** 1.13.0 could not pair any phone: pairing stopped at
  "Pairing failed: Caller-provided IV not permitted" (reported on a Pixel 9
  Pro XL). The phone encrypts its pairing token with an Android Keystore key
  that chooses its own IV; Core EQ passed one in, and the Keystore refuses
  that. Core EQ now lets the Keystore choose and stores the IV it picked.
- **A phone that cannot encrypt the token no longer leaves the TV paired.**
  The phone used to encrypt the token after the TV had accepted it, so the TV
  spent its one-time code and showed "Paired to <phone>" while the phone had
  nothing saved. The token is now encrypted before the TV is asked. If that
  fails, the phone says the Keystore could not store it and that it stopped
  before asking the TV.
- **A failed save after the TV accepts is reported.** The phone writes the
  token synchronously and checks the write. If it fails, the phone says the
  TV accepted it but the pairing was not saved, and to pair again, instead of
  showing "Phone paired" and losing the token on the next start. The TV's
  side of that pairing is not undone; pairing again replaces it.
- **After updating, pair again.** A phone that tried to pair on 1.13.0 saved
  nothing. On the TV choose Start pairing, then scan the code; the new
  pairing replaces the old one.

### Internal

- `PhoneCredentialStore` takes its key from a provider, so
  `PhoneCredentialStoreTest` runs 8 cases on a software AES key: round trip,
  tamper, wrong key, rediscovery, and a failed seal keeping the old pairing.
- First on-device tests (`coreeq/app/src/androidTest`).
  `PhoneCredentialStoreKeystoreTest` first proves the device's Keystore refuses
  a caller IV, then seals, stores and loads a pairing with the real key. The
  `apk` job builds them as the `CoreEQ-androidTest` artifact, and the API 30
  emulator job runs them through `tools/install_core_eq_on_emulator.sh`.
  - Before each run the script waits for user 0 to be unlocked and for the
    system server to go 30 s without restarting
    (`sys.system_server.start_count`, else its pid).
  - A framework restart under a run (locked storage, a lost service,
    `DeadObjectException`, "System has crashed") earns another run, up to 3;
    any other failure fails at once. A run fails unless `am instrument`
    reports `OK` with at least one test.
  - Not on API 37.0: that preview image's system server crash-loops on the CI
    runner (25 restarts in about 6 minutes on PR #455). Its install check,
    which finishes between crashes, still runs, and now asks again when
    `pm path` meets a broken package service.
- `tests/test_core_eq_phone_pairing.py` holds three rules: no IV is passed to
  Keystore encryption, sealing happens before the TV is asked, and CI still
  runs the device tests.

## [1.13.0] — 2026-11-05

versionCode 27. Android build, lint and Robolectric pass: 869 unit tests, lint
0 errors. Physical phone and TV checks, including the Bluetooth profile card
on the reporting projector, have not been run. See
`docs/CORE_EQ_PHONE_UX_TEST_RUNBOOK.md` for the device matrix.

### Added

- **Phone-first navigation.** Separate Control, Measure and TV tabs keep daily
  controls ahead of setup. The selected tab survives recreation, and a saved
  pairing opens Control. Connection freshness, last-known/offline data, the
  correction switch, stopped service and A/B bypass are distinguished.

### Changed

- **Less setup friction.** QR leads; manual address/code entry is expandable.
  Profile, target and room volume are named choice lists. The selected mode
  has a check mark. Unpair, Forget and replacing a TV require confirmation.
  Capture keeps the screen awake and asks Android to lock orientation.
- **Passive phone connection.** Foreground status checks are read-only, do not
  rebuild controls or steal focus, and never retry a write. TV discovery and
  legacy unauthenticated wake probes no longer open a pairing window; choose
  Start pairing on the TV. Closing the TV phone-link screen still disconnects
  the phone, without switching correction off.
- **The phone companion looks like 1.12's TV screens.**
  - **Type and controls:** the TV's type scale (Title, Section, Eyebrow) and
    pills (gradient primary, cyan-edged ghost). Every control answers a touch
    with a ripple; the TV's focus rings stay for keyboards and D-pads.
  - **Listening mode** uses the TV's Content type chips. The chosen mode is
    filled; offline, the row dims and the last choice keeps a cyan tint. Labels
    shrink to 11sp before they are cut.
  - **Rows that open a list** (profile, target, room volume) are card rows with
    a chevron.
  - **Bottom tabs** carry the rail's icons.
  - **Connected, the connection card is one strip** with Refresh; offline it
    stays the full card with Reconnect.
  - **With a TV saved, pairing folds into "Pair a different TV".**
  - **While measuring, the Measure tab shows only** "Measuring", what to do,
    an 8dp progress bar and Cancel.
  - Every tab and state is checked for text that does not fit on a 320dp phone.

### Fixed

- **Stable profile-status cards.** Playback callbacks no longer invalidate the
  route on every change or feed the silent probe back into itself. The probe
  queues finite silent PCM with media attributes; initial route establishment
  is not a route change. Invalidations cannot be overwritten by stale probes,
  and retry callbacks wait for their own probe completion. An enabled profile
  recovers on its own measured output without the first-measurement auto-enable
  policy blocking it. Short route checks pause effects/status immediately but
  do not flash a warning and reannounce the same profile; settled missing-profile,
  unconfirmed and ambiguous routes have distinct messages. A generic Bluetooth
  label with only device-specific saved profiles is now explained as an
  unidentified device, not a missing/deleted profile; matching remains strict.
  Learned preferences and session discovery cannot bypass output matching or an
  outstanding probe. These paths still require Android/TV verification; profiles
  are not borrowed
  across uncertain routes to suppress a card.
- **No self-sustaining route checks.** Android reports Core EQ's own silent
  probe to its playback callback like any other player. Read as playback, each
  probe scheduled player discovery, and discovery found the 2-second probe
  stale and ran the next one: a probe and an effect reapply about every 3
  seconds with nothing playing (with player discovery granted, on devices
  where correction attaches per app). Reports during a probe and for 500 ms
  after it are now ignored, followed by one look at whether real playback
  started or stopped meanwhile.
- **Latest correction choice wins.** A queued STOP cannot overwrite a newer
  enable. An explicitly disabled correction rejects sticky/late starts and
  RESUME/REAPPLY. A late start still goes foreground for a moment before it
  stops, because Android crashes an app whose service stops before
  `startForeground()`. Route/discovery callbacks from a destroyed service
  instance cannot reapply after a replacement has started.
- **No stale phone commands.** Offline, busy and measurement states share one
  interaction policy, including the previously unguarded mode buttons. An old
  status read cannot overwrite a local command's result; a successful command
  followed by a failed status read is no longer reported as a failed toggle.
  Forget stops discovery before clearing credentials, and cancelled searches
  cannot chain new reconnect attempts from their completion callback.

## [1.12.0] — 2026-11-04

**Nothing below was checked on a TV or a phone.** It runs in the Kotlin
harness (805 tests, including 78 screen checks on the real layouts under
Robolectric at 1920 x 1080 and 40 rail checks), which passes, and lint
reports 0 errors; no screen here has been seen on a device.

- **A rail on every screen.** The nine screens Home listed are now a rail down
  the left of Home, Manual EQ, Extra effects, Content type, Mode, Profiles,
  Capability, Setup, Phone companion and Support, with the current screen
  marked. Up and Down walk the rail and stop at its ends; Right goes into the
  screen, to the control that last had focus; Left from a screen's edge comes
  back to its rail item. Moving from one screen to another closes the one you
  leave, so Back always returns Home. First run, Measure and Display
  calibration stay full screen.
- **Focus opens where you start.** On a box or projector running a phone-style
  Android build, the window starts in touch mode, the screen's opening focus
  was dropped, and the first press of the remote landed on whatever came
  first in the layout. Each screen now marks its opening control the way
  Android falls back to, and asks again once the window is attached. A screen
  never opens on the rail or on a bare scroll area with no ring.
- **Text fits its box.** Profiles' saved list had no height at 540dp (eight
  settings took the whole column) and its last button sat below the screen;
  both are in one scrolling column now. Manual EQ's Room hints, Import and
  band caption were cut short with an ellipsis. Scrolling columns on Setup,
  Profiles and Mode drew past their own edges, over the buttons below.
- **Information panels stay put.** The Extra effects explanation scrolled away
  from the switch it explains; it is now a fixed panel beside the list, and
  when its text runs longer than the panel, Right enters it (the ring shows),
  Up and Down scroll it and Left returns to the switch. Mode's rules panel was
  a focus stop with no ring; it has one. First run's three steps are focusable
  cards, where the only way to scroll them was an invisible focus stop.
- **A new look in the brand's own type.** Outfit (SIL OFL, four weights, licence
  in the APK) for words, monospace for numbers and commands; pills for
  controls, sections for groups. Every focusable keeps the 3dp cyan ring;
  compact controls lift (scale 1.04 over 150 ms) and full-width ones rise
  without scaling, so focus never moves a neighbour. Dialogs use the same
  panel and ring.
- **Setup's Check again says what it did.** It rebuilt identical rows and said
  nothing, so a press looked dead whenever nothing had changed. It now reads
  "Checked again at HH:mm:ss: nothing changed." or how many steps changed.
- **The TV side of the phone companion** has two columns (address and actions
  on the left, the one-time code and its QR on the right) and no selectable
  text: on a TV a selectable line is a stop that does nothing, and the remote
  met three of them before Start pairing.
- **Manual EQ reads the room.** A new *Room hints* row lists what the measured
  correction is doing that a hand-set band should know, and one press applies
  the hints that have something to apply:
  - **Undo** a manual band of 1 dB or more that pushes the same way as the
    correction, when the two together move it 8 dB or more: more than the
    editor's own ±6 dB allows at one band.
  - **Ease** a correction working near its limit at or above the room's
    transition (2.5 dB or more, where the correction may only shape ±3 dB): a
    trim the other way worth about a third of it, 1–2 dB, for at most three
    bands, the largest first. A correction can be right and still sound thin or
    forward to one listener; this is the band most likely to want some back.
  - **Leave** the bands below the transition where the correction moves more
    than 3 dB to it: one caution row naming them, with nothing to apply, because
    a room mode moves from seat to seat and only the measurement knows where.

  A profile with no room measurement says so, and the row opens Measure.
- **The rules behind the hints were rewritten before they reached a screen.**
  1.11.0's guidance answered a correction's cut with a suggested manual cut and
  its lift with a manual boost, doubling what the correction already did. Its
  4 dB rule above the transition could almost never fire, because the
  correction may only shape ±3 dB there, and its transition note had the two
  regimes the wrong way round.
- **One preset suggested for what is playing.** While the correction is running
  and you edit the mode in effect, Manual EQ offers one preset for the playing
  app's content type and the volume: Flat for games and music, Speech clarity
  for quiet dialogue, Low-volume loudness for other quiet listening. Pressing
  the row applies it; pressing it again puts back what was there. It never
  replaces a curve you set or saved by hand, never offers the loudness preset
  while Auto loudness or Low-volume bass already compensate, and never Speech
  clarity while Dialogue boost is on.
- **The line under the bands is written for people.** It used to show the
  screen-reader sentence ("Manual equaliser. Band 5 of 10, 500 hertz, +0.0
  decibels. Use left and right…"). It now reads
  `2 kHz · band +1.5 dB · room correction -3.0 dB · together -1.8 dB`, so the
  band you are moving says what the correction already does there. TalkBack
  keeps the full sentence; the D-pad help moved into the caption above the
  bands.
- **Every target has one name on every screen.** Home and Profiles capitalised
  the stored key, so a B&K 1974 profile read "Bk" and an imported target
  "Custom". The phone companion called the House target "Harman", the name
  Core EQ dropped because it overclaimed. All of them now use the same label
  (B&K 1974, Imported file, House, Olive 2013), and Home and Profiles add the
  word "target" after it.
- **One content-type rule.** The playback service and Manual EQ's suggestion now
  resolve the playing app's content type through the same function, so the two
  cannot disagree.
- **A response reported by two microphones at once is refused, not blended.**
  Android gives each active microphone its own response curve and the capture
  path keeps up to four of them in one list; interpolating that composite
  produced a curve belonging to no real capsule. The list is applied only when
  every usable point carries the same microphone label and Android names no
  more than one active microphone — otherwise the measurement passes through
  untouched and the capture summary says "N mics reported mic response; this
  version applies no composite" (or "1 of N active mics reported mic response;
  this version applies none" when the other mics reported nothing), the same
  fail-closed doctrine as the route probe's UNCONFIRMED. Labels get a per-index
  suffix whenever more than one mic reports, so two mics sharing a description
  can no longer pass as one. Each mic gets an equal share of the 256-point
  budget, and only points inside 20 Hz–20 kHz count against it, so neither a
  long first list nor a second list that opens out of band can hide a mic from
  the guard. One rule, `MicResponse.verdict`, decides for the correction, the
  capture summary and the export notes alike.
- **The applied line states the confidence behind it.** "applied" now carries
  the point count and the frequency span it covers — applied on four points
  versus twelve is a different claim, and the bare word hid it.
- **The capture summary now says so when Android reports no mic response.**
  The result notes, the profile screen and the `CoreEqCapture` log line already
  distinguished "applied" from "too few to apply"; zero reported points — the
  common TV case — printed nothing, which made a legitimate no-op look like a
  silent one. It now reads "no mic-response reported by Android - correction
  is room-only".
- **Stale "provenance only" comments corrected.** `CaptureEngine` and
  `CaptureInfo` claimed the platform mic response is never used to alter the
  EQ; it has been applied via `MicResponse.flatten` since 1.11.0 under the
  minimum-points, span and ±6 dB rules. The comments contradicted both the
  code and each other's file.

## [1.11.2] — 2026-11-04

- **Every AudioEffect write is bounds-checked before the framework sees it.** Band
  indices are validated against the device's own `numberOfBands` and gains clamped to
  its own `bandLevelRange` before `setBandLevel` is called, and the
  `UnsupportedOperationException` (engine unavailable) and `RuntimeException`
  (corrupted state from a leaked instance) that actually occur are caught and logged
  instead of crashing — the CVE-2019-9382 class of bug, closed at application level.
  Every created effect is released exactly once through a guarded release path.
- **Output route is probed the way Google documents, not guessed.** A silent PCM
  `AudioTrack` is started and `getRoutedDevice()` read while it plays, with an
  `OnRoutingChangedListener` (API 24+) watching for HDMI hot-plug or Bluetooth
  changes mid-probe and `getDirectPlaybackSupport()` (API 33+) reporting whether the
  route is a passthrough path that would strip the effect. A probe that reports no
  route is a hard stop — "Could not confirm output route — correction paused. Play a
  test tone to continue." — never a silent fallback. A pause caused by a flapping output is
  held: while the route stays unconfirmable the app keeps answering "unconfirmed" (no repeated
  track opens, no decay to the estimate), and it resumes only when a device event or a
  test-tone re-apply lets a fresh probe confirm a route.
- **The reference DSP flattens the microphone before correcting the room.**
  `tools/core_eq_dsp.py` subtracts a per-remote-model offset table from the raw
  measurement (capped at ±6 dB per band, never extrapolated past the tabulated span),
  warns when the curve carries a MEMS-mic signature (low-frequency roll-off,
  high-frequency peak), and gates auto-apply behind an explicit "mic calibration is
  unavailable — apply anyway?" confirmation. `derive_mic_offset` makes the table
  self-serve: feed it one pink-noise capture taken by the remote mic beside a
  calibrated reference, and it reduces the (mic − reference) difference to 1/3-octave
  bands so the room term cancels, leaving the capsule offset to subtract.
- **The reference DSP can export a hybrid IIR + FIR correction.** 2–4 low-Q IIR
  biquads for room modes below 300 Hz plus FIR taps for the 300 Hz–16 kHz band, all
  inside AutoEQ's safety limits (60–16,000 Hz, −12..+3 dB, Q 1–3).
- **New export: `coreeq_autoeq.csv`** — AutoEQ's native two-column
  `frequency,gain` format, importable by AutoEQ-compatible tools and Poweramp
  Equalizer. The export notes that Poweramp adds +6 dB to AutoEQ graphic gains on
  import. Gains are written to 0.001 dB so fine corrections survive a round-trip.
  The Poweramp parametric JSON export is unchanged.
- **The route probe never runs on the main thread.** The silent-track probe
  opens and stops a real `AudioTrack` and waits ~50 ms for it to settle, so
  `OutputRoute.current()` on main now answers from the cached probe (or the
  estimate, before any probe has run) while the track plays on a background
  executor; auto-apply waits for the confirmed answer instead of blocking or
  guessing. A device change mid-probe is re-probed, not published stale.

## [1.11.1] — 2026-11-02

**Nothing below was checked on a TV, a soundbar or a speaker pair.** 1.11.0 was
never released: its tag build, and every Core EQ build after it until this one,
stopped in the unit tests, because the 1 November features arrived with tests
that did not compile. This APK is the first to carry 1.11.0's four measurement
rules (below) as well as everything here. The Android-free Kotlin harness passes
(647 tests) and lint reports 0 errors.

- **Auto loudness, off by default.** Enhanced audio → Auto loudness restores the
  bass and treble your ears lose at low volume, using the full ISO 226:2003
  equal-loudness curves mapped to the ten EQ bands. It adds nothing at or above
  the output's reference volume, never more than +6 dB per band, and it replaces
  Low-volume bass while it is on. It needs an output whose volume Android reports
  in dB; on any other output the status line says there is nothing to compensate.
- **A measured correction turns itself on once per output.** The first time Core
  EQ sees an output with a correction, it applies it; after that it only
  suggests it, and you turn it on from Home.
- **Core EQ remembers the profile you choose on each output** and prefers it
  the next time that output is in use. Profiles → Learned preferences lists what
  it has learned and clears it.
- **Night mode mentions the time.** With Night mode focused in Enhanced audio,
  the status line says when it is evening (19:00–22:00) or night (22:00–07:00),
  in the TV's own time zone.
- **Six more soundbars get manual-EQ presets.** Sonos Arc, Arc Ultra, Beam
  (Gen 2) and Ray, Bose Smart Soundbar 900 and Samsung HW-Q990C each get Movie,
  Dialogue, Music and Late night: 24 presets. They are drawn from published
  specifications and reviews, and none has been measured by Core EQ. There are
  also two new built-in presets: Smooth mids and Air.
- **Fixed before release.** The tests the new features shipped with had never
  run. Once they did, they found:
  - **Nine pairs of identical presets.** They had the same curve under two names,
    for example Sonos Arc Ultra · Movie, Samsung HW-Q990C · Movie and Sonos Beam
    Gen 2 · Movie. Each one now follows its own model's reviews, so a preset name
    always means a distinct sound.
  - **Bose preset names too long.** They are now `Bose Smart 900 · …` to fit the
    editor's 32-character name limit.
  - **Auto loudness strength (internal).** The +6 dB cap now applies before the
    strength scales the curve; before, half strength gave full compensation once
    the volume was 30 dB down. The app always uses full strength, so nothing
    audible changes.
  - **Room-aware guidance and volume-aware suggestions (internal).** These are
    not yet on any screen. The guidance read the correction's sign backwards,
    calling a 5 dB lift a cut. The suggestion now counts exactly −30 dB as low
    volume.
- **CI.** The workflow is back to the one that built 1.10.1. The debug step and
  full-history checkouts added while the build was red are gone.

## [1.11.0] — 2026-10-31

**Nothing below was checked on a TV, a soundbar or a speaker pair.** Every rule
is new in the Android-free Kotlin harness and covered there, and lint passes. No
sweep has been taken through a remote that reports its response, no refinement
has been offered and refused on a real check, and no music app has been watched
with Stereo speakers on.

- **The microphone's own response now comes out of the measurement.** Android
  reports each active microphone's frequency response
  (`activeMicrophones[].frequencyResponse`), and Core EQ has stored those points
  on the profile as provenance since 1.6.1 — but never used them, so a remote
  that reads 4 dB low at 3 kHz made the room look 4 dB down there and the
  correction followed it. `SweepAnalysis` now subtracts the reported curve from
  the band data before nulls, roll-off and the correction read it, deliberately
  conservatively: at least four valid in-band points or the list is ignored
  whole; no extrapolation past the reported span; and at most ±6 dB per band, so
  a wrong or stale report cannot move the correction further than that. Flat
  metadata is an exact no-op, signal-to-noise still comes from the raw capture
  (the response scales signal and noise alike), and text exports now say
  plainly whether the points were applied or kept as metadata.
- **A check refinement has to prove itself before it earns the button.** The
  check's figures are read twice: as evidence on screen, and as a gate on the
  offer. A proposed step is withheld — with the numbers still on screen, and the
  correction unchanged — when the residual would not drop by at least 0.3 dB RMS
  (one capture of the same room disagrees by more than that), and the worst band
  may not grow by more than 0.5 dB on the strength of one capture's average.
  From +0.8 dB the offer is labelled clearly better.
- **Stereo speakers listens to what is playing.** The +3 dB speech lift exists
  for speech inside a folded 5.1 mix; on Music that speech is not there to
  recover, and the lift would raise the programme with nothing to show for it.
  With Content type's auto-detect (or manual pick) on, Music folds with the bass
  guard alone and the service line says so; every other content type — including
  the fallback when nothing is recognised — keeps the lift whole. Dialogue boost
  is the user asking for speech by name and is never overruled by the guess.
- **The Stereo speakers status line says what is true, not what to ask for.**
  With the "Modify system settings" permission already granted, the setting
  still showed the permission-ask panel (#413, finding 5). The decision is now
  one pure, unit-tested table: with the permission in hand and Surround sound
  still not Never, the line says how to finish by hand — the TV's own menu, the
  ADB line, or switching the feature off and on to retry — instead of asking for
  a permission the user already gave.

## [1.10.1] — 2026-10-31

**Nothing below was checked on a TV, a soundbar or a speaker pair.** The route query
is the one the output label has used since 1.8, the rule around it is in the
Android-free Kotlin harness (green), and no device has been watched with headphones
playing and an optical output plugged in at the same time.

- **Bitstream capability is judged by the output in use, not every port plugged in.**
  `OutputRoute` counted any connected optical output (Android's `TYPE_LINE_DIGITAL`)
  as making a wired route able to carry Dolby or DTS undecoded. With wired headphones
  or an analogue line-out actually playing — an optical port stays connected beside
  them — switching Stereo speakers on still set the TV's Surround sound to Never, for
  an output that only ever takes PCM. On Android 13 (API 33) and later Core EQ now
  asks which devices handle media (`getAudioDevicesForAttributes`, the same query
  behind the output label) and counts only those; where Android names no route, and
  on Android 11–12, the connected-output estimate stands exactly as in 1.10.0.
  This is the decision 1.10.0 deferred as finding 2 of the review, tracked in #413.

## [1.10.0] — 2026-10-30

**Nothing below was checked on a TV, a soundbar or a speaker pair.** The new maths (the
speech lift, the bass guard, the Surround sound decisions and the optical check) is
covered by the Android-free Kotlin harness (572 tests, 10 of them new, green), and lint
passes. Nobody has played a 5.1 film through it, or pressed the new switch with a remote.

- **Stereo speakers, for 5.1 on two speakers.** A new switch at the top of Extra effects,
  off by default, for a 2.0 soundbar or a speaker pair. Folding 5.1 to stereo (Android's
  `ChannelMix`: fronts at 1.0, the centre at 0.707 into both sides, each surround at 0.707,
  the LFE at 0.5) turns the centre channel, where the dialogue is, into a phantom image
  between two spaced speakers, and pours in a bass channel small speakers cannot play. The
  switch answers both:
  - **Speech lift:** +3 dB across 2.2–4.5 kHz, on Dialogue boost's curve. **It is a presence
    lift, not the fold's deficit put back.** ChannelMix mixes the centre into each channel at
    0.707 — 3.01 dB below a front — but the centre is in *both* channels, so a listener between
    two spaced speakers gets +3.01 dB against the same signal from one speaker on axis, and
    0.00 dB in a diffuse field. The fold is level-neutral: it does not under-level dialogue at
    all. What it costs is the image (a comb-filtered phantom that collapses off-axis) and the
    small drivers' headroom where intelligibility lives, and that is what the lift is for. Dialogue boost's +2 dB is not added on top, and a Dialogue or House target's own +2 dB
    is counted, so those get +1 dB. Android gives apps no mid/side stage, so music in that band
    rises with the speech; the note says so.
  - **Bass guard:** −6 dB below half an octave under the speaker's measured roll-off, nothing
    from the roll-off up. Content the speaker cannot play only spends headroom, and the
    protection limiter answered every explosion by pulling the dialogue down with it. A
    manual profile, with no measured roll-off, assumes 80 Hz. It works below the roll-off
    and Low-volume bass above it, so the two never fight.
- **It makes sure Android does the fold.** Dolby and DTS sent to a soundbar as a bitstream
  are folded by the soundbar, where Core EQ never hears them. On an output that can carry
  one (HDMI, HDMI ARC, optical), switching Stereo speakers on sets the TV's Surround sound to
  Never, through Android 12's public `AudioManager.setEncodedSurroundMode`, once the user
  allows Core EQ to "Modify system settings" (the new `WRITE_SETTINGS` permission; the
  screen opens Android's page for it). Switching it off puts the old mode back, but only
  while the setting is still Never: a later choice is never undone. On Bluetooth, USB and
  analogue outputs nothing is changed, because they only take PCM. If Android refuses to
  put the old mode back (the permission was withdrawn), Core EQ keeps it, retries on the
  next visit and says how to restore it by hand. On Android 11, which has
  no public switch, the panel gives the TV menu path and
  `adb shell settings put global encoded_surround_output 1`.
- **The restore is now one tested rule, not two lines in an activity.** Switching Stereo
  speakers off puts the Surround sound mode back only if the setting is still Never, and
  forgets the saved mode only once Android has accepted the write. That rule used to live
  inside `EnhancedAudioSettingsActivity`, where the regression below could not be tested;
  `SurroundOutput.restore` takes the write as a function and returns what is still owed, so
  a refused write (permission withdrawn) keeps the saved mode and retries on the next visit,
  and that path is now pinned by a test that fails without it.
- **The bitstream warning now covers optical and Android 11.** It used to check HDMI on
  Android 12+ only. Optical (S/PDIF) carries Dolby and DTS too, and Android 11 keeps the
  Surround sound mode in a global setting Core EQ can read, so a soundbar on optical and every Android 11 box
  (Shield among them) went unwarned. Home, Setup and the status line now cover both.

## [1.9.0] — 2026-10-28

**Nothing below was checked on a TV, a phone or a soundbar, and no display was measured
with a colorimeter.** The new maths — the TV-equaliser mapping, the manual presets, the
gamma and PQ codes behind the test patterns — is covered by this repository's Android-free
Kotlin harness (183 cases, 16 classes, green) and ships in CI's `testDebugUnitTest`. CI also
compiled the changed activities and `TestPatternView`, linted them, and installed and
launched the app on the API 30 and 37.0 emulators — the screens build and open — but nobody
has typed a value into a television's sound menu, looked at the new patterns on a panel, or
pressed the new buttons with a remote.

- **Twelve generic manual presets, each with a sentence saying what it does.** The manual EQ
  used to be mostly product presets, which is no help to somebody with speakers Core EQ has
  never detected. `ManualEq.BUILT_IN_PRESETS` now carries Flat plus eleven shapes that make no
  claim about anybody's hardware — bass lift, speech clarity, less bass, night quiet, warm,
  bright, podcast, sibilance tame, small-speaker body, remove boom, low-volume loudness — and
  the preset picker shows the description on a second line, because "Warm" is a mood, not an
  explanation. A preset is a tone, never a correction; the descriptions say so.
- **The TV's own sound equaliser gets real numbers now.** Most televisions will not let Core EQ
  near the built-in speakers, but all of them have a sound menu with a graphic equaliser in it:
  five bands at 100 Hz / 300 Hz / 1 kHz / 3 kHz / 10 kHz at ±6 dB on most Samsung and LG sets,
  seven bands at 125 Hz–8 kHz at ±12 dB on a Sony running Google TV. `TvSoundEq` maps any curve
  onto those grids by sampling it at the menu's own centres — **Manual EQ → "Show these as TV
  settings…"** shows the result and can export it as a text file.
- **Three things the mapping refuses to pretend.** A band outside Core EQ's trusted 40 Hz–8 kHz
  is reported as "—" with the reason, never as 0 dB, because 0 dB reads as "leave the treble
  alone" and that is a recommendation the app has not earned (the Samsung 10 kHz slider is
  therefore always "—"). A value the menu cannot accept is clamped and the wanted value is
  printed next to it. And the report says what the numbers are not: the sliders are far wider
  than Core EQ's filters, their shape is unpublished, and the result is a starting point to
  adjust by ear.
- **The capability screen's TV export was writing a layout no TV has.** It built a five-band
  file from a guessed 60/230/910/3600/14000 Hz layout on hardware that reported nothing. It now
  writes the `TvSoundEq` report for both known grids, sampled from the curve the correction
  actually asks for — not the headroom-shifted one the service applies, because a television's
  equaliser has no preamp and shifting it would leave a shape the menu cannot express.
- **The calibration guide asks instead of lecturing.** `DisplayCalibrationActivity` was a fixed
  list of ten patterns with one paragraph each: everybody got the same text and nobody was told
  what to do when it looked wrong. It is now a ten-step walkthrough from `CalibrationGuide` —
  picture mode, overscan, black, white, gamma, colour, sharpness, motion, uniformity, HDR, record
  — where each step offers the answers a person can actually give ("the outer marker is cut
  off", "the whole screen glows grey", "the top row stutters"), shows the advice for the one
  chosen, and sends Next to the repair step that answer named.
- **It also says which faults are not settings.** Motion smear is the panel's response time,
  blotches are dirty-screen effect, and a 1080p interface on a 4K panel is Android's own UI
  resolution. Sending somebody to a picture menu for those is worse than telling them the truth,
  and the guide says it before they spend an evening on it.
- **The display is described from what Android reports, above the first step.** Resolution,
  refresh and HDR types come from `Display`; the notes turn them into consequences — this mode
  is not a multiple of 24, so 24p material will judder unevenly; this display reports no HDR, so
  the HDR pattern is a grey ramp here, and if the TV does support it the input's enhanced mode
  is the usual reason Android cannot see it. Nothing here is guessed from the model name.
- **Four test patterns were lying, and are fixed.** Black level used one-code steps (0…15) — a 6%
  range in which bars 0 and 1 are the same colour on every panel, so "make bar 2 visible" could
  not be followed; it is now two codes apart, 0…30, each labelled. White level stepped by one
  code from 240 and put sixteen indistinguishable bars on screen; it now runs 200…255 with the
  top at 250/253/255. Gamma drew `255·0.5^(1/γ)`, which put the γ2.4 patch at code **191** — a
  near-white square on a 128 field, making every display look like γ1.8; patches are now derived
  from the display's transfer, with a power-law row (γ2.2 → 128, γ2.4 → 120) and a BT.1886 row
  that includes the standard's black offset (γ2.4 → 123). HDR drew six hand-picked greys and
  claimed PQ tracking; it now draws real ST.2084 codes (100 nits → 128, 1000 nits → 192) and
  says on screen whether the output is actually HDR.
- **Three new patterns, and sizes in dp.** 24p judder (a marker stepped at 24 updates a second
  against one at 60), motion resolution (gratings dragged at three speeds) and a device-pixel
  grid, which together cover the part of a display no picture menu can change. Pattern text and
  zones are now in dp, so a 4K panel no longer gets a 28-pixel label the size of a pinhead; the
  two places where a device pixel is the point — the sharpness 1-pixel zone and the pixel grid —
  still use one.
- **The pattern arithmetic is testable, and tested.** It moved into `DisplayMath` (pure Kotlin,
  no Android imports) so `DisplayMathTest` can pin it. Its first run failed twice for real
  reasons: the white ladder contained 252/253/254, which are one code apart, and BT.1886 turns
  out to be *brighter* than the plain power law because the black offset lifts mid-grey — not
  darker, as first assumed. Both were fixed in the model, not in the assertions.
- **Tests.** 40 new Kotlin cases across four files (`ManualPresetsTest`, `TvSoundEqTest`,
  `CalibrationGuideTest`, `DisplayMathTest`) in the Android-free harness, which now runs 183.
  They include the cases that would have caught the old behaviour: a gamma patch that must not be
  the old 191, a ladder whose adjacent bars must stay separable, a refused TV band that must not
  read 0 dB, and a clamp that must print what it wanted.

## [1.8.0] — 2026-10-28

**Nothing below was checked on a TV, a phone or a soundbar, and no acoustic
measurement was taken for this release.** The refinement arithmetic is covered
off-device by `CorrectionRefinementTest` (in this repository's Android-free
Kotlin harness, and in CI's `testDebugUnitTest`) and by the Python reference in
`tools/core_eq_dsp.py`. CI also compiled `MeasureActivity`, linted it and
installed and launched the app on the API 30 and 37.0 emulators — the screen
builds — but the new button has not been pressed on a device.

- **The check sweep now changes the correction, if you let it.** *Check correction* has always reported three numbers and stopped: the room alone, the residual the correction should leave, and what the check actually heard. The difference between the last two is the useful part — band by band it says which way the correction was wrong — and a new **Use the check to refine** button offers to apply it. It is never applied on its own: the button appears only after a scored check, the correction on screen changes only when you press it, and Save keeps whatever is on screen. Check again afterwards to see whether the refinement helped; Save without pressing it and the check is evidence and nothing more, as before.
- **Seven rules decide how far one check is believed.** The step is taken only on bands both sweeps can speak for (the same mask the figures on screen use); its weighted mean is removed first, so a check taken at another volume refines *shape* and not level; it is scaled by the weaker of the two sweeps' per-band confidence; a band can relax toward 0 dB but never change the direction the first measurement justified, and a band left at 0 dB is not touched; a lift needs a deficit the check itself heard at least 0.5 dB deep and must not sit on a cancellation the check found; the correction's own budget still applies — through the same `budgetEnvelope` the curve is clamped by, so the seat bass cap cannot be exceeded by the back door; and one band moves at most **3 dB**, slope-limited, with steps under 0.1 dB dropped rather than spending a filter on them. `docs/research/core-eq-closed-loop-refinement-2026-10-28.md` records why each exists.
- **The "before → after" figure starts from what the check heard, not from the old measurement.** Once the two disagree the older curve no longer describes the room, so the refinement is predicted from the check's own residual plus the step. The result card says how many bands moved, by how much, what the residual is expected to become, and how many bands the rules refused to move — so "the check disagreed and nothing was done about it" is visible rather than silent.
- **A refinement is not offered across a changed chain.** If the check's microphone, output, target or room setting differed from the measurement's, the check is still scored and still says so, but no refinement is offered: it would move the correction on evidence that does not describe the same measurement. The same line explains it.
- **`Correction.budgetEnvelope`.** The per-band floor and ceiling the curve is held to is now one function, used by both the corrector and the refinement. Two copies of that arithmetic would be two chances to disagree about how much bass a correction may lift.
- **Tests.** Fourteen new Kotlin cases and twelve in the Python reference, plus three new constants pairs held to the reference by `tests/test_core_eq_parity.py`. The rules are pinned by tests that fail without them: removing the level re-centring, the sign rule, the deficit guard or the shared-band mask each breaks a named case. The two implementations are held to one room — the same fixture prints −2.0080 dB at 100 Hz in both.

## [1.7.1] — 2026-10-27

**Nothing below was checked on a TV, a phone or a soundbar.** The correction
arithmetic is covered by the off-device unit suite and by the Python reference
in `tools/core_eq_dsp.py`; the phone-companion screen needs the Android SDK, was
not compiled here, and has not been run. No acoustic measurement was taken.

- **A cancellation is no longer boosted behind a report that says it wasn't.** The corrector refused nulls and minimum-phase-gated bands on the raw curve, and then two later steps moved every band: the slope limiter, and — decisively — the re-centring pass, which adds one constant to all of them. In a room that is hot against the target the correction mean is negative, so re-centring lifts the whole curve, and a null that had been zeroed came back at **+2.2 dB** and a gated band at **+3.0 dB** — in the same result that told you `63 Hz · deep null · not boosted`. Both refusals are now re-asserted on the finished curve, after every step that can move it, in the app and in the reference. Found while making the corrector smarter; the new tests fail on the old code with exactly those numbers. Not measured in a room.
- **Bands are trusted by degrees instead of all-or-nothing.** A band 0.1 dB over the 10 dB signal-to-noise gate used to be corrected in full and a band 0.1 dB under it left at zero, so two sweeps of the same room could disagree by the whole correction. Trust now ramps from nothing at the gate to full at 20 dB over it, and the correction is scaled by it: a marginal band asks for less rather than being switched on or off. The gates still decide *whether* a band may be touched.
- **A second seat buys more bass correction, and a third buys none.** Below the transition the bass lift was capped at +2 dB for one seat, because one seat cannot tell the room's dip from that chair's. When two or more seats were averaged that evidence exists, so the cap rises to **+3 dB** — still far below the +6 dB ceiling, because the microphone stays uncalibrated either way. The result card and the saved profile now state the budget that was actually used.
- **The phone companion can be driven with a D-pad again.** Every control on that screen is built in code, and a `Button` constructed in code is *not* focusable the way one inflated from a layout is — so the screen had no focus targets at all and nothing ever requested initial focus. On a phone that is invisible; on a remote the cursor has nowhere to land and the first press is swallowed. It matters beyond phones: Home sends **any** device without `FEATURE_LEANBACK` straight to this screen, so a TV box or projector running a phone-style Android build lands there with a remote in hand. The button builder now sets focusable/clickable, the screen places the cursor when it opens, moving it into the remote panel when that appears, and the scroll container hands focus to its children instead of holding it. **The screen was not compiled or run here** — the properties are pinned by `tests/test_core_eq_companion_focus.py`, which fails on the previous source.
- **A per-band audit for the refusals.** `CorrectionReport.gateViolations` reports any band whose gate and whose applied gain disagree. The wording still describes the gate, as before; this is the check that says whether the curve kept its promise.
- **Tests.** Eight new Kotlin cases on the curve (the two leaks above, the general "every refusal survives the finished curve" case, the confidence ramp, its NaN/unreadable handling, half-trust halving a gain, and the seat budget) and eight in the Python reference, plus the companion-focus contract above. Two new constants pairs are held to the reference by `tests/test_core_eq_parity.py`.

## [1.7.0] — 2026-10-25

**Nothing below was checked on a TV, a phone or a soundbar.** Every figure and
behaviour here comes from the measurement chain's own unit tests (478 tests,
54 classes, green in the repository's Android-free harness), from the Python
reference in `tools/core_eq_dsp.py`, or from published specifications. No
acoustic measurement of any description was taken for this release.

- **You can now set how far up the correction reaches.** Measure has a **Correct up to N Hz** button under Target: 500 Hz, 1 kHz, 2 kHz, 4 kHz or 8 kHz (the default, full band). The ceiling can only narrow the band — it is capped at 8 kHz and by the remote's own measured bandwidth edge — so it cannot be used to correct where nothing was heard. Bands above the ceiling are left at 0 dB, and a ceiling that would leave nothing to correct is refused with the reason instead of failing inside the curve maths. The choice is saved with the profile and named in the parametric export's header. **Known limit:** the phone-companion capture path analyses at the full band; the ceiling is a choice made on the TV's Measure screen and is not yet carried in the companion request. The point of it: above a few kHz a phone remote's microphone, not the room, is what the curve describes. Not tested on a TV.
- **The result card says why each band was left alone.** Under the summary, the Measure screen now lists the largest corrections and the skipped bands with their reason — `63 Hz · deep null · not boosted`, `315 Hz · cut 4.2 dB`, `above 4 kHz · not corrected` — plus anything the room itself is doing that EQ cannot fix: bass decaying more than 1.4× longer than the midrange, a broadband decay above 0.6 s, or a sweep less than 30 dB above the noise floor. The text is derived from the saved result only, so it cannot disagree with the correction that was applied. It is descriptive; it does not change anything. REW imports get the same list, without the phase and noise reasons they cannot measure.
- **The "corrects X–Y kHz" line was wrong whenever a ceiling applied.** It reported the top of the *measurement*, not the top of the *correction*. It now reports the band that was actually corrected.
- **The parametric export always names its correction band, and now names the right one.** A profile exported with no filters (the case where a reader most needs the band) used to get only `# Core EQ: no filters`; it now states the band too. `correction_range_hz` in the profile JSON was written as 40 Hz–8 kHz unconditionally and never read back; it now carries the band that was actually corrected and reloads as the profile's ceiling.
- **A/B switch on Home, and it does not cheat.** One button, visible only while correction is on, alternates between the correction and a loudness-matched bypass; its label names the state you are not in (`Hear it without correction` / `Back to corrected`). The choice is a stored preference the service reads for every session it corrects, so it survives the activity being recreated, and it re-writes the held effect's band gains rather than releasing and recreating it, so the switch does not drop audio. Both sides come from the same fit path (`BandMapping.AbSide`), and the bypass sits at the mean of what the correction **actually applies** — after the headroom shift, so it is not one preamp louder — never above 0 dB, so it cannot clip, and clamped to the backend's own gain range like any other curve. **The two halves are not equally proven:** `BandMapping` and the switch's own rules (`CorrectionSwitch`) are covered by the harness — side equivalence, level match, range clamp, and what happens across a correction off/on cycle — but `EqService`, `DynamicsProcessingEngine` and `MainActivity` need the Android SDK, were not compiled by this suite, and the button has not been run. Not tested on a TV.
- **JBL Bar 2.0 · Everyday preset.** A six-band starting point for the bar's published 70 Hz–20 kHz (−6 dB) response: +2 dB at 125 Hz, −1 at 250, +1 at 2 kHz, +1 at 4 kHz, −1 at 6.3 kHz, −1.5 at 8 kHz. Nothing is asked for below 70 Hz, and its peak boost of +1.7 dB is deliberately small so it stacks on a measured correction without eating the headroom. It is now the first preset for that model and the one the name match selects. Written from the spec sheet and published reviews; it is a starting point, not a measurement.
- **"JBL Bar 2.0 · Open stage" is now "· Air".** The filters are unchanged. No EQ setting widens a stereo image, so the name no longer says it does.
- **Honest in-app text.** The Content-type screen's per-type descriptions now state what those types actually do — a BassBoost of 0–600 and a LoudnessEnhancer of 0–400 mB, sized for intelligibility — instead of implying a per-type equalisation curve. Likewise the ContentType KDoc no longer describes target curves that were never applied.
- **`UseCaseTargets` deleted.** Ten curated curves and a box-shape helper, 604 lines, with no runtime consumer: `Targets.targetCurve` is the only curve the app applies. Its `boxShape()` also had a real defect — a 1.0 → 0.0 step between 2100 and 2200 Hz, 1.000 dB in a single 1/24-octave step against 0.130 for the `Targets.boxDb` bell used in practice. Removing it removes the trap rather than mending dead code. `ContentType`/`ContentTypeRegistry` stay: they are live through `ExtraPlan.of()`.
- **`Targets.PIVOT_HZ`.** The 630 Hz normalisation point the target curves have always used is now a named constant instead of a literal repeated in four functions.
- **Bad input is refused where it enters, not deep inside the maths.** The correction curve, both smoothing helpers, the slope limiter and both analysis entry points now validate their arrays, frequencies, sample rate, sweep length and filter count up front. A mismatched array used to surface as an `ArrayIndexOutOfBoundsException` from a smoothing loop; it now names the actual problem.
- **Tests that run the DSP instead of describing it.** New suites cover the correction curve (slope limit, edge taper, null handling, cut-only mode), the peaking fit (budget, determinism, preamp, out-of-budget inputs), target-curve shape, the per-band report, the loudness-matched bypass, the ceiling end to end (import → saved profile → exported header), and the shipped soundbar presets as *curves* rather than as lists of numbers. Ten test files that already existed but had never been compiled by the harness now run (85 tests), among them the output-route association (`OutputRouteTest`, 20) and the soundbar preset matching (`HardwarePresetsTest`, 17) — which is how a preset count that had silently gone stale was caught. The harness's `org.json` stand-in gained the indexed `JSONArray.put` the real class has. `ResourceReferencesTest` now resolves every `@kind/name` in `res/` and every `R.kind.name` in Kotlin against what the app actually declares — the check aapt2 performs at link time and the one thing this harness otherwise cannot see, since none of the UI sources compile without the SDK.

## [1.6.1] — 2026-10-25

### Added

- **Optional MediaSession-based app identity for mode rules.** Content modes can use Android's user-granted Notification access to read active media-session package names and `PLAYING`/`BUFFERING` state when DUMP is unavailable. Core EQ never reads notification text or metadata and never uses this source to create an audio effect or infer the output route. Unknown/conflicting playback still falls back to Everyday. The Mode screen and Setup check explain the consent and limits; manual modes remain available without either identity source. While correction runs, Android's active-session and per-controller playback-state callbacks trigger debounced refreshes; the callbacks do not inspect metadata or control playback.
- **First-install welcome and guided setup.** A new TV install gets a one-time, remote-friendly guide to choose the output, measure the room and review the first correction. Upgrades are not interrupted. It explains that a first GREEN result may turn correction on automatically, that ADB is optional for core measurement/manual modes, and that TV firmware may refuse optional permissions. Setup now links directly to Google's official Platform-Tools and explains common `adb` not found, unauthorized, offline, port and DUMP-denied cases. No command is run by Core EQ; the user copies and reviews each command.
- **Playback identity diagnostics.** The Content modes screen distinguishes DUMP and MediaSession access, shows whether the persisted player snapshot was complete, and displays the mode decision context. It states that Android does not report snapshot freshness and that package/state identity does not establish audibility, physical output route, or effect coverage.
- **Portable Core EQ profile exchange.** Profiles export and import the versioned `corebuilds.core-eq/1` JSON format, including mode overlays and measurement provenance. Import is reviewed before saving and gets a new local profile ID; imported measurement metadata does not claim qualification on a different device/output.
- **Poweramp preset JSON export.** Profiles can be exported as a Poweramp-style preset JSON file, in addition to the existing AutoEQ/Equalizer APO text and Poweramp JSON import paths. The UI labels the unversioned filter-code mapping as best-effort; AutoEQ/Equalizer APO text remains the safer cross-version interchange path. Poweramp Equalizer installation on Android TV is not required.

## [1.6.0] — 2026-10-24

**Known limits (beta).** Read these before relying on Core EQ.

- **No hardware qualification.** Correction has been checked on the emulator and in CI only. Audio paths, acoustic response and microphone calibration have not been checked on a TV or phone.
- **Auto-apply changes audio.** The first clean (GREEN) measurement per output kind is applied without a tap. Switch it off or switch back in Profiles if a correction sounds wrong.
- **Imported targets are limited to +6 / −12 dB**, held to the same budget as a correction.
- **Phone pairing and discovery are untested on real networks and devices.** Mesh routers, guest Wi-Fi and some QR scanners may fail. A failed pairing is visible; the code is required every time.
- **The imported target curve is held process-wide.** It is only changed on the Measure screen, and each saved profile keeps its own copy.
- **Preset soundbar tones are starting points** from spec sheets and reviews, not measurements.

- **The Home badge says when correction is on.** While correction is switched on and no playback is reported, the badge reads `ON · WAITING FOR PLAYBACK` in cyan instead of the grey `STANDBY`. The playing and not-applied states are unchanged. Not tested on a TV.
- **The on-screen card's display time is yours to set.** Profiles has a **Card on screen** button that cycles 1 to 10 seconds (4 by default). It applies to the applied-profile card and the test card. Not tested on a TV.
- **Tone presets for more soundbars.** Samsung HW-Q800H (and F), Sony Bravia Theatre Bar 6, LG S80TR and JBL Bar 1000 MK2 now have Movie, Dialogue and Music presets. They are picked by the output's product name, as the JBL Bar 800 presets are. They are starting points written from spec sheets and listening reviews, not measurements by Core EQ, and they sit on top of the measured correction. Not tested on the soundbars.
- **A phone that finds the TV opens its pairing code.** While the TV's Phone link screen is open, a phone that searches and finds the TV asks it to show its pairing code. The request carries no code and grants nothing: pairing still needs the code on the TV screen. The TV accepts at most one such request every five seconds, and ignores them once a phone is paired. Any device on the same Wi-Fi can send that request, so a stranger can make the code appear on the TV, but cannot pair without it. Not tested on a phone and TV.
- **Target files with decimal commas.** A line such as `20,5 -3,2` (decimal commas, space-separated) is now read as 20.5 Hz at −3.2 dB. It was read as 20 Hz at 5 dB before, with no error.
- **Measure up to three seats and average them.** After a sweep, Measure has a **Before you save** card. **Add a seat (2 of 3)** sweeps again from another place a head goes, and the seats are combined into one correction. Each band is the energy mean across seats, the same `average_measurements` the Python reference uses, so a dip at one chair cannot cancel a peak at another. The averaged curve then goes through the same correction as one seat: nulls and roll-off are read again from the average, a band is corrected only where every seat measured it cleanly, it stops at the narrowest seat's bandwidth edge, and the bass lift keeps the single-seat 2 dB cap. With three seats, one whose 300 Hz–3 kHz response sits more than 4 dB RMS from the other two is left out and named on screen. A seat measured through another output or remote is refused rather than averaged. The saved profile notes the seat count and any seat left out. Phone-mic measurements stay single-position. In a synthetic test, a peak only one of three seats hears is cut at least 1.5 dB less than that seat alone would cut it, while a peak all three hear is cut as deeply as before.
- **Check the correction before saving.** **Check correction** plays the sweep again through the correction on screen. The correction runs on an audio session of its own while the service stays suspended, so the sweep is corrected exactly once, whether or not the service reaches that output. Three figures appear under the graph, all against the target: the room alone, the residual the correction should leave (predicted), and what the check sweep actually heard. A green **CHECK · CORRECTION ON** trace is drawn too. Bands the correction deliberately leaves alone (nulls, non-minimum-phase bass, noisy bands, outside the floor and bandwidth edge) are not counted. The check changes nothing and saves nothing by itself; if you then save, its figures go into the profile's notes. It is descriptive, not a pass/fail. It needs DynamicsProcessing; a TV that refuses it gets "Check not run" with Android's reason.
- **The TV keeps the same phone-link port.** The listener used to take a new random port every time the phone link opened, so a paired phone's saved port was always stale: every reconnect failed once ("connection refused") and then relied on mDNS, which never answers on a network that blocks multicast (guest Wi-Fi, AP isolation, some mesh systems). The TV now listens on port 29517 every time, and falls back to a random port only when another app holds it, with mDNS and the QR finding it as before.
- **The first QR scan on a phone downloads the scanner instead of failing.** Google's code scanner is a Play services module that downloads on first use, and until now that first scan failed with "QR scanning is not available on this phone". The phone now checks for the module, downloads it with "Downloading the QR scanner…", then opens the camera. "Not available" now means Play services really could not provide it.
- **Target files: REW house curves and CSV too.** Besides GraphicEQ, the import reads one point per line, frequency then gain, split by spaces, tabs, commas or semicolons (REW house curves, AutoEq target CSVs). Header and `*` / `#` comment lines are skipped, a decimal comma works when columns are split by `;` or tabs, and extra columns are ignored. Points outside 20 Hz–20 kHz are left out with a note instead of refusing the file, and files with more than 256 points are resampled to 256 instead of refused. A number that does not parse still rejects the file.
- **Imports work on TVs without the system file picker.** Many Android TV, Google TV and Fire TV builds have no DocumentsUI. The REW, target and Manual EQ imports now fall back to any installed file manager (`ACTION_GET_CONTENT`), and only say there is no picker when neither exists.
- **Phone remote actions ask for local-network access first.** Correction on/off, modes, profile changes and measuring now request the Android 17 local-network permission like Find, Pair and Connect do, instead of timing out after 5 s with "connect timed out" when it was denied.
- **TV search survives a quick second search.** A search started while the previous one was still resolving a TV could find Android's resolver busy and drop that TV ("No Core EQ TV found"). It now retries that lookup twice, 300 ms apart, and a finished search releases the resolver (Android 14+).

- **Auto-apply once per output (new, changes audio).** The first GREEN-quality measurement for each output kind is saved and applied without a tap. Later measurements, weaker recordings, and outputs Android does not name are only shown. Hardware qualification is not done, so check the first applied correction and switch back in Profiles if it sounds wrong.
- **Import a target curve on the TV.** Measure has a new **Import target file (GraphicEQ, REW, CSV)** button. The file is read as a target normalised to 0 dB at 1 kHz and held to the same +6 / −12 dB budget as a correction. Choosing a built-in target again returns to it. The imported curve is saved on the TV. Profiles saved with it are recorded as `custom` and keep their own copy of the curve (`target_points` in the profile JSON and the backup), so Profiles still draws the target each one was corrected towards after another import or a restart. The phone companion still uses built-in targets only.

- **Pairing QR lists up to three TV addresses.** A TV with more than one LAN address puts them in the QR, the active network's (Wi-Fi or Ethernet) first. The phone tries the next address only when a connection fails, so a wrong first interface no longer blocks pairing, and a pair that succeeds is never retried on the next address. A wrong code is still reported straight away.

- **Easier phone pairing and reconnects.** Opening the phone companion with no TV paired starts the TV search straight away. If a saved TV stops answering, the phone searches the LAN once and tries each Core EQ TV it finds at a new address with the saved token, one at a time, until one accepts it; the token is the identity check, so a second TV answering first costs one attempt, and the new address is saved only after it connects. A TV typed in or scanned while the search runs is kept, not replaced by what the search finds.

- **Pair by QR code.** While pairing is open, the TV shows a QR code beside the one-time code. It carries the TV's LAN address, the listener port and the same key, and it disappears with the pairing window. On the phone, **Scan TV QR** reads it with Google's code-scanner module (no camera permission) and runs the same encrypted pairing. Typing the address and code still works. The QR format is strict and covered by unit tests. A 6-digit code was not added: over plain HTTP on a LAN it can be checked offline, so a short code needs a password-authenticated key exchange first.
- **Phone pairing needs Google Play services** for the QR scanner. Without it, the button reports that scanning is unavailable and the typed route still works.

- **Phone companion finds the TV.** While the TV's phone link is open it advertises itself on the LAN over mDNS (`_coreeq._tcp`) with only a display name and port. The phone's new **Find TV on this Wi-Fi** button fills in the address and port. Pairing still needs the one-time code shown on the TV, and a wrong or stale address just fails the handshake.
- **Phone companion layout.** The screen now clears the status bar, navigation bar and display cutouts (targetSdk 37 draws edge-to-edge), keeps the focused field above the keyboard, and lets the three listening-mode labels wrap instead of clipping on narrow phones. Physical-device qualification of the layout is still required.

## [1.5.2] — 2026-10-13

### Added

- **Backend-aware fit diagnostics.** Core EQ samples the combined room/manual/runtime request at each EQ backend's reported or read-back band centre, applies shared positive-gain headroom, clamps to Android Equalizer's reported gain range, then compares the configured/read-back centre gains with that target. The status reports band count, headroom, range-limited bands and residuals. It is a configuration diagnostic only: it is not a measured speaker response and does not prove that another app's audio passed through the effect.
- **Same-position repeatability check.** The TV Measure screen offers a separate repeat action; the Android phone companion has an opt-in two-sweep checkbox. Each capture remains a separate trace, the first sweep remains the saved correction, and captures are never averaged. If the optional phone repeat fails, is cancelled or times out after the first sweep is retained, Core EQ saves that first sweep alone when the TV is still available. The descriptive shape comparison removes a robust level offset using clean shared bands from 500 Hz–2 kHz and reports metrics only with at least three clean alignment bands and eight clean common bands. These are data-sufficiency gates, not pass/fail thresholds. Reported path changes suppress the summary; missing route detail is marked provisional. This is a same-position check only, not a multi-seat/room claim. Physical audio-path validation is outstanding.
- **Repeatability provenance in profile JSON.** Optional repeat curves, metrics, input/output route metadata, SNR, drift and explanatory notes survive Core EQ profile export/import. Existing profiles remain valid without this field.
- **Playback status chip.** Profiles can enable a touch-through overlay that stays visible while Android reports playback, with the active profile and effect details. It explicitly says coverage is unknown on the output-mix path and session matching is unknown on per-session effects; it does not claim that every playing stream traverses EQ. The chip requires “Display over other apps” and hides shortly after reported playback stops.
- **Android phone companion.** Core EQ now opens a phone-first control screen on non-Leanback Android devices, with TV-initiated one-time LAN pairing, encrypted profile/mode/correction controls, and a foreground-only phone-microphone measurement flow. The listener is opt-in and runs only while the TV companion screen stays open. Phone-mic captures remain single-position and explicitly uncalibrated; Android input routing and processing are not guaranteed, and reported microphone response is stored as metadata only. Physical-device qualification is still required.
- **Poweramp EQ preset import.** Manual EQ reads a single-preset native Poweramp JSON export as well as the existing AutoEq / Equalizer APO correction text. The numeric JSON mapping is versionless and provisional: unsupported codes are listed, and a file with no supported bands is refused rather than imported flat. A review dialog shows the fit error, mapping warning and skipped content before anything is saved or applied. Dated 2023/2026 public JSON fixtures cover observed shapes, but do not validate filter-response equivalence; physical Poweramp-build validation remains outstanding. Stereo-only filters are averaged into Core EQ's shared curve; source preamp is not applied.

### Changed

- **Normal-package beta release.** These changes ship through `coreeq-v1.5.2` as the signed main package `tv.corebuilds.eq`, not `tv.corebuilds.eq.debug`. Main merges no longer publish to `coreeq-test`; the existing test release is retained unchanged. CI and emulator installs are software checks only. Real TV/phone audio routing, another app’s traversal of the effect, measured acoustic response, microphone calibration and M6a DynamicsProcessing/limiter qualification remain unverified on hardware; this beta is available for testing before those checks are complete.

- **Phone companion security limits.** Pairing attempts are throttled per LAN peer (five per minute, followed by a 30-second pause) rather than closing pairing for every phone. The listener caps work at four active workers, four queued requests and eight accepted sockets; it rejects ambiguous HTTP framing and applies an 8 KiB header limit, a 3 MiB body limit, a five-second read-idle timeout and a 30-second deadline from accept. The listener and accepted sockets close as soon as the companion screen leaves the foreground, and opening it again starts a fresh listener. This remains a trusted-LAN feature, not a public internet service.

### Fixed

- **Android capture permissions and route metadata.** Phone microphone permission is checked immediately before opening `AudioRecord`; capture routes use stable labels from `AudioDeviceInfo`'s public type constants, and the companion's address, port and pairing code use the supported `TextView` selectability setter.

## [1.5.1] — 2026-10-11

### Fixed

- **Setup check and ADB works with the D-pad.** The screen had no D-pad
  function: its text rows were selectable, which made each row a focus stop
  that could take the arrow keys, so focus never reached the buttons. The rows
  are no longer selectable. **Copy command** and **Copy report** still copy
  the commands.
- **Setup check starts on Check again.** The screen now opens with focus on
  **Check again**, as the other screens do. Focus stays on the buttons when
  the rows are rebuilt on resume.

## [1.5.0] — 2026-10-10

### Added

- **Hardware presets: JBL Bar 2.0 All-in-One (original).** Seven tone
  presets in the Manual EQ list under "JBL Bar 2.0": listening presets
  **Movie**, **Dialogue**, **Music** and **Late night**, and soundstage
  presets **Open stage**, **Centred vocal** and **Bass-forward**. The bar has
  no EQ and no bass settings of its own, so these are the only tone control.
  They come from the published specification (70 Hz to 20 kHz) and reviews.
  No measured response was published, so none of them is measured. The
  presets add no lift above 70 Hz. Their 125 Hz lifts leak into 40 to 70 Hz through the
  filter skirt (up to about 0.8 dB), where the bar has no output. The soundstage presets are
  tonal: an EQ cannot widen the stereo image. The MK2 (2022) is not matched.
- **Setup check.** Home has a new **Setup check and ADB** row. One screen
  checks the DUMP grant, Display over other apps, the sound output and the
  detected hardware, and lists each missing step with its exact ADB command.
  **Copy command** and **Copy report** put them on the clipboard. Core EQ
  cannot run ADB itself, so the commands are copied for a computer; the check
  does not run them.
- **Hardware presets: JBL Bar 800.** Four manual tone presets for the JBL
  Bar 800 soundbar, in the Manual EQ preset list under "JBL Bar 800":
  **Movie**, **Dialogue**, **Music** and **Late night**. They are built from
  the bar's published specification (5.1.2 Atmos, 10-inch subwoofer, 35 Hz
  to 20 kHz at -6 dB) and from reviewers' descriptions of its sound: bass
  that can overpower the mids, slightly thin dialogue, and mud at high
  volume. None is a measured curve. They sit on top of the room correction
  like any other preset, and you can edit a copy of one.
- **Brand detection for TVs and sound outputs.** The setup check now names
  the TV's brand (from Android's manufacturer string: Sony, TCL, Hisense,
  Philips; Core EQ is Android TV only) and, separately, the output's brand
  (JBL, Sonos, Bose, Yamaha, Samsung, LG, Sony, or a brand in the output name). A name that matches the TV's own
  brand over HDMI or ARC is flagged as possibly the TV, not a soundbar. A
  **Measure this output** row appears when the current output has no
  measurement. Brand starter presets and auto-apply are not included yet.
- **Setup check: passthrough check.** When the sound output is HDMI, the
  setup check adds a "Check the TV's surround setting" row (info, not a
  missing step). It asks you to set the TV's Surround sound (or Audio format)
  to PCM. It is based on Android's encoded-surround setting, not the stream format.
- **Device test record template.** `docs/CORE_EQ_DEVICE_TEST_RECORD.md` gives
  one record per TV and output, for checking brand detection, routing and
  presets on hardware. Nothing in it has been run yet.
- **Import a correction file.** Manual EQ has **Import correction file…**,
  which reads an AutoEq ParametricEQ, Equalizer APO or GraphicEQ text file and
  fits it to the 10 bands (Q 1.0, ±6 dB, 0.5 dB steps). The result is saved as
  a preset named "Import: …" and applied. The closest fit's largest difference
  from the file is shown. Only peaking (PK) filters are fitted; other filter
  types and the preamp are reported, not applied. Files over 64 KB are refused.
- **Read-only spatial audio line in the setup check.** On Android 12L (API 32)
  and later, the setup check shows whether spatial audio is on and available
  for the current output. Core EQ cannot change it: Android gives apps no
  switch for it.
- **Philips TV aliases.** Philips Android TVs are made by TP Vision (TPV);
  detection now also reads `tp vision` and `tpv` as the Philips brand. Not yet
  confirmed on a device.

### Changed

- Hardware presets (JBL Bar 800 and Bar 2.0) use Q 1.0, the same as the Manual
  EQ's fixed bands and the correction import. They were Q 0.9 in the first
  version, so the curves are slightly narrower than that version.

- **Output detection finds the hardware by name.** Core EQ now reads the
  product name of every connected output of the kind the sound is routed
  to, not only the first one. A soundbar on HDMI ARC, eARC, Bluetooth, USB
  or a wired output is recognised even when Android names only the generic
  port, and the Manual EQ preset picker puts that soundbar's presets first
  under "Choose an EQ preset · detected …". The TV's own speakers never
  match a soundbar name.

## [1.4.0] — 2026-10-10

### Added

- **Support Core Builds, from Capability.** A Support card under App updates
  opens two QR codes, GitHub Sponsors and Ko-fi, for your phone's camera,
  with each address printed under its code. It is optional, every feature
  ships either way, and opening it sends nothing: the codes are drawn on the TV with
  the encoder the icon pack's auditor uses. Home keeps its six menu rows; a
  seventh would not fit a 1080p screen.

## [1.3.2] — 2026-10-09

### Changed

- **The score grades the recording, not your room.** The 0-100 score
  weighed in how many dips the room has (20 points) and where its bass
  stops behaving like a room (15 points). Neither is about the recording,
  and a better microphone measures the same dips: a clean recording of an
  ordinary living room with two wall reflections scored 69. Entering the
  room size also lowered the score. It is now **Recording 0-100**, from
  the recording's signal to noise alone: 20 dB is 0, 50 dB is 100. That is
  the figure the band levels' accuracy follows: in synthetic rooms the bass
  bands were within 1 dB of the truth at 45 dB (score 83), 1-3 dB at 35 dB
  (50) and 2-8 dB at 25 dB (17). The Measure result adds a second line,
  **Room, not scored**, with the dips and phase-gated bass bands the
  correction leaves alone and where full correction stops. Home and
  Profiles work the score out from each profile's saved SNR, so profiles
  from 1.3.0 and 1.3.1 show the new score too. The score change leaves the
  correction alone.
- **Bass dips are lifted by 2 dB at most.** Below the transition the
  correction could boost a dip by up to 6 dB. One seat and an uncalibrated
  remote cannot tell a dip that belongs to the room from one that belongs
  to that seat, or to the remote's own bass roll-off (a first-order 100 Hz
  high-pass reads 8.6 dB low at 40 Hz), so the corrector was boosting the
  microphone. Peaks are still cut in full.
- **Measure beeps before and after the sweep**, and asks for 14 seconds of
  quiet instead of 13. The two beeps time the remote's clock against the
  TV's (see Fixed).

### Fixed

- **Home asks for the on-screen card's permission.** The card needs
  "Display over other apps", and only Profiles asked for it. A TV that never
  opened Profiles got a short text toast where the card should be. Home now
  shows a bar while the notice is on and the card cannot be drawn, with
  **Allow**, which opens Android's screen for it, and **Later**, which is
  remembered. On a TV with no such screen, the bar shows the one-line ADB
  command instead. Profiles keeps its own button.
- **No screen is cut off on a TV that keeps a status or navigation bar.**
  Core EQ sized its 960 × 540dp layout box by the window's width alone, so a
  projector or box running a phone-style Android build, with a window of
  1920 × 1032 rather than 1920 × 1080, lost the bottom of every screen: on
  Home, the Display calibration row. The box now fits whichever side runs out
  first.

Found by an audit of the measurement against the acoustics literature and a
synthetic-room simulation of the app's own analysis.

- **The room's decay time no longer reads short.** RT60 was cut where the
  decay met the noise with nothing added back for the rest, and a check
  meant to catch that always passed: it read 22-39 % short at 35 dB of
  signal to noise and 63-82 % short at 25 dB. It now uses a Lundeby-style
  crosspoint with the missing tail added back, and gives no RT60 at all
  unless the decay stands 35 dB clear of the noise (ISO 3382-2's need for
  a T20). Without one, full correction stops at the 300 Hz default, as it
  does when the room size is unknown.
- **The signal-to-noise reading no longer depends on luck.** The peak was
  read from the largest single sample, so a direct sound landing between
  two samples cost up to 3.2 dB of SNR and about 10 points of score. It is
  now read between samples.
- **No more phantom dip at the top.** At the remote's 16 kHz the 8 kHz band
  straddles the anti-alias filter and read 4-12 dB low, so every room
  reported a dip there. Bands now stop at 6.3 kHz, the last one a 16 kHz
  capture holds cleanly.
- **A recording that lost a stretch of audio is refused.** A dropped piece
  of the remote's audio shifts everything after it, and the bass then
  looked so delayed that every bass band was left uncorrected while the
  score stayed above 85. Measure now says part of the recording went
  missing and asks for another sweep. The timing beeps catch it directly:
  8 ms lost moves them 755 ppm closer, and over 300 ppm is no clock. They
  also catch a loss the bass timing misses: one 4.35 s into the sweep left
  the 250 Hz band in phase and was accepted.
- **The remote's clock is taken out of the measurement.** The remote and the
  TV run on separate crystals, and a remote 80 ppm fast smeared the sweep
  and cost 2.7 dB of signal to noise, about 9 points of score. The beeps'
  spacing measures the drift to within 1 ppm and the recording is
  stretched back onto the TV's clock before it is analysed; the result line
  says so when it does.
- **A remote with a narrow microphone no longer reports phantom treble
  dips.** A remote that sends 8 kHz audio hears nothing above about 4 kHz:
  its 5 and 6.3 kHz bands read 62-92 dB down as phantom dips, and the
  half-heard 4 kHz band was boosted 1.6 dB. Measure now finds where the capture stops (a band
  under 10 dB of signal to noise, or 20 dB under the mid-band level, from
  2 kHz up) and ends the measurement below that edge; the result line
  shows how far it reached.
- **A band buried in noise is not corrected.** Each band's own signal to
  noise is measured against the noise ahead of the sweep. An air
  conditioner's rumble can bury the 63 Hz band while the overall signal to
  noise still scores excellent, and the corrector then answered whatever
  level the rumble gave that band. A band under 10 dB is shown, counted on
  the result line and left alone: in the test room the 63 Hz mode that a
  quiet recording cuts by 3.5 dB is not cut once rumble buries it.
- **The room's decay time is read per octave.** A single broadband figure
  follows the treble, which holds most of the energy: in a room whose mids
  rang for 0.7 s under a 0.3 s treble it read 0.41 s, which put the
  transition 67 Hz low in a 150 m3 room. Core EQ now times the 125 Hz-2 kHz
  octaves separately (ISO 3382-2) and uses the 500 Hz-1 kHz mean.
- **The bass floor stops where the speaker does.** The roll-off finder took
  the lowest band anywhere within 6 dB of the plateau, so noise lifting a
  band below the roll-off moved the floor down: a soundbar rolling off at
  63 Hz read 40 Hz at 35 dB, and the corrector boosted bass it cannot make.
  It now walks down from the plateau and stops at the first band that
  falls away, stepping over up to two bands of a narrow room null.
- **The 20 and 25 Hz bands are gone.** The analysis window cannot resolve
  them (its main lobe is 6.7 Hz wide) and the sweep starts at 20 Hz; they
  read up to 1.8 dB off in a loopback and fed only the roll-off finder.
  Bands now start at 31.5 Hz.
- **The TV's own microphone processing is switched off.** Android lets a
  device attach automatic gain, noise suppression or echo cancelling to the
  recording; an automatic gain bends the bass by up to 2.5 dB without
  touching the score. Core EQ now turns off any it finds for the sweep and
  logs what it found. Processing inside the remote itself is out of reach.

## [1.3.1] — 2026-10-09

The first published build with the 1.3.0 changes. The `coreeq-v1.3.0` tag
build stopped at its Android 17 emulator install check, so 1.3.0 was never
released. The app is the same, and updating from 1.2.1 brings everything
listed under 1.3.0 below.

### Added

- **Every sweep gets a quality score**, 0–100, on Measure, Home and
  Profiles, saved with the profile.
- **Dialogue boost** in Extra effects, off by default: +2 dB across
  2.2–4.5 kHz.
- **Low-volume bass** in Extra effects, off by default: adds bass below
  100 Hz as the TV volume goes down, up to +3 dB.
- **An on-screen card when correction takes effect**: 4 seconds, top right,
  with the profile, mode and output. It needs "Display over other apps";
  without it a short toast says the same.
- **Home warns about HDMI bitstream**, which skips all on-device EQ.

### Changed

- **Every screen fits a 1080p TV**, with no control below the screen edge,
  and every on/off switch shows its state.

### Fixed

- The tag build's emulator install check now waits for Android's package
  service and retries. The Android 17 preview image restarts its framework
  shortly after boot on some runs, and that restart is what stopped the
  1.3.0 tag build (`Failure calling service package: Broken pipe`). Pull
  requests now install a release-shape APK too, so the production package
  meets the emulator before a tag does.

## [1.3.0] — 2026-10-08

Tagged but never released: see 1.3.1.

### Added

- **Every sweep gets a quality score.** The Measure screen shows
  `Quality 0–100` after each sweep, in green, amber or red. It weighs signal
  to noise (30), a measurable decay (20), untouched nulls (20), bands that
  pass the minimum-phase gate (15) and the transition frequency (15). The
  score is saved with the profile (`quality_score` in the JSON backup) and
  shown on Home and Profiles. It describes the measurement and never changes
  the correction. REW imports carry no signal-to-noise or decay data, so
  they say "not scored" instead of showing a low number; profiles saved
  before 1.3.0 show no score.
- **Dialogue boost** (Extra effects, off by default): +2 dB across
  2.2–4.5 kHz, back to neutral by 6.5 kHz, the speech-intelligibility
  plateau from research pass 6. Profiles measured with the Dialogue or House
  target already carry it, so there it adds nothing.
- **Low-volume bass** (Extra effects, off by default): ISO 226 loudness
  compensation. Switching it on records the current volume, read through
  Android's own volume curve in dB, as the reference. Each output keeps its
  own reference (Android keeps a separate volume, on its own curve, per
  output), recorded the first time that output reports a volume, so
  switching from TV speakers to a soundbar adds nothing until the soundbar
  is turned down. The Extra effects screen follows the volume keys while
  open. Below the reference, half the
  ISO 226 difference at 63 Hz is added as a shelf under 100 Hz, in 0.5 dB
  steps, capped at +3 dB, and never below the speaker's measured roll-off.
  It follows the volume as it changes. On a fixed-volume output (a
  soundbar that keeps its own volume over HDMI-CEC) Android reports no
  volume, so it adds nothing, and the screen says so.
- **An on-screen card when correction takes effect.** For 4 seconds, top
  right, over whatever is playing: "Core EQ · Correction on", the profile,
  then mode · output · engine (for example `Everyday · TV speakers · 32
  bands`, or `5-band fallback` on the platform Equalizer), and any extras in
  use (`Dialogue +2 dB · Low-volume bass +1.5 dB`). It shows when a
  different profile or mode takes effect: correction switched on, an output
  switch, a new measurement, a choice in Profiles, a mode change. Plain
  reapplies (a volume step, an Extra effects change, a player attaching)
  stay silent. When the output has no profile, an amber card says
  correction paused there, once per output. The card uses the same overlay
  window as Core Line's score box: it never takes focus or the remote. It
  needs "Display over other apps"; Profiles shows a button for it, or the
  ADB command on TVs with no screen for that permission. Without it, a
  short text toast says the same. Fire TV refuses the permission. On by
  default; switch it off on Profiles. **Show a test card** on Profiles shows
  the card for what is applied right now, so its place and size can be
  checked on the TV without switching correction off and on.
- **Home warns about HDMI bitstream.** When Android may send Dolby or DTS
  to the HDMI output as a bitstream, Home shows the warning on its own line:
  a bitstream skips all on-device EQ. Until now it was only a clause at
  the end of the status text.

### Changed

- Dialogue boost and low-volume bass are summed into the correction before
  headroom is taken, on DynamicsProcessing and on the platform Equalizer, so
  their boost lowers everything else instead of clipping. They are never
  written into a profile, backup or export.
- The Extra effects **Loudness** switch is now **Loudness enhancer**, its
  Android effect name, so it cannot be mistaken for low-volume bass.
- **Home fits on one screen.** At 1080p, Home showed 3 of its 8 menu rows
  without scrolling. The active profile, its quality score, Correction, Mode
  and Re-measure are now one card at the top. The six other screens are a
  menu grouped under **Sound** (Manual EQ, Extra effects, Content type) and
  **Set up** (Profiles, Capability, Display calibration). The graph takes
  whatever height is left, so the status line under it is no longer cut
  off. While correction is off, the status line says what Off means
  instead of repeating "Correction: Off".
- **Extra effects fits on one screen.** Each of the five switches had its
  paragraph under it, so the screen scrolled. The switches are now one list,
  grouped **Tone** (Dialogue boost, Low-volume bass, Bass boost) and
  **Level** (Loudness enhancer, Night mode), and the panel beside them
  explains whichever has focus. While Low-volume bass is on, that panel also
  shows this output's reference volume, the volume now and what is added.
- **Every on/off switch shows its state.** Correction and the switches on
  Extra effects, Profiles, Mode, Capability and Content type have a
  switch drawn at the end of the row and a cyan-tinted background when on.
  Until now, the only sign of state was the word at the end of the label.
- **Button labels are in sentence case.** Android's default button style
  capitalised every label, which wrapped "LOW-VOLUME BASS: OFF" and similar
  labels onto two lines.
- **Content type is a grid of ten chips** with the selection filled. It
  no longer dims the other nine to 60%, uses no emoji, and fits without
  scrolling. Auto-detect sits beside Done. If the TV's system text size is
  turned up past what fits, the screen scrolls to whatever the D-pad
  reaches.
- **Display calibration's panel sits inside the screen edges.** It ran to
  the left, right and bottom edges, where TV overscan can cut text. It now
  keeps the same 48dp side and 24dp bottom gutters as every other screen.
  Its buttons have side padding (their labels touched their borders), and
  the panel uses the app's type and spacing tokens instead of fixed sizes.
- **No control sits below the screen any more.** At 1080p, Profiles' Export
  and Delete, Manual EQ's Done, and Mode's app rules and Done were below
  the bottom edge. Profiles' graph now takes the height that is left, Mode's
  three modes are one row of chips, and Manual EQ's Save and Reset share a
  row.
- **Profiles' list rows no longer clip.** A long name wrapped onto a second
  line and pushed the details line out of the card; names now end in "…".
  The quality score leads the details line, as on Home, so the "…" never
  hides it. The export summary is set in the body size instead of a bold
  16sp.
- **Mode explains automatic switching in plain bullets** under a heading,
  instead of one paragraph about session UIDs. Its status lines (app rules,
  conflicts, players now) are in sentence case.
- **Manual EQ's profile card** names the profile and its output. The mode
  being edited is only on the Editing mode row, where it was already shown.
  Headroom fits on one line.
- **Measure's Stop works only while a sweep runs**, and looks unavailable
  otherwise. Focus moves to Stop when a sweep starts and back to Start when
  it is stopped.
- **Unavailable buttons look unavailable.** A disabled primary button kept
  its dark label on a grey body, which could not be read. Disabled
  secondary buttons dim their label and border.
- **A focused switch that is on keeps its cyan tint** under the focus ring.
  Until now, focus hid the on state.
- **Graphs:** the legend sits on a backing, so a curve that runs into the
  corner passes under it. Frequency labels are centred on their grid
  lines, and a long title ends in "…" instead of running off the graph.
- Scrolling columns (Capability, Measure, Extra effects) fade at the edge
  that has more content, instead of cutting a card in half.

- Profiles' quality score has a JVM round-trip test (`ProfileJsonTest`):
  saved and read back unchanged, and a missing, null or out-of-range score
  reads back as "not scored". The test brings `org.json` as a test-only
  dependency, as Core Line's tests do.

### Removed

- 466 lines of 1.2.0 Kotlin that nothing called: `ImprovedAudioDeviceManager`
  (its "passthrough" test was "is the output HDMI";
  `OutputRoute.mayPassThrough` checks the TV's surround setting), night
  mode's never-applied 3.2 kHz dialogue peak, the volume-to-phon estimate that
  treated a volume step as linear amplitude, and 27 unused strings.

## [1.2.1] — 2026-10-07

### Fixed

- **Updating no longer changes your sound.** 1.2.0 switched Bass Boost,
  Loudness Enhancer and a second DynamicsProcessing stage on for everyone,
  with no screen to turn them off. In 1.2.1 every extra is off until you
  switch it on, and settings stored by 1.2.0 cannot switch one back on.
- **Room correction is precise again.** 1.2.0 moved correction onto the
  platform Equalizer (about 5 fixed bands): a measured filter was applied
  only if it sat within 100 Hz of a band centre, and the preamp was
  ignored, so boosts could clip. Correction is back on DynamicsProcessing,
  with the platform Equalizer as the fallback, exactly as in 1.1.1.
- **Several players at once.** 1.2.0 held one effect chain for the whole
  service and released it whenever another audio session attached, while
  the first session still used it; closing a session left its bass and
  loudness effects running. Extras now belong to each session's correction
  effect and are created and released with it.

### Added

- **Extra effects screen** (Home → Extra effects): Bass boost, Loudness
  and Night mode switches, each applied at once. Bass and loudness strength
  follow the Content type screen, which until now changed nothing at all.
  Night mode tightens the DynamicsProcessing limiter to -12 dB at 4:1, and
  Home says when the engine in use cannot run it.

### Removed

- The 1.2.0 effect chain (`EnhancedEffectChain`, `EffectChainManager`) and
  its unused status card. The time-based night-mode schedule is gone with
  it: it was never evaluated after the effect was created.

## [1.2.0] — 2026-10-06

### Added

- **Content-aware listening and optional night-mode processing.** Core EQ adds content-type controls and app-aware suggestions, with optional bass, loudness and DynamicsProcessing effects where the device supports them. Effect availability and playback coverage remain device- and route-dependent; the app does not claim that every stream is processed.
- **Guided picture setup for Android TV.** A remote-friendly calibration walkthrough uses on-screen patterns and TV-setting guidance; it does not change the television's picture settings automatically.

## [1.1.1] — 2026-10-05

### Added

- **Core EQ updates itself from the same release feed the other Core apps use.** Home shows an update bar when `Latestrelease/coreeq-version.json` on `main` names a newer build, and the Capability screen gains an App updates card with the installed version, a Check-for-updates button, the automatic-check toggle and the exact reason when a check fails. The release APK is only offered to Android's installer after it matches this app's package, is newer than this build, matches the SHA-256 the feed published, and is signed by the certificate that signed the installed app; anything else is deleted and named as the refusal it is. The public test package (`tv.corebuilds.eq.debug`) carries no feed at all and says so, because a production APK could never install over it. Checks default to on and can be switched off, in which case the app makes no network request until asked; "Later" is remembered per version. `UpdateRulesTest` pins the feed/URL/version rules, and CI writes the feed only after the release assets exist, so an installed copy can never be told about an APK that is not downloadable yet.
- **A real manual equaliser is available on TV, alongside room correction.** The Manual EQ screen exposes ten editable peaking bands from 40 Hz to 8 kHz (±6 dB in 0.5 dB steps), controlled by left/right and up/down on a remote or by touch-and-drag. Flat, Bass lift, Speech clarity and Less bass presets ship in the app; custom presets can be saved and recalled. Manual tone is persisted in per-profile, per-mode overlays, separate from the measured room curve, so it can be edited/reset without rewriting measurement data. The active overlay is composed into DynamicsProcessing, the platform Equalizer fallback, Home/Profile previews, TV-settings export and the selected-mode Poweramp/GraphicEQ export; the Core EQ JSON backup preserves all three overlays. Positive response peaks receive a computed headroom cut before an engine without a preamp is programmed. The Profiles screen labels the preamp for the selected export format; GraphicEQ uses its serialized curve's peak, while the base-only GraphicEQ export still has no preamp line (a pre-existing limitation). A viewer can create a manual-only profile without taking a fake room measurement; Home and Profiles label it as not measured. `ManualEqTest` pins the band limits, response, headroom and exports.
- **Movie / TV, Everyday and Gaming modes layer over the room base.** Select a mode directly with the TV remote, or opt into best-effort app rules. DUMP-discovered session UIDs are the only app-identity source; identity is used for a rule only when the package mapping is unambiguous. Session broadcasts and public playback callbacks are rescan triggers only—their session/package extras are ignored. Android documents DUMP as not for third-party apps, so an ADB grant may be refused on stock or release builds. Unmapped, unidentified or conflicting active players fall back to Everyday when automatic switching is on. Manual selection can override automatic rules either stickily or until the detected player set changes. `ContentModeResolverTest` and `DiscoveredPackageResolverTest` cover arbitration, fallback, manual priority, override lifetime and ambiguous UID mappings.
- **The Home indicator distinguishes playback from verified coverage.** When Android reports media playback while Core EQ has configured its output-mix effect, the badge shows `PLAYING · COVERAGE UNKNOWN` with a pulsing dot; it shows `STANDBY` when armed but no playback is reported and `NOT APPLIED` when the platform refuses the effect. `EqService` publishes the same playback hint to the status line and notification. Public playback callbacks do not identify the app or its route, so this is not proof that the active stream traverses the effect. Per-session correction stays unbadged because Core EQ cannot associate the public playback callback with a held session. `CorrectionIndicatorTest` pins the state table.
- **Optional DUMP discovery can expose additional player sessions.** If the device permits it, try the `android.permission.DUMP` command shown on the Capability screen; Android marks DUMP as not for third-party apps, so stock/release builds may refuse the grant. `EqService` reads `dumpsys` output and attempts to attach only to session IDs with a usable UID and media/game-compatible usage; it releases discovered effects only when a session disappears from a complete, recognized pair of dumps. Failed or unrecognized scans preserve the last-known player set and do not expire temporary overrides. UID-less media/game candidates are never attached, but count as unidentified for the Everyday fallback. This is heuristic parsing of firmware text, not a stable Android API. The unit-test fixtures are representative shapes, not captures from a supported TV. Reports of YouTube being a gap belong to other products/setups and do not establish Core EQ's coverage; app and firmware behavior remains unverified without device runs. A failed player attachment does not stop other sessions being tried. The app's own sweep is excluded, and only media/game sessions are eligible. `DumpsysSessionsTest` pins the parsed formats and attachability rules.
- **DynamicsProcessing is now an apply path on API 28+.** Core EQ builds a 25-band PreEQ (24 correction bands through 8 kHz plus a neutral high-frequency guard band) with MBC/PostEQ off and a linked protection limiter, verifies the framework's configuration read-back, and falls back to the platform Equalizer on any refusal. The status line names the engine actually used and the Home band rail follows its live band layout. Real-TV engagement and limiter-clamp validation remain a release gate (M6a).
- **A REW measurement can be imported instead of a sweep.** The Measure screen's "Import REW measurement" takes REW's exported response text (including FRD/CSV and locale-safe decimal commas) and runs the magnitude through the same band, null, roll-off, two-regime correction and filter-fit chain as a sweep. The phase column is deliberately not analysed in M10: RT60 and Schroeder stay null, SNR is empty, and the profile carries a measurement note that the minimum-phase gate is unverified and transition defaults to 300 Hz. The limit note persists in the profile, JSON and parametric exports. Unreadable or out-of-range files are refused with the reason. The imported profile is saved for export and is **not applied to the TV** unless the user explicitly selects it in Profiles — important when an AVR or soundbar already corrects downstream. Because REW files do not name the TV output, the profile is tagged to the current Android route estimate at import time (or `unknown`), with a provenance note asking the user to confirm that it matches the measured chain; it never silently becomes an all-output profile. `RewImport` and `RewImportTest` pin the parser, correction chain, locale format and the community's 45 Hz roll-off fixture.

### Changed

- **Android 11 (API 30) is now the minimum; Core EQ builds and targets Android 17 (API 37).** Android 8–10 devices are no longer supported. CI installs the API 30 and API 37 emulator images to check APK installation at both ends of the supported range.
- **The Measure screen now says what to do when the sound is already calibrated.** If an AVR or soundbar already calibrates the room (Audyssey, YPAO, A1 Evo, Dirac), do not stack Core EQ on it: measure and export the profile instead.

- **The band maths has one home.** `EqService` and the TV-settings export both sample the correction through `BandMapping`, so the preview, the export and the applied bands cannot drift apart. TV-settings and Poweramp exports include the currently selected mode overlay and identify that mode in the filename.
- **Output matching uses the device name when Android supplies one.** On API 33+, route selection prefers `getAudioDevicesForAttributes()` for media, while clearly treating it as a route estimate rather than proof of another app's active route. Same-kind device profiles match normalized output names; an unmatched named output will not borrow another named device's room curve. Generic same-kind profiles remain a fallback. `OutputRouteTest` covers exact, generic and mismatch cases.
- **The waiting status names the optional discovery path without promising it will work.** When whole-TV correction is unavailable and no DUMP grant is present, the status points to the Capability-screen ADB command and explains that Android may refuse it; profile export remains the manual fallback.

### Fixed

- **Exact manual boosts no longer lose an extra hundredth of headroom.** The parametric preamp still rounds conservatively, but now ignores sub-nanodecibel floating-point overshoot before flooring (so an exact +3 dB peak needs −3.00 dB, not −3.01 dB). It still preserves whichever value requests more attenuation.
- **Opening the manual editor no longer changes the chosen profile.** It edits the profile matched to the current output without rewriting the user's shared fallback selection; a newly created manual-only profile is saved without silently becoming the chosen profile.
- **The manual editor follows an output change made while it was paused.** On resume it re-resolves the route-matched profile and asks the running service to reapply, so edits remain attached to the output they are being made for.
- **A room or target change cannot save a stale sweep under a new label.** Sweep re-analysis locks the choices and Save button until the matching result completes, ignores stale completions, and drops the previous capture when a new measurement begins.
- **Capability only calls session-0 Equalizer supported when it has control.** If global EQ is unavailable but DUMP is granted, the ladder identifies discovery before companion export; export is no longer described as infallible.
- **Existing session effects are reapplied when DUMP discovery changes the mode.** A mode transition now updates held sessions as well as newly discovered sessions.
- **Legacy manual EQ migration preserves and merges edits safely.** Legacy bands merge into Everyday without overwriting newer per-mode edits at the same band; overlay import, profile persistence and the completion marker check `commit()` results so a failed migration can retry without clearing the only saved copy.
- **GraphicEQ headroom is calculated from the curve points actually exported.** A larger measured-curve peak can no longer be hidden by a lower parametric fit; an existing more-negative room reserve is preserved.
- **Player identity no longer comes from broadcast claims.** Open/close session broadcasts and public playback callbacks only trigger a coalesced DUMP rescan; Core EQ ignores their package and session extras. A discovered UID selects an app rule only when `PackageManager` reports one distinct non-Core-EQ package; missing or ambiguous mappings remain unidentified and demand the Everyday fallback in automatic mode.
- **Correction follows the output it was measured on.** Asked on Discord (2026-09-30): does it matter whether the sound comes from the TV, a soundbar or a system? It does. A measurement captures one chain, but a profile recorded nothing about which one, so switching from the TV speakers to a soundbar kept applying the speakers' curve. Each new profile now records its output (`TV speakers`, `HDMI ARC (soundbar or receiver)`, `HDMI`, `Bluetooth`, `USB audio`, `Wired`, plus the device's own name where Android gives one, e.g. "Sonos Beam") and puts it in the profile name. `EqService` re-picks when a device comes or goes: the chosen profile on its own output, else the newest one measured on the current output, else correction pauses on that output and says so ("Nothing measured on Bluetooth yet…") instead of applying another chain's curve. Profiles saved before this apply on every output, as they did, so an update switches nothing off. A profile's output kind uses the sweep's own `AudioTrack` route when Android reports a recognized device, and the connected-output estimate only as a fallback. At playback Android still cannot reveal another app's actual destination; if its route estimate differs from the measured chain—or Android reports no recognized route—Core EQ pauses rather than guessing with another output's curve (only legacy all-output or explicitly unknown-output profiles apply while unidentified). `OutputRoute.kt`, `OutputRouteTest` (16 tests).
- **Passthrough is named.** Dolby and DTS sent to a soundbar or receiver as a bitstream never pass through Android's mixer, so no on-device EQ reaches them. On HDMI outputs where Android 12+ reports surround passthrough as possible, the status says so and how to correct them (Surround sound → PCM).
- **Profiles distinguish the chosen profile from the one matched to this output.** The ACTIVE badge follows the route-matched profile, including when the route changes while Profiles is paused. A profile for another output remains previewable/exportable, but selecting it warns that it will not be applied to the current chain.
- **The test channel's APK is signed by the production certificate, so an installed test build can update in place.** Every build of `tv.corebuilds.eq.debug` published to `coreeq-test` was previously signed with whichever throwaway debug key the CI runner generated, so a new build's signature never matched the installed one and Android refused the update. Versioned releases and the public test lane now decode the repository's shared signing key, the workflow refuses to publish if that key is missing, and it compares the candidate's certificate against the APK currently served by the floating `coreeq` release before anything is uploaded. The first install over an older runner-debug-signed test build needs that test package uninstalled once; the production package `tv.corebuilds.eq` is separate and is not touched.

## [1.0.0] — 2026-09-29

### Fixed

- **Measurements are real.** `CaptureEngine` opened the remote mic but only used it for a level meter: the spectrum every profile saved was `SyntheticRoom` data plus random jitter, RT60 was the constant `0.50`, and without mic permission it quietly ran a simulation. It now records the sweep through `VOICE_RECOGNITION` at 16 kHz (48 kHz decimated when that is all the TV offers) and `SweepAnalysis` works out the room from the capture itself. It deconvolves with the Farina inverse, takes RT60 from a noise-compensated T20, reads 1/3-octave magnitudes from the direct sound on, and lines the level up with the target over 300 Hz–3 kHz. A sweep the room drowns out (under 20 dB SNR), or one that clips the mic, is refused with the reason, and nothing is saved. Microphone permission is requested at Start.
- **Correction reaches players.** `SessionReceiver` called `startService` from a manifest receiver, which Android 8+ blocks, and implicit session broadcasts no longer reach manifest receivers at all. `EqService` is now started from Core EQ's own screen by a Correction On/Off switch, registers for the session broadcasts itself, and uses either the whole-TV output mix or per-player sessions, never both (that would correct twice). Band gains come from the profile's curve at the TV's own band centres, lowered by the largest boost so the platform `Equalizer`, which has no preamp, cannot clip. Correction resumes after a reboot, or on the next launch where Android 15 forbids that.
- **Profiles carry what was measured.** Room volume (chosen on the Measure screen), RT60, transition, roll-off floor, SNR, mic and device come from the measurement, and the graph caption uses the computed transition. Before, every profile said 54 m³, 40 Hz, "dialogue", "Living room (Calibrated)" and "384 Hz". `ProfileStore` also never read `volume_m3` and `rt60_s` back, so saved profiles reloaded with the defaults.
- **No demo data.** The three seeded profiles (Living room, Bedroom TV, Kitchen), built from a synthetic room, are gone, and existing installs purge them. A fresh install shows "No measurement yet".
- **Failures are named.** Every apply outcome, including another equaliser app holding priority, a refused whole-TV mix and an Android refusal to start, goes to the notification and the Home screen status line. Exports save to Downloads/CoreEQ through MediaStore and say where they went or why they could not. Before, the file write failed on Android 10+ and the app said "Copied to clipboard".
- **`ROLLOFF_DROP_DB` matched to the reference (6 dB, was 10).** `test_core_eq_parity.py` now also holds `ROLLOFF_DROP_DB`, `NULL_DEPTH_DB`, `NFFT` and `ESS_SECONDS`.
- **Reference: `ir_magnitude_db` no longer windows out the direct sound.** `analyze_sweep_recording` cropped the IR at its peak and applied a Hann window, whose value there is 0, so the analysed response was the reflections alone. Both chains now use a window that rises over 2 ms before the direct arrival, stays flat, and fades over its second half; a Python loopback measures flat to within 0.03 dB from 63 Hz to 6.3 kHz.

- **The minimum-phase gate runs on device.**
  - **What it does.** `SweepAnalysis` computes excess group delay and closes the correction on any band below the transition whose median exceeds 5 ms. Those are regions an amplitude correction would distort without fixing. The Measure status line says how many bands it left alone.
  - **Reference fixes found while porting (`tools/core_eq_dsp.py`):**
    - the measured phase was windowed by a Hann that was 0 at the direct sound;
    - the minimum-phase reference was a Hilbert transform run along the half spectrum, which is not exact, and is now the folded real cepstrum of the full spectrum;
    - latency counted as excess, so any real capture (always more than 5 ms of sound travel) would have gated every band. The analysis is now aligned to the direct arrival, as REW does;
    - each band was judged at one frequency, where the group delay spikes at nulls, and is now judged by its median.
  - **Why only below the transition.** That is where the corrector inverts. Above it the field is diffuse, excess group delay is always large, and gating would switch off the one-octave shaping (the dialogue presence lift) in every real room.
  - **Tests.** Both chains pin the same physics: the identity and pure latency pass, a room mode (a resonance) passes, and an allpass fails at its centre but passes at 1 kHz. The Kotlin simulated room was rebuilt with low-frequency modes and a diffuse tail only above 300 Hz, because a diffuse field below the Schroeder frequency is not physical.
  - **Parity.** `MIN_PHASE_TOLERANCE_MS` joins the parity test.

### Added

- **`SweepAnalysisTest`: the measurement chain against physical ground truth.** Rooms are simulated at 48 kHz and captured at 16 kHz, and the analysis must:
  - measure a loopback flat to ±1.5 dB (63 Hz–6.3 kHz);
  - recover 350 ms latency to within 3 ms, and a 0.5 s RT60 to within 0.1 s;
  - show a +9 dB 80 Hz mode as a rise of more than 5 dB, and deepen the cut there;
  - refuse a buried sweep with a reason;
  - keep every gain inside the trusted band and limits.

  `ApplyPathTest` covers band interpolation and decimation. 22 Kotlin tests in all.

- **Core EQ has a launcher icon and a real TV banner.** The manifest named no `android:icon`, and `tv_banner` was an outlined rectangle. Both now draw the Icon Pack's `coreeq` mark (three equaliser faders in the brand hex, `#00D4FF` on `cb_night`) from the pack's own 512-grid path data: an adaptive `ic_launcher`/`ic_launcher_round` sized inside the 66dp safe zone, and the mark centred on the 320×180 banner. All vector, no rasters.
- **Core EQ — a room equaliser built from pink noise and the TV remote mic.** `docs/research/core-eq-measurement-and-capability-2026-09.md` settles the two questions the idea lives or dies on: the controller microphone *is* supported on Android TV, but an uncalibrated remote capsule cannot be trusted below 40 Hz or above 8 kHz; and Android has no global equaliser API, so applying the correction is a capability to probe and state, not a promise to make.
- **Core EQ plan and design frames.** `docs/CORE_EQ_PLAN.md` lays out the four screens, the capability ladder and the milestones, and `docs/core-eq-*.png` show them in the suite's own night chrome — Outfit and DejaVu Sans Mono, the `cb_*` tokens, the 3dp ring focus treatment, all read live from `app/src/main/res/values` rather than hand-drawn.
- **`tools/core_eq_dsp.py` is the measurement chain, written before the Android.** Pink-noise and exponential-sine-sweep synthesis, Welch PSD to 1/3-octave bands anchored at 1 kHz, Flat / B&K / Harman / House targets, and a correction capped at +6/−12 dB with a 6 dB/octave slope limit across 40 Hz–8 kHz — plus the peaking-filter fit, the millibel collapse onto the device's own bands, and the three export formats with a preamp that rounds toward more negative.
- **`tests/test_core_eq_dsp.py` pins that chain where it cannot drift.** Pink noise is proved to be −3 dB/octave and deterministic, `cut_only` is proved never to boost, the slope limiter is proved to cap a 15 dB null rather than echo it, fitting is proved deterministic, and the exported preamp is proved unable to under-compensate the largest boost. 41 tests.
- **`tools/build_core_eq_mockups.py` renders the frames from their sources.** It reuses the icon pack's token loaders and font pins, feeds the graphs real DSP output rather than a hand-shaped curve, and refuses to draw any screen whose content passes the 540dp panel — the frame-level twin of `tests/test_tv_layout_fit.py`.
- **`.github/workflows/suite-ci.yml` runs the new gates.** The DSP self-test, the pytest chain and the frame check are wired into the no-path-filter job, so `tests/test_ci_coverage.py` sees them on every push.
- **Second research pass: precedents, the apply path, and the audio path.** `docs/research/core-eq-precedents-poweramp-and-audio-path-2026-09-27.md` finds a shipping mainstream precedent in Sonos Trueplay — and the reason it refuses Android microphones, which is the objection Core EQ has to answer — then settles three things the first pass missed: Poweramp Equalizer is the apply target rather than a rival and already imports the exact AutoEQ `.txt` Core EQ exports; the audio output path decides whether an app-level equaliser can reach the sound at all, so it must be probed before anyone measures a room; and every target curve so far has been a music target, when the dominant TV problem is dialogue intelligibility.
- **Third research pass: the correction science.** `docs/research/core-eq-correction-science-2026-09-27.md` settles what a measured response is *allowed* to be corrected toward. Correction has a computable ceiling — the room stops being a set of discrete resonances above its Schroeder frequency, `2000·sqrt(RT60/V)`, and the industry inverts only below about 300–500 Hz. A null is destructive interference and cannot be filled at any price, so the corrector must cut peaks and leave cancellations alone, while cutting a modal peak genuinely does kill its ringing because low-frequency room modes are minimum phase. It also audits the reference DSP: its `harman` target is speaker-family rather than headphone-family, which is lucky, because the headphone curve's 3 kHz ear-gain peak would double-count pinna gain if baked into a speaker correction — but the name overclaims and the bass sits at half the published Olive 2013 preference. And the swept-sine stimulus the tool already generates should be what it measures with: it buys 15–20 dB of dynamic range over noise, and it is the only path to the RT60 and group-delay numbers the ceiling and the minimum-phase gate need.
- **Built what the third research pass found.** The DSP reference is now a two-regime corrector: full inversion below the room's transition frequency (`min(2·f_s, 400 Hz)` from `2000·√(RT60/V)`, 300 Hz when the room is unknown), and shaping-only within ±3 dB above it — because above that line a microphone at one point is measuring reflections as much as the speaker. Dips deeper than 6 dB below the trend are detected as cancellations and never boosted into, and a minimum-phase gate built on the sweep's excess group delay zeroes any region inverting would only distort. The measurement stimulus moved to the exponential sine sweep the tool already generated and did not use: it buys 15–20 dB of dynamic range and is the only path to the RT60 and group-delay numbers the ceiling and the gate need. Targets are named for what they are — `room` replaces `harman`, `olive` ships the published Olive 2013 shelves as a preset, `dialogue` adds SII-weighted presence that stops before sibilance — and the correction floor now follows the loudspeaker's measured roll-off instead of a fixed 40 Hz. Exports carry their own band limit, the transition, the untouched nulls and the Poweramp "Bands Overlap = Cascade" instruction. 63 tests pin it.
- **Test pipeline and Core EQ Android TV app scaffolding (M1).** `tools/core_eq_dsp.py` now includes `read_wav` (16/24/32-bit), automatic resampling, and `--process` to deconvolve recorded sine sweeps directly into AutoEQ/Poweramp Equalizer presets — giving an immediate acoustic test loop before on-device audio wiring. The Farina inverse sweep filter was also corrected: the +3 dB/octave amplitude envelope is now applied before time-reversal, eliminating an inverted-slope deconvolution error and yielding flat-to-0.2 dB loopback deconvolution. Milestone M1 scaffolds the standalone `coreeq/` Android Gradle root (`tv.corebuilds.eq`), implementing `TvActivity` 1080p density normalization, Leanback launcher, Home/Measure/Profiles/Capability activities, UI tokens matching the icon pack palette, and `.github/workflows/core-eq-apk.yml` to assemble debug APK artifacts on PRs. 66 DSP tests; 472 suite tests passing.
- **Fourth research pass: remote hardware reality, equal loudness, and spatial averaging.** `docs/research/core-eq-remote-hardware-loudness-and-spatial-averaging-2026-09-28.md` resolves the open hardware and acoustic questions from pass three: TV remotes stream 16 kHz ADPCM over Bluetooth LE (ATVV / Voice over HOGP), proving the 8 kHz correction limit is a physical Nyquist constraint; Android CDD §5.4.2 explicitly mandates that `AudioSource.VOICE_RECOGNITION` disables both AGC and noise reduction while enforcing flat response and 30 dB linearity; spatial seat averaging must use power (energy) averaging preceded by 300–3000 Hz broadband alignment, because complex vector averaging creates artificial comb nulls; and ISO 226:2003 equal-loudness contours explain the evening TV volume trap — taming room modes relieves upward masking on consonants so viewers hear dialogue without cranking the master volume.
- **Core EQ joins the suite registry.** `suite.json` declares it (`tv.corebuilds.eq`, tag prefix `coreeq-v`, floating tag `coreeq`, Downloader `[USER TO SUPPLY]`), so `check_suite_truth.py` accepts its release trigger, and the README, `AGENTS.md`, `PUBLISHING.md`, the PR template and the icon pack's suite hub list it. Its notes moved here from the icon pack's changelog, whose `[Unreleased]` becomes that app's in-app What's New.
- **Release and test lanes.** `coreeq-v*` tags on main now build a signed, verified `coreeq-release.apk` and publish the versioned and floating `coreeq` releases; the `coreeq-test` prerelease updates only from pushes to `main`, so unreviewed PR and agent-branch code is never published. PRs build a debug artifact only.
- **First unit test.** `CorrectionLimits` holds the 40 Hz–8 kHz band and the +6/−12 dB caps; `CorrectionLimitsTest` pins them, and `tests/test_core_eq_parity.py` holds them equal to `tools/core_eq_dsp.py`.
- **Fifth research pass: Android TV audio app market and competitive analysis.** `docs/research/core-eq-android-tv-market-and-competitors-2026-09-28.md` surveys the current Android TV audio market across TV-native Play Store apps (SoundWave TV, TV DSP Center), sideloaded mobile engines (Poweramp Equalizer, Wavelet, Volume Booster Goodev), and OEM auto-calibration systems (Sony Bravia Acoustic Auto Calibration, LG AI Acoustic Tuning, Samsung SpaceFit). It identifies the unoccupied market quadrant: existing TV apps are manual graphic sliders with zero measurement, phone tools are unusable without a mouse, and OEM auto-calibration shuts down the moment an external soundbar or HDMI ARC device is connected. Core EQ is the only solution combining remote-mic room measurement, modal physics, speech intelligibility targets, and companion export to Poweramp Equalizer.
- **Full production application build: DSP core, measurement engine, effect ladder, profiles, and TV UI.** Implemented the complete Core EQ application inside `coreeq/` (`tv.corebuilds.eq`): (1) Kotlin DSP core in `tv.corebuilds.eq.dsp` (`DspConstants`, `Targets`, `Correction`, `Peaking`, `SyntheticRoom`) translating the reference mathematical chain into pure Kotlin with exact parity; (2) measurement engine in `tv.corebuilds.eq.measure` (`StimulusPlayer` for 10 s Farina swept-sine and pink noise playback; `CaptureEngine` with `VOICE_RECOGNITION` audio source, 1/3-octave real-time RTA spectrum tracking, noise floor metering, and energy-domain spatial power averaging); (3) effect ladder and lifecycle in `tv.corebuilds.eq.apply` (`EffectLadder` hardware capability probe, `SessionReceiver` for `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION`, and `EqService` foreground service preventing sleep/wake audio dropouts); (4) profile persistence and export in `tv.corebuilds.eq.export` (`ProfileStore` with SharedPreferences JSON storage pre-seeded with calibrated defaults, and `Formats` exporting Poweramp Equalizer `.txt` with `"Bands Overlap = Cascade"`, EqualizerAPO `GraphicEQ`, and `corebuilds.core-eq/1` JSON); (5) 10-foot Leanback TV UI with custom hardware-accelerated `CurveGraphView` and interactive D-pad `BandSlidersView` across Home, Measure, Profiles, and Capability screens; (6) `DspParityTest.kt` and Python parity suites pinning acoustic constants and formulas.
- **Sixth research pass: MEMS capsule acoustics, body shadowing, dialogue SII, and crossover dynamics.** `docs/research/core-eq-capsule-acoustics-body-shadow-and-dialogue-sii-2026-09-29.md` models the physical interaction between the remote microphone capsule, the human body, and home theater acoustic configurations. It reveals: (1) remote MEMS packages exhibit a Helmholtz front-chamber resonance at 15–21 kHz which is physically eliminated by the 16 kHz BLE ATVV decimation low-pass filter, making 40 Hz–8 kHz response exceptionally linear ($\pm 1\text{ dB}$); (2) human torso reflections within 15 cm of the chest induce comb-filtering notches at 800–2600 Hz, requiring an extended-arm protocol ($\ge 35\text{ cm}$) and a 35 Hz high-pass filter for hand-tremor rejection; (3) ANSI S3.5-1997 Speech Intelligibility Index (SII) proves that 71.6% of speech intelligibility is concentrated in the 1–4 kHz bands, whereas low-frequency room modes ($<300\text{ Hz}$) cause severe upward auditory masking over consonants; (4) subwoofer latency differentials (10–25 ms in wireless subs) create severe destructive phase interference at the 80–100 Hz crossover that must not be equalized with positive boost filters; (5) multi-seat spatial variance identifies global axial modes (safe to cut up to $-12\text{ dB}$) versus localized position-dependent interference nulls.

