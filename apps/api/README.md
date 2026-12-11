# @stride/api

The Stride HTTP API — the same `@stride/core` coach exposed over HTTP with
[Hono](https://hono.dev). Requests/responses are validated against the shared
`@stride/schemas` Zod schemas, and the app's `AppType` is exported so the web UI
gets a fully typed `hc` RPC client with no codegen.

## Run it offline

```bash
pnpm --filter @stride/api dev        # http://localhost:8720 (STRIDE_API_PORT)
```

Then hit the demo endpoints — no credentials needed:

```bash
curl http://localhost:8720/health
curl http://localhost:8720/analyze/demo
curl "http://localhost:8720/next?demo=true"
curl "http://localhost:8720/pmc?demo=true"
curl -o plan.ics "http://localhost:8720/plan.ics?demo=true"
curl -X POST http://localhost:8720/plan -H 'content-type: application/json' -d '{"demo":true,"race":"10k","weeks":8}'
```

## Routes

| Method & path | Purpose |
|---|---|
| `GET /health` | Liveness: `{ status: "ok", version }` |
| `GET /profile` | The stored athlete profile (defaults if unset) |
| `POST /profile/screening` | Run PAR-Q screening; body `{ answers: boolean[] }`; persists `medicalClearance` + `healthFlags`; returns `{ screening, profile }` |
| `GET /activities` | Recent activity summaries (streams and route track stripped); query `demo`, `limit` |
| `GET /activities/:id` | One activity (no streams) with its drawable `route` (MAP-030): the simplified GPS-stream line with an index-aligned `distanceM`/`timeSec` track (`source: "stream"`), else Strava's summary line (`source: "summary"`), else `null` (indoor/manual). Read-only; query `demo` |
| `GET /pmc` | PMC + ACWR series and latest values; query `demo`. Live reads the durable daily-load series |
| `GET /analyze/:id` | Analyze one activity; `:id` may be `demo`, `last`, or an id; query `note`. Returns `{ metrics, hrZones, route, analysis, disclaimer, flags }` (`route` as on `GET /activities/:id`) |
| `GET /next` | Next-workout suggestion; query `demo`, `note`. Returns `{ context, workout, disclaimer, flags }` |
| `POST /plan` | Generate a plan; body `{ kind?, race?, goalTimeSec?, customDistanceM?, weeks?, start?, date?, note?, demo? }` (`race: "custom"` needs `customDistanceM`, or a stored custom goal). Returns `goalAssessment` (rating, gapSec, requiredVdot, `suggestedGoalSec` when unrealistic). Saves plan + goal when not demo |
| `GET /plan` | The saved plan plus an additive `progress` summary (completed / partial / missed / skipped / pending, adherence; computed in memory), or `404` if none |
| `GET /plan/progress` | The saved plan's sessions matched to activities (`completed`, `partial`, `missed`, `skipped`, `pending`) with actuals; query `demo` tracks the demo plan against the bundled history. Read-only (`stride sync` stores progress) |
| `PATCH /plan/progress/:key` | Override one session; `:key` is `<YYYY-MM-DD>.<index>`, body `{ action: "done" \| "skipped" \| "unlink", demo? }`. Writes `plan-progress.json` unless `demo`; the override always wins over the matcher. Unknown session is `404` |
| `POST /plan/replan` | Re-plan the rest of the saved plan (PLAN-031); body `{ reason?, demo? }`. Keeps every day before today and every run already done (with its progress), rebuilds the remaining weeks from the current VDOT and recent runs to the same race day. Writes `plan.json` and keeps the previous revision as `plan.prev.json` unless `demo`. `404` without a plan, `409` when the plan is over or does not end on its race date, `422` when the guardrails fail (nothing written) |
| `POST /plan/replan/undo` | Restore the plan the last re-plan replaced (one level of undo), or `404` when there is nothing to undo |
| `GET /plan.ics` | The saved plan as an RFC 5545 calendar (`text/calendar`, one all-day event per session), or `404`; query `demo` renders the demo 10k plan read-only |
| `GET /shoes` | Shoe mileage against each shoe's retire limit (default 700 km; `warn` at >= 90%, `retire` at >= 100%); query `demo` |
| `PATCH /shoes/:id` | Set a shoe's retire limit; body `{ retireLimitKm, demo? }`. Writes `shoes.json` unless `demo`; unknown id is `404` |
| `POST /sync` | Sync Strava into the local store (and refresh the shoe ledger); returns the `SyncResult` |

`GET /analyze/:id`, `GET /next`, `POST /plan`, `POST /plan/replan`, `GET /plan.ics`, `GET /plan/progress`, and `GET /pmc` accept `demo=true`
(query) / `"demo": true` (body) to run on bundled fixtures.

## Error envelope

Every response carries an `x-request-id` header (echoed from the request or
generated). **Errors return `{ error, requestId }`** with a matching
`x-request-id`, routed through a single `onError` handler — including Zod
validation failures, which return `400` with a human-readable `error` string
rather than a bare Hono `400`:

```json
{ "error": "Invalid request — weeks: Expected number, received string", "requestId": "…" }
```

Status mapping: rate limit → `429`, upstream Strava error → `502`, sync lock held
→ `409` (see [ADR 0004](../../docs/adr/0004-advisory-sync-lock.md)), validation →
`400`, not found → `404`, otherwise `500`. `500` and `502` bodies carry a generic
message only; the detail is in the stderr log line with the same `requestId`. A
client `x-request-id` is echoed only if it matches `^[\w-]{1,64}$`; otherwise a
UUID is generated.

## Local hardening

The API is a local server for one owner, so it defends against the browser and
the LAN (see `src/security.ts`):

| Guard | Behaviour |
|---|---|
| Bind address | `STRIDE_API_HOST`, default `127.0.0.1` (loopback only). `stride doctor` warns on a non-loopback bind without a token. |
| Bearer token | Optional `STRIDE_API_TOKEN`; when set, every request needs `Authorization: Bearer <token>` or gets `401`. The Vite dev proxy attaches it for the web UI. |
| Host allowlist | `Host` must be `localhost`, `127.0.0.1`, `[::1]`, the bind host, or a `STRIDE_API_ALLOWED_HOSTS` entry, else `403` (blocks DNS rebinding). |
| JSON-only writes | `POST`/`PUT`/`PATCH`/`DELETE` need `Content-Type: application/json`, else `415` (forces a CORS preflight, so cross-site pages cannot fire `/sync`). |
| Body limit | 64 KiB, else `413`. |
| Rate limits | `POST /sync`: 5/min. Coach routes (`/analyze/*`, `/next`, `POST /plan`): 30/min shared. Over the limit → `429` + `Retry-After`. |
| Secure headers | `hono/secure-headers` plus `Content-Security-Policy: default-src 'none'`. |
| Notes | Free-text `note` is capped at 1000 characters (`400`). |

## Compliance / config

- **CORS is locked to `STRIDE_WEB_ORIGIN`** (default `http://localhost:5173`) —
  never `*`. The API serves the owner's own private Strava data, so it must not
  be world-readable (GOAL §4 owner-only visibility).
- Port from `STRIDE_API_PORT` (default `8720`), interface from `STRIDE_API_HOST`
  (default `127.0.0.1`); Anthropic key optional (prose
  enrichment only). Logs go to stderr with a structured logger.
