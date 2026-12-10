# H5.3 spike: a third device service (thermostat) against a simulated device

Throwaway. Branch `spike/h5-thermostat-skeleton`, never merged, no PR. Built 2026-12-10 from `origin/main` at
`c7ae42b`. The question: what does it cost to add a third device service the way the project says it should be done
("a new device type is a new module that adds resource kinds, not new conventions"), and where does the platform
fight you?

Short answer: the runtime contract (queues, state store, events, problems, OpenAPI document, health) works as
advertised, and the Spring context started and served real commands on its first run (the failures that followed were in my assertions, not in the wiring). The cost is everywhere
around it: about a third of the code is copied scaffolding, the gates were each cheap but each caught something,
and four things are missing from the platform for anything that is not "send a command, device answers": commands
that end by themselves, timers that outlive a command, read-only resources, and commands that take longer than the
3 s settle window. deck-adapter cannot show a thermostat without a large code change.

## 1. What was built

`thermostat-service` (port 8784), a module with its own pom, built on `platform-core` and the starter.

- **Resources:** `zones/{key}` (reported: temperatureC, setpointC, mode, heating, boostRemainingSeconds) and
  `schedules/{key}` (reported once at startup, read-only).
- **Commands (all 202 with command id, `Prefer: wait` works):** `PUT /v1/zones/{key}/setpoint`
  (`{setpointC, rampSeconds?}`), `PUT /v1/zones/{key}/mode`, `POST /v1/zones/{key}/boost`
  (`{setpointC?=22, minutes?=30}`; the device ends it).
- **Device:** `SimulatedThermostat`, in memory, Spring-free. A tick moves the temperature (heating with hysteresis,
  cooling to ambient), steps a setpoint ramp and ends a boost on the monotonic ticker (`Deadline`). It tells a
  `DeviceListener` about changes and about boost ends. The service drives the tick from the platform `Scheduler`.
- **Platform used as designed:** `ServiceDescriptor`, `CommandExecutor`, `FamilyProjection`, `AvailabilityCheck`,
  `ApiSummaries`, `CommandQueues.register/updateReported`, `StateStore.publishOccurrence`, `CommandResponses`,
  `ClientIdFilter`. `GET /v1/state`, `/v1/events`, `/v1/commands[/{id}]`, `/actuator/health`, problem JSON and the
  per-resource queues all came from the starter with no service code.
- **Not built (time-box):** an end-to-end `GET /v1/events` test of the boost-end occurrence, the hue-style
  `DeviceStatusProvider` health detail, a CLI/Companion config, `config.example.yaml`, `docs/API.md`, `docs/SETUP.md`,
  README, an ADR and `changelog.d`, Pact provider verification, any deck-adapter change.

### Size

| | files | lines |
| --- | --- | --- |
| `src/main/java` | 27 classes | 1,440 |
| `src/test/java` | 11 classes (85 tests) | 1,020 |
| `pom.xml` | 1 | 182 (hue: 241, sonos: 226) |
| `application.yaml`, `spring.properties` | 2 | 28 + 3 |
| `openapi.json` (generated, committed) | 1 | 561 |
| Edits outside the module | root pom (1 line), `ci.yml` (3), `image.yml` (2), `deploy.sh` (1), `compose.yaml` (4) | |

Roughly 450 of the 1,440 main lines and 300 of the 1,020 test lines are copied scaffolding (section 2). The
thermostat logic itself (device, specs, projection, validation) is under 700 lines.

### What the gates cost

All gates ran with no suppression, exclusion or threshold change.

| Gate | Cost to me | What it caught |
| --- | --- | --- |
| Checkstyle (style, Javadoc on public, metrics) | one failure | `ClassFanOutComplexity` 29 > 25 in the one wiring class (`ThermostatBeans`, 10 beans). Split into `ThermostatBeans` and `SimulationBeans`. See F7. |
| SpotBugs + FindSecBugs | one failure | `FE_FLOATING_POINT_EQUALITY` on `setpointC == targetC` in the ramp step. Restructured to compare the gap, no suppression. |
| ArchUnit layers | designed up front, no build failure | I wrote `ThermostatLayersArchitectureTest` first (config, api, command, zone, device). My first `CatalogueController` took the device directly and would have broken `Api` may not reach `Device`; I fixed it before the build by reading the rule, not because the build said so. A `*ArchitectureTest` copy (`ThermostatArchitectureTest`) also needed a hand-edit of the sibling-service ban (F2). |
| Wall-clock rules (ADR-0027) | zero | The device only uses `Deadline`; `WALL_CLOCK_OWNERS = Map.of()` passes. The rule never fought me, but it is also why the boost timer had to be on the ticker, and I could not use `Clock` for the boost remaining seconds (I used `Deadline.remaining`). |
| Dependency analysis (ADR-0026) | two failed runs | The copied pom declared 8 dependencies the thermostat does not use (`slf4j-api`, `jackson-core`, `jackson-annotations`, `spring-core`, `json-path`, `logback-classic`, `logback-core`, `awaitility`). Removing `json-path` meant I could not use MockMvc's `jsonPath(..)` matcher (it loads json-path reflectively; deck-adapter has a sanctioned ignore entry for exactly this), so I rewrote the API test around Jackson. See F11. |
| JaCoCo 95% line / 90% branch per class | passed first time | Only because I wrote a test for every class (about 0.7 test lines per main line). The per-class rule bites hardest on tiny classes: a class with two branches and one untested path fails. |
| PIT (`-Ppit`, threshold 85) | passed, 92% (210 of 228), 2:15 min locally | 14 survivors left unexamined (spike). One CI matrix line was enough; the root pom's `excludedClasses` (`*.config.*`, `*.api.*`) apply by wildcard. |
| Time | | A full `./mvnw -pl thermostat-service -am clean verify` is 5:10 to 8:10 (the final green run, with the machine busy), of which platform-core (1:52) and the starter (1:33) are re-tested every time and the module itself is 1:00. A fast loop that filters tests to the module (`-Dtest='org/gregochr/home/thermostat/**' -Dsurefire.failIfNoSpecifiedTests=false`) is about 1:55 with Checkstyle, dependency analysis and SpotBugs. I ran about nine Maven builds to get green. |

## 2. Boilerplate that is copied from hue or sonos and should be in the platform

Everything here was a copy-and-rename, and each copy is a place where the three services will drift.

| Copied piece | Source | Lines | Why it is not service logic |
| --- | --- | --- | --- |
| Module `pom.xml` (13 Spring/Jackson/Tomcat declarations the dependency analysis demands, test-jar block, PIT profile with `targetTests` override and `-Dhome.test.patience`, dependency-analysis ignore for springdoc, fat-jar plugin) | `hue-service/pom.xml` | about 140 | Identical in hue and sonos apart from the artifact id. |
| 4 architecture tests: `*ArchitectureTest` (Spring only in api/config, no stdout/generic exceptions/JUL/field injection, no sibling service), `*LayersArchitectureTest`, `*TestRulesArchitectureTest` (no sleep, no `any*`, no `lenient`), `WallClockArchitectureTest` | `hue-service/src/test/.../Hue*.java` | 194 in hue, about 170 here | Only the package names and the layer list are the service's. |
| `OpenApiDocumentTest` (generate, compare with committed `openapi.json`, every path present, every op has a problem response) | hue | about 95 | Only the path list is the service's. |
| `ActuatorTest` (health only, nothing else exposed) | hue | about 10 here | Identical. |
| `Application` class, `application.yaml` (actuator exposure, springdoc off, `import: file:/config/config.yaml` unless `test`), `server.port: ${x.server-port:N}` | hue | 21 + 28 | Identical. |
| `spring.properties` (`spring.test.context.cache.pause=never`) | hue | 3 | Needed by any service whose lifecycle is one-way; a trap if forgotten (restarted contexts fail). |
| `XxxApiSummaries` | hue `HueApiSummaries` | 25 | Mechanical. |
| `CatalogueController` + a `Body` record | hue/sonos | 35 + 15 | `GET /v1/catalogue` is in the scope for every service but the platform serves `/v1/state`, `/v1/commands` and not this. |
| `XxxProblems` (offline, unknown, invalid) | hue `HueProblems` | 55 | Same three problems. Core's own `Problems` is package private (`platform-core/.../command/Problems.java:13`), so services cannot reuse `deviceOffline` / `unknownResource`. |
| `XxxKinds` (service key, kinds, id factories) | hue `HueKinds` | 35 | Mechanical. |
| `XxxSpec` sealed interface with the default hooks | hue `HueSpec` | 35 | Four of the six `CommandSpec` hooks have the same default in hue and sonos (`dependsOn`, `readsAtRunTime`, `staleAfter`, `combineWith`). |
| `XxxCommands` dispatcher (503 offline, then 404 unknown key, then 400 bad body, then enqueue) | hue `HueCommands` | 90 | The order is a convention written in `HueCommands`' Javadoc and re-implemented per service. |
| `QueueSink` | hue and sonos | 38 | **Byte-identical in hue and sonos** apart from the package and one Javadoc word. I avoided it (F6) but the next service will copy it. |
| `XxxLifecycle` (`SmartLifecycle`, phase `MAX`, `@DependsOn("serviceLifecycle")`) | hue `MonitorLifecycle` | 45 | The ordering rule (stop before the queues drain) is documented in that class, not enforced. |
| `StubBeans.Halting` (a `Halter` that records) | hue | not needed here | Hue and sonos each have their own; the starter's test-jar already has `RecordingHalter`. I did not need one: the watchdog never fires in a short test. |

### Suggested platform change (F1)

- A **service parent pom** (or a Maven profile activated by a marker file) that holds the dependency set, the PIT
  profile, the springdoc/ignore entries and the fat-jar plugin; a service pom becomes about 30 lines. Size M.
- **Reusable rule sets** in platform-core's test-jar: `ServiceRules.standard(base)` returning the
  architecture/layers skeleton and the test rules, so a service test is `@ArchTest static final ... = ServiceRules...`
  plus its layer list. The wall-clock and client rules already work this way (`WallClockRules`, `ClientRules`);
  the other three do not. Size S.
- An **abstract OpenAPI contract test** and **actuator test** in the starter's test-jar. Size S.
- A `scripts/new-service.sh` or a Maven archetype that generates the module, the CI/compose/deploy lines and the
  docs stubs (F12). Size M, and it is the cheapest way to make the checklist in section 8 impossible to forget.

## 3. Friction points

Each: what I tried, where it got in the way, my workaround, a suggested change with a size. Ranked list at the end.

### F1. A new service is a copy of an old service

See section 2. Cost: about 30% of the code and every gate's configuration, all reviewed again as if new. Suggested
change as above, total size M; it saves the most per future service (heating, doorbell, Apple Home).

### F2. The "services never call each other" rule is a hand-written list, so a new service is invisible to it

- **Trying to:** keep thermostat from depending on hue or sonos, and the others from depending on it.
- **In the way:** `HueArchitectureTest.NO_SERVICE_DEPENDS_ON_ANOTHER` lists `sonos` and `deck`;
  `SonosArchitectureTest.java:79-80` lists `hue` and `deck`; `StarterArchitectureTest.java:51` lists all three. None
  lists `thermostat`, so after this branch hue could import a thermostat class and the build would pass. My copy
  inherited hue's list (`sonos`, `deck`), which does not ban `hue`, so I had to edit it by hand to ban `hue`,
  `sonos` and `deck`. The deck-adapter side is different and better: a
  `maven-enforcer` ban on `org.gregochr.home:*` except platform-core and the starter (`deck-adapter/pom.xml:174-186`)
  already covers any future service.
- **Workaround:** edited my own list; did not touch hue, sonos or the starter (they would each need one more name).
- **Suggestion:** one rule in platform-core's test-jar, `ServiceRules.noSiblingServices(ownBase)`, that bans every
  `org.gregochr.home.*` package except `platform`, `deck` rules and the own base, so a new service is covered with no
  edit anywhere. The same for the enforcer rule in the services' poms (ban all `org.gregochr.home:*-service`
  except itself). Size S.

### F3. A command that ends by itself (boost) and timers that outlive a command

- **Trying to:** "boost for 30 minutes", where the boost ends without any caller.
- **Model I chose:** the device owns the timer (as a real thermostat does). `BoostSpec` is an ordinary
  `Succeeded` command in the `setpoint` family; when the timer runs out the device reports the old setpoint and
  `DeviceReporter.boostEnded` publishes a `boost-ended` occurrence (`StateStore.publishOccurrence`,
  `platform-core/.../state/StateStore.java:156`). It works, and the ordering (report, then occurrence) holds
  because both calls happen on the tick thread.
- **Where the platform gets in the way:**
  1. A command has only two lives: queued/running, and a final `Outcome`. There is no "succeeded and still
     in effect until T", so the command's record says `succeeded` forever and says nothing of the end. The end is
     visible only as a state change and an occurrence, with **no link to the command id**: `publishOccurrence(ResourceId, Object)`
     takes a free payload and the executor has no hand-off to put the id in it (the device would have to carry it).
  2. Had the **service** owned the timer (the usual case for a dumb device, and for any cross-device "movie mode"
     later), there is nothing to build it from. The platform has a `Scheduler`, but: (a) the follow-up has to enter as
     a synthetic command through `CommandQueues.enqueue` with a made-up client id, which needs the lazy
     `ObjectProvider<CommandQueues>` dance (F6); (b) a later `SetpointSpec` must cancel the timer, but `covers()`
     only supersedes *queued* commands, not timers; (c) timers must stop before the queues drain
     (`MonitorLifecycle`-style ordering, per service, by hand); (d) a restart forgets them (hue accepts this for
     snapshots, AGENTS.md "deliberate decisions"; a heating boost that vanishes on restart is not the same).
  3. `desired` for a boost is a plain target (`SetpointValue(22)`), so a client sees "22 desired" and then "19
     reported" at the end with no desired in between; nothing says "reverting at T". I derived this from reading
     `DesiredTracker.fold` and did not exercise it in a test.
- **Suggestion:** two small additions, in this order.
  - `Outcome.Succeeded` gains an optional `Effect(endsAfter: Duration)` and the platform publishes `command` event
    updates (`status: ended`) when the effect ends, driven by the ticker and the state store's scheduler, cancelled
    when a superseding command for the same family succeeds. Size M (core: `Outcome`, `Settler`, `OutcomeStore`,
    `CommandEventData`, the OpenAPI schema; starter: nothing).
  - A per-resource **timer registry** on `CommandQueues` (`schedule(resource, family, key, delay, spec)`) whose entries
    are cancelled by `covers`-style supersession and at shutdown. Size M.
  - Minimum: let `publishOccurrence` take an optional `CommandId` so a client can correlate. Size S.

### F4. The 3 s settle window cannot describe a ramp (or any slow device)

- **Trying to:** "set the setpoint with an optional ramp".
- **In the way:** `desired` for a successful command lives until a matching report or the global
  `QueueConfig.settleTimeout` (`QueueConfig.java:12`, default 3 s, used at `DesiredTracker.java:180`). A ramp of ten
  minutes reports intermediate setpoints that never match the target, so after 3 s the desired value is dropped
  while the zone is still ramping, which is exactly when a client needs to see the intent. A thermostat's
  "reaching the temperature" is slower still.
- **Workaround:** none in the service; the family projection can only widen the tolerance. I left the ramp as is and
  record the effect (desired disappears after 3 s). Not exercised in a test.
- **Suggestion:** `CommandSpec.settleTimeout()` (default empty = the queue's), read in `DesiredTracker`. Size S
  (one interface method, one line in the tracker, tests). It also fixes sonos group volume ramps if they ever need it.

### F5. No read-only resource

- **Trying to:** a `schedule/{key}` resource that is state only.
- **In the way:** `CommandQueues.register(resource)` (`CommandQueues.java:99`) always builds a `ResourceQueue`, a
  virtual-thread worker, a liveness entry and a state seed, and `enqueue` will accept any spec for it. Hue's
  scenes and lights avoid this by not being resources at all (catalogue only), which does not give them state
  or events. The only guard against a command to `schedules/hall` is that my controller has no endpoint for it.
- **Workaround:** registered it as a normal resource; nothing enqueues to it.
- **Suggestion:** `register(resource, Mode.STATE_ONLY)` with no queue/worker, `updateReported` allowed, `enqueue`
  answering 404 `unknown-resource` (or 405). Size S-M (the queue map and liveness registry assume a queue for each
  resource; start with a null-object queue).

### F6. The wiring cycle, and `QueueSink` copied in hue and sonos

- **Trying to:** push device changes into the platform.
- **In the way:** device -> listener -> `CommandQueues` -> `CommandExecutor` -> device is a cycle for the bean graph.
  Hue and sonos both break it with an identical `QueueSink` holding `ObjectProvider<CommandQueues>`
  (`hue/config/QueueSink.java`, `sonos/config/QueueSink.java`, 38 lines each, identical apart from the package).
- **Workaround:** my executor needs only the device, and the listener bean (`DeviceReporter`) is added to the device
  in a `SmartInitializingSingleton` that already has the queues, so there is no cycle and no `ObjectProvider`.
  That works for a device that exposes `addListener`; hue's and sonos's clients are built with their sink and
  cannot.
- **Suggestion:** the starter provides a `DeviceReports` bean with `register`, `report`, `occurrence` that resolves
  the queues lazily itself, so no service writes a sink. Size S.

### F7. Checkstyle's fan-out limit of 25 hits the minimum wiring of a minimal service

- **In the way:** `ThermostatBeans` first held 10 beans (descriptor, device, catalogue, resource registration,
  lifecycle, availability, summaries, projection, executor, commands) and failed `ClassFanOutComplexity` at 29
  (`build-config/checkstyle.xml:122-124`, max 25). Hue splits for the same reason (`HueBeans`, `BridgeBeans`).
- **Workaround:** split the configuration into two classes, `ThermostatBeans` (platform contract) and
  `SimulationBeans` (device).
- **Suggestion:** do not lower the limit; remove the need: a single `DeviceServiceDefinition` bean (executor,
  projection, availability, summaries, kinds) that the starter unpacks, replacing five bean methods and making the
  required parts impossible to forget (today a missing `FamilyProjection` is a startup failure, which is good;
  a definition record makes it a compile error). Size S-M.

### F8. Command intake conventions live in each service

- The order 503 (offline) before 404 (key) before 400 (body) before enqueue is in `HueCommands`' Javadoc and in my
  `ThermostatCommands.resolve`, and the platform enqueue repeats two of the checks (`unknown-resource`,
  `AvailabilityCheck`). My `ThermostatCommands` also checks offline itself so a client never reads a bad key for an
  unreachable device, because the queue's own check runs after the key lookup.
- **Suggestion:** a platform `CommandIntake` helper (`intake.offlineThenKnown(resource).body(validator).enqueue(spec)`)
  and public `PlatformProblems` (F1). Size S. Fixes the duplication of three problems per service.

### F9. Hue and sonos differ in shape, so you pick one and copy it

| Aspect | hue | sonos | I copied |
| --- | --- | --- | --- |
| Package for "what exists" | `catalogue` (+ `bridge` client) | `room` (+ `device`, `upnp`, `upnp/link`) | hue's idea, named `zone` |
| `XxxSpec` defaults | 4 defaults, each spec says its family and `covers` | 6 defaults incl. empty family, `covers` false; shared constant `RELATIVE_LIMIT` | hue's |
| Offline | one service-wide flag (`HueAvailability`: `!service.ready()`) | per resource from cached reported state (`SonosAvailability`: `!room.online()`) | hue's (device-wide flag); per-resource is the more general one |
| Resource registration | `SmartInitializingSingleton` once the catalogue exists | same, in `LinkBeans.startAssembler` | same |
| Sink | `QueueSink` | `QueueSink` | avoided (F6) |
| Lifecycle | one `MonitorLifecycle` | `LinkLifecycle` + `LinkShutdown` | hue's one |
| Health detail | none | `DeviceStatusProvider` | none |
| Command URLs | `{kind:rooms\|zones}` regex in one controller; POST for actions, PUT for `light` | fixed `/v1/rooms/{room}/...`; POST for actions, PUT for set-value | sonos's fixed path (clearer OpenAPI), PUT for set-value |
| Controllers | one command controller + catalogue | command controller + room controller + catalogue | hue's |
| Test support | local `StubBeans`, `AppRunner`, `Fx` | local `testing` package, `TestNetwork` | neither (F10) |

None of this is wrong, but nothing says which is the convention. The platform needs a worked reference service.
The starter's own test fixtures already hold one (`LampBeans`, `LampSpecs`, `FakeLampExecutor` in
`platform-spring-boot-starter/src/test/.../fixture`), but it is test code.

- **Suggestion:** promote the lamp fixture into `docs/` as the written reference service, or make the thermostat
  skeleton (or its successor) the template the archetype of F1 generates; and add an ADR line for the three open
  choices: per-device vs per-resource availability, URL shape, and PUT vs POST. Size S (docs) + M (archetype).

### F10. Test fixtures: the platform's are reusable, the service-level ones are not

- **Reusable as is, from `platform-core`'s test-jar (one pom block):** `ManualTicker`, `ManualClock`,
  `ManualScheduler`, `PackageSlices`, `WallClockRules`. I used all five with no copy and no change. This part of the
  design works very well.
- **Copied or rewritten:** `AppRunner`, `StubBeans` (a stub executor and a halter), the Spring test base
  (`HueApiTestBase`). I wrote a smaller `ThermostatApiTest` that runs the real executor against the simulated device
  and moves the device by hand (`thermostat.tick=1h` so the schedule never fires), which needed no stub at all.
  That works for a simulated device; a service with a network device needs the stub-executor route.
- **Problems met:** (a) Boot 4 moved `AutoConfigureMockMvc` to `org.springframework.boot.webmvc.test.autoconfigure`
  (I had the old package in my head; the only way to find the new one is to open a sibling module); (b) the Spring
  tests share one context, so they share the simulated device: my tests are order-independent only because each uses
  its own zone/field, a hazard that a fixture should remove (a `@DirtiesContext` base or a resettable device);
  (c) `-am` re-runs platform-core's and the starter's tests on every `verify` (3:30 of the 5:10) because the
  test-jar comes from the reactor; there is no documented way to build one module against the already-built upstream.
- **Suggestion:** a `ServiceAppTest` base class in the starter's test-jar (context with the `test` profile, MockMvc,
  async dispatch helper `sendAndWait`, problem matchers, `RecordingHalter`, a `ManualScheduler` primary bean) so a
  service's API test is its commands and nothing else; and add to `docs/DEVELOPMENT.md` the fast loop command (the
  `-Dtest` filter above). Size S-M (the base class), S (docs).

### F11. Dependency analysis: the runtime-only traps

- Working list of what the analysis demanded of a service that has no network client and no TLS, for the next
  author: declare Spring Boot, autoconfigure, beans, context, core (only if a main class uses it), web, `tomcat-embed-core`
  (servlet API), `jackson-databind`; test: `spring-boot-test`, `spring-boot-webmvc-test`, `spring-test`,
  `junit-jupiter-api/params/engine`, `assertj`, `mockito-core`, `archunit`, `archunit-junit5-api`, `archunit-junit5-engine`, the platform
  test-jar, springdoc (test, ignored by the root list). Not needed: `slf4j-api` (I never log), `jackson-core`,
  `jackson-annotations`, logback, awaitility, hamcrest, json-path.
- **The trap:** MockMvc's `jsonPath(..)` matcher needs `json-path` at run time and no class names it, so a service that
  uses it either carries a declared-but-unused dependency (fails) or an ignore entry (a reviewed exception). Hue's
  tests use `JsonPath` directly, deck-adapter has the ignore entry. I chose to rewrite the tests around Jackson.
- **Logback:** ADR-0026 says logback is declared in runtime scope in each service so that it stays in the fat jar.
  The thermostat has no test that names logback, so analysis flags it as unused. I removed both declarations. I did not
  check the fat jar for `logback-classic` and JSON logging (the platform's logging config), which is a gap in this
  spike: a service with no log capture test could ship without logging if the starter stops pulling it
  transitively.
- **Suggestion:** a documented, copyable dependency block (or the parent pom of F1), and one test in the starter's
  test-jar that asserts "the fat jar of a service contains logback and the JSON layout" so no service needs a log
  test to justify the dependency. Size S.

### F12. Wiring a module into the repo is a checklist of hand-maintained lists

Done on this branch: root pom `<modules>` (1 line); `ci.yml` PIT matrix (3 lines; one shard is enough at 2:15
locally); `image.yml` build-only matrix (2 lines, port 8784); `deploy.sh` `port_for` (1 line); `compose.yaml`
(4 lines, the `*service` anchor needed no change).
Not done, but a real service needs them:

- `image.yml:154`, the *publish* matrix, lists only hue; `deploy.sh:34` defaults `modules` to `hue-service`. (Sonos is in neither, so this
  list is already behind.)
- `config.example.yaml` (a `thermostat:` section), `docs/SETUP.md`, `docs/API.md`, README table, `AGENTS.md`
  deliberate-decisions entries, an ADR, `changelog.d/` entry, `docs/DEVELOPMENT.md` PIT shard table.
- **Ports are a registry with no home.** My first choice, 8783, is deck-adapter's default (`DeckProperties.java`,
  default `8783`), and the same numbers live in `Dockerfile` args (`image.yml`), `deploy.sh`, `DeckProperties`
  (`sonosUrl` 8781, `hueUrl` 8782), `application.yaml` files and `docs/SETUP.md`. I found the collision only by
  reading `DeckProperties` and moved the thermostat to 8784.
- The pit profile needs the `targetTests` override in the module pom (copied), or the upstream test classes arrive on
  the test classpath in a reactor build.
- Pact: ADR-0018 plans consumer tests in deck-adapter verified by every service, but the repository has no provider
  verification yet (`pact` appears in the root pom and one Companion test only), so there was nothing to add. A third
  service doubles the matrix.
- **Suggestion:** one `services.yaml` at the root (name, module, port, secrets, PIT shards) read by a tiny script that
  renders the compose file, the CI matrices (`fromJSON`), `deploy.sh`'s port table and the README table, with a CI check
  that the pom's module list equals the file. Size M, and it also removes the port collision class.

### F13. deck-adapter cannot show a thermostat without code changes

- **Trying to:** see whether the deck could display "hall 18.2 / 19.0 heating" with no change.
- **Answer: no.** It is closed over exactly two services:
  - `ServiceName` is an enum of `HUE` and `SONOS` (`events/ServiceName.java:4-10`); 25 places refer to it. `DeckStreams`
    builds one mirror, freshness and loop per enum value (so a new value gets a stream for free) but
    `DeckLayout.eventsUri` and `DeckProperties` (`sonosUrl`, `hueUrl`) carry one URL per service.
  - `View` is `sealed ... permits HueGroupView, HueHomeView, SonosRoomView, SonosHomeView` (`events/View.java:7`);
    `ViewReader` (`private enum Kind { HUE_GROUP, HUE_HOME, SONOS_ROOM, SONOS_HOME }`, line 59) decides by service and
    resource head what a path is and reads named fields (`online`, `reportedBrightness`, ...). A `zones/...` path of an
    unknown service is dropped.
  - `VariableProjector`, `VariableNames` (210 lines), `UnresolvedKeys` switch over those view types; the variable
    names themselves are fixed by the layout (`sonosRooms`, `hueRooms`), and Companion rejects a variable that the
    exported config does not define (404), so `companion/` needs the new variables too.
- **What it would take (estimate):** `ThermostatZoneView` record + `View` permits + `ViewReader` kind and field reads +
  `VariableProjector`/`VariableNames`/`UnresolvedKeys` cases + `DeckProperties.thermostatUrl/thermostatZones` +
  `DeckLayout` + the Companion export (variables and a button page) + deck-adapter unit and Pact consumer tests + a
  provider verification in the thermostat module. About 10 files and 600 to 900 lines. Size L.
- **Suggestion (the real change):** make the adapter data-driven. `config.yaml` maps service, resource path and a
  JSON pointer to a variable name (`thermostat:zones/hall:/reported/temperatureC -> hall_temp`), and the adapter reads
  any service's `/v1/events` generically with the existing envelope. Fixed domain rules stay only where they exist
  today (the `online` freshness rule, the Sonos home). Pays back from the second new service. Size L, once.
  Cheaper first step: let the adapter follow *N* services from a list in config and carry a generic `GenericView`
  (a bag of pointers). Size M.

### F14. Smaller things worth noting

- **Report vs occurrence is two paths:** `updateReported` (through the queue lock and settling) and
  `publishOccurrence` (straight to the store). Ordering holds only because the device calls them in order on one
  thread. A device with two threads could publish the occurrence first. A single `report(resource, state, occurrence)`
  would make the guarantee API-level. Size S.
- **`Outcome.Executed` forces a result for an executor that only talks to a local simulation;** nothing wrong,
  but `ExecutionContext` is a 6-component record of which I used one component (`resource`). The timing helpers
  (`runDeadline`) would be needed only by network devices; a `LocalExecutor` functional interface would hide the rest.
  Size S, optional.
- **`/v1/events` for my zones was not tested end to end.** The OpenAPI and `/v1/state` paths are. Add one test that
  subscribes and asserts the `boost-ended` occurrence follows the report, once the F3 shape is decided.
- **The spec hooks are easy to get subtly wrong** (a `covers` that forgets one of its siblings). `BoostSpec` and
  `SetpointSpec` each name the other by `instanceof`; adding a fourth setpoint-family spec means editing three
  classes. A `family`-scoped default (`covers` = "same family, same-or-lower priority") would remove that.
  Size S-M.

## 4. deck-adapter

See F13. Summary: closed enum, closed sealed type, fixed variable names, one URL property each; the deck shows a
thermostat only after a large change (size L). It would also need the new service's resources to keep the `online`
convention (`reported.online`) that `UnresolvedKeys` reads for the home resource; my zones do not report `online`
(the device-wide flag is only in the availability check), so a generic adapter needs a documented `online` or
`available` field in every service's reported state. A platform-level `available` flag on every reported state
(set from `AvailabilityCheck`) would give every client that for free. Size S.

## 5. Wiring into root pom, compose, CI and PIT

See F12. In particular:
- **Root pom:** one `<module>` line; the dependency analysis and the enforcer apply automatically (so does the `pit`
  profile's `excludedClasses`). No new ignore entries.
- **Dependency analysis:** per F11, two failed runs and no exceptions needed.
- **PIT sharding:** one matrix line, no `pit.targetClasses`; at 228 mutations and 2:15 min the module fits in one
  shard (hue's `bridge` alone is about 21 min). The three `ci.yml` lines are copy-paste. Shard timing for a service
  with a real device client would be dominated by the client, like hue's.
- **Compose:** 4 lines. The `x-service` anchor makes a service cheap; the `hue.app-key` secret shows that secrets stay
  per service.

## 6. Ranked: what costs each future service the most

1. **F1: copied scaffolding** (pom, 4 architecture tests, OpenAPI test, application class and yaml, summaries, kinds,
   problems, spec defaults). About a third of the code, copied from a sibling that will have moved on. Fix: parent
   pom + reusable rules + abstract tests + archetype. Size M.
2. **F13: deck-adapter is closed over two services.** Every new device is 600 to 900 lines of client change plus
   Companion config. Fix: data-driven adapter. Size L (M for the first step).
3. **F3: commands that end by themselves and service-owned timers.** Every heating, doorbell and "movie mode" feature
   needs it; there is no model, so each service will invent one. Fix: outcome effects and a timer registry. Size M each.
4. **F12: hand-maintained module, port, image, compose, deploy and docs lists** (plus port collisions). Fix:
   `services.yaml` + render script. Size M.
5. **F4: global 3 s settle window.** Slow devices (ramps, heating, any cloud device) lose their desired state while
   still working. Fix: `CommandSpec.settleTimeout()`. Size S.
6. **F2: sibling-service isolation is a hand list** (so a new service is silently unprotected in hue, sonos and the
   starter). Fix: a computed rule. Size S, and it is a correctness gap, not only cost.
7. **F5: no read-only/state-only resource.** Schedules, sensors, energy meters all want it. Fix: `Mode.STATE_ONLY`.
   Size S-M.
8. **F6, F7, F8: the sink cycle, the fan-out limit and the intake conventions** (each service rewrites a sink, splits
   its wiring and re-decides the 503/404/400 order). Fix: `DeviceReports`, `DeviceServiceDefinition`, `CommandIntake`
   and public `PlatformProblems`. Size S each.
9. **F10/F11: fixtures and dependency-analysis traps** (the service-level test base; the five-minute `-am` loop;
   the json-path and logback exceptions). Fix: `ServiceAppTest` base, fast-loop docs, a dependency block. Size S-M.
10. **F9: no written reference service**, so each author picks between hue and sonos for ten small decisions. Fix:
    docs + the archetype. Size S.

## 7. What worked well

- The runtime contract: with seven small classes (descriptor, executor, projection, availability, summaries,
  catalogue) a service gets queues, 202/`Prefer: wait`, state, SSE, commands listing, problem JSON, health,
  OpenAPI and shutdown ordering. No platform code was changed or needed to be.
- The test-jar fixtures (`ManualTicker`, `ManualScheduler`) made the device and lifecycle tests deterministic with no
  sleeps (the `no sleep` rule held without effort).
- Every gate gave a precise, local, fixable message; none needed a suppression.
- The wall-clock rule's "owner" mechanism cost nothing for a service with no wall-clock need.

## 8. Checklist for the next service (what this spike did, and did not)

Done: module + pom; kinds; specs; executor; projection; availability; summaries; controllers; wiring; properties;
layers, architecture, test-rules and wall-clock tests; OpenAPI drift test; actuator exposure test; compose, CI PIT
and image matrices; deploy port.
Not done: `docs/API.md`, `docs/SETUP.md`, README, `config.example.yaml`, ADR, `AGENTS.md`, `changelog.d`, publish
matrix, hue/sonos/starter sibling-ban edits, Pact provider verification, deck-adapter, Companion export.
