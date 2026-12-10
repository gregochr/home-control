### Changed — the OpenAPI breaking-change check is enforced from v1.0.0 (owner decision)

`scripts/ci-openapi-diff.sh` now fails a breaking change, or a deleted spec, only when the newest final `v*` tag is
`v1.0.0` or higher. Against a `v0.x.y` tag it compares and prints the change log without failing, with a `::notice::`
that v0.x releases may break the API (a deleted spec only warns there). No tag, and prerelease tags, behave as before.
AGENTS rule 4, the deliberate decisions, PLAN and the new ADR-0028 say so.
