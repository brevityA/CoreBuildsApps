/**
 * The chyron: LIVE bug, crawling listings, clock.
 *
 * The crawl is two identical copies of the same sequence translated by JS at
 * a constant px/s (see ticker.js). That is why the separator must be part of
 * every item including the last: the seam between copy A and copy B has to
 * look like any other item boundary, or the ribbon stutters once per loop.
 *
 * The clock ticks on its own 1s timer and is deliberately *not* driven by the
 * ribbon's rAF loop — a stalled compositor must not freeze the clock.
 */

import { toTickerText } from '/lib/parser.mjs';
import { crawlItems, crawlChannels, noteFinals } from '/lib/crawl.mjs';
import { Ticker } from '../ticker.js';
import { $, esc, setText } from '../core/dom.js';
import { clockOptions } from '../core/format.js';
import { store } from '../core/store.js';

const SEPARATOR = '◆';
/** When each game was first seen final: a result crawls for an hour after (lib/crawl.mjs). */
const finalSeen = new Map();

let ticker = null;
let clockTimer = null;

export function createTicker() {
  if (ticker) return ticker;
  ticker = new Ticker({
    track: $('crawl'),
    seqA: $('crawlA'),
    seqB: $('crawlB'),
    mask: $('crawlMask'),
    speed: store.state.speed,
  });
  // Respect the OS setting by crawling slowly rather than stopping: a frozen
  // ribbon is a broken ribbon, but a crawl is exactly the kind of motion the
  // setting is about.
  if (typeof matchMedia !== 'undefined' && matchMedia('(prefers-reduced-motion: reduce)').matches) {
    ticker.setSpeed(Math.min(store.state.speed, 12));
  }
  return ticker;
}

export function getTicker() {
  return ticker;
}

export function setSpeed(px) {
  ticker?.setSpeed(px);
}

export function startChyron() {
  ticker?.start();
  tickClock();
  clearInterval(clockTimer);
  clockTimer = setInterval(tickClock, 1000);
}

export function tickClock() {
  const opts = clockOptions(store.state.clockFmt);
  const now = new Date();
  setText('clock', now.toLocaleTimeString([], opts));
  // The top bar keeps its own clock: with the ticker off by default, the
  // chyron's clock is not on screen.
  setText('topClock', now.toLocaleTimeString([], opts));
  setText('topDate', now.toLocaleDateString([], { weekday: 'long', month: 'long', day: 'numeric' }));
  setText('bigTime', now.toLocaleTimeString([], opts));
  setText('bigDate', now.toLocaleDateString([], { weekday: 'long', month: 'long', day: 'numeric' }));
}

export function setBug(liveCount) {
  // Idle, the bug reads as the wordmark — CORE over LINE. It used to fall back
  // to "LINE", which since the bug gained its own name line read LINE / LINE.
  setText('bugLive', liveCount ? `${liveCount} LIVE` : 'CORE');
  $('chyron')?.classList.toggle('is-live', liveCount > 0);
}

/**
 * Paint the crawl from the whole slate. `events` is every event, not the
 * board's view: lib/crawl.mjs decides what is worth a line (live, starting
 * within 3 hours, results for an hour), the same rule as the floating ticker.
 */
export function renderCrawl(events) {
  if (!ticker) return;
  ticker.setItems(crawlHtml(events, store.state, finalSeen, Date.now(), store.loading));
}

/** The crawl's markup for `events` under `state` (shared with overlay.js). */
export function crawlHtml(events, state, seen, now = Date.now(), loading = false) {
  noteFinals(events, seen, now);
  const { items, next } = crawlItems(events, {
    favorites: state.favorites,
    showFinals: state.showFinals,
    finalSeen: seen,
    now,
  });
  if (items.length) return items.map(tickHtml).join('');
  return idleHtml(next, state.clockFmt, loading);
}

/** Nothing worth crawling: say when the next game is, never a made-up matchup. */
function idleHtml(next, clockFmt, loading) {
  const text = next
    ? `Next game · ${new Date(next).toLocaleString([], {
      weekday: next - Date.now() > 20 * 3600e3 ? 'short' : undefined,
      ...clockOptions(clockFmt),
    })}`
    : loading ? 'Loading today\u2019s games' : store.offline ? 'Can\u2019t reach the scores right now' : 'No games on right now';
  return `<span class="tick tick--idle">${esc(text)}<span class="tick__sep">${SEPARATOR}</span></span>`;
}

export function tickHtml(ev) {
  const kind = ev.status === 'live' ? 'LIVE' : ev.status === 'final' ? 'FINAL' : 'UP';
  const klass = ev.status === 'live' ? 'tick__k' : ev.status === 'final' ? 'tick__k tick__k--final' : 'tick__k tick__k--up';
  const channels = crawlChannels(ev.channels);
  const body = ev.away && ev.home
    ? `${esc(ev.away.abbr)}${ev.status !== 'upcoming' && ev.away.score != null ? ` ${esc(ev.away.score)}-${esc(ev.home.score)} ` : ' vs '}${esc(ev.home.abbr)}`
    : esc(ev.headline || ev.rawTitle || toTickerText(ev));
  const detail = ev.detail ? ` ${esc(ev.detail)}` : '';
  return `<span class="tick"><span class="${klass}">${kind}</span> ${body}${detail}`
    + `${channels ? ` <span class="tick__chs">${esc(channels)}</span>` : ''}`
    + `<span class="tick__sep">${SEPARATOR}</span></span>`;
}
