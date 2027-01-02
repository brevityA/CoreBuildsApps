/**
 * Home: the featured game, then rows the way a TV launcher lays them out.
 *
 * The rows themselves are decided in `lib/home-rows.mjs` (tested); this module
 * only paints them. Each row's cards are updated by key (lib/reconcile.mjs):
 * a card whose markup is unchanged keeps its node, so the 60 s refresh only
 * rebuilds the cards that moved. A card may sit in two rows (live in "Live
 * now" and in its league), so focus is remembered by row *and* event id and
 * put back after every render; if the focused card left the screen, focus
 * goes to the featured game's Watch, then the first card, rather than to
 * <body>, where a remote shows nothing at all.
 */

import { store } from '../core/store.js';
import { emit } from '../core/bus.js';
import { $, esc, cssEscape, setHidden, setText } from '../core/dom.js';
import { accentStyle, statusOf, cardFavTeams, favSet } from '../core/format.js';
import { startLabel } from '/lib/start-label.mjs';
import { LEAGUES } from '/lib/scoreboard.mjs';
import { buildRows, pickFeatured } from '/lib/home-rows.mjs';
import { gameTeams, heroMatch } from '/lib/team-rows.mjs';
import { reconcile } from '/lib/reconcile.mjs';

export function captureFocus() {
  const el = document.activeElement;
  if (!el || !el.classList || !el.classList.contains('focusable')) return null;
  const card = el.closest('[data-id]');
  if (card?.dataset?.id && el.closest('#hero, #rows')) {
    return {
      eventId: card.dataset.id,
      row: el.closest('[data-row]')?.dataset.row || '',
      hero: Boolean(el.closest('#hero')),
      action: el.dataset.action || '',
    };
  }
  // The empty state's button goes away with the empty state.
  if (el.closest('#empty')) return { empty: true };
  return { other: true };
}

export function restoreFocus(snap) {
  if (snap?.other) return;
  // Nothing to stand on yet. Falling through to the menu here would leave the
  // viewer there once the games arrive.
  if (store.loading && !store.events.length) return;
  if (snap?.eventId) {
    const scope = snap.hero ? $('hero') : snap.row ? $('rows')?.querySelector(`[data-row="${cssEscape(snap.row)}"]`) : null;
    const same = scope?.querySelector(`.focusable[data-id="${cssEscape(snap.eventId)}"][data-action="${cssEscape(snap.action)}"]`)
      || scope?.querySelector(`.focusable[data-id="${cssEscape(snap.eventId)}"]`)
      // A card that moved rows (upcoming → live) is followed. The featured
      // game is not: when it ends it lands in Results, far down the page, and
      // focus belongs on the strip's new game instead (focusHome below).
      || (snap.hero ? null : $('rows')?.querySelector(`.focusable[data-id="${cssEscape(snap.eventId)}"]`));
    if (same) { same.focus(); return; }
  }
  // Nothing on Home had focus (first paint), or the focused card is gone.
  if (snap || isBodyFocused()) focusHome();
}

function isBodyFocused() {
  const el = document.activeElement;
  return !el || el === document.body || el === document.documentElement;
}

/** Where a viewer lands on Home: the featured game's Watch, else the first card. */
export function focusHome() {
  if (layerOpen()) return;
  // Ticker-only mode hides Home; the rail is all there is to stand on then.
  const shown = (el) => el && el.getClientRects().length > 0;
  const target = [
    $('hero')?.querySelector('[data-action="watch"]'),
    $('rows')?.querySelector('.focusable'),
    $('empty')?.querySelector('.focusable'),
    document.querySelector('.rail .focusable'),
  ].find(shown);
  target?.focus({ preventScroll: true });
}

function layerOpen() {
  return ['drawer', 'gameDetail', 'searchPage', 'onboard', 'calibrate']
    .some((id) => { const el = $(id); return el && !el.hidden; });
}

/* The featured game holds still across refreshes (lib/home-rows.mjs). */
let featuredId = '';
let heroHtml = '';

export function renderBoard(list) {
  const snap = captureFocus();
  const favs = favSet(store.state);
  const featured = pickFeatured(list, { favs, previousId: featuredId });
  featuredId = featured ? String(featured.id) : '';
  renderHero(featured);
  renderRows(buildRows(list, {
    favs,
    featuredId,
    leagueOrder: (store.state.leagues || []).map((id) => LEAGUES[id]?.label).filter(Boolean),
  }));
  renderEmpty(list.length === 0);
  restoreFocus(snap);
}

const EMPTY = {
  loading: ['Just a moment', 'Loading today\u2019s games', 'The latest scores are on their way.'],
  offline: ['No connection', 'Can\u2019t reach the scores', 'Core Line keeps trying. Check that this TV is online.'],
  none: ['All quiet', 'No games right now', 'None of the leagues you follow has a game listed. You can pick more leagues, or add a feed, in Settings.'],
};

function renderEmpty(shown) {
  setHidden('empty', !shown);
  if (!shown) return;
  const [kicker, title, body] = store.loading ? EMPTY.loading : store.offline ? EMPTY.offline : EMPTY.none;
  setText('emptyKicker', kicker);
  setText('emptyTitle', title);
  setText('emptyBody', body);
  setHidden('emptyAction', store.loading);
}

/**
 * The featured game as one slim strip: what it is, the match line, where it
 * is on, and Watch. It does not rotate: "Live now" right under it shows every
 * other game, and a banner that swaps by itself moves every row below it.
 */
function renderHero(featured) {
  const hero = $('hero');
  if (!hero) return;
  if (!featured) {
    hero.hidden = true;
    hero.innerHTML = '';
    heroHtml = '';
    return;
  }
  const html = `
    <article class="tile hero-strip focusable" tabindex="0" data-action="game-detail" data-id="${esc(featured.id)}" style="${esc(accentStyle(featured))}">
      <div class="hero-meta">
        <span class="badge badge--live">LIVE</span>
        <span class="hero-meta__league">${esc(featured.league || '')}</span>
        <span class="hero-meta__clock">${esc(featured.detail || '')}</span>
        <span class="hero-meta__chans">${esc((featured.channels || []).slice(0, 3).join(' · '))}</span>
      </div>
      ${heroMatch(featured)}
      <button class="btn btn--slim focusable hero-strip__watch" data-action="watch" data-id="${esc(featured.id)}">&#9654; Watch</button>
    </article>`;
  // Same game, same markup: keep the nodes, so focus and the logos stay put.
  if (heroHtml !== html || !hero.firstElementChild) {
    hero.innerHTML = html;
    heroHtml = html;
  }
  hero.hidden = false;
}

/* Per row: its node and its card cache, so a refresh only rebuilds what changed. */
let rowState = new Map();
let rowsHost = null;

function cardNode(html) {
  const t = document.createElement('template');
  t.innerHTML = html.trim();
  return t.content.firstElementChild;
}

function rowNode(row) {
  const section = document.createElement('section');
  section.className = 'row';
  section.dataset.row = row.id;
  section.innerHTML = `
    <h2 class="row__title"><span class="row__name"></span><span class="row__count"></span></h2>
    <div class="row__track" role="list"></div>`;
  return section;
}

function renderRows(rows) {
  const host = $('rows');
  if (!host) return;
  if (host !== rowsHost) {
    rowState = new Map();
    rowsHost = host;
    host.textContent = '';
  }
  const next = new Map();
  let before = host.firstElementChild;
  for (const row of rows) {
    const state = rowState.get(row.id) || { node: rowNode(row), cache: new Map() };
    state.node.querySelector('.row__name').textContent = row.title;
    state.node.querySelector('.row__count').textContent = row.total > row.items.length ? `${row.items.length} of ${row.total}` : String(row.total);
    state.node.classList.toggle('row--live', row.id === 'live');
    const items = row.items.map((ev) => ({ key: String(ev.id), html: ev.away && ev.home ? gameCard(ev) : headlineCard(ev) }));
    state.cache = reconcile(state.node.querySelector('.row__track'), items, state.cache, cardNode).cache;
    // Put the row in its place without detaching it when it already is there,
    // so a focused card inside it keeps focus.
    if (state.node !== before) host.insertBefore(state.node, before);
    else before = before.nextElementSibling;
    next.set(row.id, state);
  }
  for (const [id, state] of rowState) {
    if (!next.has(id)) state.node.remove();
  }
  rowState = next;
  setHidden('rows', rows.length === 0);
}

/**
 * A game card, read the way a guide reads: when (or the live clock), the two
 * teams with their marks and score, and the channel. Watch is one OK away, in
 * Game Detail and on the featured strip; a second button on every card was a
 * second D-pad stop on every card.
 */
export function gameCard(ev) {
  const { badge, label } = statusOf(ev);
  const favs = favSet(store.state);
  const teams = cardFavTeams(ev);
  const favOn = teams.length > 0 && teams.every((t) => favs.has(t));
  // Upcoming games show their local start time; ESPN's `detail` for a game
  // that has not started is a full date sentence that no card can fit.
  const when = ev.status === 'upcoming' ? (startLabel(ev, store.state) || label) : label;
  const [net, ...more] = ev.channels || [];
  return `
    <article class="card focusable" role="listitem" tabindex="0" data-action="game-detail" data-id="${esc(ev.id)}" style="${esc(accentStyle(ev))}">
      <div class="card__top">
        <span class="badge badge--${badge}" title="${esc(label)}">${esc(when)}</span>
        <span class="league-tag">${esc(ev.league || ev.feed || 'RSS')}</span>
      </div>
      ${gameTeams(ev)}
      <div class="card__foot">
        <span class="card__net">${esc(net || 'No channel yet')}</span>
        ${more.length ? `<span class="card__more" title="${esc(more.join(', '))}" aria-label="${esc(moreChannelsLabel(more))}">+${more.length}</span>` : ''}
        <button class="fav-star ${favOn ? 'is-on' : ''}" data-action="toggle-card-fav" data-id="${esc(ev.id)}"
                aria-label="${favOn ? 'Unfavorite' : 'Favorite'} these teams" aria-pressed="${favOn}">&#9733;</button>
      </div>
    </article>`;
}

/** What "+N" says aloud: a title tooltip is not reliably read, and a TV never hovers. */
function moreChannelsLabel(more) {
  return `${more.length} more ${more.length === 1 ? 'channel' : 'channels'}: ${more.join(', ')}`;
}

export function headlineCard(ev) {
  const { badge, label } = statusOf(ev);
  return `
    <article class="card card--news focusable" role="listitem" tabindex="0" data-action="game-detail" data-id="${esc(ev.id)}" style="${esc(accentStyle(ev))}">
      <div class="card__top">
        <span class="league-tag">${esc(ev.league || ev.feed || 'RSS')}</span>
        <span class="badge badge--${badge}">${esc(label)}</span>
      </div>
      <div class="gt"><span class="who">${esc(ev.headline || ev.rawTitle || 'Listing')}</span></div>
      <div class="card__foot">
        <span class="card__net">${esc((ev.channels || [])[0] || ev.feed || 'Listing')}</span>
        ${(ev.channels || []).length > 1 ? `<span class="card__more" title="${esc(ev.channels.slice(1).join(', '))}" aria-label="${esc(moreChannelsLabel(ev.channels.slice(1)))}">+${ev.channels.length - 1}</span>` : ''}
      </div>
    </article>`;
}

export { emit };
