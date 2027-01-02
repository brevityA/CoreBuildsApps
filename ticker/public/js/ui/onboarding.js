/**
 * First run.
 *
 * Two questions, both skippable: which leagues do you watch, then which of
 * their teams do you follow. 1.5.1 asks for leagues first because the teams
 * step can only offer teams from leagues that are on, and it drops the RSS
 * step: a feed is an advanced source, and Settings › Sources is where it
 * lives. Skip is a first-class button, not a buried one, because an
 * onboarding flow that has to be completed before the product works is a
 * product that does not work yet.
 */

import { LEAGUES } from '/lib/scoreboard.mjs';
import { store, persist } from '../core/store.js';
import { emit, on } from '../core/bus.js';
import { $, $$, esc, setHidden, restoreFocus } from '../core/dom.js';
import { favSet } from '../core/format.js';
import { teamListFromEvents, refresh } from '../data/slate.js';

let step = 0;
let returnFocus = null;
/** The leagues as they were when the leagues step opened: Next refetches only on a change. */
let leaguesAtStart = '';
const STEPS = 2;

export function maybeShowOnboarding() {
  if (store.state.onboarded) return;
  // Someone upgrading has already added feeds or starred teams — they do not
  // need to be walked through a product they are already using. Onboarding is
  // for a fresh install, so the test is "has this person configured anything
  // yet", not merely "have they dismissed this before".
  if (store.state.feeds.length > 0 || String(store.state.favorites || '').trim()) {
    store.state.onboarded = true;
    persist();
    return;
  }
  step = 0;
  leaguesAtStart = store.state.leagues.join(',');
  returnFocus = document.activeElement;
  render();
  setHidden('onboard', false);
  focusFirst();
}

export function isOnboarding() {
  return !$('onboard')?.hidden;
}

export function nextStep() {
  if (step === 0 && store.state.leagues.join(',') !== leaguesAtStart) {
    // The teams step lists teams from the slate, so fetch the leagues just
    // switched on; the step repaints when the slate lands (below).
    refresh();
  }
  step += 1;
  if (step >= STEPS) return finish();
  render();
  focusFirst();
}

/** The step's first control, with its question in view: a plain focus() scrolled the heading away. */
function focusFirst() {
  const body = $('onboardBody');
  if (body) body.scrollTop = 0;
  $('onboard')?.querySelector('.focusable')?.focus({ preventScroll: true });
}

export function finish() {
  // Skipped (or Back) on the leagues step after changing them: fetch them now
  // rather than leave Home on the old leagues until the next refresh.
  if (step === 0 && store.state.leagues.join(',') !== leaguesAtStart) refresh();
  store.state.onboarded = true;
  persist();
  setHidden('onboard', true);
  emit('state');
  restoreFocus(returnFocus);
  returnFocus = null;
}

// A slate that lands while the teams step is open fills it in, keeping focus
// on the chip the viewer was on (or the first one, if they were on nothing).
on('slate', () => {
  if (!isOnboarding() || step !== 1) return;
  const focused = document.activeElement?.dataset?.abbr;
  render();
  const chips = $$('#onboardBody [data-abbr]');
  const again = focused ? chips.find((c) => c.dataset.abbr === focused) : null;
  if (again) again.focus();
  else if (!$('onboard')?.contains(document.activeElement)) focusFirst();
});

function render() {
  $$('#onboardStep .onboard__dot').forEach((dot, i) => {
    dot.classList.toggle('is-on', i === step);
  });
  $('onboardBody').innerHTML = step === 0 ? leaguesStep() : teamsStep();
  $('onboardNext').textContent = step === STEPS - 1 ? 'Start watching' : 'Next';

  $('onboardBody').querySelectorAll('[data-league-id]').forEach((chip) => {
    chip.addEventListener('click', () => {
      toggleLeague(chip.dataset.leagueId);
      render();
      $$('#onboardBody [data-league-id]').find((c) => c.dataset.leagueId === chip.dataset.leagueId)?.focus();
    });
  });
  $('onboardBody').querySelectorAll('[data-abbr]').forEach((chip) => {
    chip.addEventListener('click', () => {
      toggleTeam(chip.dataset.abbr);
      render();
      $$('#onboardBody [data-abbr]').find((c) => c.dataset.abbr === chip.dataset.abbr)?.focus();
    });
  });
}

function leaguesStep() {
  const enabled = new Set(store.state.leagues);
  const chips = Object.keys(LEAGUES).map((id) => {
    const league = LEAGUES[id];
    const pressed = enabled.has(id);
    return `
        <button class="chip focusable" data-league-id="${esc(id)}" aria-pressed="${pressed}">
          ${pressed ? '✓' : '+'} ${esc(league.label)}
        </button>`;
  }).join('');
  return `
    <div class="kicker">Step 1 of 2</div>
    <h2 class="onboard__title">Which leagues do you watch?</h2>
    <p class="hint">Each one gets its own row on Home. You can change them any time in Settings.</p>
    <div class="chip-grid">${chips}</div>`;
}

function teamsStep() {
  const set = favSet(store.state);
  // Every team on the slate, grouped by league. This was the first 24
  // alphabetically, which on a live slate of ~100 teams stopped at DEN: a
  // Leafs or Yankees fan could not pick their own team. The body scrolls now,
  // and a league heading is how a viewer finds their sport without reading
  // every chip.
  const byLeague = new Map();
  for (const t of teamListFromEvents()) {
    const key = t.league || 'Other';
    if (!byLeague.has(key)) byLeague.set(key, []);
    byLeague.get(key).push(t);
  }
  const chip = (t) => `
        <button class="chip focusable" data-abbr="${esc(t.abbr)}" aria-pressed="${set.has(t.abbr)}" title="${esc(t.name)}">
          ${set.has(t.abbr) ? '★' : '☆'} ${esc(t.abbr)}
        </button>`;
  // Leagues in the viewer's own order (Settings › Teams & leagues), feeds last.
  const order = store.state.leagues.map((id) => String(LEAGUES[id]?.label || id).toUpperCase());
  const rank = (l) => (order.indexOf(String(l).toUpperCase()) + 1 || order.length + 1);
  const groups = [...byLeague].sort((a, b) => rank(a[0]) - rank(b[0])).map(([league, teams]) => `
    <div class="kicker onboard__league">${esc(league)}</div>
    <div class="chip-grid">${teams.map(chip).join('')}</div>`).join('');
  const empty = store.state.leagues.length
    ? 'Teams appear here as the scoreboards load. Only teams with a game in the slate are listed; pick more later in Settings › Teams &amp; leagues.'
    : 'No leagues are on. Go back a step, or pick teams later in Settings › Teams &amp; leagues.';
  return `
    <div class="kicker">Step 2 of 2</div>
    <h2 class="onboard__title">Which teams do you follow?</h2>
    <p class="hint">They get their own row on Home, come first on the ticker, and tell you when the score changes.</p>
    ${groups || `<p class="hint" role="status">${empty}</p>`}`;
}

function toggleLeague(id) {
  if (!LEAGUES[id]) return;
  store.state.leagues = store.state.leagues.includes(id)
    ? store.state.leagues.filter((x) => x !== id)
    : [...store.state.leagues, id];
  persist();
  emit('state');
}

function toggleTeam(abbr) {
  const key = String(abbr).toUpperCase();
  const list = String(store.state.favorites || '')
    .split(/[,\s]+/).map((s) => s.trim().toUpperCase()).filter(Boolean);
  const i = list.indexOf(key);
  if (i >= 0) list.splice(i, 1); else list.push(key);
  store.state.favorites = list.join(', ');
  persist();
  const input = $('favorites');
  if (input) input.value = store.state.favorites;
  emit('state');
}
