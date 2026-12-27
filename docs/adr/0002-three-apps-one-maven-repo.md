# ADR-0002: Three Spring Boot apps in one Maven multi-module repo

## Status

Accepted, 2026-12-05, by the owner (`CLAUDE.md`, "Architecture"; `docs/PLAN.md` §2 and §12, "v2 → v3"; `AGENTS.md`,
"Deliberate decisions").

Notes: the reactor today holds `platform-core`, `platform-spring-boot-starter`, `hue-service` and `sonos-service`.
`deck-adapter` arrives in step 5a. `compose.yaml` runs only `hue-service` so far: sonos-service joins it in step
4e and deck-adapter in step 5d, so "one `compose.yaml` runs all three" is the target, not yet the fact.

Note, 2026-12-11: step 8 adds a fourth app, `admin-app`, a read-only client (ADR-0022, ADR-0029). It joins the
same repo, image pipeline and `compose.yaml`, so this decision stands with "three" read as "the services and their
clients".

Note, 2026-12-27: step 12.3 adds a fifth app, `music-service` (ADR-0041), in the same repo and image pipeline.

## Context

There are two device services (ADR-0001) and one client of them that must run on the same box (deck-adapter,
ADR-0012). They share a lot: the platform modules (ADR-0003), the build gates (ADR-0017), Java 25 and Spring Boot
4.1, the Docker image recipe and the deploy script. They are built and reviewed by one small team, mostly through
agent sessions.

The second adversarial review (proportionality) proposed **one Spring Boot app** holding the same modules, to save
the cross-process costs: SSE resume, Pact, three health-gated containers.

## Decision

- **Three processes**: `sonos-service`, `hue-service` and `deck-adapter`, each its own Spring Boot app and image,
  run together by one `compose.yaml` with host networking (ADR-0013).
- **One repository and one Maven reactor**, with the shared `platform-core` and `platform-spring-boot-starter`
  library modules. `./mvnw verify` runs every gate for every module, locally and in CI.
- Every client, the deck-adapter included, talks to the services across real process boundaries from the start.

## Options considered

- **Three apps in one reactor (chosen).** Real boundaries from day one, so the API and event contract are what
  every client relies on, including the in-repo one; one build, one set of gates, atomic changes to the platform and
  its users. Cost: three images, three health gates, Pact and SSE resume between processes.
- **One app with the same modules** (the proportionality review's proposal). One process, no SSE resume or Pact
  between modules, less memory. But deck-adapter would reach the services in-process and stop exercising the
  contract that other clients use, and a later split would be a migration. The owner kept three services: "each
  client talks to real service boundaries from the start, and the cross-process cost is accepted."
- **A repository per service.** Independent versioning, but the platform modules would need publishing and
  versioning, every platform change would be a multi-repo dance, and the gates would be duplicated.
- **Modules as plain libraries inside each client app.** Rejected by ADR-0001.

## Consequences

- Good: deck-adapter is a genuine first client; anything it needs, other clients get too.
- Good: one reactor means a platform change, its uses and its tests land in one PR, and Sonar's duplication gate
  sees all modules (which forced the extractions in steps 4.0 and 5.0 instead of copies).
- Good: `deck-adapter` sits before the services in `<modules>`, so one clean build writes the pacts and then
  verifies them (ADR-0018).
- Bad: memory and CPU for three JVMs on a box shared with other services (each capped at 384 MB and one CPU).
- Bad: the build is long and growing; PIT already needs per-module shards in CI.
- Bad: one repository means one release unit for all three (ADR-0023), which couples a client's deploy to the
  services'.

## Related

- `docs/PLAN.md` §2 ("Three processes, kept deliberately") and §12 ("v2 → v3", owner decisions).
- `docs/DEVELOPMENT.md` (build ladder, PIT shards).
- ADR-0001, ADR-0003, ADR-0013, ADR-0018, ADR-0023.
