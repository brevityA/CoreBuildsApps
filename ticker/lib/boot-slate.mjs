/**
 * Real games only: what Home may show before today's scores have loaded, and
 * when they cannot be loaded.
 *
 * It used to be the demo slate: made-up games with made-up scores, on screen
 * for a second or two at every start and indistinguishable from real ones.
 * Now it is the last real slate, or nothing (the UI then says it is loading).
 *
 * Two limits keep an old slate honest. Past `MAX_AGE` it is yesterday's board.
 * Past `LIVE_AGE` a game it calls live may have moved on or ended, so those
 * games are left out until the refresh brings them back.
 */

const MINUTE = 60_000;
export const MAX_AGE = 12 * 60 * MINUTE;
export const LIVE_AGE = 30 * MINUTE;

/** A made-up game: the demo slate's, or the sample feed older versions switched on. */
const isMadeUp = (ev) => String(ev.id).startsWith('demo-') || (ev.source === 'rss' && ev.feed === 'Sample');

/** @param {{at?: number, payload?: {demo?: boolean, events?: object[]}}|null} cached */
export function bootSlate(cached, now = Date.now()) {
  const payload = cached?.payload;
  if (!payload || payload.demo || !Array.isArray(payload.events)) return [];
  const age = now - Number(cached.at || 0);
  // A negative age is a clock that was wrong when one of the two was written.
  if (!(age >= 0 && age <= MAX_AGE)) return [];
  const events = payload.events.filter((ev) => ev && !isMadeUp(ev));
  return age <= LIVE_AGE ? events : events.filter((ev) => ev.status !== 'live');
}

/**
 * A refresh with the made-up games taken out. The TV app shows no demo slate:
 * `offline` says whether the scoreboards could not be reached (say so) or
 * answered with nothing on (say that instead).
 */
export function realSlate(data) {
  const events = (data?.events || []).filter((ev) => ev && !isMadeUp(ev));
  const reached = (data?.sources || []).some((s) => s?.ok) || (data?.feeds || []).some((f) => f?.ok);
  const asked = (data?.sources || []).length + (data?.feeds || []).length > 0;
  return { events, offline: !events.length && asked && !reached };
}
