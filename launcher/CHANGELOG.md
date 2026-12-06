# Core Builds Launcher changelog

Each released section's bold leads become the lines the in-app update prompt
shows (tools/generate_release_metadata.py reads the section whose version the
tag publishes). Bullets under `### Fixed` show as fixed, the rest as new; the
first sentence after a lead is its detail line.

## [0.3.3] — 2026-12-07

### Fixed

- **Updates install.** 0.3.1 and 0.3.2 stopped at "Installing…": Android's answer to the install never reached Core, so its confirmation never opened. Install 0.3.3 once by hand (Downloader code `9745273`); later versions install from Core.
- **Photos the right way up.** Portrait phone photos set as the wallpaper showed sideways. Core now follows the photo's orientation tag.
- **Wallpaper on start.** After a restart the wallpaper came up seconds after the rows (8 s on the emulator), behind weather and feed downloads. It now loads on its own.
- **Customise titles.** The panel heading read "BACKGROUND › BACKGROUND › BACKGROUND". Repeats are gone.

### New

- **New version prompt.** When an update is out, Home shows what's new and what's fixed, with Update now and Later. Later asks again after 3 days; Customise › System › Updates › Later stops it for that version.
- **What changed, after updating.** The first Home after an in-app update lists the new version's changes once.

## [0.3.2] — 2026-12-06

- **Installs past Play Protect.** Google Play Protect blocked 0.3.1 ("App blocked to protect your device") because it declared an accessibility service and a notification listener. The launcher now declares neither.
- **Core Keys add-on.** Quick settings over any app, remote buttons, auto-switch, start-up and Now playing moved into an optional add-on, offered in setup and Customise › System. It uses the launcher's settings; Play Protect may still block it.
- **App name.** The beta shows as Core Builds Launcher, not "Private".
- **Core stays Home on Google TV.** Google TV kept opening its own launcher even with Core chosen as the Home app (its launcher's Home filter outranks every other). With Core Keys on and Customise › Remote buttons › Core is Home on, Core now opens whenever that launcher's Home screen comes up: Home, Back out of an app, waking the TV. Setup shows Home as on when this is working.
- **Quicker back to Home.** Returning from an app no longer re-reads every app's label and art when nothing was installed, updated or removed (Android's package-change counter), and the reloads wait until the rows have risen.
- **Sharper app thumbnails.** The app art in Customise lists (adding favourites, per-app pages) looked pixelated: card-size art was squeezed into a 32 dp thumbnail in one step. It is now scaled down in filtered halves and kept.
- **Core Keys stays on.** A force-stop or a cleaner app switches an accessibility service off (Android clears the setting). Core now shows Core Keys as Stopped rather than Off, and after one command from a computer (`adb shell pm grant <package> android.permission.WRITE_SECURE_SETTINGS`) switches it back on by itself; Customise › Remote buttons › Keep Core Keys on.
- **Says when Android blocks Core Keys.** Android 13 and later keep an app installed from a file out of Accessibility, and Google TV's Settings accepts OK and does nothing, with no "Allow restricted settings" to find. Core shows it as Blocked and says to install Core Keys from Customise › System › Updates instead.
- **Quiet first run.** Android's TV listings question no longer covers the welcome page; setup's Continue watching row asks.
- `tests/test_gradle_envelope.py` holds the launcher to no services and the add-on to exactly the two, and the release workflow fails if the add-on's dex lacks either service class: a build had shipped the manifest without the code.

## [0.3.1] — 2026-12-06

- **First-run setup.** Pick a look, connect the extras (Home app, Continue watching, Quick settings, Now playing, updates) and a tour of what Core can do. Run it again from Customise › System.
- **Updates in the app.** Customise › System › Updates checks the Core Builds releases, downloads the new beta, checks it is this app signed with the same key, and Android asks you to confirm.
- **Signed with the Core Builds key.** Betas now install over each other. 0.3.0 used a throwaway key: uninstall it once.
- **Up to 6 rows per app** from a Home feed.

## [0.3.0] — 2026-12-06

- **First public beta.** Themes, backgrounds, Continue watching, app rows and Home feeds, scrolling options, top bar widgets, Quick settings, remote buttons, TV inputs and performance tiers.
