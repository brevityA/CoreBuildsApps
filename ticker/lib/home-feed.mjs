/**
 * Core Line's Home feed for the Core Builds Launcher.
 *
 * The Android side (HomeFeedProvider.kt) fetches the scoreboard itself, so the
 * feed is fresh even when Core Line has not been opened today. What it cannot
 * work out on its own comes from here, handed over through the bridge:
 *
 *   - the leagues and favourite teams chosen in Core Line,
 *   - the broadcaster alias table (so "ESPN 2" and "ESPN2" are one network),
 *   - which of the viewer's playlist channels carries each network.
 *
 * Only channel *names* leave the page. Stream URLs carry the provider login;
 * the feed is readable by any app on the TV, so they never go into it.
 *
 * The other half is the way back: a feed card opens Core Line with a
 * `coreline://game` link, and findLinkedGame finds that game on the slate.
 */

import { LEAGUES } from './scoreboard.mjs';
import { aliasData } from './channels.mjs';
import { buildChannelIndex, matchChannels } from './playlist.mjs';
import { sideMatchesTeam } from './guide.mjs';

export const FEED_CONFIG_VERSION = 1;
/** Networks in the table at most: a big playlist has a few hundred. */
const MAX_NETWORKS = 400;
/** A linked game this far from the slate game's start is a different game. */
const LINK_SLACK_MS = 12 * 60 * 60 * 1000;
/**
 * With a start on the link, the same game in another feed starts within this of it. A
 * doubleheader's second game starts hours after the first, so it is never taken for it.
 */
const LINK_START_MS = 2 * 60 * 60 * 1000;

/**
 * The settings the Android side needs, as a plain object for JSON.
 * @param {{leagues: string[], favorites: string, playlistChannels: object[], preferred?: object}} input
 */
export function buildFeedConfig({ leagues, favorites, playlistChannels, preferred = {} }) {
  const chosen = (leagues || [])
    .map((id) => LEAGUES[id])
    .filter((l) => l && l.espn)
    .map((l) => ({ id: l.id, label: l.label, espn: l.espn, groups: [...(l.espnGroups || [])] }));
  const favs = String(favorites || '')
    .split(/[,\s]+/)
    .map((s) => s.trim().toUpperCase())
    .filter(Boolean)
    .slice(0, 50);
  const { pairs, tiers } = aliasData();
  return {
    v: FEED_CONFIG_VERSION,
    leagues: chosen,
    favorites: favs,
    aliases: pairs,
    tiers,
    channels: networkTable(playlistChannels || [], preferred),
  };
}

/**
 * Network → the playlist channel Core Line's own matcher picks for it, by name.
 * The same choice the game detail makes for a network match, preferred
 * channels (the one the viewer last opened for that network) included.
 */
export function networkTable(channels, preferred = {}) {
  if (!channels.length) return {};
  const index = buildChannelIndex(channels);
  const out = {};
  let n = 0;
  for (const bug of index.byNetwork.keys()) {
    if (n >= MAX_NETWORKS) break;
    const [best] = matchChannels({ channels: [bug] }, channels, { index, limit: 1, preferred })
      .filter((m) => m.reason === 'network');
    if (best) { out[bug] = best.name; n++; }
  }
  return out;
}

/** A small, cheap fingerprint of what the config depends on, to skip rebuilding it when nothing changed. */
export function feedConfigKey({ leagues, favorites, playlistChannels, preferred = {} }) {
  // Every channel name: a reimport that renames one channel anywhere in the list must resend.
  const list = playlistChannels || [];
  return JSON.stringify([leagues || [], String(favorites || ''), preferred, list.map((c) => c?.name || '')]);
}

/**
 * `coreline://game?id=…&league=…&away=…&home=…&start=…` as an object, or null.
 * `start` is UTC milliseconds; the rest are as the scoreboard spells them.
 */
export function parseGameLink(text) {
  if (!text) return null;
  let url;
  try { url = new URL(String(text)); } catch { return null; }
  if (url.protocol !== 'coreline:' || (url.hostname || url.pathname.replace(/^\/+/, '')) !== 'game') return null;
  const q = url.searchParams;
  const start = Number(q.get('start'));
  const link = {
    id: (q.get('id') || '').slice(0, 64),
    league: (q.get('league') || '').slice(0, 16).toUpperCase(),
    away: (q.get('away') || '').slice(0, 64),
    home: (q.get('home') || '').slice(0, 64),
    start: Number.isFinite(start) && start > 0 ? start : 0,
  };
  return link.id || (link.away && link.home) ? link : null;
}

/**
 * The slate game a link means, or null. Its id first (the scoreboard's own,
 * so an ESPN game), then the league and both teams near the link's start: the
 * page reads NHL and MLB games from those leagues' own feeds, whose ids are
 * not ESPN's.
 */
export function findLinkedGame(events, link) {
  if (!link || !Array.isArray(events)) return null;
  if (link.id) {
    const byId = events.find((ev) => ev && String(ev.id) === link.id);
    if (byId) return byId;
  }
  if (!link.away || !link.home) return null;
  // The same teams' game nearest the link's start, within LINK_START_MS (LINK_SLACK_MS when an event has no start).
  let best = null;
  let bestGap = Infinity;
  for (const ev of events) {
    if (!ev?.away || !ev?.home) continue;
    if (link.league && String(ev.league || '').toUpperCase() !== link.league) continue;
    const start = ev.start ? Date.parse(ev.start) : NaN;
    const gap = link.start && Number.isFinite(start) ? Math.abs(start - link.start) : LINK_SLACK_MS;
    if (link.start && Number.isFinite(start) && gap > LINK_START_MS) continue;
    const straight = sideMatchesTeam(link.away, ev.away) && sideMatchesTeam(link.home, ev.home);
    const flipped = sideMatchesTeam(link.away, ev.home) && sideMatchesTeam(link.home, ev.away);
    if ((straight || flipped) && gap < bestGap) { best = ev; bestGap = gap; }
  }
  return best;
}
