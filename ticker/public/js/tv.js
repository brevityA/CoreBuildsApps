export function initTvNav(root) {
  const onKey = (event) => {
    const map0 = { ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right' };
    if (isEditing(event.target, map0[event.key])) return;
    const map = {
      ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right',
      Enter: 'ok', Escape: 'back',
    };
    const dir = map[event.key];
    if (!dir) return;
    if (dir === 'ok') {
      const el = document.activeElement;
      if (el && el.classList.contains('focusable')) {
        event.preventDefault();
        el.click();
      }
      return;
    }
    if (dir === 'back') {
      if (closeTopLayer()) event.preventDefault();
      return;
    }
    const next = nearest(document.activeElement, dir);
    if (next) {
      event.preventDefault();
      noteRowFocus(next);
      next.focus({ preventScroll: true });
      // Keep the focused item fully visible: Home's rows (the row, then the
      // card within it), and the drawer sections.
      reveal(next, event.repeat);
    }
  };
  const onFocusIn = (event) => noteRowFocus(event.target);
  window.addEventListener('keydown', onKey);
  document.addEventListener('focusin', onFocusIn);
  root.addEventListener('click', (event) => {
    const el = event.target.closest('.focusable');
    if (el) el.focus();
  });
  // First focus is Home's: the featured game's Watch, else the first card.
  // Before the first slate paints there is neither, and the board puts focus
  // there itself once it renders (ui/board.js focusHome) — never on the rail
  // or a text field, which would raise the on-screen keyboard.
  if (!document.activeElement || document.activeElement === document.body) {
    (root.querySelector('#hero [data-action="watch"]') || root.querySelector('#rows .focusable'))?.focus({ preventScroll: true });
  }
  return () => {
    window.removeEventListener('keydown', onKey);
    document.removeEventListener('focusin', onFocusIn);
  };
}

// Overlays in stacking order, topmost first: the same order Back closes them.
// A game opens from a search result, so Game Detail sits above the search
// page (same z-index, later in the document) and must come before it here, or
// the D-pad would be trapped in the search page under the open game.
const MODALS = ['calibrate', 'onboard', 'gameDetail', 'searchPage'];

/**
 * Back: close the topmost layer — calibration, setup, a game, search, then
 * the settings drawer (the order of MODALS, topmost first). False when nothing was open, so the caller (the
 * Escape key here, Android's Back in MainActivity) knows to leave the app.
 */
export function closeTopLayer() {
  const layers = [
    ['calibrate', '[data-action="calibrate-done"]'],
    ['onboard', '[data-action="onboard-skip"]'],
    ['gameDetail', '[data-action="detail-close"]'],
    ['searchPage', '[data-action="search-close"]'],
    ['drawer', '[data-action="close-settings"]'],
  ];
  for (const [id, selector] of layers) {
    const layer = document.getElementById(id);
    if (layer && !layer.hidden) {
      layer.querySelector(selector)?.click();
      return true;
    }
  }
  return false;
}

/**
 * Scroll [el] into view the way a launcher does: its whole row first (title
 * included), then the card within the row's own sideways scroll.
 */
function reveal(el, held = false) {
  try {
    const row = el.closest('.row, #hero');
    if (!row) { revealInPane(el); return; }
    // The row goes to the top, title first, so the one above is never left cut
    // in half. The first row stays under the featured game when both fit.
    // A held key jumps: a glide per press would trail behind it.
    const top = row.id === 'hero' || row.matches(':first-child');
    row.scrollIntoView({ block: top ? 'nearest' : 'start', behavior: held || lessMotion() ? 'auto' : 'smooth' });
    // By hand: scrollIntoView on the card would cancel the glide above.
    const track = el.closest('.row__track');
    if (track) {
      const t = track.getBoundingClientRect();
      const r = el.getBoundingClientRect();
      const pad = parseFloat(getComputedStyle(track).paddingLeft) || 0;
      if (r.left < t.left + pad) track.scrollLeft -= t.left + pad - r.left;
      else if (r.right > t.right - pad) track.scrollLeft += r.right - t.right + pad;
    }
  } catch { /* older WebView */ }
}

const lessMotion = () => matchMedia('(prefers-reduced-motion: reduce)').matches;

/**
 * A control in a scrolling pane (setup, Settings, search). One that shows with
 * the pane at its top takes it there, so the heading above the first controls
 * comes back: no control sits on a heading, and no key press reached it.
 */
function revealInPane(el) {
  const pane = el.closest('.onboard__body, .drawer__sections');
  if (pane) {
    const r = el.getBoundingClientRect();
    const p = pane.getBoundingClientRect();
    if (r.bottom - p.top + pane.scrollTop <= pane.clientHeight - 8) { pane.scrollTop = 0; return; }
  }
  el.scrollIntoView({ block: 'nearest', inline: 'nearest' });
}

const lastInRow = new WeakMap();

/** Remember each row's focused card (called on every focus change). */
export function noteRowFocus(el) {
  const row = el?.closest?.('#rows .row');
  if (row) lastInRow.set(row, el);
}

/**
 * The card to land on in the row above or below [current]: the one this row
 * had last while it is still in view, else the visible card nearest
 * [current] left to right. From the featured strip Down enters the first
 * row; Up from the first row leaves the rows (null: the geometric search
 * takes it to the strip or the top bar).
 */
function adjacentRow(current, dir, nodes) {
  const rows = [...document.querySelectorAll('#rows .row')].filter((r) => r.getClientRects().length);
  if (!rows.length) return null;
  const here = current.closest('.row');
  let target;
  if (here) target = rows[rows.indexOf(here) + (dir === 'down' ? 1 : -1)];
  else if (current.closest('#hero') && dir === 'down') target = rows[0];
  if (!target) return null;
  const cards = nodes.filter((el) => target.contains(el));
  if (!cards.length) return null;
  // Back to the card this row had last, as a launcher does, while it is
  // still on screen.
  const last = lastInRow.get(target);
  if (last && cards.includes(last)) return last;
  // From the featured strip, its first card: Watch sits at the far right, and
  // the card under it is the fourth.
  if (!here) return cards[0];
  const x = box(current).cx;
  return cards.reduce((best, el) => (Math.abs(box(el).cx - x) < Math.abs(box(best).cx - x) ? el : best));
}

/**
 * A card in a sideways row counts only while most of it is inside the row's
 * box: Up and Down land on a card the viewer can see, never on one scrolled
 * off the side, which would make the row jump.
 */
function inRowView(el, current) {
  const track = el.closest('.row__track');
  if (!track || track.contains(current)) return true;
  const t = track.getBoundingClientRect();
  const r = el.getBoundingClientRect();
  const overlap = Math.min(t.right, r.right) - Math.max(t.left, r.left);
  return overlap >= r.width * 0.5;
}

function topModal() {
  for (const id of MODALS) {
    const layer = document.getElementById(id);
    if (layer && !layer.hidden) return layer;
  }
  return null;
}

function nearest(current, dir) {
  const drawerOpen = drawerShown();
  // While an overlay is up, the D-pad stays inside it. Onboarding and
  // calibration had no such rule, so Down from a team chip walked onto a game
  // card hidden behind the dialog, on the very first screen a viewer sees.
  const modal = topModal();
  let nodes = [...document.querySelectorAll('.focusable')].filter((el) => {
    if (!visible(el)) return false;
    if (modal) return modal.contains(el);
    if (drawerOpen && !el.closest('#drawer')) return false;
    return true;
  });
  if (!nodes.length) return null;
  if (!current || !nodes.includes(current)) return nodes[0];

  // Down from the search field: the first result, not whichever one happens
  // to sit under the middle of a wide field.
  if (current.id === 'search' && dir === 'down') {
    const first = document.querySelector('#searchResults .focusable');
    if (first) return first;
  }

  // A card scrolled off the side of its row is never a target: from the rail
  // it would sit "to the left" of the rail, under it.
  nodes = nodes.filter((el) => inRowView(el, current));

  // Home's rows: Left and Right stay in the row. At the row's end Right
  // stays put, and Left from the first card goes on to the menu rail.
  const track = current.closest('.row__track');
  if (track && (dir === 'left' || dir === 'right')) {
    const beside = geometricNearest(current, dir, nodes.filter((el) => track.contains(el)), true);
    if (beside) return beside;
    if (dir === 'right') return null;
  }
  if (dir === 'up' || dir === 'down') {
    // Up and Down go to the next row, always: a short row (one game starting
    // soon, at the left) is never skipped for a longer one further away that
    // happens to sit under the current card.
    const step = adjacentRow(current, dir, nodes);
    if (step) return step;
    // Up from the top of Home stays there. The menu is to the left, and Up
    // used to land on its Search button.
    if (dir === 'up' && current.closest('#stageBody')) nodes = nodes.filter((el) => el.closest('#stageBody'));
  }

  const inRail = current.closest('.drawer__rail');
  const inSections = current.closest('.drawer__sections');

  if (drawerOpen && inRail && dir === 'right') {
    const active = document.querySelector('.drawer__section.is-active .focusable');
    if (active && visible(active)) return active;
  }
  // Left in the sections pane goes to a control on its left first (a field
  // beside its button); only from the pane's left edge does it go to the rail.
  // Going straight to the rail left the guide link field unreachable.
  if (drawerOpen && inSections && dir === 'left') {
    const pane = nodes.filter((el) => el.closest('.drawer__sections'));
    const beside = geometricNearest(current, dir, pane, true);
    if (beside) return beside;
    const active = document.querySelector('.drawer__rail .chip--row.is-active');
    if (active && visible(active)) return active;
  }

  const candidates = drawerOpen && (dir === 'up' || dir === 'down')
    ? nodes.filter((el) => {
        if (inRail) return el.closest('.drawer__rail');
        if (inSections) return el.closest('.drawer__sections');
        return true;
      })
    : nodes;

  // Try to find a target within the current zone first
  const inZone = candidates.length ? geometricNearest(current, dir, candidates) : null;
  // Zone-edge fallback: when nothing lies in the pressed direction inside the
  // current zone (e.g. Up from the top of the sections pane), fall back to the
  // full drawer set so focus is never trapped and the header close button
  // stays reachable by D-pad.
  return inZone ?? geometricNearest(current, dir, nodes);
}

/** [alignedOnly]: only a node in line with [current] (Left from a button to its own field). */
function geometricNearest(current, dir, nodes, alignedOnly = false) {
  const a = box(current);
  const horiz = dir === 'left' || dir === 'right';
  const sign = dir === 'left' || dir === 'up' ? -1 : 1;

  let best = null;
  let bestScore = Infinity;
  for (const node of nodes) {
    if (node === current) continue;
    const b = box(node);
    const along = (horiz ? b.cx - a.cx : b.cy - a.cy) * sign;
    if (along <= 4) continue;

    const cross = horiz ? Math.abs(b.cy - a.cy) : Math.abs(b.cx - a.cx);
    const overlap = horiz
      ? Math.min(a.y2, b.y2) - Math.max(a.y1, b.y1)
      : Math.min(a.x2, b.x2) - Math.max(a.x1, b.x1);
    const minSpan = Math.min(horiz ? a.h : a.w, horiz ? b.h : b.w);
    const aligned = overlap > minSpan * 0.35;
    if (alignedOnly && !aligned) continue;

    const score = aligned ? along + cross * 0.5 : along + cross * 2.4 + 1000;
    if (score < bestScore) {
      bestScore = score;
      best = node;
    }
  }
  return best;
}

function box(el) {
  const r = el.getBoundingClientRect();
  return {
    cx: r.left + r.width / 2, cy: r.top + r.height / 2,
    x1: r.left, x2: r.right, y1: r.top, y2: r.bottom,
    w: r.width, h: r.height,
  };
}

function visible(el) {
  if (el.disabled) return false;
  if (el.closest('[hidden]')) return false;
  const r = el.getBoundingClientRect();
  return r.width > 0 && r.height > 0;
}

function drawerShown() {
  const drawer = document.getElementById('drawer');
  return Boolean(drawer && !drawer.hidden);
}

/**
 * Is the focused control consuming this key itself?
 *
 * A range input is the interesting case (AUDIT D7): exempting it entirely
 * meant the D-pad moved focus instead of the value, so the speed slider could
 * not be operated from a remote at all. Exempting it for every key is also
 * wrong, because a range only handles horizontal arrows — vertical arrows
 * would strand the cursor on it. So: horizontal arrows drive the slider,
 * vertical arrows navigate.
 */
export function isEditing(el, dir) {
  if (!el || el === document.body) return false;
  const tag = (el.tagName || '').toLowerCase();
  if (tag === 'textarea' || tag === 'select') return true;
  if (tag === 'input') {
    const type = (el.type || 'text').toLowerCase();
    if (type === 'range') return dir === 'left' || dir === 'right';
    if (['button', 'submit', 'checkbox', 'radio'].includes(type)) return false;
    // A one-line field has no use for Up and Down: they leave it, or a remote
    // could never get out of the playlist field to the guide field below.
    if (dir === 'up' || dir === 'down') return false;
    // Left and Right move the cursor, and leave the field from its ends.
    return !caretAtEdge(el, dir);
  }
  return Boolean(el.isContentEditable);
}

/** The cursor is at the start (Left) or end (Right) of the field, with nothing selected. */
function caretAtEdge(el, dir) {
  let start;
  let end;
  try { start = el.selectionStart; end = el.selectionEnd; } catch { return true; }
  // Fields without a cursor API (email, number): treat as at the edge.
  if (start == null || end == null) return true;
  if (start !== end) return false;
  return dir === 'left' ? start === 0 : end === el.value.length;
}
