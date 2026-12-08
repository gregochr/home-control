### Docs — zero open Sonar issues before a merge

A PR now merges only when SonarCloud shows no open issues on it, code smells included, as well as a green CI and Codex's 👍 on the exact head commit. The quality gate checks only ratings and lets some smells through; those now block too, and are fixed, never suppressed (`docs/DEVELOPMENT.md`, `AGENTS.md`).

### Docs — "get it right" standards and a hardening phase

CLAUDE.md gains the owner's "get it right, not fast" standards: behaviour findings are fixed in their PR rather than parked as nits, tests prove their claims deterministically, PIT needs real headroom, foundational PRs get two or more independent reviews before they open, and a PR merges only with zero open Sonar issues. PLAN §10 adds a hardening phase H (Sonar to zero on main, behaviour nits fixed, independent reviews of the merged core) after 4d and before 5b.

PLAN §10 also adds H4: ArchUnit cycle and layer rules for every module, a rule that clients use only platform-core and the public API, and Maven dependency analysis as a build gate.

PLAN §10 also adds H5: a design review against the platform's goals (ADRs for the decisions so far, independent reviews by quality, a throwaway thermostat service as a walking skeleton), with its findings folded into PLAN before 5b.
