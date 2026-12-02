/**
 * Shared literals for the icon-request broker, deliberately in their own
 * (non-entry) module: the entry module of a deployed Worker may only export
 * functions or ExportedHandlers — workerd rejects a top-level
 * `export const <string>` at boot with
 * "Incorrect type for map entry '<name>': the provided value is not of type
 * 'function or ExportedHandler'". Node's ESM loader accepts them, so unit
 * tests alone cannot catch this; the first deployed (or local-runtime) boot
 * is the only gate that does. worker.mjs imports these; tests, smoke.mjs,
 * and rehearse-local.mjs import them straight from here.
 */
export const REPO = "brevityA/CoreBuildsApps";
export const ISSUE_LABEL = "icon request";
export const TITLE_PREFIX = "[Icon] ";
// An app the pack already maps under another activity is a mapping report,
// filed the way .github/ISSUE_TEMPLATE/2.icon_not_applying.yml files one.
export const MAPPING_LABEL = "mapping";
export const MAPPING_TITLE_PREFIX = "[Not applying] ";
// Core Builds Plus (the Google Play build's one-time product): a request that
// carries a purchase token Google confirms is filed with PRIORITY_LABEL.
// Both ids are pinned to the app by worker.test.mjs.
export const PRIORITY_LABEL = "priority";
export const PLAY_PACKAGE = "tv.corebuilds.iconpack.play";
export const PLUS_PRODUCT_ID = "core_builds_plus";
// Core Builds Plus "Request all": one press files up to BATCH_MAX missing apps,
// at most BATCH_PER_DAY presses a day per purchase. Pinned to the app's
// BatchRequest by tests/test_batch_requests.py.
export const BATCH_MAX = 10;
export const BATCH_PER_DAY = 3;
// About → Send feedback on the Google Play build: one press reports one topic
// from this fixed list, filed the way .github/ISSUE_TEMPLATE/3.feedback.yml
// files a report. There is no text field: the broker still carries no prose of
// a sender's own, so the only words it can put on GitHub are these. `area` is
// the form's "Which part of the app?" option, or null where a topic is not one
// area. The ids are pinned to the app's FeedbackSender.TOPICS by
// tests/test_feedback_route.py.
export const FEEDBACK_LABEL = "feedback";
export const FEEDBACK_TITLE_PREFIX = "[Feedback] ";
export const FEEDBACK_TOPICS = {
  works: { title: "It works", area: null,
    summary: "The app works on this TV: applied, looks right, nothing to report." },
  icons: { title: "Icons and banners", area: "Icons and banners",
    summary: "An icon or banner looks wrong, or the launcher kept its own." },
  requests: { title: "Missing icons and requests", area: "Missing icons and requests",
    summary: "The Missing icons scan or a request did not do what it said." },
  wallpapers: { title: "Wallpapers and live loops", area: "Wallpapers and live loops",
    summary: "A wallpaper or live loop did not download, set or play." },
  premium: { title: "Core Premium", area: "Core Premium",
    summary: "Core Premium did not unlock, or one of its extras did not work." },
  hard_to_use: { title: "Hard to find or use", area: null,
    summary: "Something was hard to find or to use with the remote." },
  other: { title: "Something else", area: "Settings, About or something else",
    summary: "Something else needs a look." },
};
export const WORKER_VERSION = "2026-12-02-iconreq08";
