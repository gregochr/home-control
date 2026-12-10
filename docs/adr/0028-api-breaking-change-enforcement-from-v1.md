# ADR-0028: API breaking-change enforcement starts at v1.0.0

## Status

Accepted, 2026-12-10, by the owner, answering "should the breaking-change check apply from v0.1.0 or from v1.0.0?"
with "from v1.0.0" (`AGENTS.md`, "Deliberate decisions"). Narrows the 2026-12-08 rule in ADR-0018 that the check
applies from the first `v*` release.

## Context

CI's `openapi-diff` judges a change against the latest release and, once a release exists, fails a breaking `/v1`
change (ADR-0018). The first release is likely to be `v0.x`, cut to deploy and try the services, while the API is
still settling and the only clients are the owner's own. Semantic versioning says anything may change at any time
before 1.0.0. Failing the build on a breaking change against a `v0.1.0` tag would force `/v2` for an API nobody
outside the repository relies on.

## Decision

- **The breaking-change check is enforced only when the newest final `vX.Y.Z` tag is `v1.0.0` or higher.** Then a
  breaking change fails the build (a decided one is shipped as `/v2` beside `/v1`), and so does deleting a spec the
  release has.
- **Against a `v0.x.y` newest tag the check is advisory.** The script still compares against that tag, prints the
  full change log without `--fail-on-incompatible`, and emits a `::notice::` saying v0.x releases may break the API
  and enforcement starts at v1.0.0.
- **Deleting a whole spec is breaking, so it is advisory there too:** a `::warning::` names it. With no final tag at
  all the behaviour is unchanged: advisory against the base branch, with a deleted spec still a failure.
- Prerelease tags such as `v1.0.0-rc1` are ignored, as before.

## Options considered

- **Enforce from the first `v*` tag** (the 2026-12-08 rule). Strictest, but turns a first `v0.1.0` into a promise
  the project has not made.
- **Enforce from `v1.0.0` (chosen).** Matches semver 0.x, and the first stable release is the point callers can
  rely on.
- **Never enforce, review only.** Loses the mechanical guard once clients exist.

## Consequences

- Good: breaking `/v1` changes are free while the API settles, with the change log still printed for review.
- Good: the rule is one comparison on the tag's major number, tested in `scripts/test/ci-openapi-diff.test.sh`.
- Bad: a client written against a v0.x release can be broken without CI saying so. The advisory change log, the
  `changelog.d/` entry marked breaking and review are the only guards until v1.0.0.
- Risk accepted: the no-tag case still fails a deleted spec while a v0.x tag only warns, an inconsistency kept so
  that the no-tag behaviour stays as it was.

## Related

- ADR-0018 (OpenAPI as the published contract), `scripts/ci-openapi-diff.sh`, `AGENTS.md` rule 4.
