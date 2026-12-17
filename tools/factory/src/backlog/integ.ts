import type { WorkstreamBacklog } from '../types.ts';

const ADR6 = '[ADR 0006](../../docs/adr/0006-data-sources-and-strava-risk.md)';

export const backlog: WorkstreamBacklog = {
  workstream: {
    key: 'INTEG',
    title: 'Integrations',
    area: 'integrations',
    description:
      'Getting runs into Stride: a normalized ingestion API, the Strava connection (OAuth, webhooks, backfill, 7-day cache sweep, visibility/AI flags), Android Health Connect (which carries Garmin data), FIT/GPX import, and cross-source dedupe.',
  },
  epics: [
    {
      key: 'INTEG-E1',
      title: 'Normalized activity ingestion',
      phase: 'P2',
      summary:
        'One server-side entry point that accepts activities from any source, dedupes them, and computes metrics with `@stride/core` so every downstream feature reads one shape.',
    },
    {
      key: 'INTEG-E2',
      title: 'Strava connection',
      phase: 'P2',
      summary: `Connect a Strava account from Android, ingest via webhooks and backfill within rate limits, sweep raw data after 7 days, and enforce the \`STRAVA_VISIBILITY\` / \`STRAVA_AI\` flags. See ${ADR6}.`,
    },
    {
      key: 'INTEG-E3',
      title: 'Health Connect (Garmin) and file import',
      phase: 'P2',
      summary:
        'Read exercise sessions from Android Health Connect (Garmin Connect and Strava both write there) and import .FIT/.GPX files, the durable, compliance-safe sources.',
    },
    {
      key: 'INTEG-E4',
      title: 'More sources for the phone apps',
      phase: 'Later',
      summary:
        'The solo Android and iOS apps read Garmin with a personal key and FIT files. Add Health Connect as an on-device source on Android (Apple Health is IOS-090) and Strava as an optional source on both phones, deduplicated against Garmin.',
    },
  ],
  issues: [
    {
      key: 'INTEG-001',
      epic: 'INTEG-E1',
      title: 'Normalized activity ingestion API',
      phase: 'P2',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `Every source (Strava, Health Connect, FIT/GPX, manual) posts into one endpoint so feeds, stats and programs read a single \`Activity\` shape from \`packages/schemas\`. Metrics are computed server-side with \`computeActivityMetrics\` (packages/core/src/science/analysis.ts); the client never sends computed numbers. See GOAL.md §7.`,
      acceptance: [
        '`POST /v1/activities` accepts a Zod-validated payload with `source` and `externalId` and stores it in D1',
        'Re-posting the same `source` + `externalId` updates the row instead of creating a duplicate (idempotent)',
        'Load, zones and NGP are computed via `@stride/core/science` and stored alongside the activity',
        'Only the authenticated owner can create or update their activities (enforced via the policy module)',
        '`GET /v1/activities/:id` returns the activity to users the policy module allows',
      ],
      testPlan: [
        '`apps/cloud/test/activities.ingest.test.ts` (vitest-pool-workers, local D1): create, idempotent re-post, validation errors',
        'Authz matrix rows for the new routes added to the CLOUD-005 matrix test',
      ],
      files: [
        'apps/cloud/src/routes/activities.ts',
        'apps/cloud/src/db/schema.ts',
        'apps/cloud/migrations/*',
      ],
      dependsOn: ['CLOUD-002', 'CLOUD-005', 'ENGINE-001', 'ENGINE-002'],
    },
    {
      key: 'INTEG-002',
      epic: 'INTEG-E2',
      title: 'Strava OAuth connect on the Worker',
      phase: 'P2',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `Reuse \`buildAuthorizeUrl\`, \`exchangeCodeForTokens\` and \`refreshTokens\` from packages/core/src/strava/oauth.ts with the Worker's \`fetch\` as the injectable \`FetchLike\`. Android opens the authorize URL in a Custom Tab; Strava redirects to the Worker, which completes the exchange and deep-links back to the app. The API host must stay configurable for the \`api-v3.strava.com\` move on 2027-01-04. See ${ADR6}.`,
      acceptance: [
        '`GET /v1/connections/strava/start` returns an authorize URL with read-only scopes and a signed, single-use `state`',
        '`GET /v1/connections/strava/callback` validates `state`, exchanges the code and stores tokens encrypted at rest (AES-GCM via WebCrypto, key from a Worker secret)',
        'Callback redirects to an app deep link (`stride://connections/strava?status=...`) on success and failure',
        'Rotated refresh tokens are persisted on every refresh',
        '`STRAVA_API_BASE` env var controls the API host; default documented in `wrangler.jsonc`',
      ],
      testPlan: [
        '`apps/cloud/test/strava.oauth.test.ts` with a fake Strava token endpoint (no network): happy path, bad state, token rotation',
        'Unit test that stored token columns never contain plaintext tokens',
      ],
      files: ['apps/cloud/src/routes/connections/strava.ts', 'apps/cloud/src/crypto/tokens.ts'],
      dependsOn: ['CLOUD-004', 'CLOUD-005', 'ENGINE-001'],
    },
    {
      key: 'INTEG-003',
      epic: 'INTEG-E2',
      title: 'Strava webhook subscription and Queue consumer',
      phase: 'P2',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `Strava recommends webhooks over polling. The Worker answers the subscription challenge, verifies events, and enqueues them; a Queue consumer fetches the activity with \`StravaClient\` (packages/core/src/strava/client.ts), maps it with \`mapActivity\`/\`mapStreams\`, and posts it through the INTEG-001 ingestion path.`,
      acceptance: [
        '`GET /v1/webhooks/strava` echoes `hub.challenge` only when `hub.verify_token` matches the configured secret',
        '`POST /v1/webhooks/strava` enqueues create/update/delete events and returns 200 within the Strava time limit',
        'Queue consumer ingests creates/updates and deletes the activity on `delete` events',
        '`athlete` events with `authorized=false` trigger the deauthorization flow (INTEG-007)',
        'A script under `apps/cloud/scripts/` registers the subscription for a given environment',
      ],
      testPlan: [
        '`apps/cloud/test/strava.webhook.test.ts`: challenge, bad token, enqueue (Miniflare Queues)',
        '`apps/cloud/test/strava.consumer.test.ts` with a fake Strava API server and fixture activity JSON',
      ],
      files: ['apps/cloud/src/routes/webhooks/strava.ts', 'apps/cloud/src/queues/strava.ts'],
      dependsOn: ['INTEG-001', 'INTEG-002'],
    },
    {
      key: 'INTEG-004',
      epic: 'INTEG-E2',
      title: 'Strava backfill within rate limits',
      phase: 'P2',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context:
        'After connecting, backfill recent history (default 12 weeks) without exceeding the shared app-wide limits of 200 requests/15 min and 2,000/day. Read `X-RateLimit-*` / `X-ReadRateLimit-*` headers and back off on 429 using `StravaRateLimitError` from packages/core/src/strava/client.ts.',
      acceptance: [
        'Backfill runs as Queue jobs paged at `per_page=200`, resuming from a stored cursor after interruption',
        'A per-app rate-limit budget (Durable Object or D1 row) is consulted before every Strava call',
        'On 429 or a budget near exhaustion, jobs are re-enqueued with a delay until the next window',
        'Backfill progress is visible via `GET /v1/connections/strava` (`backfill: {state, fetched}`)',
      ],
      testPlan: [
        '`apps/cloud/test/strava.backfill.test.ts` with a fake server returning rate-limit headers and a 429; asserts no call exceeds budget',
      ],
      files: ['apps/cloud/src/queues/strava-backfill.ts', 'apps/cloud/src/strava/budget.ts'],
      dependsOn: ['INTEG-003'],
    },
    {
      key: 'INTEG-005',
      epic: 'INTEG-E2',
      title: 'Strava 7-day raw-data sweep cron',
      phase: 'P2',
      priority: 'high',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `Strava's API Policy §6.2 allows caching for at most 7 days. A Cron Trigger deletes raw Strava-sourced activity details and streams older than 7 days, keeping only the durable derived daily-load series (ADR 0002) so PMC/CTL history survives. See ${ADR6}.`,
      acceptance: [
        'A daily Cron Trigger deletes raw Strava fields/streams for activities fetched more than 7 days ago',
        'Derived daily-load rows (date, load) are retained and PMC endpoints still return the full history',
        'The sweep is idempotent and logs counts with a request id',
        'Non-Strava sources (Health Connect, FIT, manual) are untouched',
      ],
      testPlan: [
        '`apps/cloud/test/strava.sweep.test.ts` with `STRIDE_NOW` pinned: rows at 6d survive, 8d raw rows removed, daily loads kept',
      ],
      files: ['apps/cloud/src/cron/strava-sweep.ts'],
      dependsOn: ['INTEG-003'],
    },
    {
      key: 'INTEG-006',
      epic: 'INTEG-E2',
      title: 'Enforce STRAVA_VISIBILITY and STRAVA_AI flags at read time',
      phase: 'P2',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `Showing one member's Strava data to the group and feeding it to the AI coach are accepted risks (${ADR6}). Two server flags switch to strict mode without code changes: \`STRAVA_VISIBILITY=group|owner\` and \`STRAVA_AI=on|off\`. Enforcement lives in one place so every read path (feed, stats, coach context) obeys it.`,
      acceptance: [
        'A single `stravaPolicy` helper decides visibility per (viewer, activity) and AI eligibility per activity',
        "With `STRAVA_VISIBILITY=owner`, Strava-sourced activities are omitted from feeds, group stats and other members' views",
        'With `STRAVA_AI=off`, Strava-sourced data is excluded from any coach context builder',
        'Flags default to `group` / `on` and are documented in `wrangler.jsonc` and ADR 0006',
      ],
      testPlan: [
        '`apps/cloud/test/strava.flags.test.ts`: matrix of both flags × owner/other viewer × source',
      ],
      files: ['apps/cloud/src/strava/policy.ts'],
      dependsOn: ['INTEG-001', 'CLOUD-005'],
    },
    {
      key: 'INTEG-007',
      epic: 'INTEG-E2',
      title: 'Strava disconnect, deauthorization and deletion',
      phase: 'P2',
      priority: 'medium',
      size: 'S',
      type: 'feature',
      agent: true,
      context:
        'Users can disconnect Strava from the app, and Strava can deauthorize via webhook. Either way, revoke tokens (`deauthorize` today; `oauth/revoke` and header-only tokens from 2027-06-01) and delete all Strava-derived data within the policy window.',
      acceptance: [
        '`DELETE /v1/connections/strava` revokes the token and deletes tokens plus all Strava-sourced activities',
        'Webhook deauthorization runs the same deletion path',
        'The revoke endpoint path is configurable so the 2027 `oauth/revoke` switch is a config change',
        'A deletion audit row (user, time, counts) is written without retaining the data itself',
      ],
      testPlan: ['`apps/cloud/test/strava.disconnect.test.ts` with a fake revoke endpoint'],
      files: ['apps/cloud/src/routes/connections/strava.ts'],
      dependsOn: ['INTEG-003'],
    },
    {
      key: 'INTEG-008',
      epic: 'INTEG-E2',
      title: 'Strava attribution requirements spec for Android',
      phase: 'P2',
      priority: 'low',
      size: 'XS',
      type: 'docs',
      agent: true,
      context:
        'Any UI showing Strava data must link back with "View on Strava" (`#FC5200`) and show a compliant "Powered by Strava" mark (GOAL.md §4). The API exposes what the client needs to render this.',
      acceptance: [
        'Activity responses include `source` and, for Strava, a `stravaUrl` for the "View on Strava" link',
        '`docs/android/attribution.md` specifies where Android must show "View on Strava" and "Powered by Strava", plus Garmin attribution for Health Connect data originating from Garmin',
      ],
      testPlan: [
        '`apps/cloud/test/activities.ingest.test.ts` asserts `stravaUrl` presence for Strava sources only',
      ],
      files: ['docs/android/attribution.md', 'apps/cloud/src/routes/activities.ts'],
      dependsOn: ['INTEG-001'],
    },
    {
      key: 'INTEG-010',
      epic: 'INTEG-E3',
      title: 'Health Connect reader on Android',
      phase: 'P2',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context:
        "Garmin Connect and Strava both write to Android Health Connect, which is how Garmin data reaches Stride while Garmin's developer program is paused. Read exercise sessions plus HR, distance and speed series, request `READ_HEALTH_DATA_HISTORY` for data older than 30 days and `READ_HEALTH_DATA_IN_BACKGROUND` for WorkManager sync, and upload via INTEG-001.",
      acceptance: [
        'A `HealthConnectRepository` reads `ExerciseSessionRecord` (running types), `HeartRateRecord`, `DistanceRecord`, `SpeedRecord` with a changes token for incremental sync',
        'A periodic WorkManager job uploads new sessions as normalized activities with `source=health_connect` and a stable external id',
        'Only the data types actually used are requested; missing permissions degrade gracefully',
        'Handles Health Connect unavailable / needs-update states',
      ],
      testPlan: [
        'Robolectric tests with a fake `HealthConnectClient` covering initial read, incremental changes token, and permission denial',
        'WorkManager `TestListenableWorkerBuilder` test for the upload worker against a fake API',
      ],
      files: ['android/core/data/src/main/**/healthconnect/*', 'android/core/data/src/test/**'],
      dependsOn: ['ANDF-004', 'INTEG-001'],
    },
    {
      key: 'INTEG-011',
      epic: 'INTEG-E3',
      title: 'Health Connect permission and onboarding UX',
      phase: 'P2',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context:
        'Health Connect permissions need clear rationale screens and a privacy-policy intent handler (`ACTION_SHOW_PERMISSIONS_RATIONALE`). Guide users to enable Garmin Connect → Health Connect sharing.',
      acceptance: [
        'Connections screen shows Health Connect status (available, needs install/update, permissions granted)',
        'Permission request uses the Health Connect contract; rationale activity is declared in the manifest',
        'Help text explains how to turn on Garmin Connect and Strava sharing into Health Connect',
        'Revoking permissions in system settings is reflected on next resume',
      ],
      testPlan: [
        'Robolectric Compose UI tests for each status state',
        'Roborazzi screenshots of the connections states',
      ],
      files: ['android/feature/connections/**', 'android/app/src/main/AndroidManifest.xml'],
      dependsOn: ['INTEG-010', 'ANDF-002'],
    },
    {
      key: 'INTEG-012',
      epic: 'INTEG-E3',
      title: 'Garmin-via-Health-Connect field mapping',
      phase: 'P2',
      priority: 'medium',
      size: 'S',
      type: 'feature',
      agent: true,
      context:
        'Garmin writes sessions, HR, distance, speed, elevation and cadence to Health Connect; Strava writes only time, distance and calories. Map each origin package to the fields it actually provides so metrics use the best available fallback (rTSS → TRIMP → duration, GOAL.md §7).',
      acceptance: [
        'Mapping keyed by `dataOrigin.packageName` (Garmin Connect, Strava, others) documented in code',
        'Activities record the origin app so attribution and dedupe can use it',
        'Server-side metric computation picks the correct load fallback when HR or pace is missing',
      ],
      testPlan: [
        'JVM unit tests with fixture records per origin',
        '`apps/cloud/test/activities.fallback.test.ts`: HR-only and duration-only payloads produce loads via the expected method',
      ],
      files: ['android/core/data/src/main/**/healthconnect/OriginMapping.kt'],
      dependsOn: ['INTEG-010'],
    },
    {
      key: 'INTEG-013',
      epic: 'INTEG-E3',
      title: 'FIT and GPX file import',
      phase: 'P2',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context:
        'Users can import .FIT or .GPX files (Garmin export, other watches). Android picks the file via the Storage Access Framework and uploads it; the Worker parses it (`@garmin/fitsdk` for FIT, a small GPX parser) into streams and ingests it with `source=fit_import`.',
      acceptance: [
        '`POST /v1/activities/import` accepts FIT or GPX up to a documented size limit and returns the created activity',
        'Parsed streams (time, distance, HR, altitude, cadence) feed core metric computation',
        'Re-importing the same file is idempotent (content hash as external id)',
        'Android exposes "Import file" via SAF `OpenDocument` with MIME filters',
      ],
      testPlan: [
        '`apps/cloud/test/import.fit.test.ts` and `import.gpx.test.ts` with committed fixture files',
        'Robolectric test for the import ViewModel with a fake repository',
      ],
      files: [
        'apps/cloud/src/routes/import.ts',
        'apps/cloud/src/parse/*',
        'apps/cloud/test/fixtures/*.fit',
      ],
      dependsOn: ['INTEG-001'],
    },
    {
      key: 'INTEG-014',
      epic: 'INTEG-E1',
      title: 'Cross-source duplicate detection',
      phase: 'P2',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context:
        'The same run often arrives twice: from Strava and from Garmin via Health Connect, or via file import. Detect overlaps per user and keep one canonical activity, preferring the richest source (streams with HR > summary only).',
      acceptance: [
        'Activities for the same user overlapping ≥ 80% in time with distance within 5% are linked as duplicates',
        'A deterministic source preference picks the canonical record; others are hidden from feeds and stats',
        'Deleting the canonical record promotes the next duplicate',
        'Thresholds are constants with tests',
      ],
      testPlan: [
        '`apps/cloud/test/activities.dedupe.test.ts` with fixture pairs (Strava+HC, HC+FIT, non-overlapping)',
      ],
      files: ['apps/cloud/src/activities/dedupe.ts'],
      dependsOn: ['INTEG-001'],
    },
    {
      key: 'INTEG-015',
      epic: 'INTEG-E4',
      title: 'Read runs and wellness from Health Connect in the solo Android app',
      phase: 'Later',
      priority: 'medium',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** INTEG-010 reads Health Connect to upload to the group cloud. The solo app (ADR 0010) can read it on the device instead: no key, works with any watch whose app writes there (Garmin Connect, Coros, Samsung, Pixel Watch), and brings resting HR, HRV and sleep for readiness. Apple Health on iOS is IOS-090.

**Build:** a Health Connect source in \`android/core/data\` that reuses INTEG-010's reader (\`ExerciseSessionRecord\` running types, HR, distance, speed, plus \`RestingHeartRateRecord\`, \`HeartRateVariabilityRmssdRecord\`, \`SleepSessionRecord\`), writes Room rows like the Garmin sync and runs the same recompute. Runs from both Garmin and Health Connect are deduplicated by start time and distance (Garmin wins: it has the FIT file). Choose sources in You → Connections.`,
      acceptance: [
        'Only the record types used are requested; a denied permission disables that part with a message (test)',
        'A run present in Garmin and Health Connect is stored once (test)',
        'Incremental reads use a changes token; a re-sync adds no duplicates (test)',
        'Android CI green (`pnpm check:android`)',
      ],
      testPlan: ['Robolectric tests with a fake `HealthConnectClient`', '`pnpm check:android`'],
      files: [
        'android/core/data/**',
        'android/feature/settings/**',
        'android/app/src/main/AndroidManifest.xml',
      ],
      dependsOn: ['INTEG-010'],
    },
    {
      key: 'INTEG-016',
      epic: 'INTEG-E4',
      title: 'Add Strava as an optional source in the Android and iOS apps',
      phase: 'Later',
      priority: 'low',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Runners without Garmin (Coros, Polar, Apple Watch, phone-only) often have everything in Strava. The web, CLI and API already sync it (\`packages/core/src/strava\`).

**Constraints** (${ADR6}; re-check the live terms first):
- Strava's token exchange needs the app's client secret, and Stride runs no server for the solo apps: like the Garmin key, each runner registers their own Strava API app and pastes the client id and secret, stored in the Keychain / Keystore.
- Read-only scopes; the user's data shown to that user only; raw Strava data kept at most 7 days (the durable daily loads stay, ADR 0002); "View on Strava" and "Powered by Strava" on every Strava-sourced screen.
- Policy §5.3 bars Strava data from AI applications: Strava-sourced activities never enter the coach's context (the same rule as \`STRAVA_AI=off\`), with a test.
- Deduplicate against Garmin and Health Connect by start time and distance.

**Build** the OAuth flow (custom-scheme redirect), the sync (summary + streams) through the shared Kotlin engine for both apps, and the connect screen.`,
      acceptance: [
        "OAuth with the runner's own client id and secret; tokens refresh; disconnect revokes and deletes Strava data (test)",
        'Raw Strava activities older than 7 days are removed on every sync; daily loads stay (test)',
        'Strava-sourced data never reaches the coach (test)',
        'Attribution on every screen that shows Strava data (test)',
        'Android CI green and the iOS workflow green',
      ],
      testPlan: [
        'Shared Kotlin tests for mapping and the 7-day sweep',
        'Robolectric and XCTest coverage of the connect flow with a fake Strava server',
      ],
      files: ['android/core/**', 'android/feature/settings/**', 'ios/Stride/**'],
      dependsOn: ['INTEG-015'],
    },
  ],
};
