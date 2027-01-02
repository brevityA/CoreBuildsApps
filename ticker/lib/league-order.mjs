/**
 * The order Settings lists the leagues in: the viewer's own, then the ones
 * that are off.
 *
 * `shown` is the order already on screen. Passing it keeps every row where it
 * is while leagues are ticked and unticked; only the ones that are on swap
 * places among themselves, which is what moving one means. Without it (the
 * page just opened) the leagues that are on come first.
 */
export function leagueRows(all, on, shown = null) {
  const active = on.filter((id) => all.includes(id));
  if (!shown) return [...active, ...all.filter((id) => !active.includes(id))];
  const next = [...active];
  return shown.map((id) => (active.includes(id) ? next.shift() : id));
}

/** Tick or untick one league, keeping the saved order the one on screen. */
export function toggleLeague(shown, on, id, checked) {
  return shown.filter((x) => (x === id ? checked : on.includes(x)));
}
