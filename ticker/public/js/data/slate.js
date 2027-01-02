/**
 * The slate: fetching, filtering, and source health.
 *
 * Everything that talks to the network lives here. The UI modules never fetch;
 * they render whatever is in the store and emit intents.
 *
 * Three behaviours are load-bearing and were hard-won (AUDIT B1-B3, C5):
 *
 *   - Single flight. A refresh that is already running is skipped, so a slow
 *     cycle can never overlap the next tick.
 *   - Generation guard. A slow response that lands after a newer refresh has
 *     started is discarded rather than applied.
 *   - Never blank, never made up. On failure the app falls back to the cached
 *     slate; with none, Home and the crawl say the scores cannot be reached.
 *     Only the web preview still falls back to the (labelled) demo slate.
 */

import { buildClientSlate, isNativeShell } from '/lib/client-slate.mjs';
import { compareEvents, buildDemoSlate, mergeEvents } from '/lib/scoreboard.mjs';
import { parseFeed } from '/lib/parser.mjs';
import { bootSlate, realSlate } from '/lib/boot-slate.mjs';
import { cacheSlate, readCachedEntry, readCachedSlate } from '../state.js';
import { store, persist } from '../core/store.js';
import { emit } from '../core/bus.js';
import { favSet, isFav } from '../core/format.js';
import { $, timeout, setText } from '../core/dom.js';

export const MAX_FEEDS = 20;
const REFRESH_TIMEOUT_MS = 25_000;

let refreshTimer = null;
let refreshGen = 0;
let refreshing = false;
let lastHealth = { demo: false, degraded: 0, stale: 0 };

export function armRefreshTimer() {
  clearInterval(refreshTimer);
  refreshTimer = setInterval(() => refresh(false), store.state.refreshSec * 1000);
}

export function activeFeeds() {
  return store.state.feeds.slice(0, MAX_FEEDS);
}

export async function refresh(manual = false) {
  if (refreshing) return;
  refreshing = true;
  emit('refresh:start', { manual });
  if (manual) emit('toast', 'Updating scores…');

  const gen = ++refreshGen;
  try {
    const feeds = activeFeeds();
    const work = isNativeShell()
      ? buildClientSlate({ leagues: store.state.leagues, feeds })
      : fetchSlateFromServer(store.state.leagues, feeds);

    const data = await Promise.race([work, timeout(REFRESH_TIMEOUT_MS)]);
    if (!data) throw new Error('refresh timed out');
    if (gen !== refreshGen) return; // superseded

    if (isNativeShell() && data.demo) {
      const real = realSlate(data);
      if (real.offline) throw new Error('no scoreboard answered');
      data.demo = false;
      data.events = real.events;
    }
    store.events = data.events || [];
    store.offline = false;
    cacheSlate(data);
    updateHealth(data);
    // Only the demo warning earns a line in the top bar; a timestamp that
    // changes every minute is noise on a board that refreshes itself.
    setText('brandSub', data.demo ? 'Demo slate · live scoreboards unreachable' : '');

    emit('slate', { manual, demo: Boolean(data.demo) });
    if (manual) {
      emit('toast', data.demo ? 'Showing demo games' : `Scores updated · ${store.events.length} games`);
    }
  } catch (err) {
    if (gen !== refreshGen) return;
    const cached = isNativeShell() ? bootSlate(readCachedEntry()) : readCachedSlate()?.events || [];
    store.offline = true;
    if (cached.length) {
      store.events = cached;
      emit('slate', { manual, stale: true });
      if (manual) emit('toast', 'Could not update: showing the last scores');
    } else {
      store.events = isNativeShell() ? [] : await localFallback();
      emit('slate', { manual, offline: true });
      if (manual) emit('toast', 'Could not reach the scoreboards');
    }
    updateHealth({ demo: false, health: { degraded: 1, stale: 0 } });
    console.warn('core-line refresh failed', err);
  } finally {
    refreshing = false;
    emit('refresh:end');
  }
}

async function fetchSlateFromServer(leagues, feeds) {
  const query = new URLSearchParams({
    leagues: leagues.join(','),
    feeds: feeds.map((f) => `${encodeURIComponent(f.url)}|${encodeURIComponent(f.label)}`).join(','),
  });
  const res = await fetch(`/api/slate?${query}`);
  if (!res.ok) throw new Error(`slate ${res.status}`);
  return res.json();
}

async function localFallback() {
  let rss = [];
  try {
    const xml = await fetch('./feeds/sample-sports.xml').then((r) => r.text());
    rss = parseFeed(xml, { source: 'rss', label: 'Sample' });
  } catch { /* no bundled feed reachable */ }
  return mergeEvents([buildDemoSlate(), rss]);
}

/* ---- source health ---------------------------------------------------- */

export function updateHealth(data) {
  const demo = Boolean(data?.demo);
  const bad = (list) => Number(list?.filter((x) => x && !x.ok).length || 0);
  const staleOf = (list) => Number(list?.filter((x) => x && x.stale).length || 0);
  const degraded = Number(data?.health?.degraded || 0) + bad(data?.feeds) + bad(data?.sources);
  const stale = Number(data?.health?.stale || 0) + staleOf(data?.feeds);
  lastHealth = { demo, degraded: Math.max(degraded, 0), stale };
  paintHealth();
}

export function paintHealth() {
  const el = $('health');
  if (!el) return;
  const { demo, degraded, stale } = lastHealth;
  let klass = 'is-ok';
  let text = 'All sources live';
  if (demo) {
    klass = 'is-demo';
    text = 'Demo slate — scoreboards unreachable';
  } else if (degraded > 0 && stale > 0) {
    klass = 'is-degraded';
    text = `${degraded} source${degraded === 1 ? '' : 's'} retrying · showing last-good`;
  } else if (degraded > 0) {
    klass = 'is-degraded';
    text = `${degraded} source${degraded === 1 ? '' : 's'} retrying`;
  }
  el.className = `health ${klass}`;
  el.title = text;
  el.setAttribute('aria-label', text);
  el.textContent = text;
}

/* ---- the slate on screen ---------------------------------------------- */

/**
 * The events the board should show right now: finals filtered by setting,
 * then the league tab, then the search box, then sorted — favourites first,
 * then by league order, then by status (compareEvents).
 */
export function visibleEvents() {
  // 1.5.0: Home is rows, with no league tabs, and search is its own page, so
  // neither a stored league tab nor a query narrows the board or the crawl. A
  // tab saved by 1.4 would otherwise leave Home showing one league with no
  // control left to change it.
  const favs = favSet(store.state);
  return store.events
    .filter((ev) => store.state.showFinals || ev.status !== 'final')
    .sort((a, b) => {
      const af = isFav(a, favs) ? 0 : 1;
      const bf = isFav(b, favs) ? 0 : 1;
      if (af !== bf) return af - bf;
      return compareEvents(a, b);
    });
}

/** Abbreviations present in the current view, for the favourites picker. */
export function teamListFromEvents() {
  // Follows the active filter so the picker stays short enough to walk with a
  // remote — college sports alone would otherwise list hundreds.
  const seen = new Map();
  for (const ev of visibleEvents()) {
    for (const team of [ev.away, ev.home]) {
      if (!team?.abbr) continue;
      const key = String(team.abbr).toUpperCase();
      if (!seen.has(key)) seen.set(key, { abbr: key, name: team.name || key, league: ev.league || '' });
    }
  }
  return [...seen.values()].sort((a, b) => a.abbr.localeCompare(b.abbr)).slice(0, 100);
}

export function applyFavorites(set) {
  store.state.favorites = [...set].join(', ');
  persist();
  const input = $('favorites');
  if (input) input.value = store.state.favorites;
  emit('state');
}

export { buildDemoSlate, isNativeShell };
