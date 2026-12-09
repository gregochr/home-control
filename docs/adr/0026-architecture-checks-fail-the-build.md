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

Four checks, all hard failures in `./mvnw verify`, with no freezing, no empty-allowed rules and no suppressions:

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
   (its root package and `spi`) and on nothing else of ours: not on a service's code, not on the starter's controllers,
   filters or sessions. In code, an `onlyDependOnClassesThat` rule in `DeckLayersArchitectureTest`; in the pom, a
   `maven-enforcer-plugin` `bannedDependencies` rule that bans `hue-service` and `sonos-service`, transitive
   dependencies included. A later client copies both.
4. **Dependency analysis.** `maven-dependency-plugin:analyze-only` with `failOnWarning` at `verify`, in the root pom:
   no used-but-undeclared, no declared-but-unused and no non-test-scoped test-only dependency. Each module declares
   what its classes use.

The ignore lists of the dependency analysis are the one sanctioned exception to "no suppressions", because the
analysis cannot see run-time-only artifacts. They name exact artifacts, each with a reason beside it in the pom, and
are kept to the unavoidable: the two JUnit and ArchUnit test engines, the three Boot starters the starter ships,
springdoc's web module on test classpaths, and `spring-core`, which the compiler needs on the compile classpath
although no main class names it. Test libraries are declared one by one in each module (no aggregate), and logback is
declared in runtime scope in the services, which keeps it in the fat jar and out of the exceptions. A change to a
list is reviewed like a threshold change.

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
  limit constant (it moved to `BodyLimitExceededException`).
- Adding a package means editing that module's `*LayersArchitectureTest`: a new layer, and who may use it. This is
  intended friction.
- A new client adds an ArchUnit rule like `A_CLIENT_USES_ONLY_THE_PLATFORMS_PUBLIC_PARTS` and the enforcer ban in its
  pom. A new service module needs its own layers file, and its pom starts under the dependency analysis.
- Adding a library a class uses means declaring it in that module; adding a runtime-only one means one exact ignore
  entry with its reason.
- The layered rules read what the code does today. They are not a record that today's direction is right: H5's design
  review may move a layer, and the rule moves with it.
