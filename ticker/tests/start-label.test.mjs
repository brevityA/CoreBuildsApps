import test from 'node:test';
import assert from 'node:assert/strict';
import { startLabel } from '../lib/start-label.mjs';
import { gameTeams, heroMatch, teamLine } from '../lib/team-rows.mjs';

// Local times on purpose: the label is in the viewer's own timezone.
const now = new Date(2027, 0, 2, 11, 30).getTime();
const at = (...a) => ({ start: new Date(...a).toISOString() });
const label = (ev, clockFmt) => startLabel(ev, { now, clockFmt, locale: 'en-US' }).replace(/\u202f/g, ' ');

test('today is a time, this week has its day, later has its date', () => {
  assert.equal(label(at(2027, 0, 2, 19, 0)), '7:00 PM');
  assert.equal(label(at(2027, 0, 3, 0, 5)), 'Sun 12:05 AM');
  assert.equal(label(at(2027, 0, 8, 19, 0)), 'Fri 7:00 PM');
  assert.equal(label(at(2027, 0, 9, 19, 0)), 'Jan 9');
  assert.equal(label(at(2027, 1, 21, 7, 5)), 'Feb 21');
});

test('the 24-hour clock is kept', () => {
  assert.equal(label(at(2027, 0, 2, 19, 0), '24'), '19:00');
  assert.equal(label(at(2027, 0, 3, 7, 5), '24'), 'Sun 07:05');
});

test('no start, or an unreadable one, is no label', () => {
  assert.equal(label({}), '');
  assert.equal(label({ start: 'soon' }), '');
  assert.equal(startLabel(null), '');
});

test('a game that has not started shows no score, even when the source sends 0', () => {
  const ev = { status: 'upcoming', away: { abbr: 'ORL', score: 0 }, home: { abbr: 'DET', score: '0' } };
  assert.doesNotMatch(gameTeams(ev), />0</);
  assert.doesNotMatch(teamLine(ev.away, ev), />0</);
  assert.match(heroMatch(ev), /vs/);
  // A live nil-nil is a real score.
  assert.equal(gameTeams({ ...ev, status: 'live' }).match(/>0</g).length, 2);
  assert.match(heroMatch({ ...ev, status: 'live' }), /0<span/);
});
