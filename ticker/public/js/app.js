/**
 * Core Line — composition root.
 *
 * This file owns no rendering and no fetching. It reads the URL, wires the
 * modules together through the bus, and maps input (clicks, remote keys) onto
 * intents. Everything else lives in core/, data/ and ui/.
 *
 * It used to be one 1,340-line file where every function could call every
 * other. That shape is why the TV pass had to be a second, parallel scale
 * ladder, and why the audit listed focus loss, drawer traps and slider bugs
 * as separate findings rather than one structural one.
 */

import { toTickerText } from '/lib/parser.mjs';
import { bootSlate } from '/lib/boot-slate.mjs';
import { isNativeShell, hydrateClientSlateRegistry, getClientSlateRegistry } from '/lib/client-slate.mjs';
import { readCachedEntry } from './state.js';
import { store, persist } from './core/store.js';
import { on, emit } from './core/bus.js';
import { $, setText, toggleAttr } from './core/dom.js';
import { nativeBridge } from './core/bridge.js';
import { cardFavTeams, favSet } from './core/format.js';
import {
  refresh as loadSlate, armRefreshTimer, visibleEvents, teamListFromEvents,
  paintHealth, applyFavorites,
} from './data/slate.js';
import { startPair, stopPair } from './data/pairing.js';
import { importPlaylist, clearPlaylist, hydrateNativePlaylist } from './data/playlist.js';
import { applyGuide, initGuide, refreshGuide, saveGuideUrl, clearGuideUrl } from './data/guide.js';
import { watchEvent, loadInstalledApps } from './data/watch.js';
import { addFeed } from './data/feeds.js';
import { syncHomeFeed, takeGameLink } from './data/home-feed.js';
import { findLinkedGame } from '/lib/home-feed.mjs';
import { initToasts } from './ui/toast.js';
import {
  createTicker, getTicker, setSpeed, startChyron, tickClock, renderCrawl, setBug,
} from './ui/chyron.js';
import { renderStats, renderTeamPicker, refocusTeam } from './ui/rail.js';
import { renderBoard } from './ui/board.js';
import { initSearch, openSearch, closeSearch, refreshSearch } from './ui/search.js';
import { openGameDetail, closeGameDetail, openMatched, watchDetail, watchDetailWeb, getDetailEvent } from './ui/detail.js';
import {
  applyChrome, applyTicker, openDrawer, activateDrawerSection, wireSettings, initSettings, autoStartScoreBug,
  nudgeSpeed, nudgeOverscan, nudgeVpnDot, nudgeScoreBug, renderFeeds,
} from './ui/settings.js';
import { maybeShowOnboarding, nextStep, finish as finishOnboarding } from './ui/onboarding.js';
import { openCalibrate, closeCalibrate, isCalibrating } from './ui/calibrate.js';
import { noteScores } from './ui/alerts.js';
import { initTvNav, closeTopLayer } from './tv.js';
import { startWatchdog } from './watchdog.js';

/* ---- environment ------------------------------------------------------- */

const params = new URLSearchParams(location.search);
if (params.get('native') === '1') globalThis.CORELINE_NATIVE = true;
if (params.get('tv') === '1') globalThis.CORELINE_TV = true;
if (params.get('overlay') === '1') globalThis.CORELINE_OVERLAY = true;

// Boot guard for ancient WebViews (AUDIT A1): module support is detected by
// the fact that this file runs at all.
if (window.__CORELINE_BOOT) {
  window.__CORELINE_BOOT.ready = true;
  clearTimeout(window.__CORELINE_BOOT.t);
  // A slow stick (or a busy one just after an install) can take longer than
  // the guard's 4 s to reach this line. The guard has then already shown the
  // "WebView too old" card, and it stayed up over a working app. Getting here
  // proves the WebView is new enough: take the card down.
  const fallback = document.getElementById('bootfallback');
  if (fallback) fallback.hidden = true;
}

let wakeLock = null;

/* ---- render ------------------------------------------------------------ */

/**
 * Repaint everything the viewer can see.
 *
 * Called on new slate, on a settings change and on a filter change. Cheap
 * enough to do wholesale: the containers are small, and partial renders are
 * how a UI ends up showing yesterday's filter with today's games.
 */
function render() {
  if (globalThis.CORELINE_OVERLAY) {
    renderCrawl(store.events);
    return;
  }
  const list = visibleEvents();

  renderStats();
  renderBoard(list);
  refreshSearch();
  renderCrawl(store.events);
  renderTeamPicker(teamListFromEvents());

  const live = store.events.filter((e) => e.status === 'live').length;
  setBug(live);

  const next = list.find((e) => e.status === 'live') || list.find((e) => e.status === 'upcoming');
  if (next) setText('bigNext', toTickerText(next));
}

/* ---- a game opened from the launcher's Home feed ------------------------ */

// The link waits here until the first slate that is not the demo one painted at
// start has landed, then opens that game's detail, or says why it cannot.
let pendingLink = null;
// null until then; 'live' for a loaded (or cached) slate, 'offline' for the stand-in one.
let slateKind = null;
// Opened from a Home card: the viewer came for that game, so the first-run welcome waits for the next open.
let openedFromLink = false;

function openLinkedGame() {
  const fresh = takeGameLink();
  if (fresh) { pendingLink = fresh; openedFromLink = true; }
  if (!pendingLink || !slateKind) return;
  const link = pendingLink;
  pendingLink = null;
  // The offline slate is a stand-in: a game matched on it would not be the real one.
  const ev = slateKind === 'live' ? findLinkedGame(store.events, link) : null;
  if (ev) { openGameDetail(ev); return; }
  // Close whatever game is open, so the toast is not read as being about that one.
  closeGameDetail();
  emit('toast', slateKind === 'offline'
    ? 'Core Line could not load today\'s games, so it cannot open that one'
    : 'That game is not on Core Line\'s slate right now');
}

/* ---- bus wiring -------------------------------------------------------- */

function wireBus() {
  initToasts();
  initSettings();

  on('slate', (payload) => {
    // Fold the TV guide in before anyone reads the slate: it names channels
    // the scoreboards left blank and adds the games they do not list.
    store.events = applyGuide(store.events);
    // Alerts first: they compare the new slate against the previous one, so
    // they have to run before anything else re-reads the store.
    noteScores(store.events);
    render();
    // Only a scoreboard refresh says what the slate is: a guide-only update keeps it as it was.
    // A finished refresh that fell back to the demo slate is no real slate: a waiting link gets
    // the offline answer, never a demo game.
    if (!payload?.guide) store.loading = false;
    if (!payload?.guide) slateKind = payload?.demo || payload?.offline ? 'offline' : 'live';
    if (slateKind) openLinkedGame();
    syncHomeFeed();
  });
  on('state', () => {
    applyChrome();
    render();
    syncHomeFeed();
  });
  on('feeds', renderFeeds);
  on('speed', (px) => setSpeed(px));
  on('clock', tickClock);
  on('wakelock', syncWakeLock);
  on('detail:close', closeGameDetail);
  on('pair:stop', stopPair);
  on('pair:feed', ({ url, label }) => {
    if (addFeed(url, label)) loadSlate(true);
  });
}

/* ---- input ------------------------------------------------------------- */

const ACTIONS = {
  settings: () => openDrawer(true),
  'close-settings': () => openDrawer(false),
  refresh: () => loadSlate(true),
  mode: toggleMode,
  'add-feed': () => {
    const url = $('feedUrl')?.value;
    const label = $('feedLabel')?.value;
    if (addFeed(url, label)) {
      $('feedUrl').value = '';
      $('feedLabel').value = '';
      loadSlate(true);
    }
  },
  'pair-start': startPair,
  'pair-stop': stopPair,
  'remove-feed': (el) => emit('feed:remove', el.dataset.url),
  'feed-up': (el) => emit('feed:up', el.dataset.url),
  'feed-down': (el) => emit('feed:down', el.dataset.url),
  'league-up': (el) => emit('league:up', el.dataset.leagueId),
  'league-down': (el) => emit('league:down', el.dataset.leagueId),
  'speed-up': () => nudgeSpeed(4),
  'speed-down': () => nudgeSpeed(-4),
  'overscan-up': () => nudgeOverscan(4),
  'overscan-down': () => nudgeOverscan(-4),
  'vpn-dot-bright': () => nudgeVpnDot(5),
  'vpn-dot-dim': () => nudgeVpnDot(-5),
  'score-bug-bright': () => nudgeScoreBug(5),
  'score-bug-dim': () => nudgeScoreBug(-5),
  calibrate: openCalibrate,
  'calibrate-done': () => { closeCalibrate(); },
  'toggle-team': (el) => { toggleTeam(el.dataset.abbr); refocusTeam(el.dataset.abbr); },
  'toggle-card-fav': (el) => toggleCardFav(el.dataset.id),
  watch: (el) => watchEvent(store.events.find((e) => e.id === el.dataset.id)),
  'watch-web': (el) => watchDetailWeb(store.events.find((e) => e.id === el.dataset.id)),
  'game-detail': (el) => openGameDetail(store.events.find((e) => e.id === el.dataset.id)),
  'detail-close': closeGameDetail,
  'open-channel': (el) => openMatched(el.dataset.mindex),
  'open-channels-settings': () => {
    closeGameDetail();
    openDrawer(true);
    activateDrawerSection('sources');
    // Sources holds feeds and watch apps too: land on the playlist itself.
    const field = document.getElementById('playlistUrl');
    field?.scrollIntoView({ block: 'center' });
    field?.focus();
  },
  'playlist-import': importPlaylist,
  'playlist-clear': clearPlaylist,
  'guide-refresh': () => refreshGuide(true),
  'guide-save': saveGuideUrl,
  'guide-clear-url': clearGuideUrl,
  'drawer-section': (el) => activateDrawerSection(el.dataset.section),
  'check-updates': () => emit('check-updates'),
  'install-update': () => emit('install-update'),
  'search-open': () => openSearch(),
  'search-close': closeSearch,
  'onboard-next': nextStep,
  'onboard-skip': () => { if (isCalibrating()) closeCalibrate(); else finishOnboarding(); },
};

function bindActions() {
  document.body.addEventListener('click', (event) => {
    const el = event.target.closest('[data-action]');
    if (!el) return;
    const action = ACTIONS[el.dataset.action];
    if (!action) return;
    // Nested controls resolve correctly because `closest` returns the
    // innermost [data-action]: the star and watch buttons inside a card win
    // over the card's own game-detail action.
    action(el);
  });

  // Click the scrim to dismiss the game detail.
  $('gameDetail')?.addEventListener('click', (event) => {
    if (event.target.id === 'gameDetail') closeGameDetail();
  });

  // A team logo that fails to load — a dead CDN, a VPN that blocks it, a
  // team with no art. The mark already falls back structurally (the monogram
  // is under the logo), so this only tidies up after the browsers that paint
  // a broken-image glyph, and drops the empty slot the compact form leaves.
  //
  // Capture phase on purpose: image `error` events do not bubble, but they do
  // propagate down, so one listener at the document covers every mark the
  // board will ever rebuild — including the ones the 12s rotation swaps in.
  document.addEventListener('error', (event) => {
    const img = event.target;
    if (img?.classList?.contains('mark__img')) img.closest('.mark')?.classList.add('is-broken');
  }, true);
}

function bindKeys() {
  window.addEventListener('keydown', (event) => {
    const tag = (event.target.tagName || '').toLowerCase();
    const typing = tag === 'input' || tag === 'textarea' || tag === 'select';

    if (event.key === '/' && !typing) {
      event.preventDefault();
      openSearch();
      return;
    }
    if (typing) return;

    switch (event.key.toLowerCase()) {
      case 's':
        openDrawer(true);
        break;
      case 't':
        toggleMode();
        break;
      case 'r':
        loadSlate(true);
        break;
      case 'w': {
        // While Game Detail is open, W targets the game in the modal, not a
        // background one.
        const open = getDetailEvent();
        if (open) { watchDetail(); break; }
        const featured = store.events.find((e) => e.status === 'live' && e.away && e.home)
          || store.events.find((e) => e.status === 'upcoming' && e.away && e.home);
        if (featured) watchEvent(featured);
        break;
      }
      case 'f':
        document.documentElement.requestFullscreen?.().catch(() => {});
        break;
      default:
        break;
    }
  });
}

/* ---- behaviours -------------------------------------------------------- */

function toggleMode() {
  store.state.mode = store.state.mode === 'crawl' ? 'board' : 'crawl';
  persist();
  document.documentElement.dataset.mode = store.state.mode;
}

function toggleTeam(abbr) {
  const key = String(abbr).toUpperCase();
  const set = favSet(store.state);
  if (set.has(key)) set.delete(key); else set.add(key);
  applyFavorites(set);
}

function toggleCardFav(id) {
  const ev = store.events.find((e) => e.id === id);
  if (!ev) return;
  const teams = cardFavTeams(ev);
  if (!teams.length) return;
  const set = favSet(store.state);
  if (teams.every((t) => set.has(t))) teams.forEach((t) => set.delete(t));
  else teams.forEach((t) => set.add(t));
  applyFavorites(set);
}

async function syncWakeLock() {
  try { nativeBridge()?.setKeepAwake?.(Boolean(store.state.wakeLock)); } catch { /* no bridge */ }
  try {
    if (store.state.wakeLock && navigator.wakeLock) {
      wakeLock = await navigator.wakeLock.request('screen');
    } else {
      await wakeLock?.release();
      wakeLock = null;
    }
  } catch { /* unsupported or denied */ }
}

/* ---- boot -------------------------------------------------------------- */

async function init() {
  toggleAttr('data-tv', Boolean(globalThis.CORELINE_TV));
  toggleAttr('data-overlay', Boolean(globalThis.CORELINE_OVERLAY));

  hydrateClientSlateRegistry();
  applyChrome();
  wireBus();
  wireSettings();
  initSearch();
  bindActions();
  bindKeys();
  if (!globalThis.CORELINE_OVERLAY) initTvNav($('app'));
  // Android's Back (MainActivity.handleBack): close the top layer — search,
  // setup, a game, settings — and 'exit' only when Home was all there was.
  // Set before the first slate loads, so Back works from the first paint.
  globalThis.coreLineBack = () => (closeTopLayer() ? 'closed' : 'exit');

  createTicker();
  startWatchdog({
    getProgress: () => getTicker()?.progress() ?? 0,
    isRunning: () => Boolean(getTicker()?.running),
    onStall: () => {
      console.warn('core-line: ribbon stalled — restarting loop');
      getTicker()?.restart();
      tickClock();
    },
    onWake: () => {
      // Restart only a ticker that is meant to be on: restart() also starts
      // one that the viewer has turned off.
      if (!document.documentElement.hasAttribute('data-no-ticker')) getTicker()?.restart();
      loadSlate(false); // silent resume refresh — no toast spam on focus
    },
  });

  // Paint immediately from the last real slate; without one, Home and the
  // crawl say the games are loading (never a made-up game: lib/boot-slate.mjs).
  store.events = bootSlate(readCachedEntry());
  // The markup's placeholders ("00:00", "0 Live") stay hidden until now.
  document.documentElement.removeAttribute('data-booting');
  render();
  startChyron();
  applyTicker(); // stops the loop startChyron began if the ticker is off

  // The guide and the shell's copy of the playlist are read before the first
  // slate lands, so that slate is already merged rather than the next one.
  if (isNativeShell() && !globalThis.CORELINE_OVERLAY) {
    hydrateNativePlaylist();
    initGuide();
    // The scoreboard at the top is on by default; it comes up with the app
    // when the overlay permission is already granted.
    autoStartScoreBug();
  }

  await loadSlate();
  armRefreshTimer();
  if (isNativeShell() && !globalThis.CORELINE_OVERLAY) {
    // The shell calls this when a feed card opens Core Line while it is already running.
    globalThis.coreLineOpenGame = openLinkedGame;
    openLinkedGame();
    syncHomeFeed();
  }

  if (isNativeShell() && !globalThis.CORELINE_OVERLAY) loadInstalledApps();
  if (!globalThis.CORELINE_OVERLAY) syncWakeLock();
  if ('serviceWorker' in navigator && !isNativeShell()) {
    navigator.serviceWorker.register('./sw.js').catch(() => {});
  }
  if (!globalThis.CORELINE_OVERLAY && !openedFromLink) maybeShowOnboarding();

  paintHealth();
}

// Expose a few internals for the manual/soak test harness (window-only).
window.__CORELINE__ = {
  getState: () => store.state,
  getEvents: () => store.events,
  getRegistry: () => getClientSlateRegistry(),
  refresh: loadSlate,
  render,
};

init();
