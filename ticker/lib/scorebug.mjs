/**
 * The scoreboard bug: one game at a time, pinned to the top of the screen,
 * over whatever app the viewer is watching.
 *
 * It is the VPN dot's pattern (`lib/vpn.mjs`, `VpnDotWindow.kt`) applied to a
 * score: its own small always-on-top window, anchored to an edge, non-focusable
 * and touch-through, so the remote behaves as if it were not there; its own
 * switch and shape; and a payload the native side persists. What it is not is
 * the crawl — the crawl is a full-width strip of every item, the bug is a
 * broadcast-style score box of the game that matters right now.
 *
 * Everything here is pure so Node can execute it: which games the bug cycles
 * through, what it says about each one, and the config the native window is
 * built from. The page (`public/js/scorebug.js`) only fetches and paints.
 */

import { escapeHtml, teamMark } from './logos.mjs';
import { heroCandidates } from './hero.mjs';
import { matchesFavorite } from './favorites.mjs';

/** Top edge only: the bottom of a TV picture is where captions and the player's own controls live. */
export const SCOREBUG_POSITIONS = ['top_center', 'top_left', 'top_right'];

/** Opacity of the whole bug, percent. It carries its own dark plate, so the floor is higher than the dot's. */
export const SCOREBUG_OPACITY = Object.freeze({ min: 40, max: 100, default: 92 });

/** How long one game holds the bug before the next live game takes it. */
export const SCOREBUG_ROTATE_MS = 10000;

function clampInt(value, min, max, fallback) {
  const n = Number(value);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, Math.round(n)));
}

/**
 * The payload the native window is built from, with the panel's calibrated
 * overscan folded into its margin — the same seam as `vpnDotConfig`, for the
 * same reason: a bug in the 3% a set crops is a bug nobody sees.
 */
export function scoreBugConfig(prefs, { overscanPx = 0, devicePixelRatio = 1 } = {}) {
  const dpr = Number(devicePixelRatio);
  const scale = Number.isFinite(dpr) && dpr > 0 ? dpr : 1;
  const overscan = Number.isFinite(Number(overscanPx)) ? Number(overscanPx) : 0;
  return {
    position: SCOREBUG_POSITIONS.includes(prefs?.scoreBugPosition) ? prefs.scoreBugPosition : 'top_center',
    opacity: clampInt(prefs?.scoreBugOpacity, SCOREBUG_OPACITY.min, SCOREBUG_OPACITY.max, SCOREBUG_OPACITY.default),
    marginDp: Math.min(200, Math.max(16, Math.round(overscan / scale) + 16)),
  };
}

/**
 * The games the bug cycles through, in order. Live games only (1.5.1): the
 * bug is a score, and a box that says "Next · 7:00 PM" over a film is the
 * thing people turn off. An empty list hides the window.
 *
 * When any of the viewer's teams is live the queue is just those games, so
 * their team stays on screen for as long as it plays; otherwise every live
 * game, scoreboard games before feed items that merely say "LIVE" (the
 * hero's rule).
 */
export function scoreBugQueue(events, { favorites = '' } = {}) {
  const live = heroCandidates(Array.isArray(events) ? events : []);
  const mine = live.filter((e) => matchesFavorite(e, favorites));
  return mine.length ? mine : live;
}

/**
 * Should the app put the bug up by itself as it opens?
 *
 * The bug is on by default, but "on" is a setting, not a permission: showing
 * over other apps needs the viewer's own "Display over other apps" grant, and
 * Fire TV refuses overlays outright. So it starts only when every one of these
 * holds, and never opens the permission screen on its own — a settings page
 * thrown up at every launch is how an app gets uninstalled. Without the grant
 * the drawer's switch is where the viewer asks for it.
 */
export function shouldAutoStartScoreBug({ enabled, native, platform, canDraw, active } = {}) {
  return enabled === true
    && native === true
    && platform === 'supported'
    && canDraw === true
    && active !== true;
}

/** The game on the bug at `index`, wrapping; null when the queue is empty. */
export function scoreBugAt(queue, index) {
  if (!queue?.length) return null;
  const i = ((Number(index) || 0) % queue.length + queue.length) % queue.length;
  return queue[i];
}

/** The clock slot: the game clock, or LIVE when the feed gives none. */
export function scoreBugStatus(ev) {
  if (!ev) return '';
  return String(ev.detail || 'LIVE');
}

/**
 * The bug's markup: a compact pill. The broadcast line on top — away mark,
 * abbreviation and score, a dash, then the home side mirrored — and a slim
 * rail under it with LIVE, the clock and the league. No channel and no
 * "1/3": at 320 dp both crowded the score, which is the point of the bug.
 * Every remote value is escaped; the marks come from `teamMark`, which
 * escapes its own and never emits an inline handler (the CSP forbids them).
 */
export function scoreBugHtml(ev) {
  if (!ev) return '';
  const side = (team, home) => `
    <div class="sb__team${home ? ' sb__team--home' : ''}">
      <span class="sb__mark">${teamMark(team)}</span>
      <span class="sb__abbr">${escapeHtml(team?.abbr || team?.name || '')}</span>
      <span class="sb__score">${escapeHtml(String(team?.score ?? 0))}</span>
    </div>`;
  return `
    <div class="sb is-live">
      <div class="sb__line">
        ${side(ev.away, false)}
        <span class="sb__sep">&ndash;</span>
        ${side(ev.home, true)}
      </div>
      <div class="sb__rail">
        <span class="sb__live">LIVE</span>
        <span class="sb__status">${escapeHtml(scoreBugStatus(ev))}</span>
        <span class="sb__league">${escapeHtml(ev.league || ev.feed || '')}</span>
      </div>
    </div>`;
}
