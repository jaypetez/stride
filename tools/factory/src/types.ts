/**
 * Backlog-as-code data model for the Stride "software factory".
 *
 * Every GitHub issue, epic, label, milestone and Project the factory manages is
 * declared in `src/backlog/*.ts` using these types. The seeder (`seed.ts`) makes
 * GitHub match this data idempotently; the dispatcher (`next.ts`) reads GitHub
 * back to pick the next unblocked issue for an agent.
 */

/**
 * Delivery phases, in dispatch order. Each maps to a GitHub milestone and ends in
 * a demoable slice. `MVP` is the solo app v1 and `Next` the solo work after it;
 * `P0`–`P6` and `Later` are Stride Groups, parked (see `projects.ts`).
 */
export const PHASES = ['MVP', 'Next', 'P0', 'P1', 'P2', 'P3', 'P4', 'P5', 'P6', 'Later'] as const;
export type Phase = (typeof PHASES)[number];

export const PHASE_TITLES: Record<Phase, string> = {
  MVP: 'MVP — Solo app (Android, iOS, web)',
  Next: 'Next — Solo after v1',
  P0: 'P0 — Foundations',
  P1: 'P1 — Walking skeleton',
  P2: 'P2 — Activities & integrations',
  P3: 'P3 — Programs & stats',
  P4: 'P4 — Chat & push',
  P5: 'P5 — AI coach',
  P6: 'P6 — Hardening & v0.1 APK',
  Later: 'Later — Parked',
};

export const PHASE_DESCRIPTIONS: Record<Phase, string> = {
  MVP: 'Solo app v1: single-user, local-first Android and iOS apps (your own Garmin Personal API key, sync and the engine on device) plus the web dashboard, CLI, API and MCP server. No backend, no groups (ADR 0010, ADR 0012).',
  Next: 'Solo work after v1, before the parked Groups phases: more data sources on the phones (Health Connect, Apple Health, Strava), watch and widget surfaces, and the App Store listing decision.',
  P0: 'Docs, ADRs, CI gate, scaffolds (cloud Worker, Android project), auth spike, human-only account setup.',
  P1: 'Sign in on Android → create a group → invite a friend → see the member list, against local `wrangler dev`.',
  P2: 'Strava, Health Connect (Garmin) and FIT/GPX activities flow into a group feed with comments and reactions.',
  P3: 'A group trains on a shared marathon program; VO2max/VDOT, PMC and zone charts per member.',
  P4: 'Real-time group chat over Durable Objects with FCM push notifications.',
  P5: 'The AI coach explains workouts and plans and answers @coach in group chat.',
  P6: 'Security hardening, legal pages, observability, and a signed v0.1 APK on GitHub Releases.',
  Later: 'Parked: photos in chat, Play Store publication, direct Garmin API.',
};

/**
 * Earlier milestone titles of a phase. The seeder renames a milestone found under
 * one of these instead of creating a second milestone for the phase.
 */
export const PHASE_LEGACY_TITLES: Partial<Record<Phase, string[]>> = {
  MVP: ['MVP — Solo Garmin (local Android)'],
};

export const PRIORITIES = ['high', 'medium', 'low'] as const;
export type Priority = (typeof PRIORITIES)[number];

export const SIZES = ['XS', 'S', 'M', 'L'] as const;
export type Size = (typeof SIZES)[number];

export const ISSUE_TYPES = ['feature', 'task', 'spike', 'docs', 'test', 'chore'] as const;
export type IssueType = (typeof ISSUE_TYPES)[number];

/**
 * A workstream is one `area:*` label, one option of the Projects' Workstream field
 * and one backlog file. (Projects are per roadmap stage, see `projects.ts`.)
 */
export interface Workstream {
  /** Short uppercase key, prefix of every epic/issue key in it (e.g. `CLOUD`). */
  key: string;
  /** Display name: the Workstream field option and the `area:*` label description. */
  title: string;
  /** `area:<area>` label. */
  area: string;
  /** One-paragraph summary of the workstream. */
  description: string;
  /**
   * Long-form markdown overview of the workstream. It was the README of the
   * workstream's own GitHub Project; since the stage Projects replaced those it is
   * not published, and is kept as the workstream's reference overview.
   */
  readme?: string;
}

/** An epic is a parent GitHub issue; its issues are attached as sub-issues. */
export interface Epic {
  /** `<WS>-E<n>`, e.g. `CLOUD-E1`. */
  key: string;
  title: string;
  phase: Phase;
  /** Markdown: what the epic delivers and why. */
  summary: string;
}

export interface Issue {
  /** `<WS>-<nnn>`, e.g. `CLOUD-003`. Stable forever — the seeder's idempotency key. */
  key: string;
  /** Parent epic key (must be in the same workstream file). */
  epic: string;
  /** Imperative, ≤ 80 chars, no key prefix (the seeder adds `[KEY]`). */
  title: string;
  phase: Phase;
  priority: Priority;
  size: Size;
  type: IssueType;
  /** `true` → an agent may pick it up. `false` → `human-only` (accounts, secrets, legal sign-off). */
  agent: boolean;
  /** Markdown: why, background, links to ADRs / GOAL.md sections. */
  context: string;
  /** Checklist items. Each must be objectively verifiable. */
  acceptance: string[];
  /** How it is proven offline: the test file(s)/commands that must pass. */
  testPlan: string[];
  /** Paths created or touched (globs ok). Helps agents and reviewers scope. */
  files?: string[];
  /** Issue keys (any workstream) that must be closed before this starts. */
  dependsOn?: string[];
}

export interface WorkstreamBacklog {
  workstream: Workstream;
  epics: Epic[];
  issues: Issue[];
}
