# The Stride software factory

The Stride solo app (Android, iOS and web, ADRs 0010 and 0012) and the parked
Stride Groups (native Android + Cloudflare, see ADRs 0005–0009) are built by a
**factory**:
- The backlog is code.
- GitHub Issues and Projects are the work queue.
- Claude agents (local or in the cloud) pull the next unblocked issue and ship it as a PR.
- CI decides whether that PR is mergeable.

```
tools/factory/src/backlog/*.ts  ──pnpm factory seed──▶  GitHub issues + sub-issues + blocked-by
        (source of truth)                                 + milestones + 4 Projects
                                                                │
                      ┌──────── pnpm factory next ◀─────────────┘
                      ▼
   /factory-next skill: claim → branch/worktree → implement → pnpm check → PR (Closes #n)
                      ▼
          CI `build` gate (required) → human merges (admin) → issue closes → unblocks dependents
```

## The pieces
| Piece | Where |
|---|---|
| Backlog: 21 workstreams, about 90 epics and about 410 issues | `tools/factory/src/backlog/*.ts` (typed by `src/types.ts`) |
| Projects: which phases or workstreams each one holds | `tools/factory/src/projects.ts` |
| Validator: unique keys, anchors, dependencies resolve, no cycles, no phase inversions, acceptance criteria and test plan present | `pnpm factory validate`. It also runs in `pnpm test`. |
| Seeder (idempotent) | `pnpm factory seed [--dry-run] [--skip-projects] [--private] [--close-stale-projects]` |
| Dispatcher | `pnpm factory next [--workstream cloud] [--max-phase P1] [--all] [--json]` |
| Claim, release, status | `pnpm factory claim <n>`, `pnpm factory release <n> [--needs-human]`, `pnpm factory status <n> "In review"` |
| Agent procedure | `.claude/skills/factory-next/SKILL.md` |
| Labels, phases and the issue lifecycle | [labels.md](labels.md) |
| Cloud environment bootstrap | `scripts/factory/setup-cloud-env.sh` |

## GitHub layout
- **Projects (owner `jaypetez`),** one per roadmap stage, the Orchestrator, and one for the Android revamp. Each issue and each epic sits in the stage Project of its own phase (`tools/factory/src/projects.ts`):

  | Project | Phases | Holds |
  |---|---|---|
  | **Stride · Now: Solo app v1** | `MVP` | The solo app v1 on Android, iOS and web. |
  | **Stride · Next: Solo after v1** | `Next` | Solo work after v1: more phone data sources, watch and widget surfaces, the App Store decision. |
  | **Stride · Groups (parked)** | `P0`–`P6`, `Later` | Stride Groups and the other parked work. |
  | **Stride · Android revamp** | `MVP`, `Next` | Every issue and epic of the `RVP` workstream, which stay in their stage Project too. Build brief: [BUILD.md](../design/revamp/BUILD.md). |
  | **Stride · Factory (Orchestrator)** | all | Every issue. Its views are Board, Next up (agents), Human-only and Epics. |

  Every Project has the fields Status, Workstream, Phase, Priority, Size and Agent. A workstream is not a Project unless it is listed in `WORKSTREAM_PROJECTS` (`projects.ts`), as the revamp is: filter with the Workstream field or the `area:*` label. The views of every Project but the Orchestrator are Board, Open, Human-only and Epics.
  - When an issue changes phase, the seed moves it to its new stage Project and removes it from the old one.
  - Every seed lists the old per-workstream Projects (`Stride · <Workstream title>`) that are still open. `--close-stale-projects` closes them; add `--dry-run` to see the list first. Any other Project, even one titled "Stride · …" by hand, is never touched.
- **Milestones:** one per phase: MVP, Next, P0 … P6 and Later. When a phase title changes, its old title goes in `PHASE_LEGACY_TITLES` (`src/types.ts`) and the seed renames the milestone instead of creating a second one.
- **Labels** (every label, who sets it, and the issue lifecycle: [labels.md](labels.md)):
  - Classification: `area:*`, `phase:*`, `priority:*`, `size:*`, `type:*`.
  - Who can work it: `agent:ok` or `human-only`.
  - Structure: `epic`.
  - Claim state: `status:in-progress` and `status:needs-human`.
- **Native GitHub links:** sub-issues link each issue to its epic, and "blocked by" links carry the dependencies.

### Focus: the current phase
`tools/factory/src/focus.ts` sets `FOCUS_PHASE`. It is currently **`MVP`**: the solo app v1 on Android, iOS and web (ADRs 0010 and 0012).
- **Dispatcher:** only hands out issues in the focus phase or earlier. Use `--any-phase` to override.
- **Seeder:** keeps every later issue at Status=Backlog.
- **Where MVP work lives:** the **Stride · Now: Solo app v1** Project holds every MVP-phase issue and epic, from any workstream.

When v1 ships, change `FOCUS_PHASE` to `Next` and re-run `pnpm factory seed`.

### How an issue becomes ready
The dispatcher reads **live** GitHub state. An issue is ready when it meets all of these:
- it is open and labelled `agent:ok`, and is not an epic
- it is unassigned and carries neither `status:*` label
- it has **0 open blockers**
- it has no open PR that closes it

Among ready issues, the dispatcher ranks by phase, then priority, then key.

## Starting the factory
1. **Do the human-only issues of the focus phase.** List them with `pnpm factory next --include-human --all`, or open the *Human-only* view.
   - For the solo app v1 these are the Apple Developer Program and TestFlight, the Garmin key and real fixtures, the first signed friends' APK and the Daniels table spot check. (The Groups P0 ones cover Cloudflare, Strava app, Firebase, Google OAuth, Anthropic, keystore and domain.)
   - Most dependents can still proceed offline without them, because tests use fakes.
2. **Start workers.** Use any mix of:
   - **Local:** `claude` in the repo root → `/factory-next`. For a continuous loop, `/loop /factory-next`. To run parallel lanes, open several terminals with `/factory-next cloud`, `/factory-next android`, and so on. Each one works in its own git worktree.
   - **Cloud:** in Claude Code on the web, or a scheduled routine, point at `jaypetez/stride` with the setup script `scripts/factory/setup-cloud-env.sh`, and prompt `/factory-next` (optionally with a workstream).
     - The Claude GitHub App must be installed on the repo.
     - The `gh` token needs the `repo` and `project` scopes.
3. **Review and merge.**
   - The `build` job in CI is the single required check.
   - Every PR is self-reviewed and the review answered first (`/pr-review`, `/pr-respond`; AGENTS.md, *Before a PR merges*).
   - `main` needs one approval. As the solo maintainer, merge with `gh pr merge --admin --squash`.
   - Once the factory has earned trust, consider auto-merge for `size:XS`/`size:S` PRs.
4. **Watch progress** on the Orchestrator board. Each milestone ends in a demoable slice. Demo it before starting the next phase in earnest.

## Changing the plan
1. Edit `tools/factory/src/backlog/<ws>.ts`.
2. Run `pnpm factory validate` and then `pnpm factory seed`.
3. Open a PR with the change.

New keys create new issues. Changed entries update the issue body; the hash marker detects the change, and manual edits to managed bodies are overwritten. The seeder never deletes issues: to drop work, close the issue as "not planned" and remove its entry.

## Stop conditions (from AGENTS.md)
If the same command fails 2–3 times with the same error:
1. The agent stops.
2. It comments the error on the issue.
3. It runs `pnpm factory release <n> --needs-human`.

Never retry into bankruptcy. A test that fails intermittently is fixed or quarantined, never re-run into green: see [flaky-tests.md](../testing/flaky-tests.md).
