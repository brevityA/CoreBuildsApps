// Writes tests/fixtures/channel-names.json: the alias table and how
// normalizeChannel names a set of raw broadcaster names. Core Line's Android
// side (HomeFeedConfig.normalize) must name them the same with the same
// table; tests/home-feed.test.mjs fails when this file is out of date.
//   node tests/fixtures/channel-names.mjs
import { writeFileSync } from 'node:fs';
import { aliasData, normalizeChannel } from '../../lib/channels.mjs';

export const RAW = [
  'ESPN', 'espn 2', 'ESPN2', 'TSN 4', 'tsn4', 'Sportsnet', 'SN', 'Sportsnet 1', 'sn 3',
  'ESPN+', 'ESPN+ 12', 'SEC Network+ 3', 'FS1', 'Fox Sports 1', 'NBC Sports Network',
  'Peacock', 'Prime Video', 'TNT', 'truTV', 'NHL Network', 'MSG', 'RDS', 'TVA Sports',
  'Apple TV', 'Bally Sports Detroit', '  CBS  ', 'Some_New.Channel', 'NFL Network', 'ABC',
];

export function build() {
  const { pairs, tiers } = aliasData();
  return { pairs, tiers, cases: RAW.map((raw) => [raw, normalizeChannel(raw)]) };
}

if (import.meta.url === `file:///${process.argv[1].replace(/\\/g, '/').replace(/^\//, '')}`) {
  writeFileSync(new URL('./channel-names.json', import.meta.url), `${JSON.stringify(build(), null, 1)}\n`);
  console.log('wrote channel-names.json');
}
