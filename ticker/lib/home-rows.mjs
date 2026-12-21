/**
 * Home's rows, the way a TV launcher lays out a library: what is on now, what
 * starts soon, your teams, then one row per league, the results and the news.
 *
 * Pure on purpose (STRUCTURE.md rule 6): the board only paints what this
 * returns, and `tests/home-rows.test.mjs` holds the order and the edge cases.
 *
 * Rows are built from the slate the board shows (finals already dropped when
 * the viewer turned them off). A game can sit in more than one row — live in
 * "Live now" and in its league — the way a launcher repeats a title across
 * shelves; the featured game is the one exception and appears in none.
 */

import { compareEvents } from './scoreboard.mjs';

/** "Starting soon" reaches this far ahead. */
export const SOON_MS = 3 * 60 * 60 * 1000;
/** A row is a shelf, not the whole archive: the search page reaches the rest. */
export const ROW_CAP = 24;

const isGame = (ev) => Boolean(ev && ev.away && ev.home);

function teamsOf(ev) {
  return [ev.away?.abbr, ev.home?.abbr].filter(Boolean).map((s) => String(s).toUpperCase());
}

/**
 * The featured game: the same one as last time while it is still live, else a
 * favourite team's live game, else the first live game. Holding still matters
 * more than being "the best": a banner that swaps under the viewer moves every
 * row below it.
 *
 * Only scoreboard games with two teams qualify; a feed listing never does.
 */
export function pickFeatured(list, { favs = new Set(), previousId = '' } = {}) {
  const live = (list || []).filter((ev) => isGame(ev) && ev.status === 'live');
  if (!live.length) return null;
  const scoreboard = live.filter((ev) => ev.source !== 'rss');
  const pool = scoreboard.length ? scoreboard : live;
  if (previousId) {
    const same = pool.find((ev) => String(ev.id) === String(previousId));
    if (same) return same;
  }
  return pool.find((ev) => teamsOf(ev).some((t) => favs.has(t))) || pool[0];
}

/**
 * The rows, in order, each `{ id, title, items, total }`: `items` is cut to
 * [cap] and `total` is the count before the cut. Empty rows are left out.
 *
 * [leagueOrder] is the viewer's league labels in their chosen order; a league
 * the slate carries but the list does not name follows, in the order the
 * slate first shows it.
 */
export function buildRows(list, {
  favs = new Set(),
  leagueOrder = [],
  featuredId = '',
  now = Date.now(),
  cap = ROW_CAP,
} = {}) {
  const events = (list || []).filter((ev) => ev && String(ev.id) !== String(featuredId));
  const sorted = (xs) => [...xs].sort(compareEvents);
  const startOf = (ev) => Date.parse(ev.start || '') || 0;

  const games = events.filter(isGame);
  const open = games.filter((ev) => ev.status !== 'final');

  const rows = [
    { id: 'live', title: 'Live now', items: sorted(open.filter((ev) => ev.status === 'live')) },
    {
      id: 'soon',
      title: 'Starting soon',
      items: sorted(open.filter((ev) => ev.status === 'upcoming' && startOf(ev) >= now - 60_000 && startOf(ev) - now <= SOON_MS)),
    },
    { id: 'mine', title: 'My teams', items: sorted(games.filter((ev) => teamsOf(ev).some((t) => favs.has(t)))) },
  ];

  const labels = [...leagueOrder];
  for (const ev of open) {
    const label = ev.league || '';
    if (label && !labels.includes(label)) labels.push(label);
  }
  for (const label of labels) {
    rows.push({ id: `league:${label}`, title: label, items: sorted(open.filter((ev) => ev.league === label)) });
  }
  // Games with no league at all (a feed that names none) still need a shelf.
  rows.push({ id: 'other', title: 'More games', items: sorted(open.filter((ev) => !ev.league)) });
  rows.push({
    id: 'results',
    title: 'Results',
    // Newest result first: the game that just ended is the one being asked about.
    items: games.filter((ev) => ev.status === 'final').sort((a, b) => startOf(b) - startOf(a)),
  });
  rows.push({ id: 'news', title: 'Headlines', items: events.filter((ev) => !isGame(ev)) });

  return rows
    .map((row) => ({ ...row, total: row.items.length, items: row.items.slice(0, cap) }))
    .filter((row) => row.items.length > 0);
}
