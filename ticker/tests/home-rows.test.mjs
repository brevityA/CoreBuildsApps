import test from 'node:test';
import assert from 'node:assert/strict';
import { buildRows, pickFeatured, SOON_MS, ROW_CAP } from '../lib/home-rows.mjs';

const NOW = Date.parse('2026-12-21T20:00:00Z');
const at = (minutes) => new Date(NOW + minutes * 60_000).toISOString();
const team = (abbr) => ({ abbr, name: abbr });
const game = (id, league, status, start, away = 'AAA', home = 'BBB', source = 'espn') => ({
  id, league, status, start, away: team(away), home: team(home), source,
});

const SLATE = [
  game('n1', 'NHL', 'live', at(-60), 'TB', 'DET'),
  game('n2', 'NHL', 'upcoming', at(90), 'TOR', 'MTL'),
  game('n3', 'NHL', 'upcoming', at(600), 'BOS', 'NYR'),
  game('f1', 'NFL', 'live', at(-120), 'DEN', 'LV'),
  game('f0', 'NFL', 'final', at(-400), 'DAL', 'PHI'),
  game('f2', 'NFL', 'final', at(-200), 'KC', 'BUF'),
  { id: 'r1', league: '', status: 'upcoming', source: 'rss', headline: 'Trade news', start: at(10) },
];

const ids = (row) => row.items.map((e) => e.id);

test('rows come in launcher order and empty ones are left out', () => {
  const rows = buildRows(SLATE, { leagueOrder: ['NFL', 'NHL'], now: NOW });
  assert.deepEqual(rows.map((r) => r.id), ['live', 'soon', 'league:NFL', 'league:NHL', 'results', 'news']);
  assert.deepEqual(ids(rows[0]), ['f1', 'n1'], 'live: earliest start first');
  assert.deepEqual(ids(rows[1]), ['n2'], `soon: within ${SOON_MS / 3_600_000} h only`);
  assert.deepEqual(ids(rows[3]), ['n1', 'n2', 'n3'], 'a league row holds its live and upcoming games');
  assert.deepEqual(ids(rows[4]), ['f2', 'f0'], 'results: newest first, and never in a league row');
  assert.deepEqual(ids(rows[5]), ['r1'], 'a headline goes to the news row only');
});

test('My teams follows the favourites, finals included', () => {
  const rows = buildRows(SLATE, { favs: new Set(['DAL', 'TOR']), now: NOW });
  const mine = rows.find((r) => r.id === 'mine');
  assert.deepEqual(ids(mine), ['n2', 'f0']);
  assert.equal(rows[2].id, 'mine', 'after Live now and Starting soon');
});

test('the featured game appears in no row', () => {
  const rows = buildRows(SLATE, { featuredId: 'n1', leagueOrder: ['NHL'], now: NOW });
  for (const row of rows) assert.ok(!ids(row).includes('n1'), `${row.id} repeats the featured game`);
});

test('a league the order does not name still gets a row, after the named ones', () => {
  const rows = buildRows(SLATE, { leagueOrder: ['NHL'], now: NOW });
  const leagues = rows.filter((r) => r.id.startsWith('league:')).map((r) => r.title);
  assert.deepEqual(leagues, ['NHL', 'NFL']);
});

test('a row is capped, and says how many it holds', () => {
  const many = Array.from({ length: ROW_CAP + 5 }, (_, i) => game(`g${i}`, 'NBA', 'upcoming', at(600 + i)));
  const nba = buildRows(many, { now: NOW }).find((r) => r.id === 'league:NBA');
  assert.equal(nba.items.length, ROW_CAP);
  assert.equal(nba.total, ROW_CAP + 5);
});

test('a game whose start already passed is not "starting soon"', () => {
  const rows = buildRows([game('late', 'NBA', 'upcoming', at(-30))], { now: NOW });
  assert.equal(rows.find((r) => r.id === 'soon'), undefined);
});

test('nothing in, nothing out', () => {
  assert.deepEqual(buildRows([], { now: NOW }), []);
  assert.deepEqual(buildRows(null), []);
});

test('the featured game holds still, then prefers a favourite', () => {
  const live = SLATE.filter((e) => e.status === 'live');
  assert.equal(pickFeatured(live)?.id, 'n1', 'the first live game');
  assert.equal(pickFeatured(live, { favs: new Set(['DEN']) })?.id, 'f1', 'a favourite team');
  assert.equal(pickFeatured(live, { favs: new Set(['DEN']), previousId: 'n1' })?.id, 'n1', 'the last pick while it is live');
  assert.equal(pickFeatured(live, { previousId: 'gone' })?.id, 'n1', 'a pick that ended is replaced');
});

test('a headline or a finished game is never featured', () => {
  assert.equal(pickFeatured(SLATE.filter((e) => e.status !== 'live')), null);
  assert.equal(pickFeatured([{ id: 'x', status: 'live', headline: 'News' }]), null);
  assert.equal(pickFeatured(null), null);
});
