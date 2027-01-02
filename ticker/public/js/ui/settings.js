/**
 * The settings drawer.
 *
 * A fixed rail of sections on the left, the active section on the right — the
 * same two-pane grammar as the board, for the same reason: a vertical rail is
 * what a D-pad walks. Focusing a rail item activates its section, so walking
 * down the rail previews each one without pressing anything.
 *
 * applyChrome() is the single place where persisted settings are written back
 * into the DOM. Every control is set from state on open, so a drawer re-opened
 * after a settings change from the overlay or another tab can never show stale
 * values.
 */

import { speedWord } from '/lib/speed-word.mjs';
import { leagueRows, toggleLeague } from '/lib/league-order.mjs';
import { LEAGUES } from '/lib/scoreboard.mjs';
import {
  VPN_OPACITY,
  normalizeVpnStatus,
  vpnDetail,
  vpnDotConfig,
  vpnDotTone,
  vpnHeadline,
} from '/lib/vpn.mjs';
import { scoreBugConfig, shouldAutoStartScoreBug, SCOREBUG_OPACITY } from '/lib/scorebug.mjs';
import { isNativeShell } from '/lib/client-slate.mjs';
import { tickerShown } from '/lib/chrome.mjs';
import { getTicker } from './chyron.js';
import { store, persist } from '../core/store.js';
import { on, emit } from '../core/bus.js';
import { $, $$, esc, clampInt, setHidden, setText } from '../core/dom.js';
import { nativeBridge } from '../core/bridge.js';
import { renderWatchApps } from '../data/watch.js';
import { renderChannelsPanel } from '../data/playlist.js';
import { renderUpdates, checkForUpdates, installUpdateFlow } from '../data/updates.js';
import { addFeed, removeFeed, moveFeed, moveLeague } from '../data/feeds.js';
import { renderTeamPicker } from './rail.js';
import { teamListFromEvents } from '../data/slate.js';
import { refresh, armRefreshTimer } from '../data/slate.js';

const SPEED_MIN = 20;
const SPEED_MAX = 120;
const OVERSCAN_MAX = 80;

/**
 * The default for --overscan is defined in tokens.css, because it differs by
 * form factor: a phone wants a small gutter, a television wants the 5% the
 * platform guidance specifies. Read it back from the cascade instead of
 * restating the number here, so there is one place it lives and a fresh
 * install follows whatever the stylesheet says for this screen.
 */
function cssOverscan() {
  try {
    const raw = getComputedStyle(document.documentElement).getPropertyValue('--overscan');
    const n = parseFloat(String(raw).trim());
    if (Number.isFinite(n)) return Math.round(n);
  } catch {
    // getComputedStyle is not guaranteed to work — headless harnesses with no
    // real cascade can throw rather than return. Fall through to the numbers
    // below, which mirror tokens.css.
  }
  return document.documentElement.hasAttribute('data-tv') ? 48 : 24;
}

/** The margin in effect: the viewer's calibration, else the platform default. */
export function currentOverscan() {
  const s = store.state;
  return s.overscan == null ? cssOverscan() : s.overscan;
}

let lastFocusBeforeDrawer = null;

export function initSettings() {
  on('feeds', renderFeeds);
}

/**
 * Show or hide the chyron, and run its loop only while it is shown: a crawl
 * nobody can see still costs a TV box a layout per frame, and the frozen-ribbon
 * watchdog would read a hidden ribbon as a stalled one.
 */
export function applyTicker() {
  const shown = tickerShown(store.state, { overlay: Boolean(globalThis.CORELINE_OVERLAY) });
  document.documentElement.toggleAttribute('data-no-ticker', !shown);
  const t = getTicker();
  if (!t) return;
  if (shown && !t.running) t.start();
  if (!shown && t.running) t.stop();
}

export function applyChrome() {
  const root = document.documentElement;
  const s = store.state;
  root.dataset.theme = s.theme;
  // A bare attribute rather than data-oled="false": the selector in
  // tokens.css is a presence check, so `off` must mean absent.
  root.toggleAttribute('data-oled', Boolean(s.pureBlack));
  applyTicker();
  root.dataset.mode = s.mode;
  root.dataset.position = s.position;
  // A null overscan means the viewer has never calibrated, so leave the
  // stylesheet's platform default in place rather than stamping a phone-sized
  // number over a television's 5%.
  if (s.overscan != null) root.style.setProperty('--overscan', `${s.overscan}px`);

  set($('speed'), 'value', s.speed);
  set($('refreshSec'), 'value', String(s.refreshSec));
  set($('position'), 'value', s.position);
  set($('theme'), 'value', s.theme);
  set($('oled'), 'checked', s.pureBlack);
  set($('ticker'), 'checked', s.ticker);
  set($('clockFmt'), 'value', s.clockFmt);
  set($('overscan'), 'value', currentOverscan());
  set($('favorites'), 'value', s.favorites);
  set($('showFinals'), 'checked', s.showFinals);
  set($('wakeLock'), 'checked', s.wakeLock);
  set($('alerts'), 'checked', s.alerts);
  setText('speedVal', speedWord(s.speed));
  setText('overscanVal', `${currentOverscan()} px`);

  renderLeagueToggles();
  renderFeeds();
  renderTeamPicker(teamListFromEvents());

  // Pairing and the floating ticker are Android-only; a browser has neither.
  setHidden('pairBox', !isNativeShell());
  const platform = isNativeShell() ? nativeBridge()?.overlayPlatform?.() : '';
  const noOverlays = !isNativeShell() || platform === 'unsupported';
  setHidden('overlayBlock', noOverlays);
  // Over other apps would otherwise open on an empty page in a browser.
  setHidden('overlaysNone', !noOverlays);
  if ($('overlayEnabled')) $('overlayEnabled').checked = Boolean(nativeBridge()?.overlayActive?.());
  updateOverlayHint(platform);

  // The scoreboard bug: the switch asks the shell what is on screen, the
  // shape comes from state — the dot's rules.
  set($('scoreBugEnabled'), 'checked', Boolean(nativeBridge()?.scoreBugActive?.()));
  set($('scoreBugPosition'), 'value', s.scoreBugPosition);
  set($('scoreBugOpacity'), 'value', s.scoreBugOpacity);
  setText('scoreBugOpacityVal', `${s.scoreBugOpacity}%`);

  // The VPN dot. Its switch reflects what is actually on screen (the service
  // can be restarted by the system), its shape comes from state.
  set($('vpnDotEnabled'), 'checked', Boolean(nativeBridge()?.vpnDotActive?.()));
  set($('vpnDotCorner'), 'value', s.vpnDotCorner);
  set($('vpnDotOpacity'), 'value', s.vpnDotOpacity);
  set($('vpnDotHideWhenOk'), 'checked', s.vpnDotHideWhenOk);
  set($('vpnDotBlink'), 'checked', s.vpnDotBlink);
  setText('vpnDotOpacityVal', `${s.vpnDotOpacity}%`);
  renderVpnStatus();

  renderChannelsPanel();
}

/** The scoreboard bug's config payload, calibrated safe area folded in (the dot's seam). */
function bugConfig() {
  return scoreBugConfig(store.state, {
    overscanPx: currentOverscan(),
    devicePixelRatio: globalThis.devicePixelRatio || 1,
  });
}

/**
 * Put the bug up as the app opens, when it is on and the grant is already
 * there. Never asks for the permission itself (see shouldAutoStartScoreBug).
 */
export function autoStartScoreBug() {
  const bridge = nativeBridge();
  const go = shouldAutoStartScoreBug({
    enabled: store.state.scoreBug,
    native: isNativeShell(),
    platform: bridge?.overlayPlatform?.(),
    canDraw: bridge?.canDrawOverlays?.() === true,
    active: bridge?.scoreBugActive?.() === true,
  });
  if (go) bridge?.startScoreBug?.(JSON.stringify(bugConfig()));
  return go;
}

/** Move or dim a bug that is already up; the switch handles start and stop. */
function syncScoreBug() {
  const bridge = nativeBridge();
  setText('scoreBugOpacityVal', `${store.state.scoreBugOpacity}%`);
  if (bridge?.scoreBugActive?.() !== true) return;
  bridge?.setScoreBugConfig?.(JSON.stringify(bugConfig()));
}

/** The dot's config payload, with the panel's calibrated safe area folded in. */
function dotConfig() {
  return vpnDotConfig(store.state, {
    overscanPx: currentOverscan(),
    devicePixelRatio: globalThis.devicePixelRatio || 1,
  });
}

/**
 * Push a shape change to a dot that is already on screen. The switch's own
 * handler deals with starting and stopping; everything else is a live tweak.
 */
function syncVpnDot() {
  const bridge = nativeBridge();
  setText('vpnDotOpacityVal', `${store.state.vpnDotOpacity}%`);
  if (bridge?.vpnDotActive?.() !== true) return;
  bridge?.setVpnDotConfig?.(JSON.stringify(dotConfig()));
}

/**
 * Paint the live VPN state into the drawer.
 *
 * Re-read on open, on every change, and on a slow timer while the drawer is
 * visible: the state can change underneath a stationary settings screen (the
 * VPN app reconnects, Wi-Fi drops), and a status line that only updates on
 * demand is the exact thing the dot exists to replace.
 */
export function renderVpnStatus() {
  if (!isNativeShell()) return;
  const raw = (() => {
    try {
      return JSON.parse(nativeBridge()?.vpnStatus?.() || '{}');
    } catch {
      return {};
    }
  })();
  const status = normalizeVpnStatus(raw);
  setText('vpnStatusText', `${vpnHeadline(status)} — ${vpnDetail(status)}`);
  const swatch = $('vpnStatusDot');
  if (swatch) {
    swatch.classList.remove('is-ok', 'is-warn', 'is-down');
    swatch.classList.add(`is-${vpnDotTone(status.state)}`);
  }
}

let vpnPoll = null;

/** Poll only while the drawer is open: nothing else shows the live state. */
function armVpnPoll(on) {
  if (vpnPoll) {
    clearInterval(vpnPoll);
    vpnPoll = null;
  }
  if (!on || !isNativeShell()) return;
  vpnPoll = setInterval(() => {
    renderVpnStatus();
    set($('vpnDotEnabled'), 'checked', Boolean(nativeBridge()?.vpnDotActive?.()));
  }, 2000);
}

function set(el, prop, value) {
  if (el) el[prop] = value;
}

function updateOverlayHint(platform) {
  const hint = $('overlayHint');
  if (!hint || !isNativeShell()) return;
  if (platform === 'unsupported') {
    hint.textContent = 'Not available on Fire TV, which blocks anything drawn over other apps.';
    if ($('overlayEnabled')) $('overlayEnabled').disabled = true;
  } else if (globalThis.CORELINE_TV) {
    hint.textContent = 'Scores scroll across the screen whatever you are watching. Your TV may ask you to allow “Display over other apps”; some TVs don’t offer it.';
  } else {
    hint.textContent = 'Scores scroll across the screen whatever you are watching. You can also stop it from the notification.';
  }
}

export function openDrawer(open) {
  const drawer = $('drawer');
  if (!drawer) return;
  if (open && !$('gameDetail').hidden) emit('detail:close');
  if (open) renderLeagueToggles(); // while still hidden: the leagues that are on come first
  drawer.hidden = !open;
  if (open) {
    // The VPN state is live, not a snapshot from when the drawer was built.
    renderVpnStatus();
    armVpnPoll(true);
    lastFocusBeforeDrawer = document.activeElement;
    const first = $('drawerRail')?.querySelector('.chip--row');
    activateDrawerSection(first?.dataset.section || 'teams');
    // The first group, never a text field: focusing one raises the keyboard.
    (first || drawer.querySelector('[data-action="close-settings"]'))?.focus();
  } else {
    armVpnPoll(false);
    emit('pair:stop');
    if (lastFocusBeforeDrawer && document.contains(lastFocusBeforeDrawer)) {
      lastFocusBeforeDrawer.focus();
    }
  }
}

/**
 * 1.5.1 folded seven sections into five groups. Old names still land on the
 * group that holds them, so a deep link written for 1.5.0 never opens nothing.
 */
const SECTION_ALIASES = Object.freeze({
  scoreboards: 'teams',
  ticker: 'display',
  feeds: 'sources',
  watch: 'sources',
  channels: 'sources',
  updates: 'about',
});

export function activateDrawerSection(requested) {
  const name = SECTION_ALIASES[requested] || requested;
  $$('#drawerRail .chip--row').forEach((b) => {
    const active = b.dataset.section === name;
    b.classList.toggle('is-active', active);
    b.setAttribute('aria-pressed', active ? 'true' : 'false');
  });
  $$('.drawer__section').forEach((s) => {
    s.classList.toggle('is-active', s.dataset.panel === name);
  });
  if (name === 'sources') {
    renderWatchApps();
    renderChannelsPanel();
  }
  if (name === 'about') {
    renderUpdates();
    checkForUpdates(false);
  }
}

/**
 * Redraw a list without dropping the remote. Ticking or moving a row rebuilds
 * it, which used to leave nothing selected; focus goes back to the same
 * control, or to the row's other one when that end of the list is reached.
 */
function keepFocus(host, draw) {
  const was = host.contains(document.activeElement) ? document.activeElement : null;
  const { leagueId, url, action } = was?.dataset || {};
  draw();
  if (!was) return;
  const row = [...host.querySelectorAll('.focusable:not([disabled])')]
    .filter((el) => (leagueId ? el.dataset.leagueId === leagueId : el.dataset.url === url));
  const next = row.find((el) => el.dataset.action === action)
    || row.find((el) => el.dataset.action)
    || row[0]
    || host.querySelector('.focusable:not([disabled])');
  next?.focus({ preventScroll: true });
  next?.scrollIntoView({ block: 'nearest' });
}

export function renderFeeds() {
  const host = $('feedList');
  if (!host) return;
  const feeds = store.state.feeds;
  keepFocus(host, () => { host.innerHTML = feeds.map((feed, i) => `
    <li>
      <div class="feed-list__text"><b>${esc(feed.label)}</b><span>${esc(feed.url)}</span></div>
      <div class="row-actions">
        <button class="btn--mini focusable" data-action="feed-up" data-url="${esc(feed.url)}" aria-label="Move ${esc(feed.label)} up" ${i === 0 ? 'disabled' : ''}>&#9650;</button>
        <button class="btn--mini focusable" data-action="feed-down" data-url="${esc(feed.url)}" aria-label="Move ${esc(feed.label)} down" ${i === feeds.length - 1 ? 'disabled' : ''}>&#9660;</button>
        <button class="btn btn--ghost focusable" data-action="remove-feed" data-url="${esc(feed.url)}">Remove</button>
      </div>
    </li>`).join('')
    || '<li><span class="hint hint--small">No feeds added yet.</span></li>'; });
}

/** The order the league rows are in; fixed while the drawer is open. */
let leagueShown = null;

export function renderLeagueToggles() {
  const host = $('leagueToggles');
  if (!host) return;
  leagueShown = leagueRows(Object.keys(LEAGUES), store.state.leagues, $('drawer')?.hidden === false ? leagueShown : null);
  // Every known league is listed, not just the enabled ones: a league that is
  // off and invisible can never be turned on.
  keepFocus(host, () => { host.innerHTML = leagueShown.map((id) => {
    const league = LEAGUES[id];
    if (!league) return '';
    const checked = store.state.leagues.includes(id);
    const pos = store.state.leagues.indexOf(id);
    return `
      <div class="league-toggle">
        <label class="check" style="--acc:${esc(league.accent)}">
          <input class="focusable" type="checkbox" data-league-id="${esc(id)}" ${checked ? 'checked' : ''}>
          <span>${esc(league.label)}</span>
        </label>
        ${checked ? `
        <div class="row-actions">
          <button class="btn--mini focusable" data-action="league-up" data-league-id="${esc(id)}" aria-label="Move ${esc(league.label)} up" ${pos === 0 ? 'disabled' : ''}>&#9650;</button>
          <button class="btn--mini focusable" data-action="league-down" data-league-id="${esc(id)}" aria-label="Move ${esc(league.label)} down" ${pos === store.state.leagues.length - 1 ? 'disabled' : ''}>&#9660;</button>
        </div>` : ''}
      </div>`;
  }).join(''); });

  host.querySelectorAll('input[data-league-id]').forEach((input) => {
    input.addEventListener('change', () => {
      const id = input.dataset.leagueId;
      store.state.leagues = toggleLeague(leagueShown, store.state.leagues, id, input.checked);
      persist();
      renderLeagueToggles();
      refresh();
    });
  });
}

export function nudgeSpeed(delta) {
  store.state.speed = clampInt(store.state.speed + delta, SPEED_MIN, SPEED_MAX, 52);
  set($('speed'), 'value', store.state.speed);
  setText('speedVal', speedWord(store.state.speed));
  persist();
  emit('speed', store.state.speed);
}

export function nudgeOverscan(delta) {
  const px = clampInt(currentOverscan() + delta, 0, OVERSCAN_MAX, 0);
  store.state.overscan = px;
  document.documentElement.style.setProperty('--overscan', `${px}px`);
  set($('overscan'), 'value', px);
  setText('overscanVal', `${px} px`);
  setText('calibrateValue', `${px} px`);
  persist();
}

export function nudgeScoreBug(delta) {
  store.state.scoreBugOpacity = clampInt(
    store.state.scoreBugOpacity + delta,
    SCOREBUG_OPACITY.min,
    SCOREBUG_OPACITY.max,
    SCOREBUG_OPACITY.default,
  );
  set($('scoreBugOpacity'), 'value', store.state.scoreBugOpacity);
  persist();
  syncScoreBug();
}

export function nudgeVpnDot(delta) {
  store.state.vpnDotOpacity = clampInt(
    store.state.vpnDotOpacity + delta,
    VPN_OPACITY.min,
    VPN_OPACITY.max,
    VPN_OPACITY.default,
  );
  set($('vpnDotOpacity'), 'value', store.state.vpnDotOpacity);
  persist();
  syncVpnDot();
}

/** Wire every control in the drawer. Called once from app.js. */
export function wireSettings() {
  $('speed')?.addEventListener('input', (e) => {
    store.state.speed = clampInt(e.target.value, SPEED_MIN, SPEED_MAX, 52);
    setText('speedVal', speedWord(store.state.speed));
    persist();
    emit('speed', store.state.speed);
  });

  $('overscan')?.addEventListener('input', (e) => {
    const px = clampInt(e.target.value, 0, OVERSCAN_MAX, 0);
    store.state.overscan = px;
    document.documentElement.style.setProperty('--overscan', `${px}px`);
    setText('overscanVal', `${px} px`);
    persist();
  });

  $('refreshSec')?.addEventListener('change', (e) => {
    store.state.refreshSec = Number(e.target.value);
    persist();
    armRefreshTimer();
  });

  $('position')?.addEventListener('change', (e) => {
    store.state.position = e.target.value === 'top' ? 'top' : 'bottom';
    document.documentElement.dataset.position = store.state.position;
    persist();
    try { nativeBridge()?.setOverlayEdge?.(store.state.position); } catch { /* overlay not up */ }
  });

  $('theme')?.addEventListener('change', (e) => {
    store.state.theme = e.target.value;
    document.documentElement.dataset.theme = store.state.theme;
    persist();
  });

  $('clockFmt')?.addEventListener('change', (e) => {
    store.state.clockFmt = e.target.value === '24' ? '24' : '12';
    persist();
    emit('clock');
  });

  $('favorites')?.addEventListener('change', (e) => {
    store.state.favorites = e.target.value;
    persist();
    emit('state');
  });

  $('showFinals')?.addEventListener('change', (e) => {
    store.state.showFinals = e.target.checked;
    persist();
    emit('state');
  });

  $('oled')?.addEventListener('change', (e) => {
    store.state.pureBlack = e.target.checked;
    // Applied here as well as in applyChrome: the viewer is looking at the
    // panel while they flip this, and waiting for the next state emit to
    // repaint the whole field black is a visible flash.
    document.documentElement.toggleAttribute('data-oled', e.target.checked);
    persist();
  });

  $('ticker')?.addEventListener('change', (e) => {
    store.state.ticker = e.target.checked;
    applyTicker();
    persist();
  });

  $('alerts')?.addEventListener('change', (e) => {
    store.state.alerts = e.target.checked;
    persist();
  });

  $('wakeLock')?.addEventListener('change', (e) => {
    store.state.wakeLock = e.target.checked;
    persist();
    emit('wakelock');
  });

  $('overlayEnabled')?.addEventListener('change', (e) => {
    const bridge = nativeBridge();
    if (e.target.checked) {
      if (bridge?.overlayPlatform?.() === 'unsupported') {
        e.target.checked = false;
        emit('toast', 'Floating ticker is not supported on Fire TV');
        return;
      }
      // Hand the edge over first: the native side reads it from its own prefs
      // rather than from this page's storage.
      try { bridge?.setOverlayEdge?.(store.state.position); } catch { /* older shell */ }
      let started = false;
      try { started = bridge?.startOverlay?.() === true; } catch { started = false; }
      // The service comes up asynchronously, so overlayActive() is usually
      // still false here; a true from startOverlay() is the answer.
      e.target.checked = started || bridge?.overlayActive?.() === true;
      if (!started) {
        emit('toast', globalThis.CORELINE_TV
          ? 'Allow “Display over other apps” for Core Line in your TV’s settings, then tick this again'
          : 'Allow “Display over other apps” for Core Line, then tick this again');
      }
    } else {
      bridge?.stopOverlay?.();
    }
    store.state.overlay = Boolean(bridge?.overlayActive?.());
    persist();
  });

  $('scoreBugEnabled')?.addEventListener('change', (e) => {
    const bridge = nativeBridge();
    if (e.target.checked) {
      if (bridge?.overlayPlatform?.() === 'unsupported') {
        e.target.checked = false;
        emit('toast', 'The scoreboard overlay is not available on Fire TV');
        return;
      }
      const started = bridge?.startScoreBug?.(JSON.stringify(bugConfig())) === true;
      e.target.checked = started || bridge?.scoreBugActive?.() === true;
      if (!started) {
        emit('toast', globalThis.CORELINE_TV
          ? 'Allow “Display over other apps” for Core Line in your TV’s settings, then tick this again'
          : 'Allow “Display over other apps” for Core Line, then tick this again');
      }
    } else {
      bridge?.stopScoreBug?.();
    }
    store.state.scoreBug = Boolean(e.target.checked);
    persist();
  });

  $('scoreBugPosition')?.addEventListener('change', (e) => {
    store.state.scoreBugPosition = e.target.value;
    persist();
    syncScoreBug();
  });

  $('scoreBugOpacity')?.addEventListener('input', (e) => {
    store.state.scoreBugOpacity = clampInt(e.target.value, SCOREBUG_OPACITY.min, SCOREBUG_OPACITY.max, SCOREBUG_OPACITY.default);
    persist();
    syncScoreBug();
  });

  $('vpnDotEnabled')?.addEventListener('change', (e) => {
    const bridge = nativeBridge();
    if (e.target.checked) {
      if (bridge?.vpnDotPlatform?.() === 'unsupported') {
        e.target.checked = false;
        emit('toast', 'The VPN dot is not available on Fire TV');
        return;
      }
      const started = bridge?.startVpnDot?.(JSON.stringify(dotConfig())) === true;
      e.target.checked = bridge?.vpnDotActive?.() === true;
      if (!started) {
        emit('toast', globalThis.CORELINE_TV
          ? 'Allow “Display over other apps” for Core Line in your TV’s settings, then tick this again'
          : 'Allow “Display over other apps” for Core Line, then tick this again');
      }
      if (store.state.vpnDot !== e.target.checked) {
        store.state.vpnDot = Boolean(e.target.checked);
        persist();
      }
      renderVpnStatus();
      return;
    }
    bridge?.stopVpnDot?.();
    store.state.vpnDot = false;
    persist();
    renderVpnStatus();
  });

  $('vpnDotCorner')?.addEventListener('change', (e) => {
    store.state.vpnDotCorner = e.target.value;
    persist();
    syncVpnDot();
  });

  $('vpnDotOpacity')?.addEventListener('input', (e) => {
    store.state.vpnDotOpacity = clampInt(e.target.value, VPN_OPACITY.min, VPN_OPACITY.max, VPN_OPACITY.default);
    persist();
    syncVpnDot();
  });

  $('vpnDotHideWhenOk')?.addEventListener('change', (e) => {
    store.state.vpnDotHideWhenOk = e.target.checked;
    persist();
    syncVpnDot();
  });

  $('vpnDotBlink')?.addEventListener('change', (e) => {
    store.state.vpnDotBlink = e.target.checked;
    persist();
    syncVpnDot();
  });

  // Focusing a rail item activates its section, so walking the rail with the
  // D-pad previews each section as you pass it.
  $('drawerRail')?.addEventListener('focusin', (event) => {
    const btn = event.target.closest('[data-section]');
    if (btn) activateDrawerSection(btn.dataset.section);
  });

  // Click the scrim to dismiss.
  $('drawer')?.addEventListener('click', (event) => {
    if (event.target.id === 'drawer') openDrawer(false);
  });

  on('install-update', installUpdateFlow);
  on('check-updates', () => checkForUpdates(true));
  on('feed:add', ({ url, label }) => {
    addFeed(url, label);
    const a = $('feedUrl'); const b = $('feedLabel');
    if (a) a.value = '';
    if (b) b.value = '';
    refresh(true);
  });
  on('feed:remove', (url) => { removeFeed(url); refresh(); });
  on('feed:up', (url) => { moveFeed(url, -1); refresh(); });
  on('feed:down', (url) => { moveFeed(url, 1); refresh(); });
  on('league:up', (id) => { moveLeague(id, -1); renderLeagueToggles(); refresh(); });
  on('league:down', (id) => { moveLeague(id, 1); renderLeagueToggles(); refresh(); });
}

export { addFeed, removeFeed, moveFeed, moveLeague };
