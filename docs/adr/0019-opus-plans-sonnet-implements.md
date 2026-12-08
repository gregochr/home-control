# ADR-0019: Opus plans, Sonnet implements

## Status

Accepted, 2026-12-05, by the owner (`CLAUDE.md`, "Opus plans, Sonnet implements"; `docs/DEVELOPMENT.md`, "How a
change is made"). The owner also asked (2026-12-05, restated 2026-12-06) for each phase to be seen through to merge
without check-ins, with only product decisions going to the owner.

Notes: this is a process decision; the code cannot confirm it. The git history matches it: every step has a
`docs:` plan PR before its build PRs, and each plan carries a review log.

## Context

Most of the code is written by AI agents. Two kinds of session are available: a stronger, more expensive model
(Opus or Fable) that is better at design and adversarial review, and a faster model (Sonnet) that builds well from
a precise brief. The work has long concurrency arguments, protocol quirks and strict gates (ADR-0017), where a plan
mistake costs far more than a typo. The owner wants delivery without approval prompts, but also wants every
decision visible and reviewable.

## Decision

- **An Opus (or Fable) session plans and reviews, and never edits source, tests, build files or workflows**, not
  even a one-line fix. Docs-only edits (plans, `CLAUDE.md`, ADRs) may be written by the planning session.
- The flow for every change:
  1. **Plan**, then **review the plan adversarially** with subagents sized to the risk (one or two lenses for a
     small fix; several lenses plus a refuter for a cross-cutting change), and fold the findings in.
  2. **Delegate the build to Sonnet** in an isolated worktree, with a brief carrying the plan, the files, the tests
     to write, the gates to run and the changelog entry. Sonnet runs the gates until green.
  3. **Review the diff** read-only and send fixes back to Sonnet.
  4. A feature branch, a ready PR, CI and Codex; squash-merge only when CI is green and Codex has given its
     approval on the exact head commit.
- Each step's plan lives in `docs/STEP-N.md`, with "Decided in the build", "Interpretation choices", owner questions
  and a review log, and updates `docs/PLAN.md` in the same PR where they disagree.

## Options considered

- **Separate planner and builder (chosen).** The stronger model spends its effort where mistakes are expensive;
  the builder works from a written plan that reviewers can check the diff against. Cost: a fix the planner could
  make in seconds goes through a build round; briefs must be complete, or the builder guesses.
- **One model does everything.** Faster for small changes, but the same session reviews its own code, and plans
  stay in its head rather than in the repository.
- **The planner fixes small things itself.** Convenient, but it blurs the review: a diff with planner edits has no
  independent reviewer.
- **Human review of every PR before merge.** The strongest check, but the owner chose autonomous delivery with
  CI, Codex and the gates as the safety net.

## Consequences

- Good: every significant decision is written down before it is built; the STEP files are a rich record (this ADR
  set was written from them).
- Good: two independent reviewers (Opus on the diff, Codex on the PR) plus the gates see every change.
- Bad: overhead on small changes; a typo in code costs a Sonnet round.
- Bad: the rule depends on sessions following `CLAUDE.md`; nothing technical stops a planning session editing code.
- Risk accepted: the owner is not in the loop for non-product decisions; a decision taken "by default, for the
  owner to confirm" can go unconfirmed (STEP-5's open questions, ADR-0022).

## Related

- `CLAUDE.md`, "Opus plans, Sonnet implements" and "How every change is made"; `docs/DEVELOPMENT.md`, "How a change
  is made"; `AGENTS.md` (review rules).
- ADR-0017, ADR-0020.
