# CLAUDE.md

@AGENTS.md

## Always, for every PR into main

Before any PR merges to `main`, run **`/pr-review <N>`** and then **`/pr-respond <N>`**, and repeat until the review is
clear (AGENTS.md, *Before a PR merges*). Do it without being asked, for your own PRs too, and also when the owner has
already said to merge. Every finding is fixed or answered on the PR. A hook refuses `gh pr merge` until the `pr-review`
status is green: run the review, never go around the hook.
