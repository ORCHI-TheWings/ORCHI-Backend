# AGENTS.md

Guide for coding agents working in ORCI-Backend (`Capstone-TheWings/ORCI-Backend`).

## Git workflow

- Never commit or push directly to `main`. Changes reach `main` only through a pull request.
- Before the first commit of a task, create a branch from the latest `origin/main` named `<type>/<short-description>` (for example `feat/score-measure-select`, `docs/docs-submodule`). Commit and push only to that branch.
- Do not reuse a branch whose pull request is already merged. Start a new branch from `origin/main`.
- Open a pull request into `main`. Its title follows Conventional Commits (`<type>(<scope>): <subject>`), because `main` accepts squash merges only and the PR title becomes the commit message.
- Merge only after at least one approval and passing CI.

The full team rules are in `docs/rules/team-workflow.md` (ORCI-Docs submodule; run `git submodule update --init` if `docs/` is empty).
