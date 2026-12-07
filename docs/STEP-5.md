# Step 5: deck-adapter

Status: **plan v1** (2026-12-07), not yet reviewed adversarially; the review log at the end is empty. It turns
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

Step 5 lands as **five PRs**, in order; each depends on the one before.

| PR | Contents |
|---|---|
| **5.0** | **Platform extraction**, a pure refactor: hue's SSE parser and jittered backoff move into `platform-core`, and the parser learns to report comment lines. hue-service behaves exactly as before |
| **5a** | `deck-adapter` as a Spring Boot app on the starter (web part only, no `/v1` service endpoints), its configuration and ArchUnit rules, the **SSE client** (resume, epoch, heartbeat and idle timeout, reconnect with backoff, the per-address cap, bounded memory), envelope decoding into a **per-service mirror**, stream freshness, health and liveness, and the build-only image entry |
| **5b** | The **variables and the Companion push**: names, the projection from the mirror, formatting, `*_sync_ts` and `*_link`, `deck_last_error`, the pusher (dedupe, coalescing, rate limit, deadline, 404 and Companion-down handling, resync), `GET /v1/variables`, and the shutdown push |
| **5c** | **Pacts**: consumer tests in deck-adapter (event messages, and the requests the deck's buttons send), provider verification in hue-service and sonos-service, the committed `pacts/` folder and CI's stale check |
| **5d** | **Operations, the first deploy and the hardware checks** (needs the owner, after step 4e): publish job, `compose.yaml`, `scripts/deploy.sh`, `config.example.yaml`, `docs/SETUP.md` |

**Why this split.**
- **5.0 first, alone**, for the same reason as 4.0: Sonar's duplication gate fails copies, and the adapter needs
  the same SSE parser and backoff that hue-service's bridge stream has. A refactor of merged code is reviewed apart
  from new code, and hue's unchanged tests prove nothing moved.
- **5a and 5b split at the mirror.** 5a is everything that talks to the services and has threads, reconnects and
  timeouts; its review is about the stream contract and concurrency. 5b is mostly pure mapping plus one outbound
  worker; its review is about what the deck shows. The mirror's read-only view is the seam between them.
- **5c needs 5a's decoder and step 4d.** The message pacts assert what the decoder reads, and the button pacts name
  Sonos `group/toggle`, which arrives with PR #44 (4d). 5c is the first PR to touch provider tests in both services,
  so it is reviewed apart from adapter code.
- **5d needs the owner and step 4e.** The compose entry waits on both services (`depends_on`), and sonos-service only
  joins compose and `deploy.sh` in 4e, not before the owner is back on 2026-12-10.

5.0, 5a and 5b can be built and merged now. 5c waits for #44 to merge; 5d waits for 4e.

## What the adapter is, and is not

- **A client, not a device service.** It owns no device and no command queue, has no `ServiceDescriptor`, and so
  serves none of the platform's `/v1/state`, `/v1/events` or `/v1/commands` endpoints. It never sends a command.
- **What it serves**, on `127.0.0.1:8783` only (`server.address`):
  - `/actuator/health` with its liveness and readiness groups, as every service (PLAN §3.6);
  - `GET /v1/variables`: the variable **names** the configuration produces and each one's push status, never a value
    (5b). It replaces PLAN §7's `--print-variables` flag, which would need standard output, and ArchUnit bans that.
- **What it reuses from the starter**, through `HomePlatformWebAutoConfiguration` (which applies to any servlet app):
  the Origin and Host filters, the body limit, `X-Client-Id` logging, problem JSON, the `Clock` and `Scheduler` beans,
  the `LivenessRegistry` and the watchdog, and the informational `devices` health component (the adapter implements
  `DeviceStatusProvider`). `HomePlatformServiceAutoConfiguration` stays off because there is no `ServiceDescriptor`.
- **What it reuses from `platform-core`**: `time` (`Scheduler`, `Waiter`, `ClockWaiter`, and 5.0's `Backoff`),
  `http` (`DeadlineExchange` for the Companion push), `sse` (5.0's `SseParser`), `liveness`, `ResourceKey` for
  config validation, and the `testing` fixtures in test scope. **It never uses `platform.core.state`, `codec` or
  `command`**: it reads the services' wire format with its own tolerant reader, or the pacts would test the producer
  against itself (ArchUnit enforces it).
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
| `events` | 5a | The SSE client (`StreamLoop`, `StreamSession`, the body subscriber), `EnvelopeDecoder`, the per-service `Mirror` and its views, `Freshness`, `StreamSettings` | JDK, Jackson 3, slf4j, `platform-core` (`time`, `sse`, `liveness`, `ResourceKey`) | yes |
| `deck` | 5a, 5b | `DeckLayout` (the configured keys, validated), `VariableNames`, `VariableProjector`, `Formats`, `LastError`, `VariableList` | `events` (its read-only views), JDK, `platform-core` (`ResourceKey`) | yes |
| `companion` | 5b | `Pusher` (dedupe, coalescing, rate limit, backoff, resync), the `CompanionApi` port, `PushResult`, `PushResults` (status to result) | JDK, slf4j, `platform-core` (`time`, `liveness`) | yes |
| `api` | 5b | `VariablesController` (`GET /v1/variables`) | everything, and Spring | excluded by `*.api.*` |
| `config` | 5a, 5b | `DeckProperties`, wiring, lifecycle, `DeckStatus` (health), `RestCompanionApi`, `DeadlineRequestFactory` | everything, and Spring | excluded by `*.config.*` |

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

  The rules cover main code only: 5a's compatibility test uses the starter's real `StateStore` on purpose.
  `DeckTestRulesArchitectureTest` copies hue's test rules (no `Thread.sleep` in tests). Both services' existing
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
  `Retry-After`. It exposes latches: "connection N opened", "request N received", "stream N closed by the client".
  `FakeCompanion`: an in-memory `CompanionApi` with scripted results per call and the same latches. No WireMock.
- **Time.** The idle check, backoff waits, the sync tick, the resync and the error clear run on `ManualScheduler` and
  `ManualClock`. A loop waiting out its backoff parks on a `Waiter`; tests use `ParkingWaiter` to see it parked
  before they advance the clock, as hue's stream tests do.
- **Deterministic branches.** "Closed while connecting" holds the fake's response headers; "idle timeout" advances
  the manual clock past the limit with the connection open; "503 with `Retry-After`" is a scripted answer. No branch
  depends on which of two threads wins.
- **No values in logs.** A log-capture test (PLAN §3.5) asserts that no variable value, track text or stream title
  appears in any log line at any level, including DEBUG; names may.
- **Placeholders only** (PLAN §8): `lounge`, `bed1`, `guest_room`, scene `lounge_relax`. Never a real room, zone,
  scene or favourite name, in tests, pacts or docs.

## 5.0: platform extraction

A refactor with no behaviour change. Its proof is that hue-service's stream tests pass with only import changes.

- **`org.gregochr.home.platform.core.sse.SseParser`** (new package), moved from `hue.bridge.SseParser` and made
  public. One addition: `Sink.comment(String text)`, called for every comment line (`:` first), so a client can
  count a heartbeat as activity. hue's `EventStreamSubscriber` implements it as a no-op. Line splitting, the size cap
  and `tooLarge` are unchanged.
- **`org.gregochr.home.platform.core.time.Backoff`**, moved from `hue.bridge.RateLimitBackoff` (renamed, made
  public; `delay(int attempt)` unchanged: the first delay doubling to the longest, jittered ±20% by an injected
  `RandomGenerator`). hue's limiter and stream loop use it under the new name.
- **Tests move with their classes**, plus one new test for `comment`. PIT: both classes are now mutated in the
  `platform-core` shard; `hue-service-bridge` shrinks.
- `platform-core`'s ArchUnit allow-list gains nothing (both classes use only `java..`).

**Done:** hue-service's tests pass unchanged apart from imports, `./mvnw clean verify` and every PIT shard green.

## 5a: the event streams and the mirror

### Decided in the build (5a)

Empty until 5a is built; Sonnet records here what the build had to decide (STEP-4's convention).

### The stream loop

One `StreamLoop` per service (`hue`, `sonos`), each on its own thread (`deck-events-hue`, `deck-events-sonos`),
started by a `SmartLifecycle` in `config` and stopped before the pusher's shutdown push (5b). A loop holds **at most
one connection** to its service at any time: it cancels the old body subscription and waits for it to end (bounded
by the join timeout) before it opens the next.

- **The request.** `GET <service-url>/v1/events` with `Accept: text/event-stream`, `X-Client-Id: <deck.client-id>`
  and, when the loop has one, `Last-Event-ID: <epoch>-<seq>`. No `Origin` (the JDK client sends none; a test asserts
  it).
- **The HTTP client** is a JDK `HttpClient` pinned to **HTTP/1.1**: on a plain `http` URI the JDK's default HTTP/2
  sends `Upgrade: h2c`, which nothing here needs. Connect timeout 2 s; the response headers must arrive within 5 s
  (the request's `timeout`); the body then streams for as long as the connection lives, read by a
  `BodySubscriber` that asks for one chunk at a time and feeds the `SseParser` (as hue's `EventStreamSubscriber`).
  Closing is cancelling the subscription.
- **Answers.**

  | Answer | What the loop does |
  |---|---|
  | 200 with `text/event-stream` | Stream (below) |
  | 503 `subscriber-limit` or `shutting-down` | Back off by the larger of the backoff and `Retry-After` (capped at the backoff's maximum); logged once per run of failures |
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
  snapshot after the first backoff step. A single resource whose `reported` has an unexpected shape is not a
  sequence break: that resource's view becomes "unknown" (below) and the path is logged once per epoch.

### Resume, epoch and ordering (PLAN §3.4)

The loop keeps, in memory only, the current `epoch` and the `seq` of the last event it applied.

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
  its `Last-Event-ID`. A scheduled check every second compares the manual-clock time of the last activity.
- **Caught up**: after a snapshot is applied; or, on a resumed connection that opened with a replay, at the **first
  heartbeat**, because the service sends the heartbeat only after the replay's events (they sit in the subscriber's
  `initial` queue). So a resumed stream counts as caught up at most 15 s after it opens.
- **Fresh** (`Freshness.isFresh(now)`): connected, caught up since this connection opened, and activity within the
  last **30 s** (PLAN §7). Only a fresh stream advances its service's `*_sync_ts` (5b).
- **Link state**, for `*_link` (5b) and health: `offline` (no connection), `syncing` (connected, not caught up), `ok`
  (fresh), and `stale` (connected and caught up, but no activity for over 30 s; it will time out at 45 s).

### Reconnect, backoff and the per-address cap

- After a connection ends, the loop waits `Backoff.delay(attempt)` (5.0's class): **1 s doubling to 30 s**, ±20%
  jitter, `attempt` reset once a connection has stayed caught up for 60 s (as hue's stream loop). The wait parks on
  the `Waiter`, so a test sees it.
- **The per-address cap.** Each service allows 8 event streams per remote address and 32 in all (PLAN §3.4). The
  adapter connects from `127.0.0.1`, an address other local clients (the step 8 admin app, CineLight or liminal if
  they run on the box) share. It uses at most one per service, and it never opens a second before the first has ended
  on its side. On the service's side a cancelled connection is noticed at the next write, at most one heartbeat
  (15 s) later, so a fast reconnect can briefly leave the old slot held; the 1 s first backoff bounds that to a few
  slots. A 503 `subscriber-limit` is handled as above (back off, `Retry-After`).

### Bounded memory

- One connection per service; a 1 MiB event cap; the JSON read constraints above.
- The mirror keeps **only decoded views**, never JSON trees: for each resource path, the few fields 5b reads. At most
  **1,000 resources per service**; beyond that, further paths are ignored and logged once per epoch.
- `Last-Event-ID`, the epoch and one `seq` per service. No event history: commands are reduced to the latest error
  candidate (5b).

### The mirror

`Mirror` (one per service) holds an immutable map from path to view, replaced copy-on-write under one lock per
mirror, and notifies one listener (5b's projector) after each applied event with the service name. Readers get the
current immutable map without locking. Views (field names are the services' wire names):

| Path | View |
|---|---|
| Hue `rooms/<key>`, `zones/<key>` | `HueGroupView(online, gone, reportedOn, reportedBrightness, reportedActiveScene, desiredOn, desiredBrightness, desiredActiveScene, desiredLighting)` from `reported` and `desired.lighting` |
| Hue `bridge/home` | `HueHomeView(online)` |
| Sonos `rooms/<key>` | `SonosRoomView(online, gone, playback, reportedVolume, fixedVolume, reportedMembers, trackTitle, trackArtist, streamTitle, desiredVolume, desiredMembers)` from `reported`, `desired.volume.volume` and `desired.grouping.members` |
| Sonos `household/home` | `SonosHomeView(online)` |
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

- **Liveness** (`LivenessRegistry`): each stream loop records progress whenever it connects, receives activity,
  starts a backoff wait or finishes one; it is failing after **120 s** without progress (its longest legitimate quiet
  spell is a 45 s idle timeout or a 30 s backoff). The watchdog halts a process failing for 60 s (PLAN §3.6).
- **The `devices` component** (always UP, details off by default): per service `{link, lastActivityAgeSeconds,
  epochChanges, protocolErrors}`, and from 5b `companion: {reachable, pending, missing}` and `unresolved` (configured
  keys a snapshot lacks). No URL, address, key value or variable value.

### Configuration (PLAN §4)

`DeckProperties` binds the `deck` section, and the starter binds `home`. The section, as PLAN §4 now states it:

```yaml
deck:
  server-port: 8783              # bound to 127.0.0.1
  client-id: deck                # sent as X-Client-Id; also picks the deck's own failures for deck_last_error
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
- `companion-url`'s host isn't `127.0.0.1`, `::1` or `localhost` (Companion's API has no auth; it must stay on
  loopback, PLAN §3.5);
- `client-id` isn't 1 to 32 of `[a-z0-9-]`;
- a key isn't a valid `ResourceKey`, or appears twice in one list;
- `resync-period` is under 10 s or over 10 min, or `sync-period` is under 5 s or over 30 s (the deck's staleness
  feedback is 90 s, so at least three ticks fit);
- the configuration would produce more than **256** variables.

**Startup never fails** because of a service: a key that no snapshot contains is logged at WARN once per epoch and
listed in health's `unresolved`; its variables carry the "unknown" values (5b). Keys the deck relies on should be
pinned in their service (PLAN §3.1, SETUP), so a rename in the Hue or Sonos app doesn't break a button; the adapter
has **no key overrides of its own**, because a key is the service's to fix.

Internal limits are constants with constructor parameters for tests, not configuration: connect 2 s, headers 5 s,
idle 45 s, fresh 30 s, backoff 1–30 s and reset after 60 s, the 1 MiB event cap, 1,000 resources, 120 s liveness;
5b's push spacing 50 ms, push deadline 2 s, Companion backoff 1–30 s and error display 10 s.

### Packaging and the image

- `spring-boot-maven-plugin`, `DeckAdapterApplication`, `application.yaml` with `server.address: 127.0.0.1`,
  `server.port: ${deck.server-port}` and `management.endpoints.web.exposure.include: health`.
- `image.yml`'s **build-only** matrix gains `deck-adapter` with `port: "8783"`. The Dockerfile's `HEALTHCHECK` and
  `docker/Healthcheck.java` already probe `127.0.0.1:$HEALTH_PORT`, which matches the loopback bind. The publish
  matrix, `compose.yaml` and `deploy.sh` gain the adapter together in 5d.

### 5a tests

- **Stream loop** (against `FakeEventServer`): headers sent (and no `Origin` or `Upgrade`); a snapshot opens the
  mirror; a `state` event updates one view; reconnect after the server closes sends the last `Last-Event-ID`; a replay
  then a heartbeat marks caught up only at the heartbeat; a resume answered with a snapshot replaces the mirror and
  drops a resource that left; a new epoch's snapshot after a restart; a duplicate `seq` is skipped; a `seq` gap is
  applied; each protocol error clears `Last-Event-ID` and the next request has none; a malformed payload and an
  oversized one each force a fresh snapshot; unknown event types and unknown fields are ignored; the idle timeout at
  45 s (and not at 44 s) reconnects with `Last-Event-ID`; a comment line resets the idle clock.
- **Backoff and answers**: the backoff sequence on the manual clock; reset after 60 s caught up and not before;
  `Retry-After` larger than the backoff wins and is capped; 403 logs ERROR once across repeated attempts; connect
  refused, headers held past 5 s, and a reset mid-stream each back off; at most one connection open at any time
  (the fake counts concurrent streams).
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
- **Config**: every startup failure above, each with its message; a valid example config loads.
- **Health and liveness**: progress recorded on each transition; failing after 120 s without progress; the
  `devices` map has no URL or address.
- **ArchUnit** and the test rules.

**Done:** with both fakes running, the adapter keeps a correct mirror of each through restarts, resumes, idle
timeouts and protocol errors; it holds one connection per service at most; every gate is green, and the new
`deck-adapter` PIT shard passes.

## 5b: variables and the Companion push

### Decided in the build (5b)

Empty until 5b is built.

### Variable names

Every name is `[a-z0-9_]`, so it goes into the URL path unencoded (a name that doesn't match is a bug, and
`VariableNames` asserts it). `<key>` is a `ResourceKey` (at most 32 characters), so the longest name is
`hue_scene_<32>_active`, 49 characters.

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
| `sonos_room_<key>_volume` | Sonos room | `0`–`100`, or empty |
| `sonos_room_<key>_track` | Sonos room | Text, at most 40 characters, or empty |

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
| `hue_scene_<key>_active` | `1` if some room or zone is online, effectively on, and its effective `activeScene` (`desired.lighting.activeScene` if present, else `reported`) equals `<key>`; else `0`. Scene keys are unique per bridge and each scene has one group, so no catalogue is needed (interpretation 2) |
| `sonos_room_*_online` | `1` if `online` and not `gone`, else `0` |
| `sonos_room_*_playing` | `1` if online and `playback` is `PLAYING` or `TRANSITIONING` (as `playpause` counts it, PLAN §3.3), else `0` |
| `sonos_room_*_grouped` | `0` if offline or gone; else `1` if the effective members (`desired.grouping.members` if present, else `reported.members`) number more than one |
| `sonos_room_*_volume` | empty if offline, gone or `fixedVolume`; else `desired.volume.volume` if present, else `reported.volume`; empty if both are null |
| `sonos_room_*_track` | empty if offline or gone; else `Artist – Title` (en dash) when both exist, the title alone, or `streamTitle`; else empty |
| `hue_online`, `sonos_online` | `1` if the home resource is `online`, else `0`; not pushed before the first snapshot |

A configured key that the mirror lacks is **unknown**: its `1`/`0` variables are `0` and its others empty.

**Formatting** (`Formats`): booleans `1`/`0`; integers in plain ASCII decimal; text has control characters removed
(the services already strip them and Companion `$(` sequences, PLAN §3.4; the adapter repeats the control-character
strip as defence in depth) and is cut to **40 Unicode code points**, the 40th replaced by `…` when cut, never
splitting a surrogate pair. Bodies are UTF-8 (`▶ 12%` round-trips, spike D1).

### Freshness variables

- Each `sync-period` (15 s) tick pushes `deck_sync_ts` (now, from the adapter's `Clock`) and, for each service whose
  stream is fresh, `<service>_sync_ts`. A stream that isn't fresh simply doesn't advance its value, so Companion's
  own clock greys its keys after 90 s (PLAN §7, spike D3); this works even if the adapter has died.
- `*_link` is pushed on every change of the link state, so a key can show "offline" in words at once, before the
  90 s greying.
- The full re-push every `resync-period` (60 s) re-sends every variable **from the cache**, so it proves only that
  the adapter is alive; it never advances a `*_sync_ts` (PLAN §7).

### `deck_last_error`

- Fed by `command` events whose `clientId` equals `deck.client-id`, whose `status` is `failed` or `dropped_stale`,
  and whose `finishedAt` is no more than 10 s before now. The last condition keeps a resumed stream's replay from
  showing an old failure. `superseded`, `merged`, `abandoned` and `succeeded` never show.
- The value is `<key> <command>: <reason>`, where `<key>` is the resource path's key (`lounge`), `<command>` the
  event's command name, and `<reason>` the problem `type`'s slug (`device-offline`), or `stale` for
  `dropped_stale`; cut to 40 code points. For example `lounge playpause: device-offline`.
- It is cleared (empty) 10 s after the most recent error was shown; a newer error replaces the text and restarts the
  10 s.
- A command the service **rejects at enqueue** (404, 429, 503 offline, 400) never produces an event, so it never
  shows here; Companion's button gets the problem response directly and the room's `_online` already reads `0` for
  an offline device (open question 3).

### The pusher

`companion.Pusher` owns everything sent to Companion. It runs **one worker thread** (`deck-companion`) and sends one
request at a time.

- **Dedupe.** The projector recomputes the variables of the service whose mirror changed (all of them: at most 256,
  pure and cheap) and hands the pusher the new values. The pusher compares each with `confirmed`, the last value
  Companion answered 200 for, and only a difference enters `pending`.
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
  | 200 | `confirmed[name] = value`; Companion marked reachable |
  | 404 | The variable doesn't exist in Companion: logged at WARN **once per variable** until it next succeeds ("create custom variable X in Companion, see `GET /v1/variables`"); the name goes into `missing` and is not retried until the next resync |
  | Any other status, refused, reset or timed out | Companion is **down**: logged once at WARN until it is reachable again (then INFO once); the value stays pending; the worker backs off (1 s doubling to 30 s, jittered) before the next attempt |

- **Companion back.** On the first 200 after being down, `confirmed` is cleared, so every variable is re-pushed:
  Companion may have restarted, and custom variables reset to their defaults unless set to persist (hardware check
  5).
- **Resync.** Every `resync-period`, `confirmed` and `missing` are cleared, so every variable is pushed again from
  the projector's current values (PLAN §7).
- **Bounded.** `pending`, `confirmed` and `missing` hold at most the configured variables (256).
- **No values in logs**, at any level: only names, statuses and counts.

### The HTTP call

`CompanionApi` is a Spring-free port in `companion` with one method, `PushResult set(String name, String value)`.
Its implementation, `config.RestCompanionApi`, uses a Spring `RestClient` so PLAN §8's `MockRestServiceServer`
contract test applies, built on `config.DeadlineRequestFactory`: a `ClientHttpRequestFactory` whose requests run
through `DeadlineExchange` (one attempt, one overall deadline, a capped body of 4 KiB) on a JDK `HttpClient` pinned to
HTTP/1.1. So the contract test checks the request (it swaps the factory for the mock server), and the deadline is
tested against a stalling JDK `HttpServer` (interpretation 8).

The request: `POST <companion-url>/api/custom-variable/<name>/value`, `Content-Type: text/plain; charset=utf-8`,
the value's UTF-8 bytes as the body (empty for an empty value), no `Origin`, no auth (PLAN §1, spike D1–D2).

### `GET /v1/variables`

`api.VariablesController` serves `deck.VariableList` as JSON:
`{"variables":[{"name":"hue_online","status":"ok|pending|missing|unpushed"}, …]}`, sorted by name, with every name
the configuration produces (whether or not a value is known). It never contains a value. With the services and
Companion down it still lists every name, so the owner can create the variables before anything else runs
(SETUP): `curl -s http://127.0.0.1:8783/v1/variables | jq -r '.variables[].name'`. It is the platform's ordinary
filter chain (Host check, no `Origin`), on loopback.

### Shutdown

Order (`SmartLifecycle` phases): stop both stream loops; then the pusher sends, within one **2 s** budget, best
effort, `hue_online=0`, `sonos_online=0`, `hue_link=offline` and `sonos_link=offline` (PLAN §7 "On graceful shutdown,
the adapter pushes `*_online=0`"), ahead of anything pending; then the worker stops. The `*_sync_ts` values simply
stop advancing.

### 5b tests

- **Names**: every name for a sample layout, the 49-character maximum, no collisions across kinds (a seeded random
  search over keys), the 256 limit.
- **Projector**: every row of the two tables above, including desired-before-reported for each family, a desired
  family that lacks the field, gone, offline, unknown, fixed volume, `TRANSITIONING`, a scene active in an off room,
  rounding of 40.5 and 40.49.
- **Formats**: control characters, the 40-code-point cut with `…`, a surrogate pair at the boundary, the en dash.
- **`deck_last_error`**: own and other clients; `failed`, `dropped_stale` and the statuses that never show; an old
  `finishedAt` from a replay; the 10 s clear on the manual clock; a newer error restarting it.
- **Pusher** (against `FakeCompanion`, manual time): dedupe; coalescing of three values to one request; the 50 ms
  spacing; 404 logged once across a resync and again after a success then a 404; Companion down logged once, values
  kept, backoff sequence, full re-push on return; resync clears `confirmed` and `missing`; the sync tick advances only
  fresh services; the shutdown push order and budget.
- **`RestCompanionApi` contract** (tagged `spring`, `MockRestServiceServer`): method, path, `Content-Type`, the body
  bytes for an ASCII, a non-ASCII and an empty value, no `Origin`; 200, 404 and 500 map to their results.
- **`DeadlineRequestFactory`** (tagged `spring`, JDK `HttpServer`): a body that trickles past the deadline fails the
  push at its deadline (the result, never a measured duration); refused, reset and an over-cap response map to "down";
  no `Upgrade` header is sent.
- **`GET /v1/variables`** (tagged `spring`): names and statuses, no value anywhere in the response; an `Origin` header
  gets 403.
- **Log capture**: no value, track or stream title in any log line, at every level.
- **End to end** (tagged `spring`): two `FakeEventServer`s and a JDK `HttpServer` Companion; a state change on the fake
  Hue reaches the Companion fake as one POST; the deck's own failed command shows and clears; stopping the fake Sonos
  turns `sonos_link` to `offline` and freezes `sonos_sync_ts`.

**Done:** against fakes, every configured variable reaches Companion with the right value and only when it changes;
a missing variable or a stopped Companion degrades as above; every gate is green.

## 5c: pacts and provider verification

### Decided in the build (5c)

Empty until 5c is built.

### Pacticipants and files

| Consumer | Provider | Interactions | File |
|---|---|---|---|
| `deck-adapter` | `hue-service` | V4 asynchronous messages: the event envelopes the adapter reads | `pacts/deck-adapter-hue-service.json` |
| `deck-adapter` | `sonos-service` | V4 asynchronous messages | `pacts/deck-adapter-sonos-service.json` |
| `deck-buttons` | `hue-service` | HTTP: the requests the deck's Companion buttons send | `pacts/deck-buttons-hue-service.json` |
| `deck-buttons` | `sonos-service` | HTTP | `pacts/deck-buttons-sonos-service.json` |

`deck-buttons` stands for Companion's Generic HTTP module, which isn't ours and can't run a Pact test. Its consumer
tests live in deck-adapter's test tree and send the exact request shape the deck's buttons use (bodyless `POST`, no
`Content-Type`, no `Origin`, `X-Client-Id: deck`), so a service change that breaks a deck button fails the build
(interpretation 9).

### Consumer: event messages (`deck-adapter`)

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
| sonos | a failed command event from the deck | `a playpause from client deck failed with device-offline` |

`epoch` and the times use regex matchers with **fixed examples**; `seq` an integer matcher with a fixed example.

### Consumer: the buttons (`deck-buttons`)

One interaction per button endpoint the deck's layout (PLAN §7: Sonos play/pause, a Hue toggle, a scene, all-off,
paging) and the obvious neighbours use, each `POST` with no body and no `Content-Type`, expecting **202** with
`commandId` and `status` (type matchers) and a `Location` header (regex `^/v1/commands/.+`):

- hue: `/v1/rooms/lounge/toggle`, `/v1/zones/guest_room/toggle`, `/v1/scenes/guest_room_relax/recall`,
  `/v1/bridge/home/all-off`;
- sonos: `/v1/rooms/lounge/playpause`, `/v1/rooms/lounge/volume/up`, `/v1/rooms/lounge/volume/down`,
  `/v1/rooms/lounge/next`, `/v1/rooms/lounge/group/toggle`.

Provider states: `room lounge exists and is online` (and the zone and scene equivalents).

### Providers

- **hue-service** and **sonos-service** each gain one provider test class per consumer, tagged `spring` and `pact`,
  with `@Provider`, `@PactFolder` pointing at the repo's `pacts/` and **no** `@IgnoreNoPactsToVerify`, so a missing
  pact fails the build (PLAN §8).
- **Messages** verify through `MessageTestTarget`. Each `@PactVerifyProvider` method builds the event the way the
  service does: the service's own state records and projection, fed as its existing state tests feed them (hue's
  test bridge cache, sonos's `FakeSonos`), its `StateStore`, a `RecordingSubscriber` to take the event, and the
  service's `EventCodec`; never a hand-written JSON string, which would verify nothing. Where a projection class
  isn't reachable from the test's package, Sonnet records the route taken under "Decided in the build (5c)".
- **HTTP** verifies through `MockMvcTestTarget` over the real command controllers with the starter's filters, and the
  service's test device fake behind them. Each `@State` registers the placeholder resources with the right
  availability.

### Determinism and the stale check

- **Same bytes every run.** Every matcher has a fixed example (no generated dates, UUIDs or random values), and
  `pact.writer.overwrite=true`. Sonnet checks that two runs in different test orders
  (`-Dsurefire.runOrder=reversealphabetical`) write byte-identical files, and records the result under "Decided in
  the build (5c)".
- `pact.rootDir` is `${maven.multiModuleProjectDirectory}/pacts`, set in deck-adapter's surefire configuration.
- **CI** (`ci.yml`, build job, after `./mvnw verify`): a step "Pacts are current" fails if
  `git status --porcelain -- pacts/` prints anything, naming the files and saying to commit them (PLAN §8). With
  deck-adapter ahead of the services in `<modules>`, one clean build writes the pacts and then verifies them.
- **Dependabot.** A Pact version bump changes the files' `metadata`, so its PR fails the stale check until someone
  regenerates and commits the pacts. That is intended: auto-merge stops, and DEVELOPMENT.md says how
  (`./mvnw -pl deck-adapter -am test -Dgroups=pact`, then commit `pacts/`).

### Bodyless requests in the services

The hardware check (5d, check 1) finds out what Generic HTTP really sends. So that the answer can't surprise the
deck, 5c adds a `spring`-tagged test in each service over every endpoint the `deck-buttons` pact names, sending each
of: no body and no `Content-Type`; an empty body with `application/json`; `{}` with `application/json`. All must get
202. (An empty body with `text/plain` gets 415 from Spring's body reader on hue's endpoints that take an optional
body; if check 1 shows Generic HTTP sends that, a platform change follows in 5d's follow-up, not a workaround in
Companion.)

### 5c done

Both services verify every interaction of both consumers from the committed files; deleting a pact file fails the
provider build; the stale check fails a PR whose consumer tests change a pact without committing it; every gate is
green.

## 5d: operations, the first deploy and the hardware checks

Not before the owner is back (Thursday 2026-12-10, evening), and after step 4e has put sonos-service into compose
and `deploy.sh`. Everything that needs `sudo` is the owner's; Claude runs read-only checks over Tailscale SSH.

- **Publish.** `image.yml`'s publish matrix gains `deck-adapter` (port `8783`), so the adapter's image is published and
  attested **from 5d's merge onward** (on `main` pushes and `v*` tags), the same rule as hue in 3d and Sonos in 4e:
  publish, compose and `deploy.sh` change together, because a compose entry without deploy support would break
  deploys and rollbacks.
- **`compose.yaml`**: a `deck-adapter` entry with `<<: *service` (host network, hardening, the shared config bind,
  the healthcheck), no secret, the `…:set-by-deploy-sh` fallback image, and
  `depends_on: {hue-service: {condition: service_healthy}, sonos-service: {condition: service_healthy}}` (PLAN §9;
  health is process-only, so this only orders start-up).
- **`scripts/deploy.sh`**: `HC_MODULES` default gains `deck-adapter`, `port_for` gains `deck-adapter) echo 8783`; its
  liveness probe already uses `127.0.0.1`. `scripts/test/deploy.test.sh` covers the new module.
- **`config.example.yaml`**: the `deck` section as in 5a, with placeholders.
- **`docs/SETUP.md`** additions:
  - the `deck` section of `config.yaml`, and pinning every key the deck uses in its service (`hue.pins`,
    `sonos.pins`, from `GET /v1/catalogue`), so an app rename doesn't break a button;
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
   service and confirm 202, and that the service's request log shows `client=deck`. The `Host` must pass the Host
   check: `127.0.0.1:<port>` (an IP literal) does; a name would need `home.allowed-hosts`.
2. **The same press on every button endpoint** the layout uses returns 202 (the `deck-buttons` list).
3. **Companion's variable names**: the longest name (49 characters) and names with digits and `_` can be created,
   set through the API and read in a `$(custom:…)` expression.
4. **End-to-end latency**: from a press to the key's feedback changing (press → service → event → adapter →
   Companion), with the deck's optimistic value and with a reported-only one (a change made in the Hue app).
5. **Companion restart**: are custom variable values kept or reset to their defaults? The adapter must restore them
   within one resync period either way.
6. **Companion stopped and started**: the adapter logs once, keeps going, and re-pushes everything on return.
7. **A service restarted** (`docker compose restart hue-service`): `hue_link` goes `offline` then `syncing` then `ok`,
   the new epoch's snapshot is applied, and the keys don't grey if the restart takes under 90 s.
8. **The adapter stopped**: every key greys within about 95 s (`deck_sync_ts` and both `*_sync_ts` stop), and the
   buttons still work.
9. **A burst**: five volume-up presses in a second; the volume variable ends on the reported value, with one push per
   value seen.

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
- **PIT shard**: one new matrix entry, `deck-adapter` (`module: deck-adapter`, no `extra`), added in 5a with the
  module, and DEVELOPMENT.md's shard list updated. deck-adapter's pom overrides the `pit` profile as the services' do:
  `targetTests` `org.gregochr.home.deck.*` and `-Dhome.test.patience=3`. 5.0's moved classes join the
  `platform-core` shard. Each PR records the shard's CI time; nearing 35 minutes, it is split (`events` alone).
- **CI** changes: the PIT shard (5a), the image build-only entry (5a), the "Pacts are current" step (5c), the publish
  entry (5d). `openapi-diff` doesn't apply: the adapter publishes no API for other clients and commits no
  `openapi.json`.
- **Each PR** is built by Sonnet in a worktree, from this file and the PLAN sections it names, with a `changelog.d/`
  entry, the stability loops (5a's stream tests, 5b's pusher and end-to-end tests), then one gated
  `./mvnw clean verify`. Before the PR opens, Opus reviews the diff read-only, greps it for Mockito `any(`/`anyX(` and
  `lenient(`, for `catch (InterruptedException` without a rethrow or `interrupt()`, and for a logged value, and checks
  that no rule sits in `api` or `config`. Then CI, Codex 👍 on the exact head commit, and a squash-merge.

## Interpretation choices

Where PLAN was ambiguous, wrong or silent. Each is folded into PLAN (or AGENTS.md) in this PR.

1. **The adapter exposes health and `GET /v1/variables`**, both on loopback, and nothing else (PLAN §7's
   `--print-variables` needed standard output, which ArchUnit bans; an endpoint also works with the services down).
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
6. **`deck_last_error`** shows `failed` and `dropped_stale` (a press that never ran) for the deck's own client id, and
   only outcomes finished within the last 10 s, so a replay can't show an old error.
7. **Caught up after a replay** is the first heartbeat, which the service queues behind the replay; there is no
   other end-of-replay signal in the stream.
8. **The Companion push uses `RestClient` over a `DeadlineExchange`-backed request factory**, so both rules hold:
   one overall deadline per push (PLAN §3.3), which `RestClient`'s own factories can't give, and the
   `MockRestServiceServer` contract test (PLAN §8, CLAUDE.md).
9. **`deck-buttons` pacts.** PLAN §8 only had the adapter's pacts; the adapter never calls the command endpoints, so
   nothing would pin what the buttons rely on. A consumer named for Companion's buttons does, and its tests sit in
   deck-adapter.
10. **Configuration**: `resync-seconds` becomes `resync-period` (a duration, like `favourites-refresh`); `client-id`
    and `sync-period` are added; the URLs default to `127.0.0.1` literals (a Host that is an IP literal always passes
    the services' Host check, and Companion listens on `127.0.0.1` only, so `localhost` resolving to `::1` would
    miss it); the Companion URL must be loopback.
11. **No gap detection on `seq`**: gaps are normal because each subscriber's queue keeps only the latest `state`
    event per resource.
12. **Both JDK HTTP clients are HTTP/1.1**, so neither sends `Upgrade: h2c` on plain http.
13. **deck-adapter sits before the services in `<modules>`**, so one clean build writes the pacts, then verifies them.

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

## Changes in this PR, outside STEP-5.md

- **PLAN §2:** deck-adapter's packages (`events`, `deck`, `companion`, `api`, `config`).
- **PLAN §4:** the `deck` section (127.0.0.1 URLs, `client-id`, `resync-period`, `sync-period`) and the note that
  `GET /v1/variables` replaces `--print-variables`.
- **PLAN §7:** rewritten for this plan: what the adapter serves, the stream rules (resume, epoch, caught up, idle
  timeout, backoff, one connection per service), effective values, the variable table (`sonos_room_`, `sonos_online`,
  `*_link`, brightness), the 15 s sync tick, the scene rule without the catalogue, `deck_last_error`'s rules, the
  pusher's dedupe, coalescing, rate and 404 rules.
- **PLAN §8:** the Companion contract test's request factory; the `deck-buttons` pacts; module order; pact
  determinism and Dependabot.
- **PLAN §10 step 5:** split into 5.0 to 5d, with the hardware checks.
- **AGENTS.md** deliberate decisions: the adapter's own tolerant reader (no `state`, `codec` or `command` types); its
  two endpoints; desired before reported on the deck; no `seq` gap detection; the push rules; the
  `RestClient`-over-`DeadlineExchange` factory; scene activity without the catalogue; `deck-buttons` pacts and the
  Dependabot consequence of the stale check.

## Review log

Not yet reviewed. CLAUDE.md asks for an adversarial review sized to the risk before the build is delegated: at least
the stream contract and concurrency (5a), and what the deck shows (5b), with a refuter.
