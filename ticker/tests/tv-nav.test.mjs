// The remote in text fields, and the import's time limits (RB3, Dec 2026:
// the guide link field could not be reached, and a big playlist timed out).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { isEditing } from '../public/js/tv.js';

// isEditing only compares against document.body.
globalThis.document ??= { body: {} };

const field = (value, start, end = start, type = 'url') =>
  ({ tagName: 'INPUT', type, value, selectionStart: start, selectionEnd: end });

test('Up and Down always leave a one-line field', () => {
  assert.equal(isEditing(field('http://x', 3), 'up'), false);
  assert.equal(isEditing(field('http://x', 3), 'down'), false);
});

test('Left and Right move the cursor, and leave the field only from its ends', () => {
  assert.equal(isEditing(field('http://x', 3), 'left'), true);
  assert.equal(isEditing(field('http://x', 3), 'right'), true);
  assert.equal(isEditing(field('http://x', 0), 'left'), false);
  assert.equal(isEditing(field('http://x', 8), 'right'), false);
  assert.equal(isEditing(field('', 0), 'right'), false);
  // A selection keeps the keys: they collapse it first.
  assert.equal(isEditing(field('http://x', 0, 8), 'left'), true);
});

test('a field without a cursor API never traps the remote', () => {
  assert.equal(isEditing({ tagName: 'INPUT', type: 'email', value: 'a', selectionStart: null, selectionEnd: null }, 'left'), false);
});

test('sliders keep Left and Right, buttons and checkboxes keep nothing', () => {
  assert.equal(isEditing({ tagName: 'INPUT', type: 'range' }, 'left'), true);
  assert.equal(isEditing({ tagName: 'INPUT', type: 'range' }, 'down'), false);
  assert.equal(isEditing({ tagName: 'INPUT', type: 'checkbox' }, 'left'), false);
});

test('Left in the settings pane tries a control beside it before the rail', () => {
  const src = readFileSync(new URL('../public/js/tv.js', import.meta.url), 'utf8');
  const rule = src.slice(src.indexOf("inSections && dir === 'left'"));
  const pane = rule.indexOf('geometricNearest(current, dir, pane, true)');
  const rail = rule.indexOf('.drawer__rail .chip--row.is-active');
  // Both must be there: a removed pane step would otherwise read as -1 and still come first.
  assert.ok(pane >= 0 && rail >= 0, 'both steps of the rule are present');
  assert.ok(pane < rail);
});

test('the page waits longer than the slowest import', () => {
  const kt = readFileSync(new URL('../android/app/src/main/java/dev/corebuilds/line/Importer.kt', import.meta.url), 'utf8');
  const js = readFileSync(new URL('../public/js/data/native-import.js', import.meta.url), 'utf8');
  const min = (re, text) => Number(text.match(re)[1]);
  const download = min(/DEADLINE_MS = (\d+) \* 60_000L/, kt);
  const budget = min(/GUIDE_BUDGET_MS = (\d+) \* 60_000L/, kt);
  const wait = min(/MAX_WAIT_MS = (\d+) \* 60_000/, js);
  assert.ok(download >= 30, `a download gets ${download} min`);
  assert.ok(wait > budget + download, `page waits ${wait} min for ${budget} + ${download}`);
  // A download that is still moving is never cut off by the page: it gives up only on a stall
  // longer than the native read timeout, which ends a quiet server first and says why.
  const readTimeout = Number(kt.match(/READ_TIMEOUT_MS = ([\d_]+)/)[1].replace(/_/g, ''));
  const idle = Number(js.match(/IDLE_MS = ([\d_]+)/)[1].replace(/_/g, ''));
  assert.ok(idle > readTimeout, `page idles out at ${idle} ms, native at ${readTimeout} ms`);
  assert.ok(/s\.bytes !== bytes/.test(js), 'the idle clock restarts whenever the byte count moves');
});
