/**
 * Runs a playlist or guide import in the Android shell and waits for it.
 *
 * The download and parse happen natively (Importer.kt) on a worker thread;
 * the page starts a job, polls its status, and reads the result file back.
 * One job at a time: the shell refuses a second start while one runs.
 */

import { nativeBridge } from '../core/bridge.js';

const POLL_MS = 750;
// Past the native job's own ceiling (Importer.kt: 3 min guide budget + one
// 30 min download, HttpOpener.DEADLINE_MS), so the page never gives up on a
// job that is still going.
const MAX_WAIT_MS = 35 * 60_000;
// A job whose byte count hasn't moved in this long is stuck. Past the native
// read timeout (HttpOpener.READ_TIMEOUT_MS, 60 s), which normally ends it first
// with a better message.
const IDLE_MS = 90_000;

export function canImportNatively() {
  const b = nativeBridge();
  return Boolean(b?.startPlaylistImport && b?.startGuideImport && b?.importStatus);
}

/**
 * @param {() => boolean} start  kicks off the job; false when refused
 * @param {(bytes: number) => void} [onProgress]  bytes downloaded so far, while it runs
 * @returns {Promise<{state: string, message: string, count: number}>}
 */
export async function runNativeJob(start, onProgress) {
  const b = nativeBridge();
  let started = false;
  try { started = Boolean(start(b)); } catch { started = false; }
  if (!started) {
    const s = readStatus(b);
    // Refused because another import is running, or because the link was
    // rejected up front (the shell has already recorded why).
    if (s.state === 'running') return { state: 'busy', message: 'Another import is still running.', count: 0 };
    return { state: 'error', message: s.message || 'Couldn\'t start the import.', count: 0 };
  }
  const deadline = Date.now() + MAX_WAIT_MS;
  let bytes = -1;
  let movedAt = Date.now();
  while (Date.now() < deadline) {
    await new Promise((r) => setTimeout(r, POLL_MS));
    const s = readStatus(b);
    if (s.state !== 'running') return s;
    if (s.bytes !== bytes) {
      bytes = s.bytes;
      movedAt = Date.now();
      try { onProgress?.(bytes); } catch { /* a progress line never ends the import */ }
    } else if (Date.now() - movedAt > IDLE_MS) {
      return { state: 'error', message: 'The download stopped moving.', count: 0 };
    }
  }
  return { state: 'error', message: 'The import ran past 35 minutes.', count: 0 };
}

function readStatus(b) {
  try {
    const s = JSON.parse(b?.importStatus?.() || '{}');
    return {
      state: String(s.state || 'idle'),
      message: String(s.message || ''),
      count: Number(s.count) || 0,
      bytes: Number(s.bytes) || 0,
    };
  } catch {
    return { state: 'error', message: '', count: 0 };
  }
}

/** JSON the shell wrote, or null. Never throws. */
export function readNativeJson(which) {
  const b = nativeBridge();
  try {
    const text = which === 'guide' ? b?.readGuide?.() : b?.readPlaylist?.();
    return text ? JSON.parse(text) : null;
  } catch {
    return null;
  }
}
