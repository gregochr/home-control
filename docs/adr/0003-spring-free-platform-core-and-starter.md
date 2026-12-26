# ADR-0003: A Spring-free platform-core plus a Spring Boot starter

## Status

Accepted, 2026-12-05, by the owner and planning (`CLAUDE.md`, "Architecture"; `docs/PLAN.md` §2; `docs/STEP-2.md`).

Notes: matches the code. `PlatformArchitectureTest` allows `platform-core` only its own packages, `java..`,
`org.slf4j..` and Jackson 3, and forbids any service package. The starter's ArchUnit rule lets only its OpenAPI
customiser touch springdoc types. Shared pieces moved into `platform-core` in steps 4.0 (HTTP deadline exchange,
key derivation, hashed ids, pin checks, test waiters) and 5.0 (SSE parser, body subscriber, backoff).

Amended 2026-12-10 (H5 decision D3, first half, built in H6c.1): see "Amendment" below.

Amended 2026-12-26 (step 12.1a): the music item moved into `platform-core`; see the last amendment.

## Context

Every device service must look the same to clients (ADR-0004): the same queues, outcomes, state store, event
envelope, problem JSON, filters and health. Writing those once is the point of the platform. Two forces pull on
where that code lives:
- the hardest parts (the enqueue planner, supersession, settling, the event ring and resume) are pure logic that
  must be tested exhaustively, including by PIT, which works best on plain classes without a Spring context;
- the web parts (controllers, filters, SSE emitters, health, lifecycle) are Spring by nature, and each service
  should get them by adding one dependency, not by copying configuration.

Device clients (the Hue bridge client, the Sonos UPnP client) must also stay free of Spring, so they can be tested
fast and replaced if a vendor changes its API.

## Decision

- **`platform-core`** (`org.gregochr.home.platform.core`) is plain Java: identity, problem types, the command
  specs, planner, queues and outcome store, the state store and event log, the event codec and its JSON Schema,
  time and liveness seams, the watchdog, and shared HTTP, naming and SSE pieces. It depends only on the JDK, SLF4J
  and Jackson 3, enforced by ArchUnit. It ships a test-fixtures jar (`…platform.core.testing`: manual clock and
  scheduler, recording subscriber, test waiters) for the services' tests.
- **`platform-spring-boot-starter`** (`org.gregochr.home.platform.web`) holds two auto-configurations: a web one
  for any servlet app (problem JSON, filters, liveness bridge, watchdog, clock and scheduler) and a service one,
  switched on by a `ServiceDescriptor` bean (queues, stores, the `/v1` endpoints, SSE, lifecycle).
- Only what at least two modules use goes into the platform, with no device-domain types and no per-service DTOs.
- Inside each service, the device client package (`hue.bridge`, `sonos.upnp`, `sonos.upnp.link`) imports no Spring.

## Options considered

- **Spring-free core plus a starter (chosen).** The logic is tested and mutated as plain Java; services opt in with
  one dependency; a non-Spring consumer of the core is possible. Cost: two modules and the discipline of keeping
  every rule out of the Spring packages, which PIT does not mutate.
- **One Spring-based platform library.** Simpler wiring, but core logic would need Spring tests to exercise it, PIT
  would be slower and weaker, and nothing could reuse the logic without Spring.
- **Copying the shared code into each service.** No coupling, but the shapes would drift, and Sonar's duplication
  gate fails copies.
- **A framework-agnostic core with hand-written wiring per service.** Possible, but it repeats in each service what
  Boot auto-configuration does once.

## Consequences

- Good: the planner and event log are the main PIT targets and carry most of the concurrency rules (STEP-2's lock
  order: a queue lock, then the state-store lock; nothing calls out under the state-store lock).
- Good: deck-adapter can take only the web auto-configuration (no `ServiceDescriptor`), so it gets the filters,
  problem JSON and watchdog without serving `/v1` service endpoints.
- Bad: the starter is excluded from PIT entirely (`platform.web`, with `failWhenNoMutations=false`) and is covered
  by JaCoCo through `spring`-tagged tests only. "Rules live in plain classes, `api` and `config` only delegate" is
  enforced by review, not by a tool.
- Bad: the "two users before it moves into the platform" rule means some near-duplicates wait for a third service
  (`docs/NITS.md` lists Sonos's `KeyResolver` and `CatalogueDiff`).

## Related

- `docs/PLAN.md` §2 ("What goes in platform modules") and §8 (PIT scope); `docs/STEP-2.md` ("Concurrency rules",
  2c "Two auto-configurations"); `docs/STEP-4.md` 4.0; `docs/STEP-5.md` 5.0.
- ADR-0004, ADR-0005, ADR-0008, ADR-0017.

## Amendment, 2026-12-10: the platform owns the device sink

H5 decision D3 (first half, H6c.1). Each service wrote the same `QueueSink` and `DeviceSink` to hand what its device
layer learns (registrations, reported states, occurrences) to the queues and the store. That sink now lives in
`platform-core` as `core.command.DeviceReports`, and the starter provides one bean of it for any service that declares
a `ServiceDescriptor`. It resolves the service's `CommandQueues` lazily, once, on its first call, because the queues
are built from an executor that needs the service's assembler, which needs the reports. A report always goes through
the resource's queue (so settling applies), and an occurrence goes through the queues' own store, so no second store
can be passed in.

What stays with each service: the platform adds no lock, so keeping a run of calls in order (register, live states,
catalogue, gone and home, `catalogue-changed`) is the service's job, by making every call under its one publication
lock (Sonos `StateLock`, Hue's `CatalogueService` monitor), which ranks above the platform's own. The full order is
the service's lock, then the `CommandQueues` monitor, then a queue lock, then the store lock. ArchUnit in each service
lets only the assembler (and the wiring) depend on `DeviceReports`, and keeps `CommandQueues` out of everything but
`config`, `api` and `command`, and the store out of everything but `api` and `config`.
The second half of D3 (the applied ledger and the `Supplier<CommandQueues>` threads in
the command classes) is H6c.2.

## Amendment, 2026-12-10: the applied ledger rides on the execution context

H5 decision D3 (second half, H6c.2). The executors used to reach the queues for four things that are not their own
work: the applied ledger (`recordApplied`, `newerApplied`), `clearSettling`, the sweep of older commands
(`supersedeQueued`, `runningBefore`) and the wait for them (`outcomes().await`). Because the queues are built from the
executor, each service passed a `Supplier<CommandQueues>` through its executor, runners and beans.

They now reach those through `core.command.CommandLedger`, one interface of six methods, from
`ExecutionContext.ledger()`. The decision, and why it is not a bean:
- The queues create the ledger (a package-private adapter over themselves, since `CommandQueues` must not implement
  it, which keeps the queues' public surface narrow) and put it in the context of every command they start. An executor
  therefore cannot hold the ledger of other queues, and nothing is resolved lazily or fetched around a bean cycle. A
  bean would have repeated the lazy supplier inside the platform, as `DeviceReports` has to.
- The context's `equals` and `hashCode` leave the ledger out, as they leave out the ticker, because it is a handle
  with no equality. `ExecutionContext.of` without a ledger fills in one that throws, so a test of an executor that
  never touches it is unchanged. `CommandQueues.ledger()` hands out the adapter.
- Each method's Javadoc says what lock it needs. `recordApplied` and `newerApplied` are each atomic, but check, write
  and record are correct only under the device lock that serialises every writer of the family on that resource: on
  Sonos, the per-player volume-write lock W, or T write. `clearSettling` takes the queue lock itself. The three
  supersession methods are provisional until D13 (ramps), which replaces the sweep.
- Writing the contract down found B8 (docs/H5-REVIEW.md section 3): V is keyed by a coordinator read from a topology
  that a link thread can change without T. Every volume writer now does its check, write and record under W of the room it writes.
- What stays: `SonosCommands` and `HueCommands` keep `CommandQueues` for `enqueue`, and `DeviceReports` keeps its lazy
  queues, because it is called before the queues exist, at startup.

## Amendment, 2026-12-26: the music item is the platform's

`core.media` holds the item of a music service (`MusicItem`: provider, type, id, its id patterns and its
`<provider>:<type>:<id>` text) and the share-link reader (`ShareLink`). Three modules use them: sonos-service now,
the music service and deck-adapter next (`docs/STEP-12.md`). This widens the "no device-domain types" rule above only
for this: an item names no device, and copies of its rules would drift and fail Sonar's duplication gate. How an item
becomes a speaker's address and DIDL stays in sonos-service; `platform-core` knows nothing of Sonos.
