# Core Line — structure

How the front end is organised, and the rules that keep it that way.

Core Line is a web UI in a WebView. The Node server (`server.mjs`) and the
parsers in `lib/` are shared with the browser; `public/` is the app. This
document is about `public/`.

## Why it is split this way

The UI used to be one 1,340-line `public/js/app.js` in which every function
could call every other. That shape is what produced the audit's findings: the
drawer focus trap, focus loss on re-render, and the D-pad-unoperable slider
were three symptoms of one problem — there was no seam at which to fix
"rendering" or "focus" as a single concern.

The split mirrors the Core Builds Icon Pack, which has one file per screen and
one drawable per control. A web app has no resource system to enforce that, so
here it is a convention instead.

## Layers

```
public/
  index.html          app shell + overlays
  overlay.html        the crawl over other apps (OverlayService)
  scorebug.html       the scoreboard bug over other apps (ScoreBugWindow)
  css/
    app.css           manifest — the only file index.html links
    tokens.css        colour + metrics. The only place a literal may appear.
    base.css          reset, typography, the focus system
    chyron.css        the broadcast strip: bug, crawl, clock
    scorebug.css      the scoreboard bug's box (loaded by scorebug.html only)
    layout.css        app shell: icon rail, top bar, stage body, rows
    components.css    buttons, chips, cards, fields
    screens.css       drawer, featured strip, search page, game detail,
                      onboarding, calibration
    tv.css            the 10-foot pass (moves tokens, not components)
  js/
    app.js            composition root: wiring and input only
    core/             dom, bus, store, format, bridge
    data/             slate, feeds, updates, pairing, playlist, watch
    ui/               chyron, rail, board, search, detail, settings,
                      toast, alerts, onboarding, calibrate
    state.js          persisted settings (sanitised on read)
    ticker.js         constant px/s ribbon
    tv.js             D-pad geometric navigation
    watchdog.js       stalled-ribbon detection
    overlay.js        the crawl page; overlay-slate.js is its slate, shared
    scorebug.js       the scoreboard bug page, on the same shared slate
  lib/  (repo-level)  shared with the Node server; importable in tests
```

## The rules

**1. No literal outside `tokens.css`.** A component that needs 16px asks for
`--cb-space-md`. The old stylesheet had ~90 hard-coded values, which is why the
TV pass needed a second, parallel scale ladder to repair what the first one got
wrong.

**2. `tv.css` moves tokens, not components.** The 10-foot pass changes spacing,
type, radii and targets once, and every component follows. It does not override
forty component rules.

**3. Every colour has exactly one meaning slot.** Status colours — LIVE, UP,
FINAL, health — are *not* themeable. A red that means "in progress" in one
theme and "brand chrome" in another is two meanings for one hue. Themes remap
only the accent and the surface ramp.

**4. Modules do not import each other sideways.** `data/` never imports `ui/`,
and `ui/` never fetches. They meet at the bus (`core/bus.js`), which carries
two events — `slate` and `state` — plus `toast` and `alert`, and four narrow
signals (`feeds`, `speed`, `clock`, `wakelock`). That is the whole contract.
(`filter` went with the sport pills in 1.5.0.)

**5. `app.js` owns nothing but wiring.** It reads the URL, subscribes to the
bus, and maps clicks and remote keys onto intents. It contains no markup and no
fetching.

**6. Anything worth testing goes in `lib/`.** The browser modules import it
over `/lib/...`; `npm test` runs under Node with no DOM. That is why search
matching lives in `lib/query.mjs`, alert diffing in `lib/alerts.mjs` and
league-tag contrast in `lib/contrast.mjs` rather than in `ui/`.

## Design system

Ported from the icon pack so both apps draw from one brand:

| Icon pack | Core Line |
|---|---|
| `values/colors.xml` | `css/tokens.css` — brand palette |
| `values/dimens.xml` | `css/tokens.css` — metrics |
| `values/themes.xml` | `css/base.css` — chrome + focus |
| `bg_cta.xml` | `.btn` |
| `bg_ghost.xml` | `.btn--ghost` |
| `bg_chip_toggle.xml` | `.chip` |
| `bg_search.xml` | `.field` |
| `bg_card.xml` | `.card` / `.tile` |
| `bg_update.xml` | `.notice` |

Two techniques, both carried over with their reasons:

- **Cards** focus with `outline` + `outline-offset`: three opaque layers
  (ring, gap of true background, card) and no reflow, so the surface never
  jumps when focus arrives. Since 1.5.0 a focused card also grows
  (`--cb-focus-grow`) and lifts with a drop shadow, as the launcher's tiles
  do — a `transform`, so it still moves nothing around it. There is no glow
  spread: it would fill the gap and read as a second ring.
- **Buttons, chips and fields** focus with a stroke drawn *inside* their
  bounds, because a control that grows when focused moves its own label, and
  these are what a D-pad user crosses most often.

## The shell

A slim icon rail on the left is the menu (Search, Refresh, Ticker only,
Settings), the way a TV launcher's is. Everything else is in the stage: a
fixed top bar (Today, the live count, source health, the clock) over a body
that scrolls — the featured strip, then rows, the Google TV way. The chyron,
when it is on, spans the whole width under both.

- **The featured strip** is one live game in two slim lines (what and where
  it is on, then the match) with Watch at the right. It holds still: it
  changes only when its game stops being live (`pickFeatured` in
  `lib/home-rows.mjs`), because a strip that rotates moves what the viewer is
  reading. It is never repeated in a row.
- **Rows** come from `buildRows` in `lib/home-rows.mjs`, in a fixed order:
  Live now, Starting soon (the next 3 hours), My teams, one row per league in
  the viewer's league order, More games, Results, Headlines. A row shows at
  most `ROW_CAP` cards and its title says "N of total" when it is cut; an
  empty row is not drawn. Each row's cards are reconciled in place
  (`reconcile`), so a score tick never rebuilds a row under the cursor.
- **Search** is its own page (`#searchPage`), opened from the rail or `/`,
  over every event today; Back or Escape closes it and returns focus to
  where it was opened. The sport pills it replaced filtered the board; rows
  made them redundant.

On a 1080p panel (960x540dp) the top bar, the featured strip and the first
row share one screen, with about four cards across (`--cb-row-cols` 4.2 on
TV: five whole cards would be 134dp each, too narrow for a two-digit score
beside a team at 10 ft). Off a TV a phone shows 2.3 across, and below 720px
the rail becomes a row across the top.

- **Settings** (since 1.5.1) is five groups in the launcher's side-sheet
  style, a panel floating 16 px in from the right: Teams & leagues, Home &
  display, Over other apps, Sources, Updates & about. The rail is the group
  list (a title and a one-line summary per row, 56 px tall on TV); the pane
  beside it is the group. Control ids did not change when the sections were
  regrouped, and `activateDrawerSection` maps the 1.5.0 section names
  (`feeds`, `channels`, `updates` and the rest) to the group that now holds
  them.
- **Setup** asks two things, both skippable: leagues, then teams from those
  leagues. Feeds are not part of setup; they live in Settings › Sources.
  The teams step fills in when the slate lands, because a league switched on
  a moment ago has no teams until it is fetched.
- **The crawl** says what matters now, by one rule for the in-app chyron and
  the floating ticker (`crawlItems` in `lib/crawl.mjs`): live games, then
  games starting within 3 hours, then results for an hour after a game ends
  (with Show finals on), your teams first in each, at most two channels per
  game ("ESPN · TSN4 +2"), and never a placeholder matchup. With nothing to
  say it names the next start time. It sits on a solid plate.
- **The score bug** is a pill (320x72dp on TV, 260x60 on a phone), live
  games only (`scoreBugQueue` in `lib/scorebug.mjs`): while one of the
  viewer's teams plays it stays on that game, otherwise it changes game every
  10 s, and it hides when nothing is live.

## Focus

`js/tv.js` is geometric D-pad navigation: it scores every visible `.focusable`
by distance along the pressed axis, with a penalty for poor alignment on the
cross axis. Two behaviours are deliberate:

- A range input takes **horizontal** arrows natively and **vertical** arrows
  for navigation. Exempting it entirely made the speed slider inoperable by
  remote; exempting it for nothing would strand the cursor.
- Every re-render is wrapped in `captureFocus`/`restoreFocus`, which identify
  the focused element by row, event id and action rather than by node,
  because the node may be replaced.
- **Rows move by row, not by geometry.** Up and Down go to the next row even
  when it is one card long and far to the left, landing on the card last
  focused in that row (`noteRowFocus`) or else the nearest one in x. Left
  and Right stay inside the row's track; Right stops at its end, Left at its
  start falls through to the rail. A card scrolled out of its track's view
  is not a target from any direction, so the rail never jumps onto a card
  hidden under it.
- **Back** closes the top layer — calibration, setup, a game, search, the
  settings drawer (`closeTopLayer`; a game opened from search sits above it). Android's Back asks the page the same
  question through `coreLineBack` and leaves the app only when Home was all
  there was.
