import { test } from 'node:test';
import assert from 'node:assert/strict';
import { leagueRows, toggleLeague } from '../lib/league-order.mjs';

const ALL = ['nfl', 'nba', 'mlb', 'nhl', 'ucl'];

test('opening lists the leagues that are on first, in the viewer\'s order', () => {
  assert.deepEqual(leagueRows(ALL, ['mlb', 'nfl']), ['mlb', 'nfl', 'nba', 'nhl', 'ucl']);
  assert.deepEqual(leagueRows(ALL, ['gone', 'nhl']), ['nhl', 'nfl', 'nba', 'mlb', 'ucl']);
});

test('moving a league moves its row; the ones that are off stay put', () => {
  const shown = ['nfl', 'nba', 'mlb', 'nhl', 'ucl'];
  assert.deepEqual(leagueRows(ALL, ['mlb', 'nfl', 'nhl'], shown), ['mlb', 'nba', 'nfl', 'nhl', 'ucl']);
});

test('unticking and ticking again puts a league back where it was', () => {
  const shown = leagueRows(ALL, ['mlb', 'nfl', 'nhl']);
  const off = toggleLeague(shown, ['mlb', 'nfl', 'nhl'], 'nfl', false);
  assert.deepEqual(off, ['mlb', 'nhl']);
  assert.deepEqual(leagueRows(ALL, off, shown), shown, 'the row does not jump');
  assert.deepEqual(toggleLeague(shown, off, 'nfl', true), ['mlb', 'nfl', 'nhl']);
});
