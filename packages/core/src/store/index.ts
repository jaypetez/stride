import { randomUUID } from 'node:crypto';
import { chmod, mkdir, readFile, rename, rm, stat, writeFile } from 'node:fs/promises';
import path from 'node:path';
import {
  Activity,
  AthleteProfile,
  CheckInFile,
  DailyLoad,
  PersonalBestEffort,
  type PersonalRecords,
  PlanPreferences,
  type PlanPreferencesInput,
  PlanProgress,
  type PrunedActivityLoad,
  RaceGoal,
  RaceOverride,
  RaceResult,
  type RaceVerdict,
  type ResolvedRaceResult,
  Shoe,
  SyncState,
  TimeTrial,
  TrainingPlan,
  WellnessDay,
} from '@stride/schemas';
import { createLogger } from '../log';
import { buildPersonalRecords, raceEfforts } from '../science/best-efforts';
import { type ActivityDayLoad, otherDistance, strongerLoadMethod } from '../science/pmc';
import { resolveRaceResults } from '../science/race';
import { dedupeWellness, upsertWellnessDay } from '../science/readiness';
import { StravaTokens } from '../strava/types';
import { acquireSyncLock, type SyncLock, withFileLock } from './lock';

export { type SyncLock, SyncLockError } from './lock';

const MS_PER_DAY = 86_400_000;

const log = createLogger('store');

/**
 * Local-first, single-user JSON store under `dataDir` (default `.stride/`).
 *
 * Tokens and the kept illness check-in are written with 0600 permissions. Raw Strava-sourced activity data is
 * subject to a 7-day cache expiry per the Strava API Agreement (see
 * `pruneExpiredStrava`). The derived `daily-loads.json` series is a scientific
 * aggregate (no raw Strava content) and persists durably as the PMC/ACWR source
 * of truth (GOAL.md §7); see `upsertDailyLoads` for how it stays compliant.
 * `race-results.json` (compact race records, RACE-011) also persists past the
 * raw prune; `race-overrides.json` holds the user's race verdicts.
 *
 * Writes are atomic (temp file + rename) and serialized through an in-process
 * mutex so a sync's multi-file read-modify-write cannot interleave with another
 * writer. A cross-process advisory lock (`sync.lock`) guards the same across
 * processes.
 */
export class LocalStore {
  readonly dir: string;
  /** In-process write mutex: all writes chain off this promise, serialized. */
  private writeChain: Promise<unknown> = Promise.resolve();

  constructor(dataDir: string) {
    this.dir = path.resolve(dataDir);
  }

  private file(name: string): string {
    return path.join(this.dir, name);
  }

  private async ensureDir(): Promise<void> {
    await mkdir(this.dir, { recursive: true });
  }

  private async readJson<T>(name: string): Promise<T | null> {
    try {
      const raw = await readFile(this.file(name), 'utf8');
      return JSON.parse(raw) as T;
    } catch (err) {
      if ((err as NodeJS.ErrnoException).code === 'ENOENT') return null;
      throw err;
    }
  }

  /** Serialize a write behind any in-flight writes (see `writeChain`). */
  private enqueueWrite<T>(fn: () => Promise<T>): Promise<T> {
    const run = this.writeChain.then(fn, fn);
    // Keep the chain alive regardless of outcome, without leaking rejections.
    this.writeChain = run.then(
      () => undefined,
      () => undefined,
    );
    return run;
  }

  /**
   * Atomic write: create a unique temp file in the same directory (with the
   * requested mode UP FRONT, so sensitive files are 0600 from creation — no
   * chmod-after race), fsync-free rename over the target (atomic on the same
   * filesystem), and clean up the temp on failure.
   */
  private writeJson(name: string, data: unknown, mode?: number): Promise<void> {
    return this.enqueueWrite(() => this.writeJsonUnqueued(name, data, mode));
  }

  /** The atomic write itself; callers must already hold the write queue. */
  private async writeJsonUnqueued(name: string, data: unknown, mode?: number): Promise<void> {
    await this.ensureDir();
    const file = this.file(name);
    const tmp = this.file(`.${name}.${process.pid}.${randomUUID()}.tmp`);
    const json = `${JSON.stringify(data, null, 2)}\n`;
    try {
      // Exclusive create ('wx') — the random name can't collide, and 'wx'
      // refuses to follow a pre-planted symlink at the temp path. Restrictive
      // mode is applied up front so sensitive files are never briefly loose.
      await writeFile(tmp, json, {
        encoding: 'utf8',
        flag: 'wx',
        ...(mode !== undefined ? { mode } : {}),
      });
      if (mode !== undefined) {
        // Belt-and-suspenders: umask can loosen the create mode; force it.
        await chmod(tmp, mode).catch(() => {
          /* chmod may be a no-op on some filesystems (e.g. Windows) */
        });
      }
      await rename(tmp, file);
    } finally {
      // No-op after a successful rename; cleans up a leftover temp on failure.
      await rm(tmp, { force: true }).catch(() => {});
    }
  }

  /**
   * Acquire the cross-process sync lock (`sync.lock`). Wrap a sync body in
   * `acquire`/`finally`-release so two processes cannot sync concurrently.
   */
  async acquireSyncLock(nowMs: number = Date.now()): Promise<SyncLock> {
    await this.ensureDir();
    return acquireSyncLock(this.file('sync.lock'), nowMs);
  }

  // --- Tokens (sensitive: 0600) ---
  async saveTokens(tokens: StravaTokens): Promise<void> {
    await this.writeJson('tokens.json', tokens, 0o600);
  }

  async loadTokens(): Promise<StravaTokens | null> {
    const raw = await this.readJson('tokens.json');
    return raw ? StravaTokens.parse(raw) : null;
  }

  async deleteTokens(): Promise<void> {
    await rm(this.file('tokens.json'), { force: true });
  }

  // --- Athlete profile ---
  async saveProfile(profile: AthleteProfile): Promise<void> {
    await this.writeJson('profile.json', profile);
  }

  async loadProfile(): Promise<AthleteProfile | null> {
    const raw = await this.readJson('profile.json');
    return raw ? AthleteProfile.parse(raw) : null;
  }

  /**
   * Read-modify-write the profile inside the write queue (#1015), so a sync's
   * new anchors and a screening saved while it ran cannot drop each other. `fn`
   * gets the stored profile (defaults when there is none) and must change only
   * the fields it owns. Returns what was stored.
   */
  async updateProfile(fn: (current: AthleteProfile) => AthleteProfile): Promise<AthleteProfile> {
    return this.enqueueWrite(async () => {
      const next = AthleteProfile.parse(fn((await this.loadProfile()) ?? AthleteProfile.parse({})));
      await this.writeJsonUnqueued('profile.json', next);
      return next;
    });
  }

  // --- Activities (raw Strava-sourced data: 7-day cache limit) ---
  async saveActivities(activities: Activity[]): Promise<void> {
    await this.writeJson('activities.json', activities);
  }

  /**
   * Load stored activities. One corrupt/invalid record must not take every
   * read down with it: invalid records are skipped with a warn log and the
   * rest are returned.
   */
  async loadActivities(): Promise<Activity[]> {
    const raw = await this.readJson<unknown[]>('activities.json');
    if (!raw) return [];
    if (!Array.isArray(raw)) {
      log.warn('activities.json is not an array; ignoring it', {
        file: this.file('activities.json'),
      });
      return [];
    }
    const out: Activity[] = [];
    raw.forEach((a, index) => {
      const parsed = Activity.safeParse(a);
      if (parsed.success) {
        out.push(parsed.data);
      } else {
        const id = (a as { id?: unknown } | null)?.id;
        log.warn('skipping invalid stored activity', {
          index,
          id: typeof id === 'string' ? id : undefined,
          issues: parsed.error.issues.slice(0, 3).map((i) => `${i.path.join('.')}: ${i.message}`),
        });
      }
    });
    return out;
  }

  /**
   * Enforce the Strava 7-day cache limit: drop Strava-sourced activities whose
   * `fetchedAt` is older than `maxAgeDays`. Upload/manual data is retained.
   * Returns the number of activities removed.
   */
  async pruneExpiredStrava(nowMs: number = Date.now(), maxAgeDays = 7): Promise<number> {
    const activities = await this.loadActivities();
    const cutoff = nowMs - maxAgeDays * MS_PER_DAY;
    const kept = activities.filter((a) => {
      if (a.source !== 'strava') return true;
      if (!a.fetchedAt) return false;
      return Date.parse(a.fetchedAt) >= cutoff;
    });
    if (kept.length !== activities.length) await this.saveActivities(kept);
    return activities.length - kept.length;
  }

  // --- Durable daily-load series (GOAL.md §7 source of truth) ---
  async saveDailyLoads(loads: DailyLoad[]): Promise<void> {
    await this.writeJson('daily-loads.json', loads);
  }

  async loadDailyLoads(): Promise<DailyLoad[]> {
    const raw = await this.readJson<unknown[]>('daily-loads.json');
    if (!raw) return [];
    return raw.map((d) => DailyLoad.parse(d));
  }

  /**
   * Merge a freshly recomputed daily-load series into the durable one:
   * recomputed dates overwrite existing entries; all other historical days are
   * preserved (this is what lets the PMC outlive the 7-day raw cache).
   *
   * `recomputed` must cover every activity still in the raw cache (sync passes
   * `toDailyLoads(retained)`), so its `activityIds` are the cached set.
   *
   * `pruned` (#863) are the loads of the activities this sync pruned from the
   * raw cache, computed before the prune. Raw activities expire one by one, so
   * a day can lose one run to the prune while another run of it is still
   * cached; the recompute then sees only the cached run. Such a day keeps the
   * pruned runs' loads in `prunedLoads` and adds them to the recomputed total,
   * every sync, until no cached activity backs the day. An id that is cached
   * again (fetched by a backfill) counts from raw instead, so nothing counts
   * twice. A day that no cached activity backs keeps its total and drops
   * `prunedLoads`.
   *
   * `authoritativeDates` marks dates for which `recomputed` is the source of
   * truth: if a recompute produced NO entry for such a date, the day's cached
   * activities are gone (e.g. its only cached activity was deleted upstream
   * during a reconciliation), so the stale durable entry is DELETED rather than
   * preserved, or cut to its pruned loads when it has some. A normal merge can
   * only ever overwrite a date it contains, never remove one — so without this
   * the phantom load would linger until a rebuild.
   *
   * Compliance: once a day freezes past the raw-retention window
   * (`date < retentionCutoffDate`) its raw Strava activities no longer exist
   * locally, so we drop the `activityIds` we can no longer back with retained
   * data. The derived scalar aggregate (tss/duration/distance) stays. Returns
   * the merged, date-sorted series that was written.
   */
  async upsertDailyLoads(
    recomputed: DailyLoad[],
    retentionCutoffDate: string,
    authoritativeDates?: Iterable<string>,
    pruned: readonly ActivityDayLoad[] = [],
  ): Promise<DailyLoad[]> {
    const existing = await this.loadDailyLoads();
    const byDate = new Map<string, DailyLoad>(existing.map((d) => [d.date, d]));
    const kept = new Map(existing.map((d) => [d.date, d.prunedLoads]));
    const cached = new Set(recomputed.flatMap((d) => d.activityIds));
    const recomputedDates = new Set(recomputed.map((d) => d.date));
    const prunedByDate = new Map<string, Record<string, PrunedActivityLoad>>();
    for (const { id, date, ...load } of pruned) {
      const parts = prunedByDate.get(date) ?? {};
      parts[id] = load;
      prunedByDate.set(date, parts);
    }
    // A day's pruned loads: those it kept plus this sync's, minus any cached again.
    const carried = (date: string): [string, PrunedActivityLoad][] => {
      const parts = { ...kept.get(date), ...prunedByDate.get(date) };
      return Object.keys(parts)
        .filter((id) => !cached.has(id))
        .sort()
        .map((id) => [id, parts[id]]);
    };
    for (const [date, d] of byDate) {
      if (!recomputedDates.has(date) && d.prunedLoads) {
        const { prunedLoads: _, ...frozen } = d;
        byDate.set(date, frozen);
      }
    }
    if (authoritativeDates) {
      for (const date of authoritativeDates) {
        if (recomputedDates.has(date)) continue;
        const parts = carried(date);
        if (parts.length === 0) byDate.delete(date);
        else byDate.set(date, withPrunedLoads(emptyDay(date), parts, false));
      }
    }
    for (const d of recomputed) byDate.set(d.date, withPrunedLoads(d, carried(d.date), true));
    const merged = [...byDate.values()]
      .map((d) =>
        d.date < retentionCutoffDate && d.activityIds.length > 0 ? { ...d, activityIds: [] } : d,
      )
      .sort((a, b) => a.date.localeCompare(b.date));
    await this.saveDailyLoads(merged);
    return merged;
  }

  // --- Race results (RACE-011): durable, outlive the 7-day raw prune ---
  async saveRaceResults(results: RaceResult[]): Promise<void> {
    await this.writeJson('race-results.json', results);
  }

  async loadRaceResults(): Promise<RaceResult[]> {
    const raw = await this.readJson<unknown[]>('race-results.json');
    if (!raw) return [];
    return raw.map((r) => RaceResult.parse(r));
  }

  /**
   * Merge freshly scored race results into the durable set. `recomputed`
   * overwrites existing records by activity id. `authoritativeIds` are the
   * activities that were re-scored this pass (still in the raw cache): one of
   * them with no recomputed record has dropped below the candidate score, so
   * its stale record is removed. `removedIds` (deleted upstream) are always
   * removed. Records for already-pruned activities are preserved: this is what
   * keeps race history past the 7-day raw cache. Returns the merged set,
   * sorted by start.
   */
  async upsertRaceResults(
    recomputed: RaceResult[],
    authoritativeIds: Iterable<string> = [],
    removedIds: Iterable<string> = [],
  ): Promise<RaceResult[]> {
    const byId = new Map((await this.loadRaceResults()).map((r) => [r.activityId, r]));
    const fresh = new Set(recomputed.map((r) => r.activityId));
    for (const id of authoritativeIds) if (!fresh.has(id)) byId.delete(id);
    for (const id of removedIds) byId.delete(id);
    for (const r of recomputed) byId.set(r.activityId, r);
    const merged = [...byId.values()].sort(
      (a, b) => a.startDate.localeCompare(b.startDate) || a.activityId.localeCompare(b.activityId),
    );
    await this.saveRaceResults(merged);
    return merged;
  }

  async loadRaceOverrides(): Promise<RaceOverride[]> {
    const raw = await this.readJson<unknown[]>('race-overrides.json');
    if (!raw) return [];
    return raw.map((o) => RaceOverride.parse(o));
  }

  /**
   * Record the user's verdict on an activity's race status. Overrides live in
   * their own file, are never touched by sync, and always win over the scorer
   * (see {@link resolveRaceResults}).
   */
  async setRaceOverride(
    activityId: string,
    verdict: RaceVerdict,
    nowIso: string = new Date().toISOString(),
  ): Promise<RaceOverride> {
    const override = RaceOverride.parse({ activityId, verdict, setAt: nowIso });
    // Read inside the write queue (#866): two verdicts saved at once must not both start from the old list.
    await this.enqueueWrite(async () => {
      const rest = (await this.loadRaceOverrides()).filter((o) => o.activityId !== activityId);
      const next = [...rest, override].sort((a, b) => a.activityId.localeCompare(b.activityId));
      await this.writeJsonUnqueued('race-overrides.json', next);
    });
    return override;
  }

  /** Remove an override so the scorer's verdict applies again. Returns whether one existed. */
  async clearRaceOverride(activityId: string): Promise<boolean> {
    return this.enqueueWrite(async () => {
      const all = await this.loadRaceOverrides();
      const rest = all.filter((o) => o.activityId !== activityId);
      if (rest.length === all.length) return false;
      await this.writeJsonUnqueued('race-overrides.json', rest);
      return true;
    });
  }

  /** Stored race results with user overrides applied: what surfaces should show. */
  async loadResolvedRaceResults(): Promise<ResolvedRaceResult[]> {
    const [results, overrides] = await Promise.all([
      this.loadRaceResults(),
      this.loadRaceOverrides(),
    ]);
    return resolveRaceResults(results, overrides);
  }

  // --- Best efforts (RACE-013): durable per-activity segment efforts, outlive the raw prune ---
  async loadBestEfforts(): Promise<PersonalBestEffort[]> {
    const raw = await this.readJson<unknown[]>('best-efforts.json');
    if (!raw) return [];
    return raw.map((e) => PersonalBestEffort.parse(e));
  }

  /**
   * Merge freshly computed segment efforts into the durable set, keyed by
   * activity. Every id in `authoritativeIds` (runs re-scanned this pass, still
   * holding streams) has its old efforts replaced by `recomputed`'s; `removedIds`
   * (deleted upstream) are dropped; efforts of already-pruned activities are
   * kept. This is what keeps PR history past the 7-day raw cache.
   */
  async upsertBestEfforts(
    recomputed: PersonalBestEffort[],
    authoritativeIds: Iterable<string> = [],
    removedIds: Iterable<string> = [],
  ): Promise<PersonalBestEffort[]> {
    const drop = new Set([
      ...authoritativeIds,
      ...removedIds,
      ...recomputed.map((e) => e.activityId),
    ]);
    const merged = [
      ...(await this.loadBestEfforts()).filter((e) => !drop.has(e.activityId)),
      ...recomputed,
    ].sort(
      (a, b) =>
        a.startDate.localeCompare(b.startDate) ||
        a.activityId.localeCompare(b.activityId) ||
        a.meters - b.meters,
    );
    await this.writeJson('best-efforts.json', merged);
    return merged;
  }

  /**
   * The personal-records table (RACE-013) as of `asOf`: a fold over the durable
   * segment efforts plus whole-race times from the race results with user
   * overrides applied, so a rejected race stops counting immediately.
   */
  async loadPersonalRecords(asOf: string): Promise<PersonalRecords> {
    const [efforts, races] = await Promise.all([
      this.loadBestEfforts(),
      this.loadResolvedRaceResults(),
    ]);
    return buildPersonalRecords([...efforts, ...raceEfforts(races)], asOf);
  }

  // --- Sync bookkeeping (durable process metadata, no Strava content) ---
  async saveSyncState(state: SyncState): Promise<void> {
    await this.writeJson('meta.json', state);
  }

  async loadSyncState(): Promise<SyncState | null> {
    const raw = await this.readJson('meta.json');
    return raw ? SyncState.parse(raw) : null;
  }

  // --- Training plan & goal ---
  async savePlan(plan: TrainingPlan): Promise<void> {
    await this.writeJson('plan.json', plan);
  }

  /**
   * Save a newly made plan. Its ID is only its start and length, so a plan made
   * for another race on the same day can have the old one's: the old plan's
   * matches and marks are dropped with it (#1167). So is a broken progress
   * file: nothing in it can be used, and it would block every new plan.
   */
  async saveNewPlan(plan: TrainingPlan): Promise<void> {
    await this.enqueueWrite(async () => {
      let drop: boolean;
      try {
        drop = (await this.loadPlanProgress())?.planId === plan.id;
      } catch (err) {
        // The disk refused: the file itself may be fine.
        if ((err as NodeJS.ErrnoException).code !== undefined) throw err;
        log.warn('The old plan progress cannot be read; starting a new one', {
          error: err instanceof Error ? err.name : 'unknown',
        });
        drop = true;
      }
      await this.writeJsonUnqueued('plan.json', plan);
      if (drop) await rm(this.file('plan-progress.json'), { force: true });
    });
  }

  async loadPlan(): Promise<TrainingPlan | null> {
    const raw = await this.readJson('plan.json');
    return raw ? TrainingPlan.parse(raw) : null;
  }

  async saveGoal(goal: RaceGoal): Promise<void> {
    await this.writeJson('goal.json', goal);
  }

  async loadGoal(): Promise<RaceGoal | null> {
    const raw = await this.readJson('goal.json');
    return raw ? RaceGoal.parse(raw) : null;
  }

  /**
   * PLAN-021: the athlete's availability, stored with the goal. A goal saved
   * before preferences existed (or no goal at all) yields the defaults.
   */
  async loadPlanPreferences(): Promise<PlanPreferences> {
    const goal = await this.loadGoal();
    return PlanPreferences.parse(goal?.preferences ?? {});
  }

  /**
   * Save the availability onto the stored goal (validated; defaults filled).
   * Needs a goal: preferences never create one, since a stored goal changes
   * what analyze/next report.
   */
  async savePlanPreferences(prefs: PlanPreferencesInput): Promise<PlanPreferences> {
    const goal = await this.loadGoal();
    if (!goal) throw new Error('Set a goal (stride plan) before saving plan preferences.');
    const preferences = PlanPreferences.parse(prefs);
    await this.saveGoal({ ...goal, preferences });
    return preferences;
  }

  // --- Plan progress (PLAN-030: durable, outlives the 7-day raw prune) ---
  async savePlanProgress(progress: PlanProgress): Promise<void> {
    await this.writeJson('plan-progress.json', PlanProgress.parse(progress));
  }

  /** The stored plan progress, or null when none was written yet. */
  async loadPlanProgress(): Promise<PlanProgress | null> {
    const raw = await this.readJson('plan-progress.json');
    return raw ? PlanProgress.parse(raw) : null;
  }

  /**
   * Read-modify-write the plan progress inside the write queue, so a sync and
   * a concurrent override (`PATCH /plan/progress/:key`) cannot drop each
   * other's change. `fn` may throw to abort without writing. Returns what was stored.
   */
  async updatePlanProgress(
    fn: (current: PlanProgress | null) => PlanProgress,
  ): Promise<PlanProgress> {
    return this.enqueueWrite(async () => {
      const next = PlanProgress.parse(fn(await this.loadPlanProgress()));
      await this.writeJsonUnqueued('plan-progress.json', next);
      return next;
    });
  }

  /**
   * Change the saved plan in place, without a new revision (#1279). `fn` returns
   * null, or its argument, to leave it. No-op without a plan.
   */
  async updatePlan(fn: (plan: TrainingPlan) => TrainingPlan | null): Promise<void> {
    await this.enqueueWrite(async () => {
      const plan = await this.loadPlan();
      const next = plan && fn(plan);
      if (next && next !== plan) {
        await this.writeJsonUnqueued('plan.json', TrainingPlan.parse(next));
      }
    });
  }

  // --- Plan revisions (PLAN-031: a re-plan keeps one level of undo) ---

  /**
   * Save a re-planned plan and its progress, keeping the previous revision as
   * `plan.prev.json` (and `plan-progress.prev.json`) for one level of undo.
   * One queued write, so a concurrent sync cannot interleave.
   */
  async savePlanRevision(
    next: { plan: TrainingPlan; progress: PlanProgress | null },
    prev: { plan: TrainingPlan; progress: PlanProgress | null },
  ): Promise<void> {
    await this.enqueueWrite(async () => {
      await this.writeJsonUnqueued('plan.prev.json', TrainingPlan.parse(prev.plan));
      if (prev.progress) {
        await this.writeJsonUnqueued('plan-progress.prev.json', PlanProgress.parse(prev.progress));
      } else {
        await rm(this.file('plan-progress.prev.json'), { force: true });
      }
      await this.writeJsonUnqueued('plan.json', TrainingPlan.parse(next.plan));
      if (next.progress) {
        await this.writeJsonUnqueued('plan-progress.json', PlanProgress.parse(next.progress));
      }
    });
  }

  /** The revision a re-plan replaced (`plan.prev.json`), or null. */
  async loadPrevPlan(): Promise<{ plan: TrainingPlan; progress: PlanProgress | null } | null> {
    const raw = await this.readJson('plan.prev.json');
    if (!raw) return null;
    const progress = await this.readJson('plan-progress.prev.json');
    return {
      plan: TrainingPlan.parse(raw),
      progress: progress ? PlanProgress.parse(progress) : null,
    };
  }

  /**
   * Undo the last re-plan: restore `plan.prev.json` as the current plan, with
   * the progress `restoreProgress` makes of the copy's and the current one
   * (#1028), and drop the undo copy. Returns the restored plan, or null
   * when there is nothing to undo: no copy, or the saved plan is not the
   * re-plan of it (a new plan was made since: another id or revision).
   * `restorePlan` gives the plan to save for the copy and the current one.
   */
  async undoPlanRevision(
    restoreProgress: (
      plan: TrainingPlan,
      prev: PlanProgress | null,
      current: PlanProgress | null,
    ) => PlanProgress | null,
    restorePlan: (prev: TrainingPlan, current: TrainingPlan) => TrainingPlan = (prev) => prev,
  ): Promise<TrainingPlan | null> {
    return this.enqueueWrite(async () => {
      const [prev, current, currentProgress] = await Promise.all([
        this.loadPrevPlan(),
        this.loadPlan(),
        this.loadPlanProgress(),
      ]);
      if (!prev || !current) return null;
      if (current.id !== prev.plan.id || current.revision !== (prev.plan.revision ?? 1) + 1) {
        return null;
      }
      const plan = restorePlan(prev.plan, current);
      await this.writeJsonUnqueued('plan.json', plan);
      const progress = restoreProgress(plan, prev.progress, currentProgress);
      if (progress) await this.writeJsonUnqueued('plan-progress.json', progress);
      await rm(this.file('plan.prev.json'), { force: true });
      await rm(this.file('plan-progress.prev.json'), { force: true });
      return plan;
    });
  }

  // --- Wellness check-ins (RACE-023: the athlete's own entries, durable) ---
  async saveWellness(days: WellnessDay[]): Promise<void> {
    await this.writeJson('wellness.json', dedupeWellness(days));
  }

  /**
   * Load the wellness check-ins, deduped by date and sorted. Like activities, a
   * corrupt record is skipped with a warn log instead of failing every read.
   */
  async loadWellness(): Promise<WellnessDay[]> {
    const raw = await this.readJson<unknown[]>('wellness.json');
    if (!raw) return [];
    if (!Array.isArray(raw)) {
      log.warn('wellness.json is not an array; ignoring it', { file: this.file('wellness.json') });
      return [];
    }
    const out: WellnessDay[] = [];
    raw.forEach((d, index) => {
      const parsed = WellnessDay.safeParse(d);
      if (parsed.success) out.push(parsed.data);
      else log.warn('skipping invalid stored wellness day', { index });
    });
    return dedupeWellness(out);
  }

  /**
   * Insert or replace the check-in for `day.date` (one per day; the newest
   * entry wins). Read-modify-write runs inside the write queue so two
   * concurrent check-ins cannot drop each other. Returns the stored series.
   */
  async upsertWellness(day: WellnessDay): Promise<WellnessDay[]> {
    const parsed = WellnessDay.parse(day);
    return this.enqueueWrite(async () => {
      const merged = upsertWellnessDay(await this.loadWellness(), parsed);
      await this.writeJsonUnqueued('wellness.json', merged);
      return merged;
    });
  }

  // --- Kept illness check-in (#1279: health data, 0600, in no export) ---
  /**
   * The kept check-in; null without one, `unreadable` when a file is there and
   * cannot be read. That may have been a stop, so nobody may read it as "none".
   */
  async loadCheckIn(): Promise<CheckInFile | null | 'unreadable'> {
    try {
      const raw = await this.readJson('check-in.json');
      // An empty file (`null`) is a broken one, not a missing one: only ENOENT is "none".
      if (raw !== null) return CheckInFile.parse(raw);
      return (await this.hasFile('check-in.json')) ? 'unreadable' : null;
    } catch {
      // Nothing about the file in the log: its text is health data.
      return 'unreadable';
    }
  }

  private async hasFile(name: string): Promise<boolean> {
    try {
      await stat(this.file(name));
      return true;
    } catch (err) {
      if ((err as NodeJS.ErrnoException).code === 'ENOENT') return false;
      throw err;
    }
  }

  /**
   * Read-modify-write the kept check-in inside the write queue, and under a short
   * lock across processes: the CLI must not write over a stop the API just saved.
   * Null deletes it. Readable by the owner only, like the tokens. Returns what is stored.
   */
  async updateCheckIn(
    fn: (current: CheckInFile | null | 'unreadable') => CheckInFile | null | 'unreadable',
  ): Promise<CheckInFile | null | 'unreadable'> {
    return this.enqueueWrite(async () => {
      await this.ensureDir();
      return withFileLock(this.file('check-in.lock'), async () => {
        const current = await this.loadCheckIn();
        const next = fn(current);
        if (next === 'unreadable' || next === current) return next;
        if (next === null) await rm(this.file('check-in.json'), { force: true });
        else await this.writeJsonUnqueued('check-in.json', CheckInFile.parse(next), 0o600);
        return next;
      });
    });
  }

  // --- Time trials (PLAN-003: the athlete's own entries, durable) ---
  /**
   * Load the recorded time trials, oldest first. A store without
   * `time-trials.json` has none; a corrupt record is skipped with a warn log
   * instead of failing every read (like wellness).
   */
  async loadTimeTrials(): Promise<TimeTrial[]> {
    const raw = await this.readJson<unknown[]>('time-trials.json');
    if (!raw) return [];
    if (!Array.isArray(raw)) {
      log.warn('time-trials.json is not an array; ignoring it', {
        file: this.file('time-trials.json'),
      });
      return [];
    }
    const out: TimeTrial[] = [];
    raw.forEach((t, index) => {
      const parsed = TimeTrial.safeParse(t);
      if (parsed.success) out.push(parsed.data);
      else log.warn('skipping invalid stored time trial', { index });
    });
    return sortTimeTrials(out);
  }

  /**
   * Insert or replace a time trial by `id` (the same effort recorded twice is
   * stored once). Runs inside the write queue. Returns the stored list.
   */
  async upsertTimeTrial(trial: TimeTrial): Promise<TimeTrial[]> {
    const parsed = TimeTrial.parse(trial);
    return this.enqueueWrite(async () => {
      const merged = sortTimeTrials([
        ...(await this.loadTimeTrials()).filter((t) => t.id !== parsed.id),
        parsed,
      ]);
      await this.writeJsonUnqueued('time-trials.json', merged);
      return merged;
    });
  }

  // --- Shoe ledger (RACE-021: durable, refreshed and accumulated at sync) ---
  async saveShoes(shoes: Shoe[]): Promise<void> {
    await this.writeJson('shoes.json', shoes);
  }

  /**
   * Load the shoe ledger. A corrupt record is skipped with a warn log instead
   * of failing every read (like activities and wellness).
   */
  async loadShoes(): Promise<Shoe[]> {
    const raw = await this.readJson<unknown[]>('shoes.json');
    if (!raw) return [];
    if (!Array.isArray(raw)) {
      log.warn('shoes.json is not an array; ignoring it', { file: this.file('shoes.json') });
      return [];
    }
    const out: Shoe[] = [];
    raw.forEach((s, index) => {
      const parsed = Shoe.safeParse(s);
      if (parsed.success) out.push(parsed.data);
      else log.warn('skipping invalid stored shoe', { index });
    });
    return out;
  }

  /**
   * Read-modify-write the shoe ledger inside the write queue, so a sync and a
   * concurrent `PATCH /shoes/:id` cannot drop each other's change. `fn` may
   * throw to abort without writing. Returns the stored ledger.
   */
  async updateShoes(fn: (shoes: Shoe[]) => Shoe[]): Promise<Shoe[]> {
    return this.enqueueWrite(async () => {
      const next = fn(await this.loadShoes()).map((s) => Shoe.parse(s));
      await this.writeJsonUnqueued('shoes.json', next);
      return next;
    });
  }

  /** Delete all locally stored data (deauthorization / right-to-delete). */
  async clear(): Promise<void> {
    await rm(this.dir, { recursive: true, force: true });
  }
}

/** Time trials oldest first (by date, then id), the order `time-trials.json` keeps. */
function sortTimeTrials(trials: TimeTrial[]): TimeTrial[] {
  return [...trials].sort((a, b) => a.date.localeCompare(b.date) || a.id.localeCompare(b.id));
}

/** A day with no load yet, to add pruned loads to. */
function emptyDay(date: string): DailyLoad {
  return { date, tss: 0, durationSec: 0, distanceM: 0, method: 'none', activityIds: [] };
}

/**
 * `day` plus the pruned activities' loads (#863). `keep` records them on the
 * day, for a day a cached activity still backs; without parts the day is
 * returned unchanged.
 */
function withPrunedLoads(
  day: DailyLoad,
  parts: [string, PrunedActivityLoad][],
  keep: boolean,
): DailyLoad {
  if (parts.length === 0) return day;
  const sum: DailyLoad = { ...day };
  for (const [, part] of parts) {
    sum.tss += part.tss;
    sum.durationSec += part.durationSec;
    sum.distanceM += part.distanceM;
    Object.assign(sum, otherDistance(sum.otherDistanceM, part.otherDistanceM));
    sum.method = strongerLoadMethod(sum.method, part.method);
  }
  if (keep) sum.prunedLoads = Object.fromEntries(parts);
  return sum;
}
