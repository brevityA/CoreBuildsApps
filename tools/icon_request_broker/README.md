# Icon-request broker — anonymous requests, filed as real GitHub issues

The icon pack's auditor can file a request from a single button press on the
TV. The reporter needs nothing: no GitHub account, no phone, no email. The
Android app POSTs three validated fields here; this Cloudflare Worker
authenticates as a GitHub App and files the issue.

```
TV auditor row ──POST {app_name, component, device, mapped?}──> this worker
                                                        │
              validate + rate-limit + dedupe            │ GitHub App: issues: write
              (KV)                                      │ on brevityA/CoreBuildsApps
                                                        ▼
                                            issue "[Icon] <app>" by
                                            CoreBuilds-requests[bot]
                                            (or the owner, via GITHUB_TOKEN),
                                            label "icon request"
                                            (a repeat press = a +1 comment)
```

`mapped: true` marks an app the pack already maps under a different
activity. That is a mapping report, not a request for art, so it is filed
the way `.github/ISSUE_TEMPLATE/2.icon_not_applying.yml` files one:
`[Not applying] <app>`, label `mapping`, that form's fields. Absent or
`false`, the request is a new-icon issue as above.

**Trust split, in one sentence:** GitHub never accepts anonymous issues,
so *something* has to hold the credential — and that something is only this
worker, never the APK and never this repository. The GitHub App's
installation token is minted per-request and cached in KV (~50 min TTL);
the private key exists solely as a Workers secret, scoped to
**Issues: read/write on this one repo**. Losing the worker leaks exactly
one repo's issue tracker, revocable in one click.

## Ops lineage — standing on the webtools worker's shoulders

This broker deliberately adopts the ops conventions of the Core-Builds
`cloudflare-worker` (**core-builds-cors-proxy**, the AIOStreams webtools
service you already run in production): a build-tag (`WORKER_VERSION`) the
smoke check compares to the checkout, a byte-capped body reader
(`readCapped` — a request this small never streams), three-layer rate
limiting (**Workers Rate Limiting binding → KV hourly bucket →
in-isolate floor** — the second layer counts a write collision against the
caller, as that worker's audit decided), an `observability` block with
structured secret-free `logEvent()` lines, and a production-safe
`smoke.mjs` whose checks never create a single issue.

Deliberate differences from a copy: no Durable Object store (there is no
cross-instance document to hold), no Discord *requirement* (it's the
fallback sink, GitHub is the prime sink), no STATS counters beyond the
logs (a missing-icon flow doesn't need a dashboard; the issue list *is*
the dashboard).

### Three deployment shapes, pick one

| | A · dedicated worker *(recommended)* | B · lane in the webtools worker | C · Discord-only start |
|---|---|---|---|
| Code home | **this kit** (`tools/icon_request_broker/`) — the parity test against the issue form lives beside it | the `cloudflare-worker` repo — needs a port + its release discipline + widening its exposure audit | A's worker, but with only the webhook secret set |
| New credentials | GitHub App (Issues: write) + 3 secrets | same, plus touching an audited production file | exactly one: `ICON_REQUEST_DISCORD_WEBHOOK_URL` |
| Time to first filed request | ~10 min | longer | ~5 min, requests appear in Discord first |
| Blast radius | its own worker | shared with the webtools | its own worker |

C upgrades to A whenever the GitHub App gets created: set the three App
secrets and the webhook path silently stops being used (the worker prefers
GitHub when configured). The author's suggestion: **start at C this week,
flip to A when there's appetite for the GitHub App registration** —
reporters get the one-press flow today either way.

## Why these exact design choices

- **Validated grammar, not free text.** `app_name` / `component` / `device`
  (and the boolean `mapped`) must match (`validate()` in worker.mjs); anything else is a 400. Spam
  cannot write paragraphs into your tracker.
- **Dedupe before create.** The worker searches open issues for the same
  `[Icon] <name>` title (`[Not applying] <name>` for a mapping report) and
  *comments* a +1 instead of opening a duplicate —
  double-taps and double-users collapse automatically.
- **Rate limit:** per client IP, 5/hour by default (`RATE_LIMIT_PER_HOUR`),
  hourly buckets in KV. On the Workers free tier the daily caps
  (100k requests, 1k KV writes/day) sit far above what a missing-icon
  flow can ever need; the limiter exists for shape, not survival, and it
  fails **open** on KV write errors because the dedupe step is the real
  duplicate defense.
- **Label self-heal.** On the first request, if `icon request` doesn't
  exist as a label the worker creates it (the app's Issues: write covers it)
  — the issue forms reference the label but repo labels were minted by hand
  until now.
- **Origin-reflect CORS + OPTIONS preflight.** Android's OkHttp ignores
  CORS, but the QR interstitial (docs/icon-request/index.html on
  GitHub Pages) POSTs from a browser, which preflights cross-origin
  JSON. Responses reflect the request's `Origin` header when present and
  preflights get a 204 — safe here because the endpoint is anonymous,
  cookie-free and rate-limited by design; CORS changes nothing else about
  what a curl could already do.

## Rehearse locally first (zero cloud, no credentials)

`node rehearse-local.mjs` boots the worker in the **real Workers runtime**
(`wrangler dev` — no Cloudflare account), swaps in a throwaway receiver for
the Discord webhook, and drives the exact sequence the staging rehearsal
would: health/version → routing → validation → card landing in the receiver
→ the KV hourly bucket clamping the next press. It proves things unit tests
cannot — the worker parses *as deployed* and a subrequest actually leaves
the isolate — and it already earned its keep: the first run caught a
boot-blocking bug (a top-level `export const` string, legal in Node, is
rejected by workerd — hence `constants.mjs` and the entry-exports test).

Two semantics the rehearsal locks in:

- **Every request consumes the rate budget, including refused ones** (the
  clamp runs before validation — cheapest alternative first, and a flood of
  malformed payloads trips the limiter rather than the parser).
- Each source IP carries its own hourly bucket.

It never creates requests, files issues, or touches production.

## Deploy (owner, one time, ~10 minutes — rehearse on staging first)

**Same repo convention as the webtools worker: staging first.**
`wrangler.toml.example` carries an `[env.staging]` block with its own
worker name, KV namespace and rate budget, so nothing a rehearsal does
can touch the production lane — and the deploy CI runs dispatch-only
(`.github/workflows/deploy-icon-request-broker.yml`) with a
staging/production choice exactly like the other repo's.

```bash
cd tools/icon_request_broker
npm i -g wrangler && wrangler login

# ▸ Rehearsal namespace + worker
npx wrangler kv namespace create RATE_KV --env staging
cp wrangler.toml.example wrangler.toml      # paste the staging id where marked
npx wrangler secret put ICON_REQUEST_DISCORD_WEBHOOK_URL --env staging   # test channel
npx wrangler deploy --env staging
node smoke.mjs --strict https://corebuilds-icon-request-staging.<subdomain>.workers.dev
# and if you want the create-path proven end-to-end on staging:
curl -X POST .../icon-request-staging.../ -H 'Content-Type: application/json'   -d '{"app_name":"Rehearsal App","component":"com.rehearse/.Main","device":"Scanned on curl"}'
# expect the card in the test Discord channel

# ▸ Production (same steps, no --env; GitHub trio or the community webhook)
npx wrangler kv namespace create RATE_KV
#   (fill the production id in wrangler.toml, then:)
npx wrangler secret put GITHUB_APP_ID            # A-path trio…
npx wrangler secret put GITHUB_APP_INSTALLATION_ID
npx wrangler secret put GITHUB_APP_PRIVATE_KEY   # …or C-path:
npx wrangler secret put ICON_REQUEST_DISCORD_WEBHOOK_URL
npx wrangler deploy
node smoke.mjs --strict https://corebuilds-icon-request.<subdomain>.workers.dev
```

**CI deploy runs from Core-Builds**, where the Cloudflare credentials
already live (`brevityA/Core-Builds` → Actions → *Deploy icon-request
broker (CoreBuildsApps)*, default staging, never on its own). It checks
this repo out at a chosen ref, runs `node --test`, finds or creates the
environment's `RATE_KV` namespace, deploys and smokes, using the same
secrets and environments as core-builds-cors-proxy. GitHub secrets cannot
cross repositories, so this repo's own workflow below would need its own
copy of the token; it stays as the fallback: `secrets.CF_API_TOKEN`,
`vars.CLOUDFLARE_ACCOUNT_ID`, `vars.WRK_ICONREQ_KV_ID_{STAGING,PRODUCTION}`
and either `vars.WORKERS_DEV_SUBDOMAIN` or the `url` input each run.
That fallback deploys code only.

The Core-Builds workflow also pushes the worker's filing secrets, so no
`wrangler secret put` is needed. It reads these Core-Builds Actions
secrets (repository or environment level) and sets each one that exists:

| Core-Builds secret | Worker secret |
|---|---|
| `ICONREQ_GITHUB_TOKEN` | `GITHUB_TOKEN` |
| `ICONREQ_GITHUB_APP_ID` | `GITHUB_APP_ID` |
| `ICONREQ_GITHUB_APP_INSTALLATION_ID` | `GITHUB_APP_INSTALLATION_ID` |
| `ICONREQ_GITHUB_APP_PRIVATE_KEY` | `GITHUB_APP_PRIVATE_KEY` |
| `ICONREQ_DISCORD_WEBHOOK_URL` | `ICON_REQUEST_DISCORD_WEBHOOK_URL` |
| `ICONREQ_GOOGLE_SERVICE_ACCOUNT_JSON` | `GOOGLE_SERVICE_ACCOUNT_JSON` (Plus, below) |

Secret names cannot start with `GITHUB_` in Actions, hence the prefix.
When any is set, smoke runs with `--require-sink` and fails if `/healthz`
still reports `"sink": "none"`.

### Filing with your own GitHub account (`GITHUB_TOKEN`)

The quickest GitHub path: no App, one token. Issues are filed as the
token's owner instead of `CoreBuilds-requests[bot]`.

1. *GitHub → Settings → Developer settings → Personal access tokens →
   Fine-grained tokens → Generate new token.*
2. Resource owner: your account. Repository access: **Only select
   repositories → brevityA/CoreBuildsApps**.
3. Repository permissions: **Issues: Read and write**. Nothing else
   (Metadata: Read is added automatically).
4. Pick an expiry, generate, and store the value as the Core-Builds
   secret `ICONREQ_GITHUB_TOKEN` (or `wrangler secret put GITHUB_TOKEN`).

The token can do exactly what the App could: read and write issues on
this one repo. When the App trio is also set, the App wins. When the
token expires, requests fail with a 502 and the auditor falls back to the
QR; replace the secret and redeploy.

### Core Premium: priority requests (`GOOGLE_SERVICE_ACCOUNT_JSON`)

The Google Play build sells Core Premium (Plus in code), a one-time product
(`core_builds_plus`), and sends its purchase token as `plus_token` with
each one-press request. With a service account configured, the broker
asks the Google Play Developer API
(`purchases.products.get` on `tv.corebuilds.iconpack.play`) whether the
token is a purchase that is neither cancelled, pending nor refunded, and if
so files the issue with the `priority` label (or adds the label to the open
duplicate it +1s). Without one, `plus_token` is accepted and ignored, and
`/healthz` reports `"plus": false`.

The token is never logged, filed or stored. A SHA-256 of it keys a KV
verdict: six hours for a confirmed purchase (so a refund shows within six
hours), ten minutes for a refusal (so a pending purchase clears soon), and
nothing at all when Google could not be reached. Any failure files the
request without priority; none blocks it.

1. *Google Cloud console → IAM & Admin → Service accounts → Create*, in
   the project linked to Play Console. No Cloud roles. *Keys → Add key →
   JSON*: that file is the secret.
2. Enable the *Google Play Android Developer API* in the same project.
3. *Play Console → Users and permissions → Invite new users*: the service
   account's e-mail, app access to Core Builds Icon Pack only, permission
   **View financial data, orders, and cancellation survey responses**.
4. Store the JSON file's whole contents as the Core-Builds secret
   `ICONREQ_GOOGLE_SERVICE_ACCOUNT_JSON` (or
   `wrangler secret put GOOGLE_SERVICE_ACCOUNT_JSON`) and redeploy;
   `/healthz` should then say `"plus": true`.

Google does not honour a new service account's Play Console permission
at once (allow a day); until it does, the check fails with a 401 and
requests file without priority.

#### Request all (`POST /v1/batch`)

Plus owners also get one press for every missing app on the TV. The body
is one device note, one `plus_token` and up to `BATCH_MAX` (10) apps, each
in the single request's grammar:

```json
{ "device": "Scanned on …", "plus_token": "…",
  "apps": [ { "app_name": "…", "component": "pkg/.Act", "mapped": false } ] }
```

- **Plus only.** A token Google does not confirm is refused with 403
  before GitHub is touched. Unlike a single press, a batch never files
  without priority.
- **Limits.** `BATCH_PER_DAY` (3) presses a day per purchase, counted
  under a SHA-256 of the token in KV, plus the usual per-IP limit, which
  counts a batch as one request.
- **Filing.** Each app is filed or +1ed exactly as a single priority
  request would be. Each label is ensured once per batch, which keeps a
  full batch inside the Workers subrequest cap.
- **Answer.** `{ "ok": true, "priority": true, "results": [ { "component",
  "issue", "duplicate" } | { "component", "error" } ] }`. One failed issue
  does not undo the others.
- **GitHub sinks only.** A Discord-only broker answers 501.

`BATCH_MAX` and `BATCH_PER_DAY` live in `constants.mjs`, and
`tests/test_batch_requests.py` holds the app to them.

### Send feedback (`POST /v1/feedback`)

The Google Play build's About → Send feedback lists one-press topics, so a
tester can report without a GitHub account or typing on a remote. The body
is a topic id, the build line and the device line, nothing else:

```json
{ "topic": "wallpapers", "build": "2.7.2 (66) · Google Play",
  "device": "onn. 4K Pro · Android 14" }
```

- **No prose.** `topic` must be a key of `FEEDBACK_TOPICS` in
  `constants.mjs`; `build` must match `<version> (<code>) · Google Play`
  (or `· GitHub`); `device` has the device note's grammar. Any other field
  is a 400. The issue text is the topic's own `summary`, so the route keeps
  the rule above: nothing a sender writes reaches GitHub.
- **One issue per topic.** The first press files `[Feedback] <title>`,
  labelled `feedback`, in the shape of `.github/ISSUE_TEMPLATE/3.feedback.yml`.
  Later presses, from any TV, are `+1` comments on that open issue carrying
  their build and device lines, so the issue counts its reports. Close an
  issue once it has been acted on, and the next press opens a fresh one.
- **Limits.** The same per-IP limit as a request.
- **Answer.** `{ "ok": true, "issue": N, "duplicate": bool }`. The app
  treats anything else as not sent and points at its QR form.
- **GitHub sinks only.** A Discord-only broker answers 501.

`tests/test_feedback_route.py` holds the topic ids, the issue titles and
the app's strings to one list. A broker deployed before this route
answers 404 (`no such route`), which the app also shows as not sent:
**redeploy the broker before a build with the topics reaches testers.**

The rate-limit `namespace_id`s (3201 production, 3202 staging) are
account-wide, and this worker shares its account with the cors-proxy,
which holds 3001-3007 and 3101-3107. The Core-Builds workflow refuses to
deploy on any overlap.

## Deploy (owner, one time, ~10 minutes)

1. **Create the GitHub App** under the repo owner's account:
   *Settings → Developer settings → GitHub Apps → New*:
   - Name: `CoreBuilds-requests` (that name becomes the bot identity)
   - Homepage: this repo's URL
   - Webhook: **off**
   - Permissions: Repository → **Issues: Read & write** (nothing else)
   - Where can it be installed: Only on this account
2. **Generate & download its private key** (required for server-to-server
   auth). Note the **App ID** on the About page.
3. **Install it** on `brevityA/CoreBuildsApps`
   (*Install App → only this repo*) and note the **Installation ID** from
   the resulting URL (`.../installations/<id>`).
4. **Create the Worker + KV:**
   ```bash
   cd tools/icon_request_broker
   npm i -g wrangler   # once
   wrangler login
   npx wrangler kv namespace create RATE_KV     # paste the id into wrangler.toml
   cp wrangler.toml.example wrangler.toml       # then fill the namespace id

   # GitHub path (A) — all three:
   npx wrangler secret put GITHUB_APP_ID
   npx wrangler secret put GITHUB_APP_INSTALLATION_ID
   npx wrangler secret put GITHUB_APP_PRIVATE_KEY  # paste the whole PEM block

   # OR Discord-to-start (C) — one secret; upgrade later by adding the trio:
   npx wrangler secret put ICON_REQUEST_DISCORD_WEBHOOK_URL

   npx wrangler deploy
   ```
5. **Smoke-test (never creates an issue):**
   ```bash
   node smoke.mjs --strict https://<name>.<subdomain>.workers.dev
   ```
   Then, if you want the create-path proven once against GitHub:
   ```bash
   curl -X POST https://<name>.<subdomain>.workers.dev/ \
     -H 'Content-Type: application/json' \
     -d '{"app_name":"Deluart Test App","component":"com.deluart.test/.MainActivity","device":"Scanned on curl, Android 14, pack dev"}'
   # -> {"ok":true,"issue":N,"duplicate":false}  (then close that issue)
   ```
6. **Bake the URL into the pack** (this is the only app-side step). Only
   the Google Play build carries it, from the first Play upload built after
   this change (versionCode 62 on main after 2.5.4; if 62 is already on a
   Play track, raise the version code first): put the URL in
   `app/src/play/res/values/request_service.xml` and leave
   `audit_request_endpoint` empty in the generated
   `app/src/main/res/values/issue_prefill.xml`, so the GitHub / Downloader
   build keeps the QR panel (`docs/PLAY-CONSOLE.md` §8 step 6). Then run
   `python tools/build_play_listing.py` for the store answers.
   Release the pack; Play presses file directly from then on. Until that
   value is baked, presses silently keep the QR fallback — nothing breaks.
   (`python tools/build_issue_prefills.py --endpoint <url>` writes the main
   value instead, which turns requests on in every build. Don't run it unless
   the GitHub / Downloader build should send them too.)

## Turn it off

`npx wrangler delete` (or uninstall the GitHub App first to stop new tokens).
The app keeps working exactly as it did before: presses go straight to the
QR panel.

## Tests

`node --test` — 50 contracts: payload grammar, issue-body parity with
`.github/ISSUE_TEMPLATE/1.new_icon_request.yml` and, for mapping reports,
`2.icon_not_applying.yml` (parsed, so a form edit fails the parity test),
each form's title prefix and label, hourly rate-limit buckets, a real RS256 JWT
sign-and-verify, the full file-or-+1 flows against a stubbed GitHub API,
the personal-token sink and sink precedence, the Discord fallback, the Plus
check (Play ids pinned to the app, refunds, caching by hash, the token sent to
Google and nowhere else, priority on new and duplicate issues, failures that
still file), and the workerd entry-export constraint. For the
deployed-runtime proof run `npm run rehearse` (see above).
