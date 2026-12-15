# H5 design review: decisions (H5.4)

Synthesis of the six H5.2 reviews (extensibility, coupling, state, failure, testability, clients) and the H5.3
thermostat spike (`a252b1b:docs/spikes/H5-THERMOSTAT.md`), read against `main` at `c7ae42b`. Every file:line cited
below was checked on `main`; claims that could not be confirmed are dropped or marked, with the reason.

## 1. Summary

**What holds up.** The runtime contract is right. The thermostat spike got queues, 202 and `Prefer: wait`, state,
SSE, problem JSON, health, OpenAPI and shutdown order from seven small classes, with no platform change. The
reviewers found no deadlock cycle, no unguarded shared mutable collection and no device type named in shared code.
Every loop has a bounded backoff on the monotonic ticker, and every device call has a deadline. Time is a strong test
seam: the spike used `ManualTicker` and `ManualScheduler` as they are. The envelope `{type, service, resource, seq,
epoch, ts, data}` is generic enough for any client. None of the six reviews asks to change the architecture in
CLAUDE.md.

**The four themes.**
1. **Conventions live in the services, not the platform.** `online`, `gone`, `GoneState`, `catalogue-changed`, the
   home resource, the single-resource GET, the 503/404/400 intake order and the device sink are each written twice
   (or once, differently). The deck reads them by convention. 5c's pacts would freeze that convention, so the wire
   rules are cheapest to fix now.
2. **The duplication sits in plumbing.** `QueueSink` and `DeviceSink` are byte-identical apart from the package, and
   both services solve the same bean cycle by hand. So do `GoneState`, `KeyResolver` and `CatalogueDiff`. The
   architecture rules are hand lists that a new service slips past. About a third of a new service is copied
   scaffolding.
3. **Long-lived intent has no model.** A global 3 s settle window, ramps planned as per-service runners, a boost that
   ends by itself and the CineLight snapshot are the same missing primitive four times. Step 9 is where to build it
   once.
4. **Failures are recovered but not told.** Sonos logs no availability transition. A refused GENA SUBSCRIBE is
   silent and doesn't count as `eventsSilent`. The adapter never logs that a stream is back. With the 4e hardware
   session due now, the logging is the cheapest of these to fix and the most useful.

There is no `v*` tag yet (`git tag` is empty), so `openapi-diff` has no baseline. Every breaking API change below
costs nothing in compatibility before v1 and something after it.

## 2. Decision list

Kinds: **bug**, **structural**, **api**, **ops/logging**, **test-infra**, **polish**. ⚠ **OWNER** marks a product
decision for the owner. The eight bugs are B1 to B8 in section 3.

### Before 5c

**D1. `online` and `gone` are platform-defined members of `reported`.** `online` means "commands to this resource
can work". Each service folds its own vetoes into it (Sonos `apiDisabled`; Hue `tlsFailed` and `keyRejected`, if
they don't already make it false), and keeps the specific flags as diagnostics. `gone: true` means "left, commands
get 404". Both are documented in `event-envelope.schema.json` and PLAN §3.4, and `GoneState` moves to platform-core.
- Evidence: the deck special-cases Sonos (`ViewReader.java:53-56` ANDs `apiDisabled`) and reads `gone` by
  convention (`:93`, `:103`). `GoneState` is the same record in `hue/catalogue/GoneState.java` and
  `sonos/room/GoneState.java`. `HomeState` and `RoomState` carry different veto flags.
- Raised by: extensibility, clients, coupling, spike §4.
- Kind: structural. Size: S–M. Amend ADR-0004.
- **Done (H6b, 2026-12-10).** `GoneState` and `ReportsOnline` are in `platform-core`; Sonos folds `apiDisabled` and Hue
  folds `tlsFailed` and `keyRejected` (one `usable` source for both Hue's `online` and its 503; Sonos's availability
  check reads the reported `online`); the household's `online` is "any player usable"; the deck reads only `online`
  and `gone`. `online` covers the resource's own device, so a command that also needs another resource (a group's
  coordinator, named members) can still get 503 for that one.
- Conflict decided: extensibility offers lifting the flags into `ResourceState`, and the spike a platform
  `available` flag computed from `AvailabilityCheck`. Both are rejected (section 5). Reserved members of `reported`
  are the smallest change that gives the deck one rule.

**D2. The service-status resource is the one whose key is `home`.** Every service has exactly one. The kinds stay
`bridge` and `household`, so nothing is renamed.
- Evidence: `ViewReader.java:75` and `:83` match on `bridge`/`household` plus `HOME`. Both services already use the
  key `home`.
- Raised by: clients §3.1, extensibility.
- Kind: api (a documented rule). Size: S. Amend ADR-0004.
- **Done (H6b, 2026-12-10).** Documented in PLAN 3.4 and ADR-0004. **Decided (owner's planner, 2026-12-10):** the status
  resource is `<statusKind>/home` and `home` is NOT a reserved key, because reserving it would rename a real "Home"
  room. A room named "Home" is `rooms/home` beside it, so the deck tells the status resource by kind as well as key. A
  test in each service pins `household/home` and `bridge/home` registering beside a `rooms/home`.

**D3. The platform owns the device sink and the applied ledger.** The starter provides a `DeviceReports` bean
(`register`, `report`, `occurrence`, applied in call order on one path), which resolves the queues lazily itself.
`AppliedLedger` (`recordApplied`, `newerApplied`, `clearSettling`) states its contract in its Javadoc: check and
write under the device lock that serialises the family. Both `QueueSink`s and `DeviceSink`s are deleted, and so are
the `Supplier<CommandQueues>` threads through the command classes.
- Evidence: `diff` of the two `config/QueueSink.java` files shows only the package, one import and the Javadoc. The
  same `ObjectProvider<CommandQueues>` dance is in `SonosBeans` and `HueBeans`. `AppliedLog` is correct only by
  caller convention (state F4).
- Raised by: extensibility, coupling #2, state F4, spike F6 and F14.
- Kind: structural. Size: M. Amend ADR-0003.
- **Status: done.** The sink half (`DeviceReports`, both sinks deleted) is done in H6c.1. The ledger half is done in
  H6c.2, with one change from the text above: the applied ledger and the supersession methods are not beans but one
  narrow interface, `CommandLedger` (`recordApplied`, `newerApplied`, `clearSettling`, `supersedeQueued`,
  `runningBefore`, `await`), which each command reaches through `ExecutionContext.ledger()`. The queues hand it to the
  context when a command starts, so no executor holds the queues, and every `Supplier<CommandQueues>` and
  `ObjectProvider<CommandQueues>` in the services' command classes and beans is deleted. The supersession methods
  are provisional until D13.
- Why before 5c: the 5c provider states seed resources through this sink. Moving it after 5c rewrites them.

**D4. Rename the Sonos volume body field `value` to `volume`** on `PUT /volume` and `/group-volume`. **Done (H6d).**
- Evidence: `SonosCommandController.java:129,143`. Hue already names the body after its state fields.
- Raised by: clients #1.
- Kind: api (breaking). Size: S. No ADR.
- Why now: no pact covers requests, but the step-6 Companion export and `docs/API.md` will.

**D5. One set of shared architecture and test rules in the fixtures jar.** **Done (H6e.1).** D6 is H6e.2.
- `ServiceRules.noSiblingServices(base)` bans every `org.gregochr.home.*` package except `platform` and its own.
- `ClientRules` takes in the deck's `state`/`codec`/`command` ban.
- One `TestRules` set: no sleep, no `parkNanos` outside the fixtures, no `any()`, and every form of lenient.
- Evidence: `HueArchitectureTest.java:42` and `SonosArchitectureTest.java:80` are hand lists that a new service is
  missing from (spike F2). The ban is only in `DeckArchitectureTest.java:39-41`. Deck bans three forms of lenient
  and sonos and hue ban one.
- Raised by: coupling §1 and §5, testability #2, spike F2.
- Kind: test-infra. Size: S–M. Amend ADR-0026.
- Why before 5c: 5c adds a `pact`-tag rule, which should land on the shared base.

**D6. Every test patience honours `-Dhome.test.patience`.** **Done (H6e.2).** That covers `TestPatience.NETWORK`, the 2 s
`PolledTicker.READ_PATIENCE` and the hard-coded `atMost(20s/10s)`. A server socket timeout that must stay long gets
its own named constant.
- Evidence: in the hue-bridge shard, about 16% of mutants time out, and the shard takes 1,432 s.
- Raised by: testability #1.
- Kind: test-infra. Size: S. No ADR.

**D7. Widen the 5c message pacts (done in 5c.2):** a Sonos room-gone message, a succeeded command event, and a home-resource offline
transition for each service.
- Evidence: the table in STEP-5 §5c has only a failed command event and a Hue removal.
- Raised by: testability #3.
- Kind: test-infra (a STEP-5 docs edit). Size: S.

### Before v1

**D8. deck-adapter follows N services from config** (`deck.services: {name: url}`). The `ServiceName` enum and the
`sonosUrl`/`hueUrl` fields go. The per-device views and projectors stay.
- Evidence: `ServiceName.java:4-10`, `DeckProperties.java:24-39`, `ViewReader.java:59,68`.
- Raised by: extensibility #3, spike F13.
- Kind: structural. Size: M. Amend ADR-0012.
- Timing: before step 6. Extensibility asks for before 5c, but the pact files are per provider and assert envelope
  fields (which D1 and D2 fix). The enum never appears in pact bytes. What does freeze the deck is the step-6
  Companion export.

**D9. A generic `GET /v1/{kind}/{key}` in the starter**, served from `StateStore`. An unknown or gone resource gets
404 `unknown-resource`, as `RoomController` does today. Sonos's `RoomController` is deleted.
- Evidence: `RoomController.java:37`. Hue has no single-resource GET, which contradicts ADR-0004's uniform shape.
- Raised by: extensibility #4, clients #4, coupling.
- Kind: api (additive for Hue). Size: S. ADR-0004 becomes true; no amendment needed.
- Timing: before step 8. Extensibility asks for before 5c, but 5c's only HTTP pact is the refused open of
  `GET /v1/events` (STEP-5), which touches no resource shape, so nothing freezes this earlier. The admin screens are its first user.

**D10. An explicit, enforced service SPI.**
- Into `spi`: `TICKER`, a lifecycle hook or the phase constants (replacing `@DependsOn("serviceLifecycle")` at
  `BridgeBeans:173` and `LinkBeans:181`), a `ClientIds.of(request)` accessor, a `CommandResponses` facade,
  `ApiSummaries`, and a public `PlatformProblems` (core `Problems` is package-private, `Problems.java:13`).
- `AvailabilityCheck` becomes required. Its silent "never offline" default at
  `HomePlatformServiceAutoConfiguration.java:83-84` is removed.
- Hue supplies a `DeviceStatusProvider`, and Sonos's same-named internal interface is renamed.
- Raised by: coupling #1 and #6, spike F7 and F8.
- Kind: structural. Size: M. Amend ADR-0003.

**D11. Move `KeyResolver` and `CatalogueDiff` into `core.naming`**, and close the NITS entry.
- Evidence: the algorithm is the same in both services. ADR-0003's rule is "what at least two modules use", which
  these already meet, so the NITS deferral ("once a third service needs it") contradicts it.
- Raised by: coupling #3.
- Kind: structural. Size: S.

**D12. One service module template.**
- Hue gets a `device` seam: a `HueBridge` interface plus an in-memory fake for command tests. `bridge` is split into
  `trust`, `stream` and `cache`, reachable only from `config`.
- A shared `ServiceLayers` fixture encodes the layers for every service.
- An ADR records the three open choices: per-resource versus per-device availability, the URL shape, and PUT versus
  POST.
- Evidence: hue's `command` imports the concrete `BridgeClient`. Command tests go over real TLS to `FakeBridge`, and
  `HueExecutorAnswersTest` takes 4.7 s.
- Raised by: coupling #4, testability #6, spike F9.
- Kind: structural. Size: L. New ADR, "Service module template".

**D13. Build the ramp runner once, as a platform primitive.** It holds a long-lived desired state over time: an
absolute schedule, cancellation by family with a `reason`, progress in state, liveness, and stopping before the
queues drain. Add `CommandSpec.settleTimeout()`, which defaults to the queue's. The curves and the Hue bridge-wide
budget stay in the services, as a pluggable pacing policy.
- Update 2026-12-15 (step 9s): `CommandSpec.settleTimeout()` landed. Hue's `light`, `on`, `off`, `recall` and
  `all-off` return `min(transitionMs + 3 s, 60 s)` when they carry a transition; empty (the queue's 3 s) otherwise.
- Evidence: `QueueConfig.java:15` sets a global 3 s, used at `DesiredTracker.java:180`. PLAN §10 step 9 plans "its
  own runner beside the queue" for both Hue and Sonos, which is two users already.
- Raised by: extensibility #5, spike F3 and F4.
- Kind: structural. Size: L. Amend ADR-0021 ("ramps in services" becomes "curves in services, runner in the
  platform").
- **Refined (step 9.0, 2026-12-15; `docs/STEP-9.md` 2.2).** The curve code is split along PLAN §2's line (the
  platform holds no device knowledge) rather than as D13 words it. `platform-core` holds only the **device-free
  maths**, in a new `ramp` package: each curve's shape, its inverse, and placing points by units; pure, Spring-free,
  no clock, no device. **Each service defines its own `Scale`** (what a unit is, the device's range, `linear`'s and
  `wake`'s steps): Hue brightness in hue-service, Sonos volume in sonos-service. Both services need the same
  arithmetic, and two copies would trip Sonar's duplication gate. The runner is in the platform as D13 says, with
  each service's pacing (the Hue bridge-wide budget, the Sonos curve schedule) and outside-change watch plugged in,
  and points run through an internal lane of the resource's queue. This is a deliberate refinement of D13, not a
  reading of it; recorded in ADR-0021's amendment of 2026-12-15 and ADR-0033.

**D14. A shape for occurrences.** `data.name` is required in the schema, and `catalogue-changed` becomes a platform
constant. PLAN §3.4 gains a rule: an occurrence a client must not miss across a reconnect is also recorded in state.
- Evidence: `Map.of("name","catalogue-changed")` is written separately in `CatalogueService.java:32` and
  `RoomStates.java:32`.
- Raised by: extensibility #2.
- Kind: api. Size: S. Amend ADR-0008.

**D15. Log the transitions.** *Partly done in H2c.1 (the Sonos half):* `PlayerHealth` logs offline and back (**INFO, not WARN, by decision: portables sleep and players reboot, so offline is normal; a refused subscription stays WARN**; hashed id; at most one "offline" per player per minute, with a held-back offline written as "still offline" by the next update), `Bootstrap` logs "discovery found no speaker" once per run of misses, and B4 logs refused subscriptions and `eventsSilent` turning on and off. A hashed id in these lines maps to a room through `GET /v1/catalogue` (note for the 4e checklist). Still open: the adapter's "stream is back", the platform's failed-command outcomes, and Hue's TLS rejection at ERROR (H6a).
- Sonos: a player going offline (WARN) and coming back (INFO), with the hashed id; "SSDP found nothing, retrying in
  N"; `eventsSilent` turning on and off.
- The adapter: "stream is back". **Done in H6a:** `StreamLoop` logs one INFO "The <service> event stream is back" per
  outage, when a stream logged as down gets its snapshot (or, on a resume, its first heartbeat); nothing at first connect.
- The platform: failed command outcomes at INFO (command, resource, problem type and client; no values). **Done in
  H6a:** `Settler` logs one INFO line when a command settles as `Failed`; superseded, merged, dropped stale and
  abandoned are not failures and log nothing.
- Hue: the TLS rejection raised to ERROR, like the key rejection. **Done in H6a:** `BridgeHealth` logs ERROR once
  per episode (a TLS rejection or an identity mismatch) and INFO when it clears; no certificate, id or address.
- Evidence: `PlayerHealth.java` logs only the 401/403 WARN (`:132`). `StreamLoop` WARNs "down" (`:258`) and never
  "back".
- Raised by: failure #1, #6 and #7.
- Kind: ops/logging. Size: S.
- Timing: before the 4e and 5d hardware sessions (so in H6).

**D16. Wake on recovery.**
- Sonos: a SUBSCRIBE answer, or a NOTIFY from a player marked offline, triggers an immediate probe of that player.
  The probe still decides online, so the trust rule holds.
- Hue: a good probe cuts the stream's backoff short.
- Raised by: failure #3.
- Kind: ops/logging. Size: M.

**D17. Companion's grey-out survives a clock step, and owner faults are visible.** "Stale" becomes `*_link != ok`, or
`*_sync_ts` older than 90 s, or `*_sync_ts` in the future. Add a `*_problem` text variable for `tlsFailed`,
`keyRejected`, `apiDisabled` and `eventsSilent`.
- Raised by: failure #4 and #7.
- Kind: ops/logging. Size: S. Step 6; the variable names are part of the step-6 layout.

**D18. ⚠ OWNER: fail startup on unknown config keys** under `home`, `sonos`, `hue` and `deck`.
- Evidence: no `ignoreUnknownFields` anywhere (`git grep`). A typo in a pin or `max-volume-per-room` silently falls
  back to the defaults.
- Raised by: failure #5.
- Kind: ops/logging. Size: S.
- Recommendation: yes. The cost is that a release may refuse an old `config.yaml`, and `deploy.sh`'s rollback
  reuses it.

**D19. Close the PIT holes that layering opens.**
- Move the Spring-free starter rules (`HostPolicy`, `SubscriberSlots`, and the follow logic in `CommandResponses`)
  into platform-core.
- Move the deck's `DeadlineRequestFactory` and `RestCompanionApi` out of `config`.
- Add an ArchUnit rule that `config` holds wiring only.
- Evidence: root `pom.xml:384-385` excludes `*.config.*` and `*.api.*` from PIT. This tightens a gate and lowers
  none.
- Raised by: coupling #5.
- Kind: test-infra. Size: M.

**D20. Write down the test-seam convention.**
- Probes are set at construction (as `StreamLoop`'s `beforeTail` is). No volatile setters, and no real-time `await*`
  helpers in `src/main` (`EventBuffer:127,149`, `StreamSession:65,70`, `EventStreamLoop:100,106`,
  `BridgeMonitor:145`).
- `Eventually` and `LogCapture` move into the fixtures jar (they are copied two and three times).
- A `TestTime` fixture couples the clock and the ticker by default.
- Raised by: testability #4, #5 and #8.
- Kind: test-infra. Size: M. New ADR, "Test seams".

**D21. A system test, an image smoke test and a weekly run.** A tagged module runs the real hue, sonos and deck apps
against the fakes and `FakeCompanionServer`. CI boots the image and checks health. A scheduled workflow runs the full
PIT (which PLAN §8 already promises) and reruns the threaded classes for stability.
- Raised by: testability #9 and #10.
- Kind: test-infra. Size: M.

**D22. A typed OpenAPI document, and API.md content.**
- The document gets a request schema per command, `reported`/`desired` schemas per kind, and the list of command
  names.
- `invalidMembers` becomes an array.
- API.md states the rules for id-keyed clients (a gone twin shares the new resource's `id` until restart), the
  `played` loss after a restart (`streamTitle` null), the unpinned sleeping portable (B1) and the two topology
  copies.
- Raised by: clients #5, #7 and #8, state #7.
- Kind: api. Size: M. Step 6.

**D23. Hue `mirek` in the group's `reported` and in `desired.lighting`.**
- Evidence: `GroupState.java:17` has no mirek, and the step-9 default `mirekFrom` ("the current value") needs it.
- Raised by: clients #6.
- Kind: api (additive). Size: S. With step 9.
- Update 2026-12-15 (step 9s): landed. `GroupState` and `Lighting` carry `mirek`, an approximate mean over lit
  lights with a valid mirek, and it is excluded from settle matching (STEP-9 2.6).

**D24. Document the whole lock order.** The `CommandQueues`, book, lane, `PlayerHealth` and `HouseholdState`
monitors go in as leaves below `StateLock`. Add one-line proofs for the volatile pairs (`Subscriber`, `TrackedLock`).
- Raised by: state F1 and F6.
- Kind: polish. Size: S. Amend ADR-0006.

**D25. ⚠ OWNER: a persistence ADR before v1.** It says what may be persisted, where (a compose volume) and by whom:
rotating cloud refresh tokens, service-held schedules, and perhaps the names of sleeping portables (B1).
- Raised by: extensibility #6.
- Kind: structural. Size: S (docs).
- Recommendation: v1 persists nothing, and the ADR fixes the seam for the first cloud device.

**D26. `ProblemType` is a closed set; a new slug means a platform release.** Fix the "rooms, zones, scenes"
examples in the `ResourceKind` and `ProblemType` Javadoc.
- Raised by: extensibility #8 and #11.
- Kind: polish. Size: S. Amend ADR-0009.

**D27. The artwork proxy is a step-8 must.** Test a 404 and a 503 under `Accept: image/jpeg`, since problem JSON
may turn into a 406.
- Raised by: extensibility §2 (untested in the spike).
- Kind: api. Size: S.

**D28. ⚠ OWNER: what an Apple Home bridge is for.** Hue and Sonos are already native in Apple Home. Recommended: an
ADR that limits a HAP bridge to composites (movie mode, sleep ramps, scenes and favourites as switches) and to new
kinds (heating), with one owner of adaptive lighting. It also notes that a bridge on loopback needs no auth, and
that it shares the 8-subscriber cap on `127.0.0.1`.
- Raised by: clients §0 and #13.
- Kind: structural. Timing: later, but before any HAP code. Size: S.

**D29. ⚠ OWNER: who owns the CineLight snapshot?** Today there is one snapshot per group, and a second client's
snapshot replaces CineLight's silently. Options: the snapshot keyed by `clientId`, a named snapshot key, or accept
it.
- Raised by: clients §2.
- Kind: api. Timing: before v1 (step 9). Size: S.

**D30. ⚠ OWNER: is Sonos mute in scope for v1?** `muted` is reported, but no command sets it, and HAP's Speaker
service requires one. **Answered (owner, 2026-12-11): in v1**, so the deck can have a mute key: per-room `mute`,
`unmute` and `mute/toggle`, and the deck variable `sonos_room_<room>_muted`.
- Raised by: clients #9.
- Kind: api. Size: S. Recommendation: later, unless D28 wants Speaker accessories.

**Counts:** structural 9 (D1, D3, D8, D10–D13, D25, D28); api 9 (D2, D4, D9, D14, D22, D23, D27, D29, D30);
ops/logging 4 (D15–D18); test-infra 6 (D5–D7, D19–D21); polish 2 (D24, D26); bug 8 (B1–B8).

## 3. H2c bug list

Each was checked against `main` at `c7ae42b`.

**B1. A portable asleep at startup gets 404, not 503, until it wakes.**
- Evidence: `CatalogueBuilder.sleeping` (`sonos/room/CatalogueBuilder.java:98-106`) rebuilds sleeping rooms from the
  `previous` catalogue only, which is empty after a restart. So the room is never registered, and
  `SonosAvailability` (`:11-12`) never runs. This contradicts owner question 6 (PLAN:593; STEP-4 decision 19:
  "stay registered offline (503)").
- Fix: `VanishedDevice` (`device/VanishedDevice.java:11`) carries only id and reason, so no name is known. Build the
  room from a **pin** whose hashed id matches a sleeping `VanishedDevice`: the pinned key, the name taken from the
  key, `sleeping = true`.
- Limit: an unpinned portable stays 404 until it wakes. Document that (D22). Holding its name across restarts needs
  persistence (D25, owner).
- Test: a restart with a pinned sleeping portable, then a command gets 503.

**B2. `TopologyCache.bootstrap` is guarded two ways.** *Fixed in H2c.1:* the entry is put under the monitor, tagged with the number of the read made to it (that read publishes under the same number); it is not kept if the topology held is as new, `addressOf` ignores it once the topology is no newer, and `forget` removes it after every read, in a `finally`. Tests: `TopologyCacheTest` (interleavings) and `BootstrapTest` (a failed read leaves no override).
- Evidence: `offer` clears the map under the monitor (`TopologyCache.java:51-56`). `bootstrap` puts without it
  (`:79-81`), and `addressOf` prefers a bootstrap entry (`:89-93`). `Bootstrap.readFrom` (`Bootstrap.java:122-126`)
  puts the entry before the read and leaves it when the read fails. So a put that lands after a concurrent `offer`,
  or after a failed read, overrides the topology's address until the next offer.
- Fix: put under the monitor, tagged with `readSeq` from `startRead()`. `addressOf` ignores entries no newer than
  `current`, and a failed read removes its entry.
- Test: a deterministic interleaving of `offer` and `bootstrap`.

**B3. `RoomStates.catalogueBody()` is a torn read.**
- Evidence: `RoomStates.java:98-100` joins the volatile `catalogue` (`:49`, built from the assembler's topology at
  `:46`) with `transport.topology()`, the link's newer cache. `CatalogueBody.coordinator` (`CatalogueBody.java:88-91`)
  can then name a coordinator from a later topology than the room list.
- Fix: publish `(catalogue, topology)` as one volatile record where `catalogue = next` is set (`:231`), and read it
  once.

**B4. A refused GENA SUBSCRIBE is silent and isn't counted as `eventsSilent`.** *Fixed in H2c.1:* the retrying `fail` flags the key silent and logs one WARN with the result kind, one INFO on the grant (`SubscriptionManagerRefusalTest`, `EventingTest`); a refused key that then fails with no retry stops being silent. A grant after refusals keeps its one full read (`Entry.afterRefusal`). `SilenceLog` owns the refused set and the silence lines, including the initial-event-missing WARN and its INFO when the first event arrives.
- Evidence: `PRECONDITION_FAILED` and `OTHER` (`SubscriptionManager.java:325`) and `TIMED_OUT` (`:321-324`) only call
  `fail(…, true, …)`, which schedules a retry (`:341-353`). `checkInitial` flags silence only for an *active* entry
  (`:366-367`). `SubscriptionManager` has no logger, so the household reports `eventsSilent: false` while no events
  can arrive.
- Fix: in the retrying `fail`, call `book.addSilent(key)` and `owner.silenceChanged()`. It clears through the
  existing first-event path. WARN once per key with the result kind, and INFO when it recovers.
- Test: a refused subscription sets `eventsSilent`, and a later grant plus event clears it.

**B5. Hue publishes the catalogue and `catalogue-changed` before the group states.**
- Evidence: `CatalogueService.cacheChanged` sets `catalogue` (`:99`) and sends the occurrence (`:106`) before
  `publish()` (`:108`). A client that reacts to `catalogue-changed` can read a new group's `EMPTY` state. H2a
  (#76) fixed the same order in Sonos (`RoomStates.java:227-237`).
- Fix: Sonos's order (live states, then the catalogue, then the gone states and home, then the occurrence). State the
  invariant once in PLAN §3.4, for every service.

**B6. `Eventing.hostAndPort()` reads the volatile `local` twice** (`Eventing.java:136-141`). *Fixed in H2c.1:* it reads `local` once into a local; no test, as no seam swaps `local` between two reads without a hook in production code (see the PR). It is safe today only
because `rechooseOnce` swaps one accepted choice for another (`:125-128`).
- Fix: read it once into a local.

**B7. `OutcomeStore.await` schedules the deadline after registering the waiter** (`OutcomeStore.java:240-244`). A
concurrent `wake` can finish the waiter before `deadline` is set. `finish` null-checks it (`:120-127`), so the timer
isn't cancelled and later fires a no-op `expire`.
- Fix: schedule before `add`, or cancel after assignment when the future is already done.
- It is harmless but an ordering edge, so under the "get it right" rule it is fixed, not parked.

**B8. The volume lock is keyed by a coordinator that a link thread can change without T.** *Fixed in H6c.2.*
- Evidence: `VolumeRunner` and `GroupVolumeRunner` read the room's coordinator from `transport.topology()` and take
  V of that player, under T read. A regroup made outside the service (in the Sonos app) is applied by a link thread
  with no T, so two commands for one member room can read different coordinators and hold different V locks. Both
  pass `newerApplied`, and the older write can land last. The schedule that H6c.2's test drives: an older
  `group-volume` on room 1 passes its `sameGroup` check (`GroupVolumeRunner.run`, under T read), the speaker is
  regrouped, and the command then takes V of player 1 while a newer `set-volume` on room 2 reads the new group and
  takes V of player 3. The `set-volume` writes and records, and the group write, which had passed its own check
  first, lands last: the speaker ends at the older value. On `origin/main` that test ends at 40 where 10 is
  expected.
- First fix, and why it was not enough: reading the group again once V was held (retry once, then `group-changed`)
  closed the window between reading the topology and holding V, but not the one between the check and the device
  write, which spans whole SOAP round trips: a group-volume that had checked room 2 could be overtaken by a newer
  `set-volume` on room 2 that took V of the new coordinator, and then write the older value.
- Fix: W(p), a fair per-player volume-write lock in `HouseholdLocks` at level 3 (T, then C or V, then W, then the
  state lock, then the platform's). The newer-write check, the device write and the record of one room are atomic
  under its W, so correctness no longer depends on the topology; T write also suffices because W is only taken under
  T. Never two Ws at once, never a W without T, never on a link thread, and nothing takes V or C under W. The
  retry, and any new `group-changed` exit for `set-volume` and the steps, are gone. A group volume takes each
  member's W in turn, and a play takes each room's W under T write.
- Test: `VolumeRegroupRaceTest`, gated on a held device call, with no sleeps. The group volume's first member call
  is held while the room is regrouped and a newer `set-volume` runs to the end; the group volume must skip that room
  as stale. A step variant does the same around the step's read. Lock tests in `HouseholdLocksTest`.

**Dropped, with reasons:**
- **The 3 s settle timeout against ramps.** This is not a bug today: no ramp exists, and whether a Hue transition
  longer than 3 s drops `desired` early depends on whether the bridge reports the target or the current value, which
  is still an open step-3 hardware check. The fix belongs in D13 (`CommandSpec.settleTimeout`). Add the check to 5d.
- **The `AppliedLog` check-then-act.** It was thought correct under V and T (`VolumeRunner`, `PlayWrites`), and the
  contract moves into D3. (Writing the contract down found B8: V was not always the lock every writer took.)
- **Gone twins sharing an id.** This is by design (ADR-0015), so it becomes documentation in D22.
- **The `Subscriber` volatile pair.** It is proven safe and is already in NITS. The comment goes to D24.

## 4. Proposed sequencing

Each PR follows the usual workflow: Opus plans, Sonnet builds, Codex, and zero Sonar issues.

| PR | Scope | Depends on |
|---|---|---|
| **H5.4** (docs) | This file. ADR amendments for D1, D2 and D14 (decisions only). STEP-5 §5c pacts widened (D7). PLAN §8 drift fixed (no mockwebserver3, the weekly PIT promise, the SSDP tag). PLAN §10 "before v1" list. NITS: the `KeyResolver` entry moves to D11. | none |
| **H2c.1** | Sonos link bugs: B2, B4, B6 (with B4's WARN and INFO). | none |
| **H2c.2** | Catalogue and platform bugs: B1, B3, B5, B7. | none |
| **H6a** | D15 logging. Do it first, so the 4e hardware session (due now) has the logs. | after H2c.1 (B4 adds the silence logs) |
| **H6b** | D1 and D2: the reserved `online`/`gone`, `GoneState` in core, Sonos `online` folding in `apiDisabled`, the `home` rule, `ViewReader` reading only `online` and `gone`, and the schema and PLAN §3.4. | H5.4 |
| **H6c.1** | D3, sink half: `DeviceReports`; delete both sinks. **Done.** | H6b (`GoneState` in core) |
| **H6c.2** | D3, ledger half: `CommandLedger` on `ExecutionContext`; delete the `Supplier<CommandQueues>` threads; B8. **Done.** | H6c.1 |
| **H6d** | D4: the volume field rename, `openapi.json` and the tests. **Done.** | none |
| **H6e.1** | D5: `ServiceRules`, the narrowed `ClientRules`, the shared `TestRules`, `Stubborn` and `Pause`, and no `parkNanos` outside the fixtures. **Done.** | H6c.1 |
| **H6e.2** | D6: the `TestPatience` values, the `Eventually` move and the patience edits. **Done.** | H6e.1 |

5c resumes after H6b, H6c and H6e. H6a and H6d can run in parallel with up to three builders (owner, 2026-12-09).

**PLAN §10, "before v1"** (attached to the step that needs each):
- Before step 6: D8 (N services in the deck), D17 (grey-out, `*_problem`), D22 (typed OpenAPI, API.md).
- Before step 8: D9 (generic GET), D27 (artwork under `Accept: image/*`).
- Step 9 design: D13 (the platform ramp runner, per-spec settle), D23 (mirek), D29 (snapshot ownership, owner).
- Hardening tail, after 5c and before 7: D10 (SPI), D11 (naming to core), D12 (service template and Hue seam), D16
  (wake on recovery), D19 (PIT holes), D20 (test seams ADR), D21 (system test, smoke, weekly run), D24 (lock order),
  D26 (`ProblemType` ADR).
- Owner decisions before the v1 tag: D18, D25 (D30 answered 2026-12-11: mute is in v1). D28 is needed before any HAP work.

## 5. Rejected or deferred

| Recommendation | Source | Decision and reason |
|---|---|---|
| Lift `online`/`gone` into `ResourceState`, or compute `available` from `AvailabilityCheck` | extensibility #1, spike §4 | **Rejected.** It is an envelope change for every client, and `AvailabilityCheck` reads `reported`, so it would be circular. D1 gets the same uniformity. |
| One kind name for the home resource, or `GET /v1/info` | clients #3 | **Deferred.** The key-`home` rule (D2) costs nothing. Revisit `/v1/info` with a generic client. |
| A fully data-driven deck (JSON pointers in config) | spike F13, extensibility #12 | **Deferred past v1.** The hand projectors carry real logic (scenes, home vetoes). D8 removes the closed enum, which is the expensive part. |
| A read-only resource mode | extensibility #7, spike F5 | **Deferred** to the first sensor service. It is additive, and v1 has no user for it. |
| `Outcome.Effect`, a per-resource timer registry, `publishOccurrence` with a `CommandId` | spike F3 | **Deferred.** D13 covers v1's long-lived intent. Heating is out of scope for v1. |
| Coalescing or rate-limiting occurrences | extensibility §2 | **Deferred.** v1 has no chatty source. D14's state rule removes the loss risk. |
| A service parent pom, an archetype, `services.yaml`, and abstract OpenAPI and actuator tests | spike F1, F10–F12, extensibility #10 | **Deferred** to step 0 of the third service. They pay back only then, and the rules part is done now (D5). |
| A `DeviceServiceDefinition` bean to stay under fan-out 25 | spike F7 | **Rejected.** D3 and D10 remove the imports that cause it, and the limit stays. |
| Pre-emptively split the 487–497-line files | coupling #7 | **Rejected.** Split along their seams when a change needs it. Splitting with no feature is churn. |
| Converge the `room` and `catalogue` package names; split platform-core into two jars | coupling #8 and #9 | **Rejected.** The domain names differ for a reason, and D5's package rules give the toolkit/runtime split without a module. |
| Inject a `ThreadFactory` into five classes | testability #7 | **Deferred.** D6 first. Inject per class only where a flake or PIT timeout points at it. |
| Incremental PIT; `-T` verify | testability #11 | **Deferred** to the third service. |
| `Freshness` after a host suspend | failure #9 | **Rejected.** The box is a headless server that doesn't sleep, and the window is bounded at 30 s. |
| Sonos backoff with jitter; one lock idiom per module; a narrower fixtures jar | failure #10, state §3, testability #12 | **Nits:** to NITS.md for 7a. |
| Probe metadata while events are silent | failure #8 | **Deferred.** B4 and D15 make the staleness visible, and reconciliation bounds it at 5 min. |
| Hue colour, per-light resources, `lastChange` attribution, per-client auth tokens | clients #10–12 | **Later**, after D28. Keep the state shape open (additive fields). |
| An ArchUnit check that every `reported` type is a copying record | state #9 | **Deferred.** Every current type complies, and D22's typed schemas cover the wire. |
