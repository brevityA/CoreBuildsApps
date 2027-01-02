# Publishing CoreBuildsApps

This repo ships seven products from independent Gradle roots. Keep versioned tags and floating Downloader tags separate. Never use GitHub `latest/download` for permanent Downloader URLs because `latest` can point at the wrong app.

## Stable tags and assets

| Product | Versioned tag | Floating tag | Stable APK asset | Downloader |
|---|---|---|---|---|
| Icon Pack | `v<version>` | `iconpack` | `iconpack-release.apk` plus legacy `app-release.apk` | `5270601` |
| Icon Pack (glyph flavor) | none — ships in the icon pack's `v*` release | none | `corebuilds-glyphs-release.apk` | none |
| Icon Pack (glyph companion) | none — ships in the icon pack's `v*` release | none | `iconpack-glyphs-release.apk` | none |
| Core Line | `coreline-v<version>` | `coreline` | `coreline-release.apk` | `7375676` |
| Core Shift | `shift-v<version>` | `shift` | `coreshift-release.apk` | `8829421` |
| Core Motion | `motion-v<version>` | `motion` | `coremotion-release.apk` | `[USER TO SUPPLY]` |
| Core Doctor (retired, no new releases) | `doctor-v<version>` | `doctor` | `coredoctor-release.apk` | `8664938` |
| Core EQ | `coreeq-v<version>` | `coreeq` | `coreeq-release.apk` | `3795982` |
| Core Builds Launcher (public beta, pre-release) | `launcher-v<version>` | `launcher` | `core-builds-launcher.apk` plus `core-keys.apk` | `9745273` |
| Core EQ (legacy test channel; publication disabled) | none | `coreeq-test` | `coreeq-debug.apk` | none |
| Icon Pack (test channel) | none — `workflow_dispatch` only | `iconpack-test` | `iconpack-test.apk` | `9255317` |

Do not create `line-v*` tags. Core Line is `coreline-v*`.

### The Icon Pack test channel

`iconpack-test` is a public prerelease lane driven by
`.github/workflows/iconpack-test-apk.yml`, dispatched by hand. It exists so a
build can be put on a real Android TV before it is tagged, and it is deliberately
**not** the production pack:

- package `tv.corebuilds.iconpack.test`, so it installs beside the real pack
  rather than over it;
- debug-signed — the workflow reads no `KEYSTORE_*` value;
- its updater authority is `…test.update`, so **it never auto-updates**. Anyone
  who installs it stays on that build until they sideload another.

Each dispatch force-moves the `iconpack-test` tag and replaces the asset, so the
filename is load-bearing: `iconpack-test.apk` is baked into a numeric code that
cannot be repointed afterwards. Never add a version or commit sha to it.

### Core EQ test channel

`coreeq-test` is a retained legacy prerelease; automatic publication is disabled.
Do not update, delete or retract it without explicit user confirmation. Its APK
has package ID `tv.corebuilds.eq.debug`, separate from the requested main app.
Core EQ itself is beta: publish beta testing builds of `tv.corebuilds.eq` through
`coreeq-v<version>`, which updates `coreeq` and its updater feed only after signing
and API 30/37 emulator install checks. These checks do not qualify real TV/phone
audio paths, acoustic response or microphone calibration. Record outstanding
hardware qualification in the app changelog and release notes; it does not block
beta availability.

The first test APK signed by the stable certificate cannot update an older
runner-debug-signed test APK: uninstall only the test package once, then install
the new build. Production `tv.corebuilds.eq` is a separate package and is not
removed.

Release builds also carry an in-app updater of their own:
`Latestrelease/coreeq-version.json` is the feed, a `coreeq-v*` tag writes it
from the APK it just published, and nothing else may touch it — a feed that
names a build before the release carries that APK is how users are told about
an update that cannot install. The test package is handed a blank feed by
Gradle, so `coreeq-test` never offers an APK it could not install over itself.
`tests/test_core_eq_update_contract.py` holds both halves.

## Before tagging

1. Update `suite.json`.
2. Update the selected app Gradle `versionName` and `versionCode`.
3. For Icon Pack, also update `tools/catalog.json` `meta.version`, `Latestrelease/version.json`, and run all four generators.
4. For updater apps, ensure matching metadata in `Latestrelease/`. Core EQ is the
   exception during preparation: leave its published feed unchanged until the
   tag workflow writes it from the downloadable signed APK. It may lag the build,
   never lead it.
5. For Icon Pack, run the emulator pass on an Android TV emulator kept for the
   pack (it installs and uninstalls the pack and its glyphs twin):

```bash
./gradlew :app:assembleBannersDebug :glyphs:assembleDebug
tools/emulator_pass.sh emulator-5560 [path/to/iconpack-play.apk]
```

   It covers what `device-check.yml` does (install, discovery, launch, the
   count line) plus the glyphs twin's home screen and every pick path: through
   the pack, through the twin, the twin with no icon pack, and, given the Play
   APK, the twin falling back to the Play pack.

6. Run:

```bash
python tools/build_readme_badge.py
python tools/check_suite_truth.py
python tools/audit_contract.py
```

7. Let PR CI pass, merge the version-bump PR, and tag only a commit on `main`
   whose Gradle version matches the tag.

## Tagging

```bash
git tag <tag>
git push origin <tag>
```

The per-app workflow builds the stable APK asset and moves the matching floating tag/release. `suite-release.yml` covers the other four apps and can run as a signed dry-run from `workflow_dispatch`; publishing needs a tag push, because it names the release after the ref it ran on (see `docs/RELEASE-INFRA.md`). Icon Pack is not on its tag list — bare `v*` belongs to `build.yml`, which alone repoints the floating `iconpack` tag and ships `app-release.apk` plus the Glyphs companion.

### Core Line: `tools/release_coreline.sh`

Core Line has a script for the whole release, run from the repo root with `gh`
logged in. It reads the version from Gradle, so do the version-bump PR first.

```bash
tools/release_coreline.sh check      # read-only: main on the new version, CI green, tag free
tools/release_coreline.sh tag        # push coreline-v<version>; core-line-apk.yml publishes it
tools/release_coreline.sh metadata   # once the APK is live: opens the updater-metadata PR
```

`tag` needs no secrets on your machine: `core-line-apk.yml` signs with the
repo's `KEYSTORE_*` Actions secrets and moves the floating `coreline` release.
`release` is the fallback for when CI cannot publish; it builds and signs
locally and so needs your own copy of the key in `KEYSTORE_PATH`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, and refuses to publish if the
certificate differs from the APK already on `coreline`. `metadata` writes
`Latestrelease/coreline-version.json` from the published APK's SHA-256 and opens
a PR; merge it last, because installed copies act on it.

## Signing secrets

Keystores and Play credentials never go in git. GitHub Actions secrets:

- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

Every Android app in this repo, including Core EQ and the `coreeq-test` lane,
signs from this one set — there are no per-app secret names to add when a new
app, or a new channel for an existing app, starts publishing. `KEYSTORE_PATH`
is not a secret: the workflow decodes the bytes above to a runner temp file and
exports the path to Gradle.

Play credentials are `[USER TO SUPPLY]` and must be environment-scoped if Play upload automation is added.
