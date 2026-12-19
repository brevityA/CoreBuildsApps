# Core Drive

A driving screen for Android phones in the Core Builds look: big tiles you can hit
with one thumb, what's playing with its controls, one-tap navigation, and Core Drive
opening by itself when the phone connects to the car's Bluetooth.

Prototype `0.2.1` (versionCode `3`), package `tv.corebuilds.drive`, Android 13+
(`minSdk 33`). Not a suite app yet: no `suite.json` entry, no tag and no release.
`core-drive-ci.yml` builds, unit-tests and lints it and keeps the APKs as artifacts.

## What v1 does

| Area | What it does |
|---|---|
| Home | Clock and date, GPS speed (km/h or mph), Day/Night button, landscape and portrait layouts |
| Now playing | Title, artist, art and the app's name for whatever is playing; Previous, Play/Pause, Next. Tap the art to open the app |
| Navigate | Opens the chosen maps app (Google Maps, Waze, OsmAnd, OsmAnd+, or Android asks). Home and Work tiles start directions to a saved address |
| Favourite apps | Up to 8 app tiles, in the order picked |
| Car | Pick the car's Bluetooth once; Core Drive opens when it connects and closes when it disconnects (both switches on by default) |
| Messages | New messages during a drive, from any app with a standard message notification (Google Messages, WhatsApp, Messenger, Instagram, Telegram, Signal…), shown on Home and read aloud. Reply by voice (read back, sent after a 4-second countdown you can cancel) or with one tap: "On my way", "Driving, I'll reply soon", "Can't talk, I'll call you later" |
| Auto-reply | Off by default. Once per person per drive, never to groups, per-app switches, wording editable |
| Calls | Incoming calls fill the screen with Answer / Decline; in a call, a bar with the caller, a timer and Hang up. Works from the phone app's own call notification, so it also covers WhatsApp-style app calls. Up to 6 favourite contacts as call tiles |
| Voice | Mic button: "navigate home", "take me to …", "find a petrol station", "play" / "pause" / "next", "call Sam", "read my messages", "reply", "open Spotify". Uses the phone's offline recogniser when its language pack is installed, otherwise the regular one |
| Maps beside Core Drive | Navigate, Home, Work and voice directions open the maps app (Waze, Google Maps, OsmAnd) in split screen, with Core Drive as a slim panel beside it: clock, speed, mic, now playing, Home/Work/people/apps. Settings → Maps open → Full screen turns it off |
| Floating bar | Off by default; needs "Display over other apps". During a drive, while Core Drive is out of sight, a bar on the left edge: back to Core Drive (red dot = new messages), play/pause, next, mic. Drag it by its handle |
| Do Not Disturb | Off by default. Priority only from the start of a drive to its end, then back to what it was (unless you changed it meanwhile) |

A drive is on while Core Drive is open (Back on Home keeps it running behind other apps) or the
chosen car is connected. Messages are read, answered and auto-replied only during a drive.

Day/Night defaults to Auto: night from 19:00 to 07:00 by the phone's clock.

## Permissions and access

- **No `INTERNET`.** Maps open in the driver's own maps app; nothing leaves the phone.
- **Location** (optional): only for the speed readout, only while Core Drive is open.
- **Notification access** (optional): Android lists media sessions only to an app
  with it, and it is how Core Drive sees messages and calls. It acts on them only
  during a drive and keeps the last few messages in memory for the Home card.
- **Microphone** (optional): only while the mic strip is listening.
- **Phone calls** (optional): one-tap calls to favourite contacts. Without it a
  contact tile opens the dialler with the number in. Contacts come from Android's
  picker, so there is no contacts permission: Core Drive keeps only the name and
  number you pick. Answer, Decline and Hang up use the call notification's own
  buttons, so they need no permission either.
- **Do Not Disturb**: notification access already allows it; the switch is off by default.
- **Display over other apps** (optional): only for the floating bar, switched on in Android's settings.
- **Companion device** (`REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE`): the car is
  picked in Android's own device picker. That link is also what lets Core Drive
  open itself from the background when the car connects, which Android otherwise
  blocks.
- `allowBackup="false"`.

## Build

```
cd drive
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

The release build is shrunk with R8 (1.82 MB). 27 unit tests cover navigation and
search links, the speed readout, Day/Night, which media session is shown, the car
rules, storage, voice commands and name matching, which notifications count as
messages (and that your own reply is never read back), the auto-reply rules, call
states and timers, the drive session and restoring Do Not Disturb.

## Checked so far

On an Android 15 phone emulator (Pixel-size, portrait and landscape): Home in both
layouts, Now playing against a test media session (title, art, Next and Pause
reached the player), Home tile handing `google.navigation:` directions to Google
Maps, favourite tiles, Day/Night, Settings, and Android's car picker opening. The
same checks pass on the shrunk release build.

Not checked yet: the car link end to end (the emulator has no Bluetooth devices),
GPS speed while moving, and real music apps (Spotify, YouTube Music). Those need a
phone in a car.

### v0.2 on the emulator

Android 15 phone emulator, debug and shrunk release builds, with a test messenger and
caller (not in the repo) posting standard message and call-style notifications:
message card and read-aloud (music ducked, then released); quick reply delivered;
auto-reply sent once to a person, not again to them, not to a group, with Core Drive
in the background; ringing screen in landscape, Answer, in-call bar with timer, Hang
up, Decline; Do Not Disturb on when switched on mid-drive and back off when the drive
ended; the mic strip listening and falling back from the offline recogniser when its
language pack is missing. Not checked: speech itself (the emulator has no voice input),
real WhatsApp/Messages/Telegram notifications, and real phone calls.

### v0.2.1 on the emulator

Navigate from Home opened Google Maps beside Core Drive (Android logged "Enter split
screen"); the slim panel and the message card fit the half screen. The floating bar
showed over full-screen Maps and the home screen once Core Drive was out of sight; Next
reached the player, the badge counted a new message, the bar dragged and stays on
screen, its car button and mic brought Core Drive back (listening), and it went away
when the drive ended. Waze itself is not on the emulator: side by side with Waze is
unchecked until the car test.

## Next

v0.3: learns your routine (likely destination and music by time and day), remembers
where you parked, resumes music when the car connects, trip log with a break reminder
after about 2 hours, Fuel and Rest stop tiles, phone heat and battery warnings.
