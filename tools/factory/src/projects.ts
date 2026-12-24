/**
 * The GitHub Projects the factory manages: the all-issues Orchestrator, one
 * Project per roadmap stage, and a few workstream Projects. A stage is a set of
 * phases; every issue and every epic lands in the stage Project of its own phase.
 * A workstream is not a Project by default (filter by the `area:*` label or the
 * Workstream field); a large effort that deserves its own board is listed in
 * {@link WORKSTREAM_PROJECTS}, and its items sit there as well as in their stage.
 */
import {
  PHASE_DESCRIPTIONS,
  PHASE_TITLES,
  PHASES,
  type Phase,
  type WorkstreamBacklog,
} from './types.ts';

export const PROJECT_PREFIX = 'Stride · ';
export const ORCHESTRATOR_TITLE = `${PROJECT_PREFIX}Factory (Orchestrator)`;

export interface StageProject {
  /** Stable short id (tests, logs). */
  key: string;
  /** Full GitHub Project title, including {@link PROJECT_PREFIX}. */
  title: string;
  /** The phases whose issues and epics this Project holds. */
  phases: Phase[];
  /** Project short description (≤ 250 chars). */
  description: string;
}

/** Roadmap stages, in order. Together they cover every phase exactly once. */
export const STAGE_PROJECTS: StageProject[] = [
  {
    key: 'now',
    title: `${PROJECT_PREFIX}Now: Solo app v1`,
    phases: ['MVP'],
    description:
      'Stride v1: the solo, local-first Android and iOS apps plus web, CLI, API and MCP. Your own Garmin key, the engine on device, no backend.',
  },
  {
    key: 'next',
    title: `${PROJECT_PREFIX}Next: Solo after v1`,
    phases: ['Next'],
    description:
      'Solo work after v1: Health Connect, Apple Health and Strava on the phones, watch and widget surfaces, and the App Store listing decision.',
  },
  {
    key: 'groups',
    title: `${PROJECT_PREFIX}Groups (parked)`,
    phases: ['P0', 'P1', 'P2', 'P3', 'P4', 'P5', 'P6', 'Later'],
    description:
      'Stride Groups (native Android + Cloudflare, ADRs 0005–0009) and the other parked work. Kept planned, not dispatched until the focus phase reaches it.',
  },
];

export interface WorkstreamProject {
  /** Stable short id (tests, logs). */
  key: string;
  /** Full GitHub Project title, including {@link PROJECT_PREFIX}. */
  title: string;
  /** Keys of the workstreams whose issues and epics this Project holds, in every phase. */
  workstreams: string[];
  /** Project short description (≤ 250 chars). */
  description: string;
}

/** Extra Projects that follow one effort across phases, on top of the stage Projects. */
export const WORKSTREAM_PROJECTS: WorkstreamProject[] = [
  {
    key: 'revamp',
    title: `${PROJECT_PREFIX}Android revamp`,
    workstreams: ['RVP'],
    description:
      'The Android revamp, direction Floodlit: trust fixes, design system v2, a session-first Today, race and pacing pages, readiness, fuelling, strength and the coach.',
  },
];

/** The stage Project holding a phase. */
export function stageFor(phase: Phase): StageProject {
  const stage = STAGE_PROJECTS.find((s) => s.phases.includes(phase));
  if (!stage) throw new Error(`no stage Project holds phase ${phase}`);
  return stage;
}

/**
 * A Project the seeder converges: its title, its item keys, and the stage or the
 * workstream Project it is (both null = Orchestrator).
 */
export interface ProjectTarget {
  title: string;
  stage: StageProject | null;
  workstream: WorkstreamProject | null;
  keys: string[];
}

/**
 * Every Project the seeder manages and the epic and issue keys each one holds:
 * the Orchestrator gets everything, each stage Project the epics and issues of
 * its phases (each by its own phase, so an epic can sit in another stage than
 * some of its issues), and each workstream Project everything in its workstreams.
 * A workstream Project none of whose workstreams is in `backlogs` is left out.
 */
export function projectTargets(backlogs: WorkstreamBacklog[]): ProjectTarget[] {
  const all: { key: string; phase: Phase; ws: string }[] = backlogs.flatMap((b) =>
    [...b.issues, ...b.epics].map((x) => ({ key: x.key, phase: x.phase, ws: b.workstream.key })),
  );
  return [
    { title: ORCHESTRATOR_TITLE, stage: null, workstream: null, keys: all.map((x) => x.key) },
    ...STAGE_PROJECTS.map((stage) => ({
      title: stage.title,
      stage,
      workstream: null,
      keys: all.filter((x) => stage.phases.includes(x.phase)).map((x) => x.key),
    })),
    ...WORKSTREAM_PROJECTS.filter((p) =>
      backlogs.some((b) => p.workstreams.includes(b.workstream.key)),
    ).map((p) => ({
      title: p.title,
      stage: null,
      workstream: p,
      keys: all.filter((x) => p.workstreams.includes(x.ws)).map((x) => x.key),
    })),
  ];
}

/**
 * Titles of the Projects the seeder used to make, one per workstream
 * (`Stride · <Workstream title>`), before the stage Projects replaced them.
 */
export function legacyProjectTitles(backlogs: WorkstreamBacklog[]): Set<string> {
  return new Set(backlogs.map((b) => `${PROJECT_PREFIX}${b.workstream.title}`));
}

/**
 * Open Projects the factory made and no longer targets: the old per-workstream
 * ones. Any other Project, even one titled "Stride · …" by hand (such as a bug
 * hunt board), is never stale.
 */
export function staleProjectTitles(
  openTitles: Iterable<string>,
  targets: ProjectTarget[],
  backlogs: WorkstreamBacklog[],
): string[] {
  const wanted = new Set(targets.map((t) => t.title));
  const legacy = legacyProjectTitles(backlogs);
  return [...openTitles].filter((t) => legacy.has(t) && !wanted.has(t)).sort();
}

/** README of a stage Project: what it holds, its phases, and where the runbook is. */
export function renderStageReadme(stage: StageProject, backlogs: WorkstreamBacklog[]): string {
  const inStage = (p: Phase) => stage.phases.includes(p);
  const workstreams = backlogs.filter(
    (b) => b.issues.some((i) => inStage(i.phase)) || b.epics.some((e) => inStage(e.phase)),
  );
  return [
    `# ${stage.title.slice(PROJECT_PREFIX.length)}`,
    '',
    stage.description,
    '',
    '## Phases',
    ...PHASES.filter(inStage).map((p) => `- **${PHASE_TITLES[p]}** — ${PHASE_DESCRIPTIONS[p]}`),
    '',
    '## Workstreams',
    'Filter with the Workstream field or the `area:*` label.',
    ...workstreams.map((b) => `- **${b.workstream.title}** (\`area:${b.workstream.area}\`)`),
    '',
    'Runbook: `docs/factory/README.md` in jaypetez/stride.',
  ].join('\n');
}

/** README of a workstream Project: what it holds, its epics, and where the runbook is. */
export function renderWorkstreamReadme(
  project: WorkstreamProject,
  backlogs: WorkstreamBacklog[],
): string {
  const held = backlogs.filter((b) => project.workstreams.includes(b.workstream.key));
  return [
    `# ${project.title.slice(PROJECT_PREFIX.length)}`,
    '',
    project.description,
    '',
    '## Workstreams',
    'Each item is also in the stage Project of its phase and in the Orchestrator.',
    ...held.map(
      (b) =>
        `- **${b.workstream.title}** (\`area:${b.workstream.area}\`): ${b.workstream.description}`,
    ),
    '',
    '## Epics',
    ...held.flatMap((b) => b.epics.map((e) => `- **${e.key}** ${e.title} (${e.phase})`)),
    '',
    'Runbook: `docs/factory/README.md` in jaypetez/stride.',
  ].join('\n');
}
