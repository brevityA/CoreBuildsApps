# Core Builds Launcher — private prototype

An installable, **private-use** Android TV / Google TV HOME launcher experiment. This is not a suite release: it has no `suite.json` entry or store listing. The only distribution lane is a dispatch-only GitHub **pre-release** that attaches the public test APK (the `beta` build: not debuggable, signed with the suite release key) for a `launcher-v*` tag, plus a floating `launcher` release whose [`core-builds-launcher.apk`](https://github.com/brevityA/CoreBuildsApps/releases/download/launcher/core-builds-launcher.apk) is always the newest beta and which installed betas update from; see [Private pre-release lane](#private-pre-release-lane).

**Supported Android: 9 (API 28, Fire OS 7) to the latest.** `minSdk` is 28 and `targetSdk` 37. Home opens with a focused card on API 30, 31, 32, 33, 34 and 35 under Robolectric; API 28 has been run on an emulator only. The private build runs on the owner's XGIMI projector, but the device checklist below has not been run against it; see [the device checklist](#required-physical-device-validation-merge-gate).

## What 0.4 to 0.6 add

The current beta is **0.16.0** (versionCode `40`). [CHANGELOG.md](CHANGELOG.md) has every change; the main ones since 0.3:

- **Your phone, kids' limits and a look gallery (0.16.0):** scan a code to use a phone as the remote, keyboard and set-up page, on your own network and with no app; TV time a day and a bedtime behind a PIN; whole looks put on with one press; Countdown, Photos and App shortcuts widgets, up to three of each; twelve languages (machine drafts, not yet checked by native speakers).
- **Show art, layouts of your own and an update bell (0.15.0):** the show you are on can fill the screen; Control Room, Now Line and Hive are redrawn, each with a Customise page; a bell lists apps with an update; a screensaver with OLED protection comes on when Home is left alone. Core now runs on Android 9 and up from the same download, and offers a TV only what its Android can install.
- **Make Home yours (0.4 to 0.5):** colour themes, your own colours and clear themes for colour-blind viewers; rows of your own (up to 3); move or remove any row from Home; Motion feel; share a look as a file; name an input after what is plugged in; PIN lock, App stacks, a Glance line and Core search.
- **Folders, widgets and more rows (0.10.1):** folders in All apps, Android widgets on Home, six My rows, On TV now and media app library rows, Core's own screensaver, Core in its own language, a background refresh about every half hour, and a self-repairing built-in adb.
- **Live TV and Scores (0.9.0):** Live TV inside Core from an Xtream Codes login or an M3U playlist with XMLTV, with a guide, favourites and up to 4 Home rows (Customise › Live TV); Scores from ESPN's public scoreboard as a widget and Home rows, off by default (Customise › Scores). Both are listed in [docs/NETWORK.md](docs/NETWORK.md).
- **Home layouts (0.8.0):** Control Room (a large picture of what the app in focus has on, Up next beside it, your apps below; the default for new installs), Now Line (a timeline of what you watched and what is coming up) and Hive (apps and widgets on a honeycomb), beside the Rows layout. Customise › Layout › Home layout.
- **Looks (0.7.0):** five looks, each with its own card shape, focus mark and layout: Core Signal (hex-cut cards, a signal rail, Ember diamonds; the default), Studio, Depth, Line and Core Classic (the 0.6 look). Customise › Look › Card shape puts one shape on every look. New installs open on the widget dashboard.
- **Customise (0.6.1):** a live preview shrinks Home into a small screen beside the menu, lights the part each page changes and names each change; Left or Play/Pause peeks at Home full size; Reset this page on Look, Background and Top bar.
- **Open apps (0.6.1):** a Quick settings tile and remote action that lists running apps, stops one or all, and clears app caches, then says how much memory and storage it freed (needs Core's adb access). OK on the This TV widget frees memory the same way.
- **Continue watching:** hide an app's shows (0.5.1); in 0.6.0, Keep shows for (Always, 7, 30 or 90 days) and Started shows only.
- **Remote buttons (0.6.0):** Double press beside Press and Hold, and per-app buttons that fall back to the everywhere setting.
- **Widgets and free movement (0.6.0):** Clock & weather, Now playing, This TV, Up next and a Radio widget that follows your music app; hold OK to move and resize a widget anywhere, give any row open space above it, and put the top bar at the top or bottom, left, centre or right.
- **Quick settings (0.6.0):** a Bluetooth tile and a Stats tile, which puts a card with RAM, CPU clock, temperature and network speed over any app (needs Core Keys).
- **adb commands with no computer (0.5 to 0.6):** Core runs its one-time commands itself, over the TV's network debugging port (0.5.0) or, from 0.6.0, after pairing once with the TV's Wireless debugging and the 6-digit code. Not yet tried on a real TV.
- **Customise › Advanced (0.6.0):** Tune this box, the performance tier, adb commands and the stats card in one group, so the everyday pages hold everyday settings.
- **Lighter:** the beta APK went from 3.2 MB (0.3.1) to 1.3 MB (0.6.0); Español, Deutsch, Français and Português (machine drafts, not yet checked by native speakers); every server Core contacts is listed in [docs/NETWORK.md](docs/NETWORK.md).

## What 0.3 adds

0.3 is the first public test build. It keeps 0.2's home screen and remote rules and adds:

- **Looks:** Core Signal, Studio, Depth, Line and Core Classic; accent from Core, the wallpaper or the focused app; per-row card size, titles and plates; fonts, text size, palettes and high contrast.
- **Background:** the Core Builds wallpaper feed with blur and slideshow, or a Core Motion video loop.
- **Rows:** Continue watching from Android's Watch Next list (with an optional hero), app channel rows, and **Home feeds**: an app can hand Core its own rows (LIVE badges, kick-off times, a guide card) through the contract in [docs/core-home-feed.md](docs/core-home-feed.md). Up to 6 rows per app, each one hideable.
- **Scrolling:** focus Snap or Glide, rows above Show / Dim / Hide, top edge fade Off / Soft / Long, bottom fade on or off.
- **Top bar:** clock styles, Open-Meteo weather, Now playing, and search.
- **Quick settings and remote buttons**, through an optional accessibility service (below).
- **TV inputs** as cards with custom icons, and auto-switch to an input that turns on.
- **Speed:** Smooth / Balanced / Light performance tiers, stepped down automatically when frames drop, and a cached Home for a quick cold start.

**Updates (0.3.1).** The GitHub beta checks `Latestrelease/launcher-version.json` at most every twelve hours when Home opens (Customise › System › Updates; it can be turned off). Update downloads the APK from the floating release, checks the feed's SHA-256, that it is this package at the version the feed named, and that it is signed by the key that signed this install, then hands it to Android's installer, which asks you to confirm. The private and debug builds are signed locally, so they say updates come with the GitHub beta instead. [Updates.kt](app/src/main/java/tv/corebuilds/launcher/Updates.kt), [CHANGELOG.md](CHANGELOG.md) (its bold leads are the update's what's-new lines).

**What it asks for.** 0.2 declared no permission; 0.6.0 declares seven. `INTERNET` carries the Core Builds wallpaper and Motion feeds (raw.githubusercontent.com), Open-Meteo weather, the posters apps publish to Watch Next and the update checks, all over HTTPS; nothing about the user is sent, and [docs/NETWORK.md](docs/NETWORK.md) lists every host. `ACCESS_NETWORK_STATE` draws the network icon in the top bar. `READ_TV_LISTINGS` reads Watch Next. `REQUEST_INSTALL_PACKAGES` and `UPDATE_PACKAGES_WITHOUT_USER_ACTION` are the updater's: Android asks you to confirm the first update installed through Core, and on Android 12 and later lets the ones after it install without asking. `RECEIVE_BOOT_COMPLETED` keeps Core Home after a restart. `POST_NOTIFICATIONS` is for the one notice sent when Home stops opening Core. **Since 0.3.2 the launcher declares no service.** Google Play Protect blocked the sideloaded 0.3.1 ("App blocked to protect your device") because it declared an accessibility service and a notification listener, so both moved to the optional **Core Keys** add-on (`<launcher package>.keys`, built from the same source by [keys/](keys/build.gradle.kts), same version and key). Its two services are off until the user grants them in Android's settings: `CoreKeysService`, an accessibility service that filters remote keys (the Settings key opens Quick Settings over any app; learned buttons; optionally the Home key opens Core) and never reads window content, and `MediaListener`, a notification listener used only so Android shares media sessions for Now playing. The add-on keeps no settings: it reads and writes the launcher's through `BridgeProvider` ([Bridge.kt](app/src/main/java/tv/corebuilds/launcher/Bridge.kt)), which answers only a caller that holds the launcher's signature permission and is its `.keys` package. Imported font files stay in the launcher, so Quick settings over other apps falls back to the system face for a custom font. Play Protect may still block the add-on; Core works without it.

## What 0.2 is

0.2 is a rebuild of the home screen in the "immersive list" pattern Android's TV design guidance describes, which Google TV, Projectivy and tvOS's top shelf all use in some form: a large preview of the focused item over a background that follows it, with rows of cards below. The research behind the choice is in [`docs/CORE_LAUNCHER_PROTOTYPE_RESEARCH.md`](../docs/CORE_LAUNCHER_PROTOTYPE_RESEARCH.md#home-screen-survey-and-the-02-direction-2026-11-05).

- **A background that follows focus.** The focused app's banner, softened and darkened behind the whole screen, cross-fading as focus moves; an app with no banner gets a glow in its icon's colour. Scrims from the left and the bottom keep text readable on any art. Customise offers it, a Core Builds glow, or plain Void.
- **The focused app, named large.** An eyebrow (Favourite, Recently opened, All apps), the app's name in Outfit Bold at 44sp (down to 30sp and two lines for long names), and what OK does.
- **Shelves of 16:9 cards.** Favourites (in your order, with an Add card at the end), Recently opened (the last five non-favourite apps, newest first; can be turned off), and All apps as a grid of 4, 5 or 6 cards a row. A TV app's banner fills its card; any other app shows its icon and name on a plate tinted from the icon.
- **Focus you can always see.** The focused card lifts 1.1x (the TV focus system's card scale) with a 3dp cyan ring drawn inside its own bounds, so no container can clip it. The focused row scrolls to one fixed line; rows above fade out instead of ending in a cut.
- **A remote that never surprises.** Every arrow is decided by the launcher, not Android's geometric search. Left/Right walk a row and stop at its ends; Up/Down move to the nearest card in the next row and stop at the last; Up from the first row reaches Customise and Down comes back to the card you left. Back closes a panel, ends a move, or returns to the first card; it never leaves Home. Home pressed on Home does the same.
- **Options in one side panel.** Hold OK on a card (or press Menu): Open, Add to / Remove from favourites, Move, Hide from All apps, Change artwork, App info. Customise uses the same panel. While a panel is open nothing behind it takes focus.
- **Custom artwork per app.** Change artwork offers:
  - the icon packs' own art for that app (the Core Builds banner and glyph, say), each applied with one press;
  - **Browse** for each pack that has an icon browser, which opens it through the open `ACTION_PICK_ICON` contract the Core Builds Icon Pack answers;
  - **Image on this TV**, a PNG or JPG through Android's file picker, copied into the launcher's own storage and capped at 960 px wide;
  - **Default**, to undo the pick.

  A pack pick is saved as a reference, so it redraws at any card size and follows pack updates. If the pack or file goes away, the app falls back to its default. **Customise › Custom artwork** lists every app with a pick and resets each with OK.
- **Customisation.**
  - **Artwork:** each app's own banner or icon, or any installed icon pack. Core Builds banners are used by default when the Core Builds Icon Pack is installed; Core Builds glyphs and other packs can be chosen. Apps a pack does not cover keep their own art.
  - **Background:** follows the focused app, Core Builds, or Void, with Light, Medium or Strong dim.
  - **Card size:** Compact (6 a row), Standard (5) or Large (4).
  - **Rows:** Recently opened row on or off, clock on or off.
  - **Favourites:** reorder them with Move (Left/Right, OK to finish). The Add card or Customise › Favourites picks apps.
  - **Hidden apps:** hide an app from All apps and Recently opened; Customise › Hidden apps lists them to bring back.
  - **Set as Home app** hands off to Android's settings, and **Reset home screen** asks twice.
- **Stays current.** Installing, removing or updating an app while Home is showing refreshes it.
- **Local and permission-free.** The manifest declares no permission at all. App discovery uses three narrow `<queries>` intents: the two launcher categories, plus `org.adw.launcher.THEMES` for icon packs. Favourites, hidden apps, settings and history stay in local `SharedPreferences`. 0.1's unordered favourites migrate once, in the A-Z order 0.1 showed them. A favourite that is uninstalled is remembered and comes back where it was if the app returns.

Wallpaper galleries, recommendations/channels, search, weather/scores, TV inputs, remote setup, and vendor-specific HOME-key workarounds remain out of scope.

### Implementation

- [LauncherActivity.kt](app/src/main/java/tv/corebuilds/launcher/LauncherActivity.kt): the home screen. Layout, the coalesced catalog scan, every arrow, move mode, and the state everything else shows.
- `*Pages.kt` (CustomisePages, LookPages, RowPages, SetupPages and nine more): the Customise and setup pages, one file per area, as extensions of LauncherActivity.
- [HomeViews.kt](app/src/main/java/tv/corebuilds/launcher/HomeViews.kt): the cards with their lift and ring, the Add card, the background, and the Customise pill.
- [SidePanel.kt](app/src/main/java/tv/corebuilds/launcher/SidePanel.kt): the right-hand sheet. Stacked pages, rows, and focus kept inside.
- [LauncherApps.kt](app/src/main/java/tv/corebuilds/launcher/LauncherApps.kt): launchable activities (TV entry preferred, permission-guarded entries skipped), with card art cached per app version.
- [CardArt.kt](app/src/main/java/tv/corebuilds/launcher/CardArt.kt): card art drawn once at card size (banners rounded, icons on a tinted plate), plus the 48 × 27 softened copy the background scales up.
- [IconPacks.kt](app/src/main/java/tv/corebuilds/launcher/IconPacks.kt): icon packs through the open appfilter contract. It reads `res/xml/appfilter.xml` (or `assets/appfilter.xml`) once per installed version, matching components first and then by package, and lists every drawable a pack maps to an app as its suggestions.
- [CustomArt.kt](app/src/main/java/tv/corebuilds/launcher/CustomArt.kt): per-app artwork. It covers pack references and imported images, reads a pack browser's result (resource reference first, else the bitmap it sent), and imports and deletes image files.
- [LauncherPreferences.kt](app/src/main/java/tv/corebuilds/launcher/LauncherPreferences.kt): ordered favourites with the 0.1 migration, hidden apps, bounded history, and the Customise settings.
- [LauncherUi.kt](app/src/main/java/tv/corebuilds/launcher/LauncherUi.kt): Outfit type, the focus lift, API 30-safe package queries, and immersive mode that is safe before `setContentView()`.

### Tests

The launcher CI job runs `:app:testDebugUnitTest` before lint and assemble. These tests run the real activity under Robolectric at 1920 × 1080, with invented apps whose icons and banners are drawn by the test; they prove behaviour on the platform's own framework code, not on a TV.

- [HomeScreenTest.kt](app/src/test/java/tv/corebuilds/launcher/HomeScreenTest.kt), 17 tests (API 35). It checks:
  - what Home opens on, and that every card and Customise is reachable by remote;
  - that row ends hold, and Up from the top goes to Customise and back;
  - that every focused card shows whole on screen, lift included, and that text fits, including a 57-character app name;
  - that options open with Hold OK and with Menu, Back returns to the card, and arrows stay inside the panel;
  - that Move reorders favourites and the order survives a restart, and Add puts a favourite at the end;
  - that Hide takes an app out of All apps and Hidden apps brings it back;
  - that Recently opened is right and its setting turns it off, card size changes the row and is saved, and background and clock apply at once;
  - that Home on Home returns to the first card, a newly installed app appears, and OK starts the TV entry;
  - that an image picked from the TV's storage becomes that app's card, is listed in Custom artwork, and resets with its file deleted.

  Renders land in `app/build/screens`.
- `HomeOpensTest`, in the same file: Home opens with a focused card on API 30–35.
- [ModelTest.kt](app/src/test/java/tv/corebuilds/launcher/ModelTest.kt), 9 tests. It checks:
  - first-run seeding and the 0.1 migration;
  - that reordering keeps an uninstalled favourite's slot;
  - recent history rules, and settings round trip and reset;
  - appfilter parsing with package fallback, and every drawable a pack maps to an app;
  - banner versus icon art;
  - custom-art storage, and both kinds of pack-browser result.
- [tests/test_gradle_envelope.py](../tests/test_gradle_envelope.py) pins the source and manifest invariants:
  - the HOME and launcher entry points;
  - exactly two permissions (INTERNET, READ_TV_LISTINGS), narrow queries, and two system-bound services;
  - HTTPS to three named hosts only, from three named files; no uninstall or kill code, and no forced Home role;
  - the Android 9 floor, the coalesced off-main-thread scan, the icon-pack contract, branding, and the release lane.

The 1920×1080 design illustrations and the [single-file offline HTML preview](../docs/mockups/core-launcher-offline.html) in [`docs/mockups`](../docs/mockups/README.md) are 0.1-era concepts, clearly labelled as such; the renders from `HomeScreenTest` show 0.2 itself.

## Build and install

Requires JDK 17 and Android SDK Platform 37 / Build Tools 36, matching the suite's current Gradle envelope.

```bash
cd launcher
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Up to 0.2 the debug APK installed as `tv.corebuilds.launcher.prototype.debug`. From 0.3 the debug and `private` builds install as `tv.corebuilds.launcher.prototype.xgimi` and the public `beta` build (`:app:assembleBeta`) as `tv.corebuilds.launcher.prototype.beta`, so each sits beside the others. Open **Core Builds Launcher · Private** from the TV app list.

## Obtain the exact debug APK for hardware validation

For the PR head, open a successful [Build and lint private launcher Actions run](https://github.com/brevityA/CoreBuildsApps/actions/workflows/core-launcher-prototype-ci.yml) and download its `core-builds-launcher-debug-<full-commit-SHA>` artifact. It contains `app-debug.apk` and `BUILD_COMMIT.txt`; the workflow checks out the PR head SHA and records that exact commit. Confirm the marker matches the SHA entered in the target-device record. Artifacts are retained for 14 days and are debug/test builds only, not a release or redistribution channel. If an artifact has expired, check out the exact recorded commit and build it with the commands above.

### Private pre-release lane

Tagged builds go through [core-launcher-release.yml](../.github/workflows/core-launcher-release.yml). It is **dispatch-only** by design: `tools/check_suite_truth.py` requires every workflow `tags:` glob to match a `tagPrefix` declared in `suite.json`, and the launcher deliberately has no entry there. Publish with:

```bash
git tag launcher-v0.6.0 <commit>
git push origin launcher-v0.6.0
gh workflow run core-launcher-release.yml \
  -f tag=launcher-v0.6.0 -f publish=true
```

The workflow runs the unit tests, builds the beta APK from that tag, re-runs the suite-truth, Gradle-envelope and launcher contract gates, writes `BUILD_COMMIT.txt`, and creates a **pre-release** whose assets are the APK copied to `core-builds-launcher-<version>-beta.apk` (a release asset takes its name from the file, not from a `path#label` suffix) plus `BUILD_COMMIT.txt`; the release body also records that APK's SHA-256. Re-running the job repairs an existing release with `gh release upload --clobber` rather than failing on it.

A client that holds `contents: write` but not `actions: write` can start the same job through `repository_dispatch`:

```bash
gh api -X POST repos/brevityA/CoreBuildsApps/dispatches \
  -f event_type=launcher-release \
  -f 'client_payload[tag]=launcher-v0.6.0' \
  -f 'client_payload[publish]=true'
```

Since 0.3.1 the beta is signed with the suite release key (the repository's `KEYSTORE_*` secrets, as Core EQ uses; the run refuses without them and refuses a debug-signed APK), and a published run also moves the floating `launcher` release and, last, commits `Latestrelease/launcher-version.json` to `main`. There is no `assembleRelease`; a tag alone publishes nothing until someone dispatches the workflow with `publish=true`, from the branch that carries this workflow. launcher-v0.3.0 was signed with the runner's throwaway debug key; later betas install and update over each other. Since 0.3.2 the lane also builds the Core Keys add-on (`:keys:assembleBeta`), attaches it as `core-keys-<version>-beta.apk` and to the floating release as `core-keys.apk`, and names it in the feed's `addon` block, which Core's System page and setup install from. The lane makes no suite-release claim.

To try it as HOME, open **Customise › Set as Home app**, choose the prototype in Android's Home-app settings, then press the remote's Home button. To revert, use the device's **Settings → Apps → Default apps → Home app** screen (wording varies by vendor) and select the previous launcher.

Some televisions restrict third-party HOME selection. Google TV is one: a Chromecast with Google TV on Android 14 has no Home-app picker ([report, January 2026](https://www.celsoazevedo.com/?p=3564)), so **Set as Home app** cannot make the prototype Home there. On Google TV, open the launcher from the app list, or put it on the remote's assignable button where the remote has one. Core never uses root. With the optional Core Keys add-on on, **Customise › Remote buttons › Core is Home** opens Core whenever Google TV's own Home comes up (since 0.3.2). The adb commands under **Customise › Advanced** (or **Customise › System › Core on this TV**) can also give Core the Home role, and **Make Core the only Home** switches the stock launcher off; that one is opt-in, can be undone, and its row says what others report (it can stop casting). Otherwise keep the app as a manually launched dashboard.

## Required physical-device validation: merge gate

**Current sign-off for 0.2: NOT RUN.** No device has run 0.2. This README section is the single source of truth for hardware-validation status and results.

**History: the 0.1 record.** The repository owner reported all eight 0.1 checks as PASS on a **Chromecast with Google TV** on 2026-11-04 (PR #435 review), against the `f01b5194bc71c3fd917b79ce5e6b02e19150d4e6` debug artifact, with no logs, screenshots, OS build, remote model or APK SHA-256 captured.

**Tested build vs shipped tag.** That pass attests to `f01b519`. The [launcher-v0.1.0 pre-release](https://github.com/brevityA/CoreBuildsApps/releases/tag/launcher-v0.1.0) was cut later from `7c017a5e7e5728e01f19cd46a34d5a42230ab761` (APK SHA-256 `6cdfbc4cd18da4ddad116e15b6d4494331e374ccf42cd03b255ef2f4fa308e9f`), whose three later review fixes are **not covered by the Google TV pass**.

**Known defect in launcher-v0.1.0: it closes as it opens on Android 11 and later.** `enterImmersiveMode()` ran before `setContentView()` and asked the window for its insets controller. From Android 11 (API 30), `Window.getInsetsController()` reads the window's decor view without creating it, so `onCreate` threw a `NullPointerException`. This was found under Robolectric on API 30–35 and confirmed in the API 34 framework bytecode, not on a device. `f01b519` has the same call order, so the 0.1 record and this finding cannot both hold for an up-to-date Android 11+ device. 0.2 reads the decor view's own controller, and `HomeOpensTest` opens Home on API 30–35 on every launcher PR.

**Validation owner:** Repository owner.

**Target completion date:** Not met for 0.2 or 0.3: `launcher-v0.3.0` is published as a beta for testers before this checklist has been run. Record their results below.

**Estimated effort:** About 45 minutes per device after the APK and device are set up.

Record the actual target, exact installed build, owner, date, and results below; do not merge until every required check passes on the target device(s).

### Target-device record

| Vendor / family | Manufacturer and model | Android / Google TV version | API level | Remote | Exact build under test (version + full commit SHA or APK SHA-256) | Tester and test date |
|---|---|---|---|---|---|---|
| — | Not run | — | — | — | — | — |

Record the exact APK installed, preferably its version and full source commit SHA or APK SHA-256; the current PR head is not evidence that a device was tested. Add one row per target device. If Fire TV or another vendor is an intended target, test and record it separately; otherwise do not claim compatibility for it.

### Results (0.2)

Use **NOT RUN**, **PASS**, **FAIL**, or **BLOCKED** in the status column.

| # | Procedure | PASS criterion | Status | Evidence / result |
|---|---|---|---|---|
| 1 | Open the launcher from the app list on the target. | Home opens and a card has a visible cyan ring; it does not close. | NOT RUN | |
| 2 | With only the D-pad, walk every row end to end; Up from Favourites to Customise and Down back; go to the last All apps row. | Left/Right stop at row ends; Up/Down land on the nearest card; focus never disappears or jumps to the top bar; the focused card is never clipped. | NOT RUN | |
| 3 | Watch the background while moving between a banner app and an icon-only app. | The background cross-fades to the focused app's art or colour; text stays readable. | NOT RUN | |
| 4 | Hold OK on a card, then press Menu on another. Walk the panel with Up/Down/Left/Right; press Back. | Both open App options; arrows stay in the panel; Back closes it and focus returns to the same card. | NOT RUN | |
| 5 | Add a favourite from All apps; Move it two places left; press OK; force-stop and reopen. | It is added at the end, moves as pressed, and keeps its place after the restart. | NOT RUN | |
| 6 | Hide an app; find it in Customise › Hidden apps and show it again. | It leaves All apps and Recently opened, and comes back. | NOT RUN | |
| 7 | In Customise, change Artwork (with the Core Builds Icon Pack installed), Background, Background dim, Card size, Recently opened row and Clock. | Each change applies without leaving the panel and persists after a restart; Core Builds banners replace app art for covered apps. | NOT RUN | |
| 7a | Hold OK on an app › Change artwork: apply a Core Builds suggestion; then Browse the Core Builds pack and pick another icon; then pick an image from a USB drive; then Default. Restart between steps. | Each pick shows on that app's card at once and after a restart; Default restores it; Customise › Custom artwork lists the app until then. | NOT RUN | |
| 8 | HOME role: Customise › Set as Home app, select the prototype, press Home repeatedly (including from inside another app and from deep in All apps), then restore the previous Home app. | Home opens the prototype and returns to the first card; the previous Home app can be restored. | NOT RUN | |
| 9 | Install and uninstall an app (for example with `adb`) while Home is showing. | The new app appears and the removed one disappears without leaving Home. | NOT RUN | |
| 10 | Enable TalkBack; walk cards, the options panel and Customise. | Each card announces its name and the hold-OK hint once; panel rows announce their title, value and selected state. | NOT RUN | |

Persisting the exact focused card across process recreation is **not currently promised**; if required, add it to scope and record it as a separate check.

The launcher CI gate is separate from this table. It checks that the debug APK builds and lints, and that the screen tests above pass under Robolectric. It does not check that the UI works with a physical remote or TalkBack, and nothing here claims coverage of other vendors, other Android TV OS versions, or the unused release variant.
