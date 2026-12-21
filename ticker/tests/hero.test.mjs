import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { HERO_ROTATE_MS, heroCandidates, pickHero, shouldRotate } from '../lib/hero.mjs';

const game = (id, over = {}) => ({ id, status: 'live', away: { abbr: 'A' }, home: { abbr: 'H' }, ...over });

// A slate in feed order: two real games, then a headline that is merely live.
const SLATE = [
  game('nba-1'),
  { id: 'rss-1', status: 'live', away: null, home: null, source: 'rss', title: 'Something happened' },
  game('mls-1', { source: 'espn' }),
  { id: 'nba-2', status: 'upcoming', away: { abbr: 'A' }, home: { abbr: 'H' } },
];

test('a banner picks a game, never a headline', () => {
  const ids = heroCandidates(SLATE).map((e) => e.id);
  assert.deepEqual(ids, ['nba-1', 'mls-1']);
  // The rss item is `status: 'live'` with no teams — the sample feed's shape,
  // and the reason the hero used to show a text headline over a real game.
  assert.ok(!ids.includes('rss-1'));
});

test('a headline can still hold the banner when nothing else is on', () => {
  const quiet = [
    { id: 'nba-2', status: 'upcoming', away: { abbr: 'A' }, home: { abbr: 'H' } },
    { id: 'rss-1', status: 'live', source: 'rss', away: { abbr: 'R' }, home: { abbr: 'S' } },
  ];
  assert.deepEqual(heroCandidates(quiet).map((e) => e.id), ['rss-1']);
});

test('nothing live means no banner, not an error', () => {
  assert.equal(pickHero([]), null);
  assert.equal(pickHero(SLATE.filter((e) => e.status !== 'live')), null);
  assert.equal(pickHero(SLATE, 7), pickHero(SLATE, 1)); // wraps rather than throwing
});

test('the running order is stable and it wraps both ways', () => {
  assert.equal(pickHero(SLATE, 0).id, 'nba-1');
  assert.equal(pickHero(SLATE, 1).id, 'mls-1');
  assert.equal(pickHero(SLATE, 2).id, 'nba-1', 'did not wrap forward');
  assert.equal(pickHero(SLATE, -1).id, 'mls-1', 'did not wrap backward');
  assert.equal(pickHero(SLATE, NaN).id, 'nba-1');
});

test('the banner does not move out from under a viewer', () => {
  assert.equal(shouldRotate({ list: SLATE, focused: true }), false);
  // ...even though there is more than one game, which is what would otherwise
  // let it move. Focus wins.
  assert.equal(shouldRotate({ list: SLATE }), true);
});

test('it holds still for a viewer who asked for less motion', () => {
  assert.equal(shouldRotate({ list: SLATE, reducedMotion: true }), false);
});

test('it does not repaint a banner nobody can see', () => {
  assert.equal(shouldRotate({ list: SLATE, hidden: true }), false);
});

test('one game is not a rotation, and no arguments is not a crash', () => {
  assert.equal(shouldRotate({ list: [game('nba-1')] }), false);
  assert.equal(shouldRotate(), false);
});

test('the hold is long enough to read a score from a couch', () => {
  // This is a TV three metres away, not a carousel. Anything under ~8s turns
  // the banner into something a viewer has to chase.
  assert.ok(HERO_ROTATE_MS >= 8000, `${HERO_ROTATE_MS}ms is too short to read`);
});

/* ---- The seams in the board --------------------------------------------- */

const boardJs = readFileSync(
  join(dirname(fileURLToPath(import.meta.url)), '..', 'public/js/ui/board.js'),
  'utf8',
);

test('Home features one game that holds still, through the shared rule', () => {
  // 1.5.0: rows replaced the grid, and "Live now" right under the banner shows
  // every other live game, so the banner no longer rotates. The rotation rules
  // above stay: the scoreboard bug still reads heroCandidates' running order.
  assert.match(boardJs, /from '\/lib\/home-rows\.mjs'/, 'board does not import the rules');
  assert.match(boardJs, /pickFeatured\(list, \{ favs, previousId: featuredId \}\)/, 'the pick does not hold still');
  assert.doesNotMatch(boardJs, /setInterval\(/, 'a banner clock is back');
});
