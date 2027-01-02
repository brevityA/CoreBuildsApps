<div align="center">

<img src="docs/apps-banner.png" alt="Core Builds Apps: the Core Builds Icon Pack and Core Builds Launcher, then Core Line, Core Shift, Core Motion and Core EQ" width="860">

# Core Builds Apps

**A home screen and an icon pack for your TV, and four more apps beside them.**

<a href="#-core-builds-launcher"><img src="docs/buttons/launcher.png" alt="Get the Launcher" width="200"></a>
<a href="#-core-builds-icon-pack"><img src="docs/buttons/icons.png" alt="Get the Icon Pack" width="200"></a>
<a href="https://brevitya.github.io/CoreBuildsApps/gallery/"><img src="docs/buttons/gallery.png" alt="See every icon" width="200"></a>
<a href="https://discord.gg/AwJ49yzbqT"><img src="docs/buttons/discord.png" alt="Join the Discord" width="200"></a>

[![Suite CI](https://github.com/brevityA/CoreBuildsApps/actions/workflows/suite-ci.yml/badge.svg)](https://github.com/brevityA/CoreBuildsApps/actions/workflows/suite-ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-00d4ff.svg)](LICENSE)
![Android TV](https://img.shields.io/badge/Android_TV-Leanback-8a4890.svg)
[![Discord](https://img.shields.io/badge/Discord-Core_Builds-5865F2?logo=discord&logoColor=white)](https://discord.gg/AwJ49yzbqT)
[![Reddit](https://img.shields.io/badge/Reddit-r%2FCoreBuilds-FF4500?logo=reddit&logoColor=white)](https://www.reddit.com/r/CoreBuilds/)
[![GitHub Sponsors](https://img.shields.io/badge/Sponsor-brevityA-EA4AAA?logo=githubsponsors&logoColor=white)](https://github.com/sponsors/brevityA)
[![Ko-fi](https://img.shields.io/badge/Ko--fi-Support_Core_Builds-FF5E5B?logo=kofi&logoColor=white)](https://ko-fi.com/branding_brevity)

</div>

Core Builds leads with two things for Android TV and Google TV: the **[Core Builds Launcher](#-core-builds-launcher)**, a home screen in public beta, and the **[Core Builds Icon Pack](#-core-builds-icon-pack)**. Beside them are four more free TV apps. Every app has a permanent APK link and a short card on this page, and all but Core Motion have a Downloader code. The table shows the current release of each suite app, and each suite app has a full guide in [`docs/apps/`](docs/apps/). Community: **[Discord](https://discord.gg/AwJ49yzbqT)** · **[r/CoreBuilds](https://www.reddit.com/r/CoreBuilds/)**. If one earns a place on your TV, you can support it through **[GitHub Sponsors](https://github.com/sponsors/brevityA)** or **[Ko-fi](https://ko-fi.com/branding_brevity)**.

---

<!-- suite-stamp:start -->
> | App | Current | What it does | Downloader | Release tag |
> |---|---:|---|---|---|
> | **[Core Builds Icon Pack](#-core-builds-icon-pack)** | `v2.8.0` | 1064 transparent icons + 132 wallpapers for Projectivy Launcher | `5270601` | [`v*` / `iconpack`](../../releases) |
> | **[Core Line](#-core-line)** | `v1.6.0` | Sports scores & channel RSS ticker (chyron) | `7375676` | [`coreline-v*` / `coreline`](../../releases) |
> | **[Core Shift](#-core-shift)** | `v2.3.7` | Android TV screensaver + motion wallpaper browser | `8829421` | [`shift-v*` / `shift`](../../releases) |
> | **[Core Motion](#-core-motion)** | `v1.0.0` | Projectivy wallpaper-provider plugin for Core Motion loops | none yet | [`motion-v*` / `motion`](../../releases) |
> | **[Core EQ](#-core-eq)** | `v1.15.0` | Room EQ measured per TV audio output, with manual/content-mode tone controls | `3795982` | [`coreeq-v*` / `coreeq`](../../releases) |
>
> The Icon Pack release also carries a glyphs-only pack — square art, no banners (`tv.corebuilds.iconpack.glyphs`) — Downloader `5804177`.
<!-- suite-stamp:end -->

The **[Core Builds Launcher](#-core-builds-launcher)** sits outside that table: it ships as a public beta from the [`launcher`](../../releases/tag/launcher) pre-release, versioned on its `launcher-v*` releases, with Downloader code `9745273`.

---

## Start here

| If you want to… | Install |
|---|---|
| Replace your TV's home screen with one built around your apps, Live TV and scores | [Core Builds Launcher](#-core-builds-launcher) (public beta) |
| Give your Projectivy Launcher a cleaner, consistent look | [Core Builds Icon Pack](#-core-builds-icon-pack) |
| Add live sports scores and channel information | [Core Line](#-core-line) |
| Browse and use motion wallpapers or screensavers | [Core Shift](#-core-shift) |
| Use motion wallpapers in Projectivy Launcher | [Core Motion](#-core-motion), after installing Core Shift |
| Tune your TV’s sound to your room | [Core EQ](#-core-eq) |

Start with the **Icon Pack** if you keep Projectivy Launcher, or the **Launcher** for a whole new home screen; it draws apps with any installed icon pack, this one included. If you want a more ambient home screen, add **Core Shift** and then **Core Motion**.

## Install any app

On a TV:

1. Install **Downloader** by AFTVnews from the Play Store or Amazon Appstore.
2. Enter the app's **Downloader code** from the table above, and install the APK when Android asks.
3. Open the app.

Core Motion has no Downloader code yet, so open its permanent APK link instead.

Each card below has a **permanent APK link**. It always serves the current release from that app's own floating tag, such as `iconpack` or `coreeq`. Don't use the repo-wide `releases/latest/download/…` URL: several apps release from this repo, so "latest" is whichever one shipped last.

Icon Pack, Core Builds Launcher, Core Line, Core Shift and Core EQ check for their own updates. Core Motion updates by installing the new APK over the old one.

---

## 🔷 Core Builds Icon Pack

**Transparent icons and 16:9 banners for Projectivy Launcher, plus wallpapers.** Every icon is drawn in one style: original geometry, one accent colour, transparent background. The pack applies banners by default; a square glyph build is one switch away. Home's **Missing icons** row lists the apps on your TV that have no icon yet and prefills the request for you.

**Install:** Downloader **`5270601`** · [permanent APK](https://github.com/brevityA/CoreBuildsApps/releases/download/iconpack/iconpack-release.apk) · then press **Apply** in the app. \
**More:** [browse and download every icon](https://brevitya.github.io/CoreBuildsApps/gallery/) · [guide](docs/apps/icon-pack.md) · [every mapped app](docs/IconPackList.md) · [wallpapers](Wallpapers/README.md) ([all 132 at a glance](docs/wallpapers-collection.jpg)) · [changelog](CHANGELOG.md)

## 🔷 Core Builds Launcher

**A home screen for Android TV and Google TV, in public beta.** Pick a layout (Control Room, Rows, Now Line or Hive) and Core draws every app with the icon pack you choose, Core Builds banners included. Live TV signs in to an Xtream Codes or M3U provider and adds a guide with catch-up, reminders, search and PIN-locked channel groups. Scores, folders and Android widgets sit on Home too, and **Make it yours** sets Home up from four questions. Settings stay on the TV: no account, no analytics. Android 9 and later.

**Install:** Downloader **`9745273`** · [permanent APK](https://github.com/brevityA/CoreBuildsApps/releases/download/launcher/core-builds-launcher.apk) · then choose **Core Builds Launcher** in Android's Home app settings; it takes over Home only when you do. It updates itself from Customise › System › Updates. \
**More:** [release notes](../../releases/tag/launcher) · optional [Core Keys add-on](https://github.com/brevityA/CoreBuildsApps/releases/download/launcher/core-keys.apk) for Quick settings over any app, remote buttons and Now playing (Google Play Protect may block it: it carries an accessibility service)

## 🔷 Core Line

**A TV-first sports and channel ticker.** It crawls the listings your channel apps already publish as RSS, with live ESPN, NHL and MLB scores. It is not a player and carries no streams. Pair it from your phone with a QR code, so a Fire TV remote never types a URL.

**Install:** Downloader **`7375676`** · [permanent APK](https://github.com/brevityA/CoreBuildsApps/releases/download/coreline/coreline-release.apk) \
**More:** [guide](docs/apps/core-line.md) · [changelog](ticker/CHANGELOG.md)

## 🔷 Core Shift

**An Android TV screensaver and motion wallpaper browser.** Browse, preview and download MP4 loops for Monet's video picker, or feed them to Projectivy through Core Motion and to Aerial Views as a screensaver. Works offline after the first sync.

**Install:** Downloader **`8829421`** · [permanent APK](https://github.com/brevityA/CoreBuildsApps/releases/download/shift/coreshift-release.apk) \
**More:** [guide](docs/apps/core-shift.md)

## 🔷 Core Motion

**The Projectivy wallpaper plugin for Core Motion loops.** It serves the motion feed and bundled loops to Projectivy Premium as launcher wallpapers.

**Install:** no Downloader code yet · [permanent APK](https://github.com/brevityA/CoreBuildsApps/releases/download/motion/coremotion-release.apk) · then pick **Core Motion** in Projectivy's wallpaper settings. \
**More:** [guide](docs/apps/core-motion.md)

## 🔷 Core EQ

**Measure the room you sit in, with the remote you already hold.** A sweep through the remote's microphone builds a room correction for each TV output, with Movie / TV, Everyday and Gaming tone modes on top. Each sweep gets a 0–100 recording score. Android 11 and later.

**Install:** Downloader **`3795982`** · [permanent APK](https://github.com/brevityA/CoreBuildsApps/releases/download/coreeq/coreeq-release.apk) \
**More:** [guide](docs/apps/core-eq.md) · [changelog](coreeq/CHANGELOG.md)

---

## Get help

The issue forms here are for icons: request one for an app the pack doesn't draw yet, or report one that isn't applying. Each link below opens with the right template, title and label already set. For anything else, ask on the [Core Builds Discord](https://discord.gg/AwJ49yzbqT) or [r/CoreBuilds](https://www.reddit.com/r/CoreBuilds/), and name the app, its version and your device.

<!-- issue-prefills:start -->
<!-- Generated from .github/ISSUE_TEMPLATE/ by tools/build_issue_prefills.py. Edit the forms and re-run it; --check fails this block on drift. -->
### Request an icon

Both issue forms are deep-linked: a report opens on the right template with
the right title and label already set — no chooser, no retyping the prefix.
Field values ride on the same URL. Only `input` and `textarea` fields accept
a prefill, so every required dropdown and confirm box is still answered by
the reporter — a link can never tick a gate for them.

| Open | Use it when | A link can prefill | Only in the form | Title / label |
|---|---|---|---|---|
| [🎨 New icon request](https://github.com/brevityA/CoreBuildsApps/issues/new?assignees=&labels=icon+request&projects=&template=1.new_icon_request.yml&title=%5BIcon%5D+) | Request an icon for an app that isn't in the pack yet. | App name\* · Component name · Store or download link\* · Anything else | Device type\* · Confirm | `[Icon]` · `icon request` |
| [🔧 Icon not auto-assigning](https://github.com/brevityA/CoreBuildsApps/issues/new?assignees=&labels=mapping&projects=&template=2.icon_not_applying.yml&title=%5BNot+applying%5D+) | The app is in the pack, but its icon doesn't appear on your device. | App name\* · The component name on YOUR device\* · Device and OS\* | Launcher\* · Confirm | `[Not applying]` · `mapping` |
| [💬 Feedback or a problem](https://github.com/brevityA/CoreBuildsApps/issues/new?assignees=&labels=feedback&projects=&template=3.feedback.yml&title=%5BFeedback%5D+) | Tell us what worked, what didn't, or what you'd change. The app's About → Send feedback fills in the build and device for you. | What happened, or what would you change?\* · App version and build\* · Device and Android version\* | Which part of the app?\* | `[Feedback]` · `feedback` |
| [🖼️ Share a launcher look](https://github.com/brevityA/CoreBuildsApps/issues/new?assignees=&labels=launcher+look&projects=&template=4.share_a_look.yml&title=%5BLook%5D+) | Send in how your Core Builds Launcher Home looks, for everyone to use. | Name of the look\* · Name to show as its maker\* · Core Builds wallpaper or Motion loop · Anything else | Your look file\* · Before you send it | `[Look]` · `launcher look` |

One app per issue, and check [docs/IconPackList.md](docs/IconPackList.md) by
name, drawable and package first — a listed app that isn't applying belongs
on the other form. On the TV, the Icon Pack's **Missing icons** row builds
the same links for the apps it finds and shows them as a QR code.
<!-- issue-prefills:end -->

---

## For developers

Each app is its own Gradle root with its own CI workflow and release tag. Don't merge the roots or repoint the floating tags.

| App | Source | Build | Notes |
|---|---|---|---|
| Icon Pack | `app/` | `./gradlew assembleDebug` | Everything generates from `tools/catalog.json`; see the [guide](docs/apps/icon-pack.md#for-developers) |
| Core Line | `ticker/` | `cd ticker/android && ./gradlew :app:assembleDebug` | Tests: `cd ticker && npm test` |
| Core Shift | `shift/` | `cd shift && ./gradlew :app:assembleDebug` | Feed check: `python tools/validate_motion_feed.py` |
| Core Motion | `motion-plugin/` | `cd motion-plugin && ./gradlew :app:assembleDebug` | |
| Core Doctor (retired) | `doctor/` | `cd doctor && ./gradlew :app:assembleDebug` | No new releases |
| Core EQ | `coreeq/` | `cd coreeq && ./gradlew :app:assembleDebug` | DSP reference: `tools/core_eq_dsp.py` |

The table at the top is generated from `suite.json` by `tools/build_readme_badge.py`, and `tools/check_suite_truth.py` fails CI when it drifts. Contributor guide: [AGENTS.md](AGENTS.md) · [CONTRIBUTING.md](CONTRIBUTING.md) · [publishing](PUBLISHING.md).

---

### Repository map

| Folder | Belongs to |
|---|---|
| `app/` | Core Builds Icon Pack |
| `launcher/` | Core Builds Launcher (public beta; not a `suite.json` app) |
| `ticker/` | Core Line |
| `shift/` | Core Shift |
| `motion-plugin/`, `motion-engine/`, `motion-shaders/` | Core Motion and its motion-feed infrastructure |
| `doctor/` | Core Doctor (retired) |
| `coreeq/` | Core EQ |
| `docs/` | User guides, app documentation, and shared assets |
| `tools/`, `tests/`, `patches/`, `gradle/` | Shared build, test, generation, and maintenance tooling |
| `Wallpapers/`, `glyphs/`, `assets/`, `views/`, `image-search/`, `wu-pack/` | Icon-pack and wallpaper assets or supporting components |

## Credits

Icon-pack conventions follow [Projectivy Icon Pack](https://github.com/SicMundus86/ProjectivyIconPack) by SicMundus86. Projectivy Launcher is by Spocky. App names and trademarks belong to their owners ([sources and notices](THIRD_PARTY_NOTICES.md)) — no endorsement implied.

*Retired September 2026: Core Builds Pixel Neon and Core Builds Pop. The suite keeps one icon pack; their last releases stay under their tags in [Releases](../../releases).*

*Retired January 2027: Core Doctor. It gets no more updates; the last release, `0.1.0`, still [downloads](https://github.com/brevityA/CoreBuildsApps/releases/download/doctor/coredoctor-release.apk) and its [guide](docs/apps/core-doctor.md) stays.*

Part of the [Core Builds](https://github.com/brevityA/Core-Builds) ecosystem · [Discord](https://discord.gg/AwJ49yzbqT) · [r/CoreBuilds](https://www.reddit.com/r/CoreBuilds/) · [GitHub Sponsors](https://github.com/sponsors/brevityA) · [Ko-fi](https://ko-fi.com/branding_brevity)
