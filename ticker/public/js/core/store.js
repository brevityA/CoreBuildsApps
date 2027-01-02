/**
 * The one mutable object.
 *
 * Everything the UI reads lives here: persisted settings, the current slate,
 * the imported playlist and the installed-app list. (Search keeps its query
 * in ui/search.js: it is session-only and nothing else reads it.)
 * Splitting these across modules would mean passing four arguments to every
 * renderer; keeping them in one place means a renderer takes no arguments and
 * reads what it needs.
 *
 * `state` is persisted; the rest is session-scoped or re-derived on boot.
 */

import { loadState, saveState, readPlaylistChannels } from '../state.js';

export const store = {
  /** Persisted settings (see state.js DEFAULTS). */
  state: loadState(),
  /** Normalised events for the current slate. */
  events: [],
  /** Imported IPTV channels (also cached under their own storage key). */
  playlistChannels: readPlaylistChannels(),
  /** Installed, launchable apps from the TV shell. */
  installedApps: [],
  /** True until the first refresh of this session has finished. */
  loading: true,
  /** True while the scoreboards cannot be reached. */
  offline: false,
};

export function persist() {
  saveState(store.state);
}
