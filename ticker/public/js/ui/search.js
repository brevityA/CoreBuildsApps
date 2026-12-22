/**
 * Search, as a page of its own.
 *
 * It used to be a field in the top bar that took focus when the app opened,
 * which put the on-screen keyboard over half of Home before the viewer had
 * asked for anything. Now the rail's Search opens this page, the keyboard
 * comes up only here, and Back closes it.
 *
 * The query never filters Home: it lives in this module, and the results are
 * the whole slate matched by `lib/query.mjs`, finals included (a score you
 * missed is a reason to search).
 */

import { store } from '../core/store.js';
import { $, setText, restoreFocus, cssEscape } from '../core/dom.js';
import { matchesQuery } from '/lib/query.mjs';
import { compareEvents } from '/lib/scoreboard.mjs';
import { gameCard, headlineCard } from './board.js';

/** Enough to find a game; a list longer than this is a query to narrow. */
const MAX_RESULTS = 60;

let query = '';
let opener = null;
let debounce = null;

export function initSearch() {
  const input = $('search');
  if (!input) return;

  input.addEventListener('input', () => {
    clearTimeout(debounce);
    // Short enough to feel live, long enough not to re-render on every
    // keystroke of a D-pad keyboard.
    debounce = setTimeout(() => {
      query = input.value;
      renderResults();
    }, 120);
  });

  input.addEventListener('keydown', (event) => {
    if (event.key === 'Escape') {
      event.stopPropagation();
      event.preventDefault();
      closeSearch();
    }
  });
}

function isSearchOpen() {
  const page = $('searchPage');
  return Boolean(page && !page.hidden);
}

/** Open the page, optionally with a query already in. */
export function openSearch(initial = '') {
  const page = $('searchPage');
  const input = $('search');
  if (!page || !input) return;
  if (page.hidden) opener = document.activeElement;
  page.hidden = false;
  query = String(initial || '');
  input.value = query;
  renderResults();
  input.focus();
  input.select?.();
}

export function closeSearch() {
  const page = $('searchPage');
  if (!page || page.hidden) return;
  page.hidden = true;
  // A keystroke still waiting out the debounce must not repaint a closed page.
  clearTimeout(debounce);
  query = '';
  const input = $('search');
  if (input) input.value = '';
  const host = $('searchResults');
  if (host) host.textContent = '';
  restoreFocus(opener);
  opener = null;
}

/** Repaint the results while the page is open (a refresh landed). */
export function refreshSearch() {
  if (isSearchOpen()) renderResults();
}

function renderResults() {
  const host = $('searchResults');
  if (!host) return;
  const q = query.trim();
  if (!q) {
    host.textContent = '';
    setText('searchHint', 'Type a team, a league or a channel.');
    return;
  }
  const found = store.events.filter((ev) => matchesQuery(ev, q)).sort(compareEvents);
  const shown = found.slice(0, MAX_RESULTS);
  setText('searchHint', found.length
    ? `${found.length} ${found.length === 1 ? 'match' : 'matches'}${found.length > shown.length ? `, first ${shown.length} shown` : ''}`
    : `Nothing matches “${q}”. Try a team abbreviation, a channel or a shorter word.`);
  // A refresh repaints the results under a viewer who may be on one of them:
  // put focus back on the same game, else the field, never on <body>, where
  // a remote shows nothing.
  const focusedId = host.contains(document.activeElement) ? document.activeElement.closest('[data-id]')?.dataset.id : null;
  host.innerHTML = shown.map((ev) => (ev.away && ev.home ? gameCard(ev) : headlineCard(ev))).join('');
  if (focusedId != null) {
    (host.querySelector(`.focusable[data-id="${cssEscape(focusedId)}"]`) || $('search'))?.focus({ preventScroll: true });
  }
}
