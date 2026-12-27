import {
  type Activity,
  AthleteProfile,
  type PlanProgressSummary,
  type PrDistance,
  SyncState,
} from '@stride/schemas';
import { forgetOldCheckIn } from './check-in';
import { assertStravaConfigured, localWallClockIso, type StrideConfig } from './config';
import { createLogger } from './log';
import { refreshPlanProgress } from './plan-progress-view';
import { checkpointStoredPlan, type PlanCheckpointRun } from './plan-replan-view';
import { activityRouteFromStreams, isIndoorActivity } from './science/activity-route';
import { toDateKey } from './science/dates';
import {
  type AnchorRecalibration,
  activitySegmentEfforts,
  buildPersonalRecords,
  detectRaceResults,
  type EstimatedAnchors,
  estimateAnchors,
  newPersonalRecords,
  raceEfforts,
  recalibrateAnchorsFromRaces,
  resolveRaceResults,
} from './science/index';
import { toActivityLoads, toDailyLoads } from './science/pmc';
import {
  accumulateShoeDistance,
  applyStravaShoes,
  parseStravaShoes,
  removeActivitiesFromShoes,
  type StravaShoeSummary,
} from './shoes/index';
import type { LocalStore } from './store/index';
import type { FetchLike } from './strava/index';
import { type SleepFn, StravaApiError, StravaClient, StravaRateLimitError } from './strava/index';
import type { RateLimitStatus, StravaTokens } from './strava/types';

const MS_PER_DAY = 86_400_000;
const RETENTION_DAYS = 7;
const RUN_TYPES = new Set(['run', 'trail_run', 'treadmill_run']);

/**
 * An incremental sync lists activities from this long before the watermark, so a
 * run uploaded days after it was done is still found (#1026). Not longer than
 * {@link RETENTION_DAYS}: everything in the window is then still cached if an
 * earlier sync saw it, and no day whose raw has expired is counted again.
 */
const INCREMENTAL_OVERLAP_SEC = RETENTION_DAYS * 24 * 60 * 60;
/** Cached activities this close to the watermark are refreshed, to catch late edits. */
const REFRESH_OVERLAP_MS = MS_PER_DAY;
const DEFAULT_BACKFILL_PAGES = 20;
/**
 * The page budget of one incremental sync. Paging stops at the first short page,
 * so a normal sync still makes one list call. The budget must cover the whole gap
 * since the watermark: a sync that stops early starts from the same place next
 * time, whichever order Strava lists in, and would never catch up (#1053).
 */
const DEFAULT_INCREMENTAL_PAGES = DEFAULT_BACKFILL_PAGES;
const DEFAULT_ENRICH_COUNT = 15;

const log = createLogger('sync');

export type SyncMode = 'incremental' | 'backfill' | 'rebuild';

export interface SyncResult {
  fetched: number;
  enriched: number;
  total: number;
  pruned: number;
  /** Which strategy ran this pass. */
  mode: SyncMode;
  /** Number of durable daily-load days recomputed and upserted this pass. */
  daysUpdated: number;
  /** Raw activities removed by deletion reconciliation. */
  deleted: number;
  /** Shoes in the durable shoe ledger after this pass (RACE-021). */
  shoes: number;
  anchors?: EstimatedAnchors;
  /** Durable race results that are races after user overrides (RACE-011). */
  races: number;
  /** Distances whose personal record changed this pass (RACE-013), shortest first. */
  newPrs: PrDistance[];
  /** Set when a race beat the VDOT anchor, or a finished break lowered it, this pass. */
  anchorRecalibration?: AnchorRecalibration;
  /** The saved plan's progress after this pass (PLAN-030); absent with no saved plan. */
  planProgress?: PlanProgressSummary;
  /**
   * The saved plan's VDOT checkpoint this pass (PLAN-032); absent with no
   * saved plan. A raise is applied and saved (re-planned from today).
   */
  planCheckpoint?: PlanCheckpointRun;
  rateLimit?: RateLimitStatus;
}

export interface SyncParams {
  store: LocalStore;
  config: StrideConfig;
  pages?: number;
  enrichCount?: number;
  fetchedAt?: string;
  nowMs?: number;
  onRateLimit?: () => void;
  /** Force a full re-download and wholesale rebuild of the durable series. */
  rebuild?: boolean;
  /** Force a (further) history backfill regardless of the stored watermark. */
  backfill?: boolean;
  /** Opt into deletion reconciliation on an incremental sync. */
  reconcile?: boolean;
  /** Test seams for the Strava client (offline tests inject these). */
  fetchImpl?: FetchLike;
  sleep?: SleepFn;
  nowSec?: () => number;
}

function resolveMode(params: SyncParams, state: SyncState): SyncMode {
  if (params.rebuild) return 'rebuild';
  if (params.backfill) return 'backfill';
  if (!state.lastSyncedAt || !state.backfillComplete) return 'backfill';
  return 'incremental';
}

/** Whether Strava can have streams for this activity: a recorded run, not a manual entry. */
function hasStreams(a: Activity): boolean {
  return RUN_TYPES.has(a.sportType) && !a.manual;
}

function oldestStartEpochSec(activities: Activity[]): number | undefined {
  let min: number | undefined;
  for (const a of activities) {
    const t = Date.parse(a.startDate);
    if (Number.isFinite(t) && (min === undefined || t < min)) min = t;
  }
  return min === undefined ? undefined : Math.floor(min / 1000);
}

/**
 * Import activities from Strava into the local store and refresh the durable
 * daily-load series that is the single source of truth for the PMC/ACWR
 * (GOAL.md §7). The flow is deliberately ordered so a day's *derived* aggregate
 * is persisted durably before its *raw* Strava data is pruned at the 7-day
 * cache limit (GOAL.md §4):
 *
 *   1. migration-seed the durable series from existing raw (upgrade safety);
 *   2. fetch (backfill newest→oldest, incremental via `after`, or rebuild);
 *   3. enrich recent runs with streams (run-only, budgeted; a run whose streams
 *      a rate limit skipped is tried again while it is cached) and simplify the
 *      GPS stream into the stored route (MAP-030); fetch the shoe
 *      list from `/athlete` (best-effort);
 *   4. merge into retained raw (preserving prior streams and routes) + prune
 *      raw > 7 days (the route goes with its activity);
 *   5. reconcile deletions within the fetched window (backfill/rebuild/opt-in),
 *      then update the durable shoe ledger (RACE-021);
 *   6. recompute + upsert the durable daily-load series, then score races and
 *      upsert the durable race results (overrides untouched) and recalibrate
 *      anchors from a race that beats them;
 *   6d. match the retained activities to the saved plan's sessions and store
 *       the plan progress durably (PLAN-030; overrides untouched);
 *   7. persist the watermark / backfill state.
 *
 * The whole body runs under a cross-process advisory lock.
 */
export async function syncStrava(params: SyncParams): Promise<SyncResult> {
  const { store, config } = params;
  assertStravaConfigured(config);
  const tokens = await store.loadTokens();
  if (!tokens) throw new Error('Not connected to Strava. Run `stride connect` first.');

  const nowMs = params.nowMs ?? Date.now();
  const lock = await store.acquireSyncLock(nowMs);
  try {
    return await runSync(params, tokens, nowMs);
  } finally {
    await lock.release();
  }
}

async function runSync(
  params: SyncParams,
  tokens: StravaTokens,
  nowMs: number,
): Promise<SyncResult> {
  const { store, config } = params;

  const client = new StravaClient({
    config: config.strava,
    tokens,
    onTokensRefreshed: (t) => store.saveTokens(t),
    fetchImpl: params.fetchImpl,
    sleep: params.sleep,
    now: params.nowSec,
  });

  const fetchedAt = params.fetchedAt ?? new Date(nowMs).toISOString();
  // The athlete's local "today", as the dates of runs and plan sessions are
  // (#864, #1054); `fetchedAt` stays the true UTC timestamp.
  const todayIso = params.fetchedAt ?? localWallClockIso(nowMs);
  const profile = (await store.loadProfile()) ?? AthleteProfile.parse({});
  const state = (await store.loadSyncState()) ?? SyncState.parse({});
  const mode = resolveMode(params, state);

  // (1) Migration seed: an existing user upgrading has raw activities but no
  // durable series yet. Derive it BEFORE any prune so the PMC never collapses
  // to zero on the first post-upgrade sync.
  const existingRaw = await store.loadActivities();
  if (mode !== 'rebuild') {
    const existingDaily = await store.loadDailyLoads();
    if (existingDaily.length === 0 && existingRaw.length > 0) {
      await store.saveDailyLoads(toDailyLoads(existingRaw, profile));
    }
  }

  // (2) Fetch.
  const fetch = await fetchActivities(client, params, state, mode, fetchedAt);

  // (2b) An incremental list reaches back a week. Of its older part, take only
  // what is new or still lacks streams (a rate limit skipped them, #1027).
  const cached = new Map(existingRaw.map((a) => [a.id, a]));
  const refreshFromMs =
    mode === 'incremental' && state.lastSyncedAt
      ? Date.parse(state.lastSyncedAt) - REFRESH_OVERLAP_MS
      : Number.NEGATIVE_INFINITY;
  const isSettled = (a: Activity) => Date.parse(a.startDate) <= refreshFromMs && cached.has(a.id);
  const summaries = fetch.summaries.filter(
    (a) => !isSettled(a) || (hasStreams(a) && !cached.get(a.id)?.streams),
  );

  // (3) Enrich recent runs with streams (run-only, budgeted). Degrade on limit.
  const enrichCount = params.enrichCount ?? DEFAULT_ENRICH_COUNT;
  const toEnrich = summaries
    .filter(hasStreams)
    .sort((a, b) => Date.parse(b.startDate) - Date.parse(a.startDate))
    .slice(0, enrichCount);
  let enriched = 0;
  let rateLimited = fetch.rateLimited;
  for (const activity of toEnrich) {
    try {
      const { latlng, ...streams } = await client.getActivityStreams(activity.id);
      // MAP-030: simplify the GPS stream into the stored route (core, MAP-001)
      // and drop the raw fixes. No stream: the summary line stays the fallback.
      const route = isIndoorActivity(activity)
        ? null
        : activityRouteFromStreams({ ...streams, latlng });
      if (route) activity.route = route;
      activity.streams = streams;
      enriched++;
    } catch (err) {
      if (err instanceof StravaRateLimitError) {
        rateLimited = true;
        params.onRateLimit?.();
        break;
      }
      // Strava has no streams for this run (a manual entry, or one deleted since
      // the list call): keep its summary, never fail the sync over it (#1013).
      if (err instanceof StravaApiError && err.statusCode === 404) {
        log.debug('no streams for this activity; keeping its summary', { id: activity.id });
        continue;
      }
      throw err;
    }
  }
  if (fetch.rateLimited) params.onRateLimit?.();

  // (3b) Shoe list (RACE-021) from `/athlete`, best-effort: a failure here
  // (rate limit, network) must never fail the sync. The ledger then keeps its
  // last shoe list and still accumulates runs for known shoes.
  const stravaShoes = rateLimited ? undefined : await fetchStravaShoes(client);

  // (4) Merge new summaries into retained raw (preserving prior streams) and
  // enforce the 7-day raw cache limit.
  const startRaw = mode === 'rebuild' ? [] : existingRaw;
  const byId = new Map(startRaw.map((a) => [a.id, a]));
  for (const activity of summaries) {
    // Still without streams: keep the cached copy, so its 7 days are not extended.
    if (isSettled(activity) && !activity.streams) continue;
    const prev = byId.get(activity.id);
    byId.set(activity.id, {
      ...activity,
      streams: activity.streams ?? prev?.streams,
      // The route lives (and expires) with the cached activity (MAP-030).
      route: activity.route ?? prev?.route,
    });
  }
  const merged = [...byId.values()];
  await store.saveActivities(merged);
  const pruned = await store.pruneExpiredStrava(nowMs, RETENTION_DAYS);

  // (4b) The pruned activities' own loads, computed from the raw before it is
  // gone (#863). Raw expires one activity at a time, so a day can lose one run
  // while another run of it is still cached; the upsert below adds these back
  // to the day the recompute rebuilds from the cached run alone.
  let retained = await store.loadActivities();
  const retainedIds = new Set(retained.map((a) => a.id));
  const prunedLoads =
    pruned > 0
      ? toActivityLoads(
          merged.filter((a) => !retainedIds.has(a.id)),
          profile,
        )
      : [];

  // (5) Deletion reconciliation: within the fetched date range, retained raw
  // Strava activities Strava no longer returns were deleted upstream — remove
  // them so the durable series can't count phantom load.
  let deleted = 0;
  // Dates that lost an activity to reconciliation: the recomputed series is
  // authoritative for these so a fully-emptied day is dropped, not left stale.
  const deletedDates = new Set<string>();
  const deletedIds = new Set<string>();
  const doReconcile = mode === 'backfill' || mode === 'rebuild' || params.reconcile === true;
  if (doReconcile && fetch.summaries.length > 0) {
    const fetchedIds = new Set(fetch.summaries.map((a) => a.id));
    let minStart = fetch.summaries[0].startDate;
    let maxStart = fetch.summaries[0].startDate;
    for (const a of fetch.summaries) {
      if (a.startDate < minStart) minStart = a.startDate;
      if (a.startDate > maxStart) maxStart = a.startDate;
    }
    const kept = retained.filter((a) => {
      if (a.source !== 'strava') return true; // Only reconcile Strava-sourced data.
      if (a.startDate < minStart || a.startDate > maxStart) return true; // Outside window.
      const keep = fetchedIds.has(a.id); // In window: keep only if Strava still has it.
      if (!keep) {
        deletedDates.add(toDateKey(a.startDateLocal ?? a.startDate));
        deletedIds.add(a.id);
      }
      return keep;
    });
    deleted = retained.length - kept.length;
    if (deleted > 0) {
      await store.saveActivities(kept);
      retained = kept;
    }
  }

  // (5b) Shoe ledger (RACE-021): refresh the shoe list from Strava, count every
  // retained activity into its shoe (keyed by activity id, so re-syncing never
  // double-counts), and un-count activities deleted upstream. This runs before
  // the next prune, so each run is in the durable ledger before its raw expires.
  const ledger = await store.updateShoes((shoes) => {
    const refreshed = stravaShoes ? applyStravaShoes(shoes, stravaShoes, fetchedAt) : shoes;
    return removeActivitiesFromShoes(accumulateShoeDistance(refreshed, retained), deletedIds);
  });

  // (6) Recompute + upsert the durable daily-load series. ORDERING IS
  // LOAD-BEARING: this runs every sync for every still-live day, so a day's
  // durable entry is current before its raw data expires.
  const recomputed = toDailyLoads(retained, profile);
  const retentionCutoff = toDateKey(new Date(nowMs - RETENTION_DAYS * MS_PER_DAY).toISOString());
  if (mode === 'rebuild' && fetch.reachedEnd && !fetch.rateLimited) {
    // Rebuild replaces the durable series wholesale from the re-downloaded raw —
    // but ONLY when the fetch actually COMPLETED. A rebuild truncated by a rate
    // limit (or page budget) has re-downloaded just the newest slice, so a
    // wholesale replace would wipe months of older durable history. In that case
    // fall through to the safe merge below, which preserves existing days.
    const durable = recomputed
      .map((d) =>
        d.date < retentionCutoff && d.activityIds.length > 0 ? { ...d, activityIds: [] } : d,
      )
      .sort((a, b) => a.date.localeCompare(b.date));
    await store.saveDailyLoads(durable);
  } else {
    // Deleted dates are authoritative: if a reconciled day has no remaining
    // load, drop its stale durable entry instead of preserving phantom TSS.
    await store.upsertDailyLoads(
      recomputed,
      retentionCutoff,
      deletedDates.size > 0 ? deletedDates : undefined,
      prunedLoads,
    );
  }

  // Fill in missing anchors from the freshly merged data (unchanged behavior).
  let anchors: EstimatedAnchors | undefined;
  let currentProfile = profile;
  if (!profile.thresholdSpeedMps || !profile.lthr) {
    const estimated = estimateAnchors(merged);
    anchors = estimated;
    // Filled into the profile as it is NOW, not as it was when the sync started:
    // a screening or an edit saved meanwhile must survive (#1015).
    currentProfile = await store.updateProfile((stored) => ({
      ...stored,
      // PLAN-004: a stored threshold pace wins over the VDOT, so never fill it
      // from a training estimate when the athlete already set a VDOT.
      thresholdSpeedMps:
        stored.thresholdSpeedMps ?? (stored.vdot ? undefined : estimated.thresholdSpeedMps),
      vdot: stored.vdot ?? estimated.vdot,
      maxHr: stored.maxHr ?? estimated.maxHr,
      lthr: stored.lthr ?? estimated.lthr,
      anchorsUpdatedAt: fetchedAt,
      updatedAt: fetchedAt,
    }));
  }

  // (6b) Race detection (RACE-011). Score every still-retained run and persist
  // the compact RaceResult records durably BEFORE their raw data expires, the
  // same ordering argument as the daily loads. Every retained id is
  // authoritative, runs or not: a run changed to a ride has no result (#1152);
  // records for pruned activities are kept; reconciled deletions are dropped.
  // User overrides live in their own file and are never written here.
  const priorResults = await store.loadRaceResults();
  const overrides = await store.loadRaceOverrides();
  const raceResults = await store.upsertRaceResults(
    detectRaceResults(
      retained,
      {
        profile: currentProfile,
        raceResults: priorResults,
        overriddenIds: overrides.map((o) => o.activityId),
      },
      fetchedAt,
    ),
    retained.map((a) => a.id),
    deletedIds,
  );
  const resolvedRaces = resolveRaceResults(raceResults, overrides);

  // (6c) Personal records (RACE-013). Store each streamed run's per-distance
  // segment efforts durably before the raw streams expire, then fold the PR
  // table before/after to report which distances got a new PR this pass.
  // Skipped entirely (no file I/O) when nothing could have changed: no
  // streamed runs, no other sport (it may have been a run before, #1152), no
  // deletions and an unchanged race-result set.
  const streamed = retained.filter((a) => RUN_TYPES.has(a.sportType) && a.streams?.distance);
  const notRuns = retained.filter((a) => !RUN_TYPES.has(a.sportType));
  const effortsChanged = streamed.length > 0 || notRuns.length > 0 || deletedIds.size > 0;
  const racesChanged = JSON.stringify(priorResults) !== JSON.stringify(raceResults);
  let newPrs: PrDistance[] = [];
  if (effortsChanged || racesChanged) {
    const priorEfforts = await store.loadBestEfforts();
    const prsBefore = buildPersonalRecords(
      [...priorEfforts, ...raceEfforts(resolveRaceResults(priorResults, overrides))],
      todayIso,
    );
    const efforts = effortsChanged
      ? await store.upsertBestEfforts(
          streamed.flatMap(activitySegmentEfforts),
          [...streamed, ...notRuns].map((a) => a.id),
          deletedIds,
        )
      : priorEfforts;
    const prsAfter = buildPersonalRecords([...efforts, ...raceEfforts(resolvedRaces)], todayIso);
    newPrs = newPersonalRecords(prsBefore, prsAfter);
  }

  // A race that beats the current VDOT anchor, or a finished break (DRF4
  // Table 9.1), recalibrates it (documented in `recalibrateAnchorsFromRaces`:
  // recent, confirmed-after-overrides races; breaks from the durable loads).
  currentProfile = (await store.loadProfile()) ?? currentProfile;
  const recalibration = recalibrateAnchorsFromRaces(
    currentProfile,
    resolvedRaces,
    todayIso,
    await store.loadDailyLoads(),
  );
  if (recalibration) {
    currentProfile = await store.updateProfile((stored) => ({
      ...stored,
      vdot: recalibration.vdot,
      thresholdSpeedMps: recalibration.thresholdSpeedMps,
      anchorsUpdatedAt: fetchedAt,
      updatedAt: fetchedAt,
    }));
  }

  // (6d) Plan progress (PLAN-030). Match the retained runs to the saved plan
  // and store each match durably BEFORE its raw activity expires (same
  // ordering argument as above). Matches of already-pruned activities are
  // kept; reconciled deletions are dropped; user overrides always win.
  const planProgress = await refreshPlanProgress(store, {
    nowIso: todayIso,
    activities: retained,
    profile: currentProfile,
    removedActivityIds: deletedIds,
  });

  // (6d') #1279: a kept illness goes once it is over and nothing waits for it.
  try {
    await forgetOldCheckIn(store, todayIso);
  } catch (err) {
    log.warn('An old check-in could not be deleted', {
      error: (err as NodeJS.ErrnoException).code,
    });
  }

  // (6e) VDOT checkpoint (PLAN-032): with the progress and races now stored,
  // decide whether the plan's training VDOT changes; a raise re-plans from
  // today (no more often than every third week). Never fails the sync.
  let planCheckpoint: PlanCheckpointRun | null = null;
  if (planProgress) {
    try {
      planCheckpoint = await checkpointStoredPlan(store, todayIso, config);
    } catch (err) {
      log.warn('VDOT checkpoint failed; the plan is unchanged', {
        error: err instanceof Error ? err.message : String(err),
      });
    }
  }

  // (7) Persist the watermark / backfill state.
  // Incremental: ANY stop before the end (rate limit OR the page budget running
  // out) leaves unseen activities after the watermark. Backfill/rebuild: only a
  // rate-limit stop is "truncated" (a spent page budget completes the pass).
  const truncated = mode === 'incremental' ? !fetch.reachedEnd : rateLimited && !fetch.reachedEnd;
  // A resumed backfill only looked OLDER than its cursor, so it has not seen the
  // activities since the prior watermark either (#1014).
  const resumed = mode === 'backfill' && backfillBefore(state) !== undefined;
  const keepWatermark = resumed || (mode === 'incremental' && truncated);
  const nextState = SyncState.parse({
    ...state,
    // A truncated incremental fetch left a gap between the prior watermark and
    // now. Advancing `lastSyncedAt` to `fetchedAt` would orphan those activities
    // (the next `after` cursor would skip past them), so keep the PRIOR
    // watermark on truncation and re-fetch the gap next run.
    lastSyncedAt: keepWatermark ? state.lastSyncedAt : fetchedAt,
    athleteId: tokens.athleteId ?? state.athleteId,
    lastReconcileAt: doReconcile ? fetchedAt : state.lastReconcileAt,
  });
  if (mode === 'incremental') {
    // Incremental doesn't change backfill progress.
  } else if (truncated) {
    // Backfill/rebuild truncated by a rate limit: stay incomplete and record a
    // resume cursor (oldest fetched start) so the next run continues older.
    nextState.backfillComplete = false;
    const cursor = oldestStartEpochSec(fetch.summaries);
    if (cursor !== undefined) nextState.backfillCursor = String(cursor);
  } else {
    // Backfill/rebuild finished (short page or page budget hit): mark complete.
    nextState.backfillComplete = true;
    nextState.backfillCursor = undefined;
  }
  await store.saveSyncState(nextState);

  return {
    fetched: summaries.length,
    enriched,
    total: retained.length,
    pruned,
    mode,
    daysUpdated: recomputed.length,
    deleted,
    shoes: ledger.length,
    anchors,
    races: resolvedRaces.filter((r) => r.isRace).length,
    newPrs,
    anchorRecalibration: recalibration ?? undefined,
    ...(planProgress ? { planProgress } : {}),
    ...(planCheckpoint ? { planCheckpoint } : {}),
    rateLimit: client.getRateLimitStatus(),
  };
}

/** Strava's shoe list from `/athlete`, or undefined when it can't be had. */
async function fetchStravaShoes(client: StravaClient): Promise<StravaShoeSummary[] | undefined> {
  try {
    return parseStravaShoes(await client.getAthlete());
  } catch (err) {
    log.warn('could not refresh the shoe list from Strava; keeping the stored one', {
      error: err instanceof Error ? err.name : 'unknown',
    });
    return undefined;
  }
}

/** The `before` bound (epoch seconds) a truncated backfill resumes from, if one is stored. */
function backfillBefore(state: SyncState): number | undefined {
  const before = state.backfillCursor ? Number(state.backfillCursor) : undefined;
  return Number.isFinite(before) ? before : undefined;
}

interface FetchOutcome {
  summaries: Activity[];
  rateLimited: boolean;
  reachedEnd: boolean;
}

async function fetchActivities(
  client: StravaClient,
  params: SyncParams,
  state: SyncState,
  mode: SyncMode,
  fetchedAt: string,
): Promise<FetchOutcome> {
  if (mode === 'incremental') {
    const watermarkSec = state.lastSyncedAt ? Math.floor(Date.parse(state.lastSyncedAt) / 1000) : 0;
    const after = Math.max(0, watermarkSec - INCREMENTAL_OVERLAP_SEC);
    const result = await client.listAllActivities({
      after: after > 0 ? after : undefined,
      maxPages: params.pages ?? DEFAULT_INCREMENTAL_PAGES,
      fetchedAt,
    });
    return {
      summaries: result.activities,
      rateLimited: result.rateLimited,
      reachedEnd: result.reachedEnd,
    };
  }

  // backfill or rebuild: page newest→oldest. Resume from a persisted cursor
  // (unless rebuilding, which always starts fresh).
  const result = await client.listAllActivities({
    before: mode === 'backfill' ? backfillBefore(state) : undefined,
    maxPages: params.pages ?? DEFAULT_BACKFILL_PAGES,
    fetchedAt,
  });
  return {
    summaries: result.activities,
    rateLimited: result.rateLimited,
    reachedEnd: result.reachedEnd,
  };
}
