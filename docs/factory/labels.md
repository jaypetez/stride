# Factory labels, phases and the issue lifecycle

This page explains every label the factory puts on GitHub, the phases and
milestones, and how an issue moves from Backlog to Done. The runbook is
[README.md](README.md); the agent procedure is
[`.claude/skills/factory-next/SKILL.md`](../../.claude/skills/factory-next/SKILL.md).

The code is the source of truth:

| What | Where |
|---|---|
| Label names, colours and descriptions | `factoryLabels()` in `tools/factory/src/render.ts` |
| Labels on each issue and epic | `issueLabels()` / `epicLabels()` in `tools/factory/src/render.ts` |
| Phases, priorities, sizes and types | `tools/factory/src/types.ts` |
| Focus phase | `tools/factory/src/focus.ts` |
| Project Status options and the seeder's Status rule | `tools/factory/src/seed.ts` |
| Readiness, claim, release and status | `tools/factory/src/next.ts` |

`tools/factory/test/docs-sync.test.ts` fails when this page and the code
disagree: every label, phase and Status the code defines must be named here,
and every label named here must exist.

## Who sets a label

- **The seeder** (`pnpm factory seed`) creates every label below and puts the
  classification labels on each issue from its backlog entry. It owns the
  labels matching `factory`, `epic`, `agent:ok`, `human-only`, `area:*`,
  `phase:*`, `priority:*`, `size:*` and `type:*`: it adds them, and removes a
  stale one when the backlog entry changes (for example after re-phasing). Any
  other label on an issue is left alone. Don't edit these by hand; edit the
  backlog file and re-seed.
- **The claim commands** (`pnpm factory claim` / `release`) add and remove the
  two `status:*` labels. The seeder creates them but never touches them on an
  issue.
- **People** add `flaky` by hand when they quarantine a test.

## Label families

### Bookkeeping

| Label | Meaning | Set by |
|---|---|---|
| `factory` | The issue is managed by `tools/factory`. The seeder and dispatcher only look at issues carrying it, and only those with a `factory-key` marker in the body. | Seeder, on every issue and epic |
| `epic` | A parent issue that groups sub-issues. Never handed out by the dispatcher. | Seeder, on every epic |

### Who may work it

Exactly one of these is on every (non-epic) issue, from the backlog entry's
`agent` field.

| Label | Meaning | Set by |
|---|---|---|
| `agent:ok` | An autonomous agent may pick it up. `pnpm factory next` only returns issues with this label. | Seeder (`agent: true`) |
| `human-only` | Needs a human: accounts, secrets, legal sign-off. Agents never pick it up; `pnpm factory next --include-human` lists it for people. | Seeder (`agent: false`) |

### Claim state

| Label | Meaning | Set by |
|---|---|---|
| `status:in-progress` | Claimed by an agent or a human. The dispatcher skips it. | `pnpm factory claim <n>` adds it; `pnpm factory release <n>` removes it |
| `status:needs-human` | An agent hit a stop condition and gave the issue back. The dispatcher skips it until a person removes the label. | `pnpm factory release <n> --needs-human` |

### Classification

| Family | Values | Meaning | Set by |
|---|---|---|---|
| `area:*` | one per workstream (table below) | The workstream it belongs to. `--workstream <area>` filters on it. | Seeder, on issues and epics |
| `phase:*` | `phase:MVP`, `phase:Next`, `phase:P0`, `phase:P1`, `phase:P2`, `phase:P3`, `phase:P4`, `phase:P5`, `phase:P6`, `phase:Later` | The delivery phase (next section). The dispatcher ranks by it and stops at the focus phase. | Seeder, on issues and epics |
| `priority:*` | `priority:high`, `priority:medium`, `priority:low` | Order within a phase. | Seeder, on issues |
| `size:*` | `size:XS`, `size:S`, `size:M`, `size:L` | Rough effort. | Seeder, on issues |
| `type:*` | `type:feature`, `type:task`, `type:spike`, `type:docs`, `type:test`, `type:chore` | The kind of work. | Seeder, on issues |

The `area:*` labels, one per workstream file in `tools/factory/src/backlog/`:

| Label | Workstream | Key prefix |
|---|---|---|
| `area:mvp` | MVP — Solo Garmin | `MVP-` |
| `area:governance` | Foundations & Governance | `GOV-` |
| `area:cloud` | Cloud Core | `CLOUD-` |
| `area:social` | Groups & Social | `SOCIAL-` |
| `area:chat` | Chat & Notifications | `CHAT-` |
| `area:integrations` | Integrations | `INTEG-` |
| `area:engine` | Training Engine & Programs | `ENGINE-` |
| `area:coach` | AI Coach | `COACH-` |
| `area:android` | Android Foundation | `ANDF-` |
| `area:android-features` | Android Features | `ANDX-` |
| `area:quality` | Quality & Test Infra | `QA-` |
| `area:security` | Security, Privacy & Legal | `SEC-` |
| `area:release` | Release & Ops | `REL-` |
| `area:audit` | Quality Audit | `AUD-` |
| `area:races` | Races, insights & graphics | `RACE-` |
| `area:race-plan` | Race planning · Daniels VDOT | `PLAN-` |
| `area:ios` | iPhone & iPad | `IOS-` |
| `area:maps` | GPS route maps | `MAP-` |
| `area:layout` | App layout: Today, Plan, Progress, You | `NAV-` |
| `area:revamp` | Android revamp: Floodlit | `RVP-` |
| `area:later` | Parked / Later | `LATER-` |

A new workstream file gets its `area:*` label on the next seed; add a row here
in the same PR or the doc-sync test fails.

### Other

| Label | Meaning | Set by |
|---|---|---|
| `flaky` | A quarantined flaky test. See [flaky-tests.md](../testing/flaky-tests.md). | A person, when quarantining |

## Phases and milestones

Each phase is one `phase:*` label, one GitHub milestone (titled as below) and
one option of the Projects' Phase field. Each ends in a demoable slice. Each
phase also belongs to one stage Project (`tools/factory/src/projects.ts`):
`MVP` to *Now: Solo app v1*, `Next` to *Next: Solo after v1*, and the parked
Stride Groups phases `P0`–`P6` plus `Later` to *Groups (parked)*. Issues of the
RVP workstream are in *Android revamp* as well, whatever their phase.

| Phase | Milestone |
|---|---|
| `MVP` | MVP — Solo app (Android, iOS, web) |
| `Next` | Next — Solo after v1 |
| `P0` | P0 — Foundations |
| `P1` | P1 — Walking skeleton |
| `P2` | P2 — Activities & integrations |
| `P3` | P3 — Programs & stats |
| `P4` | P4 — Chat & push |
| `P5` | P5 — AI coach |
| `P6` | P6 — Hardening & v0.1 APK |
| `Later` | Later — Parked |

The order above is the dispatch order. `FOCUS_PHASE` in
`tools/factory/src/focus.ts` (currently `MVP`) is the last phase the
dispatcher hands out unless you pass `--max-phase` or `--any-phase`, and the
seeder keeps every later issue at Status Backlog. `pnpm factory validate`
rejects an issue that depends on an issue in a later phase.

## The issue lifecycle

Every Project has one Status field with five options:
**Backlog → Ready → In progress → In review → Done.**

| Status | Meaning | How it gets there |
|---|---|---|
| `Backlog` | Not workable yet: an epic, blocked by a dependency, after the focus phase, `human-only`, or released with `--needs-human`. | Seeder; `pnpm factory release <n> --needs-human` |
| `Ready` | An unblocked `agent:ok` issue in the focus phase or earlier. | Seeder; `pnpm factory release <n>` |
| `In progress` | Claimed. The issue is assigned and carries `status:in-progress`. | `pnpm factory claim <n>` |
| `In review` | A PR that closes the issue is open. | `pnpm factory status <n> "In review"` after `gh pr create` |
| `Done` | The PR merged and closed the issue. | GitHub's Project automation when the issue closes, or `pnpm factory status <n> Done` |

1. **Backlog or Ready.** The seeder sets Backlog or Ready as a coarse board
   hint. It never moves an item that is already In progress, In review or
   Done.
2. **Pick.** Status is only a hint: the dispatcher (`pnpm factory next`) reads
   live GitHub state instead. An issue is ready when it is open, labelled
   `agent:ok`, not an `epic`, unassigned, carries neither `status:*` label,
   has 0 open blockers, has no open PR that closes it, and its phase is at or
   before the focus phase. Ready issues are ranked by phase, then priority,
   then key.
3. **Claim.** `pnpm factory claim <n>` assigns the caller, adds
   `status:in-progress` and sets Status to In progress on every Project the
   issue is in.
4. **Review.** The worker opens a signed-off PR with `Closes #<n>` and runs
   `pnpm factory status <n> "In review"`. While that PR is open the dispatcher
   won't hand the issue out again.
5. **Done.** A human merges the PR (CI's `build` job is the required check);
   the issue closes, and every issue it blocked loses one open blocker.
6. **Giving it back.** `pnpm factory release <n>` unassigns the caller,
   removes `status:in-progress` and sets Status to Ready.
   `pnpm factory release <n> --needs-human` also adds `status:needs-human` and
   sets Status to Backlog; a person resolves the problem, removes the label,
   and the issue becomes ready again.

### When `human-only` issues block agents

Agents never take a `human-only` issue. That only stops agent work when an
`agent:ok` issue depends on it: the dependency is a GitHub "blocked by" link,
so the `agent:ok` issue has an open blocker and is not ready until the
`human-only` issue is closed. A `human-only` issue nothing depends on blocks
nobody. List the human work with `pnpm factory next --include-human --all` or
the Orchestrator's *Human-only* view, and do it first: most dependents only
need the account or secret for live use, because their tests run offline
against fakes.
