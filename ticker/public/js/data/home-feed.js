/**
 * The page's half of the Core Builds Launcher Home feed (lib/home-feed.mjs):
 * hands the Android side the settings it cannot work out alone, and takes the
 * game link a feed card opened Core Line with.
 */

import { buildFeedConfig, feedConfigKey, parseGameLink, FEED_CONFIG_VERSION } from '/lib/home-feed.mjs';
import { nativeBridge } from '../core/bridge.js';
import { store } from '../core/store.js';

// The key of the settings the Android side last took, kept across opens: matching a big
// playlist's networks takes a moment, so it runs only when something it uses changed.
const KEY_STORE = 'coreline.homeFeedKey';
let lastKey = readKey();
let queued = false;

function readKey() {
  try { return globalThis.localStorage?.getItem(KEY_STORE) ?? null; } catch { return null; }
}

function writeKey(key) {
  lastKey = key;
  try { globalThis.localStorage?.setItem(KEY_STORE, key); } catch { /* private mode: rebuilt next open */ }
}

function input() {
  return {
    leagues: store.state.leagues,
    favorites: store.state.favorites,
    playlistChannels: store.playlistChannels,
    preferred: store.state.preferredChannels || {},
  };
}

/**
 * Send the settings when they changed since the last send. Cheap when nothing did: call it on
 * every slate and state change. The work waits for an idle moment, once however many calls came.
 */
export function syncHomeFeed() {
  if (queued || !nativeBridge()?.setHomeFeedConfig) return;
  queued = true;
  const later = globalThis.requestIdleCallback || ((fn) => setTimeout(fn, 0));
  later(() => { queued = false; sendNow(); });
}

function sendNow() {
  const bridge = nativeBridge();
  if (!bridge?.setHomeFeedConfig) return;
  const now = input();
  const key = `${FEED_CONFIG_VERSION}|${feedConfigKey(now)}`;
  if (key === lastKey) return;
  try {
    // False when the Android side could not read it: keep the key unset so the next change tries again.
    if (bridge.setHomeFeedConfig(JSON.stringify(buildFeedConfig(now))) !== false) writeKey(key);
  } catch { /* an older shell: the feed keeps its defaults */ }
}

/** The game link Core Line was last opened with, once; null when there is none. */
export function takeGameLink() {
  try { return parseGameLink(nativeBridge()?.takePendingGame?.() || ''); } catch { return null; }
}
