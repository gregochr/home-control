# AGENTS.md — review rules for home-control

Local device services (Sonos, Hue, more to come) and their clients. Java 25, Spring Boot 4.1, one Maven
multi-module repo. Reviewers (Codex, Claude, people) check every PR against these rules. Read `CLAUDE.md` for the
decided architecture and `docs/PLAN.md` for the API and event detail before flagging a design choice.

## Code Review Rules

Report prioritised findings with `file:line` references: **P0** crash, data loss or security; **P1** correctness;
**P2** the rest. State what you did not examine. Style, formatting, Javadoc presence, size and complexity are
gated by Checkstyle, SpotBugs and SonarCloud in CI: don't spend findings on them.

Mark a finding that changes no behaviour a user or client can see (naming, a weak test name, a log line, an
equivalent mutant) as a **nit**. Nits are recorded in `docs/NITS.md` and fixed in the nit sweep before v1, so they
don't block a merge. Never call something a nit if it can lose state, leak an identifier or flake a build.

Focus on:

1. **Concurrency.** Commands run on per-resource queues (virtual threads), in order for each resource, with the
   Sonos topology read/write lock (group and ungroup take the write lock), a per-coordinator lock held for each
   whole transport sequence (play through favourite, stream and item), a per-group volume lock for every volume write
   (`group-volume` holds it for its whole sequence), and the FIFO bridge limiter for every Hue call.
   Look for commands for one resource that could run out of order or in parallel, a Sonos command that skips the
   topology lock, a transport sequence that releases the coordinator lock part-way or takes it before the topology
   lock, a volume write outside the volume lock or holding it together with the coordinator lock, a Hue call
   that bypasses the limiter, state updated from two threads without a guard, and blocking device
   calls on a request thread (endpoints must enqueue and return 202). For Sonos also (STEP-4, "The lock layer"): a
   lock wait that isn't timed against the command's deadline, a plain (barging) `tryLock()`, a read-to-write
   upgrade of the topology lock, two coordinator or volume locks held at once, a device lock taken from a NOTIFY,
   renewal or probe thread, a topology listener or player-health callback that does work on the calling thread
   instead of handing it to a link thread, and I/O under the state assembler's lock.
2. **Device failure.** A speaker or the bridge can vanish at any moment. Every device call needs a timeout; a
   failure must mark the device offline, never crash a queue or leak a subscription. Offline-at-enqueue is 503.
3. **Event subscriptions.** Sonos UPnP subscriptions must be renewed before they expire and cancelled on shutdown;
   the Hue event stream must reconnect. Look for subscriptions that are never renewed, renewed twice, or leaked.
4. **API contract.** Paths are under `/v1`. A change to a request, response or event payload must update
   `docs/API.md` (and `docs/PLAN.md` where it describes the design), the committed `openapi.json` and the Pact tests
   in the same PR. `ApiDocumentationTest` fails if an endpoint is missing from or extra in `docs/API.md`; it cannot
   see a stale body field or problem type, so check those by hand.
   Breaking changes are free until `v1.0.0` (semver 0.x: a `v0.x.y` release may break the API, owner, 2026-12-10), but
   a decided one needs `docs/H5-REVIEW.md` or an ADR and a `changelog.d/` entry marked breaking. From `v1.0.0` a
   breaking change needs `/v2` beside `/v1`.
5. **Layering.** Services never depend on each other. `client`/`upnp` packages import no Spring. Anything that
   combines devices belongs in a client (such as `deck-adapter`), not in a service. ArchUnit enforces most of this;
   flag what it can't see.
6. **Security.** No secrets in code, logs, responses or test fixtures (the Hue key is a compose secret file, never
   an environment variable). Hue TLS verification must not be weakened. XML from speakers is untrusted: parsers
   must disable external entities.
7. **Tests.** New behaviour has tests that would fail without it. Flag broad Mockito `any()` / `lenient()`,
   assertions that only check "not null", and tests that sleep or park a thread instead of waiting on a condition
   (`TestRules`, ArchUnit, enforces the mechanical part). **Patience:** a real wait uses `TestPatience`
   (`PATIENCE`, `NETWORK`, `READS`), never a literal; a timeout handed to the code under test or a fake server's
   hold is `SOCKET`; a value on a manual clock is a domain value. Flag a literal wait, a wait that is shorter
   than a real production period on its passing path (add the period as a floor), a hang guard or `@Timeout`
   with no comment saying why it is not patience, and a wait that can pass by luck of the schedule
   (PLAN §8, "Test patience").
8. **Changelog.** Every PR adds a `changelog.d/YYYYMMDD-<slug>.md` entry.

## Deliberate decisions — do NOT flag these as bugs

Where a decision has an architecture decision record, the entry links to it (`docs/adr/README.md`).

- Sonos player health ([ADR-0043](docs/adr/0043-only-a-check-counts-silence.md), `docs/STEP-4.md` "Player
  health"): only a check (the probe of a player) can count a timeout; every other timeout, a command's or a
  SUBSCRIBE's, only asks for one. Two silent checks started 10 s apart mark offline; a hard failure still does at
  once, so a 503 is honest. A NOTIFY or a discovery reply never sets a player online (they can be spoofed): it only
  asks for a check, and voids a silence or a hard failure for one sign only until the player answers. A speaker that
  accepts connections but stalls 15 to 30 s shows offline briefly. Quick checks trigger no topology read; the probe
  does.
- A Sonos player going offline, and coming back, is logged at INFO, not WARN: portables sleep and players reboot, so
  offline is normal, not a fault (H2c.1). A refused or unanswered GENA SUBSCRIBE stays WARN.
- `online` and `gone` are reserved members of every resource's `reported`: `online` means "commands can work" and
  folds in each service's own vetoes (Sonos `apiDisabled`; Hue `tlsFailed`, `keyRejected`), with the specific flags
  kept as diagnostics; `gone: true` means commands get 404 (`GoneState`, in `platform-core`). The service-status
  resource is `<statusKind>/home`, and `home` is deliberately not a reserved key (a room named "Home" is
  `rooms/home`). The deck reads only `online` and `gone`. Do not add a per-service availability rule to a client.
  [ADR-0004](docs/adr/0004-uniform-resource-command-state-shape.md) (amended 2026-12-10)
- A PR merges only with zero open SonarCloud issues, code smells included, not just a passing quality gate
  (owner, 2026-12-08). A Sonar issue is never a nit and never suppressed.
  [ADR-0020](docs/adr/0020-nits-ledger-and-get-it-right.md)
- Elapsed time never comes from the wall clock, and an ArchUnit rule in every module enforces it (H3 follow-up D2,
  `WallClockRules` in `platform-core`'s test fixtures, one `WallClockArchitectureTest` per service and the starter).
  In `src/main` it bans `Duration.between(Temporal, Temporal)`, `Instant.isBefore`/`isAfter`/`compareTo`, direct
  `System.nanoTime()`/`System.currentTimeMillis()` (only `Ticker` reads them) and the `java.time.Clock` type, except
  in a **named list of wall-clock owners**, each with a one-line reason in its module's test. It also bans
  `ChronoUnit.between`, `until`, `now()` on any `java.time` class and `InstantSource`, in direct calls and method
  references alike; ordering through a `Comparator` is not caught, and review must. The owners today:
  sonos `ClockBeans`, `LinkClocks` and `Lease` (the wall half of a lease, ADR-0025); hue `BridgeTime`,
  `BridgeTrust`, `ChainPolicy`, `BridgeBeans` (certificate validity dates) and `SnapshotRunner` (a snapshot's
  timestamp); deck `VariableFeed` (`*_sync_ts`, and whether a remote failure is recent) and `CompanionBeans`; the
  starter's `TimeConfiguration` (the one Clock bean) and the `QueueConfiguration` and `Seams` that hand it to the
  state store and the queues; and in platform-core `Ticker` (the only reader of `System.nanoTime`), `StateStore`,
  `EventLog`, `QueueDependencies`, `CommandQueues`, `ResourceQueue`, `RunningCommand`, `Settler` and
  `ExecutionContext` (timestamps). Do not add an owner, or
  an allowance, to make a build pass: measure on a `Deadline` instead, and add an owner only for a timestamp that
  people read or a calendar judgement, with its reason.
  [ADR-0027](docs/adr/0027-wall-clock-owners.md)
- Architecture checks fail the build (hardening step H4). Each module has a `*LayersArchitectureTest` with an explicit
  `layeredArchitecture()` written to the intended design, a rule that every class is in a listed package (so a new
  package is a failing build until its direction is decided), and `beFreeOfCycles` over one slice per package
  (`PackageSlices`, which also slices the root package and nested packages). No ArchUnit rule anywhere uses
  `allowEmptyShould`, freezing or a suppression. A client (`deck-adapter`) may depend only on platform-core and the
  starter's public wiring (the `spi` types and `HomePlatformWebAutoConfiguration`, by the shared `ClientRules` in
  platform-core's test fixtures, which also bans platform-core's `state`, `codec` and `command` plumbing), never on a
  service's code or the rest of the starter; its pom bans every `org.gregochr.home` module except platform-core and
  the starter through the enforcer. The rules every module shares are written once in platform-core's test fixtures
  (H6e.1, D5): `ServiceRules` (no sibling services, Spring and the starter's `web` package only in `api` and `config`,
  the four general coding rules, and `DeviceReports`, `CommandQueues`, `StateStore` and `HouseholdLocks` kept to the
  packages and the one assembler that may use them, each matched by exact fully qualified name, plus `Name$`
  nested types for the restricted type, never by simple name) and
  `TestRules` (no `Thread.sleep` or `TimeUnit.sleep`, no `LockSupport.park*` outside the fixtures, no `any*` matcher
  including `Mockito.any()`, and every form of lenient mock; each sees method references as well as calls). A new
  service states its design with those, plus only what is its own; do not copy a rule into a module, and do not
  narrow a shared rule for one module. Each rule has a bite test (`RuleBites`) with fixtures under
  `org.gregochr.home.archfixtures`, outside every analysed package.
  `maven-dependency-plugin:analyze-only` runs at `verify` with `failOnWarning`: the ignore entries in the poms are
  exact artifacts, each with its reason, and are reviewed like a threshold. The layers record today's packages as
  reviewed, not a claim that the design is final (H5 validates it). Don't
  flag the layers as arbitrary (they follow the packages and PLAN section 3), and don't widen a layer or an ignore list
  to make a build pass.
  [ADR-0026](docs/adr/0026-architecture-checks-fail-the-build.md)
- A Sonos subscription lease counts as ended when **either** its monotonic deadline **or** its wall-clock expiry has
  passed (`Lease`, kept in the `Active`, `Renewing` and lapsing states). The ticker (`CLOCK_MONOTONIC`) stops while the
  host is suspended and the speaker's lease does not, so a lease on the ticker alone would outlive a suspend; a forward
  wall-clock step or a suspend therefore costs at most an early, harmless resubscribe, and a backward step cannot keep
  a lapsed lease alive. It is the one place the link reads the wall clock: every other link timer (renewal and retry
  timers, the SUBSCRIBE backoff, the shutdown budget, the resync window, link liveness, the NOTIFY exhaustion window,
  the SSDP window) is on the ticker only, so those windows stand still across a suspend. The lease is counted from
  the moment the request was sent; a lease that has ended on either clock is never unsubscribed (lapsing SIDs, dropped
  entries, shutdown). Recovery is at the next link tick (`probePeriod`), and after a forward wall step the speaker
  keeps the old SID until its real lease ends (neither unsubscribed nor lapsing; its NOTIFYs are refused). Don't "fix"
  the lease to one clock.
  [ADR-0025](docs/adr/0025-sonos-lease-counts-on-both-clocks.md)
- Hue bridge health (STEP-3 "Status seam"): a 503 while the stream is believed online forces a reconnect; a
  periodic reconciliation forces one only on a persistent difference (the same resource type differed on the
  previous run too), because a lone difference is usually an event in flight. `keyRejected` is a flag, not
  offline: it is logged once per change at ERROR and cleared only by a success or a catch-up, never by a 429 or
  another error. A light with no `on` state is unreadable, not off, and a snapshot that cannot read every light
  fails and keeps the earlier one.
- The local Sonos UPnP API is used, not the Sonos cloud API, and the client is written here rather than taken
  from a library (no maintained Java library exists). [ADR-0010](docs/adr/0010-local-sonos-upnp-in-house-client.md)
- Hue and Sonos are separate services even though both are small: each owns its devices' connections.
  [ADR-0001](docs/adr/0001-one-service-per-device-kind.md)
- Companion is reached through `POST /api/custom-variable/<name>/value` on its HTTP API, with no auth, and with the
  value sent as `application/json` (a JSON string), because Companion 5.1.3 trims `text/plain` values and answers 400 to
  an empty one: the 5.1
  REST API (`/api/v2`, bearer tokens) has no custom-variable route yet. The route is in the main HTTP API, not the
  "Deprecated HTTP API", which stays off. Port 8000 is protected by Companion binding to 127.0.0.1
  (PLAN §3.5, O11), with ufw as a second layer, not by Companion's admin lock.
  [ADR-0012](docs/adr/0012-companion-on-host-deck-adapter.md)
- `EmptyBodyFilter` hides `Content-Type` on a request with `Content-Length: 0`, so an empty body is never 415
  (Companion may send an empty `text/plain` press). A chunked request is left alone: it can't be known to be
  empty without reading it.
- `network_mode: host` in `compose.yaml`: SSDP multicast and Sonos event callbacks need it.
  [ADR-0013](docs/adr/0013-host-networking.md)
- No authentication: the services are LAN/Tailscale-only for v1. [ADR-0014](docs/adr/0014-lan-boundary-no-auth.md)
- Three services (Sonos, Hue, the deck adapter), not one app with modules: each client talks to real service
  boundaries from the start, and the cross-process cost is accepted (owner, 2026-12-05).
  [ADR-0002](docs/adr/0002-three-apps-one-maven-repo.md)
- The event history ([ADR-0044](docs/adr/0044-sqlite-event-history.md), `docs/STEP-13.md`): SQLite through
  `java.sql` in `history.store` alone, no Spring Data or migration tool. A bad or foreign file is never deleted or
  replaced; a newer schema that forbids writing is left alone. A running ramp is thinned by the events' own times, so a
  replay thins as the live stream did, and the state held back lives in the file, not in memory. A thinned state still
  moves the position. Changes are judged by member of `reported`: a member named in `reported.unknown` says nothing and
  keeps its last value; every other is said, null and missing included. A difference is live only if the resource's
  report directly before it, in the same unbroken stream, said the member; else it is found, each member with its own
  moment (null if unknown or ahead of the row's clock), from when the stream was last heard before the chain first
  broke. A service that sends no `unknown` is taken at its word; no timer guesses. Nothing a service sends may throw.
  `sqlite-jdbc` overrides Boot's version for four
  CVEs until Boot catches up. History is kept 2 years, and everyone at home is happy with it recording which rooms were used
  and when, never who (owner, 2026-12-27).
- `music-service` is a fifth app with the shape of a device service although it has no device: it owns the owner's
  list of things to play, takes no commands, and a wrong list file is state, never ill health. The list is a file on
  the box because there is no login, so no write API. Don't ask for a write endpoint or a health failure for a bad
  file. [ADR-0041](docs/adr/0041-a-service-that-owns-a-source.md)
- music-service asks Apple's public search and lookup only with `music.country` set (optional on purpose), from the
  `apple` package alone, to the compiled-in host, within 10 searches and 5 lookups a minute. A name once known is kept
  when Apple stops answering. A share link searched for is answered without a call, so without a name.
  [ADR-0042](docs/adr/0042-apples-public-search.md)
- Compose mounts the folder `./music` into music-service, never `music.yaml` (a single-file mount keeps the old file
  after an editor replaces it). `deploy.sh` checks only that the folder exists, and only when music-service is being
  deployed; `release.sh`'s host part checks the same before it removes or replaces anything, since `deploy.sh` would
  stop only after the files are swapped. Neither reads or checks the list. `release.sh --redeploy` of an older tag removes the containers of the
  apps that tag's `compose.yaml` lacks and drops them from `release.json`. [ADR-0023](docs/adr/0023-release-as-one-unit.md)
- Pact plus a committed OpenAPI document: OpenAPI is the published contract, Pact checks what each consumer
  relies on. The overlap inside this repo is accepted. [ADR-0018](docs/adr/0018-openapi-plus-pact-contracts.md)
- PIT runs on every PR in its own parallel job, not weekly only. [ADR-0017](docs/adr/0017-hard-gates-from-day-one.md)
- No WireMock: fakes are `MockRestServiceServer`, okhttp `mockwebserver3` and the JDK `HttpServer` (WireMock 4 is
  a beta and its Jetty clashes with Boot's).
- Health is about the process only: an unplugged speaker or an offline bridge never makes a container unhealthy.
  Device reachability is state, and an informational health component that always reports UP.
  [ADR-0016](docs/adr/0016-process-only-health-watchdog.md)
- The deck adapter's `Retry-After` is delta-seconds only; an HTTP-date value is ignored, read as no `Retry-After`,
  on purpose (owner, 2026-12-09). Turning a date into a wait needs the wall clock, which every wait here avoids
  (elapsed times and deadlines are on the monotonic ticker), and the loop's own jittered backoff already applies.
  The services send delta-seconds. Do not add HTTP-date parsing.
- After a host suspend and resume, the deck adapter's staleness and idle timers count from the resume (owner,
  2026-12-09): they run on the monotonic ticker, which stops while the host sleeps (`System.nanoTime` is
  `CLOCK_MONOTONIC` on Linux; Java does not promise it everywhere). So a connection that died during the sleep can
  read `ok` for up to 30 s (the fresh window) and is not timed out for up to 45 s (the idle timeout) after the resume.
  Do not "fix" this with the wall clock: a wall-clock step would then break the same timers the other way.
- `hue-java-client` is a reference for URL and DTO shapes, not code to copy: it trusts every certificate and swallows
  errors. It and `sonos-java-client` are not changed by this project.
  [ADR-0024](docs/adr/0024-old-libraries-unchanged.md)
- No CORS, ever, and no browser clients: any request with an `Origin` header gets 403. Do not add `@CrossOrigin`
  or a CORS filter "for a dashboard"; that is a design change. [ADR-0014](docs/adr/0014-lan-boundary-no-auth.md)
- No self-hosted runner is registered to this repository (it is public, and a fork PR could run on it). v1
  deploys by `scripts/deploy.sh` over Tailscale SSH. [ADR-0023](docs/adr/0023-release-as-one-unit.md)
- `X-Client-Id` is required on `GET /v1/events` and optional everywhere else (owner, 2026-12-08). A web page in a LAN
  browser can open the stream as a no-cors GET (`<img src=...>`): it sends no `Origin` and the Host is an IP literal,
  so the gate lets it in, and the open tab holds a subscriber slot until enough of them lock out deck-adapter. A
  custom header forces a CORS preflight, whose `Origin` the gate refuses with 403. A missing, blank or invalid ID is
  400 `invalid-request` before any slot is taken. Curl needs `-H "X-Client-Id: debug"`. Do not make it required
  elsewhere (Companion buttons and curl send it optionally) and do not drop it from the stream.
- `HEAD /v1/events` is mapped on its own and answers 200 `text/event-stream` with no body, never opening a stream or
  taking a slot. Like every `@GetMapping` endpoint it answers HEAD as GET would answer its headers (405 would be the
  one endpoint that differs). Left to `@GetMapping`, the container discards a HEAD body, so no write ever fails, the
  client leaving is never noticed and the slot is held for good.
- A request that throws is logged once, by the error dispatch, with the status actually sent (413 from
  `HomeErrorController`, not a guessed 500). `ClientIdFilter` therefore runs on error dispatches and marks a request
  it has already logged. A wait that outlives its `DeferredResult` is 202 with `Location` (the documented "wait ran
  out" answer), never 503 `shutting-down`.
- Problem `type` URIs are `urn:home-control:problem:<slug>` and resolve nowhere; RFC 9457 allows it.
  [ADR-0009](docs/adr/0009-rfc-9457-problem-json.md)
- `max-run` is a liveness signal only. The platform never interrupts a running command; executors use the
  command's deadline for timed waits instead.
- Settling: a succeeded command's result stays in `desired` until the device reports it or 3 s pass, so an outside
  change can be hidden for up to 3 s. That is the price of a second toggle reading the right value.
  [ADR-0004](docs/adr/0004-uniform-resource-command-state-shape.md)
- The Hue bridge limiter is a plain FIFO and merges nothing: merging is the per-resource queue's job.
  [ADR-0007](docs/adr/0007-hue-bridge-fifo-limiter.md)
- The starter's PIT `failWhenNoMutations=false`: every starter class is in the PIT-excluded `platform.web` package
  and is covered by JaCoCo through tests tagged `spring`.
- The Dockerfile builds with `-DskipTests`, not `-Dmaven.test.skip=true`, so platform-core's test-fixtures jar
  exists for services' test-scoped dependency.
- Sonos `stream` and `favourites` with `members` and `volume` are one command, not three: grouping, volume and play
  must happen in that order, before audio starts. Partial failure is reported, not rolled back. Absent `members`
  plays into the room's current group on purpose.
- Hue `transitionMs` has no cap of ours below the bridge's maximum: liminal's curved fades need steps of minutes.
- A Hue command's `before` is frozen when the head is taken, before it waits for the Hue limiter. The window
  (about 1 s) between taking it and the call is accepted; don't add a re-read after the limiter. This doesn't hold
  for Sonos, whose topology write lock can wait up to the command deadline: there `group/toggle` decides from its
  own fresh `GetZoneGroupState` under the write lock, on purpose (STEP-4, 4d).
- Topology commands for different Sonos rooms run in the order they reach the topology lock, so the last to run
  wins. Documented in `docs/API.md`, not serialised further.
- A Hue toggle pair on a partly lit room cancels out, though the room isn't fully on or off. Accepted on purpose
  (owner default O16): a double press is "no change".
- `X-Client-Id` is a label for logs, the outcome buffer and the deck's own error display. It is never an input to
  authorization, because any client can send any value.
- Setting volume on several Sonos rooms (`volume` in a play, `group-volume`) sets **every** room with `SetVolume`,
  each capped at its own maximum. No proportional group volume: it would break per-room caps (owner O8).
- All-off supersedes lighting commands queued on every Hue group before it (owner default O13), so a queued `on`
  can't relight a room afterwards, and it waits (at most 10 s) for an older one already running before it sends.
  "Before" is by the platform's acceptance sequence; commands accepted after it run normally.
- A Hue snapshot (PLAN 6.6) lives in hue-service memory and is lost on restart (owner O20): no bridge scene, no
  persistence. Restore is one light call per light in the limiter's 10/s light class, durations shortened so all
  lights end together; no snapshot fails `conflict` with `reason: no-snapshot`. The snapshot depends on `lighting`
  (nothing supersedes across it); restore covers nothing (it never supersedes a queued command), and a failed light
  call doesn't stop the rest.
- A ramp's points are internal: they never appear in the outcome buffer, the event ring or `GET /v1/commands`.
  Progress is the `ramp` member of the resource's state, required and nullable (PLAN step 9, 3.4).
  [ADR-0004](docs/adr/0004-uniform-resource-command-state-shape.md) (amended 2026-12-15)
- Curved ramps belong in the services (PLAN step 9, part of v1 since 2026-12-07). Until step 9 lands, clients may
  step ramps themselves; don't add a ramp to a client of ours as a "fix". liminal and CineLight have no users, so
  each moves onto the services as soon as the endpoints it needs exist, with no cut-over (owner, 2026-12-15).
  [ADR-0021](docs/adr/0021-curved-ramps-in-services.md)
- Step 9 (`docs/STEP-9.md`, planned 2026-12-15). Each of these is deliberate:
  - **Curve maths in the platform, scales in the services.** `platform-core`'s `ramp` package holds only
    device-free arithmetic (curve shapes, inverses, placing points by units); each service defines its own `Scale`
    (Hue brightness, Sonos volume). A deliberate refinement of H5 D13, which said the curves stay in the services:
    both services need the arithmetic, and two copies would trip Sonar's duplication gate. Don't move a scale into
    the platform or the maths into a service. [ADR-0021](docs/adr/0021-curved-ramps-in-services.md) (amended
    2026-12-15)
  - **The point lane.** A ramp's points run in an internal lane of the resource's queue, on its worker, in order
    with user commands. They have no family, set no `pendingCommandId`, `desired` or settling value, don't count to
    the 16-entry bound, never combine or supersede, emit nothing, and are skipped by name in `pendingCommandId()`,
    `runningBefore`, `supersedeQueued`, `status`, `sequenceOf` and the `Settler`. A running point is a
    `RunningCommand`, so the `running` liveness check covers it. [ADR-0033](docs/adr/0033-long-running-commands.md)
  - **`cancelled`** is a terminal outcome with `cancelReason` (not `reason`: a problem's `reason` means something
    else in the same JSON) and `byCommandId`, beside `intoCommandId`. `device-offline` and `resource-gone` are
    reasons too. `Prefer: wait` on `GET /v1/commands/{id}` answers `cancelled` with 200, like `superseded`. A ramp
    whose defaulted `from` equals `to` at run time succeeds with `noop` at `endAt`; a given `from` equal to `to` is
    400. [ADR-0033](docs/adr/0033-long-running-commands.md)
  - **The queue installs a ramp in `finish()`**, in the same critical section that clears `running`, from the
    executor's `Outcome.Ongoing`; the starter makes no device call, and there is no `startRamp`. The ramp command
    stays `running` until its final outcome, and `Prefer: wait` on `POST …/ramp` answers 202 `running` with
    `Preference-Applied: wait` once it is installed, the one 202 that carries it. A ramp is cancellable from
    acceptance (queued or resolving): a marked pending ramp never installs.
    [ADR-0033](docs/adr/0033-long-running-commands.md)
  - **The ramp runner is optional and tries locks only.** The starter builds `RampRunner` only when the service has a
    `RampPacer` bean; with none, an `Outcome.Ongoing` is settled `failed` (`internal`) and nothing else changes. The
    runner never waits for a queue lock (`tryLock`, retry within 250 ms), and a point's `PointApplied` result is what
    tells landed from skipped from failed. [ADR-0033](docs/adr/0033-long-running-commands.md)
  - **`QueueView` holds an immutable `RampView`**, never the mutable `ActiveRamp`, which is touched only under the
    queue lock. The runner, the pacers, `sequenceOf`, `status` and the shutdown fallback read only `RampView`s. The
    `ramp` member is computed only in the queue's `publish()`, and a device report carries it through.
    [ADR-0033](docs/adr/0033-long-running-commands.md)
  - **Sonos rebase.** A volume nudge on the ramp's room or a member, and an outside Sonos volume change (owner OD1,
    2026-12-15; a Hue outside change still cancels, `external-change`), rebase the ramp: the same curve from the new
    level to the same `endAt`. Each member has its own **base sequence**, raised only for the nudged member, so a
    `set-volume` on another member is still seen as newer and cancels `overridden`. A member nudge is marked first
    (`markRebase`, keyed by the nudge's command id), a point skips a marked member instead of cancelling, and the
    member's settle path rebases or clears the mark on every outcome; a leaked mark expires after `max-run` + 30 s.
    Member effects run after the member's queue lock is released, so one queue lock is held at a time.
  - **Review fixes of 9b2 (2026-12-15).** A rebase-kind nudge is marked when its worker takes it (and at ramp
    install for one already queued), and the mark is given back on every outcome; a nudge never rebases a ramp that
    is still pending (it keeps its explicit `from`). A ramp that reaches install while the current ramp is past its
    commit point (`PAUSING`) fails `conflict` / `ramp-ending` and the committed ramp goes on. A committed ramp whose
    device is offline past `endAt` + 60 s or gone fails `ramp/pause`. A sweep by a command cancels only ramps
    accepted before it. END retries are at least 250 ms apart, and a noop ramp issues only its `END` (no pacer, no
    device call unless `thenOff`). The runner never waits for a queue lock, and ledger effects name the ramp they
    judged. [ADR-0033](docs/adr/0033-long-running-commands.md)
  - **The Hue band and `ENDING`.** `HueRampWatch` is inactive until the first call lands, cancels on `on: false`
    only after a report has shown `on: true`, and treats a brightness inside `[min(prevAim, aim) − band, max(prevAim,
    aim) + band]` (band: 2 % or 3 units, whichever is larger) as the ramp's own; `prevAim` starts as the value before
    the ramp. Once the `END` point is taken (`ENDING`), the ramp's own off call or `thenOff` pause never cancels it,
    and a nudge doesn't rebase. A Sonos ramp past its commit point (`PAUSING`) can't be cancelled: `DELETE` answers
    409 `conflict` with `reason: ramp-ending`.
  - **Hue resampling.** A Hue ramp call is aimed when its slot comes, at the curve's value at the next call
    (`now` plus the measured interval since this ramp's last call, at least `N × 1 s`), with that time as its
    transition (at least 500 ms; the floor is on the transition on Hue and on the gap on Sonos). Points that get no
    slot are skipped, never queued. `on: true` is sent on every call until one carrying it lands.
  - **The Hue ramp budget is held from `acquire`**: at most one ramp call in flight bridge-wide, counted from its
    `BridgeLimiter.acquire` until its call ends, not from enqueue, so a ramp queued behind a slow command holds none.
    Ramp calls are issued only while `BridgeLimiter.quiet()` (lock-free) says no ticket waits.
  - **The detached `DELETE` hold.** `DELETE …/ramp` on Hue, with more than 2 s of the last transition left, queues a
    `HOLD` point whose target is fixed at the `DELETE`, so the lights stop where they are; it is not discarded
    because its ramp is gone. Every later override (own group, overlapping group, `all-off`, shutdown) supersedes
    it, and a running hold is fenced like a point. `DELETE` skips the 503 and 429 intake checks.
  - **Ramps are abandoned on shutdown.** `RampRunner.stop()` runs first: its `stopped` flag before anything else,
    then each ramp settled `abandoned`, its points (`HOLD` included) dropped and its member cleared before the queues
    drain; a queue whose lock it can't take is ended by the stuck-lock path, and every abandonment path does the
    same for the slot. A ramp is not resumed by the service after a restart: the client re-posts it (O10).
    [ADR-0033](docs/adr/0033-long-running-commands.md)
  - **Hue ramps, as built (9c, 2026-12-16).** A point's body is built after `acquire`, by a supplier that may decline
    (`BridgeResult.Declined`: the budget was another ramp's, or the point was fenced meanwhile); the limiter turn it
    took is given back (`BridgeLimiter.refund`, only while no later turn has been taken), so a decline costs no slot,
    and it says nothing about the bridge's health. The pacer reserves the ramp it chooses for a slot, so two ramps are
    never chosen in the gap before the point's turn. A point tells its ramp what it aims at before the call is sent
    (`CommandLedger.pointAimed`), so the watch's band covers the echo that can arrive before the call returns; a call
    that the device refused (a 429) takes its aims back, while one that timed out or lost its connection keeps them in
    the band until a call lands, since the bridge may have applied it; the band always stays anchored on the last
    landed aim, and a retry of one call adds to it and never replaces it. A `SCHEDULED` ramp whose start has come
    counts as running. The interval is the ramp's share of the slots plus how late the call is, and
    only ramps past `SCHEDULED` count towards it. A ramp with no `startAt` starts when it was accepted
    (`RampRequest.acceptedAt`), not when its command runs. All ramp timing is wall-clock by design (`startAt` and
    `acceptedAt` are wall instants turned into ticker readings once, by `RampClock`), so a step of the system clock
    while a request is queued moves its start by the step; this is inherent, as it is for `startAt`. The call that turns the lights on is sent
    with no transition and aims at the curve's value now; the `END` aims at `to` with the 500 ms floor. A ramp with
    no `from` on a group that is on and reports no brightness fails `conflict` / `no-brightness`. The `startAt`
    window is judged by `RampWindow`, a second named wall-clock owner beside `RampClock`
    ([ADR-0027](docs/adr/0027-wall-clock-owners.md), amended). The bridge's
    largest transition is 6,000,000 ms, measured (not provisional).
    A queue's ramp-limit slot is held from `admit` until it has no ramp and none being installed: a replacement
    ends the old ramp with `RampLane.replace`, which keeps the slot, so the count never drops inside the install. A
    ramp that does not change the level (`RampPlan.changesBrightness()`, the one decision) sends no `dimming` in any
    call (step, end, hold on delete) and records the watch's last aim, not its plan's constant; only the call that
    turns the lights on carries the ramp's own level. A ramp with no colour never sends `color_temperature`.
  - **Sonos ramps, as built (9d, 2026-12-17).** A volume ramp fades the room and every room of its group at each
    point, each capped at its own maximum, through the group-volume lock order (topology read, the coordinator's
    volume lock, then each room's own write lock). The group is read at each point and must still be exactly the rooms
    the ramp tracked when it started; a room that joined or left ends the ramp `cancelled external-change` at that
    point, before it writes, so a room the ramp never read is never ramped (STEP-9 2.4 is silent on a regroup, so it is
    treated as any change from outside; no new `cancelReason`). Any stop cancels (owner, 2026-12-16), read as the
    owner decided on 2026-12-17: a stop is the transport **settling** in `PAUSED`, `STOPPED` or `NO_MEDIA` after the
    watch has seen the room play, so `PLAYING` to `TRANSITIONING` alone is not one (Sonos reports it at every track
    change of a queue; a wind-down over a playlist must survive it), while `PLAYING`, `TRANSITIONING`, `STOPPED`
    cancels; a source change is a change of the loaded media (`AVTransportURI`, or the source a queue was filled
    from, `RoomState.mediaKey`), never the current track, so the next track of the same queue keeps the ramp and a new
    source ends it `cancelled paused`, even through a `TRANSITIONING`. A state alone never cancels, and the ramp's own
    pause at its end is not asked about by `onReport`. The watch keeps a bounded memory per (ramp, room) of having seen
    the room play and from what. The end of a ramp that pauses checks the group and the override and pauses under one
    hold of the topology lock, for the first try, a retried pause and a ramp that goes nowhere alike; a retried pause is
    not made once the room was seen stopped since the first try (`RampWatch.onPausing`, which the platform calls for a
    ramp in its `PAUSING` phase, and `RampStops`), and past the commit point a regroup or an override ends the ramp
    succeeded with no pause, as the cancel is refused there. Every accepted command that writes volume on the ramp's
    own room cancels it `overridden` at acceptance (`GroupVolumeSpec.onRamp`, `PlaySpec.onRamp` with a volume), as a
    set-volume does; a `playpause` is resolved when it runs and cancels only if it pauses. After a stale-connection
    reset of an idempotent call, a refused or unroutable repeat is in doubt, not undelivered (`ExchangeResults.resolve`
    reports `RESET`), so its aim stays in the band. The watch
    reads the band from the platform (`prevAim`, `aim`), so every call tells its ramp the aim as it is sent
    (`CommandLedger.pointAimed`, in `VolumeRampRunner.writeOne` before `setVolume`). A call the speaker certainly did
    not apply (a UPnP fault, 401/403, a connection never made: `DeviceOutcomes.notDelivered`) takes its aim back
    (`CommandLedger.pointRefused`, which the platform's own check cannot do for Sonos because it only knows the Hue
    rate limit), as does a point that sent no call; a timeout, a reset or an unreadable answer may have been applied, so
    its aim stays in the band until a call lands. `sonos.ramps.max-active` is enforced by the install, atomically,
    through `RampStart.Limit` and `RampLink.admit` (the starter's own count is only an early answer); a replacement on
    the same room is never refused by it. A ramp with no `startAt` starts when it was accepted
    (`RampRequest.acceptedAt`, from `RampWindow.now()` on the acceptance path). `byCommandId` of an `overridden` or
    `paused` cancel is the command that wrote or paused a covered room (`cancelInstalledRamp(…, by)`), and is null when
    the override was found at a point (a write recorded by sequence names no command) or the cause was not a command (a
    regroup, a stop reported by the speaker). The wait for such a cancel is `SonosRamps.CANCEL_WAIT`, one device call's
    limit (5 s), after which the command goes on and the cancel completes by itself. **A point carries nothing about
    its ramp across a lock wait** (Codex, PR #153): `VolumeRampRunner` reads the ramp's published view again after the
    waits for T and the coordinator's V, and again under each room's W, and judges (base, live marks, group) and
    writes from that, so a nudge that took the lock while the point waited is a rebase and no override, and a step's
    level is sampled from the curve at that moment, not when the point was taken; the applied value and tick it
    reports are the ones sampled (STEP-9 2.3). **Nor does it carry the group across a lock wait** (Codex, PR #153):
    `TopologyCache` publishes a regroup without any lock (T orders only our own topology writes), so the group read
    under T can be stale once the point has waited for V or a room's W. Under each room's W the point reads the room's
    group again and compares it (coordinator and members, `DeviceOutcomes.sameGroup`) with the one its targets were
    built from; a change writes nothing more and cancels `external-change`. The end's pause, with the coordinator's
    lock held, first checks the group and the stops without waiting (a group changed while it waited for C cancels
    `external-change`, with no commit), then takes the commit point, then checks them again; past the commit point
    a regroup ends the ramp as done with no pause. **The rule is structural** (round 3b): every call aimed at a
    coordinator (play, pause, next, previous, the play-or-pause read, a favourite, a stream or an item, and a ramp's
    end pause)
    is made only by `CoordinatorHold`, and every group member's volume write (a ramp step and end, a group volume, a
    play's volume steps) only by `MemberWrite`, and an ArchUnit rule (`SonosArchitectureTest`) keeps every other class
    in `command` from calling them; `VolumeRunner` alone may call `setVolume`, because it writes its own room's player
    under that room's W, so a regroup cannot send it to another place. Both helpers keep one
    order (round 3c): first every step that can block (the locks, a device read, and the ledger calls that take a
    queue's lock or the queues' registry monitor: `commitPausing`, `pointAimed`, `pointRefused`, and, round 3f,
    `CommandLedger.reads` and `sequenceOf`, which a member makes in `Member.prepare` and a ramp's pause makes before it
    takes C, and a reload to the relay makes for every room before it reads the speaker); then the final checks, all
    lock-free (the room's group from the link's volatile cache, `RampStops.seen`
    (a concurrent map), the point's volatile fence, and what `ResourceReads` found: the ramp's published view and the
    applied log, a concurrent map; `CommandLedger.ramp(resource)` and `newerApplied` look the queue up under a monitor
    on every call and are never final checks, which ArchUnit rules keep; `ReloadRunner` asks
    `ResourceReads.ramp` and `rampAccepted` only, and sends nothing to the relay for a group with a member it has no
    reads for. A read of what a speaker is playing is not noted in the link's player health at all, success or failure: its
    monitor would otherwise lie between a reload's last read and its send); then the send. A ramp's pause also asks,
    as its last final check under C, whether a tracked member was written since the ramp's base (a set-volume that
    landed while the end waited for C cannot cancel a committed ramp, so it ends done with no pause). **No wait of
    any kind, including a ledger queue lock, between the final checks and the send** (a held lock cannot stop `TopologyCache` publishing, and a cancel lands without C or
    W, so this is the invariant, and a change that adds a lock, a queue call or a device call between them breaks it;
    a play-or-pause reads the speaker's state first, so it checks the group again after that read, **from the
    run's own source**: one decision never mixes the cache and a direct read, so a direct run's every check (the first,
    the one after a play-or-pause's state read, each hop's) is a direct read, which is a blocking step placed last, right
    before the send; a ramp's pause is always from the cache; the retry after a refusal compares the fresh
    read with the coordinator the hold **actually sent to** (`Result.sentTo`), which after a hop is not the one the
    command started with). A ramp counts as replaced only if a cancel can end it: an overlapping ramp past its commit point
    refuses the newcomer `409 ramp-ending` (as on its own queue), and a commit that lands between that check and the
    cancel makes the newcomer give way after the cancel. The helpers send
    only if the group is still the one the command read. `CoordinatorHold` follows a
    room that moved to its new coordinator (up to three coordinators for a first send from the cache, two for the retry
    after a refusal, read directly and never from the cache, since the refusal proved the cache stale), then ends
    `group-changed`; a room gone from the topology or a group with no reachable coordinator ends `gone` or
    `no-coordinator`. A ramp's pause is pinned to the group the end checked (no following): with C held it checks the group and
    `RampStops` without waiting (a change cancels `external-change`, with no commit), takes the commit point, checks
    them again, then pauses; only a change in the window of the commit ends the ramp as done with no pause. `MemberWrite` takes the member's aim first (a ramp's
    `pointAimed`; an aim a check then stops is taken back by the point's `pointRefused` when no member reached a
    speaker, and otherwise stays in the band, which only widens it), then judges that the ramp is still the installed
    one and the point not fenced (`gone`), then the caller's staleness (a newer command wrote
    the room, so B8's skipped member stays a skip), then compares the group (`group-changed`; rooms already written stay
    written). A play with a volume ends every ramp on its own room before anything else, and ends at once with the
    unusable outcome when its room's group cannot be used. A ramp point whose targets are all fixed-volume fails as a
    group volume does (`fixed-volume`) and ends the ramp `external-change` (a step returns the failure; an end returns
    success, as the regroup path does, because the cancel is what ends it). Caps, `fixedVolume` and `maxVolume` are not re-read after a wait: they come
    from config and the speaker's output setting and change only when the catalogue is rebuilt, and a write to a
    fixed-output speaker is ignored by it. **A ramp writes every member a group volume writes**, a member with no key
    (a name collision) included: at the same sampled level, capped at the global maximum, under its own W, with no
    override check (it has no ledger entry) and not counted in the ramp's tracked rooms (`bases` is keyed by
    resource). A failure on it is a failure like any other (it fails an end; a step that wrote some room still counts
    as applied). The watch cannot see such a member (it has no state resource), so an outside change to its volume is
    overwritten and does not cancel the ramp; a no-key member that joins or leaves is written or left according to
    the group read under W, and does not end the ramp, as it is not tracked. A ramp's pause never goes through a command's refusal redirect:
    `CoordinatorHold.pause` returns a refusal as it is, and the end, tried again, reads the group afresh and checks
    it against the tracked rooms, so a room regrouped in the Sonos app is not paused as another group's coordinator.
    The shared test pump for threaded
    ramp tests is `RampPump` (it repeats the runner's pass until `RunnerWakes.passIsComplete`, as `RigPump` does for Hue).
    The pass that finds a ramp's queue lock busy hands the ramp nothing; so the pacer is told (`RampPacer.declined`,
    called by `RampRunner` when `tryEnqueuePoint` finds the lock busy) and `SonosRampPacing` gives back the tick it
    recorded when it chose the ramp, so the runner's retry finds the point still due. This is a production hook, not a
    test one, because the pacer's record of what it chose is production state: without it the retry, a quarter of a
    second later, found the ramp already served and the point was lost for good. The default does nothing, for a
    pacer that keeps no record (Hue's). `RampLink.admit` does not count the ramps an install is about to replace on
    other queues (its overlaps) against `max-active`, so a ramp on a group whose member is ramping is admitted at the
    limit and replaces it.
  - **Supersession is by acceptance sequence (9d, round 3g).** A command, a ramp, a hold and a point each carry the
    platform's acceptance sequence, and a cancel, hold or replace applies only when the canceller's sequence is greater
    than the ramp's, never by when it runs. `CommandLedger.cancelRamp` and `cancelInstalledRamp` both take an
    `olderThan` limit (no overload without one), so a caller must state its sequence: a command passes its own
    (`SonosRamps.cancelCovering` / `cancelAll` for set-volume, group volume, play-with-volume, pause and play-pause;
    Hue all-off and overlap replacement), and a late, older command leaves the newer ramp, its holds and its points
    alone (a set-volume that waited in room B's queue no longer cancels a ramp installed later on grouped room A, nor
    loses its own write to it). A cancel that no command made passes `OptionalLong.empty()` and names why: the
    watch's regroup or stop verdict (`RampReactions.applyCovering`), the ramp's own point finding itself overridden
    (by `newerApplied`, which is by sequence) or regrouped (`VolumeRampRunner`), and `DELETE` (arrival, no sequence;
    it holds the device with a hold accepted after it). `RampLane.cancel` supersedes holds only if accepted before the
    limit. Time (the ticker) is used only for marks' and holds' expiry and the end grace, never to order a cancel.
- `GET /v1/commands` is a debugging and admin view of the outcome buffer, never a source of state.
- hue-service (STEP-3): a key is pinned to a resource's **hashed** `id` (from `GET /v1/catalogue`), never a raw Hue
  UUID. A resource that leaves the bridge is **never unregistered** (the platform can't): it reports `gone: true`
  and its commands get 404 until restart. Scenes are catalogue entries with no state of their own; a recall is
  recorded on its group. Lights are catalogue entries only in v1.
  [ADR-0015](docs/adr/0015-discovered-keys-pinned-by-hashed-id.md)
- A restore's `desired` is the value before it (spec hooks are pure), not a guess from the snapshot. It settles on
  apply (step 10): after it succeeds nothing holds the value before it, so a toggle or a brightness step pressed during
  the fade reads what the bridge reports.
- Hue brightness steps (`docs/STEP-10.md`) are done by the bridge: a `dimming_delta`, never a level computed by the
  service, and `desired` carries no brightness after one on a lit group (no level is predicted). Down never turns
  lights off. A step's `transitionMs` is at most 800 ms. A step never
  starts or renews a settling value unless it turns the group on (`CommandSpec.carriesOver`): a delta doesn't establish
  that the group is on, so renewing it would hide an outside "off" for as long as the dial turns. Accepted:
  - `BridgeTransport` resends a PUT once after a connection reset with no answer, so a step can very rarely apply
    twice; not resending would lose the first click after an idle connection closed;
  - if the group goes off from outside just before a step, the delta may do nothing until the service hears of it (it
    never carries `on: true`, which would light the unlit lights of a partly lit group);
  - a step frozen as "off" while an overlapping zone's scene is ahead at the limiter lands after it, at `step` percent;
  - a step during somebody else's long fade starts from the level the lights have then.
  - an up queued before an all-off that merges with one accepted after it outlives the all-off's sweep (as for `light`);
  - a ramp without `from` straight after a step may start from the last reported level, that step behind.
  [ADR-0036](docs/adr/0036-relative-brightness-by-the-bridge.md)
- Radio favourites may be relayed by sonos-service to hide cut connections (step 11). It learns a station's
  address from the speaker, never from a caller or config; anything it cannot relay plays directly. A room that stops by
  itself is not resumed (a restart after a pair re-forms is on hold: ADR-0038), and a station started in the Sonos app is not moved to the relay. The service moves rooms with
  its own `reload` command, guarded by a direct read; the per-room count of accepted transport, play, ramp and grouping
  commands (volume and mute do not count; a refused command raises nothing) guards only moves **to** the relay; the
  station address is never in state, events, problems or logs; all relay knowledge is in memory, so it is learned again
  after a restart. A room is started by the service only if our own move or way back left it without its music, its
  speaker never began, or it was playing when a crashed run left it, and never after silence was asked of it or seen on it
  (below). A load and its first `Play` are one unit that a waiting command follows; every send after that pair first
  checks for a later command or a regroup. A room
  left on a relay address whose favourite is no longer known is cleared, not played. The relay address names the
  favourite and its version (a hash of its URI); copies are kept and looked up by both, never by the favourite alone, and
  only the version now known is served, except that a Global Player address is served by the station its number names,
  whatever its favourite has become (STEP-11 3.5, 3.6). A room is judged by the
  station its own group's speakers are connected to, not by whether anyone hears the favourite's station; known speakers
  include bonded players (a stereo pair's other speaker, a sub, surrounds), which the relay admits. The eight versions taken last are kept per favourite.
  A Global Player station is known by its own identity, service 279 and number, so favourites of one station (two
  accounts too) share what was learned, one verdict and one spell of silence; the relay address and the way back stay
  per favourite and version, and a name a room is on, was offered or was given is never dropped from the bounded maps
  (STEP-12B section 3). A station is also an item (`global-player` / `station`) played by its number with no favourite:
  its relay name is `/radio/global_svc_<n>`, its identity is service 279 and the number (never the whole address, which
  a speaker rewrites), it counts as a favourite's play does, and it names no `favourite` in state (for a direct play that
  is remembered in memory only, not across a restart). It is called by the
  caller's `title`, else by a favourite of the station, else by its id, and later loads of the same music keep that
  title (in memory; after a restart the favourite's name or the id). `LoadRecords` keeps, for each player, the last
  eight addresses sent to it, each noted before its send (a relay try and its direct fallback are two), and the
  speaker's reports pick: the newest note of the reported address decides the null `favourite`, and the newest note of a
  station its title. An outcome that loaded nothing takes away its own note only. Other media takes away the notes the
  speaker has already reported, not the unreported ones, and a note older than a reported one is dropped 10 seconds
  after that report, so a late report still matches. A player takes its leader's notes, without the mark, when it joins
  a group; only its own reports end them, and a change of topology alone does not. Identity and state never depend on
  it, and `shuffle` is ignored. A station address
  can carry a token, so it is never in state, events, problems, logs or a `toString`. A favourite's play makes the same
  calls as before. A station that no favourite lists is learned from a speaker found playing its address, whoever
  started it (a favourite of the station goes first; the way back is by number), and, as with a favourite's station,
  only a room this service played is moved. What is learned of a station is every room's; what happens to a room (a failed play or read, a
  missed move) is its own, and never removes, blocks or delays what another room depends on; a room is moved from what
  is true at each tick, but never within 10 s of a command for its group, every move that may have stopped the music
  counts towards the reload limit, and one play is moved to the relay at most twice, however long it lasts
  (STEP-11 3.2). A station that gives no audio in time is marked stale, never forgotten.
  One record of intents per room decides whether it may be started (`Intents`): silence or music, written when the
  command arrives (before 503, 429, expiry or a failure on the wire) and replaced by what was really sent, or by the
  report of a stop or start in the Sonos app; compared only with each other, the last one decides. A play-or-pause that
  cannot be delivered counts by what was shown (playing: silence). Recovery loads, moves and retries are no intents.
  Whether a recovery may load a room is answered in one place (`RecoveryGate`), under the coordinator's lock right before
  the send; do not add checks elsewhere that decide it. A volume, grouping or ramp command ends no debt and stops no
  recovery under way; only a move to the relay gives way to it. A play or pause not yet run makes a recovery wait without holding anything. A debt ends 10 minutes after
  it was made, is waited on for 10 s after a group change, and passes to another player only when its owner no longer
  holds the address or leads. While a move's connection check is open and no listener has connected since, a
  `STOPPED` is our failed move. Only a coordinator's stop or start is anyone's doing, and our own load's `STOPPED` is told
  apart by order (STEP-11 3.5). **Owner decisions, 28 Dec 2026** (do not raise them again): a stop in the Sonos app may
  be undone only within 30 s of a play not yet seen playing, once per play, and never for music seen playing; music owed
  after our own failed move is owed for 10 minutes; a speaker the service could not reach, back `STOPPED`, gets the music
  it is owed within those 10 minutes even if someone stopped it unseen ("Gets music back"); a speaker that gives up by
  itself counts as a person's stop unless a certain error marks it (none is received); a pause through our API is never
  undone (STEP-11 3.5).
  [ADR-0037](docs/adr/0037-radio-relay-in-sonos-service.md) (amended 2026-12-27)
- A `light` accepted before an all-off may merge with one accepted after it and so outlive the all-off's sweep;
  accepted, since the later `light` turns the room on anyway.
- Only the legacy `root-bridge` Hue CA ships; the newer Hue root needs an unpublished intermediate. Recovery is an
  SPKI pin. Don't add a CA-bundle override or a way to turn verification off.
  [ADR-0011](docs/adr/0011-hue-clip-v2-pinned-trust.md)
- The Hue app key's value is read from a file (`hue.app-key-file`); it never comes from a Spring property or an
  environment variable (the file's path may).
- No container gets the Docker socket. A wedged process is halted by the in-process watchdog and restarted by
  `restart: unless-stopped`; there is no autoheal container.
- hue-service (STEP-3, 3b): a catalogue entry's `lights` are light keys, and a light's `rooms` and `zones` are paths.
  A pin that matches nothing is listed as unresolved (`pin-unmatched`) and in `bridge/home.unresolved`; it is never
  silently dropped. The first catalogue emits `catalogue-changed` too, so a client after a restart learns it is
  available; later
  changes emit one each.
- Breaking OpenAPI changes are judged against the latest `v*` release, not the PR's base branch (owner, 2026-12-08;
  nobody consumes the API yet). Enforcement starts at `v1.0.0` (owner, 2026-12-10,
  [ADR-0028](docs/adr/0028-api-breaking-change-enforcement-from-v1.md)). With no final `v*` tag `openapi-diff` is
  advisory against the base branch and prints the change log and a `::notice`. With a newest final tag of `v0.x.y` it
  is advisory against that tag (change log and `::notice`). In both, a deleted spec only warns: nothing is enforced
  before `v1.0.0`. With a newest final tag of `v1.0.0` or higher a breaking change fails,
  and so does deleting a spec in the release. Prerelease tags are ignored.
  `scripts/release.sh` therefore offers v0.x versions freely: only v1.0.0 starts enforcement.
- A scene's `level` is the mean brightness of its actions (off counts as 0; actions with no brightness are skipped;
  two decimals, half up; null when none has one). `activeScene` is the single non-inactive scene that has a key.
- The all-off settling value on `bridge/home` is `lighting: {on: false}`; it settles when the bridge's home group
  reports off. A command that finds its resource gone (404 from the bridge) asks the monitor for one reconcile.
- The OpenAPI document is generated only in tests (springdoc is a test dependency) and committed as
  `hue-service/openapi.json`; the running service serves none. The `openapi-diff` step compares each service's file
  with the latest `v*` release (see the next bullet) and passes when the baseline has no such file. The starter's
  ArchUnit rule lets only its OpenAPI customiser
  depend on springdoc and swagger types.
- The committed OpenAPI documents type every command's request body and the `reported` and `desired` state of every
  kind of resource (owner, 2026-12-15). A service describes them in plain records (`BodySpec`, `StateSpec`,
  `ObjectSpec`, `FieldSpec` in `ApiSummaries`: `SonosApiSchemas`, `HueApiSchemas`) and the starter's customiser turns
  them into schemas, and makes `StateWire`'s `reported` and `desired` an `anyOf` of them. Nothing checks the
  descriptions against the hand-read JSON, so change them with `docs/API.md` and the controller's validation. The wire
  does not change.
- A snapshot restore sends a light without dimming `{on}` only, even if it was off (it can't fade). An unkeyed
  light shows as `light/<hashed id>` in a restore's `failedStep`. A lit light gets exactly one of colour
  temperature, gradient or xy colour, never two, because CLIP v2 treats them as rival modes.
- sonos-service (STEP-4): the topology lock is a fair `ReentrantReadWriteLock`, so a reader that arrives after a
  queued writer waits for it (bounded by call deadlines; a relative command waits at most 5 s for the locks it
  takes before its first device call, then fails `lock-wait`; a pause may use what is left of its 30 s, below). That is the price of keeping every volume write and
  transport sequence under the read lock; don't let a nudge skip the topology lock to avoid it.
  [ADR-0006](docs/adr/0006-sonos-household-lock-layer.md)
- A Sonos `pause` may wait 30 s from acceptance, in its queue and for its locks, and gives way to a later wish
  (approved by the owner 2026-12-26, [ADR-0039](docs/adr/0039-a-pause-may-wait-and-a-later-play-wins.md)): having
  waited over 5 s, it sends nothing and ends `superseded` into the newest `play`, `playpause`, favourite, stream or
  item accepted after it for a room of its group, even if that one later fails or is dropped. `playpause` keeps 5 s. It
  waits for locks in 1 s pieces past 5 s (the first ends one tick past 5 s), so it loses its place in a lock's queue
  on purpose. A superseded pause has still cancelled its room's ramp at acceptance, and an older ramp on another room
  that covers it when it started to run. A pause's device calls have their full 5 s even past `max-run`. It does not
  promise that "pause, then play" never ends paused: a pause that waited 5 s or less, or is already sent, can leave
  the play stale. The command names the outcome from the executor, so `Outcome.Superseded` is
  `Executed`; only the Sonos pause returns it.
- A music service's item (`POST /v1/rooms/{room}/item`) is a provider, a type and an id, kept apart from what plays
  it (owner, 2026-12-26, [ADR-0040](docs/adr/0040-an-item-is-provider-type-and-id.md), `docs/STEP-12.md`); the item,
  its id patterns and the share-link reader are in `platform-core` (`core.media`, ADR-0003). It
  **replaces** the queue (a favourite still appends), adding at the end and removing the earlier tracks only after
  `Play`; a failed removal is logged and the command succeeds. The table of addresses and DIDL comes from SoCo, is
  unofficial, and played as built in probe 12.0 (`docs/STEP-12.md` §2); UPnP fault 804 (an unknown id) is
  `unplayable`. A playlist started in the Sonos app from the person's own library has a private id, so its `item` is
  null and is not guessed by name. The add alone may take 15 s (deadline and client both), is never
  repeated. `RemoveTrackRangeFromQueue` is sent with `UpdateID` 0 and is never repeated. An id is not logged above debug, and no real `pl.u-` id is in the repo. State's
  `item` (12.1b) is read from the reported address by a tolerant parser and built from type and id only; it is null
  after a restart until an event carries the address, and is no proof that a play worked.
- `shuffle` on an item play (12.1c, `docs/STEP-12.md` §5) reads and sets the play mode only when it is sent. A refused
  or unreadable answer to either call, or an unknown mode, is logged and the item still plays and the command
  succeeds; a speaker that does not answer (unreachable, timed out, API disabled) fails it at that step. With shuffle
  on the seek is random whatever became of the mode. A favourite or stream play refuses `shuffle` with 400, the one
  exception to "unknown fields are ignored".
- Sonos volume up and down are `GetVolume` then `SetVolume`, not `SetRelativeVolume`, so the cap is never exceeded
  even briefly; up never lowers a room already above its cap. Up and down never combine with each other.
- A Sonos transport or play call refused with any fault (800, or 701 from a member) is retried once, after a
  direct topology re-read under the read lock, if the coordinator changed (someone regrouped in the Sonos app). Only
  once. In a 5.4a play the coordinator lock is taken under the write lock, then the write lock is downgraded.
- `group-volume` and a play's `volume` step supersede any `set-volume` still queued on each member room
  (`supersedeQueued`, as Hue's all-off), so an older queued intent can't land after the group's. They also wait
  (bounded, 10 s, holding no lock: the older command needs T, which is fair; the group is re-validated after T is
  taken and a regrouped one is 409 `group-changed`) for the older `set-volume` a worker had already taken
  (`runningBefore`), write the topology's
  members (a member with no key gets the global cap), and answer a group with no usable coordinator as 503
  `device-offline` before sweeping anything.
- The JDK HTTP server's loggers (`com.sun.net.httpserver`, `sun.net.httpserver`) are pinned to WARN in
  `sonos-service`'s `application.yaml`: a NOTIFY request line carries the callback token, and no log level may
  write it.
- Grouping commands (`group`, `ungroup`, `group-toggle`) return `settlesOnApply() == true`: they publish their
  re-read before success, so they set no settling window (STEP-4, 4d). Hue's specs keep the default, except
  `restore` (step 10).
- The Sonos NOTIFY callback carries a random token per SUBSCRIBE, and NOTIFYs are matched by token and SID. A
  NOTIFY to a token whose SUBSCRIBE is still in flight is held, not refused: refusing it would make the speaker drop
  the new subscription. NOTIFY content never marks a player online and never drives a command.
- A miss on a favourite (an unknown alias, or one found gone when it plays) asks the favourites cache for a re-read at
  most once per 30 s (`FavouritesCache.requestOnMiss`, on the monotonic ticker); a miss inside the window answers the
  same 404 without a re-read. Speaker events and the slow poll refresh at once (owner, 2026-12-15).
- A play's lock-wait timeout (`device-timeout`, `reason: lock-wait`) names the room, and the favourite for a favourite
  play, like every other problem of a play; a stream's names the room only.
- A Sonos favourite is played by its id from a fresh browse, not by name and never from the cache. A favourite with
  no `res` is tried through the queue only when its `r:resMD` is a container (provisional until the step 4
  hardware check); otherwise it fails `no-playable-uri`. An empty URI is never sent.
- A Sonos room's `favourite` is matched by address: the favourites browse says `flags=8292` for a station and the
  speaker reports `flags=40` once it is loaded, so for two `x-sonosapi-*` addresses of one scheme the text before `?`
  must be equal and the parameters equal as a multiset, **ignoring `flags` and `sn`** (`sid` and the rest must match).
  Every other address compares exactly, and a blank address matches nothing. A queued favourite is matched by the
  queue's `EnqueuedTransportURI`, not by the queue's own address; an event that carries it empty clears it, and an
  event without the variable keeps it. The catalogue holds each favourite's effective address (the route's, so a
  favourite with no `res` is the `x-rincon-cpcontainer:` address it is queued under). When two favourites share an
  address only the service's own play names one, and a mark never
  names a key the catalogue no longer holds. A favourite without a key is never reported. `MediaUris` is the one place
  that rule lives; only `StateProjector` and `Catalogue` use it.
- deck-adapter never empties a `music_<entry>_…` variable because the music service is away, restarted or has a
  wrong file: only when the entry is absent or gone from a list that is `ok` (STEP-12B section 5). `_play` alone is
  emptied, before `_name` and `_item` move and until they are taken (`OrderedSet`), when they really change or what
  Companion holds is unknown, so a label and a play body never disagree. A periodic resync empties nothing. An entry it cannot read whole is left as it was. `deck.music-url` has no default, so an existing config follows no third stream.
- deck-adapter's `sonos_room_<room>_favourite` is one variable per room holding the favourite's key (or empty), not a
  flag per favourite: it mirrors the state field one to one, needs no list of favourites in the config, and a flag
  would need the room in its name. A room has eight variables (`_muted`, then `_item`, joined them), so the most
  Sonos rooms a deck can have fell from 49 to 41, to 35 and then to 31 (256 variables in all, and `_favourite` makes
  53 characters the longest name). `sonos_room_<room>_item` holds `<provider>:<type>:<id>` or empty: it is not a
  resource key, so the adapter checks it against `MusicItem`'s patterns before sending it, and it is never logged.
- Sonos mute (owner moved it into v1, 2026-12-11, so the deck has a mute key): `mute`, `unmute` and `mute/toggle` act
  on **one room's own speaker** (`SetMute`, channel Master), never the group; there is no group mute. They take **no
  household lock** and no coordinator check: the room's queue is the only writer of its mute, and the runner only
  checks the player is still in the topology (`unknown-resource` if not). `mute/toggle` reads `GetMute` on the
  speaker when it runs, not `desired`, and **never combines** with another toggle (as `playpause`): the planner
  cancels before the stale check, so a stale first press plus a second press made because nothing happened would
  otherwise flip zero times. `mute` and `unmute` are desired state (family `mute`, never stale) and cover earlier
  mute commands. **A play never unmutes**, as in the Sonos app: a favourite, stream or item play with or without `volume`
  leaves mute alone (step 9's ramps decide for themselves); the owner can reverse this. Settling is cleared **per
  family** (`clearSettling(resource, families)`), so a group-volume, a failed play volume step or a regroup keeps a
  settling `mute`. The 60 s probe also calls `GetMute`, so a lost mute NOTIFY is repaired within a minute.
  Why not `PUT /mute {"muted": bool}`: Companion's buttons are bodyless; it mirrors Hue `on`/`off`/`toggle` and Sonos
  `group`/`ungroup`/`group/toggle`; a HomeKit Speaker's absolute Mute maps 1:1 onto `mute`/`unmute`; and a boolean body
  would need new platform infrastructure (only an integer body exists).
- `group-volume` skips fixed-volume rooms, continues after a failed room and reports the first failure; nothing is
  rolled back. A Sonos room that leaves the household is `gone`, never unregistered (as Hue).
- During AirPlay every Sonos command is allowed and its refusals are mapped like any other, until the step 4
  hardware checks say otherwise (`source: airplay`).
- An `https` stream URL is never rewritten to plain http or to the plain-http `x-rincon-mp3radio://` form.
- What hue-service and sonos-service share (the HTTP deadline exchange, key derivation, hashed ids, pin checks,
  `TestPatience`) lives in `platform-core` (STEP-4, 4.0): Sonar's duplication gate fails copies.
- `DeadlineExchange` makes **one attempt** and returns `Answered`, `TooLarge(status, limit)`,
  `Failed(kind, cause, responseStarted)` or `TimedOut`; retry loops (Hue's send retry, Sonos's reset retry) stay
  with each caller, and Hue classifies TLS failures from the cause.
- The Sonos NOTIFY listener's time and connection limits are the JDK `HttpServer`'s own system properties
  (`sun.net.httpserver.maxReqTime`, `maxRspTime`, `jdk.httpserver.maxConnections`), set in the listener's factory
  before the first `HttpServer` exists, each only if unset; there is no handler-armed timeout. It stops as a
  `SmartLifecycle` phase, not a JVM shutdown hook.
- deck-adapter (STEP-5) is a client, not a device service: it serves only `/actuator/health` and `GET /v1/variables`
  (names and push status, never values, `Cache-Control: no-store`), both on `127.0.0.1`, has no `--print-variables`
  flag (ArchUnit bans standard streams) and sends no command. Its event streams send their own fixed
  `X-Client-Id: deck_adapter`; the buttons send `deck` (`deck.client-id`, a `ResourceKey`). It reads the services'
  events with its own tolerant reader and never uses `platform-core`'s `state`, `codec` or `command` types, so the
  pacts test something real. [ADR-0012](docs/adr/0012-companion-on-host-deck-adapter.md)
- The deck shows intent: a field that belongs to a command family shows `desired` before `reported`, so a key
  changes on the press and flips back if the command fails.
- A heartbeat (`:heartbeat`, unchanged) is followed by `:ts <time>`, the service's time, read and queued under the
  state store's lock; a `state` event that replaces a queued one drops the heartbeats behind the replaced one. Both
  lines are comments a client may ignore. [ADR-0008](docs/adr/0008-sse-events-snapshot-epoch-seq.md)
- deck-adapter doesn't detect gaps in `seq`: each subscriber's queue keeps only the latest `state` event per
  resource, so gaps are normal. A resumed stream is caught up at its first heartbeat (queued behind the replay). A
  protocol error never resets the reconnect backoff, and a join timeout never opens a second connection.
- deck-adapter reads no catalogue: a scene is active when some lit group's `activeScene` equals its key (scene keys
  are unique per bridge). A mistyped scene key is not detected; that is accepted.
- Companion pushes: only changed values, coalesced per variable, one request at a time, at most 20 a second, a full
  re-push every resync period and after Companion comes back. A resync keeps what is already pending at the head of
  the queue and adds the rest behind it, so a pass longer than the period never starves the last variables. A 404 is
  logged once per variable and retried only at the resync; any other 4xx parks that one variable until the resync;
  only a 5xx, a refused connection or a timeout means Companion is down. A graceful shutdown pushes only
  `*_link=offline`, never `*_online=0` (the devices are still online). Each `*_sync_ts` is also pushed the moment its
  stream becomes fresh. `deck_last_error` shows only the deck's own `failed` and `dropped_stale` outcomes finished in
  the last 10 s, so a replay never shows an old error.
- Companion pusher edge rules (5b), all deliberate:
  - A request that failed after it may have reached Companion is sent again even when the value is unchanged,
    because what Companion holds is then unknown.
  - Any answer from Companion, a 404 or another 4xx included, counts as Companion being back: it was reachable, so
    every variable is re-pushed. Health `reachable` is `unknown` until the first answer or failure.
  - `deck_last_error` shows a failure from the moment the feed first sees it for 10 s, then never again, even if the
    mirror still holds it; a failure whose `finishedAt` is older than 10 s or missing is a replay and never shows.
  - The shutdown push sends only the `*_link` variables as `offline`, within one budget, and skips a value Companion
    already holds.
  - The worker's liveness fails when its thread is gone though no shutdown was requested (an `Error`, an escaped
    `RuntimeException` or a stray interrupt), never on a requested stop. An interrupted request is `Interrupted`,
    which neither confirms the value nor marks Companion down.
- The Companion push uses a `RestClient` on a request factory backed by `DeadlineExchange`: the factory gives one
  overall deadline per push, and the `RestClient` lets `MockRestServiceServer` check the request. Both of the
  adapter's JDK HTTP clients are pinned to HTTP/1.1 (no `Upgrade: h2c` on plain http).
- No Pact consumer stands in for Companion's buttons: the consumers are `deck-adapter` and, from step 8a, `admin-app`
  (deck-adapter: event messages, and one
  HTTP interaction per provider, the 503 refused open of `GET /v1/events`, which reverses the earlier "no HTTP
  pact"; one test per pact file writes it, the message tests only read it). The buttons are covered by the services'
  bodyless-request tests and hardware checks.
  deck-adapter sits before the services in `<modules>`, and CI deletes `pacts/*.json` before the build so an orphaned
  file fails the stale check. A Pact version bump changes the pact files' metadata, so a Dependabot Pact PR fails the
  stale check until someone commits the regenerated files; that is intended.
- External consumers' pacts (`pacts/external/`, CineLight's first; STEP-9, 9h-pact) are committed by hand from the
  consumer's repository, not regenerated by this build, and verified by `HueExternalPactTest` with
  `@PactFolder("${pact.rootDir}/external")` (a plain `pacts/external` would resolve against the module directory).
  There is deliberately no `@IgnoreNoPactsToVerify`: a lost file must fail. The Hue provider states there are
  notional where the stub executor cannot tell them apart (a snapshot exists); the service's real snapshot rules are
  tested in its own command tests. [docs/API.md](docs/API.md)
- A release is one unit: `deploy.sh` waits on every module, so a deck-adapter that fails its startup checks rolls hue
  and sonos back too. Kept on purpose (a release is one known-good set that `release.json` can describe). A rollback
  removes the modules the previous release didn't have, and waits only on those it restored. deck-adapter has no
  `depends_on` in compose. [ADR-0023](docs/adr/0023-release-as-one-unit.md)
- A SUBSCRIBE that is granted after its entry's address changed still has its SID unsubscribed, at the old address:
  the grant came from that address, only the SID is sent, and skipping it would leave a lease on the speaker.
  (A lapsing SID, which no request is known to have reached, is discarded on an address change instead.)
- The Sonos anchor (the player ZoneGroupTopology and ContentDirectory are subscribed on) is sticky: it stays while it
  is in the household and online, and moves only when it is gone or offline. It is not "always the lowest hashed
  id": a lower id appearing does not move it, because each move costs two SUBSCRIBEs and two UNSUBSCRIBEs.
- Breaking API changes before `v1.0.0` are allowed when decided (2026-12-10, H5 review D4; widened by the owner the
  same day from "before the first `v*` release" to "before `v1.0.0`", so v0.x releases are free too:
  [ADR-0028](docs/adr/0028-api-breaking-change-enforcement-from-v1.md)).
- `DeviceReports` (platform-core, H6c.1) takes no lock of its own, deliberately: a call runs on the caller's thread
  and its order is the store's `seq`. A service keeps a run of calls in order by making every call under its one
  publication lock (Sonos `StateLock`, Hue's `CatalogueService` monitor). The lock order is that lock, then the
  `CommandQueues` monitor, then a queue lock, then the store lock, and the platform never holds the monitor while it
  takes a queue lock. `clearSettling` and a worker's `finish` republish `reported()` without the service's lock, which
  is a known and accepted exemption (they carry nothing newer than the store). The starter's bean has no
  `@ConditionalOnMissingBean`, so a service cannot replace the path to the queues and the store. A report or an
  occurrence for a
  resource that is not registered throws `IllegalArgumentException`. ArchUnit pins, by fully qualified name, that only
  `RoomStates` and `CatalogueService` (plus `config`) depend on `DeviceReports`, that nothing outside `config`, `api`
  and the one class that enqueues (`SonosCommands`, `HueCommands`) depends on `CommandQueues`, so a runner cannot regain
  the queues, and that only `api` and `config` depend on `StateStore`; a
  `PublicationRulesBiteTest` in each service shows each rule fails for a class that breaks it. Do not add an
  exemption to any of these rules.
- A command reaches the applied ledger, `clearSettling` and the sweep of older commands through
  `ExecutionContext.ledger()` (`CommandLedger`, platform-core, H6c.2), not through a bean, a supplier or the queues:
  the queues put it in the context of each command they start, so an executor holds nothing to fetch lazily. It is left
  out of the context's `equals`, like the ticker, and a context made without queues carries one that throws.
  `CommandQueues` does not implement it (a package-private adapter does). `recordApplied` and `newerApplied` are each
  atomic, but check, write and record are correct only under the device lock that serialises every writer of the
  family on that resource. On Sonos that is W(p), the per-player volume-write lock, level 3, taken after V or C: the
  check,
  the device write and the record are atomic under it, and T write also suffices because W is only taken under T. V
  alone is not enough, because it is keyed by a coordinator an outside regroup can change without T (B8). Every
  volume writer (set-volume, step, each member of a group volume, each room of a play) takes the W of the room it
  writes, never two at once, and nothing takes V or C while holding W. The three supersession methods are
  provisional until D13.
  [ADR-0003](docs/adr/0003-spring-free-platform-core-and-starter.md) (amended 2026-12-10)
- `Settler`'s failed-command INFO and `BridgeHealth`'s TLS lines log under their lock, like the existing
  `publishCommand` and key-rejection lines; each is rare and once per episode or command.
- `companion/` (STEP-6 6b), all deliberate:
  - Only a **placeholder** Companion template is public; the real export holds real names and the Stream Deck's serial
    and stays in the private backup (PLAN O17, already decided, so no ADR). `PublicFilesScanTest` enforces it.
  - The template holds the two Generic HTTP connections and the custom variables only: no pages, buttons, triggers,
    surfaces, settings or build stamp. The layout is the owner's product decision and hand-written buttons from
    Companion's source are the least verifiable part, so the layout is a proposal in `companion/README.md` and the
    real buttons are made in the UI after the owner confirms it. Don't flag the missing buttons.
  - The template is built from Companion's source (tag `v5.1.3`) and import-tested on the hardware in 5d, never
    exported from a running Companion. `variables.txt` and the template's variables are checked against
    `config.example.yaml` by `CompanionFilesTest`.
- The backup (STEP-7 [section 3](docs/STEP-7.md#3-the-backup-72)): the far side is never pruned (no `--delete`); a
  missing marker counts as too old; any setting line in `backup.env`, even a wrong one, counts as a place being set; a
  backup never contains `secrets/`.
- `release.sh` restarts itself once, from the checkout, when the fast-forward (or a different copy) leaves other text
  there than it is running; `--redeploy` does not move the checkout and refuses instead when origin/main's `release.sh`
  differs (owner's v0.5.0 deploy missed files without it). Don't turn either into a warning.
- Release notes come from `changelog.d/` through the GitHub Release that `scripts/release.sh` creates (the entries
  added since the previous tag, grouped by category). There is no `CHANGELOG.md`, and none should be created.
- admin-app (STEP-8, step 8) is a client, not a device service, and a **GET-only web app with no JavaScript**: pages
  are rendered on the server with Mustache (an explicit compiler: escaping on, strict sections, no default or null
  value, no Spring environment), every handler is `GET`, and every response carries a CSP with no `script-src`. There
  is no POST and no config write; actions are shown as the request or the YAML to copy. Don't flag the
  missing buttons, and don't add a script, a form or an inline style. **The one form** is the Music page's GET search
  box (step 12.3e): the CSP is `form-action 'self'` and the template rule allows exactly that one. The services still have no browser clients:
  the browser talks only to the admin app, which reads the services server-side.
  [ADR-0029](docs/adr/0029-admin-app-server-rendered-read-on-request.md)
- The Music page searches only when `Sec-Fetch-Site` is absent, `same-origin` or `none` (another website must not
  spend Apple's limit through the owner's browser); absent is allowed on purpose, for a client that does not send it.
  The stations on the page are the ones sonos-service's favourites name (`favourites[].item`). `admin.music-url` defaults to `http://127.0.0.1:8785`, so an existing
  `config.yaml` gets the page; blank turns it off. The search's deadline is 8 s, the one read longer than 2 s.
  [ADR-0029](docs/adr/0029-admin-app-server-rendered-read-on-request.md) (amended 2026-12-27)
- admin-app reads the services **on request, not from the event streams**: each page makes a few parallel loopback
  GETs with a 2 s deadline, and the Devices and Commands pages refresh themselves (15 s by default). It holds no
  mirror and no subscriber slot. Don't copy deck-adapter's stream follower into it; extracting the follower into a
  `platform-client` module is D31 in PLAN §10, taken when a second stream consumer arrives.
  [ADR-0029](docs/adr/0029-admin-app-server-rendered-read-on-request.md)
- admin-app listens on **`127.0.0.1:8784` only**: `server.address` is fixed in `application.yaml`, and `BindCheck`
  fails startup unless it (and any separate management address) is a loopback IP literal, and if the bound address
  is not loopback. `BindCheck` is in `platform-core` and its two listeners in the starter's `web.bind` package,
  shared with later apps (STEP-13 13b.0): they are **opt-in**, named in the app's own `spring.factories` and declared
  as a bean, so don't move either into the starter's `spring.factories` or an auto-configuration (the services listen
  on the LAN). It is reached by `tailscale serve` or an SSH tunnel, never Funnel; it has no login, trusts no
  `X-Forwarded-*` header and never reads `Tailscale-User-*` headers. Don't make the bind configurable.
  [ADR-0022](docs/adr/0022-admin-app-read-only-client.md) (amended 2026-12-11)
- A Sonos art read **blocks its request thread**, deliberately, the one exception to "endpoints must enqueue and
  return 202" (review focus 1, which is about commands): at most 4 fetches at once and 1 per speaker, a 500 ms
  `tryAcquire` for a slot, at most 16 waiters in total across followers and slot waiters (one budget), one 3 s deadline
  per flight that the slot waits and the fetch
  share, and no lock, queue or `DeviceReports` taken.
  Commands still answer 202 while every slot is held. [ADR-0030](docs/adr/0030-artwork-proxy.md)
- "No art" is 404 `not-found` with `reason: no-art`, covering a missing reference, one refused by the shape or fetch
  rules, refused content and the speaker's 404. `busy` is a 503 problem type with
  `Retry-After: 5`. Every art error is problem JSON whatever the `Accept` (H5 D27): the starter writes its problems
  as `application/problem+json` directly, never through content negotiation.
  [ADR-0030](docs/adr/0030-artwork-proxy.md)
- A 502 speaker error is cached for 10 s like a timeout (not only the 504); offline, busy and source-gone are never
  cached. An art-path response gets its headers from `ArtHeadersFilter`, which judges the decoded servlet path (never
  the raw URI) and again from `ArtController`. [ADR-0030](docs/adr/0030-artwork-proxy.md)
- Absolute-URL art applies to rooms too, not only favourites: an absolute `http:` reference is fetched from the
  speaker whose `host:port` it names, under the same rules, and is no art if none matches. `/getaa?u=` naming an
  `http` URL (which the speaker fetches) and a subnet check with no minimum prefix (one WARN below /16) are accepted
  risks. [ADR-0030](docs/adr/0030-artwork-proxy.md)
- Art ids (`art` in Sonos room state and on catalogue favourites) and `pinned` on every catalogue entry are additive
  inside `/v1`. An art id is a keyed HMAC of the art reference with a key made at each start, so ids change on a
  restart; that is harmless, since clients revalidate. Never an unkeyed hash of the URI. `pinned` is decided in each
  service's `KeyResolver`, never recomputed by comparing names. [ADR-0030](docs/adr/0030-artwork-proxy.md)
- The art endpoints' caching and headers are deliberate: room art `Cache-Control: no-cache` with an `ETag`, and a
  matching `If-None-Match` is 304 with no device fetch, even while the speaker is offline; favourite art
  `private, max-age=300`; every art response (200, 304 and every error) carries
  `Cross-Origin-Resource-Policy: same-origin`, `X-Content-Type-Options: nosniff` and
  `Content-Security-Policy: default-src 'none'; sandbox`. The admin relay marks an image `immutable` only when the
  service's `ETag` equals the version in its URL, and `no-store` otherwise.
  [ADR-0030](docs/adr/0030-artwork-proxy.md), [ADR-0014](docs/adr/0014-lan-boundary-no-auth.md) (amended 2026-12-11)
- The starter's filters start at `HIGHEST_PRECEDENCE + 2` (Origin, client id, body limit, empty body, in that order).
  `HIGHEST_PRECEDENCE` is left to Boot's encoding filter and a client app's own header filter, so admin-app's security
  headers are on the Origin filter's 403 too; `HIGHEST_PRECEDENCE + 1` is Boot's `ServerHttpObservationFilter`, which
  stays ahead of all four. Nothing in the services registers a filter at `HIGHEST_PRECEDENCE` or `+ 1` except
  sonos-service's
  `ArtHeadersFilter`, at `HIGHEST_PRECEDENCE`, which must run before the starter's filters so their 403, 404 and 405
  on an art path carry the protective headers; it and Boot's encoding filter do not depend on each other.
- The starter logs a successful (2xx or 304) `GET` or `HEAD` at DEBUG, so an open admin page refreshing does not
  flood the INFO log; every other request, including every command, stays INFO.
- The admin app's Commands page never merges the two services' outcomes: one section per service, each in that
  service's own order. A merge would need `Instant` ordering across two services' clocks, which `WallClockRules`
  bans in a client, and a missing `finishedAt` would break it anyway. There is no "took" column for the same reason.
- admin-app's controllers sit in the `api` package so the parent's PIT exclusion applies unchanged, and they hold no
  rule: they take query parameters as `String`, the view model validates them, and bad input returns the 400 page
  through a `ModelAndView`, never a thrown exception (which the starter would turn into problem JSON).
- Sonos speakers are found over mDNS as well as SSDP, both rounds run on their own virtual threads and joined, never
  cancelled or interrupted. A packet's claim is confirmed over TCP like an SSDP reply, once per address, and must be
  confirmed as the
  player it names. Confirmation bounds a forged claim, but an on-link impostor that answers both questions correctly
  can still be chosen (a residual risk that predates mDNS; with no seeds, mDNS and SSDP are the only paths). The parser
  is hand-written and stricter than the RFC, the channel is opened per round, and nothing from a
  packet (ids, names, addresses, the source) is ever logged or printed. Don't add a library, a long-lived socket or a
  logged packet field. [ADR-0031](docs/adr/0031-sonos-discovery-over-mdns.md)
- Art from outside hosts is a third, separate target kind with its own rules: an `https` URL on a public host only,
  every resolved address public, off-host and off-link (one bad address refuses the whole name), the connection pinned
  to the checked address with `Proxy.NO_PROXY` and TLS layered on with the endpoint identification set by hand, no
  redirect but one checked hop (below), no revocation checking and no certificate-driven fetches, one deadline over the whole exchange with the
  socket closed at it, and at most 4 lookups, 60 fetches a minute and 1 fetch per host. Never log a host, path, query,
  address, header value, certificate or exception message from it. `sonos.art.outside` is `any` by default; `off`
  brings back the lettered tiles. `ArtRules` is the one place that says whether a reference has art, used by room
  state, the catalogue and the art service, so a refused reference has a null id and never an id that answers 404; the
  cache and slots are keyed by a sealed `Player | Host`, outside art never checks a speaker, and it is looked up before
  a slot is taken. Start-up turns it off, logging once, if a JDK certificate-fetch switch (AIA, OCSP, CRL, revocation)
  is on. Don't relax an address range, follow more than one redirect, add a proxy or a name-based allow-list by suffix.
  [ADR-0032](docs/adr/0032-art-from-outside-hosts.md)
- An outside art fetch follows **at most one** redirect (owner, 2026-12-16), and only a 301, 302, 303, 307 or 308 with
  exactly one `Location`. The art layer (`ArtFetches`) re-enters `loadOutside` after the first fetch has returned every
  slot: nothing is held across the hop. The raw `Location` is checked first (`ArtRedirects`: URI characters only, no dot
  segment or encoded separator in the path, not empty or query-only, at most 2,400 characters), resolved against the
  redirected URL, and judged by `ArtRules.outside` alone (never `parse`, never the speaker shapes) with the guarded
  rules `ArtService` holds, so under `listed` the target host must be listed. The target gets a fresh rate check, lookup,
  slots and token (a followed fetch spends two of the 60 a minute) under the same `Deadline` object; a second 3xx is
  refused; a passed deadline or an interrupt between hops ends it (the flag kept). `OutsideArtSource.fetch` returns
  `device.Fetched` (`Done` or `Moved`, redacted `toString`); a speaker's 3xx is never followed. The cache stays keyed by
  the original host and art id. One DEBUG line per logical fetch (`redirectFollowed`), never a `Location`, host or
  address. Don't hold a slot across the hop, apply `ArtRules.parse`, follow a second hop, or cache under the target's
  key. [ADR-0034](docs/adr/0034-one-checked-redirect-for-outside-art.md)
- `mirek` is reported as an approximate mean and excluded from settle matching (STEP-9 §2.6, D23). A group's `mirek`
  is the rounded mean over its lit lights whose `mirek_valid` is true; each light clamps a request to its own range,
  so it may differ from the one asked for. Every Hue command with a transition (`light`, `on`, `off`, `toggle`,
  `recall`, `all-off`, a brightness step up from off) settles after the transition plus 3 s, at most 60 s; any other
  brightness step starts no window of its own (`carriesOver`), and a `restore` leaves no settling value once it has
  succeeded (step 10). `desired.lighting.mirek` shows what was asked, but `HueFamilyProjection`
  settles `lighting` on `on` and `brightness` only (and on the settle timeout), so a mirek never holds `desired`
  open and never counts as a mismatch. Do not add it to settle matching.
- Every production JVM runs with `-XX:+UseCompactObjectHeaders` (JEP 519, owner 2026-12-16), set in the Dockerfile's
  `ENTRYPOINT` so the image carries it wherever it runs, and in the Surefire `argLine` and PIT `jvmArgs` so the tests run
  as production does. Do not move it to `compose.yaml`, and do not drop it from the tests. The images have no AppCDS or
  AOT cache; if one is ever added it must be created with the same flag, or the JVM silently ignores it. `image.yml`
  checks the flag on every built image. The healthcheck is a bash script, not a JVM, so there is no flag to carry.
- **Every built image must start.** `image.yml` starts each one (`scripts/image-healthy.sh`) and requires it to become
  healthy, on a PR and before a publish pushes it: tests run with the test classpath, so they cannot see a library
  missing from a jar (a test-scoped declaration that overrides a compile one did exactly that to admin-app). The check
  deliberately runs off the host's network, so that it finds no real device, and sets no `--user`: the image's own
  (10001, which the script requires) is what `compose.yaml` runs. Don't weaken it to get a service through.

