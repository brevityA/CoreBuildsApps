import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { speedWord } from '../lib/speed-word.mjs';

const read = (f) => readFileSync(new URL(`../public/${f}`, import.meta.url), 'utf8');

test('the whole speed range has a word, slowest to fastest', () => {
  const words = [];
  for (let v = 20; v <= 120; v += 1) if (words.at(-1) !== speedWord(v)) words.push(speedWord(v));
  assert.deepEqual(words, ['Slow', 'Normal', 'Fast', 'Very fast']);
  assert.equal(speedWord(52), 'Normal', 'the default');
});

test('settings show no pixels per second, and say ticker, never crawl', () => {
  assert.ok(!/px\/s/.test(read('js/ui/settings.js') + read('index.html')));
  const drawer = read('index.html').split('id="drawer"')[1].split('</aside>')[0].replace(/<!--[\s\S]*?-->/g, '');
  assert.ok(!/crawl|slate/i.test(drawer));
  // A hint is read from a sofa: two or three lines, not a manual.
  for (const [, text] of drawer.matchAll(/<p class="hint[^>]*>([\s\S]*?)<\/p>/g)) {
    assert.ok(text.replace(/<[^>]+>|&\w+;/g, '').length <= 190, text);
  }
});

test('redrawing a settings list keeps the remote on the same control', () => {
  const src = read('js/ui/settings.js');
  assert.equal(src.match(/keepFocus\(host, \(\) =>/g)?.length, 2, 'leagues and feeds');
});
