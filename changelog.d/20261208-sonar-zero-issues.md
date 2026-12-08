### Docs — zero open Sonar issues before a merge

A PR now merges only when SonarCloud shows no open issues on it, code smells included, as well as a green CI and Codex's 👍 on the exact head commit. The quality gate checks only ratings and lets some smells through; those now block too, and are fixed, never suppressed (`docs/DEVELOPMENT.md`, `AGENTS.md`).
