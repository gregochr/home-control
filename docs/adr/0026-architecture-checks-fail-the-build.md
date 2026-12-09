# ADR-0026: Layering, cycles, the client rule and dependency analysis fail the build

## Status

Accepted, 2026-12-09, by the owner (2026-12-08, hardening step H4; `docs/PLAN.md` section 10, "H4").

## Context

The platform is meant to grow by adding device services (heating, a doorbell) and clients (the deck adapter, later
Apple Home) without the structure drifting. Until H4 the build checked what each package may import, one package at a
time, and nothing about the shape as a whole: a package could start depending on one above it, two packages could
come to depend on each other, a new package could appear outside any rule, a client could pick up a service's code
through a pom, and a pom could declare libraries nobody uses or use ones it never declared. Review catches these
only by luck, and they are cheapest to stop while there are two services and one client.

## Decision

Four checks, all hard failures in `./mvnw verify`, with no freezing, no `allowEmptyShould` and no ArchUnit suppression anywhere:

1. **No package cycles.** Every module (platform-core, the starter, hue-service, sonos-service, deck-adapter) has an
   ArchUnit `beFreeOfCycles` rule over one slice per package. `PackageSlices` (platform-core's test fixtures) makes
   the root package a slice of its own and keeps nested packages (`upnp` and `upnp.link`) apart, which
   `slices().matching("root.(*)..")` does not.
2. **An explicit `layeredArchitecture()`** per module, in its `*LayersArchitectureTest`, written to the intended
   design: in a service, `config` wires and nothing uses it, `api` reaches the rest only through `command` and the
   state package, the device client is reached only by the behaviour packages and the wiring. A second rule in each
   file requires every class to be in a listed package, so a new package is a failing build until the author decides
   the direction of its dependencies.
3. **The client rule.** A client (today `deck-adapter`) may depend on platform-core and the starter's public wiring
   (the `spi` types and `HomePlatformWebAutoConfiguration`) and on nothing else of ours: not on a service's code, not on
   the rest of the starter (controllers, filters, sessions, the service auto-configuration). In code it is
   `ClientRules.onlyThePlatformsPublicParts(base)` in platform-core's test fixtures, which `DeckLayersArchitectureTest`
   calls with its package; in the pom, a `maven-enforcer-plugin` `bannedDependencies` rule that bans every
   `org.gregochr.home` module except platform-core and the starter, transitive dependencies included. A later client
   adds one line and copies the pom rule.
4. **Dependency analysis.** `maven-dependency-plugin:analyze-only` with `failOnWarning` at `verify`, in the root pom:
   no used-but-undeclared, no declared-but-unused and no non-test-scoped test-only dependency. Each module declares
   what its classes use.

The ignore lists of the dependency analysis are the one sanctioned exception to "no suppressions", because the
analysis cannot see run-time-only artifacts. They name exact artifacts, with a reason beside each in the pom, and are
kept to the unavoidable. Test libraries are declared one by one in each module (no aggregate), and logback is declared
in runtime scope in the services, which keeps it in the fat jar and out of the exceptions. The list, in full:

- root pom, unused declared: `org.junit.jupiter:junit-jupiter-engine` and `com.tngtech.archunit:archunit-junit5-engine`
  (the two JUnit 5 engines: found at run time, named by no test class; the owner decides these two with the rest);
- platform-spring-boot-starter, unused declared: `spring-boot-starter-webmvc`, `spring-boot-starter-actuator` and
  `spring-boot-starter-jackson` (Boot starters that supply Tomcat, actuator and Jackson 3 to every service at run
  time; no class names one), and `org.springdoc:springdoc-openapi-starter-webmvc-api` (test scope, so the OpenAPI
  document renders);
- hue-service and sonos-service, unused declared: `org.springdoc:springdoc-openapi-starter-webmvc-api` (test scope, so
  the test that writes `openapi.json` can render it);
- deck-adapter, unused declared: `com.jayway.jsonpath:json-path` (MockMvc's `jsonPath` matcher loads it at run time);
- deck-adapter, hue-service and sonos-service, non-test-scoped test-only: `org.springframework:spring-core` (it must
  stay compile scope, because javac reads Spring Core types in the signatures of Spring classes the main code calls,
  though no main class names it; test scope would drop it from the fat jar).

A change to a list is reviewed like a threshold change.

## Options considered

- **Freeze today's violations (`FreezingArchRule`) and stop new ones.** Rejected: the code starts clean, and the two
  real cycles found by the first run (below) were small. Fixing them cost less than a baseline.
- **Layer by slice only, no layered rule.** Rejected: a slice rule cannot say that `api` must not touch the device
  client, which is the point of the layers.
- **A module per layer.** Rejected for now: heavier than the problem, and the packages already carry the layers.
- **Enforcer's `banDuplicate`/`dependencyConvergence` instead of dependency analysis.** They answer a different
  question (versions), and the root already runs `requireUpperBoundDeps`.
- **Declare the test libraries once in the root pom, or keep Boot's test aggregates.** Rejected: every module would
  carry the ones it does not use as declared-but-unused, or the aggregate would need an ignore entry. Each module
  declares what its tests use.
- **`ignoreUnusedRuntime`.** Rejected: it would also hide a runtime-scope library that really is unused.

## Consequences

- Found and fixed with the checks: the starter's root package and its sub-packages depended on each other
  (`ServiceDescriptor` and `DeviceStatusProvider` moved into `org.gregochr.home.platform.web.spi`, so the wiring in the
  root uses the sub-packages and not the reverse), and `problem` and `filter` depended on each other through the body
  limit constant (it moved to a `BodyLimit` holder in `problem`).
- Adding a package means editing that module's `*LayersArchitectureTest`: a new layer, and who may use it. This is
  intended friction.
- A new client adds an ArchUnit rule like `A_CLIENT_USES_ONLY_THE_PLATFORMS_PUBLIC_PARTS` and the enforcer ban in its
  pom. A new service module needs its own layers file, and its pom starts under the dependency analysis.
- Adding a library a class uses means declaring it in that module; adding a runtime-only one means one exact ignore
  entry with its reason.
- The layers record today's packages as reviewed against the intended design. Whether that design is right is for
  H5 to validate; if it moves a layer, the rule moves with it.
