# ADR-0018: OpenAPI as the published contract, Pact for consumers

## Status

Accepted, 2026-12-05, by the owner (first review, PLAN §12: "The owner asked for Pact, so both stay"; `AGENTS.md`,
"Deliberate decisions"). The `deck-buttons` pact was dropped by the coordinator in the STEP-5 review (2026-12-07).

Notes: OpenAPI is in place: each service's document is generated in tests (springdoc is a test dependency) and
committed as `hue-service/openapi.json` and `sonos-service/openapi.json`, with a drift test and `openapi-diff`
against the base branch in CI. **Pact is not built yet**: there is no `pacts/` folder, no consumer and no provider
verification until step 5c.

## Context

The services' API is for any client (ADR-0001), most of which live in other repositories (CineLight, liminal, a
future Apple Home bridge). Those clients need a published, versioned description. Inside this repository,
deck-adapter is the first consumer, and the services must not break what it relies on, including the event
payloads, which OpenAPI describes poorly. The first review proposed dropping Pact for OpenAPI plus schema
validation.

## Decision

- **OpenAPI is the published contract.** Each service's `openapi.json` is generated in tests and committed; a test
  fails when the running service drifts from it; CI runs `openapi-diff` against the PR's base branch and fails on a
  breaking `/v1` change. The running services serve no OpenAPI document.
- **Pact checks what each consumer actually relies on.** Consumer tests in deck-adapter write pact files (V4
  message interactions for events) into the committed `pacts/` folder; each service verifies them with
  `@PactFolder` (`MockMvcTestTarget` for REST, `MessageTestTarget` for events), and a missing pact fails.
- Determinism: one consumer test class per pact file, fixed examples for every matcher, deck-adapter before the
  services in `<modules>`, and CI deletes `pacts/*.json` before the build and fails if `pacts/` changed.
- **No pact for Companion's buttons**: a consumer that isn't the real caller documents a guess. Bodyless-request
  tests in the services and hardware checks cover them.
- The committed JSON Schema for the event envelope is the producer's own test.
- No Pact Broker until consumers in other repositories exist.

## Options considered

- **OpenAPI plus Pact (chosen).** OpenAPI serves outside readers and catches breaking changes; Pact proves the
  in-repo consumer's real expectations, events included. Cost: two mechanisms that overlap inside the repo, pact
  files to regenerate on every Pact version bump.
- **OpenAPI and schema validation only** (the first review's proposal). Less machinery, but it checks only what
  the producer declares, not what a consumer reads.
- **Pact only.** Consumer-driven, but outside clients would have no published document.
- **A `deck-buttons` pact standing in for Companion** (STEP-5 v1). Rejected: it would pin a guess about a caller
  that isn't ours.
- **A Pact Broker now.** Needed for cross-repository consumers; premature with one in-repo consumer.

## Consequences

- Good: a breaking change to `/v1` fails CI before review.
- Good: deck-adapter reads the wire format with its own tolerant reader (ADR-0012), so a pact can't pass by testing
  the producer's types against themselves.
- Bad: a Dependabot Pact bump changes the files' metadata, so its PR fails the stale check until someone commits the
  regenerated files (intended).
- Bad: CineLight and liminal, the real external clients, get no consumer contract until a broker exists.
- Risk accepted: the OpenAPI schema is closed (the producer's test) while clients must read tolerantly; a client
  that validates strictly against it would break on additive changes.

## Related

- `docs/PLAN.md` §8 ("Contracts") and §12; `docs/STEP-5.md` 5c and "Interpretation choices" 9 and 13;
  `docs/STEP-3.md` ("OpenAPI").
- `AGENTS.md` review focus 4 and the deliberate decisions on Pact and OpenAPI.
- ADR-0002, ADR-0012, ADR-0017.
