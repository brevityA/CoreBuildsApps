import { pathToFileURL } from 'node:url';
// Writes tests/fixtures/home-feed-defaults.json: the leagues the Home feed reads
// before Core Line's page has sent its settings (Core Line out of the box).
// Core Line's Android side keeps its own copy (HomeFeedConfig.DEFAULT_LEAGUES);
// HomeFeedConfigTest compares it with this file, and tests/home-feed.test.mjs
// fails when this file is out of date.
//   node tests/fixtures/home-feed-defaults.mjs
import { writeFileSync } from 'node:fs';
import { DEFAULT_LEAGUES } from '../../lib/scoreboard.mjs';
import { buildFeedConfig } from '../../lib/home-feed.mjs';

export function build() {
  return { leagues: buildFeedConfig({ leagues: DEFAULT_LEAGUES, favorites: '', playlistChannels: [] }).leagues };
}

// pathToFileURL, not string building: a checkout path with a space is %20 in import.meta.url.
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  writeFileSync(new URL('./home-feed-defaults.json', import.meta.url), `${JSON.stringify(build(), null, 1)}\n`);
  console.log('wrote home-feed-defaults.json');
}
