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
- hue-service and sonos-service, unused declared: `org.bouncycastle:bcprov-jdk18on` and
  `org.bouncycastle:bcpkix-jdk18on` (test scope; the shared test certificates in platform-core's test fixtures,
  `TestPki`, call them at run time and no class in these modules names them; owner approved 2026-12-15, with the
  outside-art client, ADR-0032);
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

## Amendment (2026-12-10, H6e.1, H5 review D5): the shared rules are written once

Each module had its own copy of the same rules, as hand lists that a new service was missing from (hue and sonos each
named the other services by hand; only the deck banned `state`, `codec` and `command`; hue's `any()` rule used
`equivalentTo(ArgumentMatchers)` and so missed `Mockito.any()`; deck banned four forms of lenient mock and hue and
sonos one). They now live in platform-core's test-fixtures jar (`org.gregochr.home.platform.core.testing`):

- `ServiceRules`: `noSiblingServices(base)` (every `org.gregochr.home.*` part but `platform` and the base; it throws
  if the base is not a direct child), `springOnlyIn` and `starterWebOnlyIn` (the starter's packages are strings, so
  the jar needs neither the starter nor Spring), `codingRules()` (the four general rules as one composite),
  `deviceReportsOnlyIn`, `commandQueuesOnlyIn`, `stateStoreOnlyIn` and `onlyTheseDependOn`. Types match by exact fully
  qualified name, plus `Name$` nested types where a nested type is part of the thing restricted; the assembler is
  exact with no nested exemption, and nothing matches by simple name.
- `ClientRules.onlyThePlatformsPublicParts` also bans `state`, `codec` and `command` of platform-core.
- `TestRules.all()`: `noSleep` (`Thread.sleep`, `TimeUnit.sleep`), `noParking` (`LockSupport.park*` outside
  `core.testing`), `noBroadMatchers` (any `any*` on `ArgumentMatchers` or a subtype) and `noLenient` (the call, the
  class setting, the field and `MockSettings.strictness`). They use `accessTargetWhere`, so a method reference is
  caught as well as a call, and Mockito is matched by class name, so the jar needs no Mockito.

Import scopes did not change: `TestRules.all()` is in each module's test-rules class with `OnlyIncludeTests`, and
every other rule stays `DoNotIncludeTests` on the same package roots. The module-only rules stay local (the layers,
the allow-lists, the hue bridge rule, the Sonos XML and package rules, the deck package rules, the wall-clock tests).
Every rule has a bite test in the module that can see its fixtures: core for `ServiceRules`, `TestRules` and the
composite, and the starter for the Spring, web and client rules, which need Spring and the starter on the classpath.
`RuleBites.rejects` asserts that the failure names the offender and the violation and is never "failed to check any
classes", so no rule needs `allowEmptyShould`. The coding rules are not given violator fixtures (they would be
classes that print and throw bare exceptions); the test asserts the composite holds the four constants.

**Consequences.** A new service adds its few `ServiceRules` lines and nothing else. `noParking` exempts the package
`org.gregochr.home.platform.core.testing..` by name, so a consumer module that declared a package of that name would
be exempt too (a nit, in `docs/NITS.md`). The core and starter fixture packages `org.gregochr.home.archfixtures` and
`...archfixtures.web` are split across two modules, which is harmless because no module analyses them.

## Amendment (2026-12-28, STEP-13 13a.2): platform-client

The client rule now also allows `platform-client` ([ADR-0044](0044-platform-client-holds-what-clients-share.md)): in
`ClientRules` and in each client's enforcer list. platform-client has its own layer, cycle, wall-clock and test rules,
and its pom bans every `org.gregochr.home` module but platform-core.
