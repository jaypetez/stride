/**
 * The GitHub Projects the factory manages: the all-issues Orchestrator plus one
 * Project per roadmap stage. A stage is a set of phases; every issue and every
 * epic lands in the stage Project of its own phase. Workstreams are not Projects:
 * filter by the `area:*` label or the Workstream field instead.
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

/** The stage Project holding a phase. */
export function stageFor(phase: Phase): StageProject {
  const stage = STAGE_PROJECTS.find((s) => s.phases.includes(phase));
  if (!stage) throw new Error(`no stage Project holds phase ${phase}`);
  return stage;
}

/** A Project the seeder converges: its title, its stage (null = Orchestrator) and its item keys. */
export interface ProjectTarget {
  title: string;
  stage: StageProject | null;
  keys: string[];
}

/**
 * Every Project the seeder manages and the epic and issue keys each one holds:
 * the Orchestrator gets everything, each stage Project the epics and issues of
 * its phases (each by its own phase, so an epic can sit in another stage than
 * some of its issues).
 */
export function projectTargets(backlogs: WorkstreamBacklog[]): ProjectTarget[] {
  const all: { key: string; phase: Phase }[] = backlogs.flatMap((b) => [
    ...b.issues.map((i) => ({ key: i.key, phase: i.phase })),
    ...b.epics.map((e) => ({ key: e.key, phase: e.phase })),
  ]);
  return [
    { title: ORCHESTRATOR_TITLE, stage: null, keys: all.map((x) => x.key) },
    ...STAGE_PROJECTS.map((stage) => ({
      title: stage.title,
      stage,
      keys: all.filter((x) => stage.phases.includes(x.phase)).map((x) => x.key),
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
