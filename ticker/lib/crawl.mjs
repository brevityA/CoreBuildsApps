/**
 * What the crawl says, in order: one rule for the in-app chyron and the
 * floating ticker over other apps (`public/js/overlay.js`), so the two never
 * disagree about which games are worth a line.
 *
 * 1.5.0 crawled every event in the slate: yesterday's finals, games a day
 * away, and an idle "Team vs Team" placeholder when nothing was on. 1.5.1
 * crawls what matters now:
 *
 *   1. live games, the viewer's teams first, with scores;
 *   2. games starting within CRAWL_SOON_MS, the viewer's teams first;
 *   3. results, for CRAWL_RESULT_MS after the game is first seen final, and
 *      only while "Show finals" is on.
 *
 * Nothing here touches the DOM, so Node executes all of it.
 */

import { compareEvents } from './scoreboard.mjs';
import { matchesFavorite } from './favorites.mjs';

/** How far ahead an upcoming game may start and still crawl. */
export const CRAWL_SOON_MS = 3 * 3600e3;

/** How long a result stays on the crawl after the game ends. */
export const CRAWL_RESULT_MS = 3600e3;

/**
 * A game first seen final this long after its start has been over for a
 * while: the app was opened the morning after. It does not get a fresh hour.
 */
export const CRAWL_STALE_FINAL_MS = 5 * 3600e3;

/** Channels shown per game before the rest fold into "+N". */
export const CRAWL_CHANNELS = 2;

/** Team names a feed uses before the matchup is known. */
const PLACEHOLDER = /^(?:team|tbd|tba|tbc|winner|loser|home|away)\b/i;

function isPlaceholder(team) {
  const label = String(team?.abbr || team?.name || '').trim();
  return !label || PLACEHOLDER.test(label);
}

/** True when the event names two real teams, or is a headline with no teams at all. */
export function isRealGame(ev) {
  if (!ev) return false;
  if (ev.away || ev.home) return !isPlaceholder(ev.away) && !isPlaceholder(ev.home);
  return Boolean(String(ev.headline || ev.rawTitle || '').trim());
}

/** "ESPN · TSN4 +2": at most CRAWL_CHANNELS names, the rest counted. */
export function crawlChannels(channels, max = CRAWL_CHANNELS) {
  const list = [...new Set((Array.isArray(channels) ? channels : [])
    .map((c) => String(c || '').trim())
    .filter(Boolean))];
  if (!list.length) return '';
  const shown = list.slice(0, max).join(' · ');
  return list.length > max ? `${shown} +${list.length - max}` : shown;
}

/**
 * Record when each game was first seen final. `seen` is a Map the caller keeps
 * for the life of the page (an in-memory Map is enough: a reopened app that
 * sees an old final judges it by its start time instead). Returns `seen`.
 */
export function noteFinals(events, seen, now = Date.now()) {
  const list = Array.isArray(events) ? events : [];
  // The floating ticker runs for days: forget games that left the slate.
  if (list.length) {
    const ids = new Set(list.map((ev) => ev?.id));
    for (const id of seen.keys()) if (!ids.has(id)) seen.delete(id);
  }
  for (const ev of list) {
    if (ev?.status === 'final' && ev.id != null && !seen.has(ev.id)) {
      const start = Date.parse(ev.start || '');
      const stale = Number.isFinite(start) && now - start > CRAWL_STALE_FINAL_MS;
      seen.set(ev.id, stale ? -Infinity : now);
    }
  }
  return seen;
}

/**
 * The crawl's items and, when it has none, when the next game starts (ms) so
 * the strip can say "Next game 7:30 PM" rather than show a placeholder.
 */
export function crawlItems(events, {
  favorites = '',
  now = Date.now(),
  showFinals = true,
  finalSeen = new Map(),
} = {}) {
  const list = (Array.isArray(events) ? events : []).filter(isRealGame);
  const fav = (e) => (matchesFavorite(e, favorites) ? 0 : 1);
  const order = (a, b) => fav(a) - fav(b) || compareEvents(a, b);
  const startOf = (e) => Date.parse(e.start || '');

  const live = list.filter((e) => e.status === 'live').sort(order);
  const soon = list.filter((e) => {
    if (e.status !== 'upcoming') return false;
    const t = startOf(e);
    // A game past its start that the feed still calls upcoming is about to go
    // live: keep it for a quarter hour rather than drop it mid-crawl.
    return Number.isFinite(t) && t - now <= CRAWL_SOON_MS && now - t <= 15 * 60e3;
  }).sort(order);
  const results = showFinals
    ? list.filter((e) => {
      if (e.status !== 'final') return false;
      const at = finalSeen.get(e.id);
      return Number.isFinite(at) && now - at <= CRAWL_RESULT_MS;
    }).sort(order)
    : [];

  const seenIds = new Set();
  const items = [...live, ...soon, ...results].filter((e) => {
    const key = e.id ?? `${e.away?.abbr}-${e.home?.abbr}-${e.start}`;
    if (seenIds.has(key)) return false;
    seenIds.add(key);
    return true;
  });

  let next = null;
  if (!items.length) {
    for (const e of list) {
      const t = startOf(e);
      if (e.status === 'upcoming' && Number.isFinite(t) && t > now && (next == null || t < next)) next = t;
    }
  }
  return { items, next };
}
