# The `main` branch ruleset and required checks

Branch protection for `main` lives in GitHub settings, not in this repository.
This page writes it down so contributors and agents know what a pull request
must pass before it can merge. GOAL.md §10 asks for "require PR review + green
CI"; this is how that is set up today.

The live settings are the source of truth. If this page and GitHub disagree,
trust GitHub and update this page (see [Verify the live configuration](#verify-the-live-configuration)).

_Last checked against the live ruleset: 2026-12-11._

## The ruleset

`main` is protected by one repository ruleset, **`main protection`**
(id `18740334`, enforcement `active`). It targets the default branch
(`~DEFAULT_BRANCH`). There are no classic branch-protection rules.

| Rule | Setting | What it means |
|---|---|---|
| `deletion` | on | `main` cannot be deleted. |
| `non_fast_forward` | on | No force pushes to `main`. |
| `required_linear_history` | on | No merge commits on `main`. Use squash (the house style) or rebase. |
| `required_signatures` | on | Every commit on `main` must have a verified signature. GitHub signs the squash commit it creates when a PR is merged on github.com or through `gh pr merge`, so merge through GitHub, never by pushing. |
| `pull_request` | 1 approving review | Every change goes through a PR. |
| | `dismiss_stale_reviews_on_push: true` | A new push throws away earlier approvals. |
| | `require_last_push_approval: true` | Someone other than the last pusher must approve. |
| | `required_review_thread_resolution: true` | Every review thread must be resolved. |
| | `require_code_owner_review: false` | CODEOWNERS (`.github/CODEOWNERS`) requests reviewers but does not gate. |
| `required_status_checks` | `build` | The one required check (see below). |
| | `strict_required_status_checks_policy: true` | The PR branch must be up to date with `main` before it merges. |

## Required checks

### `build`: the single required gate

The ruleset requires exactly one status check, **`build`**. It is the last job
in [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml), an aggregate
gate (GOV-001):

```yaml
build:
  needs: [changes, lint, test, coverage, e2e, audit, android, gitleaks]
  if: always()
```

It runs `scripts/ci-gate.mjs`, which fails unless every job it needs
succeeded. Only `android` may be `skipped` (it is path-filtered); any other
skip, failure or cancellation fails `build`. Adding a job to `needs` is how a
check becomes required, with no change to the ruleset.

| Job | What it checks |
|---|---|
| `changes` | Path filter (`scripts/ci-changes.mjs`): which surfaces changed. |
| `lint` | Biome, the iOS engine guard, the flaky-test quarantine check, script tests, science goldens up to date. |
| `test` | The platform matrix: ubuntu and windows × Node 22 and 24 (no macOS: its runners are kept for the iOS workflow), each running typecheck, test, build and `pnpm verify`. |
| `coverage` | Vitest coverage floors (`docs/testing/coverage.md`). |
| `e2e` | Playwright web end-to-end tests with axe scans. |
| `audit` | osv-scanner over `pnpm-lock.yaml`, failing on High/Critical (`scripts/osv-gate.mjs`). |
| `android` | The reusable `android.yml` (Gradle `check`, plus the shared engine on the iOS simulator when the engine changed, on pushes to `main` only). Runs only when `android/` or `contracts/` change. |
| `gitleaks` | Secret scan over the PR's commits. |

Because `build` waits for the whole `test` matrix, it reports last, usually
after the slowest runner (often Windows). A Windows crash with exit
`-1073741502` or a hang is a known runner flake: re-run the job.

### Checks that run on every PR but are not required

These workflows report on pull requests, but they are **not** in the ruleset
and **not** in `build`'s `needs`. GitHub does not block a merge on them, so a
maintainer must look at them before merging.

| Workflow | Check | Note |
|---|---|---|
| [`policy.yml`](../../.github/workflows/policy.yml) | `DCO sign-off` | Every non-merge commit needs a `Signed-off-by:` trailer (`git commit -s`). |
| [`policy.yml`](../../.github/workflows/policy.yml) | `Conventional Commits` | commitlint over the PR's commits (`commitlint.config.js`). The Husky `commit-msg` hook runs the same check locally. |
| [`codeql.yml`](../../.github/workflows/codeql.yml) | `Analyze (<language>)` | CodeQL code scanning. |
| [`dependency-review.yml`](../../.github/workflows/dependency-review.yml) | `Dependency review` | Blocks new dependencies with High+ advisories. |
| [`ios.yml`](../../.github/workflows/ios.yml) | `ios-changes`, `ios-tests (iphone)`, `ios-tests (ipad)`, `ios` | The macOS iOS build, lint and tests, one job per device, with the Maestro demo smoke in the iPhone one (IOS-070), then `ios`: both passed and the coverage floors hold (IOS-106); runs only when `ios/**`, the shared engine, the goldens or the brand kit change, and on Dependabot PRs only for a Kotlin / KMP or Gradle wrapper bump. **Kept out of `build` until IOS-072** proves the macOS jobs stable. |
| [`android-e2e.yml`](../../.github/workflows/android-e2e.yml) | `maestro` | Emulator end-to-end tests; on a PR only when it has the `e2e` label (also nightly). |
| [`ios-e2e.yml`](../../.github/workflows/ios-e2e.yml) | `maestro` | iOS simulator end-to-end tests (IOS-070); on a PR only when it has the `e2e` label (also nightly). |
| [`release-android.yml`](../../.github/workflows/release-android.yml) | `dry-run` | Only when the Android release build files change. |

Treat DCO and Conventional Commits as required in practice: a PR with a red
DCO or commitlint check is not merged, even though the ruleset would allow it.

## Who may bypass

The ruleset has one bypass actor: the **Repository admin** role
(`actor_type: RepositoryRole`, `actor_id: 5`) with `bypass_mode: always`.
Admins can merge without the approval and without a green or up-to-date
`build`. No one else can bypass, including bots and the factory agents.

## The solo-maintainer admin merge

Stride has one maintainer ([MAINTAINERS.md](../../MAINTAINERS.md)). GitHub does
not let a PR's author approve their own PR, and `require_last_push_approval`
means the last pusher cannot approve either, so the one required approval can
never be given on the maintainer's own PRs or on PRs the maintainer pushed to.
The maintainer therefore merges with the admin bypass:

```bash
gh pr merge <n> --admin --squash
```

Admin bypass skips the gate, so it carries the obligations the ruleset would
otherwise enforce:

1. **`build` must be green.** Never admin-merge a red or pending `build`.
2. **The branch must be up to date with `main`.** Bypass also skips the strict
   up-to-date rule. Two PRs that are each green alone can break `main` together,
   so update a `BEHIND` branch (`gh pr update-branch <n>`) and let CI re-run
   before merging.
3. **DCO and Conventional Commits must be green** (they are not required by the
   ruleset).
4. **The PR must be reviewed and the review answered:** `/pr-review`, then
   `/pr-respond`, until the `pr-review` status is green on the head commit
   ([`AGENTS.md`](../../AGENTS.md), *Before a PR merges*).
5. **Squash merge** through GitHub, so `main` stays linear and signed.

Factory agents open PRs and never merge them; a human merges
([`docs/factory/README.md`](../factory/README.md)).

## Verify the live configuration

The ruleset is read-only from this repository. To see what is enforced now:

```bash
# List the rulesets on the repo (id, name, enforcement)
gh api repos/jaypetez/stride/rulesets

# Full rules, required checks and bypass actors of `main protection`
gh api repos/jaypetez/stride/rulesets/18740334

# Just the required status checks
gh api repos/jaypetez/stride/rulesets/18740334 \
  --jq '.rules[] | select(.type == "required_status_checks") | .parameters.required_status_checks[].context'

# The rules that apply to main, whatever ruleset they come from
gh api repos/jaypetez/stride/rules/branches/main
```

Changing the ruleset needs a repository admin (Settings → Rules → Rulesets).
When it changes, update this page, the `build` comment in `ci.yml`, and
AGENTS.md's Git convention in the same PR.
