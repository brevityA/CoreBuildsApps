/**
 * The top bar's live count and the favourites picker in Settings.
 *
 * (The league tabs and the My Teams chips lived here until 1.5.0; Home's rows
 * replaced both: lib/home-rows.mjs.)
 */

import { store } from '../core/store.js';
import { $, esc, setText } from '../core/dom.js';
import { favSet } from '../core/format.js';

export function renderStats() {
  const { events } = store;
  setText('statLive', events.filter((e) => e.status === 'live').length);
}

/** The favourites picker inside Settings → Ticker & display. */
export function renderTeamPicker(teams) {
  const el = $('teamPicker');
  if (!el) return;
  const set = favSet(store.state);
  el.innerHTML = teams.length
    ? teams.map((t) => `
      <button class="chip focusable" data-action="toggle-team" data-abbr="${esc(t.abbr)}" aria-pressed="${set.has(t.abbr)}" title="${esc(t.name)}">
        ${set.has(t.abbr) ? '★' : '☆'} ${esc(t.abbr)}
      </button>`).join('')
    : '<span class="hint">No teams yet — add a feed or wait for the next refresh.</span>';
}

/** Keep the just-toggled chip focused after the picker re-renders. */
export function refocusTeam(abbr) {
  const chip = $$('#teamPicker [data-abbr]').find((c) => c.dataset.abbr === abbr);
  chip?.focus();
}
