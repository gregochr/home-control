# ADR-0020: The nit ledger, and getting it right over speed

## Status

Accepted, by the owner, in two parts:
- **The nit ledger**, 2026-12-07 (`docs/NITS.md`, "The rule"; `CLAUDE.md`, "Nits don't block"; `AGENTS.md`,
  "Code Review Rules"; `docs/PLAN.md` §10 step 7a).
- **"Get it right"**, 2026-12-08: the code will become central to the owner's future smart home, so correctness
  and robustness come before delivery speed.

Notes: the second part is written into `CLAUDE.md` ("Get it right, not fast"), `docs/DEVELOPMENT.md`,
`AGENTS.md` and PLAN §10 (the hardening phase H) by #48. `docs/NITS.md` still lists some PIT survivors as nits;
hardening step H2 moves those that point at untested behaviour out of the ledger and fixes them.

## Context

Reviews (adversarial plan reviews, the Opus diff review, Codex) produce many findings per PR, from deadlocks to
naming. Fixing every finding in the PR that raised it slowed delivery and mixed cosmetic changes into risky
diffs. Dropping minor findings loses them. Separately, after several steps of autonomous delivery, the owner
weighed speed against the platform's role as the base for every later device service (heating, a doorbell, Apple
Home): shortcuts taken now get copied into every future module.

## Decision

- **Nits don't block a merge.** A finding a reviewer rates "nit" (cosmetic naming, a log line, a test weaker than
  its name, an equivalent mutant, an out-of-date comment) is recorded in `docs/NITS.md` under its step, in the same
  PR, and not fixed there.
- **Anything that can lose state, leak an identifier or flake a build is never a nit.** Must-fix and should-fix
  findings still block the PR that raised them.
- **The nit sweep** (PLAN step 7a), the last step before v1 is tagged, fixes every open nit or closes it with a
  written reason. Nothing is dropped silently; later nits go into the next sweep before the next release tag.
- **Get it right over speed** (2026-12-08):
  - any review finding about behaviour is fixed in its own PR, even a speculative race, a torn read or an ordering
    edge; only pure style or naming goes to the ledger;
  - tests must prove their claims deterministically; a test that passes by luck of the schedule is a should-fix;
  - PIT at the threshold with no headroom is not enough; real killed mutants on the behaviour that matters are;
  - large or foundational PRs (new modules, concurrency cores) get two or more independent review lenses before the
    PR opens, as well as Codex;
  - zero open SonarCloud issues on new code, not just a passing gate (ADR-0017).

## Options considered

- **A ledger for nits, everything else blocking (chosen).** Keeps PRs focused and moving, and proves at the end
  that nothing was lost. Cost: a growing list to pay down, and a judgement call on each rating.
- **Fix every finding in the PR that raised it.** Nothing deferred, but slow, and cosmetic churn in risky diffs.
- **Drop minor findings.** Fastest, but the owner wants to know they are done.
- **Speed first, with fixes later** (the implicit default before 2026-12-08). Rejected by the owner for a codebase
  that later modules will copy.

## Consequences

- Good: PRs merge on what matters; the sweep makes the cost of deferral visible and bounded.
- Good: the 2026-12-08 rule closes the gap where a plausible behaviour finding could be parked as "speculative".
- Bad: the line between a nit and a behaviour finding is a judgement; the ledger already holds PIT survivors and a
  test-only lock seam, which the second rule may re-rate.
- Bad: more review rounds per PR, and more PRs, so delivery is slower by design.
- Risk accepted: until the second rule is written into the repository's own docs, reviewers outside the planning
  session apply only the first.

## Related

- `docs/NITS.md`; `docs/PLAN.md` §10 step 7a; `AGENTS.md` ("Code Review Rules": nits).
- ADR-0017 (gates), ADR-0019 (process).
