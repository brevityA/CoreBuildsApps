// Core Line's Home feed for the Core Builds Launcher: the settings handed to
// the Android side, the coreline://game link, and the fixtures the Android
// side and the launcher read too (so their copies cannot drift unnoticed).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  buildFeedConfig, networkTable, feedConfigKey, parseGameLink, findLinkedGame, FEED_CONFIG_VERSION,
} from '../lib/home-feed.mjs';
import { eventsFromEspn } from '../lib/scoreboard.mjs';
import { build as channelNames } from './fixtures/channel-names.mjs';
import { build as feedDefaults } from './fixtures/home-feed-defaults.mjs';

const json = (name) => JSON.parse(readFileSync(new URL(`./fixtures/${name}`, import.meta.url), 'utf8'));

const PLAYLIST = [
  { name: 'CA| TSN 4 FHD', url: 'http://prov.example/live/user/pass/1', group: 'Canada' },
  { name: 'TSN4', url: 'http://prov.example/live/user/pass/2', group: 'Canada' },
  { name: 'US: ESPN2 HD', url: 'http://prov.example/live/user/pass/3', group: 'US' },
  { name: 'Toronto Maple Leafs Live', url: 'http://prov.example/live/user/pass/4', group: 'NHL' },
];

test('the config carries the chosen leagues with their ESPN paths, in order', () => {
  const c = buildFeedConfig({ leagues: ['nhl', 'ncaaf', 'not-a-league'], favorites: 'tor, MTL  bos', playlistChannels: [] });
  assert.equal(c.v, FEED_CONFIG_VERSION);
  assert.deepEqual(c.leagues, [
    { id: 'nhl', label: 'NHL', espn: 'hockey/nhl', groups: [] },
    { id: 'ncaaf', label: 'NCAAF', espn: 'football/college-football', groups: ['80', '81'] },
  ]);
  assert.deepEqual(c.favorites, ['TOR', 'MTL', 'BOS']);
  assert.ok(c.aliases.length > 100 && c.tiers.includes('espn+'));
  assert.deepEqual(c.channels, {});
});

test('the network table names the channel Core Line would pick, and never a stream URL', () => {
  const table = networkTable(PLAYLIST);
  assert.equal(table.TSN4, 'CA| TSN 4 FHD');
  assert.equal(table.ESPN2, 'US: ESPN2 HD');
  const wire = JSON.stringify(buildFeedConfig({ leagues: ['nhl'], favorites: '', playlistChannels: PLAYLIST }));
  assert.ok(!wire.includes('http'), 'no URL leaves the page');
  assert.ok(!wire.includes('pass'), 'no login leaves the page');
});

test('a channel the viewer chose for a network wins the table', () => {
  assert.equal(networkTable(PLAYLIST, { TSN4: 'TSN4' }).TSN4, 'TSN4');
});

test('the config key changes with what the config depends on', () => {
  const base = { leagues: ['nhl'], favorites: '', playlistChannels: PLAYLIST, preferred: {} };
  const k = feedConfigKey(base);
  assert.equal(feedConfigKey({ ...base }), k);
  assert.notEqual(feedConfigKey({ ...base, leagues: ['nhl', 'nba'] }), k);
  assert.notEqual(feedConfigKey({ ...base, favorites: 'TOR' }), k);
  assert.notEqual(feedConfigKey({ ...base, playlistChannels: PLAYLIST.slice(1) }), k);
  assert.notEqual(feedConfigKey({ ...base, preferred: { TSN4: 'TSN4' } }), k);
  // A rename anywhere in the list, not only the first, middle or last channel, must resend.
  const four = [{ name: 'A' }, { name: 'B' }, { name: 'C' }, { name: 'D' }];
  assert.notEqual(feedConfigKey({ ...base, playlistChannels: four }),
    feedConfigKey({ ...base, playlistChannels: [four[0], { name: 'B2' }, four[2], four[3]] }));
});

test('a game link reads back, and anything else is refused', () => {
  const link = parseGameLink('coreline://game?id=401802001&league=nhl&away=Montreal%20Canadiens&home=Toronto%20Maple%20Leafs&start=1797724800000');
  assert.deepEqual(link, { id: '401802001', league: 'NHL', away: 'Montreal Canadiens', home: 'Toronto Maple Leafs', start: 1797724800000 });
  assert.equal(parseGameLink('https://example.com/game?id=1'), null);
  assert.equal(parseGameLink('coreline://other?id=1'), null);
  assert.equal(parseGameLink('coreline://game'), null);
  assert.equal(parseGameLink('not a url'), null);
  assert.equal(parseGameLink(''), null);
});

const SLATE = eventsFromEspn(json('espn-scoreboard.json'), 'nhl');

test('a link finds its game by id', () => {
  assert.equal(findLinkedGame(SLATE, { id: '401802002', league: 'NHL', away: '', home: '', start: 0 })?.id, '401802002');
});

test('a link whose id the page does not know finds the game by league, teams and time', () => {
  // The page reads NHL games from the NHL's own feed: other ids, same teams.
  const nhlFeed = SLATE.map((ev) => ({ ...ev, id: `nhl-${ev.id}` }));
  const link = { id: '401802001', league: 'NHL', away: 'MTL', home: 'Toronto Maple Leafs', start: 1797724800000 };
  assert.equal(findLinkedGame(nhlFeed, link)?.id, 'nhl-401802001');
});

test('a link never opens a different game', () => {
  const nhlFeed = SLATE.map((ev) => ({ ...ev, id: `nhl-${ev.id}` }));
  const base = { id: 'gone', league: 'NHL', away: 'Montreal Canadiens', home: 'Toronto Maple Leafs', start: 1797724800000 };
  assert.equal(findLinkedGame(nhlFeed, { ...base, league: 'NBA' }), null, 'another league');
  assert.equal(findLinkedGame(nhlFeed, { ...base, start: 1797724800000 + 2 * 86_400_000 }), null, 'two days later');
  assert.equal(findLinkedGame(nhlFeed, { ...base, away: 'Boston Bruins' }), null, 'another team');
  assert.equal(findLinkedGame(nhlFeed, { id: 'gone', league: 'NHL', away: '', home: '', start: 0 }), null, 'no teams to go on');
  assert.equal(findLinkedGame(null, base), null);
});

test('the page reads the shared ESPN fixture the way the Android readers must', () => {
  const want = json('espn-scoreboard.expected.json').games;
  assert.equal(SLATE.length, want.length);
  SLATE.forEach((ev, i) => {
    const w = want[i];
    assert.equal(ev.id, w.id);
    assert.equal(ev.status, w.state);
    assert.equal(Date.parse(ev.start), w.start);
    assert.equal(ev.detail, w.detail);
    for (const side of ['away', 'home']) {
      assert.equal(ev[side].abbr, w[side].abbr);
      assert.equal(ev[side].name, w[side].name);
      assert.equal(ev[side].score, w[side].score);
    }
    assert.deepEqual(ev.channels, w.channels);
  });
});

test('the channel-name fixture the Android side reads is up to date', () => {
  assert.deepEqual(json('channel-names.json'), channelNames(),
    'lib/channels.mjs changed: run `node tests/fixtures/channel-names.mjs` and commit the file');
});

test('the Home feed defaults fixture is up to date (Core Line Android compares its copy with it)', () => {
  assert.deepEqual(json('home-feed-defaults.json'), feedDefaults(),
    'DEFAULT_LEAGUES or LEAGUES changed: run `node tests/fixtures/home-feed-defaults.mjs` and commit the file');
});

test('a doubleheader link opens its own game, never the other one', () => {
  const first = SLATE[0];
  const t1 = Date.parse(first.start);
  const game1 = { ...first, id: 'mlb-1', start: new Date(t1).toISOString() };
  const game2 = { ...first, id: 'mlb-2', start: new Date(t1 + 3 * 3_600_000).toISOString() };
  const link = { id: 'espn-x', league: String(first.league).toUpperCase(), away: first.away.name || first.away.abbr, home: first.home.name || first.home.abbr, start: t1 + 3 * 3_600_000 };
  assert.equal(findLinkedGame([game1, game2], link)?.id, 'mlb-2', 'the nearer start wins');
  assert.equal(findLinkedGame([game1], link), null, 'the first game is three hours off: not this one');
});
