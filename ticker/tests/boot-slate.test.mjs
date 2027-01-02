import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { bootSlate, realSlate, LIVE_AGE, MAX_AGE } from '../lib/boot-slate.mjs';
import { buildDemoSlate } from '../lib/scoreboard.mjs';

const NOW = Date.parse('2027-01-02T12:00:00Z');
const live = { id: 'espn-1', status: 'live' };
const final = { id: 'espn-2', status: 'final' };
const cached = (age, payload = {}) => ({ at: NOW - age, payload: { events: [live, final], ...payload } });

test('a recent slate comes back whole', () => {
  assert.deepEqual(bootSlate(cached(LIVE_AGE), NOW), [live, final]);
});

test('an older slate loses the games it calls live', () => {
  assert.deepEqual(bootSlate(cached(LIVE_AGE + 1), NOW), [final]);
});

test('a slate past its day, or from a wrong clock, is not shown', () => {
  assert.deepEqual(bootSlate(cached(MAX_AGE + 1), NOW), []);
  assert.deepEqual(bootSlate(cached(-1), NOW), []);
  assert.deepEqual(bootSlate({ payload: { events: [final] } }, NOW), []);
});

test('made-up games never reach the first paint', () => {
  assert.deepEqual(bootSlate(cached(0, { demo: true }), NOW), []);
  assert.deepEqual(bootSlate(cached(0, { events: buildDemoSlate(new Date(NOW)) }), NOW), []);
});

test('no cache, or a broken one, is an empty slate', () => {
  for (const c of [null, undefined, {}, { at: NOW }, { at: NOW, payload: { events: 'x' } }]) {
    assert.deepEqual(bootSlate(c, NOW), []);
  }
});

test('neither the app nor the crawl over other apps paints the demo slate first', () => {
  const app = readFileSync(new URL('../public/js/app.js', import.meta.url), 'utf8');
  assert.ok(!app.includes('buildDemoSlate'));
  assert.match(app, /store\.events = bootSlate\(readCachedEntry\(\)\)/);
  const overlay = readFileSync(new URL('../public/js/overlay-slate.js', import.meta.url), 'utf8');
  const firstPaint = overlay.slice(overlay.indexOf('export function startOverlaySlate'), overlay.indexOf('async function refresh'));
  assert.ok(!firstPaint.includes('buildDemoSlate'));
});

test('the sample feed an older version cached is dropped too', () => {
  const sample = { id: 'rss-1', source: 'rss', feed: 'Sample', status: 'upcoming' };
  const own = { id: 'rss-2', source: 'rss', feed: 'My channels', status: 'upcoming' };
  assert.deepEqual(bootSlate(cached(0, { events: [sample, own] }), NOW), [own]);
});

test('a demo refresh becomes an empty one, and says whether anything answered', () => {
  const demo = buildDemoSlate(new Date(NOW));
  assert.deepEqual(realSlate({ demo: true, events: demo, sources: [{ ok: false }] }), { events: [], offline: true });
  assert.deepEqual(realSlate({ demo: true, events: demo, sources: [{ ok: false }, { ok: true }] }), { events: [], offline: false });
  // Every league switched off: nothing was asked, so nothing failed.
  assert.deepEqual(realSlate({ demo: true, events: demo, sources: [], feeds: [] }), { events: [], offline: false });
  assert.deepEqual(realSlate({ events: [final], sources: [{ ok: false }] }), { events: [final], offline: false });
});

test('the sample feed is gone from the app, stored settings included', () => {
  for (const f of ['public/js/state.js', 'public/js/data/slate.js', 'public/js/overlay-slate.js', 'public/js/ui/settings.js', 'public/index.html']) {
    assert.ok(!/SAMPLE|id="sampleFeed"|state\.sampleFeed/.test(readFileSync(new URL(`../${f}`, import.meta.url), 'utf8')), f);
  }
});
