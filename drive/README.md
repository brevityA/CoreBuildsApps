# Core Drive

A driving screen for Android phones in the Core Builds look: big tiles you can hit
with one thumb, what's playing with its controls, one-tap navigation, and Core Drive
opening by itself when the phone connects to the car's Bluetooth.

Prototype `0.1.0` (versionCode `1`), package `dev.corebuilds.drive`, Android 13+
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

Day/Night defaults to Auto: night from 19:00 to 07:00 by the phone's clock.

## Permissions and access

- **No `INTERNET`.** Maps open in the driver's own maps app; nothing leaves the phone.
- **Location** (optional): only for the speed readout, only while Core Drive is open.
- **Notification access** (optional): Android lists media sessions only to an app
  with it. Core Drive reads media controls, not notifications.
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

The release build is shrunk with R8 (1.73 MB, from 16.7 MB unshrunk). Unit tests
cover navigation links per maps app, the speed readout, Day/Night, which media
session is shown, the car open/close rules and favourites storage.

## Checked so far

On an Android 15 phone emulator (Pixel-size, portrait and landscape): Home in both
layouts, Now playing against a test media session (title, art, Next and Pause
reached the player), Home tile handing `google.navigation:` directions to Google
Maps, favourite tiles, Day/Night, Settings, and Android's car picker opening. The
same checks pass on the shrunk release build.

Not checked yet: the car link end to end (the emulator has no Bluetooth devices),
GPS speed while moving, and real music apps (Spotify, YouTube Music). Those need a
phone in a car.

## Next

Calls and messages read aloud with voice replies, a voice button, and Do Not Disturb
while driving, as planned after v1.
