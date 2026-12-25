# 0006. Data sources for Stride Groups, and the accepted Strava risk

- Status: Accepted
- Date: 2026-11-01

## Context
Stride Groups needs workouts from the tools runners already use: Strava and
Garmin first. Research on 2026-11-01 found:

- **Strava API Agreement / Policy (2026-06-01):**
  - A user's Strava data may only be displayed to that user.
  - Policy §5.3 bans use "in connection with … any AI Application", including
    "ingestion into a context window".
  - §6.2 caps the cache at 7 days.
  - New apps get 1 athlete and can self-upgrade to 10.
  - These terms bind any API app. Distributing outside the Play Store does not
    change them.
- **Garmin Connect Developer Program:** paused new sign-ups in 2026, with no reopening date.
- **Android Health Connect:**
  - Garmin Connect writes exercise sessions, heart rate, distance, speed,
    elevation and cadence to it.
  - Strava writes time, distance and calories.
  - A third-party app can read these with per-type user permission.
- **.FIT / .GPX files:** always available from both ecosystems.

The maintainer reviewed these findings and chose to integrate Strava directly,
share activities within groups, and use the AI coach on all data, as a
**knowingly accepted risk** for a small private friends group.

## Decision
Sources, in order of build:
1. **Strava** OAuth + webhooks, server-side on the Worker. This reuses
   `packages/core/src/strava/{oauth,client}.ts`, keeps the host configurable for
   `api-v3.strava.com` (2027-01-04), and prepares for header-only tokens and
   `oauth/revoke` (2027-06-01).
2. **Health Connect** on Android. Garmin data arrives this way until a direct
   Garmin API is possible (parked).
3. **.FIT / .GPX import.**

All sources normalize into one ingestion API and dedupe across sources.

Two server flags make strict compliance a configuration change, not a rewrite:

| Flag | `group` / `on` (default) | `owner` / `off` (strict) |
|---|---|---|
| `STRAVA_VISIBILITY` | Strava-sourced activities visible to the owner's groups | visible to the owner only |
| `STRAVA_AI` | Strava-sourced data may enter coach context | excluded via `filterForAi()` |

Both are enforced in the authorization policy module (ADR 0009) and tested
under both values. The 7-day raw-cache sweep and the durable derived
daily-load series (ADR 0002) still apply. "View on Strava" / "Powered by
Strava" attribution is shown on Strava-sourced activities.

## Consequences
- Strava may revoke API access. Flipping both flags to strict mode is the
  first response; Health Connect and FIT remain as sources.
- Before any public or larger-scale launch, re-verify the live terms and ask
  Strava for written guidance (parked issue).
- This is not legal advice.

## Addendum (2026-11-01): Garmin reopened
On 2026-10-21 Garmin reopened its Connect Developer Program with three tiers:
**Personal**, Starter and Enterprise. The Personal API key is free and
personal-use only. The Solo Garmin MVP uses it directly from the device
(ADR 0010). Group mode serves multiple users, so it would need the
**Starter** tier rather than Personal keys. Until then, Health Connect and FIT
import remain the group-mode Garmin path.

## Addendum (2026-12-21): Health Connect in the solo Android app
The solo app reads Health Connect on the phone (INTEG-015, #884), for watches Garmin doesn't cover. Nothing is
uploaded: the group-mode upload (#245) is separate and not started. The rules:
- Off by default and read-only, with a permission for each type Stride reads and no others. Garmin stays the main
  source (ADR 0010).
- A run in both is stored once, in either arrival order, and Garmin's wins because it has the FIT file. Of two apps'
  records of one run, the one with more data wins. The matching is `HealthImport` in `core:shared`.
- Resting HR, HRV and sleep fill only the values Garmin has none for. `daily_wellness.health_connect_fields` (schema
  v7) lists them, so later edits and deletions never touch Garmin's.
- A changes token makes reads incremental. An expired one (30 days) means a full read of the sync window.

## Addendum (2026-12-22): Apple Health in the solo iOS app
The iPhone and iPad app reads Apple Health (HealthKit) on the device (IOS-090, #737), for Apple Watch runs, which
reach Apple Health with their GPS route and heart rate. Garmin Connect writes its workouts to Apple Health without the
route and the full heart-rate series, so Apple Health is a second source, not a Garmin replacement. The rules follow
the Health Connect addendum:
- Off by default and read-only: workouts, workout routes, heart rate, walking and running distance, resting heart rate
  and VO2max, asked for only when the runner turns it on in You. No health data in iCloud (the database is excluded
  from backups) and none used for ads (App Review 5.1.3).
- Runs are matched by `AppleHealthImport` in `core:shared`, on top of `HealthImport`: Garmin's and an imported FIT
  file's copy win, in either arrival order, and of two health copies the richer one. Source `APPLE_HEALTH`.
- Resting HR fills only the days Garmin has none for. iOS keeps Room schema v6 for now: a day only Apple Health has
  is its own `daily_wellness` row (source `APPLE_HEALTH`), and a Garmin value is never overwritten.
- Reads are incremental from two days before the last read that found workouts, and cover the whole window again when
  it gets longer. A stored run HealthKit no longer lists is deleted; an empty list deletes nothing. HealthKit
  background delivery (hourly at best) starts a read.
