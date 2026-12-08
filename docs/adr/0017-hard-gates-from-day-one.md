# ADR-0017: Every quality gate hard from day one, with no suppressions

## Status

Accepted, 2026-12-05, by the owner (`CLAUDE.md`, "Engineering standards"; `docs/DEVELOPMENT.md`, "Quality
gates"). PIT on every PR rather than weekly: owner, first review (PLAN §12). A PR merges only with zero open
SonarCloud issues on its new code, not just a passing gate: owner, 2026-12-08 (recorded in the planning session's
notes; not yet written into `docs/DEVELOPMENT.md`).

Notes: matches the build. `build-config/spotbugs-exclude.xml` and `dependency-check-suppressions.xml` hold no
entries; Checkstyle's only suppression exempts test sources from the Javadoc checks; no `@SuppressWarnings`,
`@SuppressFBWarnings` or `NOSONAR` appears in `src/main`. Two standing exemptions exist by design: PIT excludes
`*Application`, `config`, `api` and `platform.web` classes, and the starter sets `failWhenNoMutations=false`
(STEP-2, called out for the owner). `docs/PLAN.md` §8 promises "a weekly full run" of PIT that opens an issue; no
scheduled PIT workflow exists (PIT runs on every PR and on every push to `main`, whose failures open an issue).

## Context

The code is the foundation of a long-lived platform that agents build and a single owner maintains. The bar is the
one the owner's goldenhour project sets. Gates added to an existing codebase usually arrive with budgets and
allowlists for the code that already fails them; this codebase started empty, so every gate could be hard from the
first commit at no migration cost.

## Decision

- **Every gate fails the build from the first commit**, locally (`./mvnw clean verify`) and in CI, with no budgets
  or allowlists to pay down:
  - Checkstyle (style plus size and complexity limits), SpotBugs at effort Max with FindSecBugs, ArchUnit layering;
  - JaCoCo per class: 95% lines, 90% branches; 90% of changed lines in a PR;
  - PIT (`STRONGER` mutators, 85% mutation score) on **every PR**, in parallel shards per module;
  - SonarCloud's quality gate on new code, plus zero open issues;
  - OWASP Dependency-Check (CVSS 7), CodeQL, Dependabot, and actionlint, hadolint, yamllint and ShellCheck.
- **Never lower a threshold or add a suppression or exclusion to make a build pass without asking the owner.**
  Every SpotBugs or Dependency-Check exclusion needs a written reason.
- Branch protection requires the build, PIT, lint and CodeQL checks, and squash merges only.

## Options considered

- **Hard gates from day one (chosen).** Quality never has to be retrofitted; a reviewer can trust that a green
  build means every gate passed. Cost: slower PRs (PIT shards of 20 to 35 minutes), boundary tests written to kill
  `STRONGER` mutants, and extractions forced by the duplication gate (steps 4.0 and 5.0).
- **Gates with budgets that ratchet.** Faster start, but there is no legacy to budget for, and budgets tend to
  persist once granted.
- **PIT weekly only** (the first review's proposal, as CineFilm does). Cheaper CI, but mutants found a week later
  are fixed by someone without context; the owner kept it per PR.
- **Coverage on totals rather than per class.** Easier to meet, but lets a risky class hide behind well-tested ones.

## Consequences

- Good: no technical debt from the gates themselves; every module, the starter included, meets the same bar.
- Good: rules live in plain, mutated classes; `api` and `config` only delegate (enforced by review).
- Bad: PIT time grows with the code; shards must be split before they near CI's limit, and each new module needs a
  matrix entry.
- Bad: a large standing PIT exclusion (`api`, `config`, `platform.web`) relies on JaCoCo and review rather than
  mutation testing for those packages.
- Risk accepted: thresholds sometimes force tests that pin implementation detail; equivalent mutants are recorded
  as nits rather than suppressed (ADR-0020).

## Related

- `CLAUDE.md`, "Engineering standards"; `docs/DEVELOPMENT.md` ("Quality gates", "PIT shards", "One-off repository
  setup"); `docs/PLAN.md` §8 and §12; `build-config/`.
- ADR-0018 (contracts), ADR-0019 (process), ADR-0020 (nits and "get it right").
