# CoreBuildsApps agent guide

## Suite map

`suite.json` is the suite registry. It owns product names, current versions, package IDs, release prefixes, floating tags, Downloader codes, and Gradle roots.

| Product | Path | Package ID | Version | Downloader / stable tag |
|---|---|---|---:|---|
| Core Builds Icon Pack | `app/` with repo-root Gradle | `tv.corebuilds.iconpack` | `2.8.0` | `5270601` / `iconpack` |
| Core Line | `ticker/` + `ticker/android/` | `dev.corebuilds.line` | `1.5.2` | `7375676` / `coreline` |
| Core Shift | `shift/` | `dev.corebuilds.shift` | `2.3.6` | `8829421` / `shift` |
| Core Motion | `motion-plugin/` | `tv.corebuilds.motion` | `1.0.0` | `[USER TO SUPPLY]` / `motion` |
| Core Doctor | `doctor/` | `dev.corebuilds.doctor` | `0.1.0` | `8664938` / `doctor` |
| Core EQ | `coreeq/` | `tv.corebuilds.eq` | `1.15.0` | `3795982` / `coreeq` |

(Retired 2026-09-24: Core Builds Pixel Neon and Core Builds Pop. The suite
keeps one icon pack. Their shipped tags stay as history; do not resurrect
their modules, manifests or workflows.)

(Retired 2027-01-02: Core Doctor. It is off the README table, the banner and
the in-app suite hub, and gets no new releases. Its source, workflow, tags,
floating `doctor` release and Downloader code stay so existing links work.
`"retired"` in `suite.json` is what hides it; do not delete the entry.)

Three packages ship square or banner art, and only two of them are apps the
user opens. `tv.corebuilds.iconpack` is the icon pack (banners, the default);
`tv.corebuilds.glyphs` is its `glyphs` flavor — the same code, catalog and
wallpapers with the square appfilter, for a launcher that should apply glyphs
and nothing else; `tv.corebuilds.iconpack.glyphs` is the resource-only
companion the in-app toggle installs. The flavor, not a second module, because
two source sets cannot both provide `res/xml/appfilter.xml`: a second module
means a second copy of every resource, which is the drift that retired Pixel
Neon. It is not a suite product — no `suite.json` entry and no tag of its own;
it ships in the icon pack's `v*` release as `corebuilds-glyphs-release.apk`,
URL-only, with no Downloader code yet.

The companion (`tv.corebuilds.iconpack.glyphs`) is the one those two builds'
codes name: Downloader `5804177` resolves to its asset,
`iconpack-glyphs-release.apk`. Like the pack's own `5270601`, it is a
convenience pointer registered outside the repo, read out of the README suite
stamp (and the install steps in `docs/apps/icon-pack.md`) rather than a registry row — it must
never be repointed at another asset, exactly like a floating tag. Do not move
it to the flavor's `corebuilds-glyphs-release.apk`: the two assets are one
edit apart and the labels are one word apart, so `tests/test_glyphs_pack.py`
and the doc comment in `tools/build_readme_badge.py` are what keep this
straight.

`glyphs/` is the one intentional exception to "one app, one Gradle root",
and it is not a separate product: Core Builds Glyphs Pack
(`tv.corebuilds.iconpack.glyphs`) is the icon pack's square companion,
released in the same `v*` release as `iconpack-glyphs-release.apk` and
versioned from `app/build.gradle.kts`. Banners are the icon pack's default
(again, since 1.9.5): its appfilter maps every app to the 16:9 banner. A
launcher auto-applies whatever the selected package's appfilter maps, so the
in-app Banners/Glyphs toggle works by pointing launchers at one package or the
other (`GlyphsCompanion.kt`). The companion has no Kotlin, no dependencies and
no duplicated catalog art: `python tools/build_icons.py` writes its square appfilter and
browser (and the `glyphs` flavor's identical copies under `app/src/glyphs/`,
which `build_banners_pack.py --check` holds byte-equal),
`python tools/build_banners_pack.py` derives the icon pack's banner XML
from them (run it after `build_icons.py` and `build_banners.py`), and its Gradle
build copies the glyph WebP from `app/`. Its two Java activities split by window:
`.GlyphsActivity` is the translucent carrier for the launcher discovery filters
and forwards icon picks to the icon pack, and `.GlyphsHomeActivity` is the
drawer / TV-row entry, so an installed companion can actually be opened and says
what it covers. That entry is deliberate but bounded — one framework-widget
screen, no dependencies, and the discovery filters stay on the carrier;
`tests/test_glyphs_pack.py` pins all three. It is still not a second icon pack.
`tests/test_glyphs_pack.py` holds the package name, manifest filters, asset
filename and release workflow together. (1.9.4 shipped the opposite split, a
Banners companion `tv.corebuilds.iconpack.banners`; it is retired - do not
resurrect `banners/`.)

`views/` is not a product and must not become one by accident. It is the
Core Views catalogue — a content line for aerial loops that publishes two
feeds (`views/aerial-entries.json` for Aerial Views, `views/overflight-feed.json`
for Overflight) from one source, `views/catalog.json`. It has no Gradle root,
no `suite.json` row, no release tag and no APK. Media goes on the `views`
release lane, never into git; a view with `status: planned` publishes nothing,
so an unrendered entry cannot become a dead URL in a user's screensaver. The
consumer parses with `ignoreUnknownKeys = true`, which is why
`tools/build_views_feed.py` validates rendition key names itself and
`tests/test_views_feed.py` pins the app's `timeOfDay` / `scene` vocabularies.
Imagery is a licence decision with a flag attached: `render_views.py` carries a
`redistributable` verdict per basemap and `--for-publish` refuses a source that
may not ship, a view whose credits omit the required attribution, and a move
that wants more zoom than the imagery has. Do not add a basemap to that table
without a licence you can point at.
Half the season already plays, through the icon pack rather than through an
app of its own: `LiveWallpaperService` plays twelve loops generated from the
same catalogue — drawn contour art on each view's **real** camera track, not
renders of the place, because no rendition exists yet. Those loops are
`tools/build_coreviews_loops.py` over `tools/coreviews_roster.py`, their
Kotlin list is `tools/build_coreviews_kt.py` into `CoreViewsLoop.kt`, and
`LiveLoop.LOOPS` is that list appended to the Motion line's (Motion first, so
the shipped default does not move). `docs/CORE_VIEWS_WALLPAPERS.md` is the
map; `tests/test_coreviews_wallpapers.py` holds the catalogue, the roster, the
committed MP4s and the Kotlin list together, and fails if a rendition is
claimed before one is rendered.
If Core Views ever ships an app, that is a new product with an ID from
`tv.corebuilds.*` and it goes through this file's normal lifecycle — not a
gradual accretion onto the content line.

Do not merge Gradle roots. Do not split the GitHub repo. Do not rename package IDs. Do not repoint floating Downloader tags. New apps use `tv.corebuilds.<name>`; the current `dev.` IDs are history, not a style to copy.

## One rule

`tools/catalog.json` is the only source of truth for the icon pack. Never hand-edit generated icon XML, icon/banner art, `aliases.xml`, `keep.xml`, `docs/IconPackList.md`, `docs/preview.*`, or generated wallpaper output under `Wallpapers/series-8-amoled/**`, `Wallpapers/series-9-deep-space/**` and `Wallpapers/series-10-cinema/**`. `views/catalog.json` is the source of truth for the Core Views loops: never hand-edit `CoreViewsLoop.kt`, the MP4s in `Motion/live/coreviews-*`, their posters or `app/src/main/assets/coreviews_thumbs/**` — regenerate them.

Classic pack changes run the four generators and the validator:

```bash
python tools/icon_palette.py         # 18-colour fallback palette for icons with no brand colour
python tools/classify_families.py --write  # researched functional shells for generic app-letter rows
python tools/fit_classic_glyphs.py   # optical fit of undersized/off-centre glyphs; reads the catalog
python tools/build_icons.py
python tools/build_banners.py
python tools/build_banners_pack.py   # the icon pack's banner XML from the glyph companion's; needs the banner art above
python tools/build_branding.py
python tools/build_brand_preview.py
python tools/validate.py
python tools/check_lookalikes.py     # no new pair of brands whose icons match at tile size (ratchet baseline)
python tests/test_icon_identity.py    # 70 style/colour/reference/mapping regressions
```

A glyph that is a bare letter or a bare shape will usually collide with
another brand's. When `check_lookalikes.py` names a new pair, give one of
them the cue its brand actually has (the word, if its logo is a word),
never an entry in `tools/lookalike_baseline.json`.

Paste the validator receipt. Current receipt: `Validated 1026 icons · 1967 components`.

**The pack identity takes precedence over literal vendor-logo reproduction.**
Reviewed brand entries use `style: core_monoline`: 32px rounded primary strokes,
26.2px / 21.8px detail, no solid fills/effects/containers, and one accent —
or, where the brand's own logo is two-tone, a catalog `secondary`
(`color`, the glyph `parts` it paints, and a `source`; white is drawn as the
Brand Guide off-white, the kicker keeps the primary colour). Keep
the common stroke-letter name + icon-coloured category banner (no rail since
2.0.1) for NoBuffr and every
other reviewed app. One exception: a mark that already spells the app's name
in the pack's own stroke letters (Hulu, CNN) takes `banner_style: wordmark`,
the category over the mark, so the name is not said twice (a single word the
square breaks over two lines is set on one). Vendor lettering is
still never used.

Catalog `artwork` entries are `usage: reference-only`: pinned SVG hashes, URLs
and rights, never a live glyph registry. Actual geometry belongs in
`tools/glyphs.py`.
`brand` groups must share glyph and accent. The pack applies its shared
`tools/icon_style.py` contrast fallback without rewriting the source accent.
See `THIRD_PARTY_NOTICES.md` and `docs/research/icon-fidelity-and-demand-2026-09.md`. Brand language for this suite: `docs/BRAND-GUIDE.md`.
For the current request-batch visual receipt, run
`python tools/build_icon_review.py --requests` after the pack has built.
It shows SPORT FM TV and TVLok beside established, unchanged neighbours,
with actual-size banners, in `docs/request-icons-preview.png`. The default
command preserves the earlier NoBuffr review; `--glyphs` preserves the glyphs
self-identity review. A new batch must show its new icons in context, not only
an isolated vendor-logo gallery.

`Wallpapers/manifest.json` belongs to the icon pack and currently has 132 entries.

## Truth gates

Before any PR:

```bash
python tools/build_readme_badge.py
python tools/check_suite_truth.py
python tools/audit_contract.py
python tools/build_issue_prefills.py --check
python tools/check_gradle_envelope.py
python tools/build_dependabot.py --check
```

`check_gradle_envelope.py` holds the Android build inside its own limits. It reads
every Gradle root's `compileSdk` / `minSdk` / AGP / Kotlin and every coordinate it
declares, and fails if a version sits above the ceiling recorded in
`tools/gradle_envelope.json` — which carries the reason and the evidence for each
cap. It also fails if a Gradle root has no `dependabot.yml` entry, if a workflow
installs an Android platform other than the one its module compiles against, or if
the Compose compiler is wired the wrong way for the Kotlin major in use. The
ignore rules those caps imply are *generated*, not hand-written:
`build_dependabot.py --check` fails on drift, because hand-written rules were
silently deleted once already (9f5d266d) and the four Dependabot PRs that followed
— #122 #125 #126 #132 — all failed CI for the same three libraries. To take a
capped dependency forward, change the envelope first (migration steps are at the
end of `gradle_envelope.json`), watch CI go green, then lift the ceiling and
regenerate.

`check_suite_truth.py` fails stale README/agent/doc claims, catalog/Gradle/version metadata drift, an AGENTS.md suite-table or wallpaper-count mismatch, missing stamped README block, the `line-v*` trap, and release-tag wiring: every `on.push.tags` glob in `.github/workflows/` must be some app's `tagPrefix` + `*` from `suite.json`, and every declared prefix must have a trigger. Icon Pack is the case that shows why — its prefix is bare `v` and `build.yml` owns it, so `suite-release.yml` must not list `iconpack-v*`. Core Line's prefix is `coreline-v*`.

`build_issue_prefills.py --check` holds the README's prefilled icon-request links to
`.github/ISSUE_TEMPLATE/`: a renamed form file, a new or shadowing field `id`, or a
hand-edited `<!-- issue-prefills -->` stamp fails it. Regenerate with
`python tools/build_issue_prefills.py` — never hand-edit an `issues/new?...` URL. GitHub
prefills `input`/`textarea` fields only, and the tool refuses to promise more.

## Product verification shortcuts

- Icon Pack: four generators + `python tools/validate.py`.
  Square art gets a raster presence pass (`tools/presence.py`) after svg2png —
  night keyline + accent bloom as rings. Vectors stay style-AA. Banners skip it.
- Icon Pack UI: `python tools/check_ui_resources.py`
  (every resource reference resolves, no focusable view stranded),
  `python tests/test_navigation_graph.py` (every clickable has a handler, every
  screen is reachable, every focus edge lands somewhere),
  `python tests/test_tv_scale.py` (the dp box normalises per panel), and
  `python tools/build_app_ui_mockups.py --check` against the frames committed in
  `docs/` — regenerate them with the same tool and no flag after any layout
  change, then commit the art *and* `docs/app-ui-mockups.json`. The check
  compares sources and drawn structure, not art bytes: the manifest records a
  hash of every layout, values file, catalog, manifest, font and pasted raster
  the frames were built from, plus the generator's own source and what each
  frame drew. Text rendering is not reproducible across machines — the same
  pins on CPython 3.11 and 3.12 differ in every frame — so bytes are the wrong
  thing to compare, and structure is the stricter half anyway: it fails on a
  one-dp move.
- Core Line: `cd ticker && npm test`. Its front-end structure is documented in
  `ticker/STRUCTURE.md` and is load-bearing, not descriptive:
  - no CSS literal outside `ticker/public/css/tokens.css`;
  - `tv.css` moves tokens rather than overriding components;
  - `data/` never imports `ui/` — they meet at `core/bus.js` (`slate`,
    `state`, `filter`, `toast`, `alert`);
  - `public/js/app.js` is a composition root with no markup and no fetching.
  Anything worth unit-testing belongs in `ticker/lib/`, which Node can import
  without a DOM — that is why search matching is `lib/query.mjs` and alert
  diffing is `lib/alerts.mjs` rather than living in `ui/`.
  Design tokens are ported from the icon pack's `colors.xml` / `dimens.xml`, so
  a change there is a one-line change in `tokens.css`.
- Changelog: `python tests/test_changelog_contract.py`. `## [Unreleased]` runs
  Added, Changed, Fixed once each, in that order, every top-level bullet leading
  `- **Name.**` — `prepare_release.py` takes those leads as the in-app what's-new
  card, one `re.search` per kind, so a second heading of the same kind hides
  every bullet in it. Lead a gate bullet with its backticked `tests/` or `tools/`
  path to keep the receipt out of the card.
- CI coverage: `python tests/test_ci_coverage.py`. Every file in `tests/` and
  every `tools/check_*.py` / `tools/validate*.py` must be invoked by a workflow,
  or excused in that file's `LOCAL_ONLY` with a written reason. A new gate that
  is not wired into `.github/workflows/suite-ci.yml` — the one with no path
  filter — does not exist: five tests and two validators had been local-only
  before that check was written.
- Core Line: `cd ticker && npm test`. The venue bridge in `ticker/stadium-sync`
  is a second, dependency-free Node package in the same directory: `cd
  ticker/stadium-sync && npm test`. It is not a sixth product — do not add it to
  `suite.json`, the README stamp, or a Gradle root, and note `syncWebAssets`
  copies only `ticker/public` and `ticker/lib`, so nothing under
  `ticker/stadium-sync/` reaches the APK.
- Core Shift: `python tools/validate_motion_feed.py` plus Android lint/build in CI.
- Core Motion: `python tools/verify_motion_plugin.py` plus Android lint/build in CI.
- Core Doctor: `cd doctor && ./gradlew :app:testDebugUnitTest` where Android SDK exists.
- Core EQ: `python tools/core_eq_dsp.py --selftest`, `python tests/test_core_eq_dsp.py`, and `cd coreeq && ./gradlew :app:testDebugUnitTest` where Android SDK exists. Its changelog is `coreeq/CHANGELOG.md`, never the icon pack's: `prepare_release.py` turns the root `[Unreleased]` into the icon pack's in-app What's New.

If local SDK/device access is missing, say so. A named unverified step is better than a confident guess.
