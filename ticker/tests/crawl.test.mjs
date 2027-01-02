import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import {
  crawlItems, crawlChannels, noteFinals, isRealGame,
  CRAWL_SOON_MS, CRAWL_RESULT_MS,
} from '../lib/crawl.mjs';

/**
 * 1.5.1's crawl: live, then starting within 3 hours, then an hour of results,
 * the viewer's teams first in each, and never a placeholder matchup. One rule
 * for the in-app chyron and the floating ticker.
 */

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const read = (rel) => readFileSync(join(root, rel), 'utf8');

const NOW = Date.parse('2026-12-22T20:00:00Z');
const game = (id, status, away, home, inMin = 0, extra = {}) => ({
  id, status, source: 'espn', league: 'NHL',
  start: new Date(NOW + inMin * 60e3).toISOString(),
  channels: ['TSN4'],
  away: { abbr: away, name: `${away} Team`, score: status === 'upcoming' ? null : 1 },
  home: { abbr: home, name: `${home} Team`, score: status === 'upcoming' ? null : 2 },
  ...extra,
});
const ids = (r) => r.items.map((e) => e.id);

test('live first, then games within 3 hours, favourites first in each', () => {
  const events = [
    game('u1', 'upcoming', 'BOS', 'NYR', 60),
    game('l1', 'live', 'MTL', 'OTT', -40),
    game('u2', 'upcoming', 'TOR', 'VAN', 120),
    game('l2', 'live', 'EDM', 'TOR', -30),
    game('far', 'upcoming', 'CGY', 'SEA', 60 * 4),
  ];
  const r = crawlItems(events, { favorites: 'TOR', now: NOW });
  assert.deepEqual(ids(r), ['l2', 'l1', 'u2', 'u1']);
  assert.equal(r.next, null);
});

test('a game four hours out does not crawl, and an empty crawl names the next start', () => {
  const far = game('far', 'upcoming', 'CGY', 'SEA', 60 * 4);
  const r = crawlItems([far], { now: NOW });
  assert.deepEqual(r.items, []);
  assert.equal(r.next, NOW + 4 * 3600e3);
  assert.ok(CRAWL_SOON_MS === 3 * 3600e3);
});

test('results crawl for an hour after first seen final, once each, and only with Show finals on', () => {
  const fin = game('f1', 'final', 'DAL', 'STL', -150);
  const seen = noteFinals([fin], new Map(), NOW);
  assert.deepEqual(ids(crawlItems([fin, fin], { now: NOW, finalSeen: seen })), ['f1']);
  assert.deepEqual(ids(crawlItems([fin], { now: NOW + CRAWL_RESULT_MS + 1, finalSeen: seen })), []);
  assert.deepEqual(ids(crawlItems([fin], { now: NOW, finalSeen: seen, showFinals: false })), []);
});

test('a final from this morning, seen for the first time tonight, does not get a fresh hour', () => {
  const old = game('old', 'final', 'DAL', 'STL', -60 * 8);
  const seen = noteFinals([old], new Map(), NOW);
  assert.deepEqual(ids(crawlItems([old], { now: NOW, finalSeen: seen })), []);
});

test('placeholder matchups never crawl', () => {
  assert.equal(isRealGame(game('p', 'upcoming', 'TEAM', 'TEAM')), false);
  assert.equal(isRealGame(game('p', 'upcoming', 'TBD', 'BOS')), false);
  assert.equal(isRealGame(game('ok', 'upcoming', 'BOS', 'NYR')), true);
  assert.equal(isRealGame({ status: 'live', headline: 'Breaking: trade done' }), true);
});

test('channels: at most two, the rest counted', () => {
  assert.equal(crawlChannels(['ESPN', 'TSN4', 'SN 1', 'RDS']), 'ESPN · TSN4 +2');
  assert.equal(crawlChannels(['ESPN', 'ESPN']), 'ESPN');
  assert.equal(crawlChannels([]), '');
});

test('the chyron and the floating ticker both paint from lib/crawl.mjs', () => {
  const chyron = read('public/js/ui/chyron.js');
  assert.match(chyron, /from '\/lib\/crawl\.mjs'/);
  assert.doesNotMatch(chyron, /Team vs Team/);
  const overlay = read('public/js/overlay.js');
  assert.match(overlay, /crawlHtml\(events, state, finalSeen, Date\.now\(\), loading\)/);
  assert.doesNotMatch(overlay, /Waiting for a slate/);
});

test('a game that left the slate is forgotten, so the record stays small', () => {
  const fin = game('f1', 'final', 'DAL', 'STL', -150);
  const seen = noteFinals([fin], new Map(), NOW);
  noteFinals([game('l1', 'live', 'MTL', 'OTT', -40)], seen, NOW);
  assert.equal(seen.has('f1'), false);
});
