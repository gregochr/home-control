# Step 5: deck-adapter

Status: **plan v2** (2026-12-07), revised after three adversarial reviews; the review log is at the end. It turns
`docs/PLAN.md` §7 (deck-adapter), §3.4 and §3.5 (events and the LAN), §4 (configuration), §8 (testing: the first
pacts), §9 (operations) and step 5 of §10 into PRs Sonnet can build. Where this file and PLAN disagree, PLAN is
updated in the same PR as this file ("Changes in this PR, outside STEP-5.md"). `docs/SPIKE-1C.md` D1–D4 are facts
measured on the real Companion; nothing here contradicts them.

## Scope and split

deck-adapter is the first **client** of the device services. It follows `GET /v1/events` on hue-service and
sonos-service and pushes what the deck shows into Companion custom variables with
`POST /api/custom-variable/<name>/value`. Button presses never pass through it: Companion's Generic HTTP module calls
the services directly, so the buttons keep working while the adapter is down and only feedback goes stale. Companion
never polls anything.

Step 5 lands as **six PRs**, in order; each depends on the one before, except 5.1 (below).

| PR | Contents |
|---|---|
| **5.0** | **Platform extraction**, a pure refactor: hue's SSE parser and jittered backoff move into `platform-core`, and the parser learns to report comment lines. hue-service behaves exactly as before |
| **5.1** | **Empty bodies**, a small platform fix with its tests: a request whose body is empty is treated as having no body, whatever its `Content-Type`, so a bodyless `POST` from Companion can't get 415 |
| **5a** | `deck-adapter` as a Spring Boot app on the starter (web part only, no `/v1` service endpoints), its configuration and ArchUnit rules, the **SSE client** (resume, epoch, heartbeat and idle timeout, reconnect with backoff, the per-address cap, bounded memory), envelope decoding into a **per-service mirror**, stream freshness, health and liveness, and the build-only image entry |
| **5b** | The **variables and the Companion push**: names, the projection from the mirror, formatting, `*_sync_ts` and `*_link`, `deck_last_error`, the pusher (dedupe, coalescing, rate limit, deadline, 404 and Companion-down handling, resync), `GET /v1/variables`, and the shutdown push |
| **5c** | **Pacts**: a compatibility spike first, then consumer tests in deck-adapter (the event messages), provider verification in hue-service and sonos-service, the committed `pacts/` folder and CI's stale check, and the services' bodyless-request tests |
| **5d** | **Operations, the first deploy and the hardware checks** (needs the owner, after step 4e): publish job, `compose.yaml`, `scripts/deploy.sh`, `config.example.yaml`, `docs/SETUP.md` |

**Why this split.**
- **5.0 first, alone**, for the same reason as 4.0: Sonar's duplication gate fails copies, and the adapter needs
  the same SSE parser and backoff that hue-service's bridge stream has. A refactor of merged code is reviewed apart
  from new code, and hue's remaining tests passing unchanged apart from imports prove nothing moved.
- **5.1 is a platform fix, not adapter code.** It is independent of 5.0 and 5a and can land any time before 5c; it
  removes a 415 that a bodyless button press could hit (5.1).
- **5a and 5b split at the mirror.** 5a is everything that talks to the services and has threads, reconnects and
  timeouts; its review is about the stream contract and concurrency. 5b is mostly pure mapping plus one outbound
  worker; its review is about what the deck shows. The mirror's read-only view is the seam between them.
- **5c needs 5a's decoder.** The message pacts assert what the decoder reads. 5c is the first PR to touch provider
  tests in both services, so it is reviewed apart from adapter code.
- **5d needs the owner and step 4e.** sonos-service only joins compose and `deploy.sh` in 4e, not before the owner
  is back on 2026-12-10, and the rollback fix (5d) applies to both.

5.0, 5.1, 5a, 5b and 5c can be built and merged now; 5d waits for 4e.

## What the adapter is, and is not

- **A client, not a device service.** It owns no device and no command queue, has no `ServiceDescriptor`, and so
  serves none of the platform's `/v1/state`, `/v1/events` or `/v1/commands` endpoints. It never sends a command.
- **What it serves**, on `127.0.0.1:8783` only (`server.address`):
  - `/actuator/health` with its liveness and readiness groups, as every service (PLAN §3.6);
  - `GET /v1/variables`: the variable **names** the configuration produces and each one's push status, never a value
    (5b). It replaces PLAN §7's `--print-variables` flag, which would need standard output, and ArchUnit bans that.
    A decision taken by default (coordinator, 2026-12-07), for the owner to confirm (open question 5).
- **What it reuses from the starter**, through `HomePlatformWebAutoConfiguration` (which applies to any servlet app):
  the Origin and Host filters, the body limit, `X-Client-Id` logging, problem JSON, the `Clock` and `Scheduler` beans,
  the `LivenessRegistry` and the watchdog, and the informational `devices` health component (the adapter implements
  `DeviceStatusProvider`). `HomePlatformServiceAutoConfiguration` stays off because there is no `ServiceDescriptor`.
- **What it reuses from `platform-core`**: `time` (`Scheduler`, `Waiter`, `ClockWaiter`, and 5.0's `Backoff`), `http`
  (`DeadlineExchange` for the Companion push), `sse` (5.0's `SseParser` and `SseBodySubscriber`), `liveness`, `text`
  (`DeviceText`, the same sanitising as the services), `ResourceKey` for config validation, and the `testing` fixtures
  in test scope. **It never uses `platform.core.state`, `codec` or `command`**: it reads the services' wire format with
  its own tolerant reader, or the pacts would test the producer against itself (ArchUnit enforces it).
- **No polling**, from Companion or from the adapter. The adapter reads no REST endpoint of either service: the
  stream's snapshot is the state (see "Interpretation choices", 2).

## Module layout

`deck-adapter`, `<finalName>app</finalName>`, with `spring-boot-maven-plugin` and `DeckAdapterApplication` from 5a.
It is added to the parent's `<modules>` **before hue-service and sonos-service** (5c: a clean build then writes the
pacts before the providers verify them). Dependencies: `platform-core`, `platform-spring-boot-starter`, Boot's web
and actuator starters; test scope: `platform-core`'s test-fixtures jar, Pact's `junit5` consumer (5c). Packages under
`org.gregochr.home.deck`:

| Package | PR | Contents | May depend on | PIT |
|---|---|---|---|---|
| `events` | 5a | The SSE client (`StreamLoop`, `StreamSession`, the body subscriber), `EnvelopeDecoder`, the per-service `Mirror` and its views, `Freshness`, `StreamSettings` | JDK (including a virtual-thread executor for the HTTP client), Jackson 3, slf4j, `platform-core` (`time`, `sse`, `liveness`, `ResourceKey`; `media` for the item since 12.2) | yes |
| `deck` | 5a, 5b | `DeckLayout` (the configured keys, validated), `VariableNames`, `VariableProjector`, `Formats`, `ErrorText`, `VariableList`, `VariableFeed` (with the `LinkSource` and `VariableSink` ports) | `events` (the mirror, its read-only views, `CommandOutcome`, `LinkState`, `ServiceName`), JDK, slf4j, `platform-core` (`ResourceKey`, `text`, `time`; `MusicItem` since 12.2) | yes |
| `companion` | 5b | `Pusher` (the worker thread, rate limit, backoff, resync, shutdown push), `PushBook` (what to send next and what each answer means), `PusherSettings`, the `CompanionApi` port, `PushResult`, `PushResults` (status to result), `PushStatus` | JDK, slf4j, `platform-core` (`time`, `liveness`) | yes |
| `api` | 5b | `VariablesController` (`GET /v1/variables`) | everything, and Spring | excluded by `*.api.*` |
| `config` | 5a, 5b | `DeckProperties`, wiring, lifecycle, `DeckStatus` (health), `RestCompanionApi`, `DeadlineRequestFactory`, `DeadlineFailure`, `CompanionBeans`, `CompanionStatus`, `VariableLifecycle` | everything, and Spring | excluded by `*.config.*` |

- **`api` and `config` stay thin**, as in STEP-3 and STEP-4: every rule lives in a PIT-mutated class.
  - Property rules (URL shapes, the loopback Companion host, key formats, duplicates, bounds): `deck.DeckLayout` and
    `events.StreamSettings`.
  - Companion status mapping: `companion.PushResults`.
  - The variable list and statuses behind `GET /v1/variables`: `deck.VariableList`.

  Opus's diff review checks that no branch with a rule sits in `api` or `config`.
- **ArchUnit** (`DeckArchitectureTest`, from 5a with `allowEmptyShould(true)`):
  - nothing outside `api` and `config` imports Spring or `org.gregochr.home.platform.web`;
  - `events` depends on neither `deck` nor `companion`; `companion` depends on neither `events` nor `deck`; `deck`
    doesn't depend on `companion`;
  - nothing depends on `org.gregochr.home.hue..` or `org.gregochr.home.sonos..` (clients never share a service's
    classes, PLAN §2), nor on `org.gregochr.home.platform.core.state..`, `..codec..` or `..command..`;
  - the shared rules: no standard streams, generic exceptions, java.util.logging or field injection.

  **Pre-split for Checkstyle** (fan-out 25, 500 lines a file): the loop is `StreamLoop` (connect, back off, join),
  `StreamSession` (one connection's request, answer and body), `StreamOrder` (generation, epoch and `seq`),
  `MirrorFeed` (the mirror) and
  `IdleWatch` (activity and the idle timeout), never one class.

  The rules cover main code only: 5a's compatibility test uses the starter's real `StateStore` on purpose.
  `DeckTestRulesArchitectureTest` applies the shared `TestRules.all()` (ADR-0026, H6e.1). Both services' existing
  rule "no service depends on another" already names `..deck..`.

## Testing rules for every PR

As STEP-4 ("Testing rules for every PR"), which applies unchanged: no real waiting, every duration a constructor
parameter, no `Thread.sleep`, coverage never dependent on thread interleaving, `TestPatience.PATIENCE` and
`NETWORK`, every test server on `127.0.0.1:0`, Sonar's `InterruptedException` and regex rules, no Mockito
`any()`/`anyX()` or `lenient()`, seeded random, and the stability loops for every new threaded or HTTP test class.
For the adapter in particular:

- **The fakes.** `FakeEventServer`: a JDK `HttpServer` that serves `GET /v1/events` as a held-open chunked
  `text/event-stream`, records each request's headers (`Last-Event-ID`, `X-Client-Id`, `Accept`, and that there is no
  `Origin` and no `Upgrade`), and on demand sends an event (raw `id:` and `data:` lines), a comment line, a malformed
  or oversized payload, closes the stream, holds the response headers, or answers a status with a problem body and
  `Retry-After`. It exposes latches: "connection N opened" and "request N received".
  **A JDK `HttpServer` notices a client's disconnect only when it next writes**, so the fake can't count closes by
  itself. Two mechanisms, used together: the adapter's `StreamLoop` exposes a package-private `openConnections()`
  (incremented when the response headers arrive, decremented when the body subscription has completed, failed or
  been cancelled), which is what "at most one connection" asserts; and the fake's `awaitClientGone(n)` writes a probe
  comment (`: probe`) and repeats it, within `TestPatience`, until a write throws, because the first write after a
  peer's close can still succeed into the socket buffer.
  **`maxRspTime`.** The root surefire and PIT configuration set `-Dsun.net.httpserver.maxRspTime=5`, so the JDK
  server closes any response held for 5 s of real time. No test waits for real time to pass (the clocks are manual),
  so every held-open stream in a test lives well under a second; tests assert that. If the stability loops ever see
  the server close a stream under load, the fallback is a deck-adapter surefire override of that one property (the
  adapter has no NOTIFY listener to protect). It is a build setting, not a threshold, but it goes to the owner first.
  `FakeCompanion`: an in-memory `CompanionApi` with scripted results per call and the same latches. No WireMock.
- **Wall-clock timeouts are constructor parameters.** The JDK `HttpClient`'s connect timeout and the request's
  headers timeout run on real time inside the client, so `StreamSession` and the Companion factory take them as
  parameters; tests set them to a few hundred milliseconds against a fake that holds the connection or the
  headers, and assert the outcome (a backoff, a "down" result), never a measured duration.
- **Time.** The idle check, backoff waits, the sync tick, the resync and the error clear run on `ManualScheduler` and
  `ManualClock`. A loop waiting out its backoff parks on a `Waiter`; tests use `ParkingWaiter` to see it parked
  before they advance the clock, as hue's stream tests do.
- **Every elapsed time is on the monotonic ticker (H3 follow-up D1).** `StreamEnvironment` carries the starter's
  `homeTicker` and no clock (D2 removed the unused one). `Freshness` (the activity age and the fresh window), `IdleWatch` (via the
  age), `LoopProgress` (liveness), `UnresolvedKeys` (the 60 s grace), `StreamSession` (the progress-slice wait and
  `Result.caughtUpTick`) and `StreamLoop` (the backoff pause and its reset) read only the ticker, never the clock,
  so a step of the wall clock (NTP, a manual change, a VM resume) cannot end a pause early, fail liveness, make a
  quiet stream look fresh or stretch a grace period. "Never heard" and "not online yet" stay flags or nullables
  (`Freshness` keeps a `heard` flag, `UnresolvedKeys` an absent map entry, `Result` a null tick), never a tick of
  zero. The wall clock stays for event timestamps and for the Unix-seconds values the deck shows (`*_sync_ts`), and only
  `VariableFeed` and `CompanionBeans` hold it.
  Tests that step the wall clock use `ManualClock.coupleTicker(ManualTicker)`: `advance` moves both, `jumpTo` only
  the wall clock (`FreshnessStepTest`, `LoopProgressStepTest`, `UnresolvedKeysGraceStepTest`,
  `StreamLoopBackoffStepTest`, `StreamSessionStepTest`). `CompatBeans` supplies a matching `homeTicker` bean.
  After a host suspend the ticker stops, so staleness and idle age count from the resume.
- **`Retry-After` is delta-seconds only.** An HTTP-date value is ignored (read as no `Retry-After`) on purpose: it
  would need the wall clock to turn into a wait, and the backoff already waits at least its own step (AGENTS.md,
  deliberate decisions).
- **Deterministic branches.** "Closed while connecting" holds the fake's response headers; "idle timeout" advances
  the manual clock past the limit with the connection open; "503 with `Retry-After`" is a scripted answer. No branch
  depends on which of two threads wins.
- **No values in logs.** A log-capture test (PLAN §3.5) asserts that no variable value, track text or stream title
  appears in any log line at any level, including DEBUG; names may.
- **Placeholders only** (PLAN §8): `lounge`, `bed1`, `guest_room`, scene `lounge_relax`. Never a real room, zone,
  scene or favourite name, in tests, pacts or docs.

## 5.0: platform extraction

A refactor with no behaviour change. Its proof is that hue-service's remaining tests pass unchanged apart from
imports.

- **`org.gregochr.home.platform.core.sse.SseParser`** (new package), moved from `hue.bridge.SseParser` and made
  public. One addition: `Sink.comment(String text)`, a **default no-op** method called for every comment line (`:`
  first), so a client can count a heartbeat as activity while hue needs no change; platform-core's tests cover the
  default. Line splitting, the size cap and `tooLarge` are unchanged. Its Javadoc now says that the `id` passed with
  each event is the **last `id:` seen on the stream**, reused by later events that have none (as the SSE spec's
  last event ID buffer), which is what a client sends back as `Last-Event-ID`.
- **`org.gregochr.home.platform.core.sse.SseBodySubscriber`**: the body-subscriber half of hue's
  `EventStreamSubscriber`, generalised: a `BodySubscriber<Void>` that is complete at once, asks for one chunk at a
  time, feeds an `SseParser`, cancels on demand (`cancel()`, safe at any time), and turns anything thrown from the
  parser or the sink into a cancel plus an `onFailure(Throwable)` callback (the JDK client would otherwise swallow
  it and leave the stream dead but open). A `shouldContinue()` hook lets hue stop on its buffer overflow. hue's
  `EventStreamSubscriber` becomes a thin `Sink` plus that hook; the adapter writes its own sink only. Without this,
  the adapter's body subscriber would repeat hue's line for line and fail Sonar's duplication gate.
- **`org.gregochr.home.platform.core.time.Backoff`**, moved from `hue.bridge.RateLimitBackoff` (renamed, made
  public; `delay(int attempt)` unchanged: the first delay doubling to the longest, jittered ±20% by an injected
  `RandomGenerator`). hue's limiter and stream loop use it under the new name.
- **Tests move with their classes**, plus new tests for `comment`'s default and for `SseBodySubscriber`'s cancel and
  failure paths. PIT: both classes are now mutated in the
  `platform-core` shard; `hue-service-bridge` shrinks.
- `platform-core`'s ArchUnit allow-list gains nothing (the classes use only `java..` and `org.slf4j..`).

**Done:** hue-service's remaining tests pass unchanged apart from imports, `./mvnw clean verify` and every PIT shard
green.

## 5.1: empty bodies (platform)

Spring's body reader answers **415** to a request whose body is empty but whose `Content-Type` no converter reads
(an empty `text/plain` body on hue's `@RequestBody(required = false) JsonNode` endpoints), because it treats a body
as absent only when there is no `Content-Type` too. PLAN §3.1 promises that a `POST` with an optional body accepts
no body; what Companion's Generic HTTP sends is only known after hardware check 1, so the platform stops depending
on it now.

- **The fix**, in the starter: `EmptyBodyFilter` (in `platform.web.filter`, ordered after `BodyLimitFilter`) wraps a
  request that declares `Content-Length: 0` so that it reports no `Content-Type`. Spring then sees no body and no
  content type, and an optional body is `null`. A request with a body is untouched. A chunked request can't be
  known to be empty without reading it, so it is left alone; a test pins that behaviour, and Companion sends a
  length (check 1 confirms).
- **What it changes for clients:** an empty body is absent whatever its `Content-Type`. A required body (Sonos
  `PUT …/volume`, `…/group-volume`) that is empty is then 400 `invalid-request` (the existing "missing body" path),
  not 415. A non-empty body with an unreadable `Content-Type` is still 415.
- **Tests** (tagged `spring`): the starter's filter test; and in each service, against the real starter and
  controllers, an empty body with `Content-Type: text/plain` and one with no `Content-Type` on every hue endpoint
  that takes an optional body (on, off, toggle, recall, all-off) → 202; `light` and `snapshot/restore`, which need a
  body, → their existing 400, and on Sonos `PUT …/volume` and `…/group-volume` → 400 `invalid-request`, never 415.
- PLAN §3.1's convention gains one sentence; AGENTS.md records it.

**Done:** no bodyless request to either service gets 415, whatever its `Content-Type`; every gate is green.

## 5a: the event streams and the mirror

### Decided in the build (5a)

What the 5a build had to decide (STEP-4's convention):

- **Fake server.** `FakeEventServer` is a raw `ServerSocket`, not the JDK `HttpServer`: it can reset a connection for
  real and has no response-time limit to race against.
- **Statuses.** A non-200 answer is discarded without reading its body. 503 uses `Retry-After` (up to six digits);
  403 means a Host-check configuration error and backs off at the maximum; any other status is an ordinary backoff.
- **Failure candidate.** The mirror's latest failure is the latest command event of the deck's own client
  (`deck.client-id`) with status `failed` or `dropped_stale`.
- **Health.** `devices` reports counts only (pending and unresolved keys per service), never key names or
  addresses; names appear only in the once-per-epoch WARN.
- **Packages.** `events` may use `platform.core.text` (`DeviceText.sanitize`). `DeckLayout`, `UnresolvedKeys` and
  `DeviceReport` live in `deck` from 5a, with the `deck` config checks; `unresolved` is evaluated on a one-second
  scheduler tick.
- **Decoding.** `gone` is true only for a JSON `true`; a `state` event without `resource` is malformed; events of an
  ignored type still advance `seq` and `Last-Event-ID`; a comment on a resumed connection marks it caught up.
- **Connections.** `openConnections` drops when the session is cancelled or its body ends; "joined" means no sink
  callback is running.
- **Unreachable branch.** `NO_SNAPSHOT_YET` cannot be reached through the loop and is tested at the applier level.
- **Numbers are read tolerantly.** Jackson 3's `intValue()` and `longValue()` throw on `3.7`, `3000000000` as an int
  and `1e400`; the fields helper returns null unless `canConvertToInt()`, `seq` needs `canConvertToLong()`, and the whole
  decode is wrapped in `catch (JacksonException)`. A bad number makes that one view unknown or the event a protocol
  error; it never ends the session with the same event waiting to replay.
- **A session's tail is awaited.** `finish` marks `finishing` until its cancel, `freshness.closed()` and count
  decrement have run, and `awaitQuiescent` waits for it as well as for running callbacks, so the next connection can
  never open before the old one is fully closed (a test seam stalls the tail to prove it). The open count and
  `freshness.opened()` happen inside `claim()` under the session lock.
- **One immutable mirror.** `Mirror` publishes epoch, views and latest failure as one `Contents` record through one
  volatile, so a reader never sees a new epoch with old views.
- **Refused answers are cancelled.** A non-event-stream 200, a non-200, or a session that lost its claim gets a
  subscriber that cancels in `onSubscribe`, so the connection closes at once and the body is never read.
- **A waiter that throws** is logged and the loop reconnects. `StreamLoop.requestStop()` signals and interrupts;
  `StreamLifecycle.stop()` requests every stop before it joins any, so the loops stop in parallel.
- **Unresolved grace restarts** on an epoch change (a restarted service gets a fresh grace period), and `pending`
  in health is now `pendingKeys`.
- **Removed as unreachable or duplicate:** `Json.object`, duplicate progress touches after `connect()` and `pause`,
  and the `released` flag. The 503 wait is `min(max(base, Retry-After), backoffMax)`.
- **The claim decides, not the headers clock.** If `future.get(headersTimeout)` times out but the session was
  already claimed (the headers arrived on the HTTP thread, the connection was counted and the snapshot is flowing),
  the loop carries on into `stream()` and schedules the idle watch; only a session that was never claimed fails the
  open with `timeout`. A later answer to an unclaimed session finds it ended and is refused. (This was a flake and a
  product bug: an open, delivering stream was torn down and logged as never opened.)
- **A protocol error never resets the backoff, however long the connection was healthy.** `afterwards` resets
  `attempt` only if the connection was caught up for 60 s (measured on the ticker from `Result.caughtUpTick`) and
  ended any way other than `PROTOCOL_ERROR` (idle,
  closed by the service, reset). The other ends never reset: a refused, 403, 503 or failed open has no catch-up, and a
  stop ends the loop. Tested for malformed JSON, an oversized event and an epoch mismatch (waits the third step, 4 s,
  not the first). Since 13a.1 the delay it grew goes back only after 60 s caught up, shown by a sign of life, with
  nothing broken again: STEP-13 section 3 has the rule, for a protocol error after 60 healthy seconds too.
- **A snapshot is announced after the connection catches up.** The sink calls `caughtUp` after `StreamOrder.apply`
  has had the mirror replaced and before it runs what tells the listener, so a listener
  (5b's pusher) never hears of a snapshot while `*_link` still reads `syncing`. (The compatibility test saw that
  race under load.)
- **Decimals are read like integers.** `Fields.decimal` takes a floating-point number or an integer that fits a
  `long`; an integer of hundreds of digits makes that view unknown instead of throwing out of the decoder.
- **A stop ends a stuck join.** The join loop is `while (!stopped && !awaitQuiescent(...))`, so a stop whose
  interrupt was swallowed still ends the loop; a connection that stays stuck is logged once at WARN and then at
  DEBUG each round.
- **Only the deck's own failures count.** `MirrorFeed` is given `deck.client-id` and keeps a failed or
  `dropped_stale` command only if its `clientId` is that one, so a CineLight failure never becomes
  `deck_last_error` and never replaces the deck's own.
- **The deck reads only `online` and `gone`** (H5 D1). A Sonos household or room that refuses the API reports
  `online: false` itself; the deck has no `apiDisabled` rule.
- **Listeners are told one by one.** `DeckStreams.announce` catches each listener's exception, logs its class only,
  and goes on to the next.
- **A restart after a stop is a logged no-op.** The loops are one-way (closing one shuts its client down and
  `start()` refuses a second call), so `StreamLifecycle.start()` after a stop logs a WARN and starts nothing; the
  adapter process is restarted to follow the services again. Tested.
- **Test rules.** The ArchUnit rules for tests also ban `@MockitoSettings(strictness = LENIENT)`, `@Mock(lenient =
  true)` or `@Mock(strictness = LENIENT)`, and `withSettings().strictness(..)` or `.lenient()`; a test runs each rule
  against fixture classes that break it. The test rig's connect and headers timeouts are `TestPatience.SOCKET`;
  only the tests that wait the timeout out use 300 ms.
- **PIT (deck-adapter): 94 %** (581 of 620). The survivors that remain change nothing visible: the redundant
  `signal()` and `signalAll()` calls that the interrupt from `requestStop` already covers, `HttpClient.shutdownNow` in
  `LoopHttp` (resource hygiene), the idle-watch cancel race, and defensive equality checks on already-validated
  values.

### The stream loop

One `StreamLoop` per service (`hue`, `sonos`), each on its own thread (`deck-events-hue`, `deck-events-sonos`),
started by a `SmartLifecycle` in `config` and stopped before the pusher's shutdown push (5b). A loop holds **at most
one connection** to its service at any time: it cancels the old body subscription and waits for it to end, up to a
**5 s join timeout**, before it opens the next. If the join times out, the loop **does not open a new connection**:
it logs once, cancels again and waits again, and records no progress while it does, so if the old connection never
ends, liveness fails at 120 s and the watchdog halts the process (PLAN §3.6) rather than letting connections pile up.

- **The request.** `GET <service-url>/v1/events` with `Accept: text/event-stream`, `X-Client-Id: deck_adapter` and,
  when the loop has one, `Last-Event-ID: <epoch>-<seq>`. No `Origin` (the JDK client sends none; a test asserts
  it). The stream's client id is the fixed `deck_adapter`, distinct from the buttons' `deck` (`deck.client-id`), so
  the services' request logs, and hardware check 1, tell the adapter's streams from the buttons' presses.
- **The HTTP client** is a JDK `HttpClient` pinned to **HTTP/1.1** (on a plain `http` URI the JDK's default HTTP/2
  sends `Upgrade: h2c`, which nothing here needs), with a named virtual-thread executor (`deck-http-<service>`), so
  body delivery and parsing run on virtual threads, never the common pool. Connect timeout 2 s; the response headers
  must arrive within 5 s (the request's `timeout`); both are constructor parameters (testing rules). The body then
  streams for as long as the connection lives, read by 5.0's `SseBodySubscriber` with the adapter's own sink.
  Closing is cancelling the subscription.
- **Generations.** Each connection gets a generation number from the loop. The sink tags everything it hands on with
  it, and the applier drops anything from a generation older than the loop's current one, so a late chunk from a
  cancelled connection can never reach the mirror.
- **Answers.**

  | Answer | What the loop does |
  |---|---|
  | 200 with `text/event-stream` | Stream (below) |
  | 503 `subscriber-limit` or `shutting-down` | Back off by the larger of the jittered backoff and `Retry-After`, the result capped at 30 s (so never the backoff's 36 s jittered top); logged once per run of failures |
  | 403 `forbidden-origin` | A configuration error (the Host check refused the URL's host): logged at ERROR once, with the fix ("use an IP literal or add the name to `home.allowed-hosts` on that service"); back off at the maximum |
  | Any other status, a refused or reset connection, a timeout | Back off; the first failure after a success logs at WARN, repeats at DEBUG until the next success |

  Logs name the service and the status or failure kind, never a body.

### Parsing and decoding

- `SseParser` (5.0) with a **1 MiB** event cap. Each `data` block is one envelope; each `id:` line sets the
  candidate `Last-Event-ID`; each comment line counts as activity.
- `EnvelopeDecoder` reads the envelope with Jackson 3 (`tools.jackson`) as a tree, with `StreamReadConstraints` set
  (1 MiB document, nesting depth 32), ignoring unknown fields everywhere (tolerant reader, PLAN §3.1). It needs:
  `type`, `resource` (absent on a snapshot), `seq`, `epoch`, and `data`:
  - `snapshot`: `data.resources`, a map from path to `{reported, desired, pendingCommandId}`;
  - `state`: `data` is that same shape for one resource;
  - `command`: `data.command`, `data.status`, `data.problem.type`, `data.clientId`, `data.finishedAt`;
  - `occurrence`: ignored (the adapter needs no `catalogue-changed`, interpretation 2);
  - any other `type`: ignored, but its `id` still advances `Last-Event-ID`.
- **A payload the decoder can't read** (malformed JSON, a missing `seq` or `epoch`) or one over the cap breaks the
  sequence, so the loop logs it by size, drops the connection **and its `Last-Event-ID`**, and reconnects for a fresh
  snapshot after the **next** backoff step: a protocol error never resets the backoff (only 60 s caught up does), so a
  service that keeps sending a bad payload is retried at 1, 2, 4, … up to 30 s, never in a hot loop. A single resource
  whose `reported` has an unexpected shape is not a sequence break: that resource's view becomes "unknown" (below) and
  the path is logged once per epoch.

### Resume, epoch and ordering (PLAN §3.4)

The loop keeps, in memory only, the current `epoch` and the `seq` of the last event it applied.

**Threading.** Events arrive on the connection's virtual thread. `StreamOrder` hands each one over **under its own
lock, with the generation, epoch and `seq` checks in the same critical section**, so a check and its update can't be
split by another connection's late event; `MirrorFeed` takes the mirror's lock inside that one, never outside it. The mirror's listener (5b's projector) is called after the lock
is released and **must not block**: it computes values and hands them to the pusher without waiting (5b).

- **A snapshot** replaces the service's whole mirror (a resource missing from it is dropped), sets `epoch` and `seq`
  from the event, and marks the stream caught up. It is also how an **epoch change** arrives: the service restarted,
  the adapter's `Last-Event-ID` names the old epoch, and the service sends a fresh snapshot. No other resync logic
  exists.
- **Any other event** is applied only if its `epoch` equals the current one and its `seq` is higher than the last
  applied; an older or equal `seq` is a duplicate and skipped. **Gaps in `seq` are normal**: the service's subscriber
  queue replaces a pending `state` event of the same resource (PLAN §3.4), so the adapter never detects gaps.
- **Protocol errors** (each logged once per connection, then a fresh-snapshot reconnect as above): the first event
  of a connection opened **without** `Last-Event-ID` isn't a snapshot; a non-snapshot event's `epoch` differs from
  the current one; an event arrives before any snapshot this process has seen.
- `Last-Event-ID` is sent only if it has the shape `<epoch>-<digits>`; after a protocol error or an oversized or
  malformed event it is cleared. The adapter keeps nothing across its own restarts, so a restarted adapter always
  starts from a snapshot.

### Heartbeat, idle timeout and freshness

- The services queue a comment heartbeat every 15 s **behind** whatever the stream opened with (PLAN §3.4;
  `Subscriber.HEARTBEAT_PERIOD_SECONDS`). Every received line, event or comment, is **activity**.
- **Idle timeout: 45 s** (three heartbeats) with no activity: the loop cancels the connection and reconnects **with**
  its `Last-Event-ID`. A scheduled check every second compares the monotonic-ticker age of the last activity with the timeout.
- **Caught up**: after a snapshot is applied; or, on a resumed connection that opened with a replay, at the **first
  heartbeat**, because the service sends the heartbeat only after the replay's events (they sit in the subscriber's
  `initial` queue). So a resumed stream counts as caught up at the first heartbeat after the replay.
- **Fresh** (`Freshness.isFresh()`): connected, caught up since this connection opened, and activity within the
  last **30 s** (PLAN §7). Only a fresh stream advances its service's `*_sync_ts` (5b).
- **Link state**, for `*_link` (5b) and health: `offline` (no connection), `syncing` (connected, not caught up), `ok`
  (fresh), and `stale` (connected and caught up, but no activity for over 30 s; it will time out at 45 s).

### Reconnect, backoff and the per-address cap

- After a connection ends, the loop waits `Backoff.delay(attempt)` (5.0's class): **1 s doubling to 30 s**, ±20%
  jitter (so up to 36 s), `attempt` reset only once a connection has stayed caught up for 60 s (as hue's stream
  loop), never by a connection merely opening. The wait parks on the `Waiter`, so a test sees it.
- **The per-address cap.** Each service allows 8 event streams per remote address and 32 in all (PLAN §3.4). The
  adapter connects from `127.0.0.1`, an address other local clients (the step 8 admin app, CineLight or liminal if
  they run on the box) share. It uses at most one per service, and it never opens a second before the first has ended
  on its side. On the service's side a cancelled connection keeps its slot until a write to it fails: the first
  write after the close can still succeed into the socket buffer, so that takes up to two heartbeats, about 30 s.
  The backoff (1, 2, 4, 8, 16 s) bounds the slots one burst of reconnects can leave held to about five, under the
  cap of 8. A 503 `subscriber-limit` is handled as above (back off, `Retry-After`).

### Bounded memory

- One connection per service; a 1 MiB event cap; the JSON read constraints above.
- The mirror keeps **only decoded views**, never JSON trees: for each resource path, the few fields 5b reads. At most
  **1,000 kept views per service** (paths of the kinds in the table below; others aren't kept and don't count);
  beyond that, further paths are ignored and logged once per epoch.
- `Last-Event-ID`, the epoch and one `seq` per service. No event history: commands are reduced to the latest error
  candidate (5b).

### The mirror

`Mirror` (one per service) holds an immutable map from path to view, replaced copy-on-write under one lock per
mirror (with the checks above), and notifies one non-blocking listener (5b's projector) after each applied event,
outside the lock, with the service name. Readers get the
current immutable map without locking. Views (field names are the services' wire names):

| Path | View |
|---|---|
| Hue `rooms/<key>`, `zones/<key>` | `HueGroupView(online, gone, reportedOn, reportedBrightness, reportedActiveScene, desiredOn, desiredBrightness, desiredActiveScene, desiredLighting)` from `reported` and `desired.lighting` |
| Hue `bridge/home` | `HueHomeView(online)` |
| Sonos `rooms/<key>` | `SonosRoomView(online, gone, playback, reportedVolume, fixedVolume, reportedMembers, trackTitle, trackArtist, streamTitle, desiredVolume, desiredMembers)` from `reported`, `desired.volume.volume` and `desired.grouping.members` |
| Sonos `household/home` | `SonosHomeView(online)`, from `reported.online` alone; the service folds `apiDisabled` into it (a household whose speakers refuse the API is not a working one, so `sonos_online` shows `0`) |
| Anything else | not kept |

A missing or `null` field is `null` in the view ("unknown"); `gone` is `true` only when the service says so. A view
with `reported: null` (a resource registered before its first report) is all unknown.

### Services down at startup or mid-run

- **Down at startup:** the loop backs off and retries forever; health reports the stream `offline`; 5b pushes
  `<service>_link=offline` and nothing else for that service, and its `*_sync_ts` never advances, so the deck greys
  that service's keys once the last value Companion holds is 90 s old.
- **Down mid-run:** the connection ends (or the idle timeout fires), the loop backs off and reconnects with its
  `Last-Event-ID`. The mirror is **kept** while disconnected, so the deck keeps the last known values, greyed by the
  staleness feedback after 90 s, with `<service>_link=offline` at once. A restarted service has a new epoch, so the
  reconnect gets a snapshot.
- Neither service's state affects the other's stream, the adapter's health or its liveness.

### Health and liveness

- **Liveness** (`LivenessRegistry`): each stream loop records progress whenever it connects, receives activity, starts a
  backoff wait or finishes one; it is failing after **120 s** without progress. Its longest legitimate quiet spell is a
  45 s idle timeout followed by a join (up to 5 s) and a jittered backoff (up to 36 s), about 86 s; a join that keeps
  timing out records no progress on purpose (above). The watchdog halts a process failing for 60 s (PLAN §3.6).
- **The `devices` component** (always UP, details off by default): per service `{link, lastActivityAgeSeconds,
  epochChanges, protocolErrors, skippedEvents, pendingKeys, unresolved}` (`skippedEvents` counts events a handler
  gave up as unusable, STEP-13 section 3; the deck gives none up) (the last two are counts of configured keys a snapshot lacks,
  never their names), and from 5b `companion: {reachable, pending, missing, parked}` (`reachable` is `unknown` until Companion has answered or failed once, then `yes` or `no`). No URL, address, key name, key value or
  variable value.

### Configuration (PLAN §4)

`DeckProperties` binds the `deck` section, and the starter binds `home`. The section, as PLAN §4 now states it:

```yaml
deck:
  server-port: 8783              # bound to 127.0.0.1
  client-id: deck                # the buttons' X-Client-Id: picks the deck's own failures for deck_last_error
  companion-url: http://127.0.0.1:8000
  sonos-url: http://127.0.0.1:8781
  hue-url: http://127.0.0.1:8782
  resync-period: 60s             # every variable re-pushed from the cache
  sync-period: 15s               # *_sync_ts and deck_sync_ts pushed
  variables:                     # which resources this deck shows; keys must be pinned in their service (3.1)
    sonos-rooms: [lounge]
    hue-rooms: [lounge]
    hue-zones: []
    hue-scenes: []               # scene keys are <group key>_<scene key>, e.g. lounge_relax
```

**Startup fails** (with the property's name in the message) when:
- a URL isn't absolute `http` with a host, or has a user-info, path other than empty or `/`, query or fragment;
- `companion-url`'s host isn't exactly `127.0.0.1` (Companion's API has no auth and listens on `127.0.0.1` only,
  PLAN §3.5; `localhost` could resolve to `::1` and miss it). The message names the property, never the URL;
- `client-id` fails `ResourceKey.isValid` (`[a-z][a-z0-9_]{0,31}`): the services label any other `X-Client-Id`
  `invalid`, so `deck_last_error` would never match; it must also not be `deck_adapter`, the stream's own id;
- a key isn't a valid `ResourceKey`, or appears twice in one list;
- `resync-period` is under 10 s or over 10 min, or `sync-period` is under 5 s or over 30 s (the deck's staleness
  feedback is 90 s, so at least three ticks fit);
- the configuration would produce more than **256** variables.

**Startup never fails** because of a service: a key that no snapshot contains is counted in health's `unresolved`,
and its variables carry the "unknown" values (5b). It is logged at WARN once per epoch, but only once the service's
home resource (`bridge/home`, `household/home`) has reported `online` for **60 s**: a service that has just started
registers its rooms as discovery finds them, so earlier warnings would be noise (until then health counts the key in
`pendingKeys`). Keys the deck relies on should be pinned in their service (PLAN §3.1, SETUP), so a rename in the Hue or
Sonos app doesn't break a button; the adapter has **no key overrides of its own**, because a key is the service's to
fix.

Internal limits are constants with constructor parameters for tests, not configuration: connect 2 s, headers 5 s,
join 5 s, idle 45 s, unresolved-key grace 60 s, fresh 30 s, backoff 1–30 s and reset after 60 s, the 1 MiB event cap,
1,000 resources, 120 s liveness; 5b's push spacing 50 ms, push deadline 2 s, Companion backoff 1–30 s and error
display 10 s.

### Packaging and the image

- `spring-boot-maven-plugin`, `DeckAdapterApplication`, `application.yaml` with `server.address: 127.0.0.1`,
  `server.port: ${deck.server-port}` and `management.endpoints.web.exposure.include: health`.
- `image.yml`'s **build-only** matrix gains `deck-adapter` with `port: "8783"`. The Dockerfile's `HEALTHCHECK` and
  `docker/healthcheck.sh` already probe `127.0.0.1:$HEALTH_PORT`, which matches the loopback bind. The publish
  matrix, `compose.yaml` and `deploy.sh` gain the adapter together in 5d.

### 5a tests

- **Stream loop** (against `FakeEventServer`): headers sent (and no `Origin` or `Upgrade`); a snapshot opens the
  mirror; a `state` event updates one view; reconnect after the server closes sends the last `Last-Event-ID`; a replay
  then a heartbeat marks caught up only at the heartbeat; a resume answered with a snapshot replaces the mirror and
  drops a resource that left; a new epoch's snapshot after a restart; a duplicate `seq` is skipped; a `seq` gap is
  applied; each protocol error clears `Last-Event-ID` and the next request has none; a malformed payload and an
  oversized one each force a fresh snapshot; unknown event types and unknown fields are ignored; the idle timeout at
  45 s (and not at 44 s) reconnects with `Last-Event-ID`; a comment line resets the idle clock.
- **Backoff and answers**: the backoff sequence on the manual clock; reset after 60 s caught up and not before, and
  not by a connection that opens and then sends a bad payload (three bad payloads in a row back off 1, 2 and 4 s);
  `Retry-After` larger than the backoff wins and the result is capped at 30 s; 403 logs ERROR once across repeated
  attempts; connect refused, headers held past the (test-sized) headers timeout, and a reset mid-stream each back
  off; at most one connection open at any time (`openConnections()`, and `awaitClientGone` on the fake); a join that
  times out opens no new connection and records no progress; an event from an old generation, delivered after a
  reconnect (held at the fake), never reaches the mirror; the stream sends `X-Client-Id: deck_adapter`.
- **Freshness and link state**: `offline`, `syncing`, `ok`, `stale` transitions on the manual clock, including the
  30 s edge.
- **Decoder**: every field of each view from fixture envelopes in the services' real shapes (copied from their
  `EventCodec` output, with placeholder keys), `gone` views, `reported: null`, desired families present and absent,
  the 1,000-resource bound.
- **Compatibility with the real starter** (tagged `spring`): a test app with a `ServiceDescriptor` and a
  `ManualScheduler` bean, so the starter serves its real `StateStore` and `GET /v1/events`; the adapter's loop connects,
  applies the snapshot, follows two updates, receives a heartbeat when the test fires the scheduler, and resumes from
  its `Last-Event-ID` after the test closes the subscriber. This is the one test that proves the SSE framing (`id:`
  lines, comment heartbeats) matches what the platform writes; Pact can't check streams (PLAN §8).
- **Config**: every startup failure above, each with its message (and no URL in it); `::1` and `localhost` are
  refused for Companion; `client-id: deck_adapter` and a hyphenated id are refused; a valid example config loads.
- **Unresolved keys**: counted in `pendingKeys` until the home resource has been online for 60 s, then WARN once per
  epoch.
- **Health and liveness**: progress recorded on each transition; failing after 120 s without progress; the
  `devices` map has no URL or address.
- **ArchUnit** and the test rules.

**Done:** with both fakes running, the adapter keeps a correct mirror of each through restarts, resumes, idle
timeouts and protocol errors; it holds one connection per service at most; every gate is green, and the new
`deck-adapter` PIT shard passes.

## 5b: variables and the Companion push

### Decided in the build (5b)

What the 5b build had to decide (STEP-4's convention). The open questions took their stated defaults (optimistic keys,
keep and grey, refused presses not shown, all variables, `GET /v1/variables`).

- **Packages.** `deck` may use `platform-core`'s `time` package (the error window is a `Deadline` on the ticker,
  the feed's ticks run on the `Scheduler`); ArchUnit now says `deck` uses only the JDK, `events` and three parts of
  `platform-core`, and `companion` only the JDK, slf4j and two parts of `platform-core`.
- **The port takes a deadline.** `CompanionApi.set(name, value, Deadline)`: the pusher owns the 2 s budget; each request of
  the shutdown push gets that deadline cut to what is left of the shutdown budget (`Deadline.earlier`), and the HTTP
  layer only honours it. `RestCompanionApi` carries it as the request
  attribute `home.deck.deadline`; a request with none gets the factory's own default.
- **`PushResult` is `Ok(status)`, `Missing`, `Rejected(status)`, `Interrupted` or `Down(kind)`.** A 2xx is `Ok`, 404 `Missing`, any
  other 4xx `Rejected`; a 5xx, a 3xx (redirects are never followed) or a failed exchange is `Down`, whose `kind` is
  one word (`timeout`, `connect-refused`, `reset`, `too-large`, `status-500`, `io`, `error`), never a message, URL or
  value. `Interrupted` (the calling thread was interrupted, as on shutdown) is neither an answer nor a failure: the
  value stays pending, Companion is not marked down and nothing is logged.
- **`PushBook` holds every rule about what is sent next** (the pusher only adds the thread, the waiting and the
  shutdown push), so the rules are tested with no thread. A request that failed after it may have reached Companion
  makes what Companion holds unknown, so the value is sent again even if unchanged. Any answer at all, even a 404,
  shows Companion is back and puts everything back to pending.
- **Waiting.** Every wait is a `Deadline` on the ticker through the `Waiter`; the spacing is 50 ms start to start,
  the backoff 1 s doubling to 30 s with jitter, reset by any answer. The resync is `Scheduler.scheduleAtFixedRate`.
  A wall-clock step of an hour either way is tested for the spacing, the deadline, the backoff, the resync, the
  shutdown budget, the sync tick, the link tick and the error window.
- **The feed** (`VariableFeed`) pushes the links every second and the sync timestamps every `sync-period`; a stream
  that becomes fresh has its `*_sync_ts` pushed at once. `*_sync_ts` and nothing else is wall-clock time (a time of
  day); a value is never a duration.
- **`deck_last_error`.** The newest failure of the deck's own client across both services, shown for 10 s from when
  the feed first sees it, then cleared and never shown again. A failure whose `finishedAt` is more than 10 s old, or
  missing, is a replay after a reconnect and never shows. Text: `<key> <command>: <reason>`, the key the resource's
  last path segment, the reason the problem-type slug (`stale` for `dropped_stale`, `failed` when none), sanitised
  as a whole to 40 characters.
- **Health.** `DeckStatus` is not touched (another change owns the timing classes): `CompanionStatus` wraps it as
  the `@Primary` `DeviceStatusProvider` and adds `companion: {reachable, pending, missing, parked}`. `reachable` is
  three-valued: `unknown` until the first answer or failure (so health never claims contact that has not happened),
  then `yes` or `no`.
- **Lifecycle.** `VariableLifecycle` has phase `Integer.MAX_VALUE - 2`, so the streams stop first, then the feed
  stops ticking and the pusher sends its shutdown push. Starting is the pusher, then the feed's first offer.
- **Liveness.** The worker's check fails when the thread is gone though no shutdown was requested: an `Error`, any
  `RuntimeException` that escapes the loop (the worker logs its class name only, wakes a waiting shutdown and
  rethrows), or a stray interrupt, which stops every push for good and so must not look healthy. `finished` is set
  only when the loop ended because a shutdown was requested.
- **`GET /v1/variables`.** `{"variables":[{"name","status"}]}` sorted by name, `Cache-Control: no-store`; the status
  words are `ok`, `pending`, `missing`, `parked` and `unpushed`. It lists every name even when nothing has been sent.
- **Variable statuses are one snapshot.** `Pusher.statuses()` reads every name's status under one lock, and
  `GET /v1/variables` builds its list from it, so a resync landing halfway cannot tear the list.
- **Lifecycle edges.** `VariableLifecycle.start` shuts the pusher down and stays not running if the feed fails to
  start; `stop` still runs the pusher's shutdown push if the feed fails to stop. A `VariableFeed` that has been
  stopped ignores any tick or `mirrorChanged` that was already queued on its lock, so it can never schedule a new
  error timer after `stop`.
- **`deck_last_error` clear.** The text is cleared by a scheduled timer but judged by a ticker `Deadline`; the timer
  can fire up to a second late relative to the Deadline, and the one-second link tick catches it at the latest.
- **Wake-ups are proven.** `PusherWakeTest` runs the pusher on the platform's `BlockingWaiter`, which never polls
  and ignores deadlines, so a missing `signalAll` (offer, resync, shutdown, the worker's end) hangs the test
  instead of being hidden by `ParkingWaiter`'s polling.
- **The end-to-end tests do not wait out the ten seconds.** The adapter is driven by real timers there, so the
  clearing of `deck_last_error` (and the freeze of `*_sync_ts` while a service is down) is proven in
  `VariableFeedTest` on a manual ticker, and the end-to-end test proves only that the text shows and that another
  client's failure does not.
- **Freshness dependency.** The feed's link source calls `Freshness.link(Instant)` in exactly one place,
  `CompanionBeans.variableFeed`. PR #68 (`fix/monotonic-deadline-deck`) moves `Freshness` onto the ticker; when it
  merges that one lambda changes and a wiring test that steps the wall clock against the real link source joins
  `CompanionBeans`' tests.
- **ArchUnit.** `deck` may use the JDK, slf4j, `platform-core`'s `text` and `time` and `ResourceKey`, and only these
  parts of `events`: the mirror and its `Contents`, the Hue and Sonos views, `CommandOutcome`, `LinkState` and
  `ServiceName`.
- **Test seams.** `Pusher.running()` and `Pusher.rounds()` are package-private; a test settles by waiting for the
  worker to go round twice more, so "nothing more was sent" is asserted after the worker has had every chance.
  `FakeCompanion` (a port fake with gates) and `FakeCompanionServer` (JDK `HttpServer` on loopback) are the two
  Companion stand-ins; the composed-path test uses the real request factory against the second.

### Variable names

Every name is `[a-z0-9_]`, so it goes into the URL path unencoded (a name that doesn't match is a bug, and
`VariableNames` asserts it). `<key>` is a `ResourceKey` (at most 32 characters), so the longest name is
`sonos_room_<32>_favourite`, 53 characters (the longest before it was `hue_scene_<32>_active`, 49). `sonos_room_<32>_muted` is 49, so `_favourite`'s 53 characters stay the longest name.

| Variable | Per | Value |
|---|---|---|
| `hue_online`, `sonos_online` | service | `1` / `0`: `bridge/home` or `household/home` `online` |
| `hue_link`, `sonos_link` | service | `ok`, `syncing`, `stale` or `offline`: the adapter's own stream (5a) |
| `hue_sync_ts`, `sonos_sync_ts` | service | Unix seconds, pushed each `sync-period` only while that stream is fresh |
| `deck_sync_ts` | adapter | Unix seconds, pushed each `sync-period` whatever the streams' state |
| `deck_last_error` | adapter | Short text, or empty |
| `hue_room_<key>_on`, `hue_zone_<key>_on` | Hue room or zone | `1` / `0` |
| `hue_room_<key>_brightness`, `hue_zone_<key>_brightness` | Hue room or zone | `0`–`100`, or empty |
| `hue_scene_<key>_active` | Hue scene | `1` / `0` |
| `sonos_room_<key>_online` | Sonos room | `1` / `0` |
| `sonos_room_<key>_playing` | Sonos room | `1` / `0` |
| `sonos_room_<key>_grouped` | Sonos room | `1` / `0` |
| `sonos_room_<key>_muted` | Sonos room | `1` / `0`: the room's own speaker is muted |
| `sonos_room_<key>_volume` | Sonos room | `0`–`100`, or empty |
| `sonos_room_<key>_track` | Sonos room | Text, at most 40 characters, or empty |
| `sonos_room_<key>_favourite` | Sonos room | The key of the favourite the room is loaded with, or empty |

Each suffix set is fixed per kind and no suffix ends with `_<another suffix>`, so two different keys can never
produce the same name. Sonos rooms get a `room_` segment, as Hue's do (interpretation 5).

### Values

**Effective values.** Where a field belongs to a command family, the deck shows the **intent**: the family's value
in `desired` when present, else `reported` (the same rule the services' toggles use, PLAN §3.4). So a press lights
or darkens its key at once, and a failed command reverts it when the service recomputes `desired`. Fields with no
family (playback, track, online) are reported only.

| Variable | Rule |
|---|---|
| `hue_*_on` | `0` if the group is offline, gone or unknown; else `desired.lighting.on` if present, else `reported.on`; `null` is `0` |
| `hue_*_brightness` | empty if the group is offline, gone or its `on` is unknown; `0` if effective `on` is false; else `desired.lighting.brightness` if present, else `reported.brightness`, rounded half up to an integer; empty if both are null |
| `hue_scene_<key>_active` | `1` if some room or zone is online, effectively on, and its effective `activeScene` equals `<key>`; else `0`. The effective scene follows the **family**, not the field: if `desired.lighting` exists, its `activeScene` is used and an omitted one means **cleared** (the services drop a null field from the wire, and a manual brightness or colour change clears the scene in `desired`); only when there is no `desired.lighting` at all is `reported.activeScene` used. Test: `reported.activeScene = <key>` with a pending manual brightness change gives `0`. Scene keys are unique per bridge and each scene has one group, so no catalogue is needed (interpretation 2) |
| `sonos_room_*_online` | `1` if `online` and not `gone`, else `0` |
| `sonos_room_*_playing` | `1` if online and `playback` is `PLAYING` or `TRANSITIONING` (as `playpause` counts it, PLAN §3.3), else `0` |
| `sonos_room_*_grouped` | `0` if offline or gone; else `1` if the effective members (`desired.grouping.members` if present, else `reported.members`) number more than one |
| `sonos_room_*_muted` | `0` if offline or gone; else `1` if `desired.mute.muted` is true when present, else `reported.muted` is true; `null` is `0`. The `mute` family, like volume, shows the intent |
| `sonos_room_*_volume` | empty if offline, gone or `fixedVolume`; else `desired.volume.volume` if present, else `reported.volume`; empty if both are null |
| `sonos_room_*_favourite` | empty if offline or gone; else `reported.favourite` (reported only: no command family) when it is a valid key, else empty. One variable per room rather than a flag per favourite: it mirrors the state field, needs no new config list, and a favourite's key compares with `$(custom:sonos_room_<key>_favourite) == '<favourite>'` |
| `sonos_room_*_track` | empty if offline or gone; else `Artist – Title` (en dash) when both exist, the title alone, or `streamTitle`; else empty |
| `hue_online`, `sonos_online` | `1` if the home resource is `online`, else `0`; not pushed before the first snapshot |

A configured key that the mirror lacks is **unknown**: its `1`/`0` variables are `0` and its others empty.

**Formatting** (`Formats`): booleans `1`/`0`; integers in plain ASCII decimal; text goes through `platform-core`'s
`DeviceText.sanitize(text, 40)`, the same function the services use (PLAN §3.4): control characters and
bidirectional overrides removed, **every `$(` removed** (Companion would expand it inside a variable value), and the
result cut to 40 Unicode code points without splitting a surrogate pair. The services already did this; the adapter
repeats it as defence in depth, and its composed values (`deck_last_error`, `Artist – Title`) are sanitised as a
whole after composing. Reusing the function keeps one rule and no duplicate code. Bodies are UTF-8 (`▶ 12%`
round-trips, spike D1).

### Freshness variables

- Each `sync-period` (15 s) tick pushes `deck_sync_ts` (now, from the adapter's `Clock`) and, for each service whose
  stream is fresh, `<service>_sync_ts`. A stream that isn't fresh simply doesn't advance its value, so Companion's
  own clock greys its keys after 90 s (PLAN §7, spike D3); this works even if the adapter has died.
- **A stream that becomes fresh** (a snapshot applied, or the first heartbeat after a replay) gets its
  `<service>_sync_ts` pushed at once, not at the next tick. So a key greys only if no push lands within 90 s of the
  previous one: the last push before an outage can be up to 15 s old, and a resumed stream can take up to 15 s to
  see its first heartbeat, so **an outage of up to about 60 s never greys** the keys; a longer one does.
- `*_link` is pushed on every change of the link state, so a key can show "offline" in words at once, before the
  90 s greying.
- The full re-push every `resync-period` (60 s) re-sends every variable **from the cache**, so it proves only that
  the adapter is alive; it never advances a `*_sync_ts` (PLAN §7).

### `deck_last_error`

- Fed by `command` events whose `clientId` equals `deck.client-id` (the buttons' id, `deck`; never the stream's
  `deck_adapter`), whose `status` is `failed` or `dropped_stale`,
  and whose `finishedAt` is no more than 10 s before now. The last condition keeps a resumed stream's replay from
  showing an old failure. `superseded`, `merged`, `abandoned` and `succeeded` never show.
- The value is `<key> <command>: <reason>`, where `<key>` is the resource path's key (`lounge`), `<command>` the
  event's command name, and `<reason>` the problem `type`'s slug (`device-offline`), or `stale` for
  `dropped_stale`; sanitised and cut to 40 code points as above. For example `lounge playpause: device-offline`.
- It is cleared (empty) 10 s after the most recent error was shown; a newer error replaces the text and restarts the
  10 s.
- A command the service **rejects at enqueue** (404, 429, 503 offline, 400) never produces an event, so it never
  shows here; Companion's button gets the problem response directly and the room's `_online` already reads `0` for
  an offline device (open question 3).

### The pusher

`companion.Pusher` owns everything sent to Companion. It runs **one worker thread** (`deck-companion`) and sends one
request at a time.

- **Hand-off.** The projector runs on the mirror listener's call (5a), so it must not block: it computes the values
  and calls `Pusher.offer(map)`, which takes the pusher's short lock, updates `pending` and signals the worker; it
  never waits for a request.
- **Dedupe.** The projector recomputes the variables of the service whose mirror changed (all of them: at most 256,
  pure and cheap) and hands the pusher the new values. The pusher keeps three things per variable: `wanted` (the
  latest value the projector offered), `inFlight` (the value of a request now being sent, if any) and `confirmed`
  (the last value Companion answered 2xx for). An offer always updates `wanted`. A variable is pending when
  `wanted` differs from what Companion will hold once the current request ends: `inFlight` while one is in flight,
  else `confirmed`. When a request ends, the pusher records the outcome and **re-evaluates** that variable against
  `wanted`, so a value that changed back while the request was in flight is sent again. Example: Companion holds
  `0`, a push of `1` is in flight, a second press makes `wanted` `0` again; when the `1` succeeds, `0 != 1`, so `0`
  is sent next. Test: a held request with that reversal ends with Companion at `0`.
- **Coalescing.** `pending` is a map from name to the latest wanted value, so a burst of changes to one variable
  (a volume dragged in the Sonos app) sends only its latest value. Entries are sent in the order they first became
  pending.
- **Rate limit.** At least **50 ms** between the starts of two requests (at most 20 a second). Companion is local
  and cheap, but the limit keeps a resync of 256 variables (about 13 s) from crowding the CPU it shares with the
  deck's rendering.
- **Deadline.** Each request has one **overall 2 s deadline**, body included (PLAN §3.3), from `DeadlineExchange`.
- **Results** (`PushResults.of(status)` and the exchange's failure kinds):

  | Result | What the pusher does |
  |---|---|
  | Any 2xx | `confirmed[name] = value`; Companion marked reachable |
  | 404 | The variable doesn't exist in Companion: logged at WARN **once per variable** until it next succeeds ("create custom variable X in Companion, see `GET /v1/variables`"); the name goes into `missing` and is not retried until the next resync |
  | Any other 4xx | A problem with **this variable** (or its value), not with Companion: the name is **parked** (logged at WARN once per variable with the status, retried at the next resync), and the worker goes straight on with the next variable, so one bad variable can't stall the queue |
  | 5xx, refused, reset, timed out, or any other exchange failure | Companion is **down**: logged once at WARN until it is reachable again (then INFO once); the value stays pending; the worker backs off (1 s doubling to 30 s, jittered) before the next attempt |

- **Companion back.** On the first answer of any status (a 404 or another 4xx included) after being down, `confirmed` is cleared, so every variable is re-pushed:
  Companion may have restarted, and custom variables reset to their defaults unless set to persist (hardware check
  5).
- **Resync.** Every `resync-period`, `confirmed`, `missing` and `parked` are cleared, so every variable is pushed again
  from the projector's current values (PLAN §7).
- **Bounded.** `pending`, `confirmed`, `missing` and `parked` hold at most the configured variables (256).
- **No values in logs**, at any level: only names, statuses and counts. At DEBUG the worker logs each push as
  `pushed <name> <status>` (names only), which is what hardware check 9 counts.

### The HTTP call

`CompanionApi` is a Spring-free port in `companion` with one method, `PushResult set(String name, String value, Deadline deadline)`.
Its implementation, `config.RestCompanionApi`, uses a Spring `RestClient` so PLAN §8's `MockRestServiceServer`
contract test applies, built on `config.DeadlineRequestFactory`: a `ClientHttpRequestFactory` whose requests run
through `DeadlineExchange` (one attempt, one overall deadline, a capped body of 4 KiB) on a JDK `HttpClient` pinned to
HTTP/1.1. So the contract test checks the request (it swaps the factory for the mock server), and the deadline is
tested against a stalling JDK `HttpServer` (interpretation 8).

- **Failures become exceptions in the factory.** `DeadlineRequestFactory`'s request maps the sealed `Exchange`:
  `Answered` becomes a `ClientHttpResponse` (status, headers, the capped body); `TooLarge`, `Failed` and `TimedOut`
  become an `IOException` (`HttpTimeoutException` for a timeout) naming the failure kind, never the URL. `RestClient`
  wraps an `IOException` in a `ResourceAccessException`. An `InterruptedException` from `DeadlineExchange.send`
  re-sets the thread's interrupt flag and is thrown as `InterruptedIOException`.
- **Statuses are handled explicitly.** `RestCompanionApi` uses `exchange` (or `onStatus` with a handler that never
  throws), not `RestClient`'s default status handler, and passes the status to `PushResults.of(status)`. It catches
  `ResourceAccessException` and returns `PushResult.down(kind)`. If the thread's interrupt flag is set afterwards,
  the pusher's worker stops (shutdown); nothing swallows it.

The request: `POST <companion-url>/api/custom-variable/<name>/value`, `Content-Type: application/json`,
the value as a JSON string body encoded with Jackson (always a string, so an empty value is `""` and spaces are kept), no
`Origin`, no auth (PLAN §1). **Decision change, 2026-12-11:** the original body was `text/plain`, but Companion 5.1.3
(`companion/lib/Service/HttpApi.ts`, `#customVariableSetValue`, lines ~568-595) trims a non-JSON body and answers 400 to
an empty one, so a variable could never be cleared; a JSON string body is used as-is. Verified on the box: empty
`text/plain` gave 400, `application/json` with `""` gave 200.

### `GET /v1/variables`

`api.VariablesController` serves `deck.VariableList` as JSON:
`{"variables":[{"name":"hue_online","status":"ok|pending|missing|parked|unpushed"}, …]}`, sorted by name, with every
name the configuration produces (whether or not a value is known), and `Cache-Control: no-store`. It never contains a
value. With the services and
Companion down it still lists every name, so the owner can create the variables before anything else runs
(SETUP): `curl -s http://127.0.0.1:8783/v1/variables | jq -r '.variables[].name'`. It is the platform's ordinary
filter chain (Host check, no `Origin`), on loopback.

### Shutdown

Order (`SmartLifecycle` phases): stop both stream loops; then the pusher sends, within one **2 s** budget, best
effort, `hue_link=offline` and `sonos_link=offline`, ahead of anything pending; then the worker stops. The `*_sync_ts`
values simply stop advancing.

It pushes **only `*_link`**, not `*_online=0` as PLAN §7 had it (changed there): `*_online` is a fact about the
bridge and the household, which are still online and whose buttons still work while the adapter is stopped, so a key
reading "offline" would be wrong. `*_link` is the adapter's own view, and "offline" is true of it.

### 5b tests

- **Names**: every name for a sample layout, the 49-character maximum, no collisions across kinds (a seeded random
  search over keys), the 256 limit.
- **Projector**: every row of the two tables above, including desired-before-reported for each family, a desired
  family that lacks the field, gone, offline, unknown, fixed volume, `TRANSITIONING`, a scene active in an off room,
  rounding of 40.5 and 40.49.
- **Formats**: control characters, every `$(` (also one formed by removing another), the 40-code-point cut, a
  surrogate pair at the boundary, the en dash, a composed `deck_last_error` sanitised as a whole.
- **`deck_last_error`**: own and other clients; `failed`, `dropped_stale` and the statuses that never show; an old
  `finishedAt` from a replay; the 10 s clear on the manual clock; a newer error restarting it.
- **Pusher** (against `FakeCompanion`, manual time): dedupe; coalescing of three values to one request; the 50 ms
  spacing; 404 logged once across a resync and again after a success then a 404; Companion down logged once, values
  kept, backoff sequence, full re-push on return; a 400 parks only that variable and the next one is sent at once;
  resync clears `confirmed`, `missing` and `parked`; the sync tick advances only fresh services; a stream becoming
  fresh pushes its `*_sync_ts` at once; `offer` never blocks while a request is held at the fake; the shutdown push
  (`*_link` only) order and budget.
- **`RestCompanionApi` contract** (tagged `spring`, `MockRestServiceServer`): method, path, `Content-Type`, the body
  bytes for an ASCII, a non-ASCII and an empty value, no `Origin`; 200, 404 and 500 map to their results.
- **The composed path** (tagged `spring`): the real `RestCompanionApi` on the real `DeadlineRequestFactory` against a
  local JDK `HttpServer` (a test-sized deadline): 200 is ok; 404 missing; 400 parked; 500 down; a body that trickles
  past the deadline is down (the result, never a measured duration); a refused port (a server started then stopped)
  is down; a reset and an over-cap response are down; no `Upgrade` header is sent; an interrupted caller keeps its
  interrupt flag.
- **`GET /v1/variables`** (tagged `spring`): names and statuses, no value anywhere in the response,
  `Cache-Control: no-store`; an `Origin` header gets 403.
- **Log capture**: no value, track or stream title in any log line, at every level.
- **End to end** (tagged `spring`): two `FakeEventServer`s and a JDK `HttpServer` Companion; a state change on the fake
  Hue reaches the Companion fake as one POST; the deck's own failed command shows and clears; stopping the fake Sonos
  turns `sonos_link` to `offline` and freezes `sonos_sync_ts`.

**Done:** against fakes, every configured variable reaches Companion with the right value and only when it changes;
a missing variable or a stopped Companion degrades as above; every gate is green.

## 5c: pacts and provider verification

### Decided in the build (5c)

**5c.1 (bodyless buttons) is done.** `HueButtonBodylessTest` and `SonosButtonBodylessTest` send each of the four
shapes to every button endpoint of the controllers (hue: room and zone `on`, `off`, `toggle`, scene `recall`,
`all-off`; sonos: `play`, `pause`, `playpause`, `next`, `previous`, `volume/up`, `volume/down`, `mute`, `unmute`, `mute/toggle`, `group/toggle`,
`ungroup`) and all get 202 with a command id; no shape is refused. `group/toggle` needs a default coordinator, so the
sonos test sets `sonos.default-coordinator`.

**5c.2 (pacts and provider verification) is built in #94.** What it decided:

- **The spike passed with no pin, suppression or analysis ignore.** Pact 4.7.7 runs on Boot 4.1's managed
  kotlin-stdlib and Jackson 3 (Pact uses its own JSON, so there is no clash); V4 message and HTTP interactions live in
  one consumer class and one file; `@PactFolder("${pact.rootDir}")` expands; a `@State` TEARDOWN is called.
  The root pom manages guava (`guava.version`, 33.7.2-jre) because Pact's plugin driver pulls a vulnerable one
  (GHSA-xxph-c9ww-hj94), so no pom depends on declaration order. OWASP Dependency-Check could not run locally (NVD
  refuses a keyless run), so CI's `security-scan.yml` is the check.
- **One HTTP interaction per provider, reversing "no HTTP pact".** `GET /v1/events` with `Accept: text/event-stream`
  and `X-Client-Id: deck_adapter`, from an address that already holds eight event streams (provider state; its
  TEARDOWN gives the slots back and an `@AfterEach` fails if any stay held). The response matches only status 503 and
  `Retry-After` (`\d{1,6}`), which is what makes the adapter's session end as refused and wait. No frame-level pact is
  needed: `SseSession` writes `id:` plus `data:` with no event name and `SseParser` ignores names, and the 200 stream
  open stays with `StreamCompatibilityTest`.
- **Counts.** hue-service: 10 messages (snapshot; pending lighting, pending scene recall with a literal
  `desired.lighting.activeScene`, pending brightness with none (a manual change clears the scene; the provider test
  asserts the absence, since Pact cannot); zone gone; failed, succeeded and dropped-stale commands; bridge offline;
  catalogue-change occurrence) and the refusal. sonos-service: 11 messages (snapshot; pending volume and grouping; a
  muted room with a pending unmute; a stream title with no track; a room loaded with a favourite; room gone; failed,
  succeeded and dropped-stale commands; household offline; occurrence) and the refusal. `ts`, `id` and `pendingCommandId` are left out of every body, `seq` is any non-negative integer.
- **Writing.** The refusal test (a `@Nested` class holding Pact's extension) is the only test that writes a file, so
  the bytes do not depend on test order; the message tests decode the same built pact with the real `EnvelopeDecoder`.
  `pact_do_not_track=true` is set in the root surefire configuration.
- **Providers** get every message from the production path: `EventProbe.firstMatching` (platform-core test code)
  subscribes to the service's `StateStore`, runs the trigger, waits (bounded, never a sleep) for the first delivered
  event of the right type, resource, command and data, and the service's own `EventCodec` writes it. A pending state
  is held (hue: a gate on the stub executor; sonos: a gate on the speaker call) because a subscriber's queue merges a
  resource's state events, and every test starts and ends with nothing in flight. hue's failed and dropped-stale
  commands use switches in `StubBeans`; sonos fails a `TRANSPORT_INFO` call through `FakeSonos.failNext` and gets its
  dropped-stale command through the real ledger (`recordApplied` of a newer command).
- **Stream framing** is checked against each service's own stream (`EventStreamFramingTest`): `text/event-stream`, and
  an `id:` line that matches `SseFraming.EVENT_ID` and equals the envelope's `epoch-seq`. `EventIdPatternTest` in
  deck-adapter ties that one pattern to the reader's.
- **`TestRules.pactTestsAreTagged()`** (ArchUnit, with a bite test) requires `@Tag("pact")` on every class that uses
  `@PactTestFor`, `@Provider` or `@PactVerifyProvider` (directly, in `@Tags`, by meta-annotation or inherited). It is
  not in `TestRules.all()`, which would need `allowEmptyShould`; deck-adapter, hue-service and sonos-service, the
  modules that have Pact tests, add it as a rule of their own, and each checks the names against the real annotations.

### First: the compatibility spike

5c's first commit proves the tools before any pact is written. It resolves Pact 4.7.7's `junit5` consumer and the
`spring7` provider artifact (already managed in the root pom) into deck-adapter and both services, proves on one
throwaway consumer test and one provider test that they run on Boot 4.1 and Jackson 3 (`tools.jackson`) with V4
messages, and runs OWASP Dependency-Check over the new dependency tree at the existing threshold (fails at CVSS 7).

**Stop rule:** if any of that fails (an incompatible artifact, a Jackson 2 clash Pact can't work around, a CVE at 7
or above), Sonnet stops and reports, and Opus brings it to the owner. No suppression, exclusion or version pin is
added to get past it.

### Pacticipants and files

| Consumer | Provider | Interactions | File |
|---|---|---|---|
| `deck-adapter` | `hue-service` | V4 asynchronous messages: the event envelopes the adapter reads | `pacts/deck-adapter-hue-service.json` |
| `deck-adapter` | `sonos-service` | V4 asynchronous messages | `pacts/deck-adapter-sonos-service.json` |

There is **one HTTP interaction per provider** (the refused open of `GET /v1/events`, see "Decided in the build"),
and no stand-in consumer for the deck's buttons: those requests are covered by the services' own bodyless-request
tests (below) and hardware checks 1 and 2 (coordinator, 2026-12-07; interpretation 9; the refusal interaction reverses
the earlier "no HTTP pact", 2026-12-10).

### Consumer: event messages (`deck-adapter`)

**One consumer test class per pact file** (`HueEventsPactTest`, `SonosEventsPactTest`), so each file is written by
one class in one go and `pact.writer.overwrite=true` can't drop another class's interactions. Every test in them is
tagged `pact`.

Each message's content is one envelope, written with `PactDslJsonBody` (or the V4 lambda DSL), with **type matchers
on exactly the fields the decoder reads** and nothing else, so the providers stay free to add fields. Each
consumer test feeds the message's content through the real `EnvelopeDecoder` into a `Mirror` and asserts the view.

| Provider | Message (description) | Provider state |
|---|---|---|
| hue | a snapshot with a lit room, a zone with an active scene, and the bridge | `room lounge is on at 40%, zone guest_room shows scene guest_room_relax, the bridge is online` |
| hue | a state event for a room with a pending lighting change | `room lounge is off with an on command queued` |
| hue | a state event for a zone that has gone | `zone guest_room has left the bridge` |
| hue | a failed command event from the deck | `a toggle from client deck failed with device-offline` |
| sonos | a snapshot with a playing grouped room and the household | `room lounge plays a track in a group with bed1, the household is online` |
| sonos | a state event for a room with pending volume and grouping | `room lounge has a volume and a group command queued` |
| sonos | a state event for a muted room with a pending unmute | `room lounge is muted and can be unmuted` |
| sonos | a state event for a room that plays a stream and has no track | `room lounge plays a stream started through the service` |
| sonos | a state event for a room that is loaded with a favourite | `room lounge is loaded with a favourite that its speaker reports with other flags` |
| sonos | a failed command event from the deck | `a playpause from client deck failed with device-offline` |
| hue | a succeeded command event from the deck | `a toggle from client deck succeeded` |
| hue | a state event for the bridge going offline | `the bridge is unreachable` |
| sonos | a state event for a room that has gone | `room bed1 has left the household` |
| sonos | a succeeded command event from the deck | `a playpause from client deck succeeded` |
| sonos | a state event for the household going offline | `the household's speakers are unreachable` |

The last five rows come from the H5 design review (`docs/H5-REVIEW.md` D7): the deck must read a gone room, a
success and the status resource going offline from each service, not only from one.

`epoch` and the times use regex matchers with **fixed examples**; `seq` an integer matcher with a fixed example.

### Providers

- **hue-service** and **sonos-service** each gain one provider test class, tagged `spring` and `pact`, with
  `@Provider("hue-service")` (or `sonos-service`), **`@Consumer("deck-adapter")`** so it verifies only that
  consumer's file, and **no** `@IgnoreNoPactsToVerify`, so a missing pact fails the build (PLAN §8).
- **Where the pacts are.** Each service's surefire configuration sets the system property `pact.rootDir` to
  `${maven.multiModuleProjectDirectory}/pacts`, and the provider test reads it with `@PactFolder("${pact.rootDir}")`
  (Pact JVM expands system properties in its loader annotations). If that expansion doesn't work on this version,
  the spike finds out and Sonnet records the route taken (for example a `PactLoader` reading the property) under
  "Decided in the build (5c)"; a relative `../pacts` is not used, because it depends on the working directory.
- **Messages** verify through `MessageTestTarget`. Each `@PactVerifyProvider` method builds the event the way the
  service does: the service's own state records and projection, fed as its existing state tests feed them (hue's
  test bridge cache, sonos's `FakeSonos`), its `StateStore`, a `RecordingSubscriber` to take the event, and the
  service's `EventCodec`; never a hand-written JSON string, which would verify nothing. Where a projection class
  isn't reachable from the test's package, Sonnet records the route taken under "Decided in the build (5c)".
- Each `@State` registers the placeholder resources with the right availability.

### Determinism and the stale check

- **Same bytes every run.** Every matcher has a fixed example (no generated dates, UUIDs or random values), and
  `pact.writer.overwrite=true`. Sonnet checks that two runs in different test orders
  (`-Dsurefire.runOrder=reversealphabetical`) write byte-identical files **with the expected number of interactions
  in each** (4 for hue, 3 for sonos), and records the result under "Decided in the build (5c)".
- `pact.rootDir` is `${maven.multiModuleProjectDirectory}/pacts`, set in deck-adapter's surefire configuration too.
- **CI** (`ci.yml`, build job): before `./mvnw verify`, a step deletes the committed `pacts/*.json` from the
  checkout; the build writes them again (deck-adapter is ahead of the services in `<modules>`, so one clean build
  writes the pacts and then verifies them); after it, a step "Pacts are current" fails if
  `git status --porcelain -- pacts/` prints anything, naming the files and saying to commit them (PLAN §8). Deleting
  first is what catches an **orphaned** file (a pact no consumer test writes any more): it shows as deleted.
- **Dependabot.** A Pact version bump changes the files' `metadata`, so its PR fails the stale check until someone
  regenerates and commits the pacts. That is intended: auto-merge stops, and DEVELOPMENT.md says how
  (`./mvnw -pl deck-adapter -am test -Dgroups=pact`, then commit `pacts/`). That command finds the consumer tests
  only because every one of them is tagged `pact`; a test rule in deck-adapter checks the two classes carry the tag.

### Bodyless requests in the services

The hardware check (5d, check 1) finds out what Generic HTTP really sends. So that the answer can't surprise the
deck, 5c adds a `spring`-tagged test in each service, against the real starter and controllers, over every endpoint
the deck's buttons use that exists on `main`, sending each of: no body and no `Content-Type`; an empty body with
`application/json`; an empty body with `text/plain` (passes because of 5.1); `{}` with `application/json`. All must
get 202. The endpoints:

- hue: `POST /v1/rooms/lounge/toggle`, `/v1/zones/guest_room/toggle`, `/v1/scenes/guest_room_relax/recall`,
  `/v1/bridge/home/all-off`, `/v1/rooms/lounge/on`, `/v1/rooms/lounge/off`;
- sonos: `POST /v1/rooms/lounge/playpause`, `/volume/up`, `/volume/down`, `/next`, `/previous`, and
  `/group/toggle` if 4d (#44) has merged by then; if not, #44 adds that endpoint to the same test when it rebases.

5c doesn't wait for #44.

### 5c done

Both services verify every interaction of the `deck-adapter` pacts from the committed files; deleting a pact file
fails the provider build; the stale check fails a PR whose consumer tests change a pact without committing it, and
one that leaves an orphaned pact; every button endpoint accepts every bodyless shape; every gate is green.

## 5d: operations, the first deploy and the hardware checks

> **Order changed (owner, 2026-12-10, for hardware testing on 2026-12-11):** the code side of 5d (publish matrix,
> `compose.yaml`, `deploy.sh` including the added-module rollback, `config.example.yaml`, `docs/SETUP.md`) landed
> ahead of 5c, together with 4e's, in one operations PR; `docs/FIRST-DEPLOY.md` is the runbook. The hardware checks
> below stay with the owner. The rollback drill (check 10) runs on the first deploy that adds the adapter, before
> its image has ever run, because re-running a tag changes no image.

Not before the owner is back (Thursday 2026-12-10, evening), and after step 4e has put sonos-service into compose
and `deploy.sh`. Everything that needs `sudo` is the owner's; Claude runs read-only checks over Tailscale SSH.

- **Publish.** `image.yml`'s publish matrix gains `deck-adapter` (port `8783`), so the adapter's image is published and
  attested **from 5d's merge onward** (on `main` pushes and `v*` tags), the same rule as hue in 3d and Sonos in 4e:
  publish, compose and `deploy.sh` change together.
- **`compose.yaml`**: a `deck-adapter` entry with `<<: *service` (host network, hardening, the shared config bind,
  the healthcheck), no secret, the `…:set-by-deploy-sh` fallback image, and **no `depends_on`** (PLAN §9 changed).
  The adapter copes with either service being down at any time (5a), and health is process-only, so start-up
  ordering buys nothing; with `service_healthy`, a service that failed to start would also keep the adapter, and the
  other service's feedback, down.
- **The whole release stays one unit.** `deploy.sh`'s `wait_healthy` still covers every module, so a bad deck
  configuration (a failed startup check) fails the release and rolls hue and sonos back with it. That is kept on
  purpose: a release is one version of all three, rollback restores a known-good set, and per-module health would
  mean partly deployed releases that `release.json` can't describe. AGENTS.md records it.
- **`scripts/deploy.sh`: rollback across an added module** (a must-fix, and step 4e needs the same fix). Today the
  rollback rewrites the compose override only from `release.json`'s `current.images`. A module that is new in this
  release has no previous image, so its service falls back to the `…:set-by-deploy-sh` tag, `compose up -d` fails to
  pull it, and the rollback fails with hue (and sonos) down. The fix:
  - the rollback computes the modules **with** a previous image and the modules **without** one;
  - it stops and removes the containers of the modules without one (`docker compose rm -sf <module>`) before
    `compose up -d`, and brings up only the modules with one (`compose up -d <modules…>`);
  - it waits (`wait_healthy`) only on the restored modules, and its message names the modules it removed;
  - a first release with no `release.json` keeps today's behaviour (stop everything, fail loudly).
  `scripts/test/deploy.test.sh` gains a case: a release adding a module fails health, the rollback removes that
  module's container, restores the others from `release.json` and reports success of the rollback. Whichever of 4e
  and 5d lands first carries the fix; the other only adds its module.
- **`scripts/deploy.sh`**: `HC_MODULES` default gains `deck-adapter`, `port_for` gains `deck-adapter) echo 8783`; its
  liveness probe already uses `127.0.0.1`. `scripts/test/deploy.test.sh` covers the new module.
- **`config.example.yaml`**: the `deck` section as in 5a, with placeholders.
- **`docs/SETUP.md`** additions:
  - the `deck` section of `config.yaml`, and pinning every key the deck uses in its service (`hue.pins`,
    `sonos.pins`, from `GET /v1/catalogue`), so an app rename doesn't break a button;
  - that compose mounts the **whole** `config.yaml` into every container, the adapter included (it reads only `home`
    and `deck`); the file holds no secret (the Hue key is a separate secret file);
  - creating the custom variables in Companion from `GET /v1/variables` (or importing the private export, step 6);
    a variable created later is picked up at the next resync, within 60 s;
  - a Generic HTTP button: URL `http://127.0.0.1:<port>/v1/…`, method `POST`, no body, the header
    `{"X-Client-Id":"deck"}` (needed for `deck_last_error`), and the shape check 1 confirmed;
  - the staleness feedback `$(internal:time_unix) - $(custom:hue_sync_ts) > 90` (spike D3);
  - checking it works: `curl -s http://127.0.0.1:8000/api/custom-variable/deck_sync_ts/value` advances every 15 s;
  - 8783 needs no ufw rule (loopback).
- **First deploy**, then the hardware checks.

### Hardware checks (step 5)

One session the owner schedules; lights and music will change briefly. Results go into PLAN §7 in public-safe
terms (behaviour, timings, header names; no names, ids or serials). A result that contradicts the plan becomes a PLAN
change and a follow-up PR, never a silent code change.

1. **What Generic HTTP sends** (PLAN step 5). The owner points a test button at `nc -l 127.0.0.1 9099` and presses
   it: record the request line, `Host`, `Content-Type` (if any), `Content-Length` or `Transfer-Encoding`, `Origin`
   (expected: none), `User-Agent`, and whether the configured `X-Client-Id` header is sent. Then point it at the real
   service and confirm 202, and that the service's request log shows `client=deck` (the adapter's own streams show
   `client=deck_adapter`). The `Host` must pass the Host check: `127.0.0.1:<port>` (an IP literal) does; a name would
   need `home.allowed-hosts`. If Generic HTTP sends a chunked empty body, 5.1 doesn't cover it: that becomes a
   follow-up.
2. **The same press on every button endpoint** the layout uses returns 202 (the list in 5c's bodyless tests, which
   includes `mute`, `unmute` and `mute/toggle`).
3. **Companion's variable names**: the longest name (53 characters since `sonos_room_<key>_favourite`; re-check it) and names with digits and `_` can be created,
   set through the API and read in a `$(custom:…)` expression.
4. **End-to-end latency**: from a press to the key's feedback changing (press → service → event → adapter →
   Companion), with the deck's optimistic value and with a reported-only one (a change made in the Hue app).
5. **Companion restart**: are custom variable values kept or reset to their defaults? The adapter must restore them
   within one resync period either way.
6. **Companion stopped and started**: the adapter logs once, keeps going, and re-pushes everything on return.
7. **A service restarted** (`docker compose restart hue-service`): `hue_link` goes `offline` then `syncing` then `ok`,
   the new epoch's snapshot is applied, and `hue_sync_ts` is pushed as soon as it is fresh again. The keys must not
   grey for an outage under about 60 s (5b's bound), and do grey for a longer one.
8. **The adapter stopped**: every key greys within about 95 s (`deck_sync_ts` and both `*_sync_ts` stop), the
   buttons still work, and `*_link` reads `offline` while `*_online` keeps reading `1` (the shutdown push sends only
   `*_link`, 5b).
9. **A burst**: five volume-up presses in a second; the volume variable ends on the reported value. Measured through
   the adapter's DEBUG push log (`pushed <name> <status>`, names only): one push per distinct value, none repeated.
10. **A failed adapter deploy and its rollback**: deploy a release whose `deck` section fails a startup check (on a
    scratch tag, with the owner), and watch `deploy.sh` roll back. On the first release that adds the adapter, the
    rollback must remove the adapter's container and restore hue and sonos healthy; on a later one, restore all three.
11. **A variable created late**: with one configured variable not created in Companion, the adapter logs one 404
    for it and keeps pushing the rest; after the owner creates it, it gets its value within one resync period (60 s),
    and `GET /v1/variables` shows it `ok`.
12. **The template imports** (STEP-6 6b): `companion/home-control.companionconfig` imports on Companion 5.1.3 (connections
    and custom variables only, **Import, Preserving unselected components**) and creates the two Generic HTTP
    connections and every variable of `companion/variables.txt`. It was built from Companion's source, never exported
    from a running Companion, so this is its first test.
13. **Mute** (2026-12-11; with PLAN's step 4 list): `SetMute` on a fixed line-out player (which fault comes
    back; it maps through `UpnpFaults` today); whether `SetVolume` or a volume change in the Sonos app unmutes (if so,
    API.md says a volume change may unmute); whether a stereo pair or home-theatre Master mute covers the whole set;
    that a grouped member's mute NOTIFY arrives on its own RenderingControl subscription; and that the deck's mute
    key lights and clears with the speaker's own state.
14. **The owner confirms or changes the layout** proposed in `companion/README.md`; the real buttons are then made in
    the UI and exported to the private backup, never to the repository.

## What step 6 needs from step 5, and what step 5 needs from step 6

- **Step 5 gives step 6**: the variable names and values above (the Companion layout builds on them),
  `GET /v1/variables` for the real list on the box, `deck.VariableList` (public, Spring-free) for a placeholder list
  with a drift test, and the button request shape from hardware check 1.
- **Step 5 needs nothing from step 6 to be built or deployed**: the owner creates the variables from
  `GET /v1/variables` by hand for the first deploy.
- **Step 6 owns `companion/`**: the placeholder export template (PLAN §11 O17) with placeholder keys only, the
  variable list generated from `config.example.yaml`, and its README. The real export holds the real keys **and the
  Stream Deck's serial** (Companion's surface config), so it stays in the private backup (PLAN §9) and never enters
  the repo; the template has no surfaces section.

## Gates and delivery

- **Every gate as it stands**: Checkstyle with its metrics limits; SpotBugs with FindSecBugs; ArchUnit; JaCoCo per
  class (95% lines, 90% branches), 90% of changed lines; PIT at the parent's threshold; Sonar's quality gate on new
  code (duplication included, hence 5.0); OWASP, CodeQL and the linters. No threshold, exclusion or suppression
  changes without the owner. None is planned: `api` and `config` fall under PIT's existing exclusions, and JaCoCo's
  95/90 still applies to them through the tests tagged `spring`.
- **PIT shard**: one new matrix entry, `deck-adapter` (`module: deck-adapter`, no `extra`), added in 5a with the module,
  and the shard list and table under DEVELOPMENT.md's "PIT shards" heading updated. deck-adapter's pom overrides the
  `pit` profile as the services' do: `targetTests` `org.gregochr.home.deck.*` and `-Dhome.test.patience=3`. 5.0's moved
  classes join the `platform-core` shard. Each PR records the shard's CI time; nearing 35 minutes, it is split (`events`
  alone).
- **CI** changes: the PIT shard (5a), the image build-only entry (5a), deleting `pacts/*.json` before the build and the
  "Pacts are current" step after it (5c), the publish entry (5d). `openapi-diff` doesn't apply: the adapter publishes no
  API for other clients and commits no `openapi.json`.
- **Each PR** is built by Sonnet in a worktree, from this file and the PLAN sections it names, with a `changelog.d/`
  entry, the stability loops (5a's stream tests, 5b's pusher and end-to-end tests), then one gated
  `./mvnw clean verify`. Before the PR opens, Opus reviews the diff read-only, greps it for Mockito `any(`/`anyX(` and
  `lenient(`, for `catch (InterruptedException` without a rethrow or `interrupt()`, and for a logged value, and checks
  that no rule sits in `api` or `config`. Then CI, Codex 👍 on the exact head commit, and a squash-merge.

## Interpretation choices

Where PLAN was ambiguous, wrong or silent. Each is folded into PLAN (or AGENTS.md) in this PR.

1. **The adapter exposes health and `GET /v1/variables`**, both on loopback, and nothing else (PLAN §7's
   `--print-variables` needed standard output, which ArchUnit bans; an endpoint also works with the services down).
   Kept by the coordinator after review; CLAUDE.md's scope line and PLAN §3.5 now say so; the owner confirms
   (open question 5).
2. **No catalogue read.** PLAN §7 had the adapter map each scene to its group through `GET /v1/catalogue`. Scene keys
   are unique per bridge and a scene has one group, so "some group's `activeScene` equals the key" is the same test
   without a REST call, a retry loop or `catalogue-changed` handling. The cost: a mistyped scene key isn't detected
   (room and zone keys are, from the snapshot); SETUP says to copy keys from the catalogue.
3. **The deck shows intent**: a family's `desired` value before `reported`, for Hue on and brightness, the active
   scene, Sonos volume and grouping (open question 1).
4. **Freshness ticks every 15 s** (`sync-period`), not on the 60 s resync: PLAN §7 pushed `deck_sync_ts` on each
   resync, which leaves only 30 s of margin under the 90 s greying.
5. **Sonos names get a `room_` segment** (`sonos_room_<key>_playing`), as Hue's `hue_room_`/`hue_zone_`, so a later
   Sonos kind can't collide; and `sonos_online`, `hue_link`, `sonos_link` and `hue_*_brightness` are added. Nothing
   is deployed yet, so renaming costs nothing now.
6. **`deck_last_error`** shows `failed` and `dropped_stale` (a press that never ran) for the buttons' client id, and
   only outcomes finished within the last 10 s, so a replay can't show an old error. The adapter's streams use their
   own fixed id, `deck_adapter`, so logs tell them from the buttons' `deck`.
7. **Caught up after a replay** is the first heartbeat, which the service queues behind the replay; there is no
   other end-of-replay signal in the stream.
8. **The Companion push uses `RestClient` over a `DeadlineExchange`-backed request factory**, so both rules hold:
   one overall deadline per push (PLAN §3.3), which `RestClient`'s own factories can't give, and the
   `MockRestServiceServer` contract test (PLAN §8, CLAUDE.md).
9. **No pact for the buttons.** v1 of this plan added a `deck-buttons` consumer standing for Companion; the
   coordinator dropped it in review: a consumer that isn't the real caller documents a guess. What the buttons rely
   on is pinned instead by the services' bodyless-request tests (5c), 5.1's empty-body fix, and hardware checks 1
   and 2.
10. **Configuration**: `resync-seconds` becomes `resync-period` (a duration, like `favourites-refresh`); `client-id`
    and `sync-period` are added; the URLs default to `127.0.0.1` literals (a Host that is an IP literal always passes
    the services' Host check, and Companion listens on `127.0.0.1` only, so `localhost` resolving to `::1` would
    miss it); the Companion URL must be exactly `127.0.0.1`; `client-id` is a `ResourceKey`, because the services
    label any other `X-Client-Id` `invalid`.
11. **No gap detection on `seq`**: gaps are normal because each subscriber's queue keeps only the latest `state`
    event per resource.
12. **Both JDK HTTP clients are HTTP/1.1**, so neither sends `Upgrade: h2c` on plain http.
13. **deck-adapter sits before the services in `<modules>`**, so one clean build writes the pacts, then verifies them.
14. **An empty body is no body** (5.1), whatever its `Content-Type`: PLAN §3.1 promised bodyless `POST`s work, and
    Spring's reader breaks that for an empty `text/plain` body.
15. **The shutdown push sends only `*_link=offline`**, not `*_online=0` (PLAN §7 changed): the devices are still
    online and the buttons still work while the adapter is stopped.
16. **No `depends_on` for the adapter** in compose (PLAN §9 changed), and the release stays one unit for health and
    rollback (5d).
17. **`*_sync_ts` is pushed the moment a stream becomes fresh**, so a service outage of up to about 60 s never greys
    its keys (not 90 s: the last push can be 15 s old, and a resumed stream can need 15 s to see a heartbeat).

## Open questions for the owner

Product decisions only; everything else above is defaulted and can be changed in review.

1. **Optimistic keys.** A press changes its key at once (the service's intent), and a failure flips it back about a
   second later. The alternative shows only what the device reports, a second or so after the press. Default:
   optimistic.
2. **A service that can't be reached.** Its keys keep their last values and grey out after 90 s, and `<service>_link`
   reads `offline` at once for a key that wants to say so. The alternative blanks every key of that service at once.
   Default: keep and grey.
3. **Presses refused at once** (an offline room, an unknown key, a full queue) never reach the event stream, so
   `deck_last_error` can't show them; the room's `_online` already reads `0`. Showing them would need the buttons to
   go through the adapter, which the architecture rules out. Default: not shown.
4. **Which variables.** The plan adds `hue_*_brightness`, `sonos_online` and the two `*_link` texts to PLAN §7's list.
   Default: all of them (each costs one Companion variable and nothing else).
5. **`GET /v1/variables`** on the adapter (names and push status, never values, loopback only,
   `Cache-Control: no-store`), in place of a `--print-variables` flag. A decision taken by default by the
   coordinator on 2026-12-07, for the owner to confirm on 2026-12-10.

**Build settings for the owner** (not product decisions, but CLAUDE.md asks before any build change that could look
like loosening a gate): none is planned. The one fallback, a deck-adapter surefire override of
`sun.net.httpserver.maxRspTime` if held-open test streams are ever closed under load (testing rules), would be
brought to the owner first.

## Changes in this PR, outside STEP-5.md

- **CLAUDE.md:** the v1 scope line: the adapter serves `/actuator/health` and a loopback-only `GET /v1/variables`
  (names and status, never values).
- **PLAN §2:** deck-adapter's packages (`events`, `deck`, `companion`, `api`, `config`).
- **PLAN §3.1:** an empty body counts as no body, whatever its `Content-Type` (5.1).
- **PLAN §3.5:** 8783 serves health and `GET /v1/variables`, on `127.0.0.1`; the adapter reaches Companion on
  `127.0.0.1`, not `localhost`.
- **PLAN §4:** the `deck` section (127.0.0.1 URLs, `client-id`, `resync-period`, `sync-period`) and the note that
  `GET /v1/variables` replaces `--print-variables`.
- **PLAN §7:** rewritten for this plan: what the adapter serves, the stream rules (resume, epoch, caught up, idle
  timeout, backoff, one connection per service, its own client id), effective values, the variable table
  (`sonos_room_`, `sonos_online`, `*_link`, brightness), the 15 s sync tick and the push on becoming fresh, the scene
  rule without the catalogue, `deck_last_error`'s rules, the pusher's dedupe, coalescing, rate, 404 and parking
  rules, and the shutdown push of `*_link` only.
- **PLAN §8:** the Companion contract test's request factory; module order; pact determinism, the orphan check and
  Dependabot; one consumer class per pact file; no `deck-buttons` pact.
- **PLAN §9:** no `depends_on` for deck-adapter; the rollback across an added module.
- **PLAN §10 step 5:** split into 5.0, 5.1 and 5a to 5d, with the hardware checks.
- **STEP-4 4c ("Packaging and the image"):** corrected: adding a module with `compose.yaml` and `deploy.sh` together
  doesn't by itself keep rollback working; 4e needs the rollback fix described in STEP-5 5d.
- **AGENTS.md** deliberate decisions: the adapter's own tolerant reader and its two endpoints; desired before
  reported on the deck; no `seq` gap detection; scene activity without the catalogue; the push rules (including
  parking and the shutdown push); the `RestClient`-over-`DeadlineExchange` factory; the stream's own client id;
  empty bodies; one release, one health gate; the Dependabot consequence of the stale check.

## Review log

**2026-12-07, plan v1 → v2.** Three adversarial reviews of v1 (202c4ea), with decisions by the coordinator:
- **Decisions:** keep `GET /v1/variables` (CLAUDE.md and PLAN §3.5 updated, `Cache-Control: no-store`, open question 5
  for the owner); drop the `deck-buttons` pact and keep the services' bodyless tests (5c no longer waits for #44);
  fix the 415 risk now, as 5.1, with real-starter tests on hue's optional-body endpoints and Sonos's volume bodies.
- **Must-fix, all folded in:** the rollback across an added module (5d, with a `deploy.test.sh` case, and STEP-4
  corrected); how the SSE fake sees a client's disconnect (`openConnections()` and probe writes) and `maxRspTime`;
  wall-clock HTTP timeouts as constructor parameters; `client-id` validated as a `ResourceKey`, and the stream's own
  id `deck_adapter`.
- **Should-fix, all folded in:** other 4xx park one variable instead of marking Companion down; Companion URL
  `127.0.0.1` only, with no URL in the error; the greying bound is about 60 s, and `*_sync_ts` is pushed on becoming
  fresh; no `depends_on`, the release kept as one unit for health (AGENTS); `$(` removed by reusing `DeviceText`;
  hardware checks 10 and 11 added, and check 8 covers the shutdown push, which now sends only `*_link`; the composed
  Companion path tested, with exceptions, statuses and interrupts specified; one consumer class per pact file and an
  interaction count, `@Consumer` filtering and `pact.rootDir` for `@PactFolder`; a Pact compatibility spike with a
  stop rule; 5.0 adds `SseBodySubscriber` and a default `Sink.comment`; protocol errors escalate the backoff and the
  slot-hold bound is about 30 s; a 5 s join timeout that never opens a second connection; apply under the mirror lock
  with generations, a named virtual-thread executor and a non-blocking listener; unresolved-key warnings wait 60 s
  after the home resource is online.
- **Nits:** fixed here where trivial (the `Retry-After` cap after jitter, the liveness arithmetic, "the first
  heartbeat after the replay", the resource cap counts kept views, the orphaned pact, the `pact` tag for the
  regeneration command, the DEVELOPMENT.md table's name, the pre-split of `StreamLoop`, the config mount in SETUP,
  check 9's DEBUG log); none was left for `docs/NITS.md`, which is unchanged.
- **Rejected:** none.
