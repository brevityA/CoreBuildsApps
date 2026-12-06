# Core Builds Launcher changelog

Each released section's bold leads become the "what's new" lines the in-app
updater shows (tools/generate_release_metadata.py reads the section whose
version the tag publishes).

## [0.3.2] — 2026-12-06

- **Installs past Play Protect.** Google Play Protect blocked 0.3.1 ("App blocked to protect your device") because it declared an accessibility service and a notification listener. The launcher now declares neither.
- **Core Keys add-on.** Quick settings over any app, remote buttons, auto-switch, start-up and Now playing moved into an optional add-on, offered in setup and Customise › System. It uses the launcher's settings; Play Protect may still block it.
- **App name.** The beta shows as Core Builds Launcher, not "Private".
- **Core stays Home on Google TV.** Google TV kept opening its own launcher even with Core chosen as the Home app (its launcher's Home filter outranks every other). With Core Keys on and Customise › Remote › Core is Home on, Core now opens whenever that launcher's Home screen comes up: Home, Back out of an app, waking the TV. Setup shows Home as on when this is working.
- **Quicker back to Home.** Returning from an app no longer re-reads every app's label and art when nothing was installed, updated or removed (Android's package-change counter), and the reloads wait until the rows have risen.
- **Sharper app thumbnails.** The app art in Customise lists (adding favourites, per-app pages) looked pixelated: card-size art was squeezed into a 32 dp thumbnail in one step. It is now scaled down in filtered halves and kept.
- `tests/test_gradle_envelope.py` holds the launcher to no services and the add-on to exactly the two.

## [0.3.1] — 2026-12-06

- **First-run setup.** Pick a look, connect the extras (Home app, Continue watching, Quick settings, Now playing, updates) and a tour of what Core can do. Run it again from Customise › System.
- **Updates in the app.** Customise › System › Updates checks the Core Builds releases, downloads the new beta, checks it is this app signed with the same key, and Android asks you to confirm.
- **Signed with the Core Builds key.** Betas now install over each other. 0.3.0 used a throwaway key: uninstall it once.
- **Up to 6 rows per app** from a Home feed.

## [0.3.0] — 2026-12-06

- **First public beta.** Themes, backgrounds, Continue watching, app rows and Home feeds, scrolling options, top bar widgets, Quick settings, remote buttons, TV inputs and performance tiers.
